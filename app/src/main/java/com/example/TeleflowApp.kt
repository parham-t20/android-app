package com.example

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.example.automation.TaskExecutionEngine
import com.example.backup.DeviceJsonBackupManager
import com.example.cloud.CloudBackendClient
import com.example.data.SettingsDataStore
import com.example.data.TeleflowRepository
import com.example.data.db.TeleflowDatabase
import com.example.notifications.TeleflowNotifier
import com.example.scheduler.ExactAlarmScheduler
import com.example.service.NetworkMonitor
import com.example.service.TeleflowForegroundService
import com.example.service.TeleflowWorkScheduler
import com.example.telegram.TelegramAccountManager
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

class TeleflowApp : Application() {

    private val exceptionHandler = CoroutineExceptionHandler { _, _ -> }
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private val startedActivities = AtomicInteger(0)

    val database: TeleflowDatabase by lazy { TeleflowDatabase.getInstance(this) }
    val repository: TeleflowRepository by lazy { TeleflowRepository(database) }
    val settingsDataStore: SettingsDataStore by lazy { SettingsDataStore(this) }
    val notifier: TeleflowNotifier by lazy { TeleflowNotifier(this) }
    val networkMonitor: NetworkMonitor by lazy { NetworkMonitor(this) }
    val cloudBackendClient: CloudBackendClient by lazy { CloudBackendClient() }
    val databaseBackupManager: com.example.backup.DatabaseBackupManager by lazy {
        com.example.backup.DatabaseBackupManager(this, repository, settingsDataStore)
    }
    val accountManager: TelegramAccountManager by lazy {
        TelegramAccountManager(this, repository, settingsDataStore, notifier)
    }
    val taskExecutionEngine: TaskExecutionEngine by lazy {
        TaskExecutionEngine(this, repository, accountManager, settingsDataStore, notifier, networkMonitor)
    }

    fun isAppInForeground(): Boolean = startedActivities.get() > 0

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                startedActivities.incrementAndGet()
            }

            override fun onActivityStopped(activity: Activity) {
                startedActivities.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })

        repository.onDataMutated = { allowEmpty ->
            databaseBackupManager.scheduleAutoBackup(allowEmptyOverwrite = allowEmpty)
        }

        appScope.launch {
            runCatching {
                networkMonitor.onNetworkAvailable = {
                    appScope.launch {
                        accountManager.nudgeAllSessionsWake()
                        taskExecutionEngine.wakeUpScheduler()
                    }
                }
                networkMonitor.start()
                val prefs = settingsDataStore.preferencesFlow.first()
                notifier.ensureChannels(prefs.language)
                repository.recoverStuckRunningTasks()
                repository.recoverStuckRunningWorkflows()

                // Detect external `.db` backup on fresh install (before any accounts exist)
                databaseBackupManager.refreshDetectedBackupOnStartup()

                val enabledTasks = repository.getAllEnabledTasks()
                val enabledWorkflows = repository.getEnabledWorkflows()
                val hasEnabledWork = enabledTasks.isNotEmpty() || enabledWorkflows.isNotEmpty()
                setCachedHasEnabledTasks(hasEnabledWork)
                if (hasEnabledWork) {
                    TeleflowWorkScheduler.ensurePeriodicWatchdog(this@TeleflowApp)
                    ExactAlarmScheduler.scheduleNextDueAlarm(this@TeleflowApp, repository)
                    if (isAppInForeground()) {
                        runCatching { TeleflowForegroundService.start(this@TeleflowApp) }
                    }
                }

                // Start the execution engine immediately so scheduled tasks/alarms run without waiting 12s
                taskExecutionEngine.startEngine()
                accountManager.restoreSavedSessions(prefs.language)
            }
        }
    }

    fun setCachedHasEnabledTasks(enabled: Boolean) {
        runCatching {
            getSharedPreferences(BG_PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_HAS_ENABLED_TASKS, enabled)
                .apply()
        }
    }

    fun hasCachedEnabledTasks(): Boolean {
        return runCatching {
            getSharedPreferences(BG_PREFS_NAME, MODE_PRIVATE)
                .getBoolean(KEY_HAS_ENABLED_TASKS, false)
        }.getOrDefault(false)
    }

    companion object {
        private const val BG_PREFS_NAME = "teleflow_bg_flags"
        private const val KEY_HAS_ENABLED_TASKS = "has_enabled_tasks"
    }
}
