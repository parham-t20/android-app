package com.example.automation

import android.content.Context
import android.os.PowerManager
import android.util.Base64
import com.example.data.AppPreferences
import com.example.data.SettingsDataStore
import com.example.data.TeleflowRepository
import com.example.data.TeleflowTaskStore
import com.example.data.TeleflowWorkflowStore
import com.example.data.db.AutomationTaskEntity
import com.example.data.db.ButtonAutomationMode
import com.example.data.db.InlineActionStage
import com.example.data.db.LogEventType
import com.example.data.db.PendingInlineConfirmationEntity
import com.example.data.db.ScheduleType
import com.example.data.db.TaskCategory
import com.example.data.db.TaskStatus
import com.example.notifications.TaskEventNotifier
import com.example.scheduler.ExactAlarmScheduler
import com.example.scheduler.ScheduleCalculator
import com.example.service.NetworkMonitor
import com.example.service.TeleflowForegroundService
import com.example.telegram.IncomingInlineMessageEvent
import com.example.telegram.TelegramAccountManager
import com.example.telegram.TelegramApiException
import com.example.telegram.TelegramDispatcher
import com.example.telegram.isValidInlineButtonPayload
import com.example.telegram.matchesInlineKeyword
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections
import java.util.UUID

class TaskExecutionEngine(
    private val context: Context?,
    private val repository: TeleflowTaskStore,
    private val accountManager: TelegramAccountManager?,
    private val settingsDataStore: SettingsDataStore?,
    private val notifier: TaskEventNotifier,
    private val networkMonitor: NetworkMonitor?,
    private val telegramDispatcher: TelegramDispatcher = requireNotNull(accountManager),
    private val timeProvider: () -> Long = { System.currentTimeMillis() },
    private val autoManageService: Boolean = true,
    private val onlineStateFlow: StateFlow<Boolean> = requireNotNull(networkMonitor).isOnline,
    private val preferencesProvider: suspend () -> AppPreferences = {
        settingsDataStore?.preferencesFlow?.first() ?: AppPreferences()
    },
    private val delayProvider: suspend (Long) -> Unit = { delay(it) },
    private val workflowStore: TeleflowWorkflowStore? = repository as? TeleflowWorkflowStore
) {
    private val exceptionHandler = CoroutineExceptionHandler { _, _ -> }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private var schedulerLoopJob: Job? = null
    private var inlineCollectorJob: Job? = null
    private var fallbackPollJob: Job? = null
    private var networkRecoveryJob: Job? = null

    private val schedulerWakeChannel = Channel<Unit>(Channel.CONFLATED)
    private val claimMutex = Mutex()
    private val lifecycleSyncMutex = Mutex()
    private val ruleMutexes = java.util.concurrent.ConcurrentHashMap<Long, Mutex>()
    private val ruleLastActionCompletedAtMs = java.util.concurrent.ConcurrentHashMap<Long, Long>()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    // LRU set of already completed or pending-user-approval message+button keys
    private val processedInlineKeys: MutableSet<String> = Collections.synchronizedSet(
        Collections.newSetFromMap(
            object : LinkedHashMap<String, Boolean>(512, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean {
                    return size > 500
                }
            }
        )
    )

    // LRU set of already evaluated reply diagnostics in Mode 02
    private val checkedReplyKeys: MutableSet<String> = Collections.synchronizedSet(
        Collections.newSetFromMap(
            object : LinkedHashMap<String, Boolean>(1024, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean {
                    return size > 1000
                }
            }
        )
    )

    private val inFlightTaskIds = Collections.synchronizedSet(HashSet<Long>())

    private val workflowCoordinator: WorkflowExecutionCoordinator? by lazy {
        workflowStore?.let { store ->
            WorkflowExecutionCoordinator(
                taskStore = repository,
                workflowStore = store,
                telegramDispatcher = telegramDispatcher,
                notifier = notifier,
                networkMonitor = networkMonitor,
                onlineStateFlow = onlineStateFlow,
                preferencesProvider = preferencesProvider,
                timeProvider = timeProvider,
                delayProvider = delayProvider,
                engineScope = scope,
                withWakeLock = { tag, block -> withBoundedExecutionWakeLock(tag) { block() } },
                onWakeScheduler = { wakeUpScheduler() },
                onScheduleAlarmsAndSync = {
                    if (autoManageService && context != null && repository is TeleflowRepository) {
                        ExactAlarmScheduler.scheduleNextDueAlarm(context, repository)
                    }
                    syncForegroundServiceLifecycle()
                }
            )
        }
    }

    companion object {
        const val INLINE_ACTION_INTERVAL_MS = 1_000L
        const val DUAL_ACCOUNT_REFRESH_INTERVAL_MS = 1_000L
    }

    fun startEngine() {
        if (_isRunning.value) return
        _isRunning.value = true
        networkMonitor?.start()

        scope.launch {
            runCatching { repository.recoverStuckRunningTasks() }
            runCatching { workflowStore?.recoverStuckRunningWorkflows() }
            runCatching { syncForegroundServiceLifecycle() }
            if (autoManageService && context != null && repository is TeleflowRepository) {
                runCatching { ExactAlarmScheduler.scheduleNextDueAlarm(context, repository) }
            }
        }

        // 1. Real-time TDLib update listener for Inline Keyboard Automation
        if (accountManager != null) {
            inlineCollectorJob = scope.launch {
                accountManager.inlineEvents.collect { event ->
                    scope.launch {
                        runCatching { processInlineEvent(event) }
                    }
                }
            }
        }

        // 2. Network recovery listener: immediately resume WAITING_FOR_NETWORK tasks when online
        networkRecoveryJob = scope.launch {
            onlineStateFlow.collect { online ->
                if (online) {
                    wakeUpScheduler()
                }
            }
        }

        // 3. Precision wait scheduler loop
        schedulerLoopJob = scope.launch {
            while (isActive) {
                val nextWakeDelayMs = runCatching { evaluateDueTasksInternal(awaitLaunched = false) }
                    .getOrDefault(5_000L)
                withTimeoutOrNull(nextWakeDelayMs) {
                    schedulerWakeChannel.receive()
                }
            }
        }

        // 4. Live 1-second dual-account refresh & inline rule scan loop (Slot 1 & Slot 2 in parallel)
        fallbackPollJob = scope.launch {
            while (isActive) {
                val cycleStart = timeProvider()
                runCatching { runDualAccountOneSecondRefreshTick() }
                val elapsed = (timeProvider() - cycleStart).coerceAtLeast(0L)
                val waitMs = (DUAL_ACCOUNT_REFRESH_INTERVAL_MS - elapsed)
                    .coerceIn(100L, DUAL_ACCOUNT_REFRESH_INTERVAL_MS)
                delayProvider(waitMs)
            }
        }
    }

    fun wakeUpScheduler() {
        schedulerWakeChannel.trySend(Unit)
    }

    fun stopEngine() {
        _isRunning.value = false
        schedulerLoopJob?.cancel()
        inlineCollectorJob?.cancel()
        fallbackPollJob?.cancel()
        networkRecoveryJob?.cancel()
        if (autoManageService && context != null) {
            ExactAlarmScheduler.cancelAlarm(context)
        }
    }

    suspend fun evaluateDueTasks() {
        evaluateDueTasksInternal(awaitLaunched = true)
    }

    /**
     * Evaluates due tasks and suspends until all claimed executions complete
     * under a short, bounded WakeLock so background/alarm/sleep wakeups never
     * drop mid-execution.
     */
    suspend fun evaluateDueTasksAndAwait(): Long {
        return evaluateDueTasksInternal(awaitLaunched = true)
    }

    private suspend fun syncMonitoredInlineChats(enabledTasks: List<AutomationTaskEntity>) {
        val manager = accountManager ?: return
        val bySlot = HashMap<Int, MutableSet<Long>>()
        enabledTasks
            .filter { it.taskCategory == TaskCategory.INLINE_KEYBOARD.name }
            .forEach { task ->
                val set = bySlot.getOrPut(task.accountSlot) { LinkedHashSet() }
                set.addAll(TeleflowRepository.decodeLongList(task.targetPeerIdsJson))
            }
        val wfChats = runCatching { workflowCoordinator?.getMonitoredChatsBySlot() }.getOrNull().orEmpty()
        wfChats.forEach { (slot, chats) ->
            bySlot.getOrPut(slot) { LinkedHashSet() }.addAll(chats)
        }
        manager.updateMonitoredInlineChatIds(bySlot)
    }

    suspend fun syncForegroundServiceLifecycle() {
        lifecycleSyncMutex.withLock {
            val enabledTasks = runCatching { repository.getAllEnabledTasks() }.getOrDefault(emptyList())
            val enabledWorkflows = runCatching { workflowStore?.getEnabledWorkflows() }.getOrNull().orEmpty()
            syncMonitoredInlineChats(enabledTasks)
            val hasEnabledWork = enabledTasks.isNotEmpty() || enabledWorkflows.isNotEmpty()
            val ctx = context ?: return@withLock
            if (!autoManageService) return@withLock
            val app = ctx.applicationContext as? com.example.TeleflowApp
            app?.setCachedHasEnabledTasks(hasEnabledWork)
            if (hasEnabledWork) {
                val inForeground = app?.isAppInForeground() == true
                if (inForeground && !TeleflowForegroundService.isForegroundRunning.value) {
                    runCatching { TeleflowForegroundService.start(ctx) }
                }
            } else if (TeleflowForegroundService.isForegroundRunning.value) {
                runCatching { TeleflowForegroundService.stop(ctx) }
            }
        }
    }

    private suspend fun <T> withBoundedExecutionWakeLock(tag: String, timeoutMs: Long = 25_000L, block: suspend () -> T): T {
        val pm = runCatching { context?.getSystemService(Context.POWER_SERVICE) as? PowerManager }.getOrNull()
        val wakeLock = runCatching {
            pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag)?.apply { acquire(timeoutMs) }
        }.getOrNull()
        return try {
            block()
        } finally {
            runCatching {
                if (wakeLock?.isHeld == true) wakeLock.release()
            }
        }
    }

    private suspend fun evaluateDueTasksInternal(awaitLaunched: Boolean): Long {
        if (awaitLaunched && !onlineStateFlow.value) {
            networkMonitor?.awaitOnlineBriefly(1_500L)
        } else {
            networkMonitor?.refreshNow()
        }
        val now = timeProvider()
        runCatching { resetTimedOutInlineRulesIfNeeded(now) }
        val activeAll = repository.getAllActiveTasks()
        val tasks = activeAll
            .filter { it.taskCategory == TaskCategory.SCHEDULED_MESSAGE.name && it.isEnabled }

        var earliestUpcomingMs: Long? = null
        val launchedJobs = mutableListOf<Job>()

        for (task in tasks) {
            if (task.nextRunAtMs <= 0L) continue

            if (now >= task.nextRunAtMs) {
                if (task.status == TaskStatus.FLOOD_WAIT.name && now < task.nextRunAtMs) {
                    earliestUpcomingMs = minOfNullable(earliestUpcomingMs, task.nextRunAtMs)
                    continue
                }

                // If device has no network connectivity, move gracefully to WAITING_FOR_NETWORK
                if (!onlineStateFlow.value) {
                    if (task.status != TaskStatus.WAITING_FOR_NETWORK.name) {
                        repository.updateTask(
                            task.copy(
                                status = TaskStatus.WAITING_FOR_NETWORK.name,
                                lastErrorMessage = "Waiting for internet connection"
                            )
                        )
                    }
                    continue
                }

                val slotKey = ScheduleCalculator.slotKeyFor(task.nextRunAtMs)
                if (slotKey == task.lastExecutedSlotKey) continue

                val launchedJob: Job? = claimMutex.withLock {
                    if (!inFlightTaskIds.add(task.id)) {
                        null
                    } else {
                        val executionId = UUID.randomUUID().toString()
                        val dbClaimed = repository.claimTaskForExecution(task.id, slotKey, executionId)
                        if (!dbClaimed) {
                            inFlightTaskIds.remove(task.id)
                            null
                        } else {
                            scope.launch {
                                try {
                                    withBoundedExecutionWakeLock("teleflow:task_${task.id}") {
                                        executeScheduledTask(task, slotKey, executionId)
                                    }
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (_: Throwable) {
                                    // Never crash background process on unexpected task execution throwables
                                } finally {
                                    inFlightTaskIds.remove(task.id)
                                    runCatching {
                                        if (autoManageService && context != null && repository is TeleflowRepository) {
                                            ExactAlarmScheduler.scheduleNextDueAlarm(context, repository)
                                            syncForegroundServiceLifecycle()
                                        }
                                    }
                                    wakeUpScheduler()
                                }
                            }
                        }
                    }
                }
                if (launchedJob != null) {
                    launchedJobs.add(launchedJob)
                } else {
                    earliestUpcomingMs = minOfNullable(earliestUpcomingMs, now + 500L)
                }
            } else {
                if (task.status == TaskStatus.ACTIVE.name && task.nextRunAtMs - now > 1000L) {
                    repository.updateTask(task.copy(status = TaskStatus.WAITING.name))
                }
                earliestUpcomingMs = minOfNullable(earliestUpcomingMs, task.nextRunAtMs)
            }
        }

        if (awaitLaunched && launchedJobs.isNotEmpty()) {
            launchedJobs.joinAll()
        }

        val earliestWorkflowMs = runCatching { workflowCoordinator?.evaluateDueWorkflows(awaitLaunched) }.getOrNull()

        runCatching {
            if (autoManageService && context != null && repository is TeleflowRepository) {
                ExactAlarmScheduler.scheduleNextDueAlarm(context, repository)
            }
        }

        val nextInlineTimeoutMs = activeAll
            .filter {
                it.taskCategory == TaskCategory.INLINE_KEYBOARD.name &&
                    it.isEnabled &&
                    it.clicksExecuted in 1 until it.maxClicks &&
                    it.lastRunAtMs > 0L
            }
            .minOfOrNull { it.lastRunAtMs + it.timeoutSeconds.coerceIn(1, 120) * 1000L }

        val effectiveEarliest = listOfNotNull(earliestUpcomingMs, nextInlineTimeoutMs, earliestWorkflowMs).minOrNull()
        val nextTarget = effectiveEarliest ?: return 30_000L
        val remaining = nextTarget - timeProvider()
        return remaining.coerceIn(15L, 30_000L)
    }

    private suspend fun executeScheduledTask(
        task: AutomationTaskEntity,
        slotKey: String,
        executionId: String
    ) {
        val prefs = preferencesProvider()
        val scheduledAtMs = task.nextRunAtMs

        // Ensure TDLib session for this specific slot is initialized and connected
        val sessionReady = telegramDispatcher.ensureSessionReady(task.accountSlot, timeoutMs = 12_000L)
        if (!sessionReady) {
            val actualNow = timeProvider()
            val retryAt = actualNow + 10_000L
            val delayMs = if (scheduledAtMs > 0L) (actualNow - scheduledAtMs).coerceAtLeast(0L) else 0L
            repository.updateTask(
                task.copy(
                    status = TaskStatus.WAITING_FOR_NETWORK.name,
                    lastScheduledAtMs = scheduledAtMs,
                    lastActualExecutedAtMs = actualNow,
                    lastDelayMs = delayMs,
                    lastExecutionId = executionId,
                    lastErrorMessage = "Account 0${task.accountSlot} waiting for connection",
                    nextRunAtMs = retryAt
                )
            )
            repository.addLog(
                task.accountSlot,
                LogEventType.TASK_FAILED,
                "Deferred: ${task.name}",
                buildAuditDetail(task.accountSlot, task.id, scheduledAtMs, actualNow, delayMs, "WAITING_FOR_NETWORK", "Session not ready")
            )
            return
        }

        val targetIds = TeleflowRepository.decodeLongList(task.targetPeerIdsJson)
        if (targetIds.isEmpty()) {
            val actualNow = timeProvider()
            val delayMs = if (scheduledAtMs > 0L) (actualNow - scheduledAtMs).coerceAtLeast(0L) else 0L
            repository.updateTask(
                task.copy(
                    status = TaskStatus.FAILED.name,
                    isEnabled = false,
                    lastScheduledAtMs = scheduledAtMs,
                    lastActualExecutedAtMs = actualNow,
                    lastDelayMs = delayMs,
                    lastExecutionId = executionId,
                    lastErrorMessage = "No recipients configured"
                )
            )
            return
        }

        var sentAny = false
        var hitFloodWait: Int? = null
        var transientNetworkFailure = false
        var lastError: String? = null

        for (chatId in targetIds) {
            val res = telegramDispatcher.sendTextMessage(task.accountSlot, chatId, task.messageText)
            res.onSuccess {
                sentAny = true
            }.onFailure { err ->
                when (err) {
                    is TelegramApiException.FloodWait -> hitFloodWait = err.seconds
                    is TelegramApiException.NetworkError -> {
                        transientNetworkFailure = true
                        lastError = err.message
                    }
                    else -> {
                        val msg = err.message ?: "Send failed"
                        if (msg.contains("network", ignoreCase = true) ||
                            msg.contains("timeout", ignoreCase = true) ||
                            !onlineStateFlow.value
                        ) {
                            transientNetworkFailure = true
                        }
                        lastError = msg
                    }
                }
            }
            if (hitFloodWait != null) break
            if (targetIds.size > 1) delay(400L)
        }

        val actualExecutedAtMs = timeProvider()
        val delayMs = if (scheduledAtMs > 0L) (actualExecutedAtMs - scheduledAtMs).coerceAtLeast(0L) else 0L

        val waitSec = hitFloodWait
        if (waitSec != null) {
            val nextAllowed = actualExecutedAtMs + (waitSec + 2) * 1000L
            val updated = task.copy(
                status = TaskStatus.FLOOD_WAIT.name,
                failureCount = task.failureCount + 1,
                lastErrorMessage = "FLOOD_WAIT_${waitSec}s",
                nextRunAtMs = nextAllowed,
                lastRunAtMs = actualExecutedAtMs,
                lastScheduledAtMs = scheduledAtMs,
                lastActualExecutedAtMs = actualExecutedAtMs,
                lastDelayMs = delayMs,
                lastExecutionId = executionId
            )
            repository.updateTask(updated)
            repository.addLog(
                task.accountSlot,
                LogEventType.TELEGRAM_ERROR,
                "FloodWait on ${task.name}",
                buildAuditDetail(task.accountSlot, task.id, scheduledAtMs, actualExecutedAtMs, delayMs, "FLOOD_WAIT", "Paused ${waitSec}s")
            )
            notifier.notifyTaskFailed(updated, "FloodWait ${waitSec}s", prefs)
            return
        }

        if (sentAny) {
            val isOneTime = task.scheduleType == ScheduleType.ONE_TIME.name
            val nextStatus = if (isOneTime) TaskStatus.COMPLETED.name else TaskStatus.WAITING.name
            val nextEnabled = !isOneTime
            val nextRun = if (isOneTime) 0L else ScheduleCalculator.computeNextRunAtMs(task, actualExecutedAtMs)

            val updated = task.copy(
                status = nextStatus,
                isEnabled = nextEnabled,
                lastRunAtMs = actualExecutedAtMs,
                lastScheduledAtMs = scheduledAtMs,
                lastActualExecutedAtMs = actualExecutedAtMs,
                lastDelayMs = delayMs,
                lastExecutionId = executionId,
                lastExecutedSlotKey = slotKey,
                nextRunAtMs = nextRun,
                successCount = task.successCount + 1,
                lastErrorMessage = lastError ?: ""
            )
            repository.updateTask(updated)
            repository.addLog(
                task.accountSlot,
                LogEventType.TASK_EXECUTED,
                "Executed: ${task.name}",
                buildAuditDetail(task.accountSlot, task.id, scheduledAtMs, actualExecutedAtMs, delayMs, nextStatus, lastError)
            )
            if (isOneTime) {
                notifier.notifyTaskCompleted(updated, prefs)
            }
        } else if (transientNetworkFailure || !onlineStateFlow.value) {
            repository.updateTask(
                task.copy(
                    status = TaskStatus.WAITING_FOR_NETWORK.name,
                    lastScheduledAtMs = scheduledAtMs,
                    lastActualExecutedAtMs = actualExecutedAtMs,
                    lastDelayMs = delayMs,
                    lastExecutionId = executionId,
                    lastErrorMessage = lastError ?: "Waiting for internet connection"
                )
            )
            repository.addLog(
                task.accountSlot,
                LogEventType.TASK_FAILED,
                "Network waiting: ${task.name}",
                buildAuditDetail(task.accountSlot, task.id, scheduledAtMs, actualExecutedAtMs, delayMs, "WAITING_FOR_NETWORK", lastError)
            )
        } else {
            val errMsg = lastError ?: "Delivery failed"
            val updated = task.copy(
                status = TaskStatus.FAILED.name,
                isEnabled = false,
                lastRunAtMs = actualExecutedAtMs,
                lastScheduledAtMs = scheduledAtMs,
                lastActualExecutedAtMs = actualExecutedAtMs,
                lastDelayMs = delayMs,
                lastExecutionId = executionId,
                failureCount = task.failureCount + 1,
                lastErrorMessage = errMsg
            )
            repository.updateTask(updated)
            repository.addLog(
                task.accountSlot,
                LogEventType.TASK_FAILED,
                "Failed: ${task.name}",
                buildAuditDetail(task.accountSlot, task.id, scheduledAtMs, actualExecutedAtMs, delayMs, "FAILED", errMsg)
            )
            notifier.notifyTaskFailed(updated, errMsg, prefs)
        }
    }

    private fun buildAuditDetail(
        accountId: Int,
        taskId: Long,
        scheduledAtMs: Long,
        actualAtMs: Long,
        delayMs: Long,
        status: String,
        error: String?
    ): String {
        val base = "Task#$taskId | Acc#$accountId | Sched=$scheduledAtMs | Actual=$actualAtMs | Delay=${delayMs}ms | Status=$status"
        return if (!error.isNullOrBlank()) "$base | Error=$error" else base
    }

    suspend fun processInlineEvent(event: IncomingInlineMessageEvent) {
        if (event.buttons.isEmpty() &&
            event.replyToMessageId <= 0L &&
            !event.replyHeaderMissingOrIncomplete &&
            !event.isReferenceDeleted
        ) {
            return
        }

        // Process visual workflow Button blocks matching this event
        runCatching { workflowCoordinator?.processInlineEvent(event) }

        val activeTasks = repository.getAllActiveTasks().filter {
            val mode = runCatching { ButtonAutomationMode.valueOf(it.buttonAutomationMode) }
                .getOrDefault(ButtonAutomationMode.MATCH_ANY_BUTTON)
            it.taskCategory == TaskCategory.INLINE_KEYBOARD.name &&
                it.accountSlot == event.accountSlot &&
                it.isEnabled &&
                (!InlineButtonMatcher.requiresKeyword(mode) || it.inlineKeyword.trim().isNotEmpty()) &&
                event.chatId in TeleflowRepository.decodeLongList(it.targetPeerIdsJson)
        }
        if (activeTasks.isEmpty()) return

        val prefs = preferencesProvider()

        for (taskSnapshot in activeTasks) {
            val ruleMutex = ruleMutexes.computeIfAbsent(taskSnapshot.id) { Mutex() }
            ruleMutex.withLock {
                var task = repository.getTaskById(taskSnapshot.id) ?: return@withLock
                if (!task.isEnabled) return@withLock

                val nowCheck = timeProvider()
                val timeoutSecCheck = task.timeoutSeconds.coerceIn(1, 120)
                if (task.clicksExecuted in 1 until task.maxClicks &&
                    task.lastRunAtMs > 0L &&
                    (nowCheck - task.lastRunAtMs) >= timeoutSecCheck * 1000L
                ) {
                    val prevClicks = task.clicksExecuted
                    clearRuleDedupState(task.id)
                    ruleLastActionCompletedAtMs.remove(task.id)
                    val resetTask = task.copy(
                        clicksExecuted = 0,
                        status = TaskStatus.ACTIVE.name,
                        inlineStatusStage = InlineActionStage.ACTION_TIMEOUT.name,
                        lastRunAtMs = 0L,
                        lastErrorMessage = "Timed out after ${timeoutSecCheck}s (reset $prevClicks/${task.maxClicks} -> 0/${task.maxClicks})"
                    )
                    repository.updateTaskRuntime(resetTask, triggerBackup = true)
                    repository.addLog(
                        task.accountSlot,
                        LogEventType.TASK_FAILED,
                        "Inline cycle timeout reset: ${task.name}",
                        "Exceeded ${timeoutSecCheck}s timeout at $prevClicks/${task.maxClicks} -> reset to 0/${task.maxClicks}"
                    )
                    task = resetTask
                }

                if (!task.isEnabled || task.clicksExecuted >= task.maxClicks) return@withLock

                if (task.status == TaskStatus.FLOOD_WAIT.name && nowCheck < task.nextRunAtMs) {
                    return@withLock
                }

                val automationMode = runCatching {
                    ButtonAutomationMode.valueOf(task.buttonAutomationMode)
                }.getOrDefault(ButtonAutomationMode.MATCH_ANY_BUTTON)
                if (InlineButtonMatcher.requiresKeyword(automationMode) && task.inlineKeyword.trim().isEmpty()) {
                    return@withLock
                }

                val buttonsSignature = event.buttons.joinToString("|") {
                    "${it.text}:${it.callbackData?.contentHashCode() ?: 0}:${it.url.orEmpty()}"
                }
                val evalKey = "${task.id}:${event.chatId}:${event.messageId}:${event.messageText.hashCode()}:${buttonsSignature.hashCode()}:${event.referenceOwnMessageId}:${event.isReplyToLatestOwnMessage}:${event.isReferenceDeleted}:${event.replyHeaderMissingOrIncomplete}"

                val evaluation = InlineButtonMatcher.evaluate(
                    modeRaw = task.buttonAutomationMode,
                    primaryKeyword = task.inlineKeyword,
                    fallbackKeyword = task.fallbackKeyword,
                    matchModeRaw = task.inlineMatchMode,
                    caseSensitive = task.caseSensitive,
                    event = event,
                    shouldEvaluateReplyDiagnostics = { checkedReplyKeys.add(evalKey) }
                )

                val matchedButtons = when (evaluation) {
                    is ButtonMatchEvaluation.Matched -> evaluation.buttons
                    is ButtonMatchEvaluation.NonMatch -> {
                        if (!evaluation.detailLog.isNullOrBlank()) {
                            repository.addLog(
                                task.accountSlot,
                                LogEventType.TASK_FAILED,
                                "Non-match (Mode 02): ${task.name}",
                                evaluation.detailLog
                            )
                        }
                        emptyList()
                    }
                    is ButtonMatchEvaluation.ButtonNotFound -> {
                        val nfKey = "${task.id}:nf:${event.chatId}:${event.messageId}:${buttonsSignature.hashCode()}"
                        if (processedInlineKeys.add(nfKey)) {
                            repository.updateTaskRuntime(
                                task.copy(
                                    inlineStatusStage = InlineActionStage.BUTTON_NOT_FOUND.name,
                                    lastErrorMessage = evaluation.reason
                                ),
                                triggerBackup = false
                            )
                            repository.addLog(
                                task.accountSlot,
                                LogEventType.TASK_FAILED,
                                "Button not found: ${task.name}",
                                evaluation.reason
                            )
                        }
                        emptyList()
                    }
                }

                for (button in matchedButtons) {
                    val currentTask = repository.getTaskById(task.id) ?: task
                    if (!currentTask.isEnabled || currentTask.clicksExecuted >= currentTask.maxClicks) break

                    val payloadSig = button.callbackData?.contentHashCode() ?: button.url?.hashCode() ?: 0
                    val dedupKey = "${currentTask.id}:${event.chatId}:${event.messageId}:${button.text}:$payloadSig"
                    if (dedupKey in processedInlineKeys) continue

                    if (!isValidInlineButtonPayload(button)) {
                        processedInlineKeys.add(dedupKey)
                        repository.updateTaskRuntime(
                            currentTask.copy(
                                inlineStatusStage = InlineActionStage.BUTTON_NOT_FOUND.name,
                                failureCount = currentTask.failureCount + 1,
                                lastErrorMessage = "Invalid or empty inline button payload"
                            ),
                            triggerBackup = false
                        )
                        continue
                    }

                    if (button.isSensitive || button.callbackData == null) {
                        processedInlineKeys.add(dedupKey)
                        val encodedData = button.callbackData?.let {
                            runCatching { Base64.encodeToString(it, Base64.NO_WRAP) }.getOrDefault("")
                        } ?: ""
                        repository.insertPendingConfirmation(
                            PendingInlineConfirmationEntity(
                                taskId = currentTask.id,
                                accountSlot = currentTask.accountSlot,
                                chatId = event.chatId,
                                chatTitle = event.chatTitle,
                                messageId = event.messageId,
                                buttonText = button.text,
                                callbackDataBase64 = encodedData,
                                url = button.url.orEmpty(),
                                reason = button.sensitiveReason.ifBlank { "Requires manual verification" }
                            )
                        )
                        repository.updateTaskRuntime(
                            currentTask.copy(inlineStatusStage = InlineActionStage.ACTION_PENDING.name),
                            triggerBackup = false
                        )
                        repository.addLog(
                            currentTask.accountSlot,
                            LogEventType.INLINE_CONFIRM_REQUIRED,
                            "Sensitive button detected",
                            "${event.chatTitle}: [${button.text}]"
                        )
                        notifier.notifyAutomationDetected(currentTask, event.chatTitle, button.text, prefs)
                        continue
                    }

                    if (!onlineStateFlow.value) {
                        networkMonitor?.refreshNow()
                    }
                    if (!onlineStateFlow.value) {
                        repository.updateTaskRuntime(
                            currentTask.copy(
                                status = TaskStatus.WAITING_FOR_NETWORK.name,
                                inlineStatusStage = InlineActionStage.NETWORK_ERROR.name,
                                lastErrorMessage = "Waiting for network to click [${button.text}]"
                            ),
                            triggerBackup = false
                        )
                        continue
                    }

                    // Enforce exact 1,000 ms completion-based interval between consecutive actions of the same rule
                    val lastCompletedAt = ruleLastActionCompletedAtMs[currentTask.id] ?: 0L
                    var pacingWaitMs = 0L
                    if (lastCompletedAt > 0L) {
                        val elapsedSinceLast = timeProvider() - lastCompletedAt
                        if (elapsedSinceLast in 0 until INLINE_ACTION_INTERVAL_MS) {
                            pacingWaitMs = INLINE_ACTION_INTERVAL_MS - elapsedSinceLast
                            delayProvider(pacingWaitMs)
                        }
                    }

                    val timeoutSec = currentTask.timeoutSeconds.coerceIn(1, 120)
                    val timeoutMs = timeoutSec * 1000L
                    val actionStartMs = timeProvider()
                    var sessionReady = false
                    var clickResult: Result<String>? = null

                    val finishedWithinTimeout = withTimeoutOrNull(timeoutMs) {
                        sessionReady = telegramDispatcher.ensureSessionReady(
                            currentTask.accountSlot,
                            timeoutMs = timeoutMs
                        )
                        if (sessionReady) {
                            clickResult = telegramDispatcher.clickInlineButton(
                                accountSlot = currentTask.accountSlot,
                                chatId = event.chatId,
                                messageId = event.messageId,
                                callbackData = button.callbackData
                            )
                        }
                        true
                    } != null

                    val now = timeProvider()
                    val execDurationMs = (now - actionStartMs).coerceAtLeast(0L)
                    val delayCause = when {
                        !finishedWithinTimeout -> "Timeout(${timeoutSec}s)"
                        !sessionReady -> "SessionNotReady"
                        pacingWaitMs > 0L && execDurationMs > 500L -> "Pacing+Network"
                        pacingWaitMs > 0L -> "Pacing"
                        execDurationMs > 500L -> "TelegramNetwork"
                        else -> "None"
                    }

                    if (!finishedWithinTimeout) {
                        ruleLastActionCompletedAtMs.remove(currentTask.id)
                        val latest = repository.getTaskById(currentTask.id) ?: currentTask
                        val previousClicks = latest.clicksExecuted
                        clearRuleDedupState(latest.id)
                        processedInlineKeys.add(dedupKey)
                        val errMsg = if (previousClicks > 0) {
                            "Timed out after ${timeoutSec}s (reset $previousClicks/${latest.maxClicks} -> 0/${latest.maxClicks})"
                        } else {
                            "Timed out after ${timeoutSec}s"
                        }
                        repository.updateTaskRuntime(
                            latest.copy(
                                clicksExecuted = 0,
                                status = TaskStatus.ACTIVE.name,
                                inlineStatusStage = InlineActionStage.ACTION_TIMEOUT.name,
                                failureCount = latest.failureCount + 1,
                                lastRunAtMs = 0L,
                                lastErrorMessage = errMsg
                            ),
                            triggerBackup = previousClicks > 0
                        )
                        repository.addLog(
                            latest.accountSlot,
                            LogEventType.TASK_FAILED,
                            "Inline action timeout: ${latest.name}",
                            "${event.chatTitle} • [${button.text}] ($errMsg) | Exec=${execDurationMs}ms | Wait=${pacingWaitMs}ms | Delay=$delayCause"
                        )
                        continue
                    }

                    if (!sessionReady) {
                        val latest = repository.getTaskById(currentTask.id) ?: currentTask
                        repository.updateTaskRuntime(
                            latest.copy(
                                status = TaskStatus.WAITING_FOR_NETWORK.name,
                                inlineStatusStage = InlineActionStage.NETWORK_ERROR.name,
                                lastErrorMessage = "Account 0${latest.accountSlot} network unavailable"
                            ),
                            triggerBackup = false
                        )
                        continue
                    }

                    val finalClick = clickResult ?: Result.failure(
                        TelegramApiException.NetworkError("Inline action returned no result")
                    )

                    finalClick.onSuccess { answerText ->
                        ruleLastActionCompletedAtMs[currentTask.id] = now
                        processedInlineKeys.add(dedupKey)
                        val latest = repository.getTaskById(currentTask.id) ?: currentTask
                        val newClicks = latest.clicksExecuted + 1
                        val completed = newClicks >= latest.maxClicks
                        val updated = latest.copy(
                            clicksExecuted = newClicks,
                            successCount = latest.successCount + 1,
                            lastRunAtMs = now,
                            lastActualExecutedAtMs = now,
                            inlineStatusStage = InlineActionStage.ACTION_COMPLETED.name,
                            status = if (completed) TaskStatus.COMPLETED.name else TaskStatus.ACTIVE.name,
                            isEnabled = !completed,
                            lastErrorMessage = ""
                        )
                        repository.updateTaskRuntime(updated, triggerBackup = completed)
                        repository.addLog(
                            latest.accountSlot,
                            LogEventType.INLINE_MATCHED,
                            "Inline clicked: ${latest.name}",
                            "${event.chatTitle} • [${button.text}] (${newClicks}/${latest.maxClicks}) | Exec=${execDurationMs}ms | Wait=${pacingWaitMs}ms | Delay=$delayCause" +
                                if (answerText.isNotBlank()) " → $answerText" else ""
                        )
                        notifier.notifyAutomationDetected(updated, event.chatTitle, button.text, prefs)
                        if (completed) {
                            notifier.notifyTaskCompleted(updated, prefs)
                            syncForegroundServiceLifecycle()
                        } else if (autoManageService) {
                            val appContext = context
                            val repo = repository
                            if (appContext != null && repo is TeleflowRepository) {
                                runCatching { ExactAlarmScheduler.scheduleNextDueAlarm(appContext, repo) }
                            }
                        }
                    }.onFailure { err ->
                        ruleLastActionCompletedAtMs[currentTask.id] = now
                        val latest = repository.getTaskById(currentTask.id) ?: currentTask
                        when (err) {
                            is TelegramApiException.FloodWait -> {
                                repository.updateTaskRuntime(
                                    latest.copy(
                                        status = TaskStatus.FLOOD_WAIT.name,
                                        inlineStatusStage = InlineActionStage.ACTION_FAILED.name,
                                        lastErrorMessage = "FLOOD_WAIT_${err.seconds}s",
                                        nextRunAtMs = now + (err.seconds + 2) * 1000L
                                    ),
                                    triggerBackup = false
                                )
                            }
                            is TelegramApiException.InvalidButtonError -> {
                                processedInlineKeys.add(dedupKey)
                                repository.updateTaskRuntime(
                                    latest.copy(
                                        status = TaskStatus.ACTIVE.name,
                                        inlineStatusStage = InlineActionStage.BUTTON_NOT_FOUND.name,
                                        failureCount = latest.failureCount + 1,
                                        lastErrorMessage = err.message
                                    ),
                                    triggerBackup = false
                                )
                            }
                            is TelegramApiException.NetworkError -> {
                                repository.updateTaskRuntime(
                                    latest.copy(
                                        status = TaskStatus.WAITING_FOR_NETWORK.name,
                                        inlineStatusStage = InlineActionStage.NETWORK_ERROR.name,
                                        lastErrorMessage = err.message
                                    ),
                                    triggerBackup = false
                                )
                            }
                            else -> {
                                processedInlineKeys.add(dedupKey)
                                repository.updateTaskRuntime(
                                    latest.copy(
                                        status = TaskStatus.ACTIVE.name,
                                        inlineStatusStage = InlineActionStage.ACTION_FAILED.name,
                                        failureCount = latest.failureCount + 1,
                                        lastErrorMessage = err.message ?: "Inline callback failed"
                                    ),
                                    triggerBackup = false
                                )
                            }
                        }
                        repository.addLog(
                            latest.accountSlot,
                            LogEventType.TASK_FAILED,
                            "Inline callback error: ${latest.name}",
                            "${err.message ?: "Unknown error"} | Exec=${execDurationMs}ms | Wait=${pacingWaitMs}ms | Delay=$delayCause"
                        )
                    }
                }
            }
        }
    }

    private fun clearRuleDedupState(taskId: Long) {
        val prefix = "$taskId:"
        synchronized(processedInlineKeys) {
            processedInlineKeys.removeAll { it.startsWith(prefix) }
        }
        synchronized(checkedReplyKeys) {
            checkedReplyKeys.removeAll { it.startsWith(prefix) }
        }
    }

    suspend fun resetTimedOutInlineRulesIfNeeded(now: Long = timeProvider()): Int {
        val candidates = repository.getAllActiveTasks().filter { task ->
            task.taskCategory == TaskCategory.INLINE_KEYBOARD.name &&
                task.isEnabled &&
                task.clicksExecuted in 1 until task.maxClicks &&
                task.lastRunAtMs > 0L &&
                (now - task.lastRunAtMs) >= task.timeoutSeconds.coerceIn(1, 120) * 1000L
        }
        if (candidates.isEmpty()) return 0

        var resetCount = 0
        for (candidate in candidates) {
            val ruleMutex = ruleMutexes.computeIfAbsent(candidate.id) { Mutex() }
            val didReset = ruleMutex.withLock {
                val latest = repository.getTaskById(candidate.id) ?: return@withLock false
                val timeoutSec = latest.timeoutSeconds.coerceIn(1, 120)
                if (!latest.isEnabled ||
                    latest.taskCategory != TaskCategory.INLINE_KEYBOARD.name ||
                    latest.clicksExecuted !in 1 until latest.maxClicks ||
                    latest.lastRunAtMs <= 0L ||
                    (now - latest.lastRunAtMs) < timeoutSec * 1000L
                ) {
                    return@withLock false
                }
                val previousClicks = latest.clicksExecuted
                clearRuleDedupState(latest.id)
                ruleLastActionCompletedAtMs.remove(latest.id)
                repository.updateTaskRuntime(
                    latest.copy(
                        clicksExecuted = 0,
                        status = TaskStatus.ACTIVE.name,
                        inlineStatusStage = InlineActionStage.ACTION_TIMEOUT.name,
                        lastRunAtMs = 0L,
                        lastErrorMessage = "Timed out after ${timeoutSec}s (reset $previousClicks/${latest.maxClicks} -> 0/${latest.maxClicks})"
                    ),
                    triggerBackup = true
                )
                repository.addLog(
                    latest.accountSlot,
                    LogEventType.TASK_FAILED,
                    "Inline cycle timeout reset: ${latest.name}",
                    "Exceeded ${timeoutSec}s timeout at $previousClicks/${latest.maxClicks} -> reset to 0/${latest.maxClicks}"
                )
                true
            }
            if (didReset) resetCount++
        }
        return resetCount
    }

    suspend fun runDualAccountOneSecondRefreshTick() {
        runCatching { resetTimedOutInlineRulesIfNeeded(timeProvider()) }
        runCatching { workflowCoordinator?.resetTimedOutButtonBlocksIfNeeded(timeProvider()) }
        networkMonitor?.refreshNow()
        if (!onlineStateFlow.value) return
        coroutineScope {
            listOf(1, 2).map { slot ->
                async {
                    runCatching { telegramDispatcher.refreshAccountTick(slot) }
                }
            }.awaitAll()
        }
        runInlineFallbackPollIfDue()
    }

    suspend fun runInlineFallbackPollIfDue() {
        val now = timeProvider()
        runCatching { resetTimedOutInlineRulesIfNeeded(now) }
        runCatching { workflowCoordinator?.resetTimedOutButtonBlocksIfNeeded(now) }
        networkMonitor?.refreshNow()
        if (!onlineStateFlow.value) return
        val tasksBySlot = repository.getAllActiveTasks()
            .filter { task ->
                task.taskCategory == TaskCategory.INLINE_KEYBOARD.name &&
                    task.isEnabled &&
                    !(task.status == TaskStatus.FLOOD_WAIT.name && now < task.nextRunAtMs)
            }
            .groupBy { it.accountSlot }
        val wfChatsBySlot = runCatching { workflowCoordinator?.getMonitoredChatsBySlot() }.getOrNull().orEmpty()
        val allSlots = (tasksBySlot.keys + wfChatsBySlot.keys).distinct()
        if (allSlots.isEmpty()) return

        coroutineScope {
            allSlots.map { slot ->
                async {
                    val ready = runCatching {
                        telegramDispatcher.ensureSessionReady(slot, timeoutMs = 4_000L)
                    }.getOrDefault(false)
                    if (!ready) return@async
                    val uniqueGroupIds = LinkedHashSet<Long>()
                    tasksBySlot[slot].orEmpty().forEach { task ->
                        uniqueGroupIds.addAll(TeleflowRepository.decodeLongList(task.targetPeerIdsJson))
                    }
                    wfChatsBySlot[slot].orEmpty().forEach { chatId ->
                        uniqueGroupIds.add(chatId)
                    }
                    for (chatId in uniqueGroupIds) {
                        runCatching { telegramDispatcher.scanRecentGroupMessages(slot, chatId, limit = 15) }
                    }
                }
            }.awaitAll()
        }
    }

    suspend fun approvePendingInlineConfirmation(item: PendingInlineConfirmationEntity) {
        val isWorkflowBlock = item.taskId < 0L
        val task = if (!isWorkflowBlock) repository.getTaskById(item.taskId) else null
        val ready = telegramDispatcher.ensureSessionReady(item.accountSlot, timeoutMs = 8_000L)
        if (ready && item.callbackDataBase64.isNotBlank()) {
            val bytes = runCatching { Base64.decode(item.callbackDataBase64, Base64.NO_WRAP) }.getOrNull()
            if (bytes != null && bytes.isNotEmpty()) {
                telegramDispatcher.clickInlineButton(item.accountSlot, item.chatId, item.messageId, bytes).onSuccess {
                    if (isWorkflowBlock) {
                        workflowCoordinator?.onPendingBlockButtonApproved(-item.taskId)
                    } else if (task != null) {
                        val newClicks = task.clicksExecuted + 1
                        val completed = newClicks >= task.maxClicks
                        val now = timeProvider()
                        repository.updateTask(
                            task.copy(
                                clicksExecuted = newClicks,
                                successCount = task.successCount + 1,
                                lastRunAtMs = now,
                                lastActualExecutedAtMs = now,
                                inlineStatusStage = InlineActionStage.ACTION_COMPLETED.name,
                                status = if (completed) TaskStatus.COMPLETED.name else TaskStatus.ACTIVE.name,
                                isEnabled = !completed
                            )
                        )
                    }
                    repository.addLog(
                        item.accountSlot,
                        LogEventType.INLINE_MATCHED,
                        "Approved inline action",
                        "${item.chatTitle} • [${item.buttonText}]"
                    )
                    syncForegroundServiceLifecycle()
                }.onFailure { err ->
                    if (task != null) {
                        repository.updateTask(
                            task.copy(
                                inlineStatusStage = InlineActionStage.ACTION_FAILED.name,
                                failureCount = task.failureCount + 1,
                                lastErrorMessage = err.message ?: "Approval failed"
                            )
                        )
                    }
                    repository.addLog(
                        item.accountSlot,
                        LogEventType.TASK_FAILED,
                        "Approved inline click failed",
                        err.message ?: "Unknown error"
                    )
                }
            }
        }
        repository.deletePendingConfirmation(item.id)
    }

    suspend fun rejectPendingInlineConfirmation(item: PendingInlineConfirmationEntity) {
        val task = repository.getTaskById(item.taskId)
        if (task != null) {
            repository.updateTask(task.copy(inlineStatusStage = InlineActionStage.NONE.name))
        }
        repository.deletePendingConfirmation(item.id)
        repository.addLog(
            item.accountSlot,
            LogEventType.TASK_PAUSED,
            "Dismissed sensitive button",
            "${item.chatTitle} • [${item.buttonText}]"
        )
    }

    private fun minOfNullable(a: Long?, b: Long): Long = if (a == null) b else minOf(a, b)
}
