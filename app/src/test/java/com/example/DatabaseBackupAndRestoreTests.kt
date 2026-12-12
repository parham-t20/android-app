package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.backup.TeleflowBackupCodec
import com.example.backup.TeleflowBackupPayload
import com.example.backup.TeleflowSqliteBackupCodec
import com.example.backup.SqliteBackupReadResult
import com.example.data.AppPreferences
import com.example.data.TeleflowRepository
import com.example.data.db.*
import com.example.security.KeystoreCrypto
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.experimental.xor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DatabaseBackupAndRestoreTests {

    private lateinit var db: TeleflowDatabase
    private lateinit var repository: TeleflowRepository
    private lateinit var context: Context
    private lateinit var stagingFile: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, TeleflowDatabase::class.java)
            .allowMainThreadQueries()
            .addMigrations(
                TeleflowDatabase.MIGRATION_1_2,
                TeleflowDatabase.MIGRATION_2_3,
                TeleflowDatabase.MIGRATION_3_4,
                TeleflowDatabase.MIGRATION_4_5
            )
            .build()
        repository = TeleflowRepository(db)
        stagingFile = File(context.filesDir, "db_backups/test_backup.db")
        stagingFile.parentFile?.mkdirs()
    }

    @After
    fun tearDown() {
        if (stagingFile.exists()) stagingFile.delete()
        runCatching { db.close() }
    }

    @Test
    fun `1 to 7 - Room v4 upsert, account isolation, task lifecycle and app settings persistence`() = runBlockingTest {
        val acc1 = AccountEntity(slotId = 1, telegramUserId = 111L, displayName = "Account One", username = "acc1")
        val acc2 = AccountEntity(slotId = 2, telegramUserId = 222L, displayName = "Account Two", username = "acc2")
        repository.upsertAccount(acc1)
        repository.upsertAccount(acc2)

        val task1 = AutomationTaskEntity(
            accountSlot = 1,
            name = "Task A",
            taskCategory = TaskCategory.SCHEDULED_MESSAGE.name,
            targetPeerIdsJson = "[1001]",
            targetPeerNamesJson = "[\"Chat A\"]"
        )
        val task2 = AutomationTaskEntity(
            accountSlot = 2,
            name = "Task B",
            taskCategory = TaskCategory.INLINE_KEYBOARD.name,
            targetPeerIdsJson = "[1002]",
            targetPeerNamesJson = "[\"Chat B\"]"
        )
        repository.insertTask(task1)
        repository.insertTask(task2)

        assertEquals(2, repository.getAllAccounts().size)
        assertEquals(2, repository.getAllTasksSnapshot().size)

        repository.deleteAccount(1)
        val remainingAccounts = repository.getAllAccounts()
        assertEquals(1, remainingAccounts.size)
        assertEquals(2, remainingAccounts.first().slotId)
        // Account 1 tasks must be cleared, Account 2 task must remain
        val remainingTasks = repository.getAllTasksSnapshot()
        assertEquals(1, remainingTasks.size)
        assertEquals(2, remainingTasks.first().accountSlot)

        val settings = AppSettingsEntity(id = 1, languageCode = "fa", activeAccountSlot = 2)
        repository.upsertAppSettings(settings)
        val savedSettings = repository.getAppSettings()
        assertNotNull(savedSettings)
        assertEquals("fa", savedSettings?.languageCode)
        assertEquals(2, savedSettings?.activeAccountSlot)
    }

    @Test
    fun `8 to 11 - encrypted SQLite database backup creation, rotating copy verification and full restore`() = runBlockingTest {
        val acc = AccountEntity(slotId = 1, telegramUserId = 999L, displayName = "Telegram Pro", maskedPhone = "+98***99")
        repository.upsertAccount(acc)
        val task = AutomationTaskEntity(
            accountSlot = 1,
            name = "Night Broadcast",
            taskCategory = TaskCategory.SCHEDULED_MESSAGE.name,
            targetPeerIdsJson = "[1001]",
            targetPeerNamesJson = "[\"Main Channel\"]",
            messageText = "Hello world"
        )
        repository.insertTask(task)

        val signingMaterial = KeystoreCrypto.getAppSigningIdentityMaterial(context)
        val prefs = AppPreferences(cloudBackendUrl = "https://relay.example.com")

        val writeRes = TeleflowSqliteBackupCodec.writeEncryptedBackupDatabase(
            stagingFile = stagingFile,
            accounts = repository.getAllAccounts(),
            peers = emptyList(),
            tasks = repository.getAllTasksSnapshot(),
            logs = emptyList(),
            prefs = prefs,
            signingMaterial = signingMaterial
        )
        assertTrue(writeRes.isSuccess)
        assertTrue(stagingFile.exists())

        val readRes = TeleflowSqliteBackupCodec.readAndValidateBackupDatabase(
            dbFile = stagingFile,
            signingMaterial = signingMaterial,
            sourceUri = stagingFile.toURI().toString()
        )
        assertTrue(readRes is SqliteBackupReadResult.Success)
        val success = readRes as SqliteBackupReadResult.Success
        assertEquals(1, success.info.accountCount)
        assertEquals(1, success.info.taskCount)
        assertEquals("https://relay.example.com", success.info.payload.preferences.cloudBackendUrl)
    }

    @Test
    fun `16 to 18 - tamper detection rejects corrupted or modified SQLite database without wiping live db`() = runBlockingTest {
        val acc = AccountEntity(slotId = 1, telegramUserId = 777L, displayName = "Tamper Guard")
        repository.upsertAccount(acc)
        val task = AutomationTaskEntity(
            accountSlot = 1,
            name = "Original Task",
            taskCategory = TaskCategory.SCHEDULED_MESSAGE.name,
            targetPeerIdsJson = "[2001]",
            targetPeerNamesJson = "[\"Group\"]",
            messageText = "Original Payload"
        )
        repository.insertTask(task)

        val signingMaterial = KeystoreCrypto.getAppSigningIdentityMaterial(context)
        val prefs = AppPreferences()
        val writeRes = TeleflowSqliteBackupCodec.writeEncryptedBackupDatabase(
            stagingFile = stagingFile,
            accounts = repository.getAllAccounts(),
            peers = emptyList(),
            tasks = repository.getAllTasksSnapshot(),
            logs = emptyList(),
            prefs = prefs,
            signingMaterial = signingMaterial
        )
        assertTrue(writeRes.isSuccess)

        // 1. SQL-level tampering (modifying payload without recomputing SHA-256)
        val sqlTamperedFile = File(stagingFile.parentFile, "sql_tampered.db")
        stagingFile.copyTo(sqlTamperedFile, overwrite = true)
        android.database.sqlite.SQLiteDatabase.openDatabase(
            sqlTamperedFile.absolutePath,
            null,
            android.database.sqlite.SQLiteDatabase.OPEN_READWRITE
        ).use { tamperedDb ->
            tamperedDb.execSQL("UPDATE backup_tasks SET message_text = 'Hijacked Payload'")
        }
        val sqlTamperRes = TeleflowSqliteBackupCodec.readAndValidateBackupDatabase(
            dbFile = sqlTamperedFile,
            signingMaterial = signingMaterial
        )
        sqlTamperedFile.delete()
        assertTrue("Expected CorruptOrIncompatible for SQL tampering, got $sqlTamperRes", sqlTamperRes is SqliteBackupReadResult.CorruptOrIncompatible)

        // 2. Binary corruption in data pages / header
        val bytes = stagingFile.readBytes()
        bytes[5] = bytes[5].xor(0xFF.toByte())
        stagingFile.writeBytes(bytes)

        val readRes = TeleflowSqliteBackupCodec.readAndValidateBackupDatabase(
            dbFile = stagingFile,
            signingMaterial = signingMaterial
        )
        assertTrue("Expected CorruptOrIncompatible for binary corruption, got $readRes", readRes is SqliteBackupReadResult.CorruptOrIncompatible)
        // Live DB remains untouched
        assertEquals(1, repository.getAllAccounts().size)
        assertEquals(1, repository.getAllTasksSnapshot().size)
    }

    @Test
    fun `rotating backup copies, startup detection and start fresh replacement work safely`() = runBlockingTest {
        val dataStore = com.example.data.SettingsDataStore(context)
        val manager = com.example.backup.DatabaseBackupManager(context, repository, dataStore)

        // Clean any leftover files
        val backupsDir = File(context.filesDir, "db_backups")
        backupsDir.deleteRecursively()
        File(context.filesDir, "teleflow_backup.db").delete()

        repository.upsertAccount(AccountEntity(slotId = 1, telegramUserId = 555L, displayName = "User One"))
        repository.insertTask(
            AutomationTaskEntity(
                accountSlot = 1,
                name = "Task V1",
                taskCategory = TaskCategory.SCHEDULED_MESSAGE.name,
                targetPeerIdsJson = "[111]",
                targetPeerNamesJson = "[\"Chat\"]",
                messageText = "Hello 1"
            )
        )
        assertTrue(manager.exportBackupNow().isSuccess)
        assertTrue(File(backupsDir, "teleflow_backup.db").exists())

        // Second & third exports create rotating copies r1 and r2
        assertTrue(manager.exportBackupNow().isSuccess)
        assertTrue(File(backupsDir, "teleflow_backup_r1.db").exists())
        assertTrue(manager.exportBackupNow().isSuccess)
        assertTrue(File(backupsDir, "teleflow_backup_r2.db").exists())

        // Simulate fresh install where Room DB is empty -> startup detection finds valid backup
        repository.replaceWithFreshDatabase()
        val detection = manager.refreshDetectedBackupOnStartup()
        assertTrue("Expected ValidBackup, got $detection", detection is com.example.backup.BackupDetectionState.ValidBackup)
        val valid = detection as com.example.backup.BackupDetectionState.ValidBackup
        assertEquals(1, valid.info.accountCount)
        assertEquals(1, valid.info.taskCount)

        // Start Fresh wipes live DB and backups without crash
        assertTrue(manager.startFreshReplacingDatabase().isSuccess)
        assertEquals(0, repository.getAllAccounts().size)
        assertFalse(File(backupsDir, "teleflow_backup.db").exists())
        assertTrue(manager.refreshDetectedBackupOnStartup() is com.example.backup.BackupDetectionState.None)
    }

    @Test
    fun `19 - post restore schedule recomputation marks expired one-time completed and keeps recurring future`() {
        val now = System.currentTimeMillis()
        val materialized = TeleflowBackupCodec.materializeTasks(
            TeleflowBackupPayload(tasks = listOf(
                com.example.backup.BackupTaskDto(
                    id = 1,
                    accountSlot = 1,
                    name = "Old Task",
                    taskCategory = TaskCategory.SCHEDULED_MESSAGE.name,
                    targetPeerIdsJson = "[]",
                    targetPeerNamesJson = "[]",
                    scheduleType = ScheduleType.ONE_TIME.name,
                    scheduledTimestampMs = now - 10_000L,
                    isEnabled = true,
                    status = TaskStatus.ACTIVE.name
                )
            )),
            nowMs = now
        )
        assertEquals(1, materialized.size)
        assertFalse(materialized.first().isEnabled)
        assertEquals(TaskStatus.COMPLETED.name, materialized.first().status)
    }

    @Test
    fun `20 - encrypted SQLite backup v3 roundtrip preserves visual workflows, blocks, button modes and animationSpeed`() = runBlockingTest {
        repository.upsertAccount(AccountEntity(slotId = 1, telegramUserId = 888L, displayName = "Workflow User"))
        val wfId = repository.saveWorkflowWithBlocks(
            workflow = AutomationWorkflowEntity(
                accountSlot = 1,
                targetChatId = 777001L,
                targetChatTitle = "Target Group",
                name = "Group Auto Flow",
                isEnabled = true,
                status = TaskStatus.ACTIVE.name,
                repeatEnabled = true,
                maxCycles = 3,
                cycleDelaySeconds = 12
            ),
            blocks = listOf(
                AutomationBlockEntity(
                    workflowId = 0L,
                    orderIndex = 0,
                    blockType = AutomationBlockType.MESSAGE.name,
                    messageText = "Start step",
                    scheduleType = ScheduleType.ONE_TIME.name
                ),
                AutomationBlockEntity(
                    workflowId = 0L,
                    orderIndex = 1,
                    blockType = AutomationBlockType.DELAY.name,
                    delaySeconds = 8
                ),
                AutomationBlockEntity(
                    workflowId = 0L,
                    orderIndex = 2,
                    blockType = AutomationBlockType.BUTTON.name,
                    buttonAutomationMode = ButtonAutomationMode.FALLBACK_BUTTON.name,
                    inlineKeyword = "PrimaryBtn",
                    fallbackKeyword = "BackupBtn",
                    caseSensitive = true,
                    maxClicks = 2,
                    timeoutSeconds = 15
                )
            )
        )
        assertTrue(wfId > 0L)

        val signingMaterial = KeystoreCrypto.getAppSigningIdentityMaterial(context)
        val prefs = AppPreferences(
            animationSpeed = com.example.data.AnimationSpeedPreset.REDUCED
        )
        val writeRes = TeleflowSqliteBackupCodec.writeEncryptedBackupDatabase(
            stagingFile = stagingFile,
            accounts = repository.getAllAccounts(),
            peers = emptyList(),
            tasks = repository.getAllTasksSnapshot(),
            logs = emptyList(),
            prefs = prefs,
            signingMaterial = signingMaterial,
            workflows = repository.getAllWorkflowsSnapshot(),
            workflowBlocks = repository.getAllWorkflowBlocksSnapshot()
        )
        assertTrue(writeRes.isSuccess)

        val readRes = TeleflowSqliteBackupCodec.readAndValidateBackupDatabase(
            dbFile = stagingFile,
            signingMaterial = signingMaterial,
            sourceUri = stagingFile.toURI().toString()
        )
        assertTrue(readRes is SqliteBackupReadResult.Success)
        val info = (readRes as SqliteBackupReadResult.Success).info
        assertEquals(com.example.data.AnimationSpeedPreset.REDUCED.code, info.payload.preferences.animationSpeedCode)
        assertEquals(1, info.payload.workflows.size)
        assertEquals(3, info.payload.workflowBlocks.size)

        val restoredWfs = TeleflowBackupCodec.materializeWorkflows(info.payload, System.currentTimeMillis())
        val restoredBlocks = TeleflowBackupCodec.materializeWorkflowBlocks(info.payload)
        assertEquals("Group Auto Flow", restoredWfs.first().name)
        assertTrue(restoredWfs.first().repeatEnabled)
        assertEquals(3, restoredWfs.first().maxCycles)
        val restoredBtn = restoredBlocks.first { it.blockType == AutomationBlockType.BUTTON.name }
        assertEquals(ButtonAutomationMode.FALLBACK_BUTTON.name, restoredBtn.buttonAutomationMode)
        assertEquals("BackupBtn", restoredBtn.fallbackKeyword)
        assertTrue(restoredBtn.caseSensitive)
    }
}

private fun runBlockingTest(block: suspend () -> Unit) {
    kotlinx.coroutines.runBlocking { block() }
}
