package com.example

import com.example.automation.TaskExecutionEngine
import com.example.data.AppPreferences
import com.example.data.TeleflowTaskStore
import com.example.data.db.ActivityLogEntity
import com.example.data.db.AutomationTaskEntity
import com.example.data.db.ButtonAutomationMode
import com.example.data.db.InlineActionStage
import com.example.data.db.InlineMatchMode
import com.example.data.db.LogEventType
import com.example.data.db.PendingInlineConfirmationEntity
import com.example.data.db.ScheduleType
import com.example.data.db.TaskCategory
import com.example.data.db.TaskStatus
import com.example.notifications.TaskEventNotifier
import com.example.scheduler.ScheduleCalculator
import com.example.telegram.IncomingInlineMessageEvent
import com.example.telegram.InlineButtonInfo
import com.example.telegram.TelegramApiException
import com.example.telegram.TelegramDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Comprehensive verification suite for TELEFLOW background, Sleep/Screen-Off, process recreation,
 * boot recovery, network disconnection recovery, and dual-account isolation (Tests 01 - 08).
 */
class BackgroundExecutionTests {

    private class InMemoryTaskStore : TeleflowTaskStore {
        private val lock = Any()
        private val tasks = LinkedHashMap<Long, AutomationTaskEntity>()
        val logs = CopyOnWriteArrayList<ActivityLogEntity>()
        val pendingConfirmations = CopyOnWriteArrayList<PendingInlineConfirmationEntity>()
        private var nextId = 1L

        fun insert(task: AutomationTaskEntity): AutomationTaskEntity = synchronized(lock) {
            val id = if (task.id > 0L) task.id else nextId++
            val saved = task.copy(id = id)
            tasks[id] = saved
            saved
        }

        override suspend fun getAllActiveTasks(): List<AutomationTaskEntity> = synchronized(lock) {
            val activeStatuses = setOf(
                TaskStatus.ACTIVE.name,
                TaskStatus.WAITING.name,
                TaskStatus.WAITING_FOR_NETWORK.name,
                TaskStatus.FLOOD_WAIT.name
            )
            tasks.values.filter { it.isEnabled && it.status in activeStatuses }
        }

        override suspend fun getAllEnabledTasks(): List<AutomationTaskEntity> = synchronized(lock) {
            tasks.values.filter { it.isEnabled }
        }

        override suspend fun claimTaskForExecution(
            taskId: Long,
            expectedSlotKey: String,
            executionId: String
        ): Boolean = synchronized(lock) {
            val existing = tasks[taskId] ?: return@synchronized false
            val eligible = setOf(
                TaskStatus.ACTIVE.name,
                TaskStatus.WAITING.name,
                TaskStatus.WAITING_FOR_NETWORK.name,
                TaskStatus.FLOOD_WAIT.name
            )
            if (!existing.isEnabled || existing.status !in eligible || existing.lastExecutedSlotKey == expectedSlotKey) {
                return@synchronized false
            }
            tasks[taskId] = existing.copy(
                status = TaskStatus.RUNNING.name,
                lastExecutionId = executionId
            )
            true
        }

        override suspend fun recoverStuckRunningTasks(): Int = synchronized(lock) {
            var count = 0
            tasks.entries.forEach { (id, task) ->
                if (task.status == TaskStatus.RUNNING.name && task.isEnabled) {
                    tasks[id] = task.copy(status = TaskStatus.WAITING.name)
                    count++
                }
            }
            count
        }

        override suspend fun getTaskById(taskId: Long): AutomationTaskEntity? = synchronized(lock) {
            tasks[taskId]
        }

        override suspend fun updateTask(task: AutomationTaskEntity) {
            synchronized(lock) {
                tasks[task.id] = task
            }
        }

        override suspend fun addLog(
            accountSlot: Int,
            eventType: LogEventType,
            title: String,
            detail: String
        ) {
            logs.add(
                ActivityLogEntity(
                    accountSlot = accountSlot,
                    eventType = eventType.name,
                    title = title,
                    detail = detail,
                    timestampMs = System.currentTimeMillis()
                )
            )
        }

        override suspend fun insertPendingConfirmation(item: PendingInlineConfirmationEntity): Long {
            pendingConfirmations.add(item)
            return item.id
        }

        override suspend fun deletePendingConfirmation(id: Long) {
            pendingConfirmations.removeAll { it.id == id }
        }
    }

    private class NoOpNotifier : TaskEventNotifier {
        val completed = CopyOnWriteArrayList<Long>()
        val failed = CopyOnWriteArrayList<Pair<Long, String>>()
        override fun notifyTaskCompleted(task: AutomationTaskEntity, prefs: AppPreferences) {
            completed.add(task.id)
        }

        override fun notifyTaskFailed(task: AutomationTaskEntity, reason: String, prefs: AppPreferences) {
            failed.add(task.id to reason)
        }

        override fun notifyAutomationDetected(
            task: AutomationTaskEntity,
            chatTitle: String,
            buttonText: String,
            prefs: AppPreferences
        ) = Unit
    }

    private data class SentRecord(
        val accountSlot: Int,
        val chatId: Long,
        val text: String,
        val executedAtMs: Long
    )

    private data class ClickedButtonRecord(
        val accountSlot: Int,
        val chatId: Long,
        val messageId: Long,
        val callbackData: ByteArray
    )

    private class FakeDispatcher(
        private val clock: AtomicLong
    ) : TelegramDispatcher {
        val readySlots = mutableMapOf(1 to true, 2 to true)
        val failNextNetwork = AtomicBoolean(false)
        val sent = CopyOnWriteArrayList<SentRecord>()
        val clicked = CopyOnWriteArrayList<ClickedButtonRecord>()
        var clickDelayMs: Long = 0L
        var forcedClickError: TelegramApiException? = null
        val ensuredSlots = CopyOnWriteArrayList<Int>()
        val scannedChats = CopyOnWriteArrayList<Pair<Int, Long>>()
        val refreshedSlots = CopyOnWriteArrayList<Int>()

        override suspend fun ensureSessionReady(accountSlot: Int, timeoutMs: Long): Boolean {
            ensuredSlots.add(accountSlot)
            return readySlots[accountSlot] ?: false
        }

        override suspend fun sendTextMessage(accountSlot: Int, chatId: Long, text: String): Result<Unit> {
            if (failNextNetwork.get()) {
                return Result.failure(TelegramApiException.NetworkError("Socket disconnected"))
            }
            sent.add(SentRecord(accountSlot, chatId, text, clock.get()))
            return Result.success(Unit)
        }

        override suspend fun clickInlineButton(
            accountSlot: Int,
            chatId: Long,
            messageId: Long,
            callbackData: ByteArray
        ): Result<String> {
            if (clickDelayMs > 0L) {
                delay(clickDelayMs)
            }
            forcedClickError?.let { return Result.failure(it) }
            clicked.add(ClickedButtonRecord(accountSlot, chatId, messageId, callbackData))
            return Result.success("Clicked")
        }

        override suspend fun scanRecentGroupMessages(accountSlot: Int, chatId: Long, limit: Int) {
            scannedChats.add(accountSlot to chatId)
        }

        override suspend fun refreshAccountTick(accountSlot: Int) {
            refreshedSlots.add(accountSlot)
        }
    }

    private fun createTask(
        accountSlot: Int,
        name: String,
        scheduleType: ScheduleType = ScheduleType.ONE_TIME,
        scheduledTimestampMs: Long,
        targetChatId: Long = 1001L + accountSlot
    ) = AutomationTaskEntity(
        accountSlot = accountSlot,
        name = name,
        taskCategory = TaskCategory.SCHEDULED_MESSAGE.name,
        targetPeerIdsJson = "[$targetChatId]",
        targetPeerNamesJson = "[\"Peer $targetChatId\"]",
        messageText = "Auto payload: $name",
        scheduleType = scheduleType.name,
        scheduledTimestampMs = scheduledTimestampMs,
        nextRunAtMs = scheduledTimestampMs,
        status = TaskStatus.WAITING.name,
        isEnabled = true
    )

    private fun formatAudit(task: AutomationTaskEntity): String {
        return "Sched=${task.lastScheduledAtMs}, Actual=${task.lastActualExecutedAtMs}, " +
            "Delay=${task.lastDelayMs}ms, Acc=${task.accountSlot}, Task=${task.id}, " +
            "Status=${task.status}, Error=${task.lastErrorMessage.ifBlank { "none" }}"
    }

