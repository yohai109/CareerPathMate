package com.yohai.careerpathmate.local.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.yohai.careerpathmate.local.workspace.Workspace

object MainDatabaseMigrations {

    /**
     * Moves every existing row into the guest workspace without changing its id, parent link,
     * enum text or stored date text.
     *
     * The step table is rebuilt so a legacy date that cannot be parsed can be represented as
     * null in memory while the original text stays in the database. No date is replaced with
     * today's date during the migration.
     */
    val MIGRATION_1_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "ALTER TABLE `jobs` ADD COLUMN `workspaceId` TEXT NOT NULL DEFAULT '${Workspace.GUEST_ID}'"
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_jobs_workspaceId` ON `jobs` (`workspaceId`)")

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `JobSteps_new` (
                    `id` TEXT NOT NULL,
                    `date` TEXT,
                    `name` TEXT NOT NULL,
                    `status` TEXT NOT NULL,
                    `location` TEXT NOT NULL,
                    `jobId` TEXT NOT NULL,
                    `workspaceId` TEXT NOT NULL DEFAULT '${Workspace.GUEST_ID}',
                    PRIMARY KEY(`id`),
                    FOREIGN KEY(`jobId`) REFERENCES `jobs`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                INSERT INTO `JobSteps_new` (`id`, `date`, `name`, `status`, `location`, `jobId`, `workspaceId`)
                SELECT `id`, `date`, `name`, `status`, `location`, `jobId`, '${Workspace.GUEST_ID}'
                FROM `JobSteps`
                """.trimIndent()
            )
            db.execSQL("DROP TABLE `JobSteps`")
            db.execSQL("ALTER TABLE `JobSteps_new` RENAME TO `JobSteps`")
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_JobSteps_workspaceId` ON `JobSteps` (`workspaceId`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_JobSteps_jobId` ON `JobSteps` (`jobId`)"
            )
        }
    }

    /**
     * Adds the durable sync queue and its metadata. Existing tracker rows stay untouched;
     * a signed-in user starts with an empty outbox and pulls the account feed from cursor 0.
     */
    val MIGRATION_2_3 = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `sync_outbox` (
                    `sequence` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `mutationId` TEXT NOT NULL,
                    `workspaceId` TEXT NOT NULL,
                    `entityType` TEXT NOT NULL,
                    `entityId` TEXT NOT NULL,
                    `parentId` TEXT,
                    `operation` TEXT NOT NULL,
                    `payload` TEXT NOT NULL,
                    `baseRevision` INTEGER,
                    `attempts` INTEGER NOT NULL,
                    `status` TEXT NOT NULL,
                    `lastError` TEXT,
                    `createdAt` INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_sync_outbox_workspaceId_status_sequence` " +
                    "ON `sync_outbox` (`workspaceId`, `status`, `sequence`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_sync_outbox_workspaceId_entityType_entityId` " +
                    "ON `sync_outbox` (`workspaceId`, `entityType`, `entityId`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_sync_outbox_workspaceId_entityType_parentId` " +
                    "ON `sync_outbox` (`workspaceId`, `entityType`, `parentId`)"
            )

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `sync_records` (
                    `workspaceId` TEXT NOT NULL,
                    `entityType` TEXT NOT NULL,
                    `entityId` TEXT NOT NULL,
                    `serverRevision` INTEGER NOT NULL,
                    `deleted` INTEGER NOT NULL,
                    `payload` TEXT,
                    `updatedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`workspaceId`, `entityType`, `entityId`)
                )
                """.trimIndent()
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_sync_records_workspaceId_entityType` " +
                    "ON `sync_records` (`workspaceId`, `entityType`)"
            )

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `sync_tombstones` (
                    `workspaceId` TEXT NOT NULL,
                    `entityType` TEXT NOT NULL,
                    `entityId` TEXT NOT NULL,
                    `revision` INTEGER NOT NULL,
                    `deletedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`workspaceId`, `entityType`, `entityId`)
                )
                """.trimIndent()
            )

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `sync_cursors` (
                    `workspaceId` TEXT NOT NULL,
                    `cursor` INTEGER NOT NULL,
                    `bootstrapCompleted` INTEGER NOT NULL,
                    `needsReauthentication` INTEGER NOT NULL,
                    `lastError` TEXT,
                    `updatedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`workspaceId`)
                )
                """.trimIndent()
            )
        }
    }

    /**
     * Adds retained conflict snapshots and the last-success timestamp used by the sync
     * status screen. Existing queued work and server snapshots stay exactly as they were.
     */
    val MIGRATION_3_4 = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE `sync_cursors` ADD COLUMN `lastSuccessAt` INTEGER")
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `sync_conflicts` (
                    `workspaceId` TEXT NOT NULL,
                    `entityType` TEXT NOT NULL,
                    `entityId` TEXT NOT NULL,
                    `parentId` TEXT,
                    `localPayload` TEXT NOT NULL,
                    `serverPayload` TEXT,
                    `basePayload` TEXT,
                    `serverRevision` INTEGER NOT NULL,
                    `serverDeleted` INTEGER NOT NULL,
                    `createdAt` INTEGER NOT NULL,
                    `updatedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`workspaceId`, `entityType`, `entityId`)
                )
                """.trimIndent()
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_sync_conflicts_workspaceId_entityType` " +
                    "ON `sync_conflicts` (`workspaceId`, `entityType`)"
            )
        }
    }

    /**
     * Adds the explicit guest-import snapshot and resumable progress metadata. It never
     * copies a guest row into an account workspace; only a confirmed import does that.
     */
    val MIGRATION_4_5 = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `guest_import_sessions` (
                    `id` TEXT NOT NULL,
                    `accountWorkspaceId` TEXT NOT NULL,
                    `sourceWorkspaceId` TEXT NOT NULL,
                    `status` TEXT NOT NULL,
                    `totalJobs` INTEGER NOT NULL,
                    `totalSteps` INTEGER NOT NULL,
                    `copiedJobs` INTEGER NOT NULL,
                    `copiedSteps` INTEGER NOT NULL,
                    `syncedJobs` INTEGER NOT NULL,
                    `syncedSteps` INTEGER NOT NULL,
                    `lastError` TEXT,
                    `createdAt` INTEGER NOT NULL,
                    `updatedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_guest_import_sessions_accountWorkspaceId` " +
                    "ON `guest_import_sessions` (`accountWorkspaceId`)"
            )

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `guest_import_items` (
                    `sessionId` TEXT NOT NULL,
                    `entityType` TEXT NOT NULL,
                    `sourceId` TEXT NOT NULL,
                    `targetId` TEXT NOT NULL,
                    `parentSourceId` TEXT,
                    `parentTargetId` TEXT,
                    `payload` TEXT NOT NULL,
                    `position` INTEGER NOT NULL,
                    `status` TEXT NOT NULL,
                    `lastError` TEXT,
                    `updatedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`sessionId`, `entityType`, `sourceId`)
                )
                """.trimIndent()
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_guest_import_items_sessionId_status` " +
                    "ON `guest_import_items` (`sessionId`, `status`)"
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS `index_guest_import_items_sessionId_entityType_sourceId` " +
                    "ON `guest_import_items` (`sessionId`, `entityType`, `sourceId`)"
            )
        }
    }

    val ALL = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
}
