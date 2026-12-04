#!/usr/bin/env bash
# Run the #64 Supabase SQL/policy suite plus repository secret checks.
#
# The target database must be empty: this script refuses to run if the
# foundation tables already exist, so it can never silently wipe a real project.
#
# Usage:
#   DATABASE_URL=postgresql://postgres:postgres@127.0.0.1:5432/careerpathmate_test \
#     ./scripts/test-supabase-sql.sh
#
# CI uses a postgres:17 service container. Locally, use any disposable
# PostgreSQL 15+ database or `supabase db reset` followed by its local DB URL.

set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PSQL="${PSQL:-psql}"
DATABASE_URL="${DATABASE_URL:-postgresql://postgres:postgres@127.0.0.1:5432/postgres}"

echo "Checking Supabase Auth configuration and templates..."
"$ROOT_DIR/scripts/test-supabase-auth-config.sh"

if ! command -v "$PSQL" >/dev/null 2>&1; then
    echo "error: psql is required but was not found on PATH" >&2
    exit 1
fi

echo "Checking repository secret boundaries..."
if grep -RInE '(SUPABASE_)?SERVICE_ROLE(_KEY)?|service_role' "$ROOT_DIR/app/src"; then
    echo "error: a service-role reference was found in Android sources" >&2
    exit 1
fi

if git -C "$ROOT_DIR" ls-files 'supabase/.env' 'supabase/.env.*' \
    | grep -vE '(\.example|\.sample)$' \
    | grep -q .; then
    echo "error: an environment file with real values is tracked by git" >&2
    exit 1
fi
echo "Static secret checks passed."

echo "Verifying the target database is empty..."
if [ "$("$PSQL" "$DATABASE_URL" -v ON_ERROR_STOP=1 -Atqc \
    "select (to_regclass('public.jobs') is null and to_regclass('app_private.sync_changes') is null)")" != "t" ]; then
    echo "error: target database already contains the foundation schema" >&2
    echo "       create a disposable database or run 'supabase db reset' first" >&2
    exit 1
fi

echo "Applying test bootstrap..."
"$PSQL" "$DATABASE_URL" -v ON_ERROR_STOP=1 -q -f "$ROOT_DIR/supabase/tests/bootstrap.sql"

echo "Applying committed migrations..."
while IFS= read -r migration; do
    echo "  - ${migration#"$ROOT_DIR/"}"
    "$PSQL" "$DATABASE_URL" -v ON_ERROR_STOP=1 -q -f "$migration"
done < <(find "$ROOT_DIR/supabase/migrations" -maxdepth 1 -type f -name '*.sql' -print | sort)

echo "Running SQL policy and mutation checks..."
while IFS= read -r test_file; do
    echo "  - ${test_file#"$ROOT_DIR/"}"
    "$PSQL" "$DATABASE_URL" -v ON_ERROR_STOP=1 -f "$test_file"
done < <(find "$ROOT_DIR/supabase/tests" -maxdepth 1 -type f -name '*.sql' \
    ! -name 'bootstrap.sql' -print | sort)

echo "Supabase SQL/policy checks passed."
