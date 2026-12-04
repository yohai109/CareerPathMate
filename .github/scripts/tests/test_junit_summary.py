#!/usr/bin/env python3
"""Tests for the JUnit XML summary used by CI (#29)."""

from __future__ import annotations

import contextlib
import io
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPTS_DIR = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(SCRIPTS_DIR))

import junit_summary  # noqa: E402


PASSING_REPORT = """\
<?xml version="1.0" encoding="UTF-8"?>
<testsuites>
  <testsuite name="com.example.FastTest" tests="2" failures="0" errors="0"
             skipped="0" time="1.50">
    <testcase classname="com.example.FastTest" name="adds" time="0.50"/>
    <testcase classname="com.example.FastTest" name="subtracts" time="1.00"/>
  </testsuite>
  <testsuite name="com.example.SlowTest" tests="2" failures="0" errors="0"
             skipped="1" time="2.25">
    <testcase classname="com.example.SlowTest" name="waits" time="2.00"/>
    <testcase classname="com.example.SlowTest" name="isSkipped" time="0.00">
      <skipped message="not supported here"/>
    </testcase>
  </testsuite>
</testsuites>
"""


FAILING_REPORT = """\
<?xml version="1.0" encoding="UTF-8"?>
<testsuite name="com.example.CheckoutTest" tests="4" failures="1" errors="1"
           skipped="1" time="3.75">
  <testcase classname="com.example.CheckoutTest" name="passes" time="0.25"/>
  <testcase classname="com.example.CheckoutTest" name="rejectsBadCard" time="0.50">
    <failure message="expected decline but got approval" type="java.lang.AssertionError">stack trace</failure>
  </testcase>
  <testcase classname="com.example.CheckoutTest" name="retriesNetwork" time="1.00">
    <error message="connection reset | retry exhausted" type="java.io.IOException">stack trace</error>
  </testcase>
  <testcase classname="com.example.CheckoutTest" name="disabled" time="0.00">
    <skipped/>
  </testcase>
</testsuite>
"""


class SummaryTest(unittest.TestCase):
    def setUp(self) -> None:
        self.temp_dir = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp_dir.cleanup)
        self.root = Path(self.temp_dir.name)

    def write(self, name: str, contents: str) -> Path:
        path = self.root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(contents, encoding="utf-8")
        return path

    def run_main(self, *args: str) -> tuple[int, str]:
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            status = junit_summary.main(list(args))
        return status, output.getvalue()

    def test_passing_report_shows_totals_suites_and_durations(self) -> None:
        self.write("TEST-passing.xml", PASSING_REPORT)

        report = junit_summary.collect_results([self.root])

        self.assertEqual(report.tests, 4)
        self.assertEqual(report.passed, 3)
        self.assertEqual(report.failed, 0)
        self.assertEqual(report.skipped, 1)
        self.assertAlmostEqual(report.duration, 3.75)

        markdown = junit_summary.render_summary(report)
        self.assertIn("## ✅ Test results: 3 passed, 1 skipped", markdown)
        self.assertIn("| `com.example.FastTest` | 2 | 2 | 0 | 0 | 1.50s |", markdown)
        self.assertIn("| `com.example.SlowTest` | 2 | 1 | 0 | 1 | 2.25s |", markdown)
        self.assertNotIn("### Failed tests", markdown)

    def test_failing_report_shows_failure_names_and_messages(self) -> None:
        self.write("TEST-failing.xml", FAILING_REPORT)

        report = junit_summary.collect_results([self.root])
        markdown = junit_summary.render_summary(report)

        self.assertEqual(report.tests, 4)
        self.assertEqual(report.failed, 2)
        self.assertEqual(report.passed, 1)
        self.assertEqual(report.skipped, 1)
        self.assertIn("## ❌ Test results: 2 failed, 1 passed, 1 skipped", markdown)
        self.assertIn("### Failed tests", markdown)
        self.assertIn("com.example.CheckoutTest.rejectsBadCard", markdown)
        self.assertIn("expected decline but got approval", markdown)
        self.assertIn("com.example.CheckoutTest.retriesNetwork", markdown)
        self.assertIn("connection reset \\| retry exhausted", markdown)

    def test_failed_tests_do_not_make_the_summary_command_fail(self) -> None:
        self.write("TEST-failing.xml", FAILING_REPORT)
        summary_file = self.root / "summary.md"

        status, output = self.run_main(
            str(self.root),
            "--summary-file",
            str(summary_file),
            "--annotate",
        )

        self.assertEqual(status, 0, "test failures are reported by Gradle, not this script")
        self.assertIn("## ❌ Test results", output)
        self.assertIn("::error title=Test failed%3A", output)
        self.assertIn("2 failed", summary_file.read_text(encoding="utf-8"))

    def test_empty_results_are_reported_without_failing_the_script(self) -> None:
        summary_file = self.root / "summary.md"

        status, output = self.run_main(str(self.root), "--summary-file", str(summary_file))

        self.assertEqual(status, 0)
        self.assertIn("## ⚪ Test results: no test cases found", output)
        self.assertIn("No JUnit XML test cases were found.", output)
        self.assertIn("no test cases found", summary_file.read_text(encoding="utf-8"))

    def test_malformed_report_is_reported_and_marks_the_step_failed(self) -> None:
        self.write("TEST-broken.xml", "<testsuite><testcase></testsuite>")
        self.write("TEST-failing.xml", FAILING_REPORT)
        summary_file = self.root / "summary.md"

        report = junit_summary.collect_results([self.root])
        self.assertEqual(len(report.malformed), 1)
        self.assertEqual(report.failed, 2)

        status, output = self.run_main(str(self.root), "--summary-file", str(summary_file))

        self.assertEqual(status, 1)
        self.assertIn("could not be parsed", output)
        self.assertIn("TEST-broken.xml", output)
        self.assertIn("2 failed", output)
        self.assertIn("TEST-broken.xml", summary_file.read_text(encoding="utf-8"))

    def test_missing_directory_is_treated_as_empty_not_malformed(self) -> None:
        report = junit_summary.collect_results([self.root / "does-not-exist"])

        self.assertEqual(report.files, [])
        self.assertEqual(report.malformed, [])
        self.assertEqual(report.tests, 0)

    def test_summary_lists_at_most_the_requested_number_of_failures(self) -> None:
        testcases = "".join(
            f'<testcase classname="com.example.ManyTest" name="fails{i}">'
            f'<failure message="failure {i}"/></testcase>'
            for i in range(5)
        )
        self.write(
            "TEST-many.xml",
            f'<testsuite name="com.example.ManyTest" time="0.10">{testcases}</testsuite>',
        )

        report = junit_summary.collect_results([self.root])
        markdown = junit_summary.render_summary(report, max_failures=2)

        self.assertEqual(report.failed, 5)
        self.assertIn("com.example.ManyTest.fails0", markdown)
        self.assertIn("com.example.ManyTest.fails1", markdown)
        self.assertNotIn("com.example.ManyTest.fails2", markdown)
        self.assertIn("3 more failure(s)", markdown)


if __name__ == "__main__":
    unittest.main()
