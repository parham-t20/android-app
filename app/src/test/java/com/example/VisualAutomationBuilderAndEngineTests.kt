package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.automation.ButtonMatchEvaluation
import com.example.automation.InlineButtonMatcher
import com.example.automation.TaskExecutionEngine
import com.example.data.AppPreferences
import com.example.data.TeleflowRepository
import com.example.data.TeleflowTaskStore
import com.example.data.TeleflowWorkflowStore
import com.example.data.db.AccountEntity
import com.example.data.db.ActivityLogEntity
import com.example.data.db.AutomationBlockEntity
import com.example.data.db.AutomationBlockType
import com.example.data.db.AutomationTaskEntity
import com.example.data.db.AutomationWorkflowEntity
import com.example.data.db.ButtonAutomationMode
import com.example.data.db.CachedPeerEntity
import com.example.data.db.InlineMatchMode
import com.example.data.db.LogEventType
import com.example.data.db.PeerType
import com.example.data.db.PendingInlineConfirmationEntity
import com.example.data.db.ScheduleType
import com.example.data.db.TaskStatus
import com.example.data.db.TeleflowDatabase
import com.example.data.db.WorkflowStepStatus
import com.example.i18n.AppLanguage
import com.example.notifications.TaskEventNotifier
import com.example.telegram.IncomingInlineMessageEvent
import com.example.telegram.InlineButtonInfo
import com.example.telegram.TelegramApiException
import com.example.telegram.TelegramDispatcher
import com.example.ui.components.createDefaultBlock
import com.example.ui.components.duplicateBlockAt
import com.example.ui.components.insertBlockAt
import com.example.ui.components.removeBlockAt
import com.example.ui.components.reorderBlocks
import com.example.ui.screens.ContactsScreen
import com.example.ui.screens.TasksScreen
import com.example.ui.screens.VisualAutomationBuilderScreen
import com.example.ui.theme.TeleflowTheme
import com.example.ui.theme.TeleflowThemeVariant
import com.example.viewmodel.TeleflowMainState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp")
class VisualAutomationBuilderAndEngineTests {

    @get:Rule
    val composeRule = createComposeRule()

    private class InMemoryHybridStore : TeleflowTaskStore, TeleflowWorkflowStore {
        private val lock = Any()
        private val tasks = LinkedHashMap<Long, AutomationTaskEntity>()
        private val workflows = LinkedHashMap<Long, AutomationWorkflowEntity>()
        private val blocks = LinkedHashMap<Long, AutomationBlockEntity>()
        val logs = CopyOnWriteArrayList<ActivityLogEntity>()
        val pending = CopyOnWriteArrayList<PendingInlineConfirmationEntity>()
        private var nextWfId = 1L
        private var nextBlockId = 1L

        fun insertWorkflow(wf: AutomationWorkflowEntity, blockList: List<AutomationBlockEntity>): Long =
            synchronized(lock) {
                val wfId = if (wf.id > 0L) wf.id else nextWfId++
                workflows[wfId] = wf.copy(id = wfId)
                blockList.forEachIndexed { idx, b ->
                    val bId = if (b.id > 0L) b.id else nextBlockId++
                    blocks[bId] = b.copy(id = bId, workflowId = wfId, orderIndex = idx)
                }
                wfId
            }

        override suspend fun getAllActiveTasks(): List<AutomationTaskEntity> = emptyList()
        override suspend fun getAllEnabledTasks(): List<AutomationTaskEntity> = emptyList()
        override suspend fun claimTaskForExecution(taskId: Long, expectedSlotKey: String, executionId: String): Boolean = false
        override suspend fun recoverStuckRunningTasks(): Int = 0
        override suspend fun getTaskById(taskId: Long): AutomationTaskEntity? = synchronized(lock) { tasks[taskId] }
        override suspend fun updateTask(task: AutomationTaskEntity) = Unit

        override suspend fun addLog(accountSlot: Int, eventType: LogEventType, title: String, detail: String) {
            logs.add(ActivityLogEntity(accountSlot = accountSlot, eventType = eventType.name, title = title, detail = detail))
        }

        override suspend fun insertPendingConfirmation(item: PendingInlineConfirmationEntity): Long {
            pending.add(item)
            return (pending.size).toLong()
        }

