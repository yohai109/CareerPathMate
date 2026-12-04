#!/usr/bin/env bash
#
# Focused tests for scripts/check-release-version.sh. They run against a
# throwaway git repository so the real app/build.gradle and tag history are
# never modified.
set -euo pipefail

SCRIPT_DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
REPO_ROOT=$(cd -- "${SCRIPT_DIR}/.." && pwd)
CHECK_SCRIPT="${REPO_ROOT}/scripts/check-release-version.sh"

tmp_dir=$(mktemp -d)
trap 'rm -rf "${tmp_dir}"' EXIT

fixture="${tmp_dir}/repo"
mkdir -p "${fixture}/app" "${fixture}/scripts"
cp "${CHECK_SCRIPT}" "${fixture}/scripts/check-release-version.sh"

git -C "${fixture}" init -q
git -C "${fixture}" config user.email "release-version-test@example.invalid"
git -C "${fixture}" config user.name "Release Version Test"
git -C "${fixture}" config commit.gpgsign false

write_version() {
    local code=$1
    local name=$2

    cat >"${fixture}/app/build.gradle" <<EOF
android {
    defaultConfig {
        versionCode ${code}
        versionName "${name}"
    }
}
EOF
}

run_check() {
    local description=$1
    shift

    (cd "${fixture}" && "$@")
}

pass() {
    printf 'PASS: %s\n' "$1"
}

fail() {
    printf 'FAIL: %s\n' "$1" >&2
    exit 1
}

expect_pass() {
    local description=$1
    shift

    local output
    if ! output=$(run_check "${description}" "$@" 2>&1); then
        printf '%s\n' "${output}" >&2
        fail "${description} (check unexpectedly failed)"
    fi
    pass "${description}"
}

expect_fail() {
    local description=$1
    local expected=$2
    shift 2

    local output status
    set +e
    output=$(run_check "${description}" "$@" 2>&1)
    status=$?
    set -e

    if [[ ${status} -eq 0 ]]; then
        printf '%s\n' "${output}" >&2
        fail "${description} (check unexpectedly passed)"
    fi
    grep -q -- "${expected}" <<<"${output}" \
        || fail "${description} (failure did not mention '${expected}')"
    pass "${description}"
}

write_version 1 "1.0"
git -C "${fixture}" add app/build.gradle
git -C "${fixture}" commit -qm "base version"
git -C "${fixture}" branch base

# The initial repository version is 1.0 with versionCode 1. The first release
# may normalize it to 1.0.0 without claiming an earlier Play upload.
write_version 1 "1.0.0"
expect_pass \
    "first release normalizes 1.0 to 1.0.0 at versionCode 1" \
    env BASE_REF=base bash scripts/check-release-version.sh

write_version 1 "1.1"
expect_fail \
    "a different versionName still requires a versionCode bump" \
    "only a first-release normalization" \
    env BASE_REF=base bash scripts/check-release-version.sh

write_version 2 "1.0.0"
expect_pass \
    "a versionCode bump with a changed versionName is allowed" \
    env BASE_REF=base bash scripts/check-release-version.sh

write_version 2 "1.0"
expect_fail \
    "a versionCode bump without a versionName change is rejected" \
    "versionCode increased without changing versionName" \
    env BASE_REF=base bash scripts/check-release-version.sh

write_version 1 "1.0.0"
expect_pass \
    "current version 1 / 1.0.0 is valid" \
    env -u BASE_REF bash scripts/check-release-version.sh

write_version 1 "1.0.0-beta"
expect_fail \
    "a non-numeric versionName is rejected" \
    "must look like" \
    env -u BASE_REF bash scripts/check-release-version.sh

write_version 2100000001 "1.0.0"
expect_fail \
    "a versionCode above the Play limit is rejected" \
    "exceeds Google Play's maximum" \
    env -u BASE_REF bash scripts/check-release-version.sh

write_version 1 "1.0.0"
expect_pass \
    "matching tag v1.0.0 passes" \
    env -u BASE_REF RELEASE_TAG=v1.0.0 bash scripts/check-release-version.sh

expect_fail \
    "tag v1.0 does not match versionName 1.0.0" \
    "does not match versionName" \
    env -u BASE_REF RELEASE_TAG=v1.0 bash scripts/check-release-version.sh

expect_fail \
    "tag v1.0.0.1 is not a valid release tag" \
    "must look like v1.2 or v1.2.3" \
    env -u BASE_REF RELEASE_TAG=v1.0.0.1 bash scripts/check-release-version.sh

# A versionCode decrease relative to the base branch must fail.
write_version 2 "1.0.0"
git -C "${fixture}" add app/build.gradle
git -C "${fixture}" commit -qm "higher base version"
git -C "${fixture}" branch high
write_version 1 "1.0.0"
expect_fail \
    "a versionCode decrease relative to the base is rejected" \
    "versionCode must not decrease" \
    env BASE_REF=high bash scripts/check-release-version.sh

printf 'All release version checks passed.\n'
