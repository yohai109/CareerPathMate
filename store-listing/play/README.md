# Play graphics

These are the upload-ready graphics for the Play Console listing described in
`docs/store-listing.md`.

| File | Size | Format | Purpose |
| --- | --- | --- | --- |
| `app-icon-512.png` | 512 × 512 | 32-bit PNG (8-bit RGBA) | Store icon, separate from the in-app launcher icon |
| `feature-graphic-1024x500.png` | 1024 × 500 | 24-bit PNG (8-bit RGB), no alpha | Play feature graphic |

## Provenance

- Both assets use the existing brand mark from
  `app/src/main/res/drawable/ic_launcher_foreground.xml`.
- The background is the launcher background color `#363F44`; the mark color is
  `#4EA97C`.
- The store icon enlarges the same mark within the square, because Play shows a
  separate 512 px icon rather than the adaptive launcher asset. It is not a
  different logo.
- The feature graphic contains only the brand mark, app name, tagline, and
  "Job application tracker for Android". It is not a UI screenshot or mockup.
- Text was rendered with DejaVu Sans Bold/Regular. No stock imagery, third-party
  logo, or invented UI was used.

## Screenshots

`store-listing/play/screenshots/` contains four real captures from a debug build of
the current app on an Android 14 (API 34) emulator at 1080 × 1920:

- `01-jobs-list-light.png`
- `02-job-details-light.png`
- `03-create-job-light.png`
- `04-jobs-list-dark.png`

The data is fictional demo data. No UI was mocked up, and the system bars are
left as captured. See `docs/store-listing.md` for the screen descriptions and
the remaining external upload gates.
