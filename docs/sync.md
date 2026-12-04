# Offline sync and durable outbox (#67)

Signed-in tracker writes are local-first. A signed-in job/step create, update or delete
commits its Room row and one durable outbox operation in the same Room transaction.
Guest writes never create outbox rows.

## Local tables

| Table | Purpose |
| --- | --- |
| `sync_outbox` | Account-scoped mutation queue. Each row keeps its client mutation ID across process death and retries. |
| `sync_records` | Last server revision/payload per record, kept separately from the local row. |
| `sync_tombstones` | Deletion markers that block stale pulls and ID resurrection. |
| `sync_cursors` | Per-account pull cursor, bootstrap completion and reauthentication flag. |

The Room database is version 3. Migration 2 → 3 only adds these tables; existing tracker
rows and their workspace ids are unchanged.

## Push order and retries

- WorkManager runs one unique, network-connected work chain per account. Sign-in,
  foreground return and local writes enqueue work; `APPEND_OR_REPLACE` keeps a follow-up
  run when a write arrives during a sync.
- The engine serializes runs per account with an in-process mutex.
- Creates are pushed before dependent step creates/updates; deletes run step-first.
- A mutation ID is reused for every retry. The Supabase mutation ledger makes a lost
  response idempotent instead of duplicating or resurrecting a row.
- `revision_conflict` refreshes the server snapshot into `sync_records`, keeps the local
  pending row untouched, rebases the outbox revision and retries.
- Transient/network failures keep the outbox and cursor for WorkManager backoff.
- Expired/missing sessions stop without discarding work and set
  `sync_cursors.needsReauthentication`. The account layer triggers a new run after
  reauthentication.
- Permanent validation failures mark only that outbox row `Failed` with `lastError`; other
  records continue syncing. A later local edit supersedes the rejected draft.

## Pull

`pull_changes(cursor, limit)` pages are applied in server `seq` order. Each page and its
new cursor commit in one Room transaction, so a crash cannot skip a page. A pending local
edit is never overwritten by a pull; the server snapshot is stored in `sync_records`.
Deletion events create tombstones, remove local rows and cancel pending work for the
deleted record/parent. Steps cannot be inserted or edited under a missing/deleted job.

## Integration boundary for the account layer (#68)

The sync layer intentionally has no UI. The account/session work supplies:

1. The verified account workspace through the existing `WorkspaceManager.openAccount`.
2. `SyncSessionProvider` via `AuthSyncSessionProvider`, backed by the current verified
   Supabase session (`accountId` + access token). It rejects a token whose user does not
   match the active account workspace.
3. Opt-in `SUPABASE_URL` and `SUPABASE_ANON_KEY` build properties/environment values.
   Never add a service-role key to the app.

No owner/account id is sent to Supabase; the server derives it from the bearer token.
Guest data never enters the queue.
