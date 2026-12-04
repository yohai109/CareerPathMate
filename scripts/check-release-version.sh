#!/usr/bin/env bash
#
# Validates the release version contract without changing any build files.
#
# - versionCode must be a positive integer that fits Google Play's limit.
# - versionName must be a numeric release version such as 1.0 or 1.2.3.
# - When BASE_REF is set (pull requests), versionCode/versionName may only move
#   forward relative to the merge base, and both must be bumped together. The
#   one exception is a first-release normalization such as 1.0 -> 1.0.0 while
#   versionCode remains 1, because no Play upload has happened yet.
# - When RELEASE_TAG is set (tag builds), the tag must be "v" plus versionName.
set -euo pipefail

SCRIPT_DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
REPO_ROOT=$(cd -- "${SCRIPT_DIR}/.." && pwd)
cd "${REPO_ROOT}"

GRADLE_FILE="app/build.gradle"
PLAY_VERSION_CODE_MAX=2100000000

fail() {
    printf 'FAIL: %s\n' "$1" >&2
    exit 1
}

parse_version() {
    local content=$1
    local code name
    code=$(printf '%s\n' "${content}" \
        | sed -nE 's/^[[:space:]]*versionCode[[:space:]]+([0-9]+).*/\1/p' \
        | head -n 1)
    name=$(printf '%s\n' "${content}" \
        | sed -nE 's/^[[:space:]]*versionName[[:space:]]+"([^"]+)".*/\1/p' \
        | head -n 1)
    printf '%s %s\n' "${code}" "${name}"
}

validate_current_version() {
    local code=$1
    local name=$2
    local label=${3:-current}

    [[ "${code}" =~ ^[1-9][0-9]*$ ]] \
        || fail "${label} versionCode '${code}' is not a positive integer"
    (( code <= PLAY_VERSION_CODE_MAX )) \
        || fail "${label} versionCode ${code} exceeds Google Play's maximum of ${PLAY_VERSION_CODE_MAX}"
    [[ "${name}" =~ ^[0-9]+\.[0-9]+(\.[0-9]+)?$ ]] \
        || fail "${label} versionName '${name}' must look like 1.0 or 1.2.3"
}

# Compare the allowed version names as three numeric components so 1.0 and
# 1.0.0 describe the same release version. This lets a project that has never
# been uploaded normalize its initial versionName without inventing a
# versionCode that implies an earlier Play release.
version_names_equivalent() {
    local base=$1
    local current=$2
    local base_major base_minor base_patch
    local current_major current_minor current_patch

    IFS=. read -r base_major base_minor base_patch <<<"${base}"
    IFS=. read -r current_major current_minor current_patch <<<"${current}"

    [[ "$((10#${base_major}))" == "$((10#${current_major}))" ]] \
        && [[ "$((10#${base_minor}))" == "$((10#${current_minor}))" ]] \
        && [[ "$((10#${base_patch:-0}))" == "$((10#${current_patch:-0}))" ]]
}

current_content=$(cat "${GRADLE_FILE}")
read -r version_code version_name < <(parse_version "${current_content}")
validate_current_version "${version_code}" "${version_name}"

echo "Release version: versionCode=${version_code} versionName=${version_name}"

if [[ -n "${BASE_REF:-}" ]]; then
    merge_base=$(git merge-base HEAD "${BASE_REF}" 2>/dev/null) \
        || fail "Cannot find a merge base between HEAD and '${BASE_REF}'"
    base_content=$(git show "${merge_base}:${GRADLE_FILE}" 2>/dev/null) \
        || fail "Cannot read ${GRADLE_FILE} from merge base ${merge_base}"

    read -r base_version_code base_version_name < <(parse_version "${base_content}")
    validate_current_version "${base_version_code}" "${base_version_name}" "base"
    echo "Base version (${BASE_REF}): versionCode=${base_version_code} versionName=${base_version_name}"

    (( version_code >= base_version_code )) \
        || fail "versionCode must not decrease (base ${base_version_code}, current ${version_code})"

    if (( version_code == base_version_code )) && [[ "${version_name}" != "${base_version_name}" ]]; then
        # versionCode 1 is the first Play upload. Until that upload has
        # happened, allow a same-version normalization such as 1.0 -> 1.0.0
        # instead of forcing versionCode 2 and claiming an earlier release.
        if (( version_code != 1 )) || ! version_names_equivalent "${base_version_name}" "${version_name}"; then
            fail "versionName changed without increasing versionCode (both base and current are ${version_code}); only a first-release normalization such as 1.0 to 1.0.0 is allowed"
        fi
    fi

    if (( version_code > base_version_code )) && [[ "${version_name}" == "${base_version_name}" ]]; then
        fail "versionCode increased without changing versionName (still ${version_name})"
    fi
fi

release_tag="${RELEASE_TAG:-}"
if [[ -z "${release_tag}" && "${GITHUB_REF_TYPE:-}" == "tag" ]]; then
    release_tag="${GITHUB_REF_NAME:-}"
fi

if [[ -n "${release_tag}" ]]; then
    [[ "${release_tag}" =~ ^v([0-9]+\.[0-9]+(\.[0-9]+)?)$ ]] \
        || fail "release tag '${release_tag}' must look like v1.2 or v1.2.3"
    tag_version="${BASH_REMATCH[1]}"
    [[ "${tag_version}" == "${version_name}" ]] \
        || fail "release tag '${release_tag}' does not match versionName '${version_name}' in ${GRADLE_FILE}"
    echo "Release tag ${release_tag} matches versionName ${version_name}"
fi

echo "Release version checks passed."
