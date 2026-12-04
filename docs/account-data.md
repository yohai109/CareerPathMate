# Account-scoped export and permanent deletion (#70)

This document describes the shipped repository behavior. It is **not** a hosted privacy
policy or a Play Console declaration. Those remain external operator work (#43/#44); see the
final section.

## What the account export contains

The export is built on the device from Room's `sync_records`, which stores the last snapshot
the server acknowledged. It never reads the mutable local rows as the source of truth.

Included:

- jobs with a successful cloud snapshot that are not deleted;
- steps with a successful cloud snapshot whose parent job is also included;
- the parent link, so `steps[].job_id` still points at `jobs[].id`;
- a human-readable notice and counts of exclusions.

Excluded on purpose:

- jobs/steps with a **pending or failed outbox mutation**;
- jobs/steps in the **conflict** table;
- steps whose parent job is excluded;
- guest workspace data;
- every other account workspace;
- access/refresh tokens and any sync internals (revisions, cursors, tombstones, mutation ids,
  workspace ids, server change sequence).

The whole read runs in one Room transaction and the write uses Android's Storage Access
Framework (`ACTION_CREATE_DOCUMENT`, `application/json`). If the picker is cancelled or the
destination cannot be written, no file content is produced and the screen reports a safe
error. The disclosure dialog appears before the picker, and the same exclusion notice is
embedded in the JSON.

The separate local backup/import scope (#56) is unchanged by this feature.

## Deletion flow

1. The signed-in user chooses **Delete account permanently** and confirms a destructive
   warning.
2. The app requires fresh authentication. Email/password identities enter the current
   password; Google-only identities must add a password first, because that is the available
   user-presence proof in this app.
3. The client derives a stable per-account request id and calls the trusted
   `delete-account` edge function with its own short-lived access token.
4. The edge function verifies the caller through GoTrue, rejects a stale
   `last_sign_in_at`, then calls service-role-only RPCs in this order:
   `service_begin_account_deletion` (marks **closing**), `service_purge_account_data`, GoTrue
   admin user deletion, `service_finish_account_deletion`.
5. Only after a completed receipt (or a receipt plus proof the Auth identity is gone) does
   the app remove that account's local workspace, outbox, snapshots, tombstones, conflicts,
   cursor and guest-import metadata, then sign out.

### Blocking old sessions

The closure state is checked inside `app_private.require_uid()`, which every mutation RPC and
`pull_changes()` already calls. Direct profile updates are blocked by a trigger. The state row
survives until the Auth identity is deleted, so an already-issued JWT cannot write or sync
during the closing/purging window. After Auth deletion, `require_uid()` rejects a JWT whose
user no longer exists.

### Idempotency and retries

The request id is deterministic:
`UUID.nameUUIDFromBytes("careerpathmate-account-deletion:<account-id>")`. Retrying after a
lost response, process death or a network failure reuses the same receipt. The edge function
supports an unauthenticated `status` action returning only `completed`, `closing`, `purging`,
`failed` or `not_found` for that stable per-account request id. `supabase/config.jsonc`
disables the platform JWT gate for this function because the delete action verifies the
caller JWT itself and the status action must remain callable after the Auth identity is gone.
Local cleanup happens only for `completed`, or when the function proves the Auth identity no
longer exists. The purge SQL is safe to repeat.

Another device that later restores a session and receives a permanent refresh failure asks
the trusted status endpoint with the same deterministic request id. Only a completed receipt
authorizes deleting that matching local workspace.

## Trusted server-side secret

`supabase/functions/delete-account/index.ts` reads `SUPABASE_SERVICE_ROLE_KEY`,
`SUPABASE_URL` and `SUPABASE_ANON_KEY` from the function runtime environment. The service-role
key must be set with the Supabase CLI/secret manager, for example:

```bash
supabase secrets set --env-file supabase/.env.production   # ignored file, operator machine
supabase functions deploy delete-account
```

Never commit the value, put it in Android `BuildConfig`, CI variables that are printed, or an
example file. The repository tests scan Android sources and the function sources for
committed secret shapes.

## External work that remains

No hosted Supabase project, service-role environment, deployed edge function or Play Console
access was available for this change. The following are therefore **not verified in this
repository** and must be completed by an authorized operator:

- set the function environment and deploy `delete-account`;
- apply the new migration to staging/production and run `supabase/verify.sql`;
- test fresh-auth, closing, purge, Auth deletion, lost-response retry and a second-device
  cleanup against real accounts;
- verify the hosted privacy policy URL (#43) and write the matching Play Console Data safety
  and deletion declarations (#44), using the shipped behavior above;
- confirm Google-only account handling in the hosted Auth configuration;
- execute the two-account/two-device scenarios in
  [`staging-verification.md`](staging-verification.md).

Until those are done, the issue must remain open and no document here should be treated as a
live policy or an accepted Play declaration.