    @Test
    fun test01_appOpenImmediateDueTaskExecutesWithZeroDelay() = runBlocking {
        val clock = AtomicLong(1_700_000_000_000L)
        val store = InMemoryTaskStore()
        val dispatcher = FakeDispatcher(clock)
        val online = MutableStateFlow(true)
        val engine = TaskExecutionEngine(
            context = null,
            repository = store,
            accountManager = null,
            settingsDataStore = null,
            notifier = NoOpNotifier(),
            networkMonitor = null,
            telegramDispatcher = dispatcher,
            timeProvider = { clock.get() },
            autoManageService = false,
            onlineStateFlow = online,
            preferencesProvider = { AppPreferences() }
        )

        val scheduledAt = clock.get() + 5_000L
        val saved = store.insert(createTask(1, "Test01 AppOpen", ScheduleType.ONE_TIME, scheduledAt))
        clock.set(scheduledAt)

        engine.evaluateDueTasksAndAwait()

        val result = store.getTaskById(saved.id)!!
        assertEquals(1, dispatcher.sent.size)
        assertEquals(TaskStatus.COMPLETED.name, result.status)
        assertEquals(0L, result.lastDelayMs)
        assertTrue(result.lastActualExecutedAtMs == scheduledAt)
        println("TEST 01 PASS: ${formatAudit(result)}")
    }

    @Test
    fun test02_screenOffSleepAlarmWakeExecutesOnceWithoutDrift() = runBlocking {
        val clock = AtomicLong(1_700_000_000_000L)
        val store = InMemoryTaskStore()
        val dispatcher = FakeDispatcher(clock)
        val online = MutableStateFlow(true)
        val engine = TaskExecutionEngine(
            context = null,
            repository = store,
            accountManager = null,
            settingsDataStore = null,
            notifier = NoOpNotifier(),
            networkMonitor = null,
            telegramDispatcher = dispatcher,
            timeProvider = { clock.get() },
            autoManageService = false,
            onlineStateFlow = online,
            preferencesProvider = { AppPreferences() }
        )

        val scheduledAt = clock.get() + 120_000L // 2 minutes later while screen off
        val saved = store.insert(createTask(1, "Test02 SleepWake", ScheduleType.ONE_TIME, scheduledAt))

        // Before due time -> must NOT run
        engine.evaluateDueTasksAndAwait()
        assertEquals(0, dispatcher.sent.size)

        // Exact alarm wakes device from Sleep at scheduled time (+40ms kernel wake jitter)
        clock.set(scheduledAt + 40L)
        engine.evaluateDueTasksAndAwait()

        val result = store.getTaskById(saved.id)!!
        assertEquals(1, dispatcher.sent.size)
        assertEquals(TaskStatus.COMPLETED.name, result.status)
        assertEquals(40L, result.lastDelayMs)
        println("TEST 02 PASS: ${formatAudit(result)}")
    }

    @Test
    fun test03_backgroundPeriodicTaskReschedulesCleanlyWithoutDuplicateSlot() = runBlocking {
        val clock = AtomicLong(1_700_000_000_000L)
        val store = InMemoryTaskStore()
        val dispatcher = FakeDispatcher(clock)
        val online = MutableStateFlow(true)
        val engine = TaskExecutionEngine(
            context = null,
            repository = store,
            accountManager = null,
            settingsDataStore = null,
            notifier = NoOpNotifier(),
            networkMonitor = null,
            telegramDispatcher = dispatcher,
            timeProvider = { clock.get() },
            autoManageService = false,
            onlineStateFlow = online,
            preferencesProvider = { AppPreferences() }
        )

        val firstDue = clock.get() + 20_000L
        val saved = store.insert(
            createTask(1, "Test03 BackgroundInterval", ScheduleType.CUSTOM_INTERVAL, firstDue)
                .copy(intervalSeconds = 20)
        )

        clock.set(firstDue)
        engine.evaluateDueTasksAndAwait()
        // Immediate duplicate evaluation at same timestamp must be skipped
        engine.evaluateDueTasksAndAwait()

        val afterFirst = store.getTaskById(saved.id)!!
        assertEquals(1, dispatcher.sent.size)
        assertEquals(TaskStatus.WAITING.name, afterFirst.status)
        assertEquals(firstDue + 20_000L, afterFirst.nextRunAtMs)

        // Advance to second scheduled interval
        clock.set(firstDue + 20_000L)
        engine.evaluateDueTasksAndAwait()
        val afterSecond = store.getTaskById(saved.id)!!
        assertEquals(2, dispatcher.sent.size)
        assertEquals(2, afterSecond.successCount)
        println("TEST 03 PASS: ${formatAudit(afterSecond)}")
    }

    @Test
    fun test04_appSwipedAwayFreshEngineResumesPersistedTasks() = runBlocking {
        val clock = AtomicLong(1_700_000_000_000L)
        val sharedDb = InMemoryTaskStore()
        val scheduledAt = clock.get() + 60_000L
        val saved = sharedDb.insert(createTask(1, "Test04 SwipedAway", ScheduleType.ONE_TIME, scheduledAt))

        // App swiped away -> new background engine instance wakes via Alarm/WorkManager using persisted DB
        clock.set(scheduledAt)
        val dispatcherAfterSwipe = FakeDispatcher(clock)
        val restartedEngine = TaskExecutionEngine(
            context = null,
            repository = sharedDb,
            accountManager = null,
            settingsDataStore = null,
            notifier = NoOpNotifier(),
            networkMonitor = null,
            telegramDispatcher = dispatcherAfterSwipe,
            timeProvider = { clock.get() },
            autoManageService = false,
            onlineStateFlow = MutableStateFlow(true),
            preferencesProvider = { AppPreferences() }
        )

        restartedEngine.evaluateDueTasksAndAwait()
        val result = sharedDb.getTaskById(saved.id)!!
        assertEquals(1, dispatcherAfterSwipe.sent.size)
        assertEquals(TaskStatus.COMPLETED.name, result.status)
        println("TEST 04 PASS: ${formatAudit(result)}")
    }

    @Test
    fun test05_appProcessRecreatedRecoversStuckRunningTaskAndExecutesSafely() = runBlocking {
        val clock = AtomicLong(1_700_000_000_000L)
        val store = InMemoryTaskStore()
        val scheduledAt = clock.get() + 10_000L

        // Simulate crash mid-flight leaving task stuck in RUNNING with old executionId
        val stuck = store.insert(
            createTask(1, "Test05 ProcessRecreated", ScheduleType.ONE_TIME, scheduledAt)
                .copy(status = TaskStatus.RUNNING.name, lastExecutionId = "crashed-exec-uuid")
        )

        clock.set(scheduledAt + 500L)
        val dispatcher = FakeDispatcher(clock)
        val newProcessEngine = TaskExecutionEngine(
            context = null,
            repository = store,
            accountManager = null,
            settingsDataStore = null,
            notifier = NoOpNotifier(),
            networkMonitor = null,
            telegramDispatcher = dispatcher,
            timeProvider = { clock.get() },
            autoManageService = false,
            onlineStateFlow = MutableStateFlow(true),
            preferencesProvider = { AppPreferences() }
        )

        val recovered = store.recoverStuckRunningTasks()
        assertEquals(1, recovered)
        newProcessEngine.evaluateDueTasksAndAwait()

        val result = store.getTaskById(stuck.id)!!
        assertEquals(1, dispatcher.sent.size)
        assertEquals(TaskStatus.COMPLETED.name, result.status)
        println("TEST 05 PASS: ${formatAudit(result)}")
    }

    @Test
    fun test06_deviceRestartReschedulesClockAndExecutesPostBootTasks() = runBlocking {
        val beforeReboot = 1_700_000_000_000L
        val clock = AtomicLong(beforeReboot)
        val store = InMemoryTaskStore()

        val dailyTask = store.insert(
            AutomationTaskEntity(
                accountSlot = 1,
                name = "Test06 BootRecovery",
                taskCategory = TaskCategory.SCHEDULED_MESSAGE.name,
                targetPeerIdsJson = "[2001]",
                targetPeerNamesJson = "[\"Boot Peer\"]",
                messageText = "Post-boot message",
                scheduleType = ScheduleType.DAILY.name,
                timeHour = 14,
                timeMinute = 30,
                timeSecond = 0,
                nextRunAtMs = beforeReboot + 1000L, // stale before reboot / clock jump
                status = TaskStatus.WAITING.name,
                isEnabled = true
            )
        )

        // Simulate device restart + time jump 10 hours later; BootCompletedReceiver recomputes wall-clock nextRunAtMs
        val afterBoot = beforeReboot + 36_000_000L
        clock.set(afterBoot)
        val recomputedRun = ScheduleCalculator.recomputeAfterClockOrTimezoneChange(dailyTask, afterBoot)
        assertTrue(recomputedRun > afterBoot)
        store.updateTask(dailyTask.copy(nextRunAtMs = recomputedRun))

        // Advance clock to recomputed due time after boot
        clock.set(recomputedRun)
        val dispatcher = FakeDispatcher(clock)
        val engine = TaskExecutionEngine(
            context = null,
            repository = store,
            accountManager = null,
            settingsDataStore = null,
            notifier = NoOpNotifier(),
            networkMonitor = null,
            telegramDispatcher = dispatcher,
            timeProvider = { clock.get() },
            autoManageService = false,
            onlineStateFlow = MutableStateFlow(true),
            preferencesProvider = { AppPreferences() }
        )

        engine.evaluateDueTasksAndAwait()
        val executed = store.getTaskById(dailyTask.id)!!
        assertEquals(1, dispatcher.sent.size)
        assertEquals(1, executed.successCount)
        assertTrue(executed.nextRunAtMs > recomputedRun)
        println("TEST 06 PASS: ${formatAudit(executed)}")
    }

