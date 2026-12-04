#!/usr/bin/env python3
"""Render JUnit XML test results as a readable GitHub Actions summary.

The CI job uploads the full Gradle HTML/XML reports as artifacts. This script
adds the part that is easy to read at a glance: pass/fail/skip totals, per-suite
durations and the names/messages of failed tests. It uses only the Python
standard library so the workflow does not depend on a third-party action.

Exit status is deliberately independent of test failures. A test failure is
reported by the Gradle step; this step only fails when a report cannot be
parsed, which would otherwise silently hide results.
"""

from __future__ import annotations

import argparse
import html
import os
import sys
import xml.etree.ElementTree as ET
from dataclasses import dataclass, field
from pathlib import Path
from typing import Iterable, Sequence

DEFAULT_ARTIFACT_NAME = "lint-test-reports"
MAX_FAILURE_MESSAGE = 300
MAX_MALFORMED_FILES = 5
MAX_ANNOTATIONS = 10


@dataclass(frozen=True)
class TestFailure:
    name: str
    message: str


@dataclass
class SuiteResult:
    name: str
    tests: int = 0
    failures: list[TestFailure] = field(default_factory=list)
    skipped: int = 0
    duration: float = 0.0

    @property
    def failed(self) -> int:
        return len(self.failures)

    @property
    def passed(self) -> int:
        return max(0, self.tests - self.failed - self.skipped)


@dataclass(frozen=True)
class MalformedReport:
    path: Path
    error: str


@dataclass
class Report:
    suites: list[SuiteResult] = field(default_factory=list)
    malformed: list[MalformedReport] = field(default_factory=list)
    files: list[Path] = field(default_factory=list)

    @property
    def tests(self) -> int:
        return sum(suite.tests for suite in self.suites)

    @property
    def failed(self) -> int:
        return sum(suite.failed for suite in self.suites)

    @property
    def skipped(self) -> int:
        return sum(suite.skipped for suite in self.suites)

    @property
    def passed(self) -> int:
        return max(0, self.tests - self.failed - self.skipped)

    @property
    def duration(self) -> float:
        return sum(suite.duration for suite in self.suites)

    @property
    def failures(self) -> list[TestFailure]:
        return [failure for suite in self.suites for failure in suite.failures]


def _as_float(value: str | None) -> float:
    if not value:
        return 0.0
    try:
        return max(0.0, float(value))
    except ValueError:
        return 0.0


def _collapse(text: str | None) -> str:
    return " ".join((text or "").split())


def _failure_message(element: ET.Element) -> str:
    message = _collapse(element.get("message"))
    if message:
        return message
    text = _collapse(element.text)
    if text:
        return text
    return _collapse(element.get("type")) or "Test failed without a message"


def _display_name(classname: str, name: str) -> str:
    if classname and name and not name.startswith(f"{classname}."):
        return f"{classname}.{name}"
    return name or classname or "(unnamed test)"


def _suite_from_element(
    element: ET.Element, fallback_name: str
) -> SuiteResult | None:
    testcases = element.findall("testcase")
    if not testcases:
        # Container <testsuite> elements only group nested suites; their
        # children are parsed separately and must not be counted twice.
        return None

    suite_name = element.get("name") or fallback_name
    suite = SuiteResult(name=suite_name)

    testcase_duration = 0.0
    for testcase in testcases:
        suite.tests += 1
        testcase_duration += _as_float(testcase.get("time"))

        status = (testcase.get("status") or "").lower()
        if testcase.find("skipped") is not None or status in {"skipped", "notrun"}:
            suite.skipped += 1
            continue

        failure_element = testcase.find("failure")
        if failure_element is None:
            failure_element = testcase.find("error")
        if failure_element is not None:
            suite.failures.append(
                TestFailure(
                    name=_display_name(
                        testcase.get("classname", "") or suite_name,
                        testcase.get("name", ""),
                    ),
                    message=_failure_message(failure_element),
                )
            )

    suite.duration = _as_float(element.get("time")) or testcase_duration
    return suite


