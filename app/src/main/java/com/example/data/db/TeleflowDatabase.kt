package com.example.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        AccountEntity::class,
        CachedPeerEntity::class,
        AutomationTaskEntity::class,
        ActivityLogEntity::class,
        PendingInlineConfirmationEntity::class,
        AppSettingsEntity::class,
        AutomationWorkflowEntity::class,
        AutomationBlockEntity::class
    ],
    version = 5,
    exportSchema = false
)
abstract class TeleflowDatabase : RoomDatabase() {
    abstract fun accountDao(): AccountDao
    abstract fun cachedPeerDao(): CachedPeerDao
    abstract fun automationTaskDao(): AutomationTaskDao
    abstract fun activityLogDao(): ActivityLogDao
    abstract fun pendingInlineConfirmationDao(): PendingInlineConfirmationDao
    abstract fun appSettingsDao(): AppSettingsDao
    abstract fun automationWorkflowDao(): AutomationWorkflowDao

    companion object {
        @Volatile
        private var INSTANCE: TeleflowDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cached_peers ADD COLUMN avatarFileId INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE automation_tasks ADD COLUMN inlineMatchMode TEXT NOT NULL DEFAULT 'CONTAINS'")
                db.execSQL("ALTER TABLE automation_tasks ADD COLUMN inlineStatusStage TEXT NOT NULL DEFAULT 'NONE'")
                db.execSQL("ALTER TABLE automation_tasks ADD COLUMN lastScheduledAtMs INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE automation_tasks ADD COLUMN lastActualExecutedAtMs INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE automation_tasks ADD COLUMN lastDelayMs INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE automation_tasks ADD COLUMN lastExecutionId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE automation_tasks ADD COLUMN cloudManaged INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE automation_tasks ADD COLUMN buttonAutomationMode TEXT NOT NULL DEFAULT 'MATCH_ANY_BUTTON'")
                db.execSQL("ALTER TABLE automation_tasks ADD COLUMN timeoutSeconds INTEGER NOT NULL DEFAULT 10")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `app_settings` (
                        `id` INTEGER NOT NULL,
                        `languageCode` TEXT NOT NULL,
                        `themeVariantCode` TEXT NOT NULL,
                        `notificationsEnabled` INTEGER NOT NULL,
                        `use24HourTime` INTEGER NOT NULL,
                        `useIsoDateFormat` INTEGER NOT NULL,
                        `hapticFeedbackEnabled` INTEGER NOT NULL,
                        `animationsEnabled` INTEGER NOT NULL,
                        `autoRestartOnBoot` INTEGER NOT NULL,
                        `appLockEnabled` INTEGER NOT NULL,
                        `lockTypeCode` TEXT NOT NULL,
                        `biometricEnabled` INTEGER NOT NULL,
                        `pinHash` TEXT NOT NULL,
                        `activeAccountSlot` INTEGER NOT NULL,
                        `cloudBackendEnabled` INTEGER NOT NULL,
                        `cloudBackendUrl` TEXT NOT NULL,
                        `encryptedCloudToken` TEXT NOT NULL,
                        `updatedAtMs` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE automation_tasks ADD COLUMN fallbackKeyword TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE automation_tasks ADD COLUMN caseSensitive INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE app_settings ADD COLUMN animationSpeedCode TEXT NOT NULL DEFAULT 'fast'")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `automation_workflows` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `accountSlot` INTEGER NOT NULL,
                        `targetChatId` INTEGER NOT NULL,
                        `targetChatTitle` TEXT NOT NULL,
                        `name` TEXT NOT NULL,
                        `isEnabled` INTEGER NOT NULL,
                        `status` TEXT NOT NULL,
                        `currentStepIndex` INTEGER NOT NULL,
                        `repeatEnabled` INTEGER NOT NULL,
                        `maxCycles` INTEGER NOT NULL,
                        `cyclesCompleted` INTEGER NOT NULL,
                        `cycleDelaySeconds` INTEGER NOT NULL,
                        `waitingUntilMs` INTEGER NOT NULL,
                        `lastRunAtMs` INTEGER NOT NULL,
                        `nextRunAtMs` INTEGER NOT NULL,
                        `lastExecutionId` TEXT NOT NULL,
                        `lastErrorMessage` TEXT NOT NULL,
                        `createdAtMs` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_automation_workflows_accountSlot_targetChatId` ON `automation_workflows` (`accountSlot`, `targetChatId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_automation_workflows_status` ON `automation_workflows` (`status`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `automation_blocks` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `workflowId` INTEGER NOT NULL,
                        `orderIndex` INTEGER NOT NULL,
                        `blockType` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `isEnabled` INTEGER NOT NULL,
                        `messageText` TEXT NOT NULL,
                        `scheduleType` TEXT NOT NULL,
                        `scheduledTimestampMs` INTEGER NOT NULL,
                        `timeHour` INTEGER NOT NULL,
                        `timeMinute` INTEGER NOT NULL,
                        `timeSecond` INTEGER NOT NULL,
                        `weekdaysCsv` TEXT NOT NULL,
                        `dayOfMonth` INTEGER NOT NULL,
                        `intervalSeconds` INTEGER NOT NULL,
                        `minIntervalSeconds` INTEGER NOT NULL,
                        `maxIntervalSeconds` INTEGER NOT NULL,
                        `lastExecutedSlotKey` TEXT NOT NULL,
                        `buttonAutomationMode` TEXT NOT NULL,
                        `inlineKeyword` TEXT NOT NULL,
                        `fallbackKeyword` TEXT NOT NULL,
                        `inlineMatchMode` TEXT NOT NULL,
                        `caseSensitive` INTEGER NOT NULL,
                        `maxClicks` INTEGER NOT NULL,
                        `clicksExecuted` INTEGER NOT NULL,
                        `timeoutSeconds` INTEGER NOT NULL,
                        `delaySeconds` INTEGER NOT NULL,
                        `stepStatus` TEXT NOT NULL,
                        `lastStepRunAtMs` INTEGER NOT NULL,
                        `lastStepError` TEXT NOT NULL,
                        FOREIGN KEY(`workflowId`) REFERENCES `automation_workflows`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_automation_blocks_workflowId_orderIndex` ON `automation_blocks` (`workflowId`, `orderIndex`)")
            }
        }

        fun getInstance(context: Context): TeleflowDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    TeleflowDatabase::class.java,
                    "teleflow_vault.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}

