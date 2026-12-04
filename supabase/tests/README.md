# Supabase SQL/policy and Auth configuration tests

These tests exercise the #64 acceptance criteria against a real PostgreSQL
database, plus the static #69 Auth configuration contract. They are run by
`scripts/test-supabase-sql.sh`, which:

1. runs `tests/auth_config_test.py` through
   `scripts/test-supabase-auth-config.sh` to validate the local Auth config,
   environment reference fragments, email templates, env placeholders and secret
   boundaries;
2. checks that no service-role reference exists under `app/src`;
3. checks that no real `.env` file is tracked;
4. applies `tests/bootstrap.sql` to a disposable empty database;
5. applies every committed migration in filename order;
6. runs `tests/foundation.sql` as the test roles.

The Auth configuration test does not contact Supabase, Google or SMTP. It can
also be run on its own:

```bash
./scripts/test-supabase-auth-config.sh
```

`tests/bootstrap.sql` is test-only. It creates the Supabase roles, a minimal
`auth.users` table and `auth.uid()`, plus a small TAP-compatible assertion
harness in `app_test`. It is not a production migration.

## What is covered

- RLS is enabled on every client-exposed and private table.
- `anon` cannot read jobs, call mutation RPCs, or call `pull_changes`.
- `authenticated` sees only its own rows and cannot directly insert, update or
  delete jobs/steps.
- A user cannot attach a step to another user's job, and cross-account
  update/delete calls return `record_not_found`.
- Revisions start at 1, increment on update, and stale base revisions raise
  `revision_conflict` without changing data.
- Replaying the same mutation ID does not duplicate rows or advance revisions.
- Job deletion soft-deletes its steps in one transaction, writes deletion
  markers/events, and rejects edits, new children and ID resurrection.
- Step dates remain `date` values and keep the selected calendar day.
- `app_private` sync tables are inaccessible to client roles.
- A closing account cannot write or sync even with an already-issued JWT.
- The trusted service-role path purges only that account, leaves another
  account intact, and keeps a completed deletion receipt after Auth deletion.
- Retrying the same deletion request after the Auth identity is gone is
  idempotent, and the old JWT is rejected.

The deletion edge-function contract is checked separately:

```bash
./scripts/test-supabase-functions.sh
```

## Run

```bash
DATABASE_URL=postgresql://postgres:postgres@127.0.0.1:5432/careerpathmate_test \
  ./scripts/test-supabase-sql.sh
```

The target must be empty; the runner refuses to touch a database that already
has the foundation tables. CI uses a disposable `postgres:17` service. To check
an already-deployed project instead, use the read-only `supabase/verify.sql`.

The assertion harness emits TAP lines, so a single test file can also be run
with `pg_prove` if desired. Do not run `bootstrap.sql` against production.
