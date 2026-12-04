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

## Version bumps

`versionCode` and `versionName` live in `app/build.gradle` under
`defaultConfig`.

- Increment `versionCode` by **1 for every upload to Play Console**. It must
  never be reused or decreased, even if an upload is rejected.
- Use a human-readable `versionName` (for example `1.0`, `1.1`, `1.2.3`).
- Bump both values in the same pull request that prepares the release.
- After the signed AAB is produced, confirm the version reported by
  `bundletool`/Play Console matches the values in the repository.
- Tag the released commit (for example `v1.1`) only after the AAB has been
  verified.

Example:

```groovy
defaultConfig {
    versionCode 2
    versionName "1.1"
}
```

## Pre-upload checklist

1. Run the full test suite:

   ```bash
   ./gradlew test
   ```

2. Run the release-signing configuration checks without secrets:

   ```bash
   bash scripts/test-release-signing-config.sh
   ```

3. Build the unsigned validation artifacts (R8 path):

   ```bash
   ./gradlew :app:assembleRelease :app:bundleRelease
   ```

4. Build the signed AAB with the four signing variables and
   `-PrequireReleaseSigning=true`.
5. Verify `app/build/outputs/mapping/release/mapping.txt` exists and retain it
   with the release artifacts so R8 stack traces can be deobfuscated.
6. Confirm the AAB in App Bundle Explorer: `targetSdk 36`, 64-bit support,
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