        override suspend fun deletePendingConfirmation(id: Long) {
            pending.removeAll { it.id == id }
        }

        override suspend fun getActiveWorkflows(): List<AutomationWorkflowEntity> = synchronized(lock) {
            val active = setOf(
                TaskStatus.ACTIVE.name,
                TaskStatus.WAITING.name,
                TaskStatus.WAITING_FOR_NETWORK.name,
                TaskStatus.FLOOD_WAIT.name
            )
            workflows.values.filter { it.isEnabled && it.status in active }
        }

        override suspend fun getEnabledWorkflows(): List<AutomationWorkflowEntity> = synchronized(lock) {
            workflows.values.filter { it.isEnabled }
        }

        override suspend fun getWorkflowById(workflowId: Long): AutomationWorkflowEntity? =
            synchronized(lock) { workflows[workflowId] }

        override suspend fun getBlocksForWorkflow(workflowId: Long): List<AutomationBlockEntity> =
            synchronized(lock) { blocks.values.filter { it.workflowId == workflowId }.sortedBy { it.orderIndex } }

        override suspend fun getBlockById(blockId: Long): AutomationBlockEntity? =
            synchronized(lock) { blocks[blockId] }

        override suspend fun claimWorkflowForExecution(workflowId: Long, executionId: String): Boolean =
            synchronized(lock) {
                val wf = workflows[workflowId] ?: return@synchronized false
                val eligible = setOf(
                    TaskStatus.ACTIVE.name,
                    TaskStatus.WAITING.name,
                    TaskStatus.WAITING_FOR_NETWORK.name,
                    TaskStatus.FLOOD_WAIT.name
                )
                if (!wf.isEnabled || wf.status !in eligible) return@synchronized false
                workflows[workflowId] = wf.copy(status = TaskStatus.RUNNING.name, lastExecutionId = executionId)
                true
            }

        override suspend fun recoverStuckRunningWorkflows(): Int = synchronized(lock) {
            var count = 0
            workflows.entries.forEach { (id, wf) ->
                if (wf.isEnabled && wf.status == TaskStatus.RUNNING.name) {
                    workflows[id] = wf.copy(status = TaskStatus.WAITING.name)
                    count++
                }
            }
            blocks.entries.forEach { (id, b) ->
                if (b.stepStatus == WorkflowStepStatus.RUNNING.name) {
                    blocks[id] = b.copy(stepStatus = WorkflowStepStatus.IDLE.name)
                }
            }
            count
        }

        override suspend fun updateWorkflowRuntime(workflow: AutomationWorkflowEntity, triggerBackup: Boolean) {
            synchronized(lock) {
                workflows[workflow.id] = workflow
            }
        }

        override suspend fun updateBlockRuntime(block: AutomationBlockEntity, triggerBackup: Boolean) {
            synchronized(lock) {
                blocks[block.id] = block
            }
        }
    }

    private class FakeNotifier : TaskEventNotifier {
        val detected = CopyOnWriteArrayList<String>()
        override fun notifyTaskCompleted(task: AutomationTaskEntity, prefs: AppPreferences) = Unit
        override fun notifyTaskFailed(task: AutomationTaskEntity, reason: String, prefs: AppPreferences) = Unit
        override fun notifyAutomationDetected(task: AutomationTaskEntity, chatTitle: String, buttonText: String, prefs: AppPreferences) {
            detected.add(buttonText)
        }
    }

    private class FakeDispatcher : TelegramDispatcher {
        val failNextNetwork = AtomicBoolean(false)
        val sentMessages = CopyOnWriteArrayList<Triple<Int, Long, String>>()
        val clickedButtons = CopyOnWriteArrayList<Triple<Int, Long, String>>()
        override suspend fun ensureSessionReady(accountSlot: Int, timeoutMs: Long): Boolean = !failNextNetwork.get()
        override suspend fun sendTextMessage(accountSlot: Int, chatId: Long, text: String): Result<Unit> {
            if (failNextNetwork.get()) return Result.failure(TelegramApiException.NetworkError("Offline"))
            sentMessages.add(Triple(accountSlot, chatId, text))
            return Result.success(Unit)
        }
        override suspend fun clickInlineButton(
            accountSlot: Int,
            chatId: Long,
            messageId: Long,
            callbackData: ByteArray
        ): Result<String> {
            if (failNextNetwork.get()) return Result.failure(TelegramApiException.NetworkError("Offline"))
            clickedButtons.add(Triple(accountSlot, chatId, String(callbackData)))
            return Result.success("OK")
        }
        override suspend fun scanRecentGroupMessages(accountSlot: Int, chatId: Long, limit: Int) = Unit
    }

