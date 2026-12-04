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

    val ALL = arrayOf(MIGRATION_1_2)
}
