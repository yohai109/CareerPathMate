# Releasing Career Path Mate

This document covers the repository-side release process: signing, version
bumps, and the checks that must pass before an Android App Bundle (AAB) is
uploaded. Creating and storing the upload key, enrolling in Play App Signing,
and uploading to Play Console are maintainer actions outside this repository.

## Release signing

Release signing is **opt-in**. If none of the signing environment variables are
present, `assembleRelease` and `bundleRelease` produce unsigned artifacts so CI
and local validation still work. If any signing variable is present, all four
must be present, otherwise the build fails instead of silently producing an
unsigned release.

| Variable | Meaning |
| --- | --- |
| `KEYSTORE_FILE` | Path to the upload keystore. Relative paths are resolved from the repository root. |
| `KEYSTORE_PASSWORD` | Keystore password. |
| `KEY_ALIAS` | Upload key alias inside the keystore. |
| `KEY_PASSWORD` | Password for the upload key. |
| `REQUIRE_RELEASE_SIGNING` | Optional. When `true`, fail if the four signing variables are missing. `-PrequireReleaseSigning=true` has the same effect. |

Never commit a keystore, key, or password. `*.jks`, `*.keystore`, `*.p12`,
`local.properties`, and other local signing material are ignored by git.

### Local signed build

Keep the upload keystore outside the repository and pass credentials through the
environment for the single build invocation:

```bash
KEYSTORE_FILE=/secure/path/careerpathmate-upload.jks \
KEYSTORE_PASSWORD='...' \
KEY_ALIAS='...' \
KEY_PASSWORD='...' \
./gradlew :app:bundleRelease :app:assembleRelease -PrequireReleaseSigning=true
```

The AAB is written to `app/build/outputs/bundle/release/app-release.aab`, the APK
to `app/build/outputs/apk/release/app-release.apk`, and the R8 mapping to
`app/build/outputs/mapping/release/mapping.txt`.

### Unsigned validation build (CI default)

```bash
./gradlew :app:assembleRelease :app:bundleRelease
```

This is the path used by the `release-r8` CI job. It preserves R8 shrinking and
resource shrinking, and produces unsigned APK/AAB artifacts for validation.

### Signed CI build

The `release-signed` job is manual and opt-in. Run the **CI** workflow with
`sign_release` enabled after configuring these repository secrets:

- `KEYSTORE_BASE64` - base64-encoded upload keystore. The workflow decodes it to
  a temporary file and exports `KEYSTORE_FILE` for the build.
- `KEYSTORE_PASSWORD`
- `KEY_ALIAS`
- `KEY_PASSWORD`

The decoded keystore lives only on the ephemeral GitHub-hosted runner. The
workflow never uploads the keystore itself, only the signed build artifacts and
the R8 mapping. If signing is requested while secrets are missing, the job fails
with a clear error.

## Continuous integration

The `CI` workflow in `.github/workflows/ci.yml` has two release-related paths.

### Pull requests and main pushes

The `test` job sets up JDK 17 and Android SDK 36, then runs:

```bash
./gradlew lintDebug testDebugUnitTest
```

Lint is configured with `abortOnError true` and `checkReleaseBuilds true` in
`app/build.gradle`, so error-severity findings fail the job. The job uploads the
lint HTML/XML/SARIF reports and the unit-test reports as the
`lint-test-reports` workflow artifact, including when the checks fail.

The test job also renders a Markdown summary from the JUnit XML with
pass/fail/skip totals, per-suite durations, failed-test names and messages, and
check annotations. The summary step runs with `if: always()` so it appears even
when Gradle fails; the Gradle step still determines whether tests failed. The
summary parser and its own tests use only the Python standard library:

```bash
python3 -m unittest discover -s .github/scripts/tests -v
python3 .github/scripts/junit_summary.py app/build/test-results
```