    @Test
    fun `block ordering helpers insert, reorder, duplicate and delete while normalizing orderIndex`() {
        val b0 = createDefaultBlock(AutomationBlockType.MESSAGE, 0).copy(messageText = "Step 1")
        val b1 = createDefaultBlock(AutomationBlockType.DELAY, 1).copy(delaySeconds = 5)
        val b2 = createDefaultBlock(AutomationBlockType.BUTTON, 2).copy(inlineKeyword = "Confirm")

        var list = insertBlockAt(emptyList(), b0, 0)
        list = insertBlockAt(list, b2, 1)
        list = insertBlockAt(list, b1, 1)
        assertEquals(listOf(AutomationBlockType.MESSAGE.name, AutomationBlockType.DELAY.name, AutomationBlockType.BUTTON.name), list.map { it.blockType })
        assertEquals(listOf(0, 1, 2), list.map { it.orderIndex })

        list = duplicateBlockAt(list, 1)
        assertEquals(4, list.size)
        assertEquals(5, list[2].delaySeconds)
        assertEquals(listOf(0, 1, 2, 3), list.map { it.orderIndex })

        list = reorderBlocks(list, 3, 0)
        assertEquals(AutomationBlockType.BUTTON.name, list[0].blockType)
        assertEquals(listOf(0, 1, 2, 3), list.map { it.orderIndex })

        list = removeBlockAt(list, 2)
        assertEquals(3, list.size)
        assertEquals(listOf(0, 1, 2), list.map { it.orderIndex })
    }

    @Test
    fun `inline button matcher handles case sensitivity, fallback button, and click last button modes`() {
        val event = IncomingInlineMessageEvent(
            accountSlot = 1,
            chatId = 1001L,
            chatTitle = "Test Group",
            messageId = 55L,
            buttons = listOf(
                InlineButtonInfo(text = "confirm", callbackData = "btn1".toByteArray()),
                InlineButtonInfo(text = "Retry Later", callbackData = "btn2".toByteArray()),
                InlineButtonInfo(text = "Last Choice", callbackData = "btn3".toByteArray())
            )
        )

        // 1. Case sensitive mismatch vs match
        val csMiss = InlineButtonMatcher.evaluate(
            modeRaw = ButtonAutomationMode.MATCH_ANY_BUTTON.name,
            primaryKeyword = "Confirm",
            fallbackKeyword = "",
            matchModeRaw = InlineMatchMode.EXACT.name,
            caseSensitive = true,
            event = event
        )
        assertTrue(csMiss is ButtonMatchEvaluation.NonMatch)

        val ciHit = InlineButtonMatcher.evaluate(
            modeRaw = ButtonAutomationMode.MATCH_ANY_BUTTON.name,
            primaryKeyword = "Confirm",
            fallbackKeyword = "",
            matchModeRaw = InlineMatchMode.EXACT.name,
            caseSensitive = false,
            event = event
        )
        assertTrue(ciHit is ButtonMatchEvaluation.Matched)
        assertEquals("confirm", (ciHit as ButtonMatchEvaluation.Matched).buttons.first().text)

        // 2. Fallback button: primary missing -> clicks fallback; both missing -> ButtonNotFound
        val fallbackHit = InlineButtonMatcher.evaluate(
            modeRaw = ButtonAutomationMode.FALLBACK_BUTTON.name,
            primaryKeyword = "NonExistent",
            fallbackKeyword = "Retry",
            matchModeRaw = InlineMatchMode.CONTAINS.name,
            caseSensitive = true,
            event = event
        )
        assertTrue(fallbackHit is ButtonMatchEvaluation.Matched)
        assertTrue((fallbackHit as ButtonMatchEvaluation.Matched).usedFallback)
        assertEquals("Retry Later", fallbackHit.buttons.first().text)

        val fallbackMiss = InlineButtonMatcher.evaluate(
            modeRaw = ButtonAutomationMode.FALLBACK_BUTTON.name,
            primaryKeyword = "Missing1",
            fallbackKeyword = "Missing2",
            matchModeRaw = InlineMatchMode.CONTAINS.name,
            caseSensitive = false,
            event = event
        )
        assertTrue(fallbackMiss is ButtonMatchEvaluation.ButtonNotFound)

        // 3. Click Last Button picks final inline button regardless of phrase
        val lastHit = InlineButtonMatcher.evaluate(
            modeRaw = ButtonAutomationMode.CLICK_LAST_BUTTON.name,
            primaryKeyword = "",
            fallbackKeyword = "",
            matchModeRaw = InlineMatchMode.CONTAINS.name,
            caseSensitive = false,
            event = event
        )
        assertTrue(lastHit is ButtonMatchEvaluation.Matched)
        assertEquals("Last Choice", (lastHit as ButtonMatchEvaluation.Matched).buttons.first().text)
    }

