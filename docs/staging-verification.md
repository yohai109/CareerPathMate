# Staging rollout verification (#66)

This is the repository-side two-account/two-device release checklist. It is **not evidence
that staging has passed**. No hosted Supabase project, Play Console account, production
mailbox, real devices or credentials were available while the repository changes were made.
Every hosted step below is an external operator action and must be recorded before #66 can
close.

Legend:

- `[repo]` — runs from this repository without hosted credentials.
- `[operator]` — performed by an authorized operator on controlled devices/accounts.
- `[operator, external]` — also requires hosted/Play/SMTP/backup/monitoring access; the
  repository cannot perform or claim it.

## Automated coverage already in the repository

These suites are the repository-verifiable part of the acceptance criteria. They do not
replace the staging pass.

| Area | Repository suite |
| --- | --- |
| RLS, ownership, grants, revisions, idempotency, deletion markers, private sync tables | `supabase/tests/foundation.sql` |
| Closing-account write blocking, trusted purge, receipts, cross-account isolation, retry after identity deletion | `supabase/tests/zz_account_deletion.sql` |
| Auth configuration, redirects, templates, placeholders, secret boundaries, hosted-work honesty | `supabase/tests/auth_config_test.py` |
| Deletion edge-function contract and pure retry/freshness logic | `supabase/tests/functions_test.py`, `supabase/functions/delete-account/tests/logic.test.mjs` |
| Room v1→v5 migration, representative jobs/steps, calendar dates, malformed legacy dates | `app/src/test/java/com/yohai/careerpathmate/local/MainDatabaseMigrationTest.kt` |
| Guest/account/other-account workspace isolation | `WorkspaceDaoIsolationTest.kt`, `WorkspaceManagerTest.kt`, `WorkspaceRepositoryTest.kt` |
| Offline CRUD, outbox ordering, lost responses, retries, auth expiry, conflicts, deletion convergence | `OfflineSyncEngineTest.kt`, `OfflineSyncCoordinatorTest.kt`, `SyncPayloadMergerTest.kt` |
| Guest import consent, resumability and collision remapping | `GuestImportRepositoryTest.kt`, `GuestImportViewModelTest.kt` |
| Sign-out/switching with a retained account outbox | `AccountSignOutOutboxTest.kt`, `AccountViewModelTest.kt` |
| Account export exclusions and deletion local purge/retry | `AccountExportRepositoryTest.kt`, `AccountDeletionRepositoryTest.kt` |
| Local SAF backup/restore and ID collisions | `LocalBackupCodecTest.kt`, `LocalBackupRepositoryTest.kt`, `LocalBackupViewModelTest.kt` |
| Privacy policy drift and Auto Backup exclusions | `PrivacyPolicyPageTest.kt`, `BackupPrivacyTest.kt` |
| Release logging, signing, version and CI-summary contracts | `.github/scripts/check-release-logging.sh`, `scripts/test-release-signing-config.sh`, `scripts/check-release-version.sh`, `scripts/test-release-version.sh`, `.github/scripts/tests/` |

## Evidence and data-safety rules

Use only synthetic records such as **Account A**, **Account B**, **Company A**, **Contact A**,
**Step 1** and a clearly fake date. Never use a real recruiter/contact, real employer detail,
real email body, password, access/refresh token, OAuth code, database URL, anon/service-role
key or SMTP credential in a note, screenshot, log, commit, PR or CI artifact.

Each scenario records only these safe fields:

| Field | Example-safe content |
| --- | --- |
| Scenario id and UTC time | `SYNC-02`, `2026-12-04T13:00Z` |
| Operator and environment label | initials/handle, `staging` |
| Build | `versionCode`, `versionName`, git commit, release certificate SHA-256 (public) |
| Device | model/API level/timezone, `device-1` or `device-2` |
| Account label | `A` or `B`, never the email address |
| Result | pass / fail / blocked |
| Observation | HTTP status, error code, record counts, UI state, sanitized screenshot |

