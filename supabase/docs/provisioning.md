# Supabase environment and deployment guide

This guide is for an authorized operator with access to the CareerPathMate
Supabase organization. Repository code and migrations are committed; project
creation, dashboard settings, SMTP, OAuth credentials and production secrets
require account access and are therefore **not** performed by issue #64.

## Environments are separate

| | Staging / development | Production |
| --- | --- | --- |
| Supabase project | Separate project | Separate project |
| Project ref | `SUPABASE_PROJECT_REF` in `.env.staging` | Different `SUPABASE_PROJECT_REF` in `.env.production` |
| DB password | Staging-only value | Production-only value |
| Anon/publishable key | Staging-only value | Production-only value |
| Auth redirect allowlist | Staging Android links + local test links | Production Android links only |
| Email | Test recipients / low volume | Verified domain + production SMTP |
| Access token | Staging operator token | Restricted production operator token |

Do not share a project, password, key, refresh token or redirect allowlist
between staging and production. Never use production credentials from a local
development shell.

## Environment variables

Templates live in `.env.staging.example` and `.env.production.example`. Copy a
template to the ignored file with the matching name, then fill it from the
Supabase dashboard or an approved secret manager.

| Variable | Used by | Notes |
| --- | --- | --- |
| `SUPABASE_ENVIRONMENT` | Operator scripts | `staging` or `production`; prevents accidental cross-environment commands. |
| `SUPABASE_PROJECT_REF` | Supabase CLI / link | Public project identifier; still environment-specific. |
| `SUPABASE_DB_PASSWORD` | `supabase link`, `db push` | Secret. Stored only in the ignored env file/secret manager. |
| `SUPABASE_DB_URL` | `psql` verification | Secret connection URL for `verify.sql`; build it from the environment-specific password. |
| `SUPABASE_URL` | Android / operator tools | Public project URL. |
| `SUPABASE_ANON_KEY` | Android / operator tools | Public client key. RLS still enforces ownership. |
| `SUPABASE_ACCESS_TOKEN` | Supabase CLI login | Personal/operator secret. Never ship in Android or log it. |
| `SUPABASE_SERVICE_ROLE_KEY` | Trusted server-side work only | **Never** in Android, client builds, PR checks or CI logs. Optional and commented out in the templates. |

`.gitignore` ignores `supabase/.env` and `supabase/.env.*` except the
`*.example` templates. The repository secret check in
`scripts/test-supabase-sql.sh` also fails if a service-role reference appears
under `app/src`.

## Create and provision staging

1. Create a Supabase project for staging in the approved organization and
   region. Record its project ref and database password in a secret manager.
2. Copy the staging template and fill in only staging values:

   ```bash
   cp supabase/.env.staging.example supabase/.env.staging
   # edit supabase/.env.staging; it is gitignored
   set -a; source supabase/.env.staging; set +a
   test "$SUPABASE_ENVIRONMENT" = "staging"
   ```

3. Authenticate the CLI and link the staging project:

   ```bash
   supabase login   # or export SUPABASE_ACCESS_TOKEN for the operator shell
   supabase projects list
   supabase link --project-ref "$SUPABASE_PROJECT_REF"
   ```

4. Apply the committed migrations. Do not create tables or policies by hand in
   the dashboard:

   ```bash
   supabase db push --dry-run
   supabase db push
   supabase migration list
   ```

5. Verify the deployed schema and privileges:

   ```bash
   psql "$SUPABASE_DB_URL" -f supabase/verify.sql
   ```

   `verify.sql` is read-only apart from a session-local temporary table. It
   checks tables, RLS, policies, grants, mutation RPCs, the composite step
   parent key and the new-user profile trigger.

6. Configure Auth URL settings for staging (see below), then create two test
   accounts and run the two-account isolation checks from the implementation
   plan. Do not upload real user data to staging.

## Auth redirect allowlist

Configure **Authentication → URL Configuration** in each project. Keep the
staging and production lists distinct.

Recommended values, which must match the links implemented by the Auth Android
work before release:

| Environment | Site URL / redirect allowlist |
| --- | --- |
| Local development | `http://127.0.0.1:3000`, `careerpathmate://auth-callback` |
| Staging | `careerpathmate-staging://auth-callback` (plus the exact staging web callback if one exists) |
| Production | `careerpathmate://auth-callback` (plus the exact production web callback if one exists) |

The custom scheme must be registered in the Android manifest by the Auth screen
work. If the app cannot provide a distinct staging scheme, use the same path but
ensure the installed staging build points at the staging project. Never copy the
staging allowlist into production.

Set the Site URL to the final web/account URL for that environment. Add only
exact redirect URLs; avoid broad wildcards because they can turn an email link
into an open redirect. For Google sign-in, the Google Cloud OAuth client uses
the project's Supabase callback
`https://<project-ref>.supabase.co/auth/v1/callback`; configure that in Google
Cloud, not in the app. Real Google client secrets and SMTP credentials belong
in the Supabase dashboard/secret manager, never in this repository.

Email verification, password recovery and email-change links must be tested in
staging with a real mailbox owned by the operator. Expired and already-used link
handling is part of the Auth screen work.

## Production safeguards

Before production provisioning:

- Use a different project, ref, database password and anon key from staging.
- Configure production SMTP/email delivery and signup/email rate limits in the
  production project. Staging defaults are not production settings.
- Restrict who holds the production access token and service-role key. Store
  them in a secret manager, not in a shell history or repository file.
- Apply the same committed migrations with the production env file, then run
  `supabase/verify.sql`. Do not copy staging rows into production.
- Enable the project's backup/restore process and confirm the region/hosting
  tier before user data is loaded.
- Keep the service-role key out of Android. The app must use only the public
  URL and anon/publishable key. Account deletion and other trusted server-side
  operations use the service role only in a trusted backend, never in the APK.

## What remains external for #64

Issue #64 can only be fully closed after an authorized operator:

1. Creates and records separate staging and production projects.
2. Supplies project refs, database passwords, anon keys and operator access
   tokens without committing them.
3. Configures staging/production Auth URL allowlists, email delivery,
   rate limits and the Google OAuth client.
4. Runs `supabase db push` and `supabase/verify.sql` against staging and
   production and records the results.
5. Confirms the two-account isolation and release checks in the implementation
   plan with real staging accounts.

Until those actions are done, the repository foundation is complete but the
hosted acceptance criteria are not.