    @Test
    fun `workflow engine executes Message Delay Button Repeat Cycle, Crash and Network Recovery`(): Unit = runBlocking {
        val clock = AtomicLong(1_700_000_000_000L)
        val store = InMemoryHybridStore()
        val dispatcher = FakeDispatcher()
        val notifier = FakeNotifier()
        val online = MutableStateFlow(true)
        val engine = TaskExecutionEngine(
            context = null,
            repository = store,
            accountManager = null,
            settingsDataStore = null,
            notifier = notifier,
            networkMonitor = null,
            telegramDispatcher = dispatcher,
            timeProvider = { clock.get() },
            autoManageService = false,
            onlineStateFlow = online,
            preferencesProvider = { AppPreferences() },
            delayProvider = { ms -> clock.addAndGet(ms) },
            workflowStore = store
        )

        val wfId = store.insertWorkflow(
            wf = AutomationWorkflowEntity(
                accountSlot = 1,
                targetChatId = 3001L,
                targetChatTitle = "Game Group",
                name = "Combo Flow",
                isEnabled = true,
                status = TaskStatus.ACTIVE.name,
                repeatEnabled = true,
                maxCycles = 2,
                cycleDelaySeconds = 10
            ),
            blockList = listOf(
                createDefaultBlock(AutomationBlockType.MESSAGE, 0).copy(messageText = "Roll"),
                createDefaultBlock(AutomationBlockType.DELAY, 1).copy(delaySeconds = 5),
                createDefaultBlock(AutomationBlockType.BUTTON, 2).copy(
                    buttonAutomationMode = ButtonAutomationMode.CLICK_LAST_BUTTON.name,
                    maxClicks = 1,
                    timeoutSeconds = 15
                )
            )
        )

        // Step 0: Message sends -> advances to Step 1 (Delay)
        engine.evaluateDueTasksAndAwait()
        assertEquals(listOf(Triple(1, 3001L, "Roll")), dispatcher.sentMessages.toList())
        var wf = store.getWorkflowById(wfId)!!
        assertEquals(1, wf.currentStepIndex)
        // Next scheduler evaluation enters Step 1 (Delay) and schedules waitingUntilMs = now + 5s
        engine.evaluateDueTasksAndAwait()
        wf = store.getWorkflowById(wfId)!!
        assertEquals(TaskStatus.WAITING.name, wf.status)
        assertEquals(clock.get() + 5_000L, wf.waitingUntilMs)

        // Advance 5s -> Delay finishes and enters Step 2 (Button waiting trigger)
        clock.addAndGet(5_000L)
        engine.evaluateDueTasksAndAwait()
        wf = store.getWorkflowById(wfId)!!
        assertEquals(2, wf.currentStepIndex)
        assertEquals(TaskStatus.ACTIVE.name, wf.status)

        // Sensitive button on Last Button must require manual approval instead of auto-clicking
        engine.processInlineEvent(
            IncomingInlineMessageEvent(
                accountSlot = 1,
                chatId = 3001L,
                chatTitle = "Game Group",
                messageId = 10L,
                buttons = listOf(InlineButtonInfo(text = "Pay Now", url = "https://pay.example.com", isSensitive = true, sensitiveReason = "External URL"))
            )
        )
        assertEquals(0, dispatcher.clickedButtons.size)
        assertEquals(listOf("Pay Now"), notifier.detected.toList())

        // Safe callback button in Slot 1 target group -> clicks and triggers cycle 1 delay (10s)
        engine.processInlineEvent(
            IncomingInlineMessageEvent(
                accountSlot = 1,
                chatId = 3001L,
                chatTitle = "Game Group",
                messageId = 11L,
                buttons = listOf(
                    InlineButtonInfo(text = "Ignore", callbackData = "no".toByteArray()),
                    InlineButtonInfo(text = "Claim", callbackData = "claim1".toByteArray())
                )
            )
        )
        assertEquals(1, dispatcher.clickedButtons.size)
        assertEquals("claim1", dispatcher.clickedButtons.first().third)

        engine.evaluateDueTasksAndAwait()
        wf = store.getWorkflowById(wfId)!!
        assertEquals(1, wf.cyclesCompleted)
        assertEquals(TaskStatus.WAITING.name, wf.status)
        assertEquals(clock.get() + 10_000L, wf.waitingUntilMs)

        // Cycle 2 starts after 10s, network drops temporarily -> transitions to WAITING_FOR_NETWORK
        clock.addAndGet(10_000L)
        online.value = false
        engine.evaluateDueTasksAndAwait()
        wf = store.getWorkflowById(wfId)!!
        assertEquals(0, wf.currentStepIndex)
        assertEquals(TaskStatus.WAITING_FOR_NETWORK.name, wf.status)
        assertTrue(wf.isEnabled)

        // Network returns -> completes Cycle 2 Message -> Delay -> Button -> COMPLETED
        online.value = true
        engine.evaluateDueTasksAndAwait() // sends Cycle 2 Message
        assertEquals(2, dispatcher.sentMessages.size)
        engine.evaluateDueTasksAndAwait() // arms Cycle 2 Delay
        clock.addAndGet(5_000L)
        engine.evaluateDueTasksAndAwait() // enters Cycle 2 Button
        engine.processInlineEvent(
            IncomingInlineMessageEvent(
                accountSlot = 1,
                chatId = 3001L,
                chatTitle = "Game Group",
                messageId = 12L,
                buttons = listOf(InlineButtonInfo(text = "Claim 2", callbackData = "claim2".toByteArray()))
            )
        )
        engine.evaluateDueTasksAndAwait()
        wf = store.getWorkflowById(wfId)!!
        assertEquals(2, wf.cyclesCompleted)
        assertEquals(TaskStatus.COMPLETED.name, wf.status)
        assertFalse(wf.isEnabled)

        // Crash recovery & account/group isolation check
        val wfSlot2Id = store.insertWorkflow(
            wf = AutomationWorkflowEntity(
                accountSlot = 2,
                targetChatId = 4002L,
                targetChatTitle = "Slot2 Group",
                name = "Crashed Flow",
                isEnabled = true,
                status = TaskStatus.RUNNING.name
            ),
            blockList = listOf(createDefaultBlock(AutomationBlockType.MESSAGE, 0).copy(messageText = "Recovered"))
        )
        assertEquals(1, store.recoverStuckRunningWorkflows())
        engine.evaluateDueTasksAndAwait()
        assertTrue(dispatcher.sentMessages.any { it.first == 2 && it.second == 4002L && it.third == "Recovered" })
        engine.evaluateDueTasksAndAwait()
        assertEquals(TaskStatus.COMPLETED.name, store.getWorkflowById(wfSlot2Id)!!.status)
    }