Keep the evidence in the operator's private ticket or release folder. Do not commit it. When
inspecting logcat or hosted logs, record only "no sensitive fields observed"; do not paste
the log. Redact account labels in screenshots before attaching them.

## 1. Repository preflight `[repo]`

Run from the commit that will ship, with JDK 17 and Android SDK 36. The SQL suite needs a
**disposable empty PostgreSQL 15+** database; never point it at staging or production.

```bash
./gradlew lintDebug testDebugUnitTest
./gradlew :app:lintRelease :app:assembleRelease :app:bundleRelease
bash .github/scripts/check-release-logging.sh
bash scripts/check-release-version.sh
bash scripts/test-release-version.sh
bash scripts/test-release-signing-config.sh
bash scripts/test-supabase-auth-config.sh
bash scripts/test-supabase-functions.sh
DATABASE_URL=postgresql://postgres:postgres@127.0.0.1:5432/careerpathmate_test \
  ./scripts/test-supabase-sql.sh
python3 -m unittest discover -s .github/scripts/tests -v
```

Expected: lint, unit tests, release build, SQL/policy, Auth config, function contract, signing,
version and logging checks all pass. The SQL runner applies every migration and refuses a
database that already has the foundation schema. If `node` is unavailable, the Python function
suite still runs and reports the JS logic tests as skipped; record that as a local tool gap,
not a staging pass.

## 2. External prerequisites `[operator, external]`

Complete before starting the two-device scenarios. Do not mark an item done from repository
tests alone.

- [ ] Use a dedicated staging Supabase project. Apply all committed migrations with
      `supabase db push` and run the read-only `psql "$SUPABASE_DB_URL" -f supabase/verify.sql`.
- [ ] Deploy `delete-account` with `SUPABASE_URL`, `SUPABASE_ANON_KEY` and
      `SUPABASE_SERVICE_ROLE_KEY` set only in the function environment. Never print or commit
      the secret.
- [ ] Configure staging Auth URLs for `careerpathmate-staging://auth-callback`, enable
      confirmations, recovery, double-confirm email change, secure password change and manual
      linking. Verify the hosted automatic-linking behavior described in `supabase/docs/auth.md`.
- [ ] Configure staging SMTP and all six templates. Verify sender domain/SPF/DKIM/DMARC, link
      host, expiry and spam placement with operator-owned mailboxes.
- [ ] Create two controlled accounts A and B and two devices/emulators running a staging build
      whose `SUPABASE_AUTH_REDIRECT_SCHEME` is `careerpathmate-staging`. Use a release-signed
      build for the release/deep-link checks.
- [ ] Confirm the staging project's backup/PITR policy and a disposable restore target. Confirm
      alert ownership before generating failures.
- [ ] Verify `https://yohai109.github.io/CareerPathMate/privacy/` returns HTTP 200 over HTTPS and
      the in-app Privacy policy link opens it. This proves the page is live; it does **not**
      complete the Play Console declaration.

## 3. Auth, verification and recovery `[operator, external]`

- [ ] **AUTH-01** Create Account A on device 1. Before confirmation, sign-in must not open an
      account workspace; after using the confirmation mail, the same verified user opens the
      account workspace. Guest use remains available throughout.
- [ ] **AUTH-02** Sign in to Account A on device 2. The initial pull creates only A's workspace;
      no guest or B rows appear, and A's counts match device 1.
- [ ] **AUTH-03** Run forgot-password recovery. The old password must fail, the new password
      must work, and a recovery link replayed after use or after expiry must fail safely.
- [ ] **AUTH-04** With the release-signed build, complete Google sign-in from a cold start and
      from a warm `singleTop` callback. A malformed/foreign callback scheme or host must not
      open an account.
- [ ] **AUTH-05** Change email and password. Email change must require both confirmations;
      password change must require a recent session/current password. A Google-only account
      may add a first password but must not be shown a password-only change form before that.
