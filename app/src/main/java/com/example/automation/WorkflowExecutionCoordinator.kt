package com.example.automation

import android.util.Base64
import com.example.data.AppPreferences
import com.example.data.TeleflowTaskStore
import com.example.data.TeleflowWorkflowStore
import com.example.data.db.AutomationBlockEntity
import com.example.data.db.AutomationWorkflowEntity
import com.example.data.db.ButtonAutomationMode
import com.example.data.db.LogEventType
import com.example.data.db.PendingInlineConfirmationEntity
import com.example.data.db.ScheduleType
import com.example.data.db.TaskStatus
import com.example.data.db.WorkflowStepStatus
import com.example.notifications.TaskEventNotifier
import com.example.scheduler.ScheduleCalculator
import com.example.service.NetworkMonitor
import com.example.telegram.IncomingInlineMessageEvent
import com.example.telegram.TelegramApiException
import com.example.telegram.TelegramDispatcher
import com.example.telegram.isValidInlineButtonPayload
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class WorkflowExecutionCoordinator(
    private val taskStore: TeleflowTaskStore,
    private val workflowStore: TeleflowWorkflowStore,
    private val telegramDispatcher: TelegramDispatcher,
    private val notifier: TaskEventNotifier,
    private val networkMonitor: NetworkMonitor?,
    private val onlineStateFlow: StateFlow<Boolean>,
    private val preferencesProvider: suspend () -> AppPreferences,
    private val timeProvider: () -> Long,
    private val delayProvider: suspend (Long) -> Unit,
    private val engineScope: CoroutineScope,
    private val withWakeLock: suspend (tag: String, block: suspend () -> Unit) -> Unit,
    private val onWakeScheduler: () -> Unit,
    private val onScheduleAlarmsAndSync: suspend () -> Unit
) {
    private val claimMutex = Mutex()
    private val workflowMutexes = ConcurrentHashMap<Long, Mutex>()
    private val blockLastActionCompletedAtMs = ConcurrentHashMap<Long, Long>()
    private val inFlightWorkflowIds = Collections.synchronizedSet(HashSet<Long>())

    private val processedInlineKeys: MutableSet<String> = Collections.synchronizedSet(
        Collections.newSetFromMap(
            object : LinkedHashMap<String, Boolean>(512, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean = size > 500
            }
        )
    )

    private val checkedReplyKeys: MutableSet<String> = Collections.synchronizedSet(
        Collections.newSetFromMap(
            object : LinkedHashMap<String, Boolean>(512, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean = size > 500
            }
        )
    )

    suspend fun evaluateDueWorkflows(awaitLaunched: Boolean): Long? {
        val now = timeProvider()
        runCatching { resetTimedOutButtonBlocksIfNeeded(now) }
        val activeWorkflows = workflowStore.getActiveWorkflows()
        if (activeWorkflows.isEmpty()) return null

        var earliestUpcomingMs: Long? = null
        val launchedJobs = mutableListOf<Job>()

        for (wfSnapshot in activeWorkflows) {
            val wfMutex = workflowMutexes.computeIfAbsent(wfSnapshot.id) { Mutex() }
            var jobToAwait: Job? = null
            val candidateNext = wfMutex.withLock {
                var wf = workflowStore.getWorkflowById(wfSnapshot.id) ?: return@withLock null
                if (!wf.isEnabled ||
                    wf.status == TaskStatus.PAUSED.name ||
                    wf.status == TaskStatus.COMPLETED.name ||
                    wf.status == TaskStatus.FAILED.name ||
                    wf.status == TaskStatus.RUNNING.name
                ) {
                    return@withLock null
                }

                if (wf.status == TaskStatus.FLOOD_WAIT.name && wf.nextRunAtMs > now) {
                    return@withLock wf.nextRunAtMs
                }

                var blocks = workflowStore.getBlocksForWorkflow(wf.id).sortedBy { it.orderIndex }
                if (blocks.isEmpty() || blocks.none { it.isEnabled }) {
                    workflowStore.updateWorkflowRuntime(
                        wf.copy(
                            isEnabled = false,
                            status = TaskStatus.COMPLETED.name,
                            waitingUntilMs = 0L,
                            nextRunAtMs = 0L,
                            lastErrorMessage = "No enabled blocks"
                        ),
                        triggerBackup = true
                    )
                    engineScope.launch { onScheduleAlarmsAndSync() }
                    return@withLock null
                }

                // Loop locally through instant transitions (e.g. skipping disabled blocks, finishing expired delays)
                var guard = 0
                var resultWakeMs: Long? = null
                while (guard++ < blocks.size + 4) {
                    val loopNow = timeProvider()

                    // Case A: Active wait timer (Delay block OR Repeat cycle delay)
                    if (wf.waitingUntilMs > loopNow) {
                        if (wf.status != TaskStatus.WAITING.name) {
                            wf = wf.copy(status = TaskStatus.WAITING.name, nextRunAtMs = wf.waitingUntilMs)
                            workflowStore.updateWorkflowRuntime(wf, triggerBackup = false)
                        }
                        resultWakeMs = wf.waitingUntilMs
                        break
                    }

                    // Case B: Between-cycle delay finished -> start next repeat cycle
                    if (wf.currentStepIndex >= blocks.size && wf.waitingUntilMs in 1L..loopNow) {
                        clearWorkflowDedupState(wf.id, blocks)
                        val resetBlocks = blocks.map { b ->
                            val clean = b.copy(
                                stepStatus = WorkflowStepStatus.IDLE.name,
                                clicksExecuted = 0,
                                lastStepError = ""
                            )
                            workflowStore.updateBlockRuntime(clean, triggerBackup = false)
                            clean
                        }
                        blocks = resetBlocks
                        wf = wf.copy(
                            currentStepIndex = 0,
                            waitingUntilMs = 0L,
                            nextRunAtMs = 0L,
                            status = TaskStatus.ACTIVE.name,
                            lastErrorMessage = ""
                        )
                        workflowStore.updateWorkflowRuntime(wf, triggerBackup = false)
                        continue
                    }

                    // Skip disabled blocks
                    var stepIdx = wf.currentStepIndex.coerceAtLeast(0)
                    while (stepIdx < blocks.size && !blocks[stepIdx].isEnabled) {
                        stepIdx++
                    }
                    if (stepIdx != wf.currentStepIndex && stepIdx <= blocks.size) {
                        wf = wf.copy(currentStepIndex = stepIdx)
                        workflowStore.updateWorkflowRuntime(wf, triggerBackup = false)
                    }

                    // Case C: Reached end of blocks -> Complete or Schedule Repeat Cycle
                    if (stepIdx >= blocks.size) {
                        val newCycles = wf.cyclesCompleted + 1
                        val canRepeat = wf.repeatEnabled && (wf.maxCycles == 0 || newCycles < wf.maxCycles)
                        if (canRepeat) {
                            val delayMs = wf.cycleDelaySeconds.coerceAtLeast(1) * 1000L
                            val resumeAt = loopNow + delayMs
                            wf = wf.copy(
                                cyclesCompleted = newCycles,
                                currentStepIndex = blocks.size,
                                waitingUntilMs = resumeAt,
                                nextRunAtMs = resumeAt,
                                status = TaskStatus.WAITING.name,
                                lastRunAtMs = loopNow
                            )
                            workflowStore.updateWorkflowRuntime(wf, triggerBackup = true)
                            taskStore.addLog(
                                wf.accountSlot,
                                LogEventType.TASK_EXECUTED,
                                "Cycle $newCycles completed: ${wf.name}",
                                "Next cycle starts in ${wf.cycleDelaySeconds.coerceAtLeast(1)}s"
                            )
                            resultWakeMs = resumeAt
                        } else {
                            wf = wf.copy(
                                cyclesCompleted = newCycles,
                                currentStepIndex = 0,
                                waitingUntilMs = 0L,
                                nextRunAtMs = 0L,
                                isEnabled = false,
                                status = TaskStatus.COMPLETED.name,
                                lastRunAtMs = loopNow
                            )
                            workflowStore.updateWorkflowRuntime(wf, triggerBackup = true)
                            taskStore.addLog(
                                wf.accountSlot,
                                LogEventType.TASK_EXECUTED,
                                "Automation completed: ${wf.name}",
                                "${wf.targetChatTitle} • $newCycles cycle(s)"
                            )
                            engineScope.launch { onScheduleAlarmsAndSync() }
                            resultWakeMs = null
                        }
                        break
                    }

                    val stepBlock = blocks[stepIdx]
                    when (stepBlock.blockType) {
                        com.example.data.db.AutomationBlockType.DELAY.name -> {
                            if (stepBlock.stepStatus == WorkflowStepStatus.WAITING_DELAY.name &&
                                (wf.waitingUntilMs == 0L || loopNow >= wf.waitingUntilMs)
                            ) {
                                // Delay completed!
                                val doneBlock = stepBlock.copy(
                                    stepStatus = WorkflowStepStatus.COMPLETED.name,
                                    lastStepRunAtMs = loopNow,
                                    lastStepError = ""
                                )
                                workflowStore.updateBlockRuntime(doneBlock, triggerBackup = false)
                                blocks = blocks.toMutableList().apply { set(stepIdx, doneBlock) }
                                wf = wf.copy(
                                    currentStepIndex = stepIdx + 1,
                                    waitingUntilMs = 0L,
                                    nextRunAtMs = 0L,
                                    status = TaskStatus.ACTIVE.name,
                                    lastRunAtMs = loopNow
                                )
                                workflowStore.updateWorkflowRuntime(wf, triggerBackup = false)
                                continue
                            } else {
                                // Start non-blocking Delay
                                val delaySec = stepBlock.delaySeconds.coerceAtLeast(1)
                                val deadline = loopNow + delaySec * 1000L
                                val waitingBlock = stepBlock.copy(
                                    stepStatus = WorkflowStepStatus.WAITING_DELAY.name,
                                    lastStepRunAtMs = loopNow,
                                    lastStepError = ""
                                )
                                workflowStore.updateBlockRuntime(waitingBlock, triggerBackup = true)
                                wf = wf.copy(
                                    status = TaskStatus.WAITING.name,
                                    waitingUntilMs = deadline,
                                    nextRunAtMs = deadline
                                )
                                workflowStore.updateWorkflowRuntime(wf, triggerBackup = true)
                                taskStore.addLog(
                                    wf.accountSlot,
                                    LogEventType.TASK_UPDATED,
                                    "Delay ${delaySec}s: ${wf.name}",
                                    "${wf.targetChatTitle} • Step #${stepIdx + 1}"
                                )
                                resultWakeMs = deadline
                                break
                            }
                        }

                        com.example.data.db.AutomationBlockType.BUTTON.name -> {
                            if (stepBlock.clicksExecuted >= stepBlock.maxClicks) {
                                val doneBlock = stepBlock.copy(
                                    stepStatus = WorkflowStepStatus.COMPLETED.name,
                                    lastStepRunAtMs = loopNow
                                )
                                workflowStore.updateBlockRuntime(doneBlock, triggerBackup = false)
                                blocks = blocks.toMutableList().apply { set(stepIdx, doneBlock) }
                                wf = wf.copy(
                                    currentStepIndex = stepIdx + 1,
                                    waitingUntilMs = 0L,
                                    nextRunAtMs = 0L,
                                    status = TaskStatus.ACTIVE.name
                                )
                                workflowStore.updateWorkflowRuntime(wf, triggerBackup = false)
                                continue
                            }
                            if (stepBlock.stepStatus != WorkflowStepStatus.WAITING_TRIGGER.name ||
                                wf.status != TaskStatus.ACTIVE.name
                            ) {
                                val waitBlock = stepBlock.copy(stepStatus = WorkflowStepStatus.WAITING_TRIGGER.name)
                                workflowStore.updateBlockRuntime(waitBlock, triggerBackup = false)
                                wf = wf.copy(
                                    status = TaskStatus.ACTIVE.name,
                                    waitingUntilMs = 0L,
                                    nextRunAtMs = 0L
                                )
                                workflowStore.updateWorkflowRuntime(wf, triggerBackup = false)
                                engineScope.launch { onScheduleAlarmsAndSync() }
                            }
                            if (stepBlock.clicksExecuted in 1 until stepBlock.maxClicks && stepBlock.lastStepRunAtMs > 0L) {
                                resultWakeMs = stepBlock.lastStepRunAtMs + stepBlock.timeoutSeconds.coerceIn(1, 120) * 1000L
                            }
                            break
                        }

                        else -> {
                            // MESSAGE Block
                            val dueAtMs = ScheduleCalculator.computeBlockDueAtMs(stepBlock, loopNow)
                            if (dueAtMs > loopNow) {
                                if (wf.status == TaskStatus.ACTIVE.name && dueAtMs - loopNow > 1_000L) {
                                    wf = wf.copy(status = TaskStatus.WAITING.name, nextRunAtMs = dueAtMs)
                                    workflowStore.updateWorkflowRuntime(wf, triggerBackup = false)
                                } else if (wf.nextRunAtMs != dueAtMs) {
                                    wf = wf.copy(nextRunAtMs = dueAtMs)
                                    workflowStore.updateWorkflowRuntime(wf, triggerBackup = false)
                                }
                                resultWakeMs = dueAtMs
                                break
                            }

                            if (!onlineStateFlow.value) {
                                if (wf.status != TaskStatus.WAITING_FOR_NETWORK.name) {
                                    wf = wf.copy(
                                        status = TaskStatus.WAITING_FOR_NETWORK.name,
                                        lastErrorMessage = "Waiting for internet connection"
                                    )
                                    workflowStore.updateWorkflowRuntime(wf, triggerBackup = false)
                                    workflowStore.updateBlockRuntime(
                                        stepBlock.copy(
                                            stepStatus = WorkflowStepStatus.FAILED.name,
                                            lastStepError = "Waiting for internet connection"
                                        ),
                                        triggerBackup = false
                                    )
                                }
                                break
                            }

                            val slotKey = ScheduleCalculator.slotKeyFor(dueAtMs)
                            if (stepBlock.scheduleType != ScheduleType.ONE_TIME.name &&
                                stepBlock.scheduleType != ScheduleType.CUSTOM_INTERVAL.name &&
                                stepBlock.scheduleType != ScheduleType.ALWAYS.name &&
                                slotKey == stepBlock.lastExecutedSlotKey
                            ) {
                                resultWakeMs = loopNow + 1_000L
                                break
                            }

                            val launched = claimAndLaunchMessageStep(wf, stepBlock, slotKey)
                            if (launched != null) {
                                jobToAwait = launched
                            } else {
                                resultWakeMs = loopNow + 500L
                            }
                            break
                        }
                    }
                }
                resultWakeMs
            }

            if (jobToAwait != null) {
                launchedJobs.add(jobToAwait)
            }
            if (candidateNext != null) {
                earliestUpcomingMs = if (earliestUpcomingMs == null) candidateNext else minOf(earliestUpcomingMs, candidateNext)
            }
        }

        if (awaitLaunched && launchedJobs.isNotEmpty()) {
            launchedJobs.joinAll()
        }
        return earliestUpcomingMs
    }

    private suspend fun claimAndLaunchMessageStep(
        workflow: AutomationWorkflowEntity,
        block: AutomationBlockEntity,
        slotKey: String
    ): Job? = claimMutex.withLock {
        if (!inFlightWorkflowIds.add(workflow.id)) return@withLock null
        val executionId = UUID.randomUUID().toString()
        val claimed = workflowStore.claimWorkflowForExecution(workflow.id, executionId)
        if (!claimed) {
            inFlightWorkflowIds.remove(workflow.id)
            return@withLock null
        }
        engineScope.launch {
            try {
                withWakeLock("teleflow:wf_${workflow.id}") {
                    executeMessageStep(workflow.id, block.id, slotKey, executionId)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
            } finally {
                inFlightWorkflowIds.remove(workflow.id)
                runCatching { onScheduleAlarmsAndSync() }
                onWakeScheduler()
            }
        }
    }

    private suspend fun executeMessageStep(
        workflowId: Long,
        blockId: Long,
        slotKey: String,
        executionId: String
    ) {
        val wf = workflowStore.getWorkflowById(workflowId) ?: return
        val block = workflowStore.getBlockById(blockId) ?: return
        val text = block.messageText.trim()
        if (text.isEmpty()) {
            val now = timeProvider()
            workflowStore.updateBlockRuntime(
                block.copy(stepStatus = WorkflowStepStatus.COMPLETED.name, lastStepRunAtMs = now),
                triggerBackup = false
            )
            workflowStore.updateWorkflowRuntime(
                wf.copy(
                    currentStepIndex = wf.currentStepIndex + 1,
                    status = TaskStatus.ACTIVE.name,
                    lastRunAtMs = now
                ),
                triggerBackup = false
            )
            return
        }

        val ready = telegramDispatcher.ensureSessionReady(wf.accountSlot, timeoutMs = 12_000L)
        if (!ready) {
            val now = timeProvider()
            workflowStore.updateWorkflowRuntime(
                wf.copy(
                    status = TaskStatus.WAITING_FOR_NETWORK.name,
                    nextRunAtMs = now + 10_000L,
                    lastExecutionId = executionId,
                    lastErrorMessage = "Account 0${wf.accountSlot} waiting for connection"
                ),
                triggerBackup = false
            )
            return
        }

        val sendRes = telegramDispatcher.sendTextMessage(wf.accountSlot, wf.targetChatId, text)
        val now = timeProvider()
        sendRes.onSuccess {
            workflowStore.updateBlockRuntime(
                block.copy(
                    stepStatus = WorkflowStepStatus.COMPLETED.name,
                    lastStepRunAtMs = now,
                    lastExecutedSlotKey = slotKey,
                    lastStepError = ""
                ),
                triggerBackup = true
            )
            workflowStore.updateWorkflowRuntime(
                wf.copy(
                    currentStepIndex = wf.currentStepIndex + 1,
                    status = TaskStatus.ACTIVE.name,
                    waitingUntilMs = 0L,
                    nextRunAtMs = 0L,
                    lastRunAtMs = now,
                    lastExecutionId = executionId,
                    lastErrorMessage = ""
                ),
                triggerBackup = true
            )
            taskStore.addLog(
                wf.accountSlot,
                LogEventType.TASK_EXECUTED,
                "Step sent: ${wf.name}",
                "${wf.targetChatTitle} • Step #${block.orderIndex + 1}"
            )
        }.onFailure { err ->
            when (err) {
                is TelegramApiException.FloodWait -> {
                    val nextAllowed = now + (err.seconds + 2) * 1000L
                    workflowStore.updateBlockRuntime(
                        block.copy(
                            stepStatus = WorkflowStepStatus.FAILED.name,
                            lastStepError = "FLOOD_WAIT_${err.seconds}s"
                        ),
                        triggerBackup = false
                    )
                    workflowStore.updateWorkflowRuntime(
                        wf.copy(
                            status = TaskStatus.FLOOD_WAIT.name,
                            nextRunAtMs = nextAllowed,
                            lastRunAtMs = now,
                            lastExecutionId = executionId,
                            lastErrorMessage = "FLOOD_WAIT_${err.seconds}s"
                        ),
                        triggerBackup = false
                    )
                    taskStore.addLog(
                        wf.accountSlot,
                        LogEventType.TELEGRAM_ERROR,
                        "FloodWait on ${wf.name}",
                        "Paused ${err.seconds}s"
                    )
                }
                is TelegramApiException.NetworkError -> {
                    workflowStore.updateBlockRuntime(
                        block.copy(
                            stepStatus = WorkflowStepStatus.IDLE.name,
                            lastStepError = err.message
                        ),
                        triggerBackup = false
                    )
                    workflowStore.updateWorkflowRuntime(
                        wf.copy(
                            status = TaskStatus.WAITING_FOR_NETWORK.name,
                            lastExecutionId = executionId,
                            lastErrorMessage = err.message
                        ),
                        triggerBackup = false
                    )
                }
                else -> {
                    val msg = err.message ?: "Delivery failed"
                    val isNetwork = msg.contains("network", ignoreCase = true) ||
                        msg.contains("timeout", ignoreCase = true) ||
                        !onlineStateFlow.value
                    workflowStore.updateBlockRuntime(
                        block.copy(
                            stepStatus = if (isNetwork) WorkflowStepStatus.IDLE.name else WorkflowStepStatus.FAILED.name,
                            lastStepError = msg
                        ),
                        triggerBackup = !isNetwork
                    )
                    workflowStore.updateWorkflowRuntime(
                        wf.copy(
                            status = if (isNetwork) TaskStatus.WAITING_FOR_NETWORK.name else TaskStatus.FAILED.name,
                            isEnabled = isNetwork,
                            lastRunAtMs = now,
                            lastExecutionId = executionId,
                            lastErrorMessage = msg
                        ),
                        triggerBackup = !isNetwork
                    )
                    taskStore.addLog(
                        wf.accountSlot,
                        LogEventType.TASK_FAILED,
                        "Step failed: ${wf.name}",
                        msg
                    )
                }
            }
        }
    }

    suspend fun processInlineEvent(event: IncomingInlineMessageEvent) {
        val candidates = workflowStore.getActiveWorkflows().filter { wf ->
            wf.isEnabled &&
                wf.accountSlot == event.accountSlot &&
                wf.targetChatId == event.chatId &&
                wf.status != TaskStatus.PAUSED.name &&
                wf.status != TaskStatus.COMPLETED.name &&
                wf.status != TaskStatus.FAILED.name
        }
        if (candidates.isEmpty()) return

        val prefs = preferencesProvider()

        for (wfSnap in candidates) {
            val wfMutex = workflowMutexes.computeIfAbsent(wfSnap.id) { Mutex() }
            wfMutex.withLock {
                val wf = workflowStore.getWorkflowById(wfSnap.id) ?: return@withLock
                if (!wf.isEnabled || wf.status == TaskStatus.PAUSED.name || wf.status == TaskStatus.COMPLETED.name) {
                    return@withLock
                }
                val blocks = workflowStore.getBlocksForWorkflow(wf.id).sortedBy { it.orderIndex }
                var stepBlock = blocks.getOrNull(wf.currentStepIndex) ?: return@withLock
                if (!stepBlock.isEnabled || stepBlock.blockType != com.example.data.db.AutomationBlockType.BUTTON.name) {
                    return@withLock
                }

                val nowCheck = timeProvider()
                val timeoutSecCheck = stepBlock.timeoutSeconds.coerceIn(1, 120)
                if (stepBlock.clicksExecuted in 1 until stepBlock.maxClicks &&
                    stepBlock.lastStepRunAtMs > 0L &&
                    (nowCheck - stepBlock.lastStepRunAtMs) >= timeoutSecCheck * 1000L
                ) {
                    val prevClicks = stepBlock.clicksExecuted
                    clearBlockDedupState(wf.id, stepBlock.id)
                    blockLastActionCompletedAtMs.remove(stepBlock.id)
                    val resetBlock = stepBlock.copy(
                        clicksExecuted = 0,
                        stepStatus = WorkflowStepStatus.WAITING_TRIGGER.name,
                        lastStepRunAtMs = 0L,
                        lastStepError = "Timed out after ${timeoutSecCheck}s (reset $prevClicks/${stepBlock.maxClicks} -> 0/${stepBlock.maxClicks})"
                    )
                    workflowStore.updateBlockRuntime(resetBlock, triggerBackup = true)
                    taskStore.addLog(
                        wf.accountSlot,
                        LogEventType.TASK_FAILED,
                        "Button block timeout reset: ${wf.name}",
                        "Exceeded ${timeoutSecCheck}s timeout at $prevClicks/${stepBlock.maxClicks} -> reset to 0/${stepBlock.maxClicks}"
                    )
                    stepBlock = resetBlock
                }

                if (stepBlock.clicksExecuted >= stepBlock.maxClicks) {
                    return@withLock
                }
                if (wf.status == TaskStatus.FLOOD_WAIT.name && nowCheck < wf.nextRunAtMs) {
                    return@withLock
                }

                val buttonsSig = event.buttons.joinToString("|") {
                    "${it.text}:${it.callbackData?.contentHashCode() ?: 0}:${it.url.orEmpty()}"
                }
                val replyEvalKey = "wf:${wf.id}:${stepBlock.id}:${event.chatId}:${event.messageId}:${event.messageText.hashCode()}:${buttonsSig.hashCode()}:${event.referenceOwnMessageId}:${event.isReplyToLatestOwnMessage}:${event.isReferenceDeleted}:${event.replyHeaderMissingOrIncomplete}"

                val evaluation = InlineButtonMatcher.evaluate(
                    modeRaw = stepBlock.buttonAutomationMode,
                    primaryKeyword = stepBlock.inlineKeyword,
                    fallbackKeyword = stepBlock.fallbackKeyword,
                    matchModeRaw = stepBlock.inlineMatchMode,
                    caseSensitive = stepBlock.caseSensitive,
                    event = event,
                    shouldEvaluateReplyDiagnostics = { checkedReplyKeys.add(replyEvalKey) }
                )

                val matchedButtons = when (evaluation) {
                    is ButtonMatchEvaluation.Matched -> evaluation.buttons
                    is ButtonMatchEvaluation.NonMatch -> {
                        if (!evaluation.detailLog.isNullOrBlank()) {
                            taskStore.addLog(
                                wf.accountSlot,
                                LogEventType.TASK_FAILED,
                                "Non-match (${wf.name})",
                                evaluation.detailLog
                            )
                        }
                        emptyList()
                    }
                    is ButtonMatchEvaluation.ButtonNotFound -> {
                        val notFoundKey = "nf:${wf.id}:${stepBlock.id}:${event.chatId}:${event.messageId}:${buttonsSig.hashCode()}"
                        if (processedInlineKeys.add(notFoundKey)) {
                            workflowStore.updateBlockRuntime(
                                stepBlock.copy(lastStepError = evaluation.reason),
                                triggerBackup = false
                            )
                            taskStore.addLog(
                                wf.accountSlot,
                                LogEventType.TASK_FAILED,
                                "Button not found: ${wf.name}",
                                evaluation.reason
                            )
                        }
                        emptyList()
                    }
                }

                for (button in matchedButtons) {
                    val currentBlock = workflowStore.getBlockById(stepBlock.id) ?: stepBlock
                    if (currentBlock.clicksExecuted >= currentBlock.maxClicks) break

                    val payloadSig = button.callbackData?.contentHashCode() ?: button.url?.hashCode() ?: 0
                    val dedupKey = "wf:${wf.id}:${currentBlock.id}:${event.chatId}:${event.messageId}:${button.text}:$payloadSig"
                    if (dedupKey in processedInlineKeys) continue

                    if (!isValidInlineButtonPayload(button)) {
                        processedInlineKeys.add(dedupKey)
                        workflowStore.updateBlockRuntime(
                            currentBlock.copy(lastStepError = "Invalid or empty inline button payload"),
                            triggerBackup = false
                        )
                        continue
                    }

                    if (button.isSensitive || button.callbackData == null) {
                        processedInlineKeys.add(dedupKey)
                        val encodedData = button.callbackData?.let {
                            runCatching { Base64.encodeToString(it, Base64.NO_WRAP) }.getOrDefault("")
                        } ?: ""
                        taskStore.insertPendingConfirmation(
                            PendingInlineConfirmationEntity(
                                taskId = -currentBlock.id,
                                accountSlot = wf.accountSlot,
                                chatId = event.chatId,
                                chatTitle = event.chatTitle,
                                messageId = event.messageId,
                                buttonText = button.text,
                                callbackDataBase64 = encodedData,
                                url = button.url.orEmpty(),
                                reason = button.sensitiveReason.ifBlank { "Requires manual verification" }
                            )
                        )
                        workflowStore.updateBlockRuntime(
                            currentBlock.copy(lastStepError = "Waiting manual confirmation: [${button.text}]"),
                            triggerBackup = false
                        )
                        taskStore.addLog(
                            wf.accountSlot,
                            LogEventType.INLINE_CONFIRM_REQUIRED,
                            "Sensitive button (${wf.name})",
                            "${event.chatTitle}: [${button.text}]"
                        )
                        notifier.notifyAutomationDetected(
                            task = com.example.data.db.AutomationTaskEntity(
                                id = -wf.id,
                                accountSlot = wf.accountSlot,
                                name = wf.name,
                                taskCategory = com.example.data.db.TaskCategory.INLINE_KEYBOARD.name,
                                targetPeerIdsJson = "[${wf.targetChatId}]",
                                targetPeerNamesJson = "[\"${wf.targetChatTitle}\"]"
                            ),
                            chatTitle = event.chatTitle,
                            buttonText = button.text,
                            prefs = prefs
                        )
                        continue
                    }

                    if (!onlineStateFlow.value) networkMonitor?.refreshNow()
                    if (!onlineStateFlow.value) {
                        workflowStore.updateWorkflowRuntime(
                            wf.copy(
                                status = TaskStatus.WAITING_FOR_NETWORK.name,
                                lastErrorMessage = "Waiting for network to click [${button.text}]"
                            ),
                            triggerBackup = false
                        )
                        continue
                    }

                    val lastCompletedAt = blockLastActionCompletedAtMs[currentBlock.id] ?: 0L
                    var pacingWaitMs = 0L
                    if (lastCompletedAt > 0L) {
                        val elapsed = timeProvider() - lastCompletedAt
                        if (elapsed in 0 until TaskExecutionEngine.INLINE_ACTION_INTERVAL_MS) {
                            pacingWaitMs = TaskExecutionEngine.INLINE_ACTION_INTERVAL_MS - elapsed
                            delayProvider(pacingWaitMs)
                        }
                    }

                    val timeoutSec = currentBlock.timeoutSeconds.coerceIn(1, 120)
                    val timeoutMs = timeoutSec * 1000L
                    val actionStartMs = timeProvider()
                    var sessionReady = false
                    var clickResult: Result<String>? = null

                    val finishedWithinTimeout = withTimeoutOrNull(timeoutMs) {
                        sessionReady = telegramDispatcher.ensureSessionReady(wf.accountSlot, timeoutMs = timeoutMs)
                        if (sessionReady) {
                            clickResult = telegramDispatcher.clickInlineButton(
                                accountSlot = wf.accountSlot,
                                chatId = event.chatId,
                                messageId = event.messageId,
                                callbackData = button.callbackData
                            )
                        }
                        true
                    } != null

                    val now = timeProvider()
                    val execDurationMs = (now - actionStartMs).coerceAtLeast(0L)
                    if (!finishedWithinTimeout) {
                        blockLastActionCompletedAtMs.remove(currentBlock.id)
                        val latest = workflowStore.getBlockById(currentBlock.id) ?: currentBlock
                        val prevClicks = latest.clicksExecuted
                        clearBlockDedupState(wf.id, latest.id)
                        processedInlineKeys.add(dedupKey)
                        workflowStore.updateBlockRuntime(
                            latest.copy(
                                clicksExecuted = 0,
                                stepStatus = WorkflowStepStatus.WAITING_TRIGGER.name,
                                lastStepRunAtMs = 0L,
                                lastStepError = "Timed out after ${timeoutSec}s (reset $prevClicks/${latest.maxClicks} -> 0/${latest.maxClicks})"
                            ),
                            triggerBackup = prevClicks > 0
                        )
                        taskStore.addLog(
                            wf.accountSlot,
                            LogEventType.TASK_FAILED,
                            "Button block timeout: ${wf.name}",
                            "${event.chatTitle} • [${button.text}] | Exec=${execDurationMs}ms | Wait=${pacingWaitMs}ms"
                        )
                        continue
                    }

                    if (!sessionReady) {
                        workflowStore.updateWorkflowRuntime(
                            wf.copy(
                                status = TaskStatus.WAITING_FOR_NETWORK.name,
                                lastErrorMessage = "Account 0${wf.accountSlot} network unavailable"
                            ),
                            triggerBackup = false
                        )
                        continue
                    }

                    val finalClick = clickResult ?: Result.failure(
                        TelegramApiException.NetworkError("Inline action returned no result")
                    )
                    finalClick.onSuccess { answerText ->
                        blockLastActionCompletedAtMs[currentBlock.id] = now
                        processedInlineKeys.add(dedupKey)
                        val latestBlock = workflowStore.getBlockById(currentBlock.id) ?: currentBlock
                        val latestWf = workflowStore.getWorkflowById(wf.id) ?: wf
                        val newClicks = latestBlock.clicksExecuted + 1
                        val blockCompleted = newClicks >= latestBlock.maxClicks

                        workflowStore.updateBlockRuntime(
                            latestBlock.copy(
                                clicksExecuted = newClicks,
                                stepStatus = if (blockCompleted) WorkflowStepStatus.COMPLETED.name else WorkflowStepStatus.WAITING_TRIGGER.name,
                                lastStepRunAtMs = now,
                                lastStepError = ""
                            ),
                            triggerBackup = blockCompleted
                        )

                        if (blockCompleted) {
                            workflowStore.updateWorkflowRuntime(
                                latestWf.copy(
                                    currentStepIndex = latestWf.currentStepIndex + 1,
                                    status = TaskStatus.ACTIVE.name,
                                    waitingUntilMs = 0L,
                                    nextRunAtMs = 0L,
                                    lastRunAtMs = now,
                                    lastErrorMessage = ""
                                ),
                                triggerBackup = true
                            )
                        }

                        taskStore.addLog(
                            latestWf.accountSlot,
                            LogEventType.INLINE_MATCHED,
                            "Block clicked: ${latestWf.name}",
                            "${event.chatTitle} • [${button.text}] (${newClicks}/${latestBlock.maxClicks}) | Exec=${execDurationMs}ms | Wait=${pacingWaitMs}ms" +
                                if (answerText.isNotBlank()) " → $answerText" else ""
                        )

                        if (blockCompleted) {
                            onWakeScheduler()
                        }
                        runCatching { onScheduleAlarmsAndSync() }
                    }.onFailure { err ->
                        blockLastActionCompletedAtMs[currentBlock.id] = now
                        val latestBlock = workflowStore.getBlockById(currentBlock.id) ?: currentBlock
                        when (err) {
                            is TelegramApiException.FloodWait -> {
                                workflowStore.updateWorkflowRuntime(
                                    wf.copy(
                                        status = TaskStatus.FLOOD_WAIT.name,
                                        nextRunAtMs = now + (err.seconds + 2) * 1000L,
                                        lastErrorMessage = "FLOOD_WAIT_${err.seconds}s"
                                    ),
                                    triggerBackup = false
                                )
                            }
                            is TelegramApiException.NetworkError -> {
                                workflowStore.updateWorkflowRuntime(
                                    wf.copy(
                                        status = TaskStatus.WAITING_FOR_NETWORK.name,
                                        lastErrorMessage = err.message
                                    ),
                                    triggerBackup = false
                                )
                            }
                            else -> {
                                processedInlineKeys.add(dedupKey)
                                workflowStore.updateBlockRuntime(
                                    latestBlock.copy(lastStepError = err.message ?: "Inline callback failed"),
                                    triggerBackup = false
                                )
                            }
                        }
                        taskStore.addLog(
                            wf.accountSlot,
                            LogEventType.TASK_FAILED,
                            "Block callback error: ${wf.name}",
                            "${err.message ?: "Unknown error"} | Exec=${execDurationMs}ms | Wait=${pacingWaitMs}ms"
                        )
                    }
                }
            }
        }
    }

    suspend fun onPendingBlockButtonApproved(blockId: Long) {
        val block = workflowStore.getBlockById(blockId) ?: return
        val wf = workflowStore.getWorkflowById(block.workflowId) ?: return
        val now = timeProvider()
        val newClicks = block.clicksExecuted + 1
        val completed = newClicks >= block.maxClicks
        workflowStore.updateBlockRuntime(
            block.copy(
                clicksExecuted = newClicks,
                stepStatus = if (completed) WorkflowStepStatus.COMPLETED.name else WorkflowStepStatus.WAITING_TRIGGER.name,
                lastStepRunAtMs = now,
                lastStepError = ""
            ),
            triggerBackup = true
        )
        if (completed) {
            workflowStore.updateWorkflowRuntime(
                wf.copy(
                    currentStepIndex = wf.currentStepIndex + 1,
                    status = TaskStatus.ACTIVE.name,
                    waitingUntilMs = 0L,
                    lastRunAtMs = now
                ),
                triggerBackup = true
            )
            onWakeScheduler()
        }
        onScheduleAlarmsAndSync()
    }

    suspend fun resetTimedOutButtonBlocksIfNeeded(now: Long = timeProvider()): Int {
        val activeWfs = workflowStore.getActiveWorkflows()
        if (activeWfs.isEmpty()) return 0
        var resets = 0
        for (wfSnap in activeWfs) {
            val blocks = workflowStore.getBlocksForWorkflow(wfSnap.id).sortedBy { it.orderIndex }
            val stepBlock = blocks.getOrNull(wfSnap.currentStepIndex) ?: continue
            if (!stepBlock.isEnabled ||
                stepBlock.blockType != com.example.data.db.AutomationBlockType.BUTTON.name ||
                stepBlock.clicksExecuted !in 1 until stepBlock.maxClicks ||
                stepBlock.lastStepRunAtMs <= 0L ||
                (now - stepBlock.lastStepRunAtMs) < stepBlock.timeoutSeconds.coerceIn(1, 120) * 1000L
            ) {
                continue
            }
            val wfMutex = workflowMutexes.computeIfAbsent(wfSnap.id) { Mutex() }
            val didReset = wfMutex.withLock {
                val latest = workflowStore.getBlockById(stepBlock.id) ?: return@withLock false
                val timeoutSec = latest.timeoutSeconds.coerceIn(1, 120)
                if (latest.clicksExecuted !in 1 until latest.maxClicks ||
                    latest.lastStepRunAtMs <= 0L ||
                    (now - latest.lastStepRunAtMs) < timeoutSec * 1000L
                ) {
                    return@withLock false
                }
                val prev = latest.clicksExecuted
                clearBlockDedupState(wfSnap.id, latest.id)
                blockLastActionCompletedAtMs.remove(latest.id)
                workflowStore.updateBlockRuntime(
                    latest.copy(
                        clicksExecuted = 0,
                        stepStatus = WorkflowStepStatus.WAITING_TRIGGER.name,
                        lastStepRunAtMs = 0L,
                        lastStepError = "Timed out after ${timeoutSec}s (reset $prev/${latest.maxClicks} -> 0/${latest.maxClicks})"
                    ),
                    triggerBackup = true
                )
                taskStore.addLog(
                    wfSnap.accountSlot,
                    LogEventType.TASK_FAILED,
                    "Button block timeout reset: ${wfSnap.name}",
                    "Exceeded ${timeoutSec}s timeout at $prev/${latest.maxClicks} -> reset to 0/${latest.maxClicks}"
                )
                true
            }
            if (didReset) resets++
        }
        return resets
    }

    suspend fun getMonitoredChatsBySlot(): Map<Int, Set<Long>> {
        val enabled = workflowStore.getEnabledWorkflows()
        if (enabled.isEmpty()) return emptyMap()
        val result = HashMap<Int, MutableSet<Long>>()
        for (wf in enabled) {
            val blocks = workflowStore.getBlocksForWorkflow(wf.id)
            if (blocks.any { it.isEnabled && it.blockType == com.example.data.db.AutomationBlockType.BUTTON.name }) {
                result.getOrPut(wf.accountSlot) { LinkedHashSet() }.add(wf.targetChatId)
            }
        }
        return result
    }

    private fun clearWorkflowDedupState(workflowId: Long, blocks: List<AutomationBlockEntity>) {
        blocks.forEach { clearBlockDedupState(workflowId, it.id) }
    }

    private fun clearBlockDedupState(workflowId: Long, blockId: Long) {
        val prefix = "wf:$workflowId:$blockId:"
        val nfPrefix = "nf:$workflowId:$blockId:"
        synchronized(processedInlineKeys) {
            processedInlineKeys.removeAll { it.startsWith(prefix) || it.startsWith(nfPrefix) }
        }
        synchronized(checkedReplyKeys) {
            checkedReplyKeys.removeAll { it.startsWith(prefix) }
        }
    }
}