    @Test
    fun test07_networkDisconnectedDefersGracefullyAndAutoResumesOnReconnect() = runBlocking {
        val clock = AtomicLong(1_700_000_000_000L)
        val store = InMemoryTaskStore()
        val dispatcher = FakeDispatcher(clock)
        val online = MutableStateFlow(false) // Offline at scheduled moment
        val engine = TaskExecutionEngine(
            context = null,
            repository = store,
            accountManager = null,
            settingsDataStore = null,
            notifier = NoOpNotifier(),
            networkMonitor = null,
            telegramDispatcher = dispatcher,
            timeProvider = { clock.get() },
            autoManageService = false,
            onlineStateFlow = online,
            preferencesProvider = { AppPreferences() }
        )

        val scheduledAt = clock.get() + 5_000L
        val saved = store.insert(createTask(1, "Test07 NetworkWait", ScheduleType.ONE_TIME, scheduledAt))

        clock.set(scheduledAt)
        engine.evaluateDueTasksAndAwait()

        val waiting = store.getTaskById(saved.id)!!
        assertEquals(0, dispatcher.sent.size)
        assertEquals(TaskStatus.WAITING_FOR_NETWORK.name, waiting.status)
        assertTrue(waiting.isEnabled)
        println("TEST 07 OFFLINE STATE: ${formatAudit(waiting)}")

        // Reconnect 3 seconds later -> must auto-execute without marking FAILED
        clock.set(scheduledAt + 3_000L)
        online.value = true
        engine.evaluateDueTasksAndAwait()

        val recovered = store.getTaskById(saved.id)!!
        assertEquals(1, dispatcher.sent.size)
        assertEquals(TaskStatus.COMPLETED.name, recovered.status)
        assertEquals(3_000L, recovered.lastDelayMs)
        println("TEST 07 PASS: ${formatAudit(recovered)}")
    }

    @Test
    fun test08_twoAccountsExecuteIndependentlyWithIsolatedSessionReadiness() = runBlocking {
        val clock = AtomicLong(1_700_000_000_000L)
        val store = InMemoryTaskStore()
        val dispatcher = FakeDispatcher(clock)
        val online = MutableStateFlow(true)
        val engine = TaskExecutionEngine(
            context = null,
            repository = store,
            accountManager = null,
            settingsDataStore = null,
            notifier = NoOpNotifier(),
            networkMonitor = null,
            telegramDispatcher = dispatcher,
            timeProvider = { clock.get() },
            autoManageService = false,
            onlineStateFlow = online,
            preferencesProvider = { AppPreferences() }
        )

        val scheduledAt = clock.get() + 10_000L
        val taskAcc1 = store.insert(createTask(1, "Test08 Slot1", ScheduleType.ONE_TIME, scheduledAt, targetChatId = 7001L))
        val taskAcc2 = store.insert(createTask(2, "Test08 Slot2", ScheduleType.ONE_TIME, scheduledAt, targetChatId = 8002L))

        // Account 1 connected, Account 2 temporarily offline
        dispatcher.readySlots[1] = true
        dispatcher.readySlots[2] = false
        clock.set(scheduledAt)
        engine.evaluateDueTasksAndAwait()

        val acc1After = store.getTaskById(taskAcc1.id)!!
        val acc2WhileDisconnected = store.getTaskById(taskAcc2.id)!!
        assertEquals(TaskStatus.COMPLETED.name, acc1After.status)
        assertEquals(TaskStatus.WAITING_FOR_NETWORK.name, acc2WhileDisconnected.status)
        assertEquals(listOf(1 to 7001L), dispatcher.sent.map { it.accountSlot to it.chatId })
        assertFalse(acc2WhileDisconnected.status == TaskStatus.COMPLETED.name)

        // Account 2 reconnects -> executes independently for slot 2
        dispatcher.readySlots[2] = true
        clock.set(acc2WhileDisconnected.nextRunAtMs)
        engine.evaluateDueTasksAndAwait()

        val acc2After = store.getTaskById(taskAcc2.id)!!
        assertEquals(TaskStatus.COMPLETED.name, acc2After.status)
        assertEquals(2, dispatcher.sent.size)
        assertTrue(dispatcher.sent.any { it.accountSlot == 1 && it.chatId == 7001L })
        assertTrue(dispatcher.sent.any { it.accountSlot == 2 && it.chatId == 8002L })
        println("TEST 08 PASS (Acc1): ${formatAudit(acc1After)}")
        println("TEST 08 PASS (Acc2): ${formatAudit(acc2After)}")
    }

    @Test
    fun test09_buttonAutomationMode1ClicksMatchingButtonInTargetGroup() = runBlocking {
        val clock = AtomicLong(1_700_000_000_000L)
        val store = InMemoryTaskStore()
        val dispatcher = FakeDispatcher(clock)
        val engine = TaskExecutionEngine(
            context = null,
            repository = store,
            accountManager = null,
            settingsDataStore = null,
            notifier = NoOpNotifier(),
            networkMonitor = null,
            telegramDispatcher = dispatcher,
            timeProvider = { clock.get() },
            autoManageService = false,
            onlineStateFlow = MutableStateFlow(true),
            preferencesProvider = { AppPreferences() }
        )

        val rule = store.insert(
            AutomationTaskEntity(
                accountSlot = 1,
                name = "Mode 01 Rule",
                taskCategory = TaskCategory.INLINE_KEYBOARD.name,
                targetPeerIdsJson = "[5001]",
                targetPeerNamesJson = "[\"VIP Group\"]",
                inlineKeyword = "پیشی",
                inlineMatchMode = InlineMatchMode.CONTAINS.name,
                buttonAutomationMode = ButtonAutomationMode.MATCH_ANY_BUTTON.name,
                maxClicks = 2,
                timeoutSeconds = 10,
                status = TaskStatus.ACTIVE.name,
                isEnabled = true
            )
        )

        engine.processInlineEvent(
            IncomingInlineMessageEvent(
                accountSlot = 1,
                chatId = 5001L,
                chatTitle = "VIP Group",
                messageId = 9001L,
                messageText = "Choose an option",
                buttons = listOf(
                    InlineButtonInfo(text = "انصراف", callbackData = byteArrayOf(1)),
                    InlineButtonInfo(text = "دریافت پیشی", callbackData = byteArrayOf(7, 8))
                )
            )
        )

        val updated = store.getTaskById(rule.id)!!
        assertEquals(1, dispatcher.clicked.size)
        assertEquals(9001L, dispatcher.clicked.first().messageId)
        assertEquals(1, updated.clicksExecuted)
        assertEquals(InlineActionStage.ACTION_COMPLETED.name, updated.inlineStatusStage)
    }

