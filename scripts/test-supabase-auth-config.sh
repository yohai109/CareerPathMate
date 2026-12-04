#!/usr/bin/env bash
#
# Static checks for the #69 Supabase Auth configuration contract.
# No hosted project, Google client or SMTP server is contacted.
set -euo pipefail

SCRIPT_DIR=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
REPO_ROOT=$(cd -- "${SCRIPT_DIR}/.." && pwd)

if ! command -v python3 >/dev/null 2>&1; then
    echo "error: python3 is required for the Auth configuration checks" >&2
    exit 1
fi

python3 "${REPO_ROOT}/supabase/tests/auth_config_test.py"
