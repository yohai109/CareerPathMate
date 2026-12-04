# Manual local backup and restore

CareerPathMate keeps tracker data in a local Room database and intentionally disables
Android Auto Backup (`android:allowBackup="false"`). If the app is uninstalled, its data is
cleared, or the user switches devices, the only portable copy is a JSON file that the user
explicitly exports and imports through Android's Storage Access Framework (SAF).

## What this feature is

- A user-triggered **Export backup…** action that writes one JSON file to a location chosen
  in Android's document picker.
- A user-triggered **Restore from backup…** action that validates a chosen file, shows the
  job/step counts, asks for explicit confirmation, and then restores the records.
- The backup screen is opened from the job list's overflow menu. It always reads and writes
  **only the workspace that is active on that screen**.

## What this feature is not

- It is **not** an account-cloud export, account deletion, or Play Console "data deletion"
  flow. Those are separate account features.
- It is **not** the consent-based guest-to-account copy. That flow remaps IDs and uses the
  durable sync outbox; this local restore preserves the IDs written in the backup file.
- It never includes an account id, auth session, access/refresh token, sync cursor, outbox
  mutation, tombstone, conflict snapshot, guest-import session, or another workspace's rows.
- It requests no storage permission. SAF gives the app access only to the file the user
  chooses.

## File format, version 1

The file is a UTF-8 JSON object:

```json
{
  "format": "careerpathmate.local-backup",
  "version": 1,
  "exportedAt": 1760000000000,
  "jobs": [
    {
      "id": "0a5f...",
      "companyName": "Acme",
      "contactName": "Pat",
      "description": "Backend role",
      "status": "OnGoing",
      "location": "Hybrid"
    }
  ],
  "steps": [
    {
      "id": "9c11...",
      "jobId": "0a5f...",
      "date": "2026-12-04",
      "name": "Applied",
      "status": "Current",
      "location": "Remote"
    }
  ]
}
```

Contract rules:

- `format` must be exactly `careerpathmate.local-backup`.
- `version` must be exactly `1`. Files from a newer or older contract are rejected with an
  unsupported-version message rather than guessed at.
- `jobs` and `steps` are arrays. Every job has a non-blank `id`; every step has a non-blank
  `id` and `jobId` that matches a job in the same file.
- `status` and `location` must be one of the current Room enum names.
- `date` is either `null` or a valid `yyyy-MM-dd` calendar day.
- Job and step IDs must be unique inside the file.
- The importer enforces size/count limits before writing (8 MiB, 10,000 jobs, 100,000
  steps).

## Duplicate and collision policy

Import is **all-or-nothing**:

1. The file is parsed and validated completely before any database write.
2. Every job and step ID is checked against the whole local database and its durable sync
   metadata (rows, outbox, records, tombstones, conflicts), including other workspaces.
   Job and step IDs are global Room primary keys, so importing an ID that exists anywhere
   would risk replacing an unrelated record.
3. If any ID already exists, the preview reports the conflict counts and the restore action
   stops. No existing record is overwritten, no conflicting record is skipped silently, and
   no parent/child links are attached to a different record.
4. Only after an explicit confirmation with the job and step counts does the app write every
   job and step in one Room transaction. A failure rolls back the whole restore. For an
   account workspace, the same transaction queues durable create mutations so the restored
   rows sync normally.

To restore a backup on a device that already contains some of the same IDs, remove the
existing records first or restore onto a fresh installation. Duplicate IDs inside one file
are rejected before confirmation.

For an account workspace, restored rows are queued as creates through the normal durable
outbox. If the same account already has cloud rows with those exact IDs, the server may
reject a create; the app then reports a sync failure instead of overwriting a local or cloud
record silently.

## Android Auto Backup and privacy

Android Auto Backup remains disabled in the manifest. `data_extraction_rules.xml` continues
to exclude databases, shared preferences, files and external storage from cloud backup and
device-to-device transfer; that exclusion is still needed on Android 12+ where
`allowBackup="false"` alone does not cover every transfer path. The legacy
`fullBackupContent`/`backup_rules.xml` reference was removed because it is obsolete while
Auto Backup is disabled.

Only the explicit SAF export produces a portable copy. A file exported by this feature is
plain JSON and is **not encrypted**; the user chooses where it is stored and should treat it
as personal data.

This document describes app behavior. The repository contains the policy page at
[`docs/privacy/index.html`](privacy/index.html); publishing that page, linking it from the Play
listing and completing the Play Console Data safety declaration remain external operator work
(#43/#44). This document does not claim either declaration.