- [ ] **AUTH-06** Run the hosted verification/linking scenarios 1–5 in
      `supabase/docs/auth.md`: matching-email behavior, authenticated linking, stale/expired
      link rejection, replay rejection, and last-identity unlink protection.
- [ ] **AUTH-07** Clear logcat, run the flows above, then inspect locally. Record only whether
      an access/refresh token, OAuth code, password or full email address appeared. Release
      logs must be suppressed; do not paste the log into evidence.

## 4. Guest use and import `[operator, external]`

- [ ] **GUEST-01** Create a guest job and step on device 1. Sign in to A and open the import
      screen. Choose **Not now**: device 2 must receive no guest records and the guest workspace
      must remain unchanged.
- [ ] **GUEST-02** Choose **Copy to account**. Device 1 shows the guest originals and A's copied
      records; device 2 receives one copy after sync. The guest workspace is not modified.
- [ ] **GUEST-03** Force-stop during import or immediately after the confirmation, reopen, and
      resume. Counts must not duplicate and the import status must settle to completed or a
      retryable state.
- [ ] **GUEST-04** Sign out and sign in to B. B must not see A's imported records or import
      metadata; signing back in to A may resume A's import/sync work.

## 5. Offline CRUD, retry and lost responses `[operator, external]`

- [ ] **SYNC-01** Put device 1 offline. Create, edit and delete a synthetic job and step.
      Force-stop the app, relaunch, and confirm the local state survives. Reconnect and confirm
      device 2 converges to the same final state with no duplicates.
- [ ] **SYNC-02** Interrupt a push after the server may have applied it but before the client
      receives the response (toggle connectivity, use a throttling proxy, or force-stop during
      sync). Retry. The same record may be sent again but must not duplicate; revision must not
      jump except for real edits. Record only counts/revisions/status, never payloads.
- [ ] **SYNC-03** Let an access session expire while edits are queued. Sync must stop with a
      reauthentication state and retain the outbox. Sign back in to A and confirm the queue
      resumes. Sign in to B in the meantime and confirm A's queue is neither submitted nor
      visible.
- [ ] **SYNC-04** Delete a job on device 1 and then bring an old device 2 copy online after it
      had edited the same job offline. Deletion must win, the deleted step/job must not reappear,
      and the tombstone must prevent ID reuse.
- [ ] **SYNC-05** Repeat the transient case with a permanent validation failure. Only that
      record is marked failed; other records continue. A later local edit supersedes the failed
      draft. Record the error code, not the job text.

## 6. Conflict re-review `[operator, external]`

- [ ] **CONFLICT-01** Offline on both devices, edit the same job in different fields, then sync
      device 1 and device 2. The conflict UI must show the field difference for review rather
      than silently overwriting. Choose each resolution once and verify both devices converge.
- [ ] **CONFLICT-02** Create a delete-vs-edit race. The delete must not be undone and no conflict
      may resurrect a deleted parent or child.
- [ ] **CONFLICT-03** Force-stop while the conflict dialog is open, reopen, and confirm the
      conflict is still available for review. An unresolved conflict must be excluded from the
      account export and must not be overwritten by a pull.

## 7. Sign-out, switching and restored navigation `[operator, external]`

- [ ] **SESSION-01** With an edit still queued for A, sign out. The app returns to guest mode,
      A's rows and queue are not visible, and B cannot submit A's queue. Sign back in to A and
      confirm the queued edit resumes.
- [ ] **SESSION-02** Switch A → B while an account settings or job screen is open. The back stack
      must reset to the tracker/guest view; no A screen or data may remain visible under B.
- [ ] **SESSION-03** Force-stop after sign-out and during session restore. Only a verified
      session may reopen an account workspace; an offline/expired restore stays in guest mode
      and retains the encrypted token for a later retry.

## 8. Account export, local backup and restore `[operator, external]`