    @Test
    fun test10_buttonAutomationMode2MatchesOnlyRepliesToLatestOwnMessage() = runBlocking {
        val clock = AtomicLong(1_700_000_000_000L)
        val store = InMemoryTaskStore()
        val dispatcher = FakeDispatcher(clock)
        val engine = TaskExecutionEngine(
            context = null,
            repository = store,
            accountManager = null,
            settingsDataStore = null,
            notifier = NoOpNotifier(),
            networkMonitor = null,
            telegramDispatcher = dispatcher,
            timeProvider = { clock.get() },
            autoManageService = false,
            onlineStateFlow = MutableStateFlow(true),
            preferencesProvider = { AppPreferences() }
        )

        val rule = store.insert(
            AutomationTaskEntity(
                accountSlot = 1,
                name = "Mode 02 Reply Rule",
                taskCategory = TaskCategory.INLINE_KEYBOARD.name,
                targetPeerIdsJson = "[5002]",
                targetPeerNamesJson = "[\"Bot Group\"]",
                inlineKeyword = "تایید شد",
                inlineMatchMode = InlineMatchMode.CONTAINS.name,
                buttonAutomationMode = ButtonAutomationMode.MATCH_REPLY_MESSAGE.name,
                maxClicks = 1,
                timeoutSeconds = 10,
                status = TaskStatus.ACTIVE.name,
                isEnabled = true
            )
        )

        // 1. Reply to someone else or older message -> MUST be ignored even if text matches
        engine.processInlineEvent(
            IncomingInlineMessageEvent(
                accountSlot = 1,
                chatId = 5002L,
                chatTitle = "Bot Group",
                messageId = 101L,
                messageText = "سفارش شما تایید شد",
                replyToChatId = 5002L,
                replyToMessageId = 50L,
                isReplyToLatestOwnMessage = false,
                buttons = listOf(InlineButtonInfo(text = "کلیک", callbackData = byteArrayOf(1)))
            )
        )
        assertEquals(0, dispatcher.clicked.size)

        // 2. Reply to latest own message, matching text, but NO inline button -> BUTTON_NOT_FOUND
        engine.processInlineEvent(
            IncomingInlineMessageEvent(
                accountSlot = 1,
                chatId = 5002L,
                chatTitle = "Bot Group",
                messageId = 102L,
                messageText = "سفارش شما تایید شد",
                replyToChatId = 5002L,
                replyToMessageId = 80L,
                isReplyToLatestOwnMessage = true,
                buttons = emptyList()
            )
        )
        assertEquals(0, dispatcher.clicked.size)
        assertEquals(InlineActionStage.BUTTON_NOT_FOUND.name, store.getTaskById(rule.id)!!.inlineStatusStage)

        // 3. Reply to latest own message, matching text, WITH button -> clicks only that reply's button
        engine.processInlineEvent(
            IncomingInlineMessageEvent(
                accountSlot = 1,
                chatId = 5002L,
                chatTitle = "Bot Group",
                messageId = 103L,
                messageText = "درخواست تایید شد",
                replyToChatId = 5002L,
                replyToMessageId = 80L,
                isReplyToLatestOwnMessage = true,
                buttons = listOf(InlineButtonInfo(text = "ادامه", callbackData = byteArrayOf(9, 9)))
            )
        )

        val completed = store.getTaskById(rule.id)!!
        assertEquals(1, dispatcher.clicked.size)
        assertEquals(103L, dispatcher.clicked.first().messageId)
        assertEquals(TaskStatus.COMPLETED.name, completed.status)
        assertEquals(InlineActionStage.ACTION_COMPLETED.name, completed.inlineStatusStage)
    }

    @Test
    fun test11_inlineActionTimeoutCancelsOperationAndDoesNotRetry() = runBlocking {
        val clock = AtomicLong(1_700_000_000_000L)
        val store = InMemoryTaskStore()
        val dispatcher = FakeDispatcher(clock).apply {
            clickDelayMs = 2_500L // longer than 1s timeout
        }
        val engine = TaskExecutionEngine(
            context = null,
            repository = store,
            accountManager = null,
            settingsDataStore = null,
            notifier = NoOpNotifier(),
            networkMonitor = null,
            telegramDispatcher = dispatcher,
            timeProvider = { clock.get() },
            autoManageService = false,
            onlineStateFlow = MutableStateFlow(true),
            preferencesProvider = { AppPreferences() }
        )

        val rule = store.insert(
            AutomationTaskEntity(
                accountSlot = 1,
                name = "Timeout Rule",
                taskCategory = TaskCategory.INLINE_KEYBOARD.name,
                targetPeerIdsJson = "[5003]",
                targetPeerNamesJson = "[\"Slow Group\"]",
                inlineKeyword = "پیشی",
                inlineMatchMode = InlineMatchMode.CONTAINS.name,
                buttonAutomationMode = ButtonAutomationMode.MATCH_ANY_BUTTON.name,
                maxClicks = 3,
                timeoutSeconds = 1,
                status = TaskStatus.ACTIVE.name,
                isEnabled = true
            )
        )

        val slowEvent = IncomingInlineMessageEvent(
            accountSlot = 1,
            chatId = 5003L,
            chatTitle = "Slow Group",
            messageId = 301L,
            buttons = listOf(InlineButtonInfo(text = "پیشی", callbackData = byteArrayOf(5)))
        )

        engine.processInlineEvent(slowEvent)

        val afterTimeout = store.getTaskById(rule.id)!!
        assertEquals(0, dispatcher.clicked.size)
        assertEquals(InlineActionStage.ACTION_TIMEOUT.name, afterTimeout.inlineStatusStage)
        assertEquals(1, afterTimeout.failureCount)
        assertTrue(afterTimeout.lastErrorMessage.contains("Timed out after 1s"))

        // Duplicate delivery of the exact same message must NOT retry automatically
        dispatcher.clickDelayMs = 0L
        engine.processInlineEvent(slowEvent)
        assertEquals(0, dispatcher.clicked.size)
        assertEquals(1, store.getTaskById(rule.id)!!.failureCount)
    }

    @Test
    fun test12_inlineActionNetworkAndInvalidButtonErrorsReportSpecificStages() = runBlocking {
        val clock = AtomicLong(1_700_000_000_000L)
        val store = InMemoryTaskStore()
        val dispatcher = FakeDispatcher(clock)
        val engine = TaskExecutionEngine(
            context = null,
            repository = store,
            accountManager = null,
            settingsDataStore = null,
            notifier = NoOpNotifier(),
            networkMonitor = null,
            telegramDispatcher = dispatcher,
            timeProvider = { clock.get() },
            autoManageService = false,
            onlineStateFlow = MutableStateFlow(true),
            preferencesProvider = { AppPreferences() }
        )

        val rule = store.insert(
            AutomationTaskEntity(
                accountSlot = 1,
                name = "Error Stage Rule",
                taskCategory = TaskCategory.INLINE_KEYBOARD.name,
                targetPeerIdsJson = "[5004]",
                targetPeerNamesJson = "[\"Err Group\"]",
                inlineKeyword = "پیشی",
                inlineMatchMode = InlineMatchMode.CONTAINS.name,
                buttonAutomationMode = ButtonAutomationMode.MATCH_ANY_BUTTON.name,
                maxClicks = 2,
                timeoutSeconds = 10,
                status = TaskStatus.ACTIVE.name,
                isEnabled = true
            )
        )

        // Network failure during callback
        dispatcher.forcedClickError = TelegramApiException.NetworkError("Socket dropped")
        engine.processInlineEvent(
            IncomingInlineMessageEvent(
                accountSlot = 1,
                chatId = 5004L,
                chatTitle = "Err Group",
                messageId = 401L,
                buttons = listOf(InlineButtonInfo(text = "پیشی", callbackData = byteArrayOf(1)))
            )
        )
        assertEquals(InlineActionStage.NETWORK_ERROR.name, store.getTaskById(rule.id)!!.inlineStatusStage)

        // Invalid/expired button error -> BUTTON_NOT_FOUND
        dispatcher.forcedClickError = TelegramApiException.InvalidButtonError("BUTTON_DATA_INVALID")
        engine.processInlineEvent(
            IncomingInlineMessageEvent(
                accountSlot = 1,
                chatId = 5004L,
                chatTitle = "Err Group",
                messageId = 402L,
                buttons = listOf(InlineButtonInfo(text = "پیشی", callbackData = byteArrayOf(2)))
            )
        )
        assertEquals(InlineActionStage.BUTTON_NOT_FOUND.name, store.getTaskById(rule.id)!!.inlineStatusStage)
    }

    @Test
    fun test13_restoredFromJsonBackupResumesScheduledExecutionSafely() = runBlocking {
        val backupTime = 1_700_000_000_000L
        val clock = AtomicLong(backupTime)
        val taskBeforeCrash = createTask(
            accountSlot = 1,
            name = "Test13 RestoredInterval",
            scheduleType = ScheduleType.CUSTOM_INTERVAL,
            scheduledTimestampMs = backupTime + 20_000L
        ).copy(
            id = 42L,
            intervalSeconds = 20,
            status = TaskStatus.RUNNING.name,
            lastExecutionId = "stale-before-uninstall"
        )
        val payload = com.example.backup.TeleflowBackupCodec.buildPayload(
            accounts = emptyList(),
            peers = emptyList(),
            tasks = listOf(taskBeforeCrash),
            prefs = AppPreferences(),
            nowMs = backupTime,
            decryptFn = { it }
        )
        val encoded = com.example.backup.TeleflowBackupCodec.encode(payload)
        val decoded = com.example.backup.TeleflowBackupCodec.decodeOrNull(encoded)!!

        val restoreTime = backupTime + 15_000L
        val materialized = com.example.backup.TeleflowBackupCodec.materializeTasks(decoded, nowMs = restoreTime)
        assertEquals(1, materialized.size)
        val restoredTask = materialized.first()
        assertEquals("", restoredTask.lastExecutionId)
        assertFalse(restoredTask.status == TaskStatus.RUNNING.name)

        val store = InMemoryTaskStore().apply { insert(restoredTask) }
        val dispatcher = FakeDispatcher(clock)
        val engine = TaskExecutionEngine(
            context = null,
            repository = store,
            accountManager = null,
            settingsDataStore = null,
            notifier = NoOpNotifier(),
            networkMonitor = null,
            telegramDispatcher = dispatcher,
            timeProvider = { clock.get() },
            autoManageService = false,
            onlineStateFlow = MutableStateFlow(true),
            preferencesProvider = { AppPreferences() }
        )

        // Advance past recomputed due time -> executes cleanly exactly once
        clock.set(restoredTask.nextRunAtMs)
        engine.evaluateDueTasksAndAwait()
        engine.evaluateDueTasksAndAwait()
        assertEquals(1, dispatcher.sent.size)
        assertEquals(1, store.getTaskById(42L)!!.successCount)
    }

