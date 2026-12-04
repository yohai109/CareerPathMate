#!/usr/bin/env bash
#
# Validates the release-signing configuration contract without using any real
# signing credentials. The "complete" case below points KEYSTORE_FILE at an
# empty temporary file only to prove the configuration path is selected; it
# never creates a key, signs an artifact, or persists a secret.
set -euo pipefail

SCRIPT_DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
REPO_ROOT=$(cd -- "${SCRIPT_DIR}/.." && pwd)
cd "${REPO_ROOT}"

GRADLE_TASK=":app:verifyReleaseSigningConfiguration"
NO_SIGNING_ENV=(
    env
    -u KEYSTORE_FILE
    -u KEYSTORE_PASSWORD
    -u KEY_ALIAS
    -u KEY_PASSWORD
    -u REQUIRE_RELEASE_SIGNING
)

pass() {
    printf 'PASS: %s\n' "$1"
}

fail() {
    printf 'FAIL: %s\n' "$1" >&2
    exit 1
}

run_unexpected_failure() {
    local description=$1
    shift
    local output status

    set +e
    output=$("$@" 2>&1)
    status=$?
    set -e

    if [[ ${status} -eq 0 ]]; then
        printf '%s\n' "${output}" >&2
        fail "${description} (build unexpectedly succeeded)"
    fi
    printf '%s' "${output}"
}

# 1. No signing environment variables: unsigned release builds remain valid.
output=$("${NO_SIGNING_ENV[@]}" ./gradlew --console=plain -q "${GRADLE_TASK}")
grep -q 'releaseSigningConfigured=false' <<<"${output}" \
    || fail "no-secret configuration should report releaseSigningConfigured=false"
pass "no signing secrets leaves the release build unsigned"

# 2. Explicitly requiring signing with no secrets must fail clearly.
output=$(run_unexpected_failure \
    "requireReleaseSigning without secrets" \
    "${NO_SIGNING_ENV[@]}" REQUIRE_RELEASE_SIGNING=true \
    ./gradlew --console=plain -q "${GRADLE_TASK}")
grep -q 'Release signing was explicitly requested but is missing' <<<"${output}" \
    || fail "required-signing failure did not explain the missing credentials"
pass "explicitly required signing fails clearly when secrets are absent"

# 3. A partially configured signing environment is rejected instead of
#    silently producing an unsigned artifact.
output=$(run_unexpected_failure \
    "partial signing configuration" \
    "${NO_SIGNING_ENV[@]}" KEYSTORE_PASSWORD=test-only \
    ./gradlew --console=plain -q "${GRADLE_TASK}")
grep -q 'Incomplete release signing configuration' <<<"${output}" \
    || fail "partial-signing failure did not explain the missing values"
pass "partial signing configuration is rejected"

# 4. All variables present but an unusable KEYSTORE_FILE fails clearly.
output=$(run_unexpected_failure \
    "missing keystore file" \
    "${NO_SIGNING_ENV[@]}" \
    KEYSTORE_FILE="${REPO_ROOT}/build/does-not-exist.jks" \
    KEYSTORE_PASSWORD=test-only \
    KEY_ALIAS=test-only \
    KEY_PASSWORD=test-only \
    ./gradlew --console=plain -q "${GRADLE_TASK}")
grep -q 'KEYSTORE_FILE does not point to a readable keystore file' <<<"${output}" \
    || fail "unusable keystore path did not produce a clear error"
pass "unusable keystore path fails clearly"

# 5. Complete credentials select the signing configuration. This uses an empty
#    temporary file, not a key, and only asks Gradle to report its state.
tmp_dir=$(mktemp -d)
trap 'rm -rf "${tmp_dir}"' EXIT
: >"${tmp_dir}/placeholder.jks"
output=$("${NO_SIGNING_ENV[@]}" \
    KEYSTORE_FILE="${tmp_dir}/placeholder.jks" \
    KEYSTORE_PASSWORD=test-only \
    KEY_ALIAS=test-only \
    KEY_PASSWORD=test-only \
    ./gradlew --console=plain -q "${GRADLE_TASK}")
grep -q 'releaseSigningConfigured=true' <<<"${output}" \
    || fail "complete signing environment should select the signing configuration"
pass "complete signing environment selects the signing configuration"

# 6. Never commit a key or keystore.
tracked_keys=$(git ls-files -- '*.jks' '*.keystore' '*.p12')
if [[ -n "${tracked_keys}" ]]; then
    printf '%s\n' "${tracked_keys}" >&2
    fail "a keystore or key file is tracked by git"
fi
pass "no keystore or key files are tracked by git"

printf 'All release signing configuration checks passed.\n'
