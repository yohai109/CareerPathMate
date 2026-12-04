# Supabase backend foundation (#64)

This directory is the repository-side Supabase foundation for account-owned
CareerPathMate data. It contains versioned migrations, row-level security
policies, transactional mutation/sync functions, deployment verification, and
the policy/mutation test suite.

## Status

The committed foundation is complete and testable. The actual hosted
**staging** and **production** Supabase projects are **not provisioned by this
change** because no Supabase account/project access or credentials were
available. See [docs/provisioning.md](docs/provisioning.md) for the exact
operator steps and outstanding external actions.

## Contents

| Path | Purpose |
| --- | --- |
| `migrations/` | Versioned schema, RLS, privileges and mutation functions. Apply in filename order. |
| `tests/bootstrap.sql` | Test-only auth/role/assertion harness; never applied to production. |
| `tests/foundation.sql` | Acceptance checks for ownership, RLS, revisions, idempotency, deletion markers and private sync state. |
| `verify.sql` | Read-only deployment check to run against staging/production after `db push`. |
| `config.jsonc` | Local Supabase CLI configuration. Hosted project refs/secrets live outside the repo. |
| `.env.staging.example` | Staging environment template with placeholders only. |
| `.env.production.example` | Production environment template with placeholders only. |
| `docs/provisioning.md` | Environment, secret, Auth redirect and deployment instructions. |
| `docs/schema.md` | Data model, RPC contract and legacy Room date handling. |

## Run the SQL/policy suite

Use a **disposable empty PostgreSQL 15+ database**. The script refuses to run if
the foundation tables already exist, so it cannot overwrite a real project.

```bash
DATABASE_URL=postgresql://postgres:postgres@127.0.0.1:5432/careerpathmate_test \
  ./scripts/test-supabase-sql.sh
```

CI runs the same script against a `postgres:17` service container (see
`.github/workflows/ci.yml`). The suite also checks that no service-role
reference exists under `app/src` and that no real `.env` file is tracked.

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
