# Consent-based guest import (#65)

Guest rows stay in the guest workspace. The import flow only reads them after the user
explicitly chooses **Copy to account**; viewing the consent screen or choosing **Not now**
creates no session, account row or outbox mutation.

## Flow

1. A verified sign-in opens the import screen with the target account label and the current
   guest job/step counts. The same screen is reachable later from Account → **Copy guest
   data**.
2. Confirming commits a snapshot in `guest_import_sessions` and `guest_import_items`. The
   payload is the server-shaped JSON captured at that moment, so later guest edits never leak
   into the confirmed copy.
3. Every snapshot record gets a stable generated target id. An id is reused only when a full
   account bootstrap proves it is not already known locally or on the server; any collision
   gets a fresh id. A guest UUID therefore cannot overwrite an existing cloud/account record.
4. Complete job/step groups are copied by `TrackerWriter.importJobGroup` in one Room
   transaction and enqueued as normal create mutations in the account outbox. Job/step links
   use the mapped target ids.
5. Sync then runs through the existing account-scoped WorkManager pipeline. The import code
   does not inspect or resolve sync conflicts.

## Resumability

Session items record `Pending`, `Enqueued`, `Synced` or `Failed`. The import runner is
idempotent: a retry skips records that already have a local row, outbox mutation or server
snapshot, so a process death between the group transaction and progress update creates no
duplicates. `GuestImportProcessLifecycle` resumes pending groups when a verified account
workspace becomes active after process death. Network retries remain owned by WorkManager
and the durable outbox.

The screen reports queued, in-progress, completed and failed states with copied/synced
counts. Retry replays locally failed groups and requeues that import's rejected outbox
mutations only.

## Data boundaries

- The guest workspace is never modified or deleted by import.
- Guest edits after a completed snapshot are not uploaded automatically.
- Signing out still returns to the guest workspace; import never converts account rows into
  guest rows.
- Import metadata is scoped to the account workspace id and is not visible to another
  account.