- [ ] **EXPORT-01** With A signed in, create one fully synced job/step, one pending edit, one
      unresolved conflict and one guest record. Export account data. The JSON must contain only
      the cloud-acknowledged job/step, exclude pending/conflicting/guest rows, and contain no
      account id, token, workspace id, cursor, revision, mutation, tombstone, conflict payload
      or other account's data.
- [ ] **EXPORT-02** Cancel the document picker and make the destination unwritable. No file
      content is produced and the screen reports a safe error. The disclosure/preview must
      appear before the picker.
- [ ] **BACKUP-01** Export a manual local backup from the active workspace. Restore it onto a
      clean install/device. Job/step ids, links and calendar dates are preserved and no token,
      account id, outbox, cursor, conflict or guest-import data is included.
- [ ] **BACKUP-02** Restore a file with an existing id, a duplicate id and a bad date. The
      preview must report collisions/invalid data and write nothing; no existing row is
      overwritten. Interrupt a restore and confirm the transaction rolls back.
- [ ] **BACKUP-03** `[operator, external]` Restore a staging database backup into a disposable
      target project, run `verify.sql`, and compare only synthetic row counts and the deletion
      receipt state. Never restore production data into a shared project.

## 9. Account export and permanent deletion `[operator, external]`

Use Account B (or a disposable account created for deletion) after A/B cross-account checks.

- [ ] **DELETE-01** Delete B with fresh authentication. The app shows a destructive
      confirmation, the function marks closing before purge, B's app rows and Auth identity are
      removed, local B data is purged only after a completed/identity-gone result, and A's data
      is untouched.
- [ ] **DELETE-02** Confirm device 2 with B's old session cannot write or pull during closing and
      receives no data after identity deletion. B cannot sign in again.
- [ ] **DELETE-03** Interrupt deletion (network loss or force-stop) after closing/purge but
      before the response. Retry with the same stable request id. The status endpoint must
      return completed (or prove `auth_deleted`), the retry must not delete another account, and
      local cleanup must not occur before proof.
- [ ] **DELETE-04** Test a Google-only account: it must add a password before deletion. A stale
      reauthentication must be rejected with a safe reauthentication state, not a misleading
      success.
- [ ] **DELETE-05** Inspect the receipt with only safe fields: request status, `last_error_code`,
      timestamps and whether the Auth identity exists. Do not select job/step payloads or paste
      account identifiers into public evidence.

## 10. Room v1 upgrade, dates and timezones `[operator, external]`

- [ ] **ROOM-01** Install the last pre-account release/v1-schema build (or the repository's
      v1 fixture) and create representative jobs and steps with valid and malformed dates.
      Install the current release over it. IDs, job/step links, status/location enums and valid
      calendar days must survive; malformed stored text must remain unreadable rather than
      becoming today.
- [ ] **ROOM-02** Set device 1 to UTC+14 and device 2 to UTC−08:00. Create steps at local
      midnight boundaries and across a DST change. After restart and sync, each device must show
      the same selected calendar day (for example `2026-03-01`), not a day shifted by the
      timezone.
- [ ] **ROOM-03** Edit a step date on device 2 and sync back to device 1 while both use different
      timezones. The selected day must round-trip unchanged, and the server `step_date` must
      remain a `date`, not a timestamp.
- [ ] If a historical APK/fixture is unavailable, mark ROOM-01/02 blocked and record the
      automated `MainDatabaseMigrationTest` result separately. Do not claim the manual upgrade
      passed.

## 11. RLS and mutation isolation `[operator, external]`

Set `SUPABASE_URL` and `SUPABASE_ANON_KEY` in the operator shell. Obtain A/B tokens only
through the app or Auth API; keep them out of files, shell history and evidence.

- [ ] **RLS-01** Run `psql "$SUPABASE_DB_URL" -f supabase/verify.sql`. Every check must pass:
      RLS, grants, private schema, RPC definitions, composite parent key, deletion protection.