def parse_report_file(path: Path) -> list[SuiteResult]:
    """Parse one JUnit XML file into suites.

    Raises ``ET.ParseError`` or ``OSError`` so the caller can report a broken
    report without aborting the remaining files.
    """
    root = ET.parse(path).getroot()
    suites = [
        suite
        for element in root.iter("testsuite")
        if (suite := _suite_from_element(element, path.stem)) is not None
    ]

    # A few tools emit <testcase> directly under <testsuites>; support that
    # shape rather than silently reporting an empty run.
    if not suites and root.findall("testcase"):
        wrapper = ET.Element("testsuite", {"name": path.stem})
        for testcase in root.findall("testcase"):
            wrapper.append(testcase)
        fallback = _suite_from_element(wrapper, path.stem)
        if fallback is not None:
            suites.append(fallback)

    return suites


def iter_xml_files(paths: Iterable[str | Path]) -> Iterable[Path]:
    seen: set[Path] = set()
    for raw_path in paths:
        path = Path(raw_path)
        if path.is_dir():
            candidates = sorted(path.rglob("*.xml"))
        elif path.is_file() and path.suffix.lower() == ".xml":
            candidates = [path]
        else:
            continue
        for candidate in candidates:
            resolved = candidate.resolve()
            if resolved not in seen:
                seen.add(resolved)
                yield candidate


def collect_results(paths: Sequence[str | Path]) -> Report:
    report = Report()
    for path in iter_xml_files(paths):
        report.files.append(path)
        try:
            report.suites.extend(parse_report_file(path))
        except (ET.ParseError, OSError) as error:
            report.malformed.append(MalformedReport(path=path, error=str(error)))
    return report


def format_duration(seconds: float) -> str:
    if seconds < 0.01:
        return f"{seconds * 1000:.0f}ms"
    if seconds < 60:
        return f"{seconds:.2f}s"
    minutes, remaining = divmod(seconds, 60)
    return f"{int(minutes)}m {remaining:04.1f}s"


def _markdown_text(text: str, limit: int | None = None) -> str:
    collapsed = _collapse(text)
    if limit is not None and len(collapsed) > limit:
        collapsed = f"{collapsed[: limit - 3].rstrip()}..."
    return html.escape(collapsed).replace("|", "\\|")


def _code_text(text: str) -> str:
    return _markdown_text(text).replace("`", "'")


def _summary_heading(report: Report) -> str:
    if report.tests == 0:
        return "## ⚪ Test results: no test cases found"
    if report.failed:
        details = [f"{report.failed} failed", f"{report.passed} passed"]
        if report.skipped:
            details.append(f"{report.skipped} skipped")
        return f"## ❌ Test results: {', '.join(details)}"
    if report.skipped:
        return (
            f"## ✅ Test results: {report.passed} passed, "
            f"{report.skipped} skipped"
        )
    return f"## ✅ Test results: all {report.passed} tests passed"


def _status_label(report: Report) -> str:
    if report.tests == 0:
        return "⚪ Empty"
    if report.failed:
        return "❌ Failed"
    return "✅ Passed"