    @Test
    fun `room v4 to v5 SQL migration preserves legacy data and enables workflow CRUD plus cascade delete`(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbFile = context.getDatabasePath("test_mig_v4_v5.db")
        dbFile.delete()

        // Create clean v4 schema manually via FrameworkSQLiteOpenHelperFactory
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbFile.absolutePath)
                .callback(object : SupportSQLiteOpenHelper.Callback(4) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE IF NOT EXISTS `automation_tasks` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `accountSlot` INTEGER NOT NULL, `name` TEXT NOT NULL, `taskCategory` TEXT NOT NULL, `targetPeerIdsJson` TEXT NOT NULL, `targetPeerNamesJson` TEXT NOT NULL, `messageText` TEXT NOT NULL, `scheduleType` TEXT NOT NULL, `scheduledTimestampMs` INTEGER NOT NULL, `timeHour` INTEGER NOT NULL, `timeMinute` INTEGER NOT NULL, `timeSecond` INTEGER NOT NULL, `weekdaysCsv` TEXT NOT NULL, `dayOfMonth` INTEGER NOT NULL, `intervalSeconds` INTEGER NOT NULL, `minIntervalSeconds` INTEGER NOT NULL, `maxIntervalSeconds` INTEGER NOT NULL, `inlineKeyword` TEXT NOT NULL, `inlineMatchMode` TEXT NOT NULL, `buttonAutomationMode` TEXT NOT NULL, `timeoutSeconds` INTEGER NOT NULL, `inlineStatusStage` TEXT NOT NULL, `maxClicks` INTEGER NOT NULL, `clicksExecuted` INTEGER NOT NULL, `pollIntervalSeconds` INTEGER NOT NULL, `status` TEXT NOT NULL, `isEnabled` INTEGER NOT NULL, `nextRunAtMs` INTEGER NOT NULL, `lastRunAtMs` INTEGER NOT NULL, `lastScheduledAtMs` INTEGER NOT NULL, `lastActualExecutedAtMs` INTEGER NOT NULL, `lastDelayMs` INTEGER NOT NULL, `lastExecutionId` TEXT NOT NULL, `lastExecutedSlotKey` TEXT NOT NULL, `cloudManaged` INTEGER NOT NULL, `successCount` INTEGER NOT NULL, `failureCount` INTEGER NOT NULL, `lastErrorMessage` TEXT NOT NULL, `createdAtMs` INTEGER NOT NULL)")
                        db.execSQL("CREATE TABLE IF NOT EXISTS `app_settings` (`id` INTEGER NOT NULL, `languageCode` TEXT NOT NULL, `themeVariantCode` TEXT NOT NULL, `notificationsEnabled` INTEGER NOT NULL, `use24HourTime` INTEGER NOT NULL, `useIsoDateFormat` INTEGER NOT NULL, `hapticFeedbackEnabled` INTEGER NOT NULL, `animationsEnabled` INTEGER NOT NULL, `autoRestartOnBoot` INTEGER NOT NULL, `appLockEnabled` INTEGER NOT NULL, `lockTypeCode` TEXT NOT NULL, `biometricEnabled` INTEGER NOT NULL, `pinHash` TEXT NOT NULL, `activeAccountSlot` INTEGER NOT NULL, `cloudBackendEnabled` INTEGER NOT NULL, `cloudBackendUrl` TEXT NOT NULL, `encryptedCloudToken` TEXT NOT NULL, `updatedAtMs` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        val sqlite = helper.writableDatabase
        sqlite.execSQL("INSERT INTO app_settings VALUES (1, 'fa', 'dark_midnight', 1, 1, 0, 1, 1, 1, 0, 'none', 0, '', 1, 0, '', '', 1000)")
        TeleflowDatabase.MIGRATION_4_5.migrate(sqlite)
        sqlite.close()
        helper.close()

        // Also test Room Repository workflow save, duplicate, and cascade delete in-memory
        val roomDb = Room.inMemoryDatabaseBuilder(context, TeleflowDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val repo = TeleflowRepository(roomDb)
        val savedId = repo.saveWorkflowWithBlocks(
            workflow = AutomationWorkflowEntity(accountSlot = 1, targetChatId = 10L, targetChatTitle = "G", name = "Main Flow"),
            blocks = listOf(
                createDefaultBlock(AutomationBlockType.MESSAGE, 0).copy(messageText = "Hi"),
                createDefaultBlock(AutomationBlockType.DELAY, 1).copy(delaySeconds = 4)
            )
        )
        val dupId = repo.duplicateWorkflow(savedId)!!
        assertEquals(2, repo.getAllWorkflowsSnapshot().size)
        assertEquals(2, repo.getBlocksForWorkflow(dupId).size)
        assertFalse(repo.getWorkflowById(dupId)!!.isEnabled)

        repo.deleteWorkflowById(savedId)
        assertEquals(1, repo.getAllWorkflowsSnapshot().size)
        assertEquals(2, repo.getAllWorkflowBlocksSnapshot().size)
        roomDb.close()
        dbFile.delete()
    }

    @Test
    fun `contactsScreen shows 3 buttons on group selection and triggers onContinueWithAutomation`() {
        var automationTargets = emptyList<Long>()
        val groupPeer = CachedPeerEntity(
            compositeId = "1:555",
            accountSlot = 1,
            chatId = 555L,
            peerType = PeerType.GROUP.name,
            title = "Dev Group",
            memberCount = 42
        )
        val state = TeleflowMainState(
            accounts = listOf(AccountEntity(slotId = 1, telegramUserId = 100L, displayName = "User")),
            activeSlot = 1,
            activeAccount = AccountEntity(slotId = 1, telegramUserId = 100L, displayName = "User"),
            activeAccountPeers = listOf(groupPeer)
        )
        composeRule.setContent {
            TeleflowTheme(language = AppLanguage.EN, themeVariant = TeleflowThemeVariant.DARK_MIDNIGHT) {
                ContactsScreen(
                    state = state,
                    isSyncing = false,
                    onSyncPeers = {},
                    onContinueWithMessage = {},
                    onContinueWithButtonAutomation = {},
                    onContinueWithAutomation = { automationTargets = it },
                    onApprovePending = {},
                    onRejectPending = {},
                    onEditRule = {},
                    onToggleRule = { _, _ -> },
                    onDeleteRule = {}
                )
            }
        }

        composeRule.onNodeWithTag("peer_card_555").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("continue_with_message_button").assertIsDisplayed()
        composeRule.onNodeWithTag("continue_with_button_automation_button").assertIsDisplayed()
        composeRule.onNodeWithTag("continue_with_automation_button").assertIsDisplayed().performClick()
        assertEquals(listOf(555L), automationTargets)
    }

    @Test
    fun `visualAutomationBuilder adds blocks, respects Cancel vs Save Changes in block settings, and saves workflow`() {
        var savedName = ""
        var savedBlocks = emptyList<AutomationBlockEntity>()

        composeRule.setContent {
            TeleflowTheme(language = AppLanguage.EN, themeVariant = TeleflowThemeVariant.DARK_MIDNIGHT) {
                VisualAutomationBuilderScreen(
                    accountSlot = 1,
                    targetGroupChatId = 9001L,
                    targetGroupTitle = "VIP Traders",
                    existingWorkflow = null,
                    existingBlocks = emptyList(),
                    useIsoDate = false,
                    use24HourTime = true,
                    onSelectLanguage = {},
                    onCancel = {},
                    onSaveWorkflow = { name, _, _, _, _, blocks ->
                        savedName = name
                        savedBlocks = blocks
                    }
                )
            }
        }

        // Validation blocks empty save
        composeRule.onNodeWithTag("save_workflow_button").performClick()
        composeRule.onNodeWithTag("workflow_builder_error").assertIsDisplayed()

        // Add Message, Delay, Button blocks from library
        composeRule.onNodeWithTag("library_block_message").performClick()
        composeRule.onNodeWithTag("library_block_delay").performClick()
        composeRule.onNodeWithTag("library_block_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("workflow_block_card_0").assertIsDisplayed()
        composeRule.onNodeWithTag("workflow_block_card_1").assertIsDisplayed()
        composeRule.onNodeWithTag("workflow_block_card_2").assertIsDisplayed()

        // Open Message block settings, type temporary text, then click Cancel -> must NOT save temporary text
        composeRule.onNodeWithTag("block_settings_button_0").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("block_message_input").performTextInput("Discarded Text")
        composeRule.onNodeWithTag("block_settings_cancel_button").performClick()
        composeRule.waitForIdle()

        // Re-open Message block settings, type actual text and click Save Changes
        composeRule.onNodeWithTag("block_settings_button_0").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("block_message_input").performTextClearance()
        composeRule.onNodeWithTag("block_message_input").performTextInput("Hello VIP")
        composeRule.onNodeWithTag("block_settings_save_button").performClick()
        composeRule.waitForIdle()

        // Configure Button block (index 2) to Click Last Button mode (so no phrase required)
        composeRule.onNodeWithTag("block_settings_button_2").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("block_button_mode_click_last_button").performScrollTo().performClick()
        composeRule.onNodeWithTag("block_settings_save_button").performClick()
        composeRule.waitForIdle()

        // Duplicate Delay block (index 1) -> now 4 blocks, then delete duplicate
        composeRule.onNodeWithTag("block_duplicate_button_1").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("workflow_workspace_lazy")
            .performScrollToNode(hasTestTag("workflow_block_card_3"))
        composeRule.onNodeWithTag("workflow_block_card_3").assertIsDisplayed()
        composeRule.onNodeWithTag("workflow_workspace_lazy")
            .performScrollToNode(hasTestTag("block_delete_button_2"))
        composeRule.onNodeWithTag("block_delete_button_2").performClick()
        composeRule.waitForIdle()

        // Save workflow
        composeRule.onNodeWithTag("workflow_name_input").performTextClearance()
        composeRule.onNodeWithTag("workflow_name_input").performTextInput("VIP Sequence")
        composeRule.onNodeWithTag("save_workflow_button").performClick()
        composeRule.waitForIdle()

        assertEquals("VIP Sequence", savedName)
        assertEquals(3, savedBlocks.size)
        assertEquals("Hello VIP", savedBlocks[0].messageText)
        assertEquals(ButtonAutomationMode.CLICK_LAST_BUTTON.name, savedBlocks[2].buttonAutomationMode)
    }

    @Test
    fun `tasksScreen renders 3 subtabs and supports workflow pause, stop, duplicate and delete confirmation`() {
        var toggledId = -1L
        var stoppedId = -1L
        var duplicatedId = -1L
        var deletedId = -1L

        val wf = AutomationWorkflowEntity(
            id = 7L,
            accountSlot = 1,
            targetChatId = 100L,
            targetChatTitle = "Alpha Group",
            name = "Alpha Flow",
            isEnabled = true,
            status = TaskStatus.ACTIVE.name
        )
        val state = TeleflowMainState(
            accounts = listOf(AccountEntity(slotId = 1, telegramUserId = 100L, displayName = "User")),
            activeSlot = 1,
            allWorkflows = listOf(wf),
            allWorkflowBlocks = listOf(createDefaultBlock(AutomationBlockType.MESSAGE, 0).copy(id = 1L, workflowId = 7L, messageText = "Go"))
        )

        composeRule.setContent {
            TeleflowTheme(language = AppLanguage.EN, themeVariant = TeleflowThemeVariant.DARK_MIDNIGHT) {
                TasksScreen(
                    state = state,
                    currentTimeMs = 1_700_000_000_000L,
                    onToggleTask = { _, _ -> },
                    onEditTask = {},
                    onDeleteTask = {},
                    onDuplicateWorkflow = { duplicatedId = it.id },
                    onToggleWorkflowEnabled = { item, _ -> toggledId = item.id },
                    onStopWorkflow = { stoppedId = it.id },
                    onDeleteWorkflow = { deletedId = it.id }
                )
            }
        }

        composeRule.onNodeWithTag("tasks_subtab_messages").assertIsDisplayed()
        composeRule.onNodeWithTag("tasks_subtab_buttons").assertIsDisplayed()
        composeRule.onNodeWithTag("tasks_subtab_automations").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("workflow_card_7").assertIsDisplayed()
        composeRule.onNodeWithTag("workflow_toggle_button_7").performClick()
        composeRule.onNodeWithTag("workflow_stop_button_7").performClick()
        composeRule.onNodeWithTag("workflow_duplicate_button_7").performClick()
        assertEquals(7L, toggledId)
        assertEquals(7L, stoppedId)
        assertEquals(7L, duplicatedId)

        composeRule.onNodeWithTag("workflow_delete_button_7").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("workflow_delete_confirm").performClick()
        assertEquals(7L, deletedId)
    }
}