- [ ] **RLS-02** As anonymous, `GET /rest/v1/jobs?select=id` must be rejected and no rows return.
- [ ] **RLS-03** As A, `GET /rest/v1/jobs?select=id` returns only A's rows; B does the same. A
      direct `POST /rest/v1/jobs` must be rejected because clients have no DML grant.
- [ ] **RLS-04** As A, call `update_job` for a B job id and `create_step` under a B job id. Both
      must return `record_not_found`/`parent_not_found`; B's rows and revisions must be
      unchanged.
- [ ] **RLS-05** As A, call `pull_changes` and verify only A's sequence is returned. A stale base
      revision must return `revision_conflict` without changing the row. Replaying a mutation id
      must report `replayed: true` and apply nothing twice.
- [ ] **RLS-06** During B's deletion, B's already-issued token must receive `account_closing`;
      after identity deletion it must receive `not_authenticated`. A's token remains usable.
- [ ] Record only HTTP status, fixed error codes and counts. Do not save response payloads that
      contain job content.

## 12. Release signing, deep links and email delivery `[operator, external]`

Repository-side policy audit (covered by `PrivacyPolicyPageTest.kt`, not a substitute for the
hosted check): `docs/privacy/index.html` covers guest-local storage, Supabase sync, Google and
email/password sign-in, encrypted session storage, account export exclusions, plaintext local
backups, disabled Android Auto Backup, permanent deletion and its minimal receipt, and the
absence of ads/analytics/crash SDKs. The repository no longer claims that no policy page exists
or that the old local-only/no-account data-safety answers still apply. The live URL, in-app link
and Play Console form remain external.

- [ ] **RELEASE-01** Build/obtain the signed release AAB through the documented signing process.
      Verify `apksigner verify --print-certs` and record the public certificate SHA-256,
      `versionCode` and `versionName`. Do not upload it from this repository task.
- [ ] **RELEASE-02** Install the signed build on both devices. Cold and warm auth links reach
      `MainActivity`, the callback is exchanged once, and an activity recreation does not replay
      it. The staging and production schemes are not mixed.
- [ ] **RELEASE-03** Send confirmation, recovery and email-change messages through staging SMTP.
      Check delivery, spam, link host, redirect target and expiry. The templates must contain no
      tracking pixels or remote images.
- [ ] **RELEASE-04** Confirm production SMTP/domain authentication and sender separation are
      configured by the operator before launch. Do not treat the built-in local mailer as
      production delivery.
- [ ] **RELEASE-05** Review the privacy policy page (`docs/privacy/index.html`), the hosted URL
      and the in-app link. The Data safety answers must be updated for account/sync/export/
      deletion behavior; the old “no account, no network” answers from #44/#60 are obsolete.
      Play Console submission is external and is not claimed here.

## 13. Monitoring and stuck-operation checks `[operator, external]`

The shipped app deliberately has no analytics or crash-reporting SDK, and release builds drop
app logs. Client sync failures are visible in the app's sync status. Server-side monitoring
must use metadata only; never enable request-body or job-content logging to diagnose sync.

- [ ] **MON-01** Configure alerts for `delete-account` 5xx/`deletion_not_configured` responses
      and abnormal latency. Inspect function logs only for fixed error codes.
- [ ] **MON-02** Alert on stuck receipts. Run only safe aggregates, for example:

      ```sql
      select status, last_error_code, count(*), min(updated_at), max(updated_at)
        from app_private.account_deletion_requests
       where status in ('closing', 'purging', 'failed')
       group by status, last_error_code;
      ```

      A `closing`/`purging` receipt older than the operator-defined threshold (for example 30
      minutes) is a stuck-deletion candidate. Retry through the trusted status/delete path;
      do not delete or edit account rows by hand without the incident runbook.
