package com.example.service

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.example.TeleflowApp
import com.example.data.db.AccountConnectionStatus
import com.example.data.db.TaskStatus
import com.example.i18n.AppLanguage
import com.example.i18n.stringsFor
import com.example.notifications.TeleflowNotifier
import com.example.scheduler.ExactAlarmScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class TeleflowForegroundService : Service() {

    private val exceptionHandler = CoroutineExceptionHandler { _, _ -> }
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private var monitorJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val app = application as? TeleflowApp ?: return
        runCatching { app.networkMonitor.start() }
        runCatching { app.taskExecutionEngine.startEngine() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as? TeleflowApp
        val fallbackNotifier = TeleflowNotifier(applicationContext)

        // Always enter foreground IMMEDIATELY using guaranteed notification before handling ACTION_STOP
        // or launching coroutines, eliminating ForegroundServiceDidNotStartInTimeException when intents coalesce.
        val initialNotif = runCatching {
            app?.notifier?.buildForegroundNotification(
                activeAccountsCount = 0,
                activeTasksCount = 0,
                statusLabel = stringsFor(AppLanguage.EN).statusConnecting,
                language = AppLanguage.EN
            )
        }.getOrNull() ?: fallbackNotifier.buildFallbackForegroundNotification()

        val foregroundStarted = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    TeleflowNotifier.FOREGROUND_NOTIFICATION_ID,
                    initialNotif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(TeleflowNotifier.FOREGROUND_NOTIFICATION_ID, initialNotif)
            }
            true
        } catch (_: Throwable) {
            // Retry without explicit type if platform/ROM throws on typed FGS transition
            runCatching {
                startForeground(
                    TeleflowNotifier.FOREGROUND_NOTIFICATION_ID,
                    fallbackNotifier.buildFallbackForegroundNotification()
                )
                true
            }.getOrDefault(false)
        }

        if (app == null || !foregroundStarted) {
            markServiceStoppedState()
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            runCatching { stopSelf(startId) }
            return START_NOT_STICKY
        }

        if (intent?.action == ACTION_STOP) {
            monitorJob?.cancel()
            markServiceStoppedState()
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            runCatching { stopSelf(startId) }
            return START_NOT_STICKY
        }

        markServiceRunningState()
        runCatching { app.networkMonitor.start() }
        runCatching { app.taskExecutionEngine.startEngine() }
        serviceScope.launch {
            runCatching { TeleflowWorkScheduler.ensurePeriodicWatchdog(applicationContext) }
        }

        if (intent?.action == ACTION_TRIGGER_DUE) {
            serviceScope.launch {
                runCatching {
                    val online = app.networkMonitor.awaitOnlineBriefly(2_500L)
                    val prefs = runCatching { app.settingsDataStore.preferencesFlow.first() }.getOrNull()
                    if (online && prefs != null) {
                        app.accountManager.nudgeAllSessionsWake()
                        app.accountManager.restoreSavedSessions(prefs.language)
                    }
                    app.taskExecutionEngine.startEngine()
                    app.taskExecutionEngine.evaluateDueTasksAndAwait()
                    app.taskExecutionEngine.runInlineFallbackPollIfDue()
                }
            }
        }

        monitorJob?.cancel()
        monitorJob = serviceScope.launch {
            try {
                combine(
                    app.repository.allTasksFlow,
                    app.repository.allWorkflowsFlow,
                    app.repository.accountsFlow,
                    app.settingsDataStore.preferencesFlow,
                    app.networkMonitor.isOnline
                ) { tasks, workflows, accounts, prefs, isOnline ->
                    val enabledTasks = tasks.filter { it.isEnabled }
                    val enabledWorkflows = workflows.filter { it.isEnabled }
                    val activeTasksCount = enabledTasks.size + enabledWorkflows.size
                    val activeSlots = (enabledTasks.map { it.accountSlot } + enabledWorkflows.map { it.accountSlot }).toSet()
                    val activeAccounts = accounts.filter { it.telegramUserId != 0L }
                    val activeAccountsCount = activeAccounts.size
                    val targetAccounts = activeAccounts.filter { activeSlots.isEmpty() || it.slotId in activeSlots }
                    val strings = stringsFor(prefs.language)

                    val statusStr = when {
                        !isOnline -> strings.taskStatusWaitingForNetwork
                        enabledTasks.any { it.status == TaskStatus.RUNNING.name } ||
                            enabledWorkflows.any { it.status == TaskStatus.RUNNING.name } -> strings.taskStatusRunning
                        targetAccounts.any { it.connectionStatus == AccountConnectionStatus.AUTH_REQUIRED.name } ->
                            strings.statusAuthRequired
                        targetAccounts.any { it.connectionStatus == AccountConnectionStatus.FLOOD_WAIT.name } -> {
                            val fw = targetAccounts.firstOrNull {
                                it.connectionStatus == AccountConnectionStatus.FLOOD_WAIT.name
                            }?.floodWaitSeconds ?: 0
                            runCatching { String.format(strings.statusFloodWaitFormat, fw) }
                                .getOrDefault("FloodWait ${fw}s")
                        }
                        targetAccounts.any { it.connectionStatus == AccountConnectionStatus.CONNECTING.name } ->
                            strings.statusConnecting
                        targetAccounts.isNotEmpty() &&
                            targetAccounts.all { it.connectionStatus == AccountConnectionStatus.CONNECTED.name } ->
                            strings.serviceRunning
                        else -> strings.serviceStatusEngineIdle
                    }
                    ServiceNotificationSnapshot(
                        activeAccountsCount = activeAccountsCount,
                        activeTasksCount = activeTasksCount,
                        statusLabel = statusStr,
                        language = prefs.language
                    )
                }.collect { snap ->
                    if (snap.activeTasksCount == 0) {
                        // Double-check DB directly so stale/initial Flow emissions never stop a newly-saved task or workflow
                        val dbEnabledCount = runCatching {
                            app.repository.getAllEnabledTasks().size + app.repository.getEnabledWorkflows().size
                        }.getOrDefault(0)
                        if (dbEnabledCount == 0) {
                            app.setCachedHasEnabledTasks(false)
                            runCatching { ExactAlarmScheduler.cancelAlarm(this@TeleflowForegroundService) }
                            markServiceStoppedState()
                            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                            runCatching { stopSelf() }
                            return@collect
                        }
                        app.setCachedHasEnabledTasks(true)
                        return@collect
                    }

                    app.setCachedHasEnabledTasks(true)
                    runCatching {
                        val notif = app.notifier.buildForegroundNotification(
                            activeAccountsCount = snap.activeAccountsCount,
                            activeTasksCount = snap.activeTasksCount,
                            statusLabel = snap.statusLabel,
                            language = snap.language
                        )
                        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                        nm?.notify(TeleflowNotifier.FOREGROUND_NOTIFICATION_ID, notif)
                    }
                    runCatching {
                        ExactAlarmScheduler.scheduleNextDueAlarm(this@TeleflowForegroundService, app.repository)
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Prevent background monitor crashes from killing the app process
            }
        }

        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // When user swipes TELEFLOW from Recents, flush any pending JSON backup and synchronously arm
        // watchdog, recovery worker, and alarms without clobbering the user's scheduled task alarm slot.
        val app = application as? TeleflowApp
        if (app != null) {
            runCatching { app.databaseBackupManager.flushAutoBackupAsync() }
            if (app.hasCachedEnabledTasks()) {
                runCatching { TeleflowWorkScheduler.ensurePeriodicWatchdog(applicationContext) }
                runCatching { TeleflowWorkScheduler.enqueueImmediateRecovery(applicationContext) }
                runCatching { ExactAlarmScheduler.scheduleRecoveryCheckAt(applicationContext, System.currentTimeMillis() + 2_500L) }
            }
            serviceScope.launch {
                runCatching {
                    val hasEnabled = app.repository.getAllEnabledTasks().isNotEmpty() ||
                        app.repository.getEnabledWorkflows().isNotEmpty()
                    app.setCachedHasEnabledTasks(hasEnabled)
                    if (hasEnabled) {
                        TeleflowWorkScheduler.ensurePeriodicWatchdog(applicationContext)
                        TeleflowWorkScheduler.enqueueImmediateRecovery(applicationContext)
                        ExactAlarmScheduler.scheduleNextDueAlarm(applicationContext, app.repository)
                        ExactAlarmScheduler.scheduleRecoveryCheckAt(applicationContext, System.currentTimeMillis() + 2_500L)
                    }
                }
            }
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onTimeout(startId: Int) {
        handleServiceTimeout(startId)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        handleServiceTimeout(startId)
    }

    private fun handleServiceTimeout(startId: Int) {
        val app = application as? TeleflowApp
        if (app != null) {
            if (app.hasCachedEnabledTasks()) {
                runCatching { TeleflowWorkScheduler.ensurePeriodicWatchdog(applicationContext) }
                runCatching { TeleflowWorkScheduler.enqueueImmediateRecovery(applicationContext) }
                runCatching { ExactAlarmScheduler.scheduleRecoveryCheckAt(applicationContext, System.currentTimeMillis() + 2_500L) }
            }
            serviceScope.launch {
                runCatching {
                    val hasEnabled = app.repository.getAllEnabledTasks().isNotEmpty() ||
                        app.repository.getEnabledWorkflows().isNotEmpty()
                    app.setCachedHasEnabledTasks(hasEnabled)
                    if (hasEnabled) {
                        TeleflowWorkScheduler.ensurePeriodicWatchdog(applicationContext)
                        TeleflowWorkScheduler.enqueueImmediateRecovery(applicationContext)
                        ExactAlarmScheduler.scheduleNextDueAlarm(applicationContext, app.repository)
                    }
                }
            }
        }
        markServiceStoppedState()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        runCatching { stopSelf(startId) }
    }

    override fun onDestroy() {
        markServiceStoppedState()
        monitorJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    private data class ServiceNotificationSnapshot(
        val activeAccountsCount: Int,
        val activeTasksCount: Int,
        val statusLabel: String,
        val language: AppLanguage
    )

    companion object {
        const val ACTION_START = "com.example.teleflow.action.START_SERVICE"
        const val ACTION_STOP = "com.example.teleflow.action.STOP_SERVICE"
        const val ACTION_TRIGGER_DUE = "com.example.teleflow.action.TRIGGER_DUE"

        private const val START_DEDUP_WINDOW_MS = 1_500L
        private val stateLock = Any()

        @Volatile
        private var pendingStartAtMs: Long = 0L

        private val _isForegroundRunning = MutableStateFlow(false)
        val isForegroundRunning: StateFlow<Boolean> = _isForegroundRunning.asStateFlow()

        private fun markServiceRunningState() {
            synchronized(stateLock) {
                pendingStartAtMs = 0L
                _isForegroundRunning.value = true
            }
        }

        private fun markServiceStoppedState() {
            synchronized(stateLock) {
                pendingStartAtMs = 0L
                _isForegroundRunning.value = false
            }
        }

        fun start(context: Context) {
            val now = System.currentTimeMillis()
            synchronized(stateLock) {
                if (_isForegroundRunning.value) return
                if (pendingStartAtMs > 0L && (now - pendingStartAtMs) < START_DEDUP_WINDOW_MS) {
                    return
                }
                pendingStartAtMs = now
            }
            val intent = Intent(context, TeleflowForegroundService::class.java).apply {
                action = ACTION_START
            }
            val launched = runCatching {
                ContextCompat.startForegroundService(context, intent)
                true
            }.getOrElse {
                // Fallback if OS temporarily restricts background FGS start
                runCatching {
                    context.startService(intent)
                    true
                }.getOrDefault(false)
            }
            if (!launched) {
                synchronized(stateLock) { pendingStartAtMs = 0L }
            }
        }

        fun triggerDueNow(context: Context) {
            val intent = Intent(context, TeleflowForegroundService::class.java).apply {
                action = ACTION_TRIGGER_DUE
            }
            runCatching {
                synchronized(stateLock) { pendingStartAtMs = System.currentTimeMillis() }
                ContextCompat.startForegroundService(context, intent)
            }.onFailure {
                synchronized(stateLock) { pendingStartAtMs = 0L }
            }
        }

        fun stop(context: Context) {
            val shouldStop = synchronized(stateLock) {
                val activeOrPending = _isForegroundRunning.value || pendingStartAtMs > 0L
                pendingStartAtMs = 0L
                _isForegroundRunning.value = false
                activeOrPending
            }
            if (!shouldStop) return
            // Dispatch ACTION_STOP rather than external stopService() so any in-flight startForegroundService
            // intent reaches onStartCommand -> startForeground() -> stopSelf() without FGS timing crash.
            val intent = Intent(context, TeleflowForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.onFailure {
                runCatching { context.stopService(Intent(context, TeleflowForegroundService::class.java)) }
            }
        }
    }
}