    @Test
    fun test14_inlineFallbackPollWarmsSessionBeforeScanningGroups() = runBlocking {
        val clock = AtomicLong(1_700_000_000_000L)
        val store = InMemoryTaskStore()
        val dispatcher = FakeDispatcher(clock)
        val engine = TaskExecutionEngine(
            context = null,
            repository = store,
            accountManager = null,
            settingsDataStore = null,
            notifier = NoOpNotifier(),
            networkMonitor = null,
            telegramDispatcher = dispatcher,
            timeProvider = { clock.get() },
            autoManageService = false,
            onlineStateFlow = MutableStateFlow(true),
            preferencesProvider = { AppPreferences() }
        )

        store.insert(
            AutomationTaskEntity(
                accountSlot = 2,
                name = "ClosedApp Inline Poll",
                taskCategory = TaskCategory.INLINE_KEYBOARD.name,
                targetPeerIdsJson = "[6001, 6002]",
                targetPeerNamesJson = "[\"G1\", \"G2\"]",
                inlineKeyword = "پیشی",
                pollIntervalSeconds = 15,
                lastRunAtMs = 0L,
                status = TaskStatus.ACTIVE.name,
                isEnabled = true
            )
        )

        dispatcher.readySlots[2] = false
        engine.runInlineFallbackPollIfDue()
        assertTrue(2 in dispatcher.ensuredSlots)
        assertEquals(0, dispatcher.scannedChats.size)

        dispatcher.ensuredSlots.clear()
        dispatcher.readySlots[2] = true
        engine.runInlineFallbackPollIfDue()
        assertTrue(2 in dispatcher.ensuredSlots)
        assertEquals(listOf(2 to 6001L, 2 to 6002L), dispatcher.scannedChats.toList())
    }

    @Test
    fun test15_fiveSequentialInlineClicksEnforceOneSecondCompletionPacingAndAuditLogs() = runBlocking {
        val clock = AtomicLong(1_700_000_000_000L)
        val store = InMemoryTaskStore()
        val recordedWaits = CopyOnWriteArrayList<Long>()
        val clickTimestamps = CopyOnWriteArrayList<Long>()
        val dispatcher = object : TelegramDispatcher {
            override suspend fun ensureSessionReady(accountSlot: Int, timeoutMs: Long): Boolean = true
            override suspend fun sendTextMessage(accountSlot: Int, chatId: Long, text: String) = Result.success(Unit)
            override suspend fun scanRecentGroupMessages(accountSlot: Int, chatId: Long, limit: Int) = Unit
            override suspend fun clickInlineButton(
                accountSlot: Int,
                chatId: Long,
                messageId: Long,
                callbackData: ByteArray
            ): Result<String> {
                val clickTime = clock.addAndGet(120L) // simulated 120ms Telegram callback RTT
                clickTimestamps.add(clickTime)
                return Result.success("OK")
            }
        }
        val engine = TaskExecutionEngine(
            context = null,
            repository = store,
            accountManager = null,
            settingsDataStore = null,
            notifier = NoOpNotifier(),
            networkMonitor = null,
            telegramDispatcher = dispatcher,
            timeProvider = { clock.get() },
            autoManageService = false,
            onlineStateFlow = MutableStateFlow(true),
            preferencesProvider = { AppPreferences() },
            delayProvider = { waitMs ->
                recordedWaits.add(waitMs)
                clock.addAndGet(waitMs)
            }
        )

        val rule = store.insert(
            AutomationTaskEntity(
                accountSlot = 1,
                name = "Fast 5x Clicker",
                taskCategory = TaskCategory.INLINE_KEYBOARD.name,
                targetPeerIdsJson = "[7001]",
                targetPeerNamesJson = "[\"Speed Group\"]",
                inlineKeyword = "پیشی",
                inlineMatchMode = InlineMatchMode.CONTAINS.name,
                buttonAutomationMode = ButtonAutomationMode.MATCH_ANY_BUTTON.name,
                maxClicks = 5,
                timeoutSeconds = 10,
                status = TaskStatus.ACTIVE.name,
                isEnabled = true
            )
        )

        for (i in 1..5) {
            engine.processInlineEvent(
                IncomingInlineMessageEvent(
                    accountSlot = 1,
                    chatId = 7001L,
                    chatTitle = "Speed Group",
                    messageId = 800L + i,
                    buttons = listOf(InlineButtonInfo(text = "کلیک پیشی $i", callbackData = byteArrayOf(i.toByte())))
                )
            )
        }

        val updated = store.getTaskById(rule.id)!!
        assertEquals(5, updated.clicksExecuted)
        assertEquals(TaskStatus.COMPLETED.name, updated.status)
        assertFalse(updated.isEnabled)
        assertEquals(listOf(1_000L, 1_000L, 1_000L, 1_000L), recordedWaits.toList())
        assertEquals(5, clickTimestamps.size)
        for (i in 1 until clickTimestamps.size) {
            assertEquals(1_120L, clickTimestamps[i] - clickTimestamps[i - 1])
        }
        val matchedLogs = store.logs.filter { it.eventType == LogEventType.INLINE_MATCHED.name }
        assertEquals(5, matchedLogs.size)
        assertTrue(matchedLogs.all {
            it.detail.contains("Exec=120ms") && it.detail.contains("Wait=") && it.detail.contains("Delay=")
        })
    }

