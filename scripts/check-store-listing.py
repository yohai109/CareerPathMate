#!/usr/bin/env python3
"""Validate the repository-side Play Store listing package.

Checks the copy limits, PNG dimensions/color type, and expected links. Network
access is opt-in with --check-links so the default run stays deterministic.
Screenshots are intentionally absent until they can be captured from a real
device; their absence is reported as an external gate, not a failure.
"""

from __future__ import annotations

import argparse
import struct
import sys
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DOC = ROOT / "docs" / "store-listing.md"
ICON = ROOT / "store-listing" / "play" / "app-icon-512.png"
FEATURE = ROOT / "store-listing" / "play" / "feature-graphic-1024x500.png"

EXPECTED_LINKS = (
    "https://github.com/yohai109/CareerPathMate",
    "https://github.com/yohai109/CareerPathMate/issues",
    "https://yohai109.github.io/CareerPathMate/privacy/",
)
MAX_ICON_BYTES = 1 * 1024 * 1024
MAX_FEATURE_BYTES = 15 * 1024 * 1024


def fail(message: str) -> None:
    print(f"FAIL: {message}", file=sys.stderr)
    raise SystemExit(1)


def read_doc() -> str:
    if not DOC.is_file():
        fail(f"missing {DOC.relative_to(ROOT)}")
    return DOC.read_text(encoding="utf-8")


def extract_copy(doc: str, heading: str) -> str:
    marker = f"### {heading}"
    start = doc.find(marker)
    if start < 0:
        fail(f"missing section: {heading}")
    fence = doc.find("```text\n", start)
    if fence < 0:
        fail(f"missing text block after: {heading}")
    body_start = fence + len("```text\n")
    fence_end = doc.find("\n```", body_start)
    if fence_end < 0:
        fail(f"unclosed text block after: {heading}")
    return doc[body_start:fence_end]


def png_info(path: Path) -> tuple[int, int, int, int, int]:
    if not path.is_file():
        fail(f"missing {path.relative_to(ROOT)}")
    data = path.read_bytes()
    if not data.startswith(b"\x89PNG\r\n\x1a\n"):
        fail(f"{path.relative_to(ROOT)} is not a PNG")
    if data[12:16] != b"IHDR":
        fail(f"{path.relative_to(ROOT)} has no IHDR chunk")
    width, height, bit_depth, color_type = struct.unpack(">IIBB", data[16:26])
    return width, height, bit_depth, color_type, len(data)


def check_copy(doc: str) -> None:
    title = extract_copy(doc, "App title").strip()
    short = extract_copy(doc, "Short description").strip()
    full = extract_copy(doc, "Full description").strip()

    if len(title) > 30:
        fail(f"title is {len(title)} characters; Play allows 30")
    if len(short) > 80:
        fail(f"short description is {len(short)} characters; Play allows 80")
    if len(full) > 4000:
        fail(f"full description is {len(full)} characters; Play allows 4,000")
    if not title:
        fail("title is empty")
    if not short:
        fail("short description is empty")
    if not full:
        fail("full description is empty")

    print(f"title: {len(title)}/30 characters")
    print(f"short description: {len(short)}/80 characters")
    print(f"full description: {len(full):,}/4,000 characters")


def check_graphics() -> None:
    width, height, depth, color_type, size = png_info(ICON)
    if (width, height) != (512, 512):
        fail(f"app icon is {width}x{height}; expected 512x512")
    if depth != 8 or color_type != 6:
        fail(
            "app icon must be 32-bit PNG (8-bit RGBA); "
            f"found bit depth {depth}, color type {color_type}"
        )
    if size > MAX_ICON_BYTES:
        fail(f"app icon is {size} bytes; Play allows at most 1 MiB")
    print(f"app icon: {width}x{height}, 8-bit RGBA, {size:,} bytes")

    width, height, depth, color_type, size = png_info(FEATURE)
    if (width, height) != (1024, 500):
        fail(f"feature graphic is {width}x{height}; expected 1024x500")
    if depth != 8 or color_type not in (2,):
        fail(
            "feature graphic must be 24-bit RGB PNG with no alpha; "
            f"found bit depth {depth}, color type {color_type}"
        )
    if size > MAX_FEATURE_BYTES:
        fail(f"feature graphic is {size} bytes; Play allows at most 15 MiB")
    print(f"feature graphic: {width}x{height}, 8-bit RGB, no alpha, {size:,} bytes")

    screenshot_dirs = (
        ROOT / "store-listing" / "play",
        ROOT / "store-listing" / "play" / "screenshots",
    )
    screenshots = sorted(
        path
        for directory in screenshot_dirs
        if directory.is_dir()
        for path in directory.glob("*")
        if path.suffix.lower() in {".png", ".jpg", ".jpeg"}
        and path.name not in {ICON.name, FEATURE.name}
    )
    if screenshots:
        for path in screenshots:
            if path.suffix.lower() == ".png":
                w, h, _, _, _ = png_info(path)
                if not (320 <= w <= 3840 and 320 <= h <= 3840):
                    fail(f"{path.name} is outside Play's 320-3,840 px bounds")
                if abs(w / h - 9 / 16) > 0.01 and abs(w / h - 16 / 9) > 0.01:
                    fail(f"{path.name} is not 16:9 or 9:16")
        print(f"screenshots: {len(screenshots)} image(s) present")
    else:
        print("screenshots: absent (external gate; capture from a real app build)")


def check_links(check_network: bool) -> None:
    doc = read_doc()
    missing = [url for url in EXPECTED_LINKS if url not in doc]
    if missing:
        fail("missing link(s) in docs/store-listing.md: " + ", ".join(missing))
    if not check_network:
        print("links: present (pass --check-links to fetch them)")
        return
    for url in EXPECTED_LINKS:
        request = urllib.request.Request(url, headers={"User-Agent": "CareerPathMate-listing-check"})
        try:
            with urllib.request.urlopen(request, timeout=20) as response:
                status = response.status
        except urllib.error.HTTPError as error:
            fail(f"{url} returned HTTP {error.code}")
        except urllib.error.URLError as error:
            fail(f"{url} could not be reached: {error.reason}")
        if status != 200:
            fail(f"{url} returned HTTP {status}")
        print(f"link: HTTP {status} {url}")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--check-links",
        action="store_true",
        help="fetch the website, support, and privacy URLs",
    )
    args = parser.parse_args()

    doc = read_doc()
    check_copy(doc)
    check_graphics()
    check_links(args.check_links)
    print("Store listing checks passed.")


if __name__ == "__main__":
    main()
