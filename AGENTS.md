# Agent notes

- This is a single Android app module (`:app`) plus a repository-managed Supabase backend; use the Gradle wrapper, not a separately installed Gradle.
- Main Android verification (JDK 17, Android SDK 36): `./gradlew lintDebug testDebugUnitTest`. For one test class, use `./gradlew :app:testDebugUnitTest --tests 'com.yohai.careerpathmate.sync.OfflineSyncEngineTest'`.
- Supabase static checks need Python 3: `./scripts/test-supabase-auth-config.sh` and `./scripts/test-supabase-functions.sh` (Node also runs the edge-function logic tests when installed). SQL checks need `psql` and a **disposable empty PostgreSQL 15+ database**: `DATABASE_URL=... ./scripts/test-supabase-sql.sh`; never point it at a real or populated project.
- Android tracker data is Room/local-first. Route tracker writes through `TrackerWriter` (`sync/RoomTrackerWriter.kt`): signed-in row changes and outbox operations must commit together; guest data must not enter the sync queue. See `docs/sync.md`.
- Room schema JSON is checked in under `app/schemas/`; when changing the database, add/adjust a migration and update the generated schema, then run `MainDatabaseMigrationTest`.
- Supabase migrations are applied in filename order. Ownership comes from the user's JWT; never send an owner ID or put a service-role key / Google client secret in Android code. Only public `SUPABASE_URL` and `SUPABASE_ANON_KEY` build values belong in the app; they are optional for an unconfigured build.
- Release signing is opt-in via `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD`; keep credentials outside the repository. See `docs/RELEASING.md` for release/version requirements.
