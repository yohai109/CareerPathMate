# Supabase backend foundation (#64) and Auth configuration (#69)

This directory is the repository-side Supabase foundation for account-owned
CareerPathMate data. It contains versioned migrations, row-level security
policies, transactional mutation/sync functions, deployment verification, the
policy/mutation test suite, and the Auth configuration/templates documented for
issue #69.

## Status

The committed foundation and Auth configuration references are complete and
testable. The actual hosted **staging** and **production** Supabase projects,
Google OAuth clients and SMTP delivery are **not provisioned by this change**
because no authorized account/project access or credentials were available. See
[docs/provisioning.md](docs/provisioning.md) and [docs/auth.md](docs/auth.md)
for the operator steps and outstanding external actions.

## Contents

| Path | Purpose |
| --- | --- |
| `migrations/` | Versioned schema, RLS, privileges and mutation functions. Apply in filename order. |
| `tests/bootstrap.sql` | Test-only auth/role/assertion harness; never applied to production. |
| `tests/foundation.sql` | Acceptance checks for ownership, RLS, revisions, idempotency, deletion markers and private sync state. |
| `tests/zz_account_deletion.sql` | #70 old-session blocking, trusted purge, cross-account isolation and deletion-receipt retries. |
| `functions/delete-account/` | Trusted edge function that owns the service-role environment; client calls only with its own JWT. |
| `verify.sql` | Read-only deployment check to run against staging/production after `db push`. |
| `config.jsonc` | Local Supabase CLI configuration, including Auth confirmations, templates and rate limits. Hosted project refs/secrets live outside the repo. |
| `auth/config.staging.example.jsonc` | Staging-only Auth reference fragment with placeholders and `env(...)` secret names. |
| `auth/config.production.example.jsonc` | Production-only Auth reference fragment with placeholders and `env(...)` secret names. |
| `auth/templates/` | Committed confirmation, recovery, invite, magic-link, email-change and reauthentication email bodies. |
| `.env.staging.example` | Staging environment template with placeholders only. |
| `.env.production.example` | Production environment template with placeholders only. |
| `docs/provisioning.md` | Environment, secret, deployment and Auth operator overview. |
| `docs/auth.md` | Email/password lifecycle, Google/Android OAuth, exact redirect allowlists, trusted linking, templates, SMTP and rate limits. |
| `docs/schema.md` | Data model, RPC contract and legacy Room date handling. |

## Run the SQL/policy and Auth configuration suites

Use a **disposable empty PostgreSQL 15+ database**. The script refuses to run if
the foundation tables already exist, so it cannot overwrite a real project.

```bash
./scripts/test-supabase-auth-config.sh
./scripts/test-supabase-functions.sh
DATABASE_URL=postgresql://postgres:postgres@127.0.0.1:5432/careerpathmate_test \
  ./scripts/test-supabase-sql.sh
```

CI runs the SQL suite against a `postgres:17` service container (see
`.github/workflows/ci.yml`); that runner invokes the Auth configuration checks
first and the deletion edge-function contract tests after the SQL suite. The
suites also check that no service-role reference exists under `app/src`, that no
real `.env` file is tracked, and that the Auth templates and environment
references contain placeholders only.

Account export and deletion behavior, exclusions and the remaining hosted
operator gates are documented in [../docs/account-data.md](../docs/account-data.md).

## Apply to a hosted project

Always confirm the environment before linking:

```bash
set -a; source supabase/.env.staging; set +a
supabase link --project-ref "$SUPABASE_PROJECT_REF"
supabase db push --dry-run
supabase db push
psql "$SUPABASE_DB_URL" -f supabase/verify.sql
```

The same migrations are used for staging and production, but each environment
must use a distinct project, database password, anon key, Auth redirect
allowlist and email configuration. Never put a service-role key in the Android
app. Full details are in [docs/provisioning.md](docs/provisioning.md).