The same job validates the release version before building. On pull requests,
`versionCode` may not decrease and `versionCode`/`versionName` must be bumped
together relative to the merge base. The one exception is the first release,
which may normalize its `versionName` from `1.0` to `1.0.0` while keeping
`versionCode 1`; see [Version bumps](#version-bumps). If neither value changes,
the check still passes, so ordinary PRs do not need a release bump. The check
has focused tests that run in the same job:

```bash
bash scripts/test-release-version.sh
```

### Main and tag release builds

`release-r8` runs after the checks on `main`/`master` and on tags matching
`v*`. It runs full release lint and builds the unsigned R8 validation artifacts:

```bash
./gradlew :app:lintRelease :app:assembleRelease :app:bundleRelease
```

It verifies `app/build/outputs/bundle/release/app-release.aab` and
`app/build/outputs/mapping/release/mapping.txt`, downloads the lint/test
reports from the `test` job, and uploads everything as `release-bundle`: the
APK, AAB, R8 mapping, and lint/test reports.

On a tag build the tag must match the repository version. For example, tag
`v1.0.0` requires `versionName "1.0.0"` in `app/build.gradle`.

### Manually triggered signed build

Run the `CI` workflow with `sign_release` enabled to use the `release-signed`
job. It waits for the `test` job, requires the signing secrets documented
below, verifies the signed APK, and uploads the signed AAB, APK, mapping, and
reports as `release-signed-artifacts`. Ordinary pushes, pull requests, and
manual runs with `sign_release` disabled never require signing secrets.

The workflow does not upload to Google Play. Adding `r0adkll/upload-google-play`
or equivalent requires Play Console access and a GitHub Environment with
authorized service-account credentials, which are not stored in this
repository; keep that as an explicit maintainer step until those credentials
exist.

## Version bumps

`versionCode` and `versionName` live in `app/build.gradle` under
`defaultConfig`.

- Increment `versionCode` by **1 for every upload to Play Console**. It must
  never be reused or decreased, even if an upload is rejected.
- Use a human-readable `versionName` (for example `1.0.0`, `1.1`, `1.2.3`).
- Bump both values in the same pull request that prepares the release. CI
  rejects a `versionName` change without a `versionCode` bump, a decreased
  `versionCode`, and a `versionCode` bump that leaves `versionName` unchanged.
  The only exception is the first-release normalization described below.
- After the signed AAB is produced, confirm the version reported by
  `bundletool`/Play Console matches the values in the repository.
- Tag the released commit (for example `v1.0.0`) only after the AAB has been
  verified. The tag must be `v` followed by the exact `versionName`; CI runs
  `scripts/check-release-version.sh` and fails a mismatched release tag.
- Run the check locally with `bash scripts/check-release-version.sh`. To
  compare against a base branch, pass it as `BASE_REF=origin/main`. Its
  focused tests run with `bash scripts/test-release-version.sh`.

### First release (1.0.0)

The repository starts at `versionCode 1` with `versionName "1.0"`, and no build
has been uploaded to Play Console. The intended first release is
`versionName "1.0.0"` and keeps `versionCode 1`:

- Google Play accepts `versionCode 1` for the first upload.
- Increasing to `versionCode 2` would imply an earlier upload that never
  happened and would burn a code that can never be reused.
- The version check therefore permits a one-time `versionName` normalization
  (`1.0` to `1.0.0`) while `versionCode` remains `1`. Any other
  `versionName` change still requires a `versionCode` bump, and after the
  first upload both values must move together as usual.

The first upload itself remains an external maintainer action. Tag `v1.0.0`
only after the signed AAB has been verified.

Example of a subsequent release:

```groovy
defaultConfig {
    versionCode 2
    versionName "1.0.1"
}
```

## Pre-upload checklist

1. Run the full lint and test suite:

   ```bash
   ./gradlew lintDebug testDebugUnitTest
   ```

2. Validate the release version and its focused tests:

   ```bash
   bash scripts/check-release-version.sh
   bash scripts/test-release-version.sh
   ```

3. Run the release-signing configuration checks without secrets:

   ```bash
   bash scripts/test-release-signing-config.sh
   ```

4. Build the unsigned validation artifacts (R8 path):

   ```bash
   ./gradlew :app:assembleRelease :app:bundleRelease
   ```

5. Build the signed AAB with the four signing variables and
   `-PrequireReleaseSigning=true`.
6. Verify `app/build/outputs/mapping/release/mapping.txt` exists and retain it
   with the release artifacts so R8 stack traces can be deobfuscated.
7. Confirm the AAB in App Bundle Explorer: `targetSdk 36`, 64-bit support,
   16 KB page-size compatibility, and no unexpected native libraries.

## External blockers (not handled by this repository)

The following tasks require maintainer access to Google Play and secure key
custody. They are **not** claimed complete by the repository changes:

- Create the upload keystore outside the repository and back it up securely.
- Enroll the app in Play App Signing and record the upload certificate
  SHA-256.
- Upload the signed AAB to an internal-testing track and install it on a test
  device.
- Configure the Play Console app and complete the remaining store listing,
  policy, and review requirements.
- Rotate or recover the upload key if it is lost; Play App Signing recovery is
  a Google Play process, not a Gradle or CI task.