    @Test
    fun test16_mode2ReplyRejectsCrossChatDeletedRefWrongTargetAndAllowsIndependentReplies() = runBlocking {
        val clock = AtomicLong(1_700_000_000_000L)
        val store = InMemoryTaskStore()
        val dispatcher = FakeDispatcher(clock)
        val engine = TaskExecutionEngine(
            context = null,
            repository = store,
            accountManager = null,
            settingsDataStore = null,
            notifier = NoOpNotifier(),
            networkMonitor = null,
            telegramDispatcher = dispatcher,
            timeProvider = { clock.get() },
            autoManageService = false,
            onlineStateFlow = MutableStateFlow(true),
            preferencesProvider = { AppPreferences() },
            delayProvider = { waitMs -> clock.addAndGet(waitMs) }
        )

        val rule = store.insert(
            AutomationTaskEntity(
                accountSlot = 1,
                name = "Strict Mode 02",
                taskCategory = TaskCategory.INLINE_KEYBOARD.name,
                targetPeerIdsJson = "[5002]",
                targetPeerNamesJson = "[\"Bot Group\"]",
                inlineKeyword = "تایید",
                inlineMatchMode = InlineMatchMode.CONTAINS.name,
                buttonAutomationMode = ButtonAutomationMode.MATCH_REPLY_MESSAGE.name,
                maxClicks = 2,
                timeoutSeconds = 10,
                status = TaskStatus.ACTIVE.name,
                isEnabled = true
            )
        )

        // 1. Cross-chat quote (Peer ID mismatch)
        val crossChatEvent = IncomingInlineMessageEvent(
            accountSlot = 1,
            chatId = 5002L,
            chatTitle = "Bot Group",
            messageId = 2001L,
            messageText = "تایید شد",
            replyToChatId = 9999L,
            replyToMessageId = 80L,
            isReplyToLatestOwnMessage = true, // even if misflagged, engine checks replyToChatId == chatId
            buttons = listOf(InlineButtonInfo(text = "بله", callbackData = byteArrayOf(1)))
        )
        engine.processInlineEvent(crossChatEvent)
        engine.processInlineEvent(crossChatEvent) // duplicate should not re-log
        assertEquals(0, dispatcher.clicked.size)
        assertEquals(1, store.logs.count { it.detail.contains("Cross-chat Peer ID mismatch") })

        // 2. Deleted reference message
        engine.processInlineEvent(
            IncomingInlineMessageEvent(
                accountSlot = 1,
                chatId = 5002L,
                chatTitle = "Bot Group",
                messageId = 2002L,
                messageText = "تایید شد",
                replyToChatId = 5002L,
                replyToMessageId = 80L,
                isReplyToLatestOwnMessage = false,
                isReferenceDeleted = true,
                buttons = listOf(InlineButtonInfo(text = "بله", callbackData = byteArrayOf(1)))
            )
        )
        assertEquals(0, dispatcher.clicked.size)
        assertTrue(store.logs.any { it.detail.contains("was deleted") })

        // 3. Reply phrase mismatch
        engine.processInlineEvent(
            IncomingInlineMessageEvent(
                accountSlot = 1,
                chatId = 5002L,
                chatTitle = "Bot Group",
                messageId = 2003L,
                messageText = "نامعتبر",
                replyToChatId = 5002L,
                replyToMessageId = 80L,
                referenceOwnMessageId = 80L,
                isReplyToLatestOwnMessage = true,
                buttons = listOf(InlineButtonInfo(text = "بله", callbackData = byteArrayOf(1)))
            )
        )
        assertEquals(0, dispatcher.clicked.size)
        assertTrue(store.logs.any { it.detail.contains("phrase did not match") })

        // 4. Two independent replies to same confirmed own message (80L) -> both click!
        engine.processInlineEvent(
            IncomingInlineMessageEvent(
                accountSlot = 1,
                chatId = 5002L,
                chatTitle = "Bot Group",
                messageId = 2004L,
                messageText = "سفارش ۱ تایید شد",
                replyToChatId = 5002L,
                replyToMessageId = 80L,
                referenceOwnMessageId = 80L,
                isReplyToLatestOwnMessage = true,
                buttons = listOf(InlineButtonInfo(text = "بله", callbackData = byteArrayOf(2)))
            )
        )
        engine.processInlineEvent(
            IncomingInlineMessageEvent(
                accountSlot = 1,
                chatId = 5002L,
                chatTitle = "Bot Group",
                messageId = 2005L,
                messageText = "سفارش ۲ تایید شد",
                replyToChatId = 5002L,
                replyToMessageId = 80L,
                referenceOwnMessageId = 80L,
                isReplyToLatestOwnMessage = true,
                buttons = listOf(InlineButtonInfo(text = "بله", callbackData = byteArrayOf(3)))
            )
        )

        val finished = store.getTaskById(rule.id)!!
        assertEquals(listOf(2004L, 2005L), dispatcher.clicked.map { it.messageId })
        assertEquals(TaskStatus.COMPLETED.name, finished.status)
    }

    @Test
    fun test17_ownReferenceTrackerTracksConfirmedIdsIgnoresPendingAndHandlesDeletes() {
        val tracker = com.example.telegram.OwnReferenceTracker()
        val chatId = -100123456L

        // Pending temp local IDs must NEVER overwrite confirmed reference ID
        val tempLocalId = 900_000_001L
        tracker.onMessageObserved(chatId, tempLocalId, isOwn = true, isPending = true, isFailed = false)
        assertEquals(0L, tracker.confirmedIdFor(chatId))
        assertTrue(tempLocalId in tracker.stateFor(chatId).pendingLocalIds)

        // When UpdateMessageSendSucceeded arrives with smaller serverId, confirmedId becomes serverId
        val serverId = 1_500L
        tracker.onSendSucceeded(chatId, tempLocalId, serverId)
        assertEquals(serverId, tracker.confirmedIdFor(chatId))
        assertFalse(tempLocalId in tracker.stateFor(chatId).pendingLocalIds)

        // Failed send removes temp ID without promoting
        val failedTempId = 900_000_002L
        tracker.onMessageObserved(chatId, failedTempId, isOwn = true, isPending = true, isFailed = false)
        tracker.onSendFailed(chatId, failedTempId)
        assertEquals(serverId, tracker.confirmedIdFor(chatId))
        assertFalse(failedTempId in tracker.stateFor(chatId).pendingLocalIds)

        // Deleting reference message clears confirmedMessageId and marks it deleted
        tracker.onMessagesDeleted(chatId, longArrayOf(serverId), isPermanent = true, fromCache = false)
        assertEquals(0L, tracker.confirmedIdFor(chatId))
        assertTrue(tracker.isDeletedReference(chatId, serverId))
    }

    @Test
    fun test18_incrementalPeerDeltaAppliesOnlyAdditionsUpdatesAndRemovals() {
        val unchanged = com.example.data.db.CachedPeerEntity(
            compositeId = "1:100",
            accountSlot = 1,
            chatId = 100L,
            peerType = com.example.data.db.PeerType.CONTACT.name,
            title = "Ali",
            avatarLocalPath = "/cache/ali.jpg",
            avatarFileId = 77
        )
        val updatedOld = com.example.data.db.CachedPeerEntity(
            compositeId = "1:200",
            accountSlot = 1,
            chatId = 200L,
            peerType = com.example.data.db.PeerType.GROUP.name,
            title = "Old Group Title",
            memberCount = 12
        )
        val leftGroup = com.example.data.db.CachedPeerEntity(
            compositeId = "1:300",
            accountSlot = 1,
            chatId = 300L,
            peerType = com.example.data.db.PeerType.GROUP.name,
            title = "Left Group"
        )
        val updatedNew = updatedOld.copy(title = "New Group Title", memberCount = 15)
        val addedChannel = com.example.data.db.CachedPeerEntity(
            compositeId = "1:400",
            accountSlot = 1,
            chatId = 400L,
            peerType = com.example.data.db.PeerType.CHANNEL.name,
            title = "News Channel"
        )

        val delta = com.example.data.TeleflowRepository.computeIncrementalPeerDelta(
            existingPeers = listOf(unchanged, updatedOld, leftGroup),
            freshUpserts = listOf(unchanged.copy(avatarLocalPath = null), updatedNew, addedChannel),
            removedChatIds = setOf(300L)
        )

        assertTrue(delta.hasChanges)
        assertEquals(setOf(200L, 400L), delta.toUpsert.map { it.chatId }.toSet())
        assertEquals(listOf(300L), delta.toDeleteChatIds)
        assertEquals(1, delta.contactsCount)
        assertEquals(1, delta.groupsCount)
        assertEquals(1, delta.channelsCount)
    }

    @Test
    fun test19_serviceRuntimeStatusAndExactAlarmDeduplicationAreTruthful() {
        val connectedAcc = com.example.data.db.AccountEntity(
            slotId = 1,
            telegramUserId = 12345L,
            connectionStatus = com.example.data.db.AccountConnectionStatus.CONNECTED.name
        )
        val enabledTask = createTask(accountSlot = 1, name = "Job", scheduledTimestampMs = 1_700_000_050_000L)
            .copy(id = 9L, isEnabled = true, status = TaskStatus.WAITING.name)
        val pausedTask = enabledTask.copy(isEnabled = false, status = TaskStatus.PAUSED.name)

        assertEquals(
            com.example.viewmodel.ServiceRuntimeStatus.ACTIVE_CONNECTED,
            com.example.viewmodel.computeServiceRuntimeStatus(
                accounts = listOf(connectedAcc),
                tasks = listOf(enabledTask),
                isOnline = true,
                isForegroundServiceRunning = true,
                isEngineRunning = true
            )
        )
        assertEquals(
            com.example.viewmodel.ServiceRuntimeStatus.WAITING_FOR_NETWORK,
            com.example.viewmodel.computeServiceRuntimeStatus(
                accounts = listOf(connectedAcc),
                tasks = listOf(enabledTask),
                isOnline = false,
                isForegroundServiceRunning = true,
                isEngineRunning = true
            )
        )
        assertEquals(
            com.example.viewmodel.ServiceRuntimeStatus.AUTH_REQUIRED,
            com.example.viewmodel.computeServiceRuntimeStatus(
                accounts = listOf(connectedAcc.copy(connectionStatus = com.example.data.db.AccountConnectionStatus.AUTH_REQUIRED.name)),
                tasks = listOf(enabledTask),
                isOnline = true,
                isForegroundServiceRunning = true,
                isEngineRunning = true
            )
        )
        assertEquals(
            com.example.viewmodel.ServiceRuntimeStatus.PAUSED,
            com.example.viewmodel.computeServiceRuntimeStatus(
                accounts = listOf(connectedAcc),
                tasks = listOf(pausedTask),
                isOnline = true,
                isForegroundServiceRunning = false,
                isEngineRunning = true
            )
        )

        com.example.scheduler.ExactAlarmScheduler.resetDeduplicationCache()
        assertTrue(com.example.scheduler.ExactAlarmScheduler.shouldReschedule(1_700_000_050_000L, 9L))
        assertFalse(com.example.scheduler.ExactAlarmScheduler.shouldReschedule(1_700_000_050_100L, 9L))
        assertTrue(com.example.scheduler.ExactAlarmScheduler.shouldReschedule(1_700_000_060_000L, 9L))
        com.example.scheduler.ExactAlarmScheduler.resetDeduplicationCache()
    }