def render_summary(
    report: Report,
    *,
    artifact_name: str = DEFAULT_ARTIFACT_NAME,
    max_failures: int = 20,
) -> str:
    lines = [_summary_heading(report), ""]

    if report.malformed:
        count = len(report.malformed)
        lines.append(
            f"> **Warning:** {count} JUnit XML file(s) could not be parsed; "
            "the totals below exclude them."
        )
        lines.append("")
        for item in report.malformed[:MAX_MALFORMED_FILES]:
            lines.append(
                f"> - `{_code_text(str(item.path))}`: "
                f"{_markdown_text(item.error, 200)}"
            )
        if count > MAX_MALFORMED_FILES:
            lines.append(f"> - ...and {count - MAX_MALFORMED_FILES} more")
        lines.append("")

    lines.extend(
        [
            "| Result | Tests | Passed | Failed | Skipped | Duration |",
            "| :--- | ---: | ---: | ---: | ---: | ---: |",
            (
                f"| {_status_label(report)} "
                f"| {report.tests} | {report.passed} | {report.failed} "
                f"| {report.skipped} | {format_duration(report.duration)} |"
            ),
            "",
        ]
    )

    if report.tests == 0:
        lines.append(
            "No JUnit XML test cases were found. If the test task failed before "
            "producing reports, check the Gradle step above."
        )
        lines.append("")
    elif report.suites:
        lines.extend(
            [
                "| Suite | Tests | Passed | Failed | Skipped | Duration |",
                "| :--- | ---: | ---: | ---: | ---: | ---: |",
            ]
        )
        for suite in sorted(report.suites, key=lambda item: item.name.lower()):
            lines.append(
                f"| `{_code_text(suite.name)}` | {suite.tests} | {suite.passed} "
                f"| {suite.failed} | {suite.skipped} "
                f"| {format_duration(suite.duration)} |"
            )
        lines.append("")

    failures = report.failures
    if failures:
        lines.extend(
            [
                "### Failed tests",
                "",
                "| Test | Failure |",
                "| :--- | :--- |",
            ]
        )
        for failure in failures[:max_failures]:
            lines.append(
                f"| `{_code_text(failure.name)}` "
                f"| {_markdown_text(failure.message, MAX_FAILURE_MESSAGE)} |"
            )
        if len(failures) > max_failures:
            lines.append(
                f"| ... | {len(failures) - max_failures} more failure(s); "
                f"see the `{_code_text(artifact_name)}` artifact. |"
            )
        lines.append("")

    lines.append(
        f"Detailed HTML and XML reports are available in the "
        f"**{_markdown_text(artifact_name)}** workflow artifact."
    )
    if report.files:
        lines.append("")
        lines.append(f"Parsed {len(report.files)} JUnit XML file(s).")
    lines.append("")

    return "\n".join(lines)


def _annotation_property(value: str) -> str:
    return (
        value.replace("%", "%25")
        .replace("\r", "%0D")
        .replace("\n", "%0A")
        .replace(":", "%3A")
        .replace(",", "%2C")
    )


def _annotation_data(value: str) -> str:
    return value.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A")


def render_annotations(report: Report, limit: int = MAX_ANNOTATIONS) -> str:
    lines = []
    for failure in report.failures[:limit]:
        title = f"Test failed: {failure.name}"
        message = _collapse(failure.message)[:MAX_FAILURE_MESSAGE] or "Test failed"
        lines.append(
            f"::error title={_annotation_property(title)}::"
            f"{_annotation_data(message)}"
        )
    return "\n".join(lines)


def write_summary(markdown: str, summary_file: str | Path | None) -> None:
    if not summary_file:
        return
    path = Path(summary_file)
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("a", encoding="utf-8") as handle:
        handle.write(markdown)
        if not markdown.endswith("\n"):
            handle.write("\n")


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description="Render JUnit XML test results into a GitHub Actions job summary."
    )
    parser.add_argument(
        "paths",
        nargs="+",
        help="JUnit XML files or directories to search recursively.",
    )
    parser.add_argument(
        "--summary-file",
        default=os.environ.get("GITHUB_STEP_SUMMARY"),
        help="Markdown destination (defaults to $GITHUB_STEP_SUMMARY).",
    )
    parser.add_argument(
        "--artifact-name",
        default=DEFAULT_ARTIFACT_NAME,
        help="Workflow artifact that contains the detailed reports.",
    )
    parser.add_argument(
        "--max-failures",
        type=int,
        default=20,
        help="Maximum number of failed tests listed in the summary.",
    )
    parser.add_argument(
        "--annotate",
        action="store_true",
        help="Emit GitHub check annotations for the first failed tests.",
    )
    return parser


def main(argv: Sequence[str] | None = None) -> int:
    args = build_parser().parse_args(argv)
    report = collect_results(args.paths)

    markdown = render_summary(
        report,
        artifact_name=args.artifact_name,
        max_failures=max(0, args.max_failures),
    )
    if args.annotate:
        annotations = render_annotations(report)
        if annotations:
            print(annotations)
    print(markdown, end="")
    write_summary(markdown, args.summary_file)

    # Test failures remain the Gradle step's responsibility. A malformed report
    # is different: it means the summary is incomplete and should be visible.
    return 1 if report.malformed else 0


if __name__ == "__main__":
    sys.exit(main())
