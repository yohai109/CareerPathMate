#!/usr/bin/env bash
# Run the trusted account-deletion edge-function checks (#70).
# No hosted Supabase project, service-role key or Auth identity is required.
set -euo pipefail

SCRIPT_DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
REPO_ROOT=$(cd -- "${SCRIPT_DIR}/.." && pwd)

if ! command -v python3 >/dev/null 2>&1; then
    echo "error: python3 is required for the function contract checks" >&2
    exit 1
fi

python3 "${REPO_ROOT}/supabase/tests/functions_test.py"

if command -v node >/dev/null 2>&1; then
    node --test "${REPO_ROOT}/supabase/functions/delete-account/tests/logic.test.mjs"
else
    echo "warning: node is not installed; the Python suite skipped the JS logic tests" >&2
fi