    @Test
    fun test20_mode2MatchesButtonKeywordOnReplyAndReevaluatesEditedButtonPayloads() = runBlocking {
        val clock = AtomicLong(1_700_000_000_000L)
        val store = InMemoryTaskStore()
        val dispatcher = FakeDispatcher(clock)
        val engine = TaskExecutionEngine(
            context = null,
            repository = store,
            accountManager = null,
            settingsDataStore = null,
            notifier = NoOpNotifier(),
            networkMonitor = null,
            telegramDispatcher = dispatcher,
            timeProvider = { clock.get() },
            autoManageService = false,
            onlineStateFlow = MutableStateFlow(true),
            preferencesProvider = { AppPreferences() },
            delayProvider = { waitMs -> clock.addAndGet(waitMs) }
        )

        val rule = store.insert(
            AutomationTaskEntity(
                accountSlot = 1,
                name = "Mode 02 Reply Button & Edit Rule",
                taskCategory = TaskCategory.INLINE_KEYBOARD.name,
                targetPeerIdsJson = "[5009]",
                targetPeerNamesJson = "[\"Reply Group\"]",
                inlineKeyword = "دریافت پیشی",
                inlineMatchMode = InlineMatchMode.CONTAINS.name,
                buttonAutomationMode = ButtonAutomationMode.MATCH_REPLY_MESSAGE.name,
                maxClicks = 3,
                timeoutSeconds = 10,
                status = TaskStatus.ACTIVE.name,
                isEnabled = true
            )
        )

        // 1. Reply message initially arrives WITHOUT matching text or buttons -> ignored
        val initialReply = IncomingInlineMessageEvent(
            accountSlot = 1,
            chatId = 5009L,
            chatTitle = "Reply Group",
            messageId = 3001L,
            messageText = "لطفا صبر کنید...",
            replyToChatId = 5009L,
            replyToMessageId = 99L,
            referenceOwnMessageId = 99L,
            isReplyToLatestOwnMessage = true,
            buttons = emptyList(),
            updateKind = "NEW_MESSAGE"
        )
        engine.processInlineEvent(initialReply)
        assertEquals(0, dispatcher.clicked.size)

        // 2. Bot edits the same reply messageId=3001L adding the button matching the keyword (Arabic Yeh variant)
        val editedReplyWithButton = initialReply.copy(
            buttons = listOf(
                InlineButtonInfo(text = "انصراف", callbackData = byteArrayOf(0)),
                InlineButtonInfo(text = "دريافت پيشي", callbackData = byteArrayOf(11, 12))
            ),
            updateKind = "EDITED_CONTENT"
        )
        engine.processInlineEvent(editedReplyWithButton)
        assertEquals(1, dispatcher.clicked.size)
        assertTrue(dispatcher.clicked.last().callbackData.contentEquals(byteArrayOf(11, 12)))

        // 3. Re-delivering exact same edited reply must deduplicate
        engine.processInlineEvent(editedReplyWithButton)
        assertEquals(1, dispatcher.clicked.size)

        // 4. Bot edits same messageId=3001L with a NEW callback payload -> must re-evaluate and click!
        val updatedPayloadReply = editedReplyWithButton.copy(
            buttons = listOf(
                InlineButtonInfo(text = "دريافت پيشي", callbackData = byteArrayOf(21, 22))
            )
        )
        engine.processInlineEvent(updatedPayloadReply)
        assertEquals(2, dispatcher.clicked.size)
        assertTrue(dispatcher.clicked.last().callbackData.contentEquals(byteArrayOf(21, 22)))
        assertEquals(2, store.getTaskById(rule.id)!!.clicksExecuted)
    }

    @Test
    fun test21_dualAccountOneSecondRefreshAndParallelInlineScan() = runBlocking {
        val clock = AtomicLong(1_700_000_000_000L)
        val store = InMemoryTaskStore()
        val dispatcher = FakeDispatcher(clock)
        val engine = TaskExecutionEngine(
            context = null,
            repository = store,
            accountManager = null,
            settingsDataStore = null,
            notifier = NoOpNotifier(),
            networkMonitor = null,
            telegramDispatcher = dispatcher,
            timeProvider = { clock.get() },
            autoManageService = false,
            onlineStateFlow = MutableStateFlow(true),
            preferencesProvider = { AppPreferences() }
        )

        store.insert(
            AutomationTaskEntity(
                accountSlot = 1,
                name = "Slot 1 Inline Watcher",
                taskCategory = TaskCategory.INLINE_KEYBOARD.name,
                targetPeerIdsJson = "[6101]",
                targetPeerNamesJson = "[\"Slot1 Group\"]",
                inlineKeyword = "پیشی",
                pollIntervalSeconds = 15,
                status = TaskStatus.ACTIVE.name,
                isEnabled = true
            )
        )
        store.insert(
            AutomationTaskEntity(
                accountSlot = 2,
                name = "Slot 2 Inline Watcher",
                taskCategory = TaskCategory.INLINE_KEYBOARD.name,
                targetPeerIdsJson = "[6202]",
                targetPeerNamesJson = "[\"Slot2 Group\"]",
                inlineKeyword = "پیشی",
                pollIntervalSeconds = 15,
                status = TaskStatus.ACTIVE.name,
                isEnabled = true
            )
        )

        // Tick 1 at t=0s refreshes BOTH accounts and scans BOTH slots
        engine.runDualAccountOneSecondRefreshTick()
        assertEquals(setOf(1, 2), dispatcher.refreshedSlots.toSet())
        assertEquals(setOf(1 to 6101L, 2 to 6202L), dispatcher.scannedChats.toSet())

        // Tick 2 at t=+1s must NOT be throttled by old 15s pollIntervalSeconds
        clock.addAndGet(1_000L)
        dispatcher.refreshedSlots.clear()
        dispatcher.scannedChats.clear()
        engine.runDualAccountOneSecondRefreshTick()
        assertEquals(setOf(1, 2), dispatcher.refreshedSlots.toSet())
        assertEquals(setOf(1 to 6101L, 2 to 6202L), dispatcher.scannedChats.toSet())
    }

    @Test
    fun test22_computeNextAlarmSpecHandlesInvalidAndMultiTaskEdgeCases() {
        val now = 1_700_000_000_000L
        assertNull(com.example.scheduler.ExactAlarmScheduler.computeNextAlarmSpec(emptyList(), now))

        val pausedTask = createTask(accountSlot = 1, name = "Paused", scheduledTimestampMs = now + 5_000L)
            .copy(id = 1L, isEnabled = false, status = TaskStatus.PAUSED.name)
        val zeroRunTask = createTask(accountSlot = 1, name = "ZeroRun", scheduledTimestampMs = 0L)
            .copy(id = 2L, isEnabled = true, nextRunAtMs = 0L)
        assertNull(com.example.scheduler.ExactAlarmScheduler.computeNextAlarmSpec(listOf(pausedTask, zeroRunTask), now))

        val soonScheduled = createTask(accountSlot = 1, name = "Soon", scheduledTimestampMs = now + 10_000L)
            .copy(id = 3L, isEnabled = true, status = TaskStatus.WAITING.name, nextRunAtMs = now + 10_000L)
        val laterInline = AutomationTaskEntity(
            id = 4L,
            accountSlot = 2,
            name = "Inline",
            taskCategory = TaskCategory.INLINE_KEYBOARD.name,
            targetPeerIdsJson = "[5001]",
            targetPeerNamesJson = "[\"Group\"]",
            pollIntervalSeconds = 2, // coerced to >= 15s
            isEnabled = true,
            status = TaskStatus.ACTIVE.name
        )
        val spec = com.example.scheduler.ExactAlarmScheduler.computeNextAlarmSpec(listOf(soonScheduled, laterInline), now)!!
        assertEquals(3L, spec.targetTaskId)
        assertEquals(now + 10_000L, spec.triggerAtMs)
    }

