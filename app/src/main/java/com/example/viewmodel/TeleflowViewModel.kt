package com.example.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.TeleflowApp
import com.example.backup.DetectedBackupInfo
import com.example.data.AnimationSpeedPreset
import com.example.data.AppPreferences
import com.example.data.TeleflowRepository
import com.example.data.db.AccountConnectionStatus
import com.example.data.db.AccountEntity
import com.example.data.db.ActivityLogEntity
import com.example.data.db.AutomationBlockEntity
import com.example.data.db.AutomationBlockType
import com.example.data.db.AutomationTaskEntity
import com.example.data.db.AutomationWorkflowEntity
import com.example.data.db.ButtonAutomationMode
import com.example.data.db.CachedPeerEntity
import com.example.data.db.InlineActionStage
import com.example.data.db.InlineMatchMode
import com.example.data.db.LogEventType
import com.example.data.db.PendingInlineConfirmationEntity
import com.example.data.db.ScheduleType
import com.example.data.db.TaskCategory
import com.example.data.db.TaskStatus
import com.example.data.db.WorkflowStepStatus
import com.example.i18n.AppLanguage
import com.example.i18n.stringsFor
import com.example.scheduler.ExactAlarmScheduler
import com.example.scheduler.ScheduleCalculator
import com.example.security.AppLockType
import com.example.security.KeystoreCrypto
import com.example.service.TeleflowForegroundService
import com.example.service.TeleflowWorkScheduler
import com.example.telegram.SessionAuthState
import com.example.telegram.StoredLoginCredentials
import com.example.ui.theme.TeleflowThemeVariant
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ServiceRuntimeStatus {
    ACTIVE_CONNECTED,
    CONNECTING,
    WAITING_FOR_NETWORK,
    AUTH_REQUIRED,
    FLOOD_WAIT,
    ENGINE_IDLE,
    PAUSED
}

fun computeServiceRuntimeStatus(
    accounts: List<AccountEntity>,
    tasks: List<AutomationTaskEntity>,
    isOnline: Boolean,
    isForegroundServiceRunning: Boolean,
    isEngineRunning: Boolean,
    workflows: List<AutomationWorkflowEntity> = emptyList()
): ServiceRuntimeStatus {
    val activeEnabledTasks = tasks.filter {
        it.isEnabled &&
            it.status !in setOf(TaskStatus.PAUSED.name, TaskStatus.COMPLETED.name, TaskStatus.FAILED.name)
    }
    val activeEnabledWorkflows = workflows.filter {
        it.isEnabled &&
            it.status !in setOf(TaskStatus.PAUSED.name, TaskStatus.COMPLETED.name, TaskStatus.FAILED.name)
    }
    if (activeEnabledTasks.isEmpty() && activeEnabledWorkflows.isEmpty()) {
        return if (isForegroundServiceRunning) ServiceRuntimeStatus.ENGINE_IDLE else ServiceRuntimeStatus.PAUSED
    }

    val targetSlots = (activeEnabledTasks.map { it.accountSlot } + activeEnabledWorkflows.map { it.accountSlot }).toSet()
    val targetAccounts = accounts.filter { it.slotId in targetSlots }

    return when {
        !isOnline ||
            activeEnabledTasks.any { it.status == TaskStatus.WAITING_FOR_NETWORK.name } ||
            activeEnabledWorkflows.any { it.status == TaskStatus.WAITING_FOR_NETWORK.name } ->
            ServiceRuntimeStatus.WAITING_FOR_NETWORK
        targetAccounts.any { it.connectionStatus == AccountConnectionStatus.AUTH_REQUIRED.name } ->
            ServiceRuntimeStatus.AUTH_REQUIRED
        targetAccounts.any { it.connectionStatus == AccountConnectionStatus.FLOOD_WAIT.name } ||
            activeEnabledTasks.any { it.status == TaskStatus.FLOOD_WAIT.name } ||
            activeEnabledWorkflows.any { it.status == TaskStatus.FLOOD_WAIT.name } ->
            ServiceRuntimeStatus.FLOOD_WAIT
        targetAccounts.isEmpty() ||
            targetAccounts.any {
                it.connectionStatus == AccountConnectionStatus.CONNECTING.name ||
                    it.connectionStatus == AccountConnectionStatus.DISCONNECTED.name
            } ->
            ServiceRuntimeStatus.CONNECTING
        targetAccounts.all { it.connectionStatus == AccountConnectionStatus.CONNECTED.name } &&
            (isForegroundServiceRunning || isEngineRunning) ->
            ServiceRuntimeStatus.ACTIVE_CONNECTED
        else -> ServiceRuntimeStatus.ENGINE_IDLE
    }
}

data class TeleflowMainState(
    val preferences: AppPreferences = AppPreferences(),
    val accounts: List<AccountEntity> = emptyList(),
    val activeSlot: Int = 1,
    val activeAccount: AccountEntity? = null,
    val activeAccountPeers: List<CachedPeerEntity> = emptyList(),
    val allTasks: List<AutomationTaskEntity> = emptyList(),
    val allWorkflows: List<AutomationWorkflowEntity> = emptyList(),
    val allWorkflowBlocks: List<AutomationBlockEntity> = emptyList(),
    val recentLogs: List<ActivityLogEntity> = emptyList(),
    val pendingConfirmations: List<PendingInlineConfirmationEntity> = emptyList(),
    val authFlowStates: Map<Int, SessionAuthState> = emptyMap(),
    val isServiceRunning: Boolean = false,
    val runtimeStatus: ServiceRuntimeStatus = ServiceRuntimeStatus.PAUSED
)

class TeleflowViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as TeleflowApp
    private val repo = app.repository
    private val settings = app.settingsDataStore
    private val accountManager = app.accountManager
    private val engine = app.taskExecutionEngine
    private val notifier = app.notifier
    private val cloudClient = app.cloudBackendClient
    private val backupManager = app.databaseBackupManager

    val detectedBackup: StateFlow<DetectedBackupInfo?> = backupManager.detectedBackup
    val backupDetectionState = backupManager.backupDetectionState

    private val _backupFeedback = MutableStateFlow<String?>(null)
    val backupFeedback: StateFlow<String?> = _backupFeedback.asStateFlow()

    private val _authPrefillCredentials = MutableStateFlow<Pair<Int, StoredLoginCredentials>?>(null)
    val authPrefillCredentials: StateFlow<Pair<Int, StoredLoginCredentials>?> = _authPrefillCredentials.asStateFlow()

    private val _isSyncingPeers = MutableStateFlow(false)
    val isSyncingPeers: StateFlow<Boolean> = _isSyncingPeers.asStateFlow()

    private val _cloudFeedback = MutableStateFlow<String?>(null)
    val cloudFeedback: StateFlow<String?> = _cloudFeedback.asStateFlow()

    private val _isUnlocked = MutableStateFlow(false)
    val isUnlocked: StateFlow<Boolean> = _isUnlocked.asStateFlow()

    private val _authTargetSlot = MutableStateFlow(1)
    val authTargetSlot: StateFlow<Int> = _authTargetSlot.asStateFlow()

    private val _showAuthFlow = MutableStateFlow(false)
    val showAuthFlow: StateFlow<Boolean> = _showAuthFlow.asStateFlow()

    private val _taskSavedSignal = MutableStateFlow(0)
    val taskSavedSignal: StateFlow<Int> = _taskSavedSignal.asStateFlow()

    private val vmExceptionHandler = CoroutineExceptionHandler { _, throwable ->
        android.util.Log.e("TeleflowViewModel", "Unhandled ViewModel coroutine error", throwable)
    }

    private fun launchSafely(block: suspend CoroutineScope.() -> Unit) {
        viewModelScope.launch(Dispatchers.IO + vmExceptionHandler) {
            runCatching { block() }.onFailure { err ->
                android.util.Log.e("TeleflowViewModel", "ViewModel action failed safely", err)
            }
        }
    }

    val currentTimeMs: StateFlow<Long> = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(1000L)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), System.currentTimeMillis())

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val activePeersFlow = settings.preferencesFlow.flatMapLatest { prefs ->
        repo.observePeersForAccount(prefs.activeAccountSlot)
    }

    val mainState: StateFlow<TeleflowMainState> = combine(
        settings.preferencesFlow,
        repo.accountsFlow,
        activePeersFlow,
        repo.allTasksFlow,
        repo.recentLogsFlow,
        repo.pendingConfirmationsFlow,
        accountManager.authFlowStates,
        TeleflowForegroundService.isForegroundRunning,
        app.networkMonitor.isOnline,
        engine.isRunning,
        repo.allWorkflowsFlow,
        repo.allWorkflowBlocksFlow
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val prefs = values[0] as AppPreferences
        @Suppress("UNCHECKED_CAST")
        val accounts = values[1] as List<AccountEntity>
        @Suppress("UNCHECKED_CAST")
        val peers = values[2] as List<CachedPeerEntity>
        @Suppress("UNCHECKED_CAST")
        val tasks = values[3] as List<AutomationTaskEntity>
        @Suppress("UNCHECKED_CAST")
        val logs = values[4] as List<ActivityLogEntity>
        @Suppress("UNCHECKED_CAST")
        val pending = values[5] as List<PendingInlineConfirmationEntity>
        @Suppress("UNCHECKED_CAST")
        val authStates = values[6] as Map<Int, SessionAuthState>
        val running = values[7] as Boolean
        val isOnline = values[8] as Boolean
        val isEngineRunning = values[9] as Boolean
        @Suppress("UNCHECKED_CAST")
        val workflows = values[10] as List<AutomationWorkflowEntity>
        @Suppress("UNCHECKED_CAST")
        val workflowBlocks = values[11] as List<AutomationBlockEntity>

        val resolvedSlot = if (accounts.any { it.slotId == prefs.activeAccountSlot }) {
            prefs.activeAccountSlot
        } else {
            accounts.firstOrNull()?.slotId ?: prefs.activeAccountSlot
        }
        val activeAcc = accounts.firstOrNull { it.slotId == resolvedSlot }
        val sortedPeers = TeleflowRepository.sortPeers(peers, prefs.language)
        val runtimeStatus = computeServiceRuntimeStatus(
            accounts = accounts,
            tasks = tasks,
            isOnline = isOnline,
            isForegroundServiceRunning = running,
            isEngineRunning = isEngineRunning,
            workflows = workflows
        )

        TeleflowMainState(
            preferences = prefs,
            accounts = accounts,
            activeSlot = resolvedSlot,
            activeAccount = activeAcc,
            activeAccountPeers = sortedPeers,
            allTasks = tasks,
            allWorkflows = workflows,
            allWorkflowBlocks = workflowBlocks,
            recentLogs = logs,
            pendingConfirmations = pending,
            authFlowStates = authStates,
            isServiceRunning = running,
            runtimeStatus = runtimeStatus
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), TeleflowMainState())

    // --- Language, Theme & General Preferences ---
    fun setLanguage(language: AppLanguage) {
        launchSafely {
            settings.setLanguage(language)
            runCatching { notifier.ensureChannels(language) }
            runCatching { backupManager.scheduleAutoBackup() }
        }
    }

    fun setThemeVariant(variant: TeleflowThemeVariant) {
        launchSafely {
            settings.setThemeVariant(variant)
            runCatching { backupManager.scheduleAutoBackup() }
        }
    }

    fun setNotificationsEnabled(enabled: Boolean) {
        launchSafely {
            settings.setNotificationsEnabled(enabled)
            runCatching { backupManager.scheduleAutoBackup() }
        }
    }

    fun setUse24HourTime(enabled: Boolean) {
        launchSafely {
            settings.setUse24HourTime(enabled)
            runCatching { backupManager.scheduleAutoBackup() }
        }
    }

    fun setIsoDateFormat(enabled: Boolean) {
        launchSafely {
            settings.setIsoDateFormat(enabled)
            runCatching { backupManager.scheduleAutoBackup() }
        }
    }

    fun setHapticFeedbackEnabled(enabled: Boolean) {
        launchSafely {
            settings.setHapticFeedbackEnabled(enabled)
            runCatching { backupManager.scheduleAutoBackup() }
        }
    }

    fun setAnimationsEnabled(enabled: Boolean) {
        launchSafely {
            settings.setAnimationsEnabled(enabled)
            runCatching { backupManager.scheduleAutoBackup() }
        }
    }

    fun setAnimationSpeed(preset: AnimationSpeedPreset) {
        launchSafely {
            settings.setAnimationSpeed(preset)
            runCatching { backupManager.scheduleAutoBackup() }
        }
    }

    fun setAutoRestartOnBoot(enabled: Boolean) {
        launchSafely {
            settings.setAutoRestartOnBoot(enabled)
            runCatching { backupManager.scheduleAutoBackup() }
        }
    }

    // --- App Lock (PIN / Pattern / Password / Biometric) ---
    fun unlockApp() {
        _isUnlocked.value = true
    }

    fun verifyCurrentLockSecret(secret: String): Boolean {
        val expectedHash = mainState.value.preferences.pinHash
        return expectedHash.isNotBlank() && KeystoreCrypto.verifyLockSecret(secret, expectedHash)
    }

    fun verifySecretAndUnlock(secret: String): Boolean {
        val ok = verifyCurrentLockSecret(secret)
        if (ok) _isUnlocked.value = true
        return ok
    }

    fun verifyPinAndUnlock(pin: String): Boolean = verifySecretAndUnlock(pin)

    fun setAppLockSecret(lockType: AppLockType, rawSecret: String) {
        launchSafely {
            settings.setAppLockSecret(lockType, rawSecret)
            _isUnlocked.value = true
            runCatching { backupManager.scheduleAutoBackup() }
        }
    }

    fun enableAppLockWithPin(pin: String) {
        setAppLockSecret(AppLockType.PIN, pin)
    }

    fun disableAppLock() {
        launchSafely {
            settings.disableAppLock()
            runCatching { backupManager.scheduleAutoBackup() }
        }
    }

    fun setBiometricEnabled(enabled: Boolean) {
        launchSafely {
            settings.setBiometricEnabled(enabled)
            runCatching { backupManager.scheduleAutoBackup() }
        }
    }

    // --- Authentication & Dual-Account ---
    fun openAddAccount(slotId: Int) {
        val target = slotId.coerceIn(1, 2)
        launchSafely {
            val existing = repo.getAccount(target)
            if (existing != null && existing.connectionStatus == AccountConnectionStatus.AUTH_REQUIRED.name) {
                _authPrefillCredentials.value = accountManager.getStoredCredentials(target)?.let { target to it }
            } else {
                _authPrefillCredentials.value = null
                accountManager.prepareSlotForLogin(target)
            }
            _authTargetSlot.value = target
            _showAuthFlow.value = true
        }
    }

    fun closeAuthFlow() {
        accountManager.cancelPendingLogin(_authTargetSlot.value)
        _authPrefillCredentials.value = null
        _showAuthFlow.value = false
    }

    fun cancelPendingLogin(slotId: Int) {
        accountManager.cancelPendingLogin(slotId)
    }

    fun startLogin(slotId: Int, apiId: Int, apiHash: String, phoneE164: String) {
        val lang = mainState.value.preferences.language.code
        accountManager.startLoginSession(slotId, apiId, apiHash, phoneE164, lang)
    }

    suspend fun submitOtpCode(slotId: Int, code: String): Result<Unit> =
        accountManager.submitAuthCode(slotId, code)

    suspend fun resendOtpCode(slotId: Int): Result<Unit> =
        accountManager.resendAuthCode(slotId)

    suspend fun submitTwoFactorPassword(slotId: Int, password: String): Result<Unit> =
        accountManager.submitTwoFactorPassword(slotId, password)

    fun switchAccount() {
        launchSafely {
            val accounts = mainState.value.accounts
            val current = mainState.value.activeSlot
            val other = accounts.firstOrNull { it.slotId != current } ?: return@launchSafely
            settings.setActiveAccountSlot(other.slotId)
            runCatching { backupManager.scheduleAutoBackup() }
            runCatching {
                repo.addLog(
                    other.slotId,
                    LogEventType.ACCOUNT_SWITCHED,
                    "Switched to Account 0${other.slotId}",
                    other.displayName
                )
            }
            runCatching { accountManager.syncPeersForAccount(other.slotId) }
        }
    }

    fun switchToSlot(slotId: Int) {
        launchSafely {
            settings.setActiveAccountSlot(slotId)
            runCatching { backupManager.scheduleAutoBackup() }
            runCatching { accountManager.syncPeersForAccount(slotId) }
        }
    }

    fun reconnectAccount(slotId: Int) {
        launchSafely {
            val account = repo.getAccount(slotId)
            val flowState = accountManager.authFlowStates.value[slotId]
            if (account?.connectionStatus == AccountConnectionStatus.AUTH_REQUIRED.name ||
                flowState is SessionAuthState.WaitingPhoneNumber
            ) {
                val creds = accountManager.getStoredCredentials(slotId)
                _authPrefillCredentials.value = creds?.let { slotId to it }
                _authTargetSlot.value = slotId
                _showAuthFlow.value = true
                if (creds != null) {
                    val lang = mainState.value.preferences.language.code
                    accountManager.startLoginSession(slotId, creds.apiId, creds.apiHash, creds.phoneE164, lang)
                }
            } else {
                accountManager.reconnectAccount(slotId)
            }
        }
    }

    fun disconnectAccount(slotId: Int) {
        launchSafely {
            accountManager.disconnectAndRemoveAccount(slotId)
            runCatching { engine.syncForegroundServiceLifecycle() }
        }
    }

    fun syncActiveAccountPeers() {
        val slot = mainState.value.activeSlot
        launchSafely {
            _isSyncingPeers.value = true
            try {
                accountManager.syncPeersForAccount(slot)
            } finally {
                _isSyncingPeers.value = false
            }
        }
    }

    // --- Scheduled Messaging Tasks ---
    fun saveScheduledTask(
        editingTaskId: Long?,
        accountSlot: Int,
        name: String,
        targetIds: List<Long>,
        targetNames: List<String>,
        messageText: String,
        scheduleType: ScheduleType,
        scheduledTimestampMs: Long,
        hour: Int,
        minute: Int,
        second: Int,
        weekdays: Set<Int>,
        dayOfMonth: Int,
        intervalSeconds: Int,
        minIntervalSeconds: Int,
        maxIntervalSeconds: Int
    ) {
        launchSafely {
            val existing = runCatching { editingTaskId?.let { repo.getTaskById(it) } }.getOrNull()
            val safeInterval = intervalSeconds.coerceAtLeast(ScheduleCalculator.SAFE_MIN_INTERVAL_SECONDS)
            val safeMin = minIntervalSeconds.coerceAtLeast(ScheduleCalculator.SAFE_MIN_INTERVAL_SECONDS)
            val safeMax = maxIntervalSeconds.coerceAtLeast(safeMin)

            val draft = AutomationTaskEntity(
                id = existing?.id ?: 0L,
                accountSlot = accountSlot,
                name = name.trim().ifBlank { "Task #$accountSlot" },
                taskCategory = TaskCategory.SCHEDULED_MESSAGE.name,
                targetPeerIdsJson = TeleflowRepository.encodeLongList(targetIds),
                targetPeerNamesJson = TeleflowRepository.encodeStringList(targetNames),
                messageText = messageText,
                scheduleType = scheduleType.name,
                scheduledTimestampMs = scheduledTimestampMs,
                timeHour = hour.coerceIn(0, 23),
                timeMinute = minute.coerceIn(0, 59),
                timeSecond = second.coerceIn(0, 59),
                weekdaysCsv = weekdays.sorted().joinToString(","),
                dayOfMonth = dayOfMonth.coerceIn(1, 31),
                intervalSeconds = safeInterval,
                minIntervalSeconds = safeMin,
                maxIntervalSeconds = safeMax,
                status = TaskStatus.ACTIVE.name,
                isEnabled = true,
                lastRunAtMs = existing?.lastRunAtMs ?: 0L,
                lastExecutedSlotKey = existing?.lastExecutedSlotKey ?: "",
                successCount = existing?.successCount ?: 0,
                failureCount = existing?.failureCount ?: 0,
                createdAtMs = existing?.createdAtMs ?: System.currentTimeMillis()
            )
            val nextRun = ScheduleCalculator.computeNextRunAtMs(draft)
            val initialStatus = if (nextRun - System.currentTimeMillis() > 1000L) {
                TaskStatus.WAITING.name
            } else {
                TaskStatus.ACTIVE.name
            }
            val finalEntity = draft.copy(nextRunAtMs = nextRun, status = initialStatus)
            val savedId = repo.insertTask(finalEntity)
            val persisted = finalEntity.copy(id = if (finalEntity.id == 0L) savedId else finalEntity.id)
            _taskSavedSignal.update { it + 1 }

            runCatching {
                repo.addLog(
                    accountSlot,
                    if (existing == null) LogEventType.TASK_CREATED else LogEventType.TASK_UPDATED,
                    if (existing == null) "Created task: ${persisted.name}" else "Updated task: ${persisted.name}",
                    "${scheduleType.name} • ${targetIds.size} target(s)"
                )
            }
            runCatching { notifier.notifyTaskStarted(persisted, mainState.value.preferences) }
            runCatching { engine.startEngine() }
            runCatching { engine.syncForegroundServiceLifecycle() }
            runCatching { engine.wakeUpScheduler() }
            runCatching { ExactAlarmScheduler.scheduleNextDueAlarm(app, repo) }
            runCatching { autoSyncCloudIfEnabled() }
        }
    }

    // --- Inline Keyboard Automation Rules ---
    fun saveInlineRule(
        editingTaskId: Long?,
        accountSlot: Int,
        name: String,
        groupIds: List<Long>,
        groupNames: List<String>,
        keyword: String,
        matchMode: InlineMatchMode = InlineMatchMode.CONTAINS,
        buttonAutomationMode: ButtonAutomationMode = ButtonAutomationMode.MATCH_ANY_BUTTON,
        maxClicks: Int,
        timeoutSeconds: Int = 10,
        pollIntervalSeconds: Int,
        isEnabled: Boolean = true,
        fallbackKeyword: String = "",
        caseSensitive: Boolean = false
    ) {
        launchSafely {
            val existing = runCatching { editingTaskId?.let { repo.getTaskById(it) } }.getOrNull()
            val resolvedPrimaryKeyword = if (buttonAutomationMode == ButtonAutomationMode.CLICK_LAST_BUTTON) {
                keyword.trim()
            } else {
                keyword.trim().ifBlank { "پیشی" }
            }
            val entity = AutomationTaskEntity(
                id = existing?.id ?: 0L,
                accountSlot = accountSlot,
                name = name.trim().ifBlank { "Inline: ${resolvedPrimaryKeyword.ifBlank { "Last Button" }}" },
                taskCategory = TaskCategory.INLINE_KEYBOARD.name,
                targetPeerIdsJson = TeleflowRepository.encodeLongList(groupIds),
                targetPeerNamesJson = TeleflowRepository.encodeStringList(groupNames),
                inlineKeyword = resolvedPrimaryKeyword,
                fallbackKeyword = fallbackKeyword.trim(),
                inlineMatchMode = matchMode.name,
                caseSensitive = caseSensitive,
                buttonAutomationMode = buttonAutomationMode.name,
                inlineStatusStage = existing?.inlineStatusStage ?: InlineActionStage.NONE.name,
                maxClicks = maxClicks.coerceAtLeast(1),
                clicksExecuted = existing?.clicksExecuted ?: 0,
                timeoutSeconds = timeoutSeconds.coerceIn(1, 120),
                pollIntervalSeconds = pollIntervalSeconds.coerceAtLeast(ScheduleCalculator.SAFE_MIN_INTERVAL_SECONDS),
                status = if (isEnabled) TaskStatus.ACTIVE.name else TaskStatus.PAUSED.name,
                isEnabled = isEnabled,
                lastRunAtMs = existing?.lastRunAtMs ?: 0L,
                successCount = existing?.successCount ?: 0,
                failureCount = existing?.failureCount ?: 0,
                createdAtMs = existing?.createdAtMs ?: System.currentTimeMillis()
            )
            val savedId = repo.insertTask(entity)
            val persisted = entity.copy(id = if (entity.id == 0L) savedId else entity.id)
            _taskSavedSignal.update { it + 1 }

            runCatching {
                repo.addLog(
                    accountSlot,
                    if (existing == null) LogEventType.TASK_CREATED else LogEventType.TASK_UPDATED,
                    "Inline rule: ${persisted.name}",
                    "Mode=${buttonAutomationMode.name} • Keyword=\"${persisted.inlineKeyword}\" (${matchMode.name}, cs=$caseSensitive) • ${groupIds.size} group(s) • max ${persisted.maxClicks}x • timeout ${persisted.timeoutSeconds}s"
                )
            }
            if (isEnabled) {
                runCatching { notifier.notifyTaskStarted(persisted, mainState.value.preferences) }
                runCatching { engine.startEngine() }
            } else {
                runCatching { notifier.notifyTaskPaused(persisted, mainState.value.preferences) }
            }
            runCatching { engine.syncForegroundServiceLifecycle() }
            runCatching { ExactAlarmScheduler.scheduleNextDueAlarm(app, repo) }
            runCatching { autoSyncCloudIfEnabled() }
        }
    }

    // --- Visual Block-Based Automation Workflows ---
    fun saveWorkflowWithBlocks(
        editingWorkflowId: Long?,
        accountSlot: Int,
        targetChatId: Long,
        targetChatTitle: String,
        name: String,
        repeatEnabled: Boolean,
        maxCycles: Int,
        cycleDelaySeconds: Int,
        enableImmediately: Boolean,
        blocks: List<AutomationBlockEntity>
    ) {
        launchSafely {
            val now = System.currentTimeMillis()
            val existing = runCatching { editingWorkflowId?.takeIf { it > 0L }?.let { repo.getWorkflowById(it) } }.getOrNull()
            val normalizedBlocks = blocks.mapIndexed { idx, block ->
                block.copy(
                    id = 0L,
                    orderIndex = idx,
                    clicksExecuted = 0,
                    lastExecutedSlotKey = "",
                    stepStatus = WorkflowStepStatus.IDLE.name,
                    lastStepRunAtMs = 0L,
                    lastStepError = "",
                    intervalSeconds = block.intervalSeconds.coerceAtLeast(ScheduleCalculator.SAFE_MIN_INTERVAL_SECONDS),
                    minIntervalSeconds = block.minIntervalSeconds.coerceAtLeast(ScheduleCalculator.SAFE_MIN_INTERVAL_SECONDS),
                    maxIntervalSeconds = block.maxIntervalSeconds.coerceAtLeast(
                        block.minIntervalSeconds.coerceAtLeast(ScheduleCalculator.SAFE_MIN_INTERVAL_SECONDS)
                    ),
                    maxClicks = block.maxClicks.coerceAtLeast(1),
                    timeoutSeconds = block.timeoutSeconds.coerceIn(1, 120),
                    delaySeconds = block.delaySeconds.coerceAtLeast(1)
                )
            }
            val firstEnabled = normalizedBlocks.firstOrNull { it.isEnabled }
            val initialNextRunMs = if (enableImmediately && firstEnabled != null &&
                firstEnabled.blockType == AutomationBlockType.MESSAGE.name
            ) {
                ScheduleCalculator.computeBlockDueAtMs(firstEnabled, now)
            } else {
                0L
            }
            val initialStatus = when {
                !enableImmediately || firstEnabled == null -> TaskStatus.PAUSED.name
                initialNextRunMs > now + 1_000L -> TaskStatus.WAITING.name
                else -> TaskStatus.ACTIVE.name
            }

            val draft = AutomationWorkflowEntity(
                id = existing?.id ?: 0L,
                accountSlot = accountSlot,
                targetChatId = targetChatId,
                targetChatTitle = targetChatTitle.ifBlank { existing?.targetChatTitle.orEmpty() },
                name = name.trim().ifBlank { "Automation • ${targetChatTitle.ifBlank { targetChatId.toString() }}" },
                isEnabled = enableImmediately && firstEnabled != null,
                status = initialStatus,
                currentStepIndex = 0,
                repeatEnabled = repeatEnabled,
                maxCycles = maxCycles.coerceAtLeast(0),
                cyclesCompleted = 0,
                cycleDelaySeconds = cycleDelaySeconds.coerceAtLeast(1),
                waitingUntilMs = 0L,
                lastRunAtMs = existing?.lastRunAtMs ?: 0L,
                nextRunAtMs = initialNextRunMs,
                lastExecutionId = "",
                lastErrorMessage = "",
                createdAtMs = existing?.createdAtMs ?: now
            )

            val savedId = repo.saveWorkflowWithBlocks(draft, normalizedBlocks)
            _taskSavedSignal.update { it + 1 }
            runCatching {
                repo.addLog(
                    accountSlot,
                    if (existing == null) LogEventType.TASK_CREATED else LogEventType.TASK_UPDATED,
                    if (existing == null) "Created workflow: ${draft.name}" else "Updated workflow: ${draft.name}",
                    "${draft.targetChatTitle} • ${normalizedBlocks.size} block(s)"
                )
            }
            if (draft.isEnabled) {
                runCatching { engine.startEngine() }
                runCatching { engine.wakeUpScheduler() }
            }
            runCatching { engine.syncForegroundServiceLifecycle() }
            runCatching { ExactAlarmScheduler.scheduleNextDueAlarm(app, repo) }
            runCatching { autoSyncCloudIfEnabled() }
            android.util.Log.d("TeleflowViewModel", "Saved workflow #$savedId with ${normalizedBlocks.size} block(s)")
        }
    }

    fun duplicateWorkflow(workflowId: Long) {
        launchSafely {
            val copyId = repo.duplicateWorkflow(workflowId)
            if (copyId != null) {
                runCatching {
                    val wf = repo.getWorkflowById(copyId)
                    if (wf != null) {
                        repo.addLog(wf.accountSlot, LogEventType.TASK_CREATED, "Duplicated workflow: ${wf.name}", wf.targetChatTitle)
                    }
                }
            }
        }
    }

    fun toggleWorkflowEnabled(workflow: AutomationWorkflowEntity, enabled: Boolean) {
        launchSafely {
            val now = System.currentTimeMillis()
            val blocks = repo.getBlocksForWorkflow(workflow.id).sortedBy { it.orderIndex }
            val restartingFromCompleted = enabled && (
                workflow.status == TaskStatus.COMPLETED.name ||
                    workflow.currentStepIndex >= blocks.size
                )
            if (restartingFromCompleted) {
                blocks.forEach { block ->
                    repo.updateBlockRuntime(
                        block.copy(
                            clicksExecuted = 0,
                            stepStatus = WorkflowStepStatus.IDLE.name,
                            lastStepError = ""
                        ),
                        triggerBackup = false
                    )
                }
            }
            val updated = if (enabled) {
                val targetIdx = if (restartingFromCompleted) 0 else workflow.currentStepIndex
                val stepBlock = blocks.getOrNull(targetIdx)
                val nextRun = if (stepBlock != null && stepBlock.blockType == AutomationBlockType.MESSAGE.name) {
                    ScheduleCalculator.computeBlockDueAtMs(stepBlock, now)
                } else {
                    0L
                }
                workflow.copy(
                    isEnabled = true,
                    status = if (nextRun > now + 1_000L) TaskStatus.WAITING.name else TaskStatus.ACTIVE.name,
                    currentStepIndex = targetIdx,
                    waitingUntilMs = if (restartingFromCompleted) 0L else workflow.waitingUntilMs,
                    nextRunAtMs = nextRun,
                    lastErrorMessage = ""
                )
            } else {
                workflow.copy(
                    isEnabled = false,
                    status = TaskStatus.PAUSED.name,
                    waitingUntilMs = 0L,
                    nextRunAtMs = 0L
                )
            }
            repo.updateWorkflowRuntime(updated, triggerBackup = true)
            runCatching {
                repo.addLog(
                    workflow.accountSlot,
                    if (enabled) LogEventType.TASK_UPDATED else LogEventType.TASK_PAUSED,
                    if (enabled) "Resumed workflow: ${workflow.name}" else "Paused workflow: ${workflow.name}",
                    workflow.targetChatTitle
                )
            }
            if (enabled) {
                runCatching { engine.startEngine() }
                runCatching { engine.wakeUpScheduler() }
            }
            runCatching { engine.syncForegroundServiceLifecycle() }
            runCatching { ExactAlarmScheduler.scheduleNextDueAlarm(app, repo) }
            runCatching { autoSyncCloudIfEnabled() }
        }
    }

    fun stopWorkflow(workflow: AutomationWorkflowEntity) {
        launchSafely {
            val blocks = repo.getBlocksForWorkflow(workflow.id)
            blocks.forEach { block ->
                repo.updateBlockRuntime(
                    block.copy(
                        clicksExecuted = 0,
                        stepStatus = WorkflowStepStatus.IDLE.name,
                        lastStepError = ""
                    ),
                    triggerBackup = false
                )
            }
            repo.updateWorkflowRuntime(
                workflow.copy(
                    isEnabled = false,
                    status = TaskStatus.PAUSED.name,
                    currentStepIndex = 0,
                    waitingUntilMs = 0L,
                    nextRunAtMs = 0L,
                    lastErrorMessage = ""
                ),
                triggerBackup = true
            )
            runCatching {
                repo.addLog(
                    workflow.accountSlot,
                    LogEventType.TASK_PAUSED,
                    "Stopped workflow: ${workflow.name}",
                    workflow.targetChatTitle
                )
            }
            runCatching { engine.syncForegroundServiceLifecycle() }
            runCatching { engine.wakeUpScheduler() }
            runCatching { ExactAlarmScheduler.scheduleNextDueAlarm(app, repo) }
            runCatching { autoSyncCloudIfEnabled() }
        }
    }

    fun deleteWorkflow(workflow: AutomationWorkflowEntity) {
        launchSafely {
            repo.deleteWorkflowById(workflow.id)
            runCatching {
                repo.addLog(workflow.accountSlot, LogEventType.TASK_PAUSED, "Deleted workflow: ${workflow.name}", workflow.targetChatTitle)
            }
            runCatching { engine.syncForegroundServiceLifecycle() }
            runCatching { engine.wakeUpScheduler() }
            runCatching { ExactAlarmScheduler.scheduleNextDueAlarm(app, repo) }
            runCatching { autoSyncCloudIfEnabled() }
        }
    }

    fun toggleTaskEnabled(task: AutomationTaskEntity, enabled: Boolean) {
        launchSafely {
            val now = System.currentTimeMillis()
            val nextStatus = if (enabled) TaskStatus.ACTIVE.name else TaskStatus.PAUSED.name
            val nextRun = if (enabled && task.taskCategory == TaskCategory.SCHEDULED_MESSAGE.name) {
                ScheduleCalculator.computeNextRunAtMs(task, now)
            } else {
                task.nextRunAtMs
            }
            val updated = task.copy(
                isEnabled = enabled,
                status = nextStatus,
                nextRunAtMs = nextRun
            )
            repo.updateTask(updated)
            runCatching {
                repo.addLog(
                    task.accountSlot,
                    if (enabled) LogEventType.TASK_UPDATED else LogEventType.TASK_PAUSED,
                    if (enabled) "Enabled: ${task.name}" else "Paused: ${task.name}",
                    task.taskCategory
                )
            }
            val prefs = mainState.value.preferences
            if (enabled) {
                runCatching { notifier.notifyTaskStarted(updated, prefs) }
                runCatching { engine.startEngine() }
            } else {
                runCatching { notifier.notifyTaskPaused(updated, prefs) }
            }
            runCatching { engine.syncForegroundServiceLifecycle() }
            runCatching { engine.wakeUpScheduler() }
            runCatching { ExactAlarmScheduler.scheduleNextDueAlarm(app, repo) }
            runCatching { autoSyncCloudIfEnabled() }
        }
    }

    fun deleteTask(task: AutomationTaskEntity) {
        launchSafely {
            repo.deleteTaskById(task.id)
            runCatching {
                repo.addLog(task.accountSlot, LogEventType.TASK_PAUSED, "Deleted: ${task.name}", task.taskCategory)
            }
            runCatching { engine.syncForegroundServiceLifecycle() }
            runCatching { engine.wakeUpScheduler() }
            runCatching { ExactAlarmScheduler.scheduleNextDueAlarm(app, repo) }
            runCatching { autoSyncCloudIfEnabled() }
        }
    }

    fun emergencyStopAllTasks() {
        launchSafely {
            repo.pauseAllTasks()
            runCatching {
                repo.addLog(
                    mainState.value.activeSlot,
                    LogEventType.TASK_PAUSED,
                    "Emergency Stop All",
                    "All active tasks paused"
                )
            }
            runCatching { ExactAlarmScheduler.cancelAlarm(app) }
            runCatching { engine.syncForegroundServiceLifecycle() }
            runCatching { autoSyncCloudIfEnabled() }
        }
    }

    fun approvePendingConfirmation(item: PendingInlineConfirmationEntity) {
        launchSafely {
            engine.approvePendingInlineConfirmation(item)
            runCatching { backupManager.scheduleAutoBackup() }
        }
    }

    fun rejectPendingConfirmation(item: PendingInlineConfirmationEntity) {
        launchSafely {
            engine.rejectPendingInlineConfirmation(item)
            runCatching { backupManager.scheduleAutoBackup() }
        }
    }

    fun syncBackgroundEngineLifecycle() {
        launchSafely {
            engine.syncForegroundServiceLifecycle()
        }
    }

    // --- SQLite Database Backup & Restore ---
    fun refreshDetectedBackup() {
        launchSafely {
            backupManager.refreshDetectedBackupOnStartup()
        }
    }

    fun confirmRestoreDetectedBackup(info: DetectedBackupInfo) {
        launchSafely {
            val strings = stringsFor(mainState.value.preferences.language)
            val result = backupManager.restoreBackup(info)
            result.onSuccess { summary ->
                val updatedLang = AppLanguage.fromCode(info.payload.preferences.languageCode)
                val updatedStrings = stringsFor(updatedLang)
                runCatching { notifier.ensureChannels(updatedLang) }
                val enabledTasks = repo.getAllEnabledTasks()
                val enabledWorkflows = repo.getEnabledWorkflows()
                val hasActiveWork = enabledTasks.isNotEmpty() || enabledWorkflows.isNotEmpty()
                app.setCachedHasEnabledTasks(hasActiveWork)
                if (hasActiveWork) {
                    runCatching { TeleflowWorkScheduler.ensurePeriodicWatchdog(app) }
                    runCatching { ExactAlarmScheduler.scheduleNextDueAlarm(app, repo) }
                    runCatching { engine.syncForegroundServiceLifecycle() }
                }
                runCatching { engine.startEngine() }
                runCatching { accountManager.restoreSavedSessions(updatedLang) }
                _backupFeedback.value = runCatching {
                    String.format(
                        updatedStrings.backupRestoredSuccessFormat,
                        summary.restoredAccounts,
                        summary.restoredTasks
                    )
                }.getOrDefault("Restored ${summary.restoredAccounts} / ${summary.restoredTasks}")
            }.onFailure { err ->
                _backupFeedback.value = err.message ?: strings.backupInvalidJsonError
            }
        }
    }

    fun importBackupFromUri(uri: android.net.Uri) {
        launchSafely {
            val strings = stringsFor(mainState.value.preferences.language)
            val result = backupManager.importBackupFromUri(uri)
            result.onSuccess { summary ->
                val updatedLang = mainState.value.preferences.language
                val updatedStrings = stringsFor(updatedLang)
                runCatching { notifier.ensureChannels(updatedLang) }
                val enabledTasks = repo.getAllEnabledTasks()
                val enabledWorkflows = repo.getEnabledWorkflows()
                val hasActiveWork = enabledTasks.isNotEmpty() || enabledWorkflows.isNotEmpty()
                app.setCachedHasEnabledTasks(hasActiveWork)
                if (hasActiveWork) {
                    runCatching { TeleflowWorkScheduler.ensurePeriodicWatchdog(app) }
                    runCatching { ExactAlarmScheduler.scheduleNextDueAlarm(app, repo) }
                    runCatching { engine.syncForegroundServiceLifecycle() }
                }
                runCatching { engine.startEngine() }
                runCatching { accountManager.restoreSavedSessions(updatedLang) }
                _backupFeedback.value = runCatching {
                    String.format(
                        updatedStrings.backupRestoredSuccessFormat,
                        summary.restoredAccounts,
                        summary.restoredTasks
                    )
                }.getOrDefault("Restored ${summary.restoredAccounts} / ${summary.restoredTasks}")
            }.onFailure { err ->
                _backupFeedback.value = err.message ?: strings.backupInvalidJsonError
            }
        }
    }

    fun confirmStartFreshDatabase() {
        launchSafely {
            backupManager.startFreshReplacingDatabase().onSuccess {
                _backupFeedback.value = "Started fresh with clean database"
            }.onFailure { err ->
                _backupFeedback.value = err.message ?: "Failed to reset database"
            }
        }
    }

    fun setPersistentBackupFolder(treeUri: android.net.Uri) {
        launchSafely {
            backupManager.setBackupTreeUri(treeUri)
            _backupFeedback.value = "Backup folder configured"
        }
    }

    fun exportBackupNow() {
        launchSafely {
            val strings = stringsFor(mainState.value.preferences.language)
            backupManager.exportBackupNow().onSuccess {
                _backupFeedback.value = strings.backupWrittenSuccess
            }.onFailure { err ->
                _backupFeedback.value = err.message ?: "Backup failed"
            }
        }
    }

    fun clearBackupFeedback() {
        _backupFeedback.value = null
    }

    // --- Cloud Power-Off Relay Backend ---
    fun saveCloudBackendConfig(enabled: Boolean, url: String, rawToken: String?) {
        launchSafely {
            settings.setCloudBackendConfig(enabled, url, rawToken)
            _cloudFeedback.value = null
            runCatching { backupManager.scheduleAutoBackup() }
        }
    }

    fun testCloudBackendConnection(url: String, rawTokenInput: String) {
        launchSafely {
            val token = rawTokenInput.ifBlank {
                KeystoreCrypto.decrypt(mainState.value.preferences.encryptedCloudToken)
            }
            val result = cloudClient.testConnection(url, token)
            _cloudFeedback.value = result.fold(
                onSuccess = { health -> "OK (${health.service}, workers: ${health.activeWorkers})" },
                onFailure = { err -> err.message ?: "Connection failed" }
            )
        }
    }

    fun syncTasksToCloudNow() {
        launchSafely {
            val prefs = mainState.value.preferences
            val token = KeystoreCrypto.decrypt(prefs.encryptedCloudToken)
            val accounts = repo.getAllAccounts()
            val tasks = repo.getAllEnabledTasks()
            val result = cloudClient.syncEncryptedTasks(prefs.cloudBackendUrl, token, accounts, tasks)
            val statusMsg = result.fold(
                onSuccess = { resp ->
                    runCatching {
                        repo.addLog(
                            mainState.value.activeSlot,
                            LogEventType.CLOUD_SYNC,
                            "Cloud Relay Synced",
                            resp.message.ifBlank { "Queued ${resp.queuedTasks} task(s)" }
                        )
                    }
                    "Synced ${resp.queuedTasks} task(s)"
                },
                onFailure = { err -> err.message ?: "Sync failed" }
            )
            settings.updateCloudSyncResult(statusMsg)
            _cloudFeedback.value = statusMsg
        }
    }

    private fun autoSyncCloudIfEnabled() {
        val prefs = mainState.value.preferences
        if (prefs.cloudBackendEnabled && prefs.cloudBackendUrl.isNotBlank()) {
            syncTasksToCloudNow()
        }
    }
}
