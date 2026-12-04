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
| `SUPABASE_AUTH_*` | Auth/Google/SMTP operator settings | Names used by `supabase/auth/*.example.jsonc` and [auth.md](auth.md). Site URL/redirects/client ID/fingerprints are environment values; `*_SECRET` and `*_PASSWORD` are secrets. Sourcing an env file does not change a hosted project. |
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
   parent key, deletion protection and the new-user profile trigger.

6. Deploy the trusted account-deletion function with its service-role secret
   supplied only by the function environment:

   ```bash
   # supabase/.env.production is ignored and lives only on the operator machine.
   supabase secrets set --env-file supabase/.env.production
   supabase functions deploy delete-account
   ```

   The Android app never sees `SUPABASE_SERVICE_ROLE_KEY`. Function secrets are
   environment-specific and must not be printed in CI logs or committed. See
   [../../docs/account-data.md](../../docs/account-data.md) for the deletion
   contract and retry semantics.

7. Configure Auth URL settings for staging (see below), then create two test
   accounts and run the two-account/two-device checks in
   [../../docs/staging-verification.md](../../docs/staging-verification.md).
   Do not upload real user data to staging.

## Auth configuration and redirect allowlist

Follow [auth.md](auth.md) for the complete Auth contract: email/password
signup, confirmation, recovery, credential changes, Google debug/release OAuth
clients, exact redirect allowlists, trusted account linking, templates, SMTP and
rate limits. The versioned references are
`supabase/auth/config.staging.example.jsonc`,
`supabase/auth/config.production.example.jsonc` and
`supabase/auth/templates/`.

Configure **Authentication → URL Configuration** in each project. Keep the
staging and production lists distinct:

| Environment | Site URL | Exact app redirect |
| --- | --- | --- |
| Local development | `http://127.0.0.1:3000` | `careerpathmate://auth-callback`, `http://127.0.0.1:3000` |
| Staging | Staging web URL (operator-supplied) | `careerpathmate-staging://auth-callback` plus the exact staging web callback |
| Production | Production web URL (operator-supplied) | `careerpathmate://auth-callback` plus the exact production web callback |

The custom scheme must be registered in the Android manifest by the Auth screen
work (#68). If the app cannot provide a distinct staging scheme, ensure the
installed staging build points at the staging project and never copy the staging
allowlist into production. Add only exact redirect URLs; broad wildcards can
turn an email link into an open redirect.

For Google sign-in, register both the Android debug and release signing
certificate SHA-1 values with package `com.yohai.careerpathmate`. The Google
**web** OAuth client redirect URI is the project's Supabase callback
`https://<project-ref>.supabase.co/auth/v1/callback`; configure that in Google
Cloud, not in the app. Real Google client secrets and SMTP credentials belong in
the Supabase dashboard/secret manager, never in this repository.

Email verification, password recovery, email-change, account-linking,
expiry/replay and rate-limit behavior must be tested in staging with mailboxes
and builds owned by the operator. See [auth.md](auth.md) for the exact scenarios
and the remaining hosted limitations.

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
3. Applies the Auth settings in [auth.md](auth.md): staging/production URL
   allowlists, confirmations/recovery, trusted linking, email templates, SMTP,
   rate limits and the Google OAuth clients.
4. Runs `supabase db push` and `supabase/verify.sql` against staging and
   production and records the results.
5. Confirms the two-account/two-device checks in
   [../../docs/staging-verification.md](../../docs/staging-verification.md) with real staging
   accounts, including the Auth scenarios in [auth.md](auth.md).

Until those actions are done, the repository foundation and Auth configuration
templates are complete but the hosted acceptance criteria are not.

## What remains external for #70

Account export is device-side and covered by Android tests. Permanent deletion
additionally requires an authorized operator to:

1. Set the `delete-account` function environment (`SUPABASE_URL`,
   `SUPABASE_ANON_KEY`, `SUPABASE_SERVICE_ROLE_KEY`) without committing it.
2. Deploy `supabase/functions/delete-account` and apply the new migration.
3. Verify old-session write blocking, fresh-auth rejection, purge, Auth identity
   removal, lost-response retry and second-device cleanup against staging.
4. Verify the hosted privacy policy URL and publish the Play Console Data safety/deletion
   declarations (#43/#44) that match the shipped behavior.

No hosted deployment, policy acceptance or Play declaration is claimed by the
repository change.