- [ ] **MON-03** Monitor server RPC error categories such as `revision_conflict`,
      `account_closing`, `not_authenticated`, `parent_not_found` and permission errors. A rise
      in unexpected categories is actionable; `revision_conflict` alone is a normal sync
      outcome.
- [ ] **MON-04** Confirm no job content, email/password, OAuth token, authorization header or
      service-role key appears in function logs, database logs, CI logs or uploaded artifacts.
      Verify provider log retention and access are appropriate before launch.
- [ ] **MON-05** Review Android vitals/Play Console crash reports externally if enabled, but do
      not attach screenshots or logs containing job content. If remote diagnostics are added
      later, update the privacy policy and Data safety declaration first.

## 14. Interrupted requests and process death `[operator, external]`

Run these after the normal path passes. Use `adb shell am force-stop com.yohai.careerpathmate`
between steps; relaunch and wait for sync.

- [ ] **INTERRUPT-01** Force-stop during signup/confirmation callback and during recovery
      completion. Reopen; no single-use code is replayed and a retry is safe.
- [ ] **INTERRUPT-02** Force-stop during guest import. No duplicate jobs/steps appear; pending
      groups resume and completed groups are skipped.
- [ ] **INTERRUPT-03** Force-stop during a sync push and during a pull page. The outbox/cursor
      must not lose a mutation or skip a page; retry must converge without duplicates.
- [ ] **INTERRUPT-04** Force-stop during account deletion and during local data purge. Only a
      completed receipt/identity-gone proof may authorize local purge; a retry is idempotent.
- [ ] **INTERRUPT-05** Force-stop during local backup restore and during account export. The
      restore is all-or-nothing; the export produces no partial trusted file and no local rows
      are changed by export.
- [ ] **INTERRUPT-06** Reboot the device with unsynced edits and with an open conflict. After
      reboot, the edits/conflict must still be recoverable and sync must not silently choose a
      resolution.

## Evidence sign-off

Copy this block into the private release ticket and fill it after every scenario. Any FAIL or
BLOCKED item leaves #66 open.

```text
#66 staging evidence
Date (UTC):
Operator:
Environment: staging / project alias:
Build: versionCode= versionName= commit= cert-sha256=
Device 1: model / API / timezone
Device 2: model / API / timezone
Accounts: A / B (labels only)

AUTH:        PASS / FAIL / BLOCKED  notes:
GUEST:       PASS / FAIL / BLOCKED  notes:
SYNC:        PASS / FAIL / BLOCKED  notes:
CONFLICT:    PASS / FAIL / BLOCKED  notes:
SESSION:     PASS / FAIL / BLOCKED  notes:
EXPORT:      PASS / FAIL / BLOCKED  notes:
BACKUP:      PASS / FAIL / BLOCKED  notes:
DELETE:      PASS / FAIL / BLOCKED  notes:
ROOM:        PASS / FAIL / BLOCKED  notes:
RLS:         PASS / FAIL / BLOCKED  notes:
RELEASE:     PASS / FAIL / BLOCKED  notes:
MONITORING:  PASS / FAIL / BLOCKED  notes:
INTERRUPT:   PASS / FAIL / BLOCKED  notes:
Privacy/Data safety external: NOT CLAIMED / operator reference:
```

## External gates that keep #66 open

The repository-side suites and this checklist can be complete while these remain outstanding:

1. A dedicated staging Supabase project, applied migrations, deployed `delete-account`, and
   function secrets held only by the operator.
2. Two controlled accounts, two devices, a release-signed staging build, staging Auth/SMTP/
   Google configuration, and the full manual pass above.
3. Hosted RLS/API checks, backup restore rehearsal, monitoring/alerting setup and an incident
   owner for stuck deletion or sync failures.
4. The live privacy-policy URL and Play Console Data safety/deletion declarations (#43/#44),
   updated for the shipped account/sync/export/deletion behavior.
5. Recorded, reviewed evidence with no credentials or job content. Only then may an authorized
   operator close #66; this document alone is not that evidence.
