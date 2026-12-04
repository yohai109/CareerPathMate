# Play Store listing package

Repository-side metadata, graphics, and real screenshots for Google Play issue
[#49](https://github.com/yohai109/CareerPathMate/issues/49). This package does not
create or submit a Play Console listing. The Play Console app entry, pricing,
country availability, declarations, screenshot upload, and final preview are
external maintainer actions.

## Listing identity

| Field | Value |
| --- | --- |
| Package name | `com.yohai.careerpathmate` |
| Default language | English (United States) |
| App title | CareerPathMate |
| Suggested category | Productivity |
| Version prepared | `1.0.0` (`versionCode 1`) |
| Minimum Android | Android 8.0 (API 26) |

The title matches the shipped launcher label in
`app/src/main/res/values/strings.xml`.

## English (United States) listing copy

### App title — 14 / 30 characters

```text
CareerPathMate
```

### Short description — 77 / 80 characters

```text
Track job applications, steps, statuses, and notes in one job-search tracker.
```

### Full description — 1,795 / 4,000 characters

```text
CareerPathMate is a job-application tracker for Android that helps you keep your job search organized from first application to final decision.

TRACK EVERY APPLICATION
• Save company name, contact, description, status, and work location.
• Use clear statuses for ongoing, old, accepted, and rejected applications.
• Search by company name and filter by status or location.
• Open a job to review its details and every step in one place.

PLAN EACH STEP
• Break an application into steps such as interviews, follow-ups, and offers.
• Give each step a name, date, status, and on-site or remote location.
• Mark steps as done, current, or future to see where you are.
• Add, edit, or delete steps from the job details screen.

QUICK ACTIONS
• Long-press a job or step for quick actions.
• Archive old applications or change a job's status.
• Delete a job after confirmation, or delete a step with an undo option.

YOUR DATA, YOUR CHOICE
• Use guest mode without an account. Guest jobs stay on your device.
• Optionally sign in with Google or email and password.
• Signed-in workspace jobs sync across devices through Supabase.
• Local changes are saved first and retried when a connection is available.
• Review conflicts when the same item changed on another device.
• Export the open workspace as a JSON backup, or restore an earlier backup.
• Signed-in accounts can export synced data and permanently delete the account.

BUILT FOR EVERYDAY USE
• Light and dark themes follow your system setting.
• English and Hebrew interfaces.
• No third-party advertising, analytics, or crash-reporting SDKs.
• Android 8.0 and newer.

CareerPathMate is designed for people who want a clear, practical record of their job search. Create your first job, add the next step, and keep your progress in one place.
```

Every statement above maps to shipped code or the live privacy policy:

- Job fields and statuses: `JobEntity`, `JobUiModel`.
- Steps, dates, statuses, and locations: `JobStepEntity`, `JobStepUiModel`.
- Search by company and status/location filters: `JobListViewModel`.
- Long-press actions, archive/delete confirmation, and undo:
  `JobLongClickDialog`, `StepLongClickDialog`, `DeleteWithUndo`.
- Guest local storage, optional Google/email sign-in, Supabase sync, conflict
  review, local backup/restore, account export, and account deletion:
  `docs/privacy/index.html`, `docs/local-backup.md`, and the account/sync code.
- Light/dark themes and English/Hebrew resources: `values-night`, `values-iw`,
  and `locales_config.xml`.
- No third-party advertising, analytics, or crash-reporting SDKs: privacy policy section 8.

No price, country list, target age group, rating, download count, award, or
"best/free" claim is included. Those are owner or Play Console decisions.

## Contact, website, and policy links

| Play Console field | Value |
| --- | --- |
| Contact email | `yohai109@gmail.com` |
| Website | `https://github.com/yohai109/CareerPathMate` |
| Support URL | `https://github.com/yohai109/CareerPathMate/issues` |
| Privacy policy URL | `https://yohai109.github.io/CareerPathMate/privacy/` |

The privacy URL is the live, published policy and is also the URL used by the
app (`privacy_policy_url` in `strings.xml`). The repository has no separate
marketing site: `docs/index.html` redirects to the privacy policy, so the GitHub
repository is used as the website and the issue tracker as the support channel.
A branded support page would be an owner enhancement, not a requirement for
this package.

Suggested discovery tags, to be selected from whatever values Play Console
offers at submission time: `job search`, `career`, `productivity`, `organizer`.

## Graphics

| File | Size | Format | Notes |
| --- | --- | --- | --- |
| `store-listing/play/app-icon-512.png` | 512 × 512 | 32-bit PNG (8-bit RGBA) | Opaque `#363F44` background; same briefcase/path mark and `#4EA97C` accent as the launcher adaptive icon, enlarged for the separate store asset. |
| `store-listing/play/feature-graphic-1024x500.png` | 1024 × 500 | 24-bit PNG (8-bit RGB), no alpha | Brand graphic only: mark, app name, tagline, and "Job application tracker for Android". No UI mockup and no invented capability. |

Both were rendered from the existing
`app/src/main/res/drawable/ic_launcher_foreground.xml` vector paths and the app's
launcher colors. The feature graphic uses DejaVu Sans Bold/Regular and the brand
colors `#363F44` and `#4EA97C`. See `store-listing/play/README.md` for the asset
inventory.

The 512 × 512 icon is intentionally separate from the in-app launcher icon and
is not a copy of a stock icon. The feature graphic is not a screenshot and does
not imply a feature the app does not ship.

## Screenshots

These are real captures from a debug build of the current app running on an
Android 14 (API 34) emulator at 1080 × 1920. They use fictional demo data only;
no real person's information is shown. System status and navigation bars are
left as captured, and no UI was mocked up or edited.

| File | Screen | Theme |
| --- | --- | --- |
| `store-listing/play/screenshots/01-jobs-list-light.png` | Jobs list with four demo applications and their statuses | Light |
| `store-listing/play/screenshots/02-job-details-light.png` | Job details with contact, description, location, and four steps | Light |
| `store-listing/play/screenshots/03-create-job-light.png` | Create new Job form with demo values | Light |
| `store-listing/play/screenshots/04-jobs-list-dark.png` | Jobs list in the app's dark theme | Dark |

All four are 1080 × 1920 (9:16), inside Play's 320–3,840 px bounds. The set
covers the screens named in issue #49: jobs list, job details, create job, and
dark mode. Re-check them against the uploaded build before submission. Optional
7-inch and 10-inch tablet screenshots, a promo video, and a Hebrew listing remain
optional.

## Play Console-only settings and declarations

These are not decided or claimed by this repository package:

- Create the Play Console app entry for `com.yohai.careerpathmate` with English
  (United States) as the default language.
- Choose **free or paid**. The repository does not state a price, and this
  package does not choose one.
- Choose target countries and complete the US export declaration and consent.
- Complete **App content**: target audience (#46), content rating (#45), ads
  (#47), Data safety (#44), and remaining declarations (#48). The recommended
  18+ adult audience in #46 is still an owner decision; this package does not
  make it.
- Provide reviewer access notes. No credentials are required: the app opens in
  guest mode and account sign-in is optional.
- Preview the listing and fix every Play Console warning.

## Validation

Commands run from the repository root:

```bash
# Copy limits, PNG headers, expected links, and screenshot gate
python3 scripts/check-store-listing.py --check-links

# App checks (no source changes were required for this package)
./gradlew lintDebug testDebugUnitTest
```

Verified results:

```text
title: 14/30 characters
short description: 77/80 characters
full description: 1,795/4,000 characters
app icon: 512x512, 8-bit RGBA, 9,828 bytes
feature graphic: 1024x500, 8-bit RGB, no alpha, 28,375 bytes
screenshots: 4 image(s) present
link: HTTP 200 https://github.com/yohai109/CareerPathMate
link: HTTP 200 https://github.com/yohai109/CareerPathMate/issues
link: HTTP 200 https://yohai109.github.io/CareerPathMate/privacy/
```

`scripts/check-store-listing.py` reads the copy blocks from this file, so the
character counts above are checked against the text that will be pasted into
Play Console. The image sizes shown are byte sizes and will change only if the
assets are regenerated.

## External blockers still open

- No Play Console access in this environment: the app entry, listing fields,
  free/paid choice, countries, export declaration, declarations, screenshot
  upload, preview, and submission are all outstanding.
- Owner decisions remain for pricing and target audience (#46). Do not infer
  either from this package.
- Optional Hebrew listing, tablet screenshots, and promo video are not included.
- Play Console warnings cannot be checked until the listing exists there.