    @Test
    fun test23_scheduleCalculatorHandlesExtremeAndInvalidInputsSafely() {
        val now = 1_700_000_000_000L
        val invertedAlways = AutomationTaskEntity(
            accountSlot = 1,
            name = "Inverted Always",
            taskCategory = TaskCategory.SCHEDULED_MESSAGE.name,
            targetPeerIdsJson = "[1]",
            targetPeerNamesJson = "[\"A\"]",
            scheduleType = ScheduleType.ALWAYS.name,
            minIntervalSeconds = 90,
            maxIntervalSeconds = 10
        )
        val alwaysNext = com.example.scheduler.ScheduleCalculator.computeNextRunAtMs(invertedAlways, now)
        assertEquals(now + 90_000L, alwaysNext)

        val unknownType = invertedAlways.copy(
            scheduleType = "UNKNOWN_CORRUPT_TYPE",
            scheduledTimestampMs = now + 120_000L
        )
        val fallbackNext = com.example.scheduler.ScheduleCalculator.computeNextRunAtMs(unknownType, now)
        assertTrue(fallbackNext >= now)

        val extremeWeekly = invertedAlways.copy(
            scheduleType = ScheduleType.WEEKLY.name,
            weekdaysCsv = "",
            timeHour = 99,
            timeMinute = -5
        )
        assertTrue(com.example.scheduler.ScheduleCalculator.computeNextRunAtMs(extremeWeekly, now) > now)
        assertEquals("—", com.example.scheduler.ScheduleCalculator.formatTimestamp(0L, com.example.i18n.AppLanguage.FA, true, true))
    }

    @Test
    fun test24_inlinePartialClicksResetToZeroAfterTimeoutElapses() = runBlocking {
        val clock = AtomicLong(1_700_000_000_000L)
        val store = InMemoryTaskStore()
        val dispatcher = FakeDispatcher(clock)
        val engine = TaskExecutionEngine(
            context = null,
            repository = store,
            accountManager = null,
            settingsDataStore = null,
            notifier = NoOpNotifier(),
            networkMonitor = null,
            telegramDispatcher = dispatcher,
            timeProvider = { clock.get() },
            autoManageService = false,
            onlineStateFlow = MutableStateFlow(true),
            preferencesProvider = { AppPreferences() },
            delayProvider = { waitMs -> clock.addAndGet(waitMs) }
        )

        val rule = store.insert(
            AutomationTaskEntity(
                accountSlot = 1,
                name = "4-Click 15s Timeout Cycle",
                taskCategory = TaskCategory.INLINE_KEYBOARD.name,
                targetPeerIdsJson = "[8801]",
                targetPeerNamesJson = "[\"Cycle Group\"]",
                inlineKeyword = "تایید",
                inlineMatchMode = InlineMatchMode.CONTAINS.name,
                buttonAutomationMode = ButtonAutomationMode.MATCH_ANY_BUTTON.name,
                maxClicks = 4,
                timeoutSeconds = 15,
                status = TaskStatus.ACTIVE.name,
                isEnabled = true
            )
        )

        // Execute 3 clicks out of 4 (3/4)
        for (i in 1..3) {
            engine.processInlineEvent(
                IncomingInlineMessageEvent(
                    accountSlot = 1,
                    chatId = 8801L,
                    chatTitle = "Cycle Group",
                    messageId = 900L + i,
                    buttons = listOf(InlineButtonInfo(text = "تایید $i", callbackData = byteArrayOf(i.toByte())))
                )
            )
        }

        val afterThreeClicks = store.getTaskById(rule.id)!!
        assertEquals(3, afterThreeClicks.clicksExecuted)
        assertTrue(afterThreeClicks.isEnabled)
        assertEquals(TaskStatus.ACTIVE.name, afterThreeClicks.status)

        // Advance 14s (< 15s timeout): still 3/4
        clock.addAndGet(14_000L)
        engine.evaluateDueTasksAndAwait()
        assertEquals(3, store.getTaskById(rule.id)!!.clicksExecuted)

        // Advance past 15s since last click -> resets 3/4 back to 0/4 so it starts from the beginning!
        clock.addAndGet(1_500L)
        engine.evaluateDueTasksAndAwait()

        val afterTimeoutReset = store.getTaskById(rule.id)!!
        assertEquals(0, afterTimeoutReset.clicksExecuted)
        assertEquals(0L, afterTimeoutReset.lastRunAtMs)
        assertTrue(afterTimeoutReset.isEnabled)
        assertEquals(TaskStatus.ACTIVE.name, afterTimeoutReset.status)
        assertEquals(InlineActionStage.ACTION_TIMEOUT.name, afterTimeoutReset.inlineStatusStage)

        // Now a fresh 4-click cycle runs 1..4 -> COMPLETED
        for (i in 1..4) {
            engine.processInlineEvent(
                IncomingInlineMessageEvent(
                    accountSlot = 1,
                    chatId = 8801L,
                    chatTitle = "Cycle Group",
                    messageId = 950L + i,
                    buttons = listOf(InlineButtonInfo(text = "تایید مجدد $i", callbackData = byteArrayOf((10 + i).toByte())))
                )
            )
        }
        val finished = store.getTaskById(rule.id)!!
        assertEquals(4, finished.clicksExecuted)
        assertEquals(TaskStatus.COMPLETED.name, finished.status)
        assertFalse(finished.isEnabled)
    }

    @Test
    fun test25_inlineMidActionTimeoutResetsPartialProgressAndAlarmDeadlineIsScheduled() = runBlocking {
        val clock = AtomicLong(1_700_000_000_000L)
        val store = InMemoryTaskStore()
        val dispatcher = FakeDispatcher(clock)
        val engine = TaskExecutionEngine(
            context = null,
            repository = store,
            accountManager = null,
            settingsDataStore = null,
            notifier = NoOpNotifier(),
            networkMonitor = null,
            telegramDispatcher = dispatcher,
            timeProvider = { clock.get() },
            autoManageService = false,
            onlineStateFlow = MutableStateFlow(true),
            preferencesProvider = { AppPreferences() },
            delayProvider = { waitMs -> clock.addAndGet(waitMs) }
        )

        val rule = store.insert(
            AutomationTaskEntity(
                accountSlot = 1,
                name = "Mid-Action Timeout Reset",
                taskCategory = TaskCategory.INLINE_KEYBOARD.name,
                targetPeerIdsJson = "[8802]",
                targetPeerNamesJson = "[\"Slow Finish Group\"]",
                inlineKeyword = "ادامه",
                inlineMatchMode = InlineMatchMode.CONTAINS.name,
                buttonAutomationMode = ButtonAutomationMode.MATCH_ANY_BUTTON.name,
                maxClicks = 4,
                timeoutSeconds = 15,
                status = TaskStatus.ACTIVE.name,
                isEnabled = true
            )
        )

        // Complete 3 fast clicks -> 3/4
        for (i in 1..3) {
            engine.processInlineEvent(
                IncomingInlineMessageEvent(
                    accountSlot = 1,
                    chatId = 8802L,
                    chatTitle = "Slow Finish Group",
                    messageId = 1000L + i,
                    buttons = listOf(InlineButtonInfo(text = "ادامه $i", callbackData = byteArrayOf(i.toByte())))
                )
            )
        }
        val partialState = store.getTaskById(rule.id)!!
        assertEquals(3, partialState.clicksExecuted)

        // Closed-app alarm scheduler must arm at lastRunAtMs + 15_000L so timeout fires even when closed
        val alarmSpec = com.example.scheduler.ExactAlarmScheduler.computeNextAlarmSpec(listOf(partialState), clock.get())!!
        assertEquals(rule.id, alarmSpec.targetTaskId)
        assertEquals(partialState.lastRunAtMs + 15_000L, alarmSpec.triggerAtMs)

        // Switch rule timeout to 1s for fast deterministic mid-action withTimeoutOrNull check: 4th click hangs -> resets 3/4 -> 0/4
        store.updateTask(partialState.copy(timeoutSeconds = 1))
        dispatcher.clickDelayMs = 2_000L
        engine.processInlineEvent(
            IncomingInlineMessageEvent(
                accountSlot = 1,
                chatId = 8802L,
                chatTitle = "Slow Finish Group",
                messageId = 1004L,
                buttons = listOf(InlineButtonInfo(text = "ادامه ۴", callbackData = byteArrayOf(4)))
            )
        )
        val afterMidActionTimeout = store.getTaskById(rule.id)!!
        assertEquals(0, afterMidActionTimeout.clicksExecuted)
        assertEquals(InlineActionStage.ACTION_TIMEOUT.name, afterMidActionTimeout.inlineStatusStage)
        assertTrue(afterMidActionTimeout.isEnabled)
        assertEquals(TaskStatus.ACTIVE.name, afterMidActionTimeout.status)
        assertTrue(afterMidActionTimeout.lastErrorMessage.contains("3/4 -> 0/4"))
    }
}
