package com.example.backup

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import com.example.data.AnimationSpeedPreset
import com.example.data.AppPreferences
import com.example.data.SettingsDataStore
import com.example.data.TeleflowRepository
import com.example.data.db.AccountConnectionStatus
import com.example.data.db.AccountEntity
import com.example.data.db.AutomationBlockEntity
import com.example.data.db.AutomationTaskEntity
import com.example.data.db.AutomationWorkflowEntity
import com.example.data.db.CachedPeerEntity
import com.example.data.db.LogEventType
import com.example.data.db.ScheduleType
import com.example.data.db.TaskCategory
import com.example.data.db.TaskStatus
import com.example.data.db.WorkflowStepStatus
import com.example.i18n.AppLanguage
import com.example.scheduler.ScheduleCalculator
import com.example.security.KeystoreCrypto
import com.example.ui.theme.TeleflowThemeVariant
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer

@Serializable
data class BackupPreferencesDto(
    val languageCode: String = AppLanguage.EN.code,
    val themeVariantCode: String = TeleflowThemeVariant.DARK_MIDNIGHT.code,
    val notificationsEnabled: Boolean = true,
    val use24HourTime: Boolean = true,
    val useIsoDateFormat: Boolean = false,
    val hapticFeedbackEnabled: Boolean = true,
    val animationsEnabled: Boolean = true,
    val animationSpeedCode: String = AnimationSpeedPreset.FAST.code,
    val autoRestartOnBoot: Boolean = true,
    val activeAccountSlot: Int = 1,
    val cloudBackendEnabled: Boolean = false,
    val cloudBackendUrl: String = ""
)

@Serializable
data class BackupAccountDto(
    val slotId: Int,
    val telegramUserId: Long = 0L,
    val displayName: String = "",
    val username: String = "",
    val maskedPhone: String = "",
    val apiId: Int = 0,
    val apiHash: String = "",
    val phoneE164: String = "",
    val contactsCount: Int = 0,
    val groupsCount: Int = 0,
    val channelsCount: Int = 0,
    val lastSyncedAt: Long = 0L,
    val createdAt: Long = 0L
)

@Serializable
data class BackupPeerDto(
    val compositeId: String,
    val accountSlot: Int,
    val chatId: Long,
    val userId: Long = 0L,
    val peerType: String,
    val title: String,
    val firstName: String = "",
    val lastName: String = "",
    val username: String = "",
    val memberCount: Int = 0,
    val isReachable: Boolean = true,
    val updatedAt: Long = 0L
)

@Serializable
data class BackupTaskDto(
    val id: Long = 0L,
    val accountSlot: Int,
    val name: String,
    val taskCategory: String,
    val targetPeerIdsJson: String,
    val targetPeerNamesJson: String,
    val messageText: String = "",
    val scheduleType: String = ScheduleType.ONE_TIME.name,
    val scheduledTimestampMs: Long = 0L,
    val timeHour: Int = 9,
    val timeMinute: Int = 0,
    val timeSecond: Int = 0,
    val weekdaysCsv: String = "1",
    val dayOfMonth: Int = 1,
    val intervalSeconds: Int = 60,
    val minIntervalSeconds: Int = 60,
    val maxIntervalSeconds: Int = 65,
    val inlineKeyword: String = "پیشی",
    val fallbackKeyword: String = "",
    val inlineMatchMode: String = "CONTAINS",
    val caseSensitive: Boolean = false,
    val buttonAutomationMode: String = "MATCH_ANY_BUTTON",
    val timeoutSeconds: Int = 10,
    val maxClicks: Int = 1,
    val clicksExecuted: Int = 0,
    val pollIntervalSeconds: Int = 30,
    val status: String = TaskStatus.ACTIVE.name,
    val isEnabled: Boolean = true,
    val nextRunAtMs: Long = 0L,
    val lastRunAtMs: Long = 0L,
    val lastScheduledAtMs: Long = 0L,
    val lastActualExecutedAtMs: Long = 0L,
    val lastDelayMs: Long = 0L,
    val lastExecutedSlotKey: String = "",
    val cloudManaged: Boolean = false,
    val successCount: Int = 0,
    val failureCount: Int = 0,
    val lastErrorMessage: String = "",
    val createdAtMs: Long = 0L
)

@Serializable
data class BackupWorkflowDto(
    val id: Long = 0L,
    val accountSlot: Int,
    val targetChatId: Long,
    val targetChatTitle: String = "",
    val name: String,
    val isEnabled: Boolean = true,
    val status: String = TaskStatus.ACTIVE.name,
    val currentStepIndex: Int = 0,
    val repeatEnabled: Boolean = false,
    val maxCycles: Int = 0,
    val cyclesCompleted: Int = 0,
    val cycleDelaySeconds: Int = 15,
    val waitingUntilMs: Long = 0L,
    val lastRunAtMs: Long = 0L,
    val nextRunAtMs: Long = 0L,
    val lastErrorMessage: String = "",
    val createdAtMs: Long = 0L
)

@Serializable
data class BackupWorkflowBlockDto(
    val id: Long = 0L,
    val workflowId: Long,
    val orderIndex: Int,
    val blockType: String,
    val title: String = "",
    val isEnabled: Boolean = true,
    val messageText: String = "",
    val scheduleType: String = ScheduleType.ONE_TIME.name,
    val scheduledTimestampMs: Long = 0L,
    val timeHour: Int = 9,
    val timeMinute: Int = 0,
    val timeSecond: Int = 0,
    val weekdaysCsv: String = "1",
    val dayOfMonth: Int = 1,
    val intervalSeconds: Int = 60,
    val minIntervalSeconds: Int = 60,
    val maxIntervalSeconds: Int = 65,
    val lastExecutedSlotKey: String = "",
    val buttonAutomationMode: String = "MATCH_ANY_BUTTON",
    val inlineKeyword: String = "",
    val fallbackKeyword: String = "",
    val inlineMatchMode: String = "CONTAINS",
    val caseSensitive: Boolean = false,
    val maxClicks: Int = 1,
    val clicksExecuted: Int = 0,
    val timeoutSeconds: Int = 10,
    val delaySeconds: Int = 5,
    val stepStatus: String = WorkflowStepStatus.IDLE.name,
    val lastStepRunAtMs: Long = 0L,
    val lastStepError: String = ""
)

@Serializable
data class TeleflowBackupPayload(
    val schemaVersion: Int = 1,
    val appId: String = "teleflow",
    val exportedAtMs: Long = 0L,
    val activeSlot: Int = 1,
    val preferences: BackupPreferencesDto = BackupPreferencesDto(),
    val accounts: List<BackupAccountDto> = emptyList(),
    val peers: List<BackupPeerDto> = emptyList(),
    val tasks: List<BackupTaskDto> = emptyList(),
    val workflows: List<BackupWorkflowDto> = emptyList(),
    val workflowBlocks: List<BackupWorkflowBlockDto> = emptyList()
)

data class DetectedBackupInfo(
    val payload: TeleflowBackupPayload,
    val sourceUri: String = "",
    val sourceDisplayPath: String = DeviceJsonBackupManager.DEFAULT_PUBLIC_DISPLAY_PATH,
    val isDatabaseFile: Boolean = false,
    val backupFormatVersion: Int = 1,
    val rotatingCopyCount: Int = 1,
    val restoredSessionBlobs: Map<Int, ByteArray> = emptyMap(),
    val restoredLogs: List<com.example.data.db.ActivityLogEntity> = emptyList(),
    val restoredPinHash: String = "",
    val restoredAppLockEnabled: Boolean = false,
    val restoredLockTypeCode: String = "none",
    val restoredBiometricEnabled: Boolean = false,
    val restoredCloudToken: String = ""
) {
    val accountCount: Int get() = payload.accounts.count { it.telegramUserId != 0L }
    val taskCount: Int get() = payload.tasks.size + payload.workflows.size
    val peerCount: Int get() = payload.peers.size
    val exportedAtMs: Long get() = payload.exportedAtMs
}

data class RestoreSummary(
    val restoredAccounts: Int,
    val restoredTasks: Int,
    val restoredPeers: Int,
    val restoredSessions: Int = 0
)

/**
 * Pure serialization & transformation codec for `.json` backup payloads.
 * Handles AndroidKeyStore portability: decrypts credentials into the backup JSON when exporting
 * (so data survives uninstall/reinstall where AndroidKeyStore keys are wiped), and re-encrypts
 * with the new install's Keystore master key upon restore.
 */
object TeleflowBackupCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    fun buildPayload(
        accounts: List<AccountEntity>,
        peers: List<CachedPeerEntity>,
        tasks: List<AutomationTaskEntity>,
        prefs: AppPreferences,
        nowMs: Long = System.currentTimeMillis(),
        decryptFn: (String) -> String = KeystoreCrypto::decrypt,
        workflows: List<AutomationWorkflowEntity> = emptyList(),
        workflowBlocks: List<AutomationBlockEntity> = emptyList()
    ): TeleflowBackupPayload {
        val accountDtos = accounts.map { acc ->
            val rawApiId = decryptFn(acc.encryptedApiId).toIntOrNull() ?: 0
            val rawApiHash = decryptFn(acc.encryptedApiHash)
            val rawPhone = decryptFn(acc.encryptedPhoneE164)
            BackupAccountDto(
                slotId = acc.slotId,
                telegramUserId = acc.telegramUserId,
                displayName = acc.displayName,
                username = acc.username,
                maskedPhone = acc.maskedPhone,
                apiId = rawApiId,
                apiHash = rawApiHash,
                phoneE164 = rawPhone,
                contactsCount = acc.contactsCount,
                groupsCount = acc.groupsCount,
                channelsCount = acc.channelsCount,
                lastSyncedAt = acc.lastSyncedAt,
                createdAt = acc.createdAt
            )
        }

        val peerDtos = peers.map { p ->
            BackupPeerDto(
                compositeId = p.compositeId,
                accountSlot = p.accountSlot,
                chatId = p.chatId,
                userId = p.userId,
                peerType = p.peerType,
                title = p.title,
                firstName = p.firstName,
                lastName = p.lastName,
                username = p.username,
                memberCount = p.memberCount,
                isReachable = p.isReachable,
                updatedAt = p.updatedAt
            )
        }

        val taskDtos = tasks.map { t ->
            BackupTaskDto(
                id = t.id,
                accountSlot = t.accountSlot,
                name = t.name,
                taskCategory = t.taskCategory,
                targetPeerIdsJson = t.targetPeerIdsJson,
                targetPeerNamesJson = t.targetPeerNamesJson,
                messageText = t.messageText,
                scheduleType = t.scheduleType,
                scheduledTimestampMs = t.scheduledTimestampMs,
                timeHour = t.timeHour,
                timeMinute = t.timeMinute,
                timeSecond = t.timeSecond,
                weekdaysCsv = t.weekdaysCsv,
                dayOfMonth = t.dayOfMonth,
                intervalSeconds = t.intervalSeconds,
                minIntervalSeconds = t.minIntervalSeconds,
                maxIntervalSeconds = t.maxIntervalSeconds,
                inlineKeyword = t.inlineKeyword,
                fallbackKeyword = t.fallbackKeyword,
                inlineMatchMode = t.inlineMatchMode,
                caseSensitive = t.caseSensitive,
                buttonAutomationMode = t.buttonAutomationMode,
                timeoutSeconds = t.timeoutSeconds,
                maxClicks = t.maxClicks,
                clicksExecuted = t.clicksExecuted,
                pollIntervalSeconds = t.pollIntervalSeconds,
                status = t.status,
                isEnabled = t.isEnabled,
                nextRunAtMs = t.nextRunAtMs,
                lastRunAtMs = t.lastRunAtMs,
                lastScheduledAtMs = t.lastScheduledAtMs,
                lastActualExecutedAtMs = t.lastActualExecutedAtMs,
                lastDelayMs = t.lastDelayMs,
                lastExecutedSlotKey = t.lastExecutedSlotKey,
                cloudManaged = t.cloudManaged,
                successCount = t.successCount,
                failureCount = t.failureCount,
                lastErrorMessage = t.lastErrorMessage,
                createdAtMs = t.createdAtMs
            )
        }

        val workflowDtos = workflows.map { w ->
            BackupWorkflowDto(
                id = w.id,
                accountSlot = w.accountSlot,
                targetChatId = w.targetChatId,
                targetChatTitle = w.targetChatTitle,
                name = w.name,
                isEnabled = w.isEnabled,
                status = w.status,
                currentStepIndex = w.currentStepIndex,
                repeatEnabled = w.repeatEnabled,
                maxCycles = w.maxCycles,
                cyclesCompleted = w.cyclesCompleted,
                cycleDelaySeconds = w.cycleDelaySeconds,
                waitingUntilMs = w.waitingUntilMs,
                lastRunAtMs = w.lastRunAtMs,
                nextRunAtMs = w.nextRunAtMs,
                lastErrorMessage = w.lastErrorMessage,
                createdAtMs = w.createdAtMs
            )
        }

        val blockDtos = workflowBlocks.map { b ->
            BackupWorkflowBlockDto(
                id = b.id,
                workflowId = b.workflowId,
                orderIndex = b.orderIndex,
                blockType = b.blockType,
                title = b.title,
                isEnabled = b.isEnabled,
                messageText = b.messageText,
                scheduleType = b.scheduleType,
                scheduledTimestampMs = b.scheduledTimestampMs,
                timeHour = b.timeHour,
                timeMinute = b.timeMinute,
                timeSecond = b.timeSecond,
                weekdaysCsv = b.weekdaysCsv,
                dayOfMonth = b.dayOfMonth,
                intervalSeconds = b.intervalSeconds,
                minIntervalSeconds = b.minIntervalSeconds,
                maxIntervalSeconds = b.maxIntervalSeconds,
                lastExecutedSlotKey = b.lastExecutedSlotKey,
                buttonAutomationMode = b.buttonAutomationMode,
                inlineKeyword = b.inlineKeyword,
                fallbackKeyword = b.fallbackKeyword,
                inlineMatchMode = b.inlineMatchMode,
                caseSensitive = b.caseSensitive,
                maxClicks = b.maxClicks,
                clicksExecuted = b.clicksExecuted,
                timeoutSeconds = b.timeoutSeconds,
                delaySeconds = b.delaySeconds,
                stepStatus = b.stepStatus,
                lastStepRunAtMs = b.lastStepRunAtMs,
                lastStepError = b.lastStepError
            )
        }

        val prefsDto = BackupPreferencesDto(
            languageCode = prefs.language.code,
            themeVariantCode = prefs.themeVariant.code,
            notificationsEnabled = prefs.notificationsEnabled,
            use24HourTime = prefs.use24HourTime,
            useIsoDateFormat = prefs.useIsoDateFormat,
            hapticFeedbackEnabled = prefs.hapticFeedbackEnabled,
            animationsEnabled = prefs.animationsEnabled,
            animationSpeedCode = prefs.animationSpeed.code,
            autoRestartOnBoot = prefs.autoRestartOnBoot,
            activeAccountSlot = prefs.activeAccountSlot,
            cloudBackendEnabled = prefs.cloudBackendEnabled,
            cloudBackendUrl = prefs.cloudBackendUrl
        )

        return TeleflowBackupPayload(
            schemaVersion = 1,
            appId = "teleflow",
            exportedAtMs = nowMs,
            activeSlot = prefs.activeAccountSlot,
            preferences = prefsDto,
            accounts = accountDtos,
            peers = peerDtos,
            tasks = taskDtos,
            workflows = workflowDtos,
            workflowBlocks = blockDtos
        )
    }

    fun encode(payload: TeleflowBackupPayload): String = json.encodeToString(payload)

    fun decodeOrNull(rawJson: String): TeleflowBackupPayload? {
        if (rawJson.isBlank()) return null
        return runCatching {
            val decoded = json.decodeFromString<TeleflowBackupPayload>(rawJson)
            if (decoded.appId != "teleflow" &&
                decoded.accounts.isEmpty() &&
                decoded.tasks.isEmpty() &&
                decoded.workflows.isEmpty()
            ) {
                null
            } else {
                decoded
            }
        }.getOrNull()
    }

    fun materializeAccounts(
        payload: TeleflowBackupPayload,
        hasLocalSessionDir: (slotId: Int) -> Boolean,
        encryptFn: (String) -> String = KeystoreCrypto::encrypt
    ): List<AccountEntity> {
        return payload.accounts
            .filter { it.slotId >= 1 && it.telegramUserId != 0L }
            .map { dto ->
                val encApiId = if (dto.apiId > 0) encryptFn(dto.apiId.toString()) else ""
                val encApiHash = if (dto.apiHash.isNotBlank()) encryptFn(dto.apiHash) else ""
                val encPhone = if (dto.phoneE164.isNotBlank()) encryptFn(dto.phoneE164) else ""
                val status = if (hasLocalSessionDir(dto.slotId)) {
                    AccountConnectionStatus.CONNECTING.name
                } else {
                    AccountConnectionStatus.AUTH_REQUIRED.name
                }
                AccountEntity(
                    slotId = dto.slotId,
                    telegramUserId = dto.telegramUserId,
                    displayName = dto.displayName,
                    username = dto.username,
                    maskedPhone = dto.maskedPhone.ifBlank {
                        if (dto.phoneE164.isNotBlank()) KeystoreCrypto.maskPhoneNumber(dto.phoneE164) else ""
                    },
                    encryptedApiId = encApiId,
                    encryptedApiHash = encApiHash,
                    encryptedPhoneE164 = encPhone,
                    tdlibDirName = "tdlib_slot_${dto.slotId}",
                    avatarLocalPath = null,
                    connectionStatus = status,
                    floodWaitSeconds = 0,
                    contactsCount = dto.contactsCount,
                    groupsCount = dto.groupsCount,
                    channelsCount = dto.channelsCount,
                    lastSyncedAt = dto.lastSyncedAt,
                    createdAt = if (dto.createdAt > 0L) dto.createdAt else System.currentTimeMillis()
                )
            }
    }

    fun materializePeers(payload: TeleflowBackupPayload): List<CachedPeerEntity> {
        return payload.peers.map { p ->
            CachedPeerEntity(
                compositeId = "${p.accountSlot}:${p.chatId}",
                accountSlot = p.accountSlot,
                chatId = p.chatId,
                userId = p.userId,
                peerType = p.peerType,
                title = p.title,
                firstName = p.firstName,
                lastName = p.lastName,
                username = p.username,
                memberCount = p.memberCount,
                isReachable = p.isReachable,
                avatarLocalPath = null,
                avatarFileId = 0,
                updatedAt = if (p.updatedAt > 0L) p.updatedAt else System.currentTimeMillis()
            )
        }
    }

    fun materializeTasks(
        payload: TeleflowBackupPayload,
        nowMs: Long = System.currentTimeMillis()
    ): List<AutomationTaskEntity> {
        return payload.tasks.map { t ->
            val rawEntity = AutomationTaskEntity(
                id = t.id,
                accountSlot = t.accountSlot,
                name = t.name,
                taskCategory = t.taskCategory,
                targetPeerIdsJson = t.targetPeerIdsJson,
                targetPeerNamesJson = t.targetPeerNamesJson,
                messageText = t.messageText,
                scheduleType = t.scheduleType,
                scheduledTimestampMs = t.scheduledTimestampMs,
                timeHour = t.timeHour,
                timeMinute = t.timeMinute,
                timeSecond = t.timeSecond,
                weekdaysCsv = t.weekdaysCsv,
                dayOfMonth = t.dayOfMonth,
                intervalSeconds = t.intervalSeconds,
                minIntervalSeconds = t.minIntervalSeconds,
                maxIntervalSeconds = t.maxIntervalSeconds,
                inlineKeyword = t.inlineKeyword,
                fallbackKeyword = t.fallbackKeyword,
                inlineMatchMode = t.inlineMatchMode,
                caseSensitive = t.caseSensitive,
                buttonAutomationMode = t.buttonAutomationMode,
                timeoutSeconds = t.timeoutSeconds.coerceIn(1, 120),
                inlineStatusStage = "NONE",
                maxClicks = t.maxClicks.coerceAtLeast(1),
                clicksExecuted = t.clicksExecuted.coerceAtLeast(0),
                pollIntervalSeconds = t.pollIntervalSeconds.coerceAtLeast(ScheduleCalculator.SAFE_MIN_INTERVAL_SECONDS),
                status = t.status,
                isEnabled = t.isEnabled,
                nextRunAtMs = t.nextRunAtMs,
                lastRunAtMs = t.lastRunAtMs,
                lastScheduledAtMs = t.lastScheduledAtMs,
                lastActualExecutedAtMs = t.lastActualExecutedAtMs,
                lastDelayMs = t.lastDelayMs,
                lastExecutionId = "",
                lastExecutedSlotKey = t.lastExecutedSlotKey,
                cloudManaged = t.cloudManaged,
                successCount = t.successCount,
                failureCount = t.failureCount,
                lastErrorMessage = t.lastErrorMessage,
                createdAtMs = if (t.createdAtMs > 0L) t.createdAtMs else nowMs
            )

            if (!rawEntity.isEnabled) {
                rawEntity.copy(
                    status = if (rawEntity.status == TaskStatus.COMPLETED.name || rawEntity.status == TaskStatus.FAILED.name) {
                        rawEntity.status
                    } else {
                        TaskStatus.PAUSED.name
                    }
                )
            } else if (rawEntity.taskCategory == TaskCategory.SCHEDULED_MESSAGE.name) {
                if (rawEntity.scheduleType == ScheduleType.ONE_TIME.name && rawEntity.scheduledTimestampMs <= nowMs) {
                    rawEntity.copy(
                        isEnabled = false,
                        status = TaskStatus.COMPLETED.name,
                        nextRunAtMs = 0L
                    )
                } else {
                    val recomputedNext = ScheduleCalculator.recomputeAfterClockOrTimezoneChange(rawEntity, nowMs)
                    val safeStatus = if (recomputedNext - nowMs > 1000L) TaskStatus.WAITING.name else TaskStatus.ACTIVE.name
                    rawEntity.copy(status = safeStatus, nextRunAtMs = recomputedNext)
                }
            } else {
                // Inline automation rule: clear any mid-flight RUNNING lock
                val safeStatus = if (rawEntity.clicksExecuted >= rawEntity.maxClicks) {
                    TaskStatus.COMPLETED.name
                } else {
                    TaskStatus.ACTIVE.name
                }
                rawEntity.copy(
                    status = safeStatus,
                    isEnabled = safeStatus != TaskStatus.COMPLETED.name
                )
            }
        }
    }

    fun materializeWorkflows(
        payload: TeleflowBackupPayload,
        nowMs: Long = System.currentTimeMillis()
    ): List<AutomationWorkflowEntity> {
        return payload.workflows.map { w ->
            val safeStatus = when {
                !w.isEnabled -> if (w.status == TaskStatus.COMPLETED.name || w.status == TaskStatus.FAILED.name) {
                    w.status
                } else {
                    TaskStatus.PAUSED.name
                }
                w.status == TaskStatus.RUNNING.name -> if (w.waitingUntilMs > nowMs) {
                    TaskStatus.WAITING.name
                } else {
                    TaskStatus.ACTIVE.name
                }
                else -> w.status
            }
            AutomationWorkflowEntity(
                id = w.id,
                accountSlot = w.accountSlot,
                targetChatId = w.targetChatId,
                targetChatTitle = w.targetChatTitle,
                name = w.name,
                isEnabled = w.isEnabled && safeStatus != TaskStatus.COMPLETED.name,
                status = safeStatus,
                currentStepIndex = w.currentStepIndex.coerceAtLeast(0),
                repeatEnabled = w.repeatEnabled,
                maxCycles = w.maxCycles.coerceAtLeast(0),
                cyclesCompleted = w.cyclesCompleted.coerceAtLeast(0),
                cycleDelaySeconds = w.cycleDelaySeconds.coerceAtLeast(1),
                waitingUntilMs = w.waitingUntilMs,
                lastRunAtMs = w.lastRunAtMs,
                nextRunAtMs = w.nextRunAtMs,
                lastExecutionId = "",
                lastErrorMessage = w.lastErrorMessage,
                createdAtMs = if (w.createdAtMs > 0L) w.createdAtMs else nowMs
            )
        }
    }

    fun materializeWorkflowBlocks(payload: TeleflowBackupPayload): List<AutomationBlockEntity> {
        return payload.workflowBlocks.map { b ->
            val safeStepStatus = if (b.stepStatus == WorkflowStepStatus.RUNNING.name) {
                WorkflowStepStatus.IDLE.name
            } else {
                b.stepStatus
            }
            AutomationBlockEntity(
                id = b.id,
                workflowId = b.workflowId,
                orderIndex = b.orderIndex.coerceAtLeast(0),
                blockType = b.blockType,
                title = b.title,
                isEnabled = b.isEnabled,
                messageText = b.messageText,
                scheduleType = b.scheduleType,
                scheduledTimestampMs = b.scheduledTimestampMs,
                timeHour = b.timeHour,
                timeMinute = b.timeMinute,
                timeSecond = b.timeSecond,
                weekdaysCsv = b.weekdaysCsv,
                dayOfMonth = b.dayOfMonth,
                intervalSeconds = b.intervalSeconds,
                minIntervalSeconds = b.minIntervalSeconds,
                maxIntervalSeconds = b.maxIntervalSeconds,
                lastExecutedSlotKey = b.lastExecutedSlotKey,
                buttonAutomationMode = b.buttonAutomationMode,
                inlineKeyword = b.inlineKeyword,
                fallbackKeyword = b.fallbackKeyword,
                inlineMatchMode = b.inlineMatchMode,
                caseSensitive = b.caseSensitive,
                maxClicks = b.maxClicks.coerceAtLeast(1),
                clicksExecuted = b.clicksExecuted.coerceAtLeast(0),
                timeoutSeconds = b.timeoutSeconds.coerceIn(1, 120),
                delaySeconds = b.delaySeconds.coerceAtLeast(1),
                stepStatus = safeStepStatus,
                lastStepRunAtMs = b.lastStepRunAtMs,
                lastStepError = b.lastStepError
            )
        }
    }

    fun shouldShowFirstScreenRestorePrompt(
        localAuthenticatedCount: Int,
        detectedBackup: DetectedBackupInfo?,
        promptHandled: Boolean = false
    ): Boolean {
        if (localAuthenticatedCount > 0) return false
        if (promptHandled) return false
        val backup = detectedBackup ?: return false
        return backup.accountCount > 0 || backup.taskCount > 0
    }
}

class DeviceJsonBackupManager(
    private val context: Context,
    private val repository: TeleflowRepository,
    private val settingsDataStore: SettingsDataStore
) {
    private val exceptionHandler = CoroutineExceptionHandler { _, _ -> }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private val ioMutex = Mutex()
    private var debouncedSaveJob: Job? = null

    private val _detectedBackup = MutableStateFlow<DetectedBackupInfo?>(null)
    val detectedBackup: StateFlow<DetectedBackupInfo?> = _detectedBackup.asStateFlow()

    @Volatile
    private var hasHadLocalDataInSession = false

    @Volatile
    private var pendingAllowEmptyOverwrite = false

    @Volatile
    private var hasPendingSave = false

    private val scheduleLock = Any()

    fun scheduleAutoBackup(allowEmptyOverwrite: Boolean = false) {
        synchronized(scheduleLock) {
            if (!allowEmptyOverwrite) {
                hasHadLocalDataInSession = true
            } else {
                pendingAllowEmptyOverwrite = true
            }
            hasPendingSave = true
            debouncedSaveJob?.cancel()
            debouncedSaveJob = scope.launch {
                delay(25L)
                val allowEmpty = synchronized(scheduleLock) {
                    val v = pendingAllowEmptyOverwrite
                    pendingAllowEmptyOverwrite = false
                    hasPendingSave = false
                    v
                }
                withContext(NonCancellable) {
                    exportBackupNow(allowEmptyOverwrite = allowEmpty)
                }
            }
        }
    }

    fun flushAutoBackupAsync() {
        val shouldFlush = synchronized(scheduleLock) {
            debouncedSaveJob?.cancel()
            debouncedSaveJob = null
            val pending = hasPendingSave
            hasPendingSave = false
            pending
        }
        if (!shouldFlush) return
        val allowEmpty = synchronized(scheduleLock) {
            val v = pendingAllowEmptyOverwrite
            pendingAllowEmptyOverwrite = false
            v
        }
        scope.launch(NonCancellable) {
            exportBackupNow(allowEmptyOverwrite = allowEmpty)
        }
    }

    suspend fun flushAutoBackupSync() {
        synchronized(scheduleLock) {
            debouncedSaveJob?.cancel()
            debouncedSaveJob = null
            hasPendingSave = false
        }
        val allowEmpty = synchronized(scheduleLock) {
            val v = pendingAllowEmptyOverwrite
            pendingAllowEmptyOverwrite = false
            v
        }
        withContext(NonCancellable) {
            exportBackupNow(allowEmptyOverwrite = allowEmpty)
        }
    }

    suspend fun exportBackupNow(allowEmptyOverwrite: Boolean = false): Result<String> = withContext(NonCancellable) {
        ioMutex.withLock {
            runCatching {
                val accounts = repository.getAllAccounts()
                val tasks = repository.getAllTasksSnapshot()
                val workflows = repository.getAllWorkflowsSnapshot()
                val workflowBlocks = repository.getAllWorkflowBlocksSnapshot()
                val prefs = settingsDataStore.preferencesFlow.first()
                val peers = accounts.flatMap { repository.getPeersForAccount(it.slotId) }

                val hasData = accounts.any { it.telegramUserId != 0L } || tasks.isNotEmpty() || workflows.isNotEmpty()
                if (!hasData && !allowEmptyOverwrite && !hasHadLocalDataInSession) {
                    return@withLock Result.success(prefs.backupDisplayPath)
                }
                if (hasData) {
                    hasHadLocalDataInSession = true
                }

                val payload = TeleflowBackupCodec.buildPayload(
                    accounts = accounts,
                    peers = peers,
                    tasks = tasks,
                    prefs = prefs,
                    workflows = workflows,
                    workflowBlocks = workflowBlocks
                )
                val jsonText = TeleflowBackupCodec.encode(payload)
                val (targetPath, updatedMediaUri) = writeJsonToDevice(jsonText, prefs)
                if (!updatedMediaUri.isNullOrBlank() && updatedMediaUri != prefs.backupMediaStoreUri) {
                    settingsDataStore.setBackupMediaStoreUri(updatedMediaUri)
                }
                settingsDataStore.updateBackupWriteMetadata(
                    timestampMs = payload.exportedAtMs,
                    displayPath = targetPath
                )
                targetPath
            }
        }
    }

    suspend fun refreshDetectedBackupOnStartup(): DetectedBackupInfo? = ioMutex.withLock {
        val prefs = settingsDataStore.preferencesFlow.first()
        val accounts = repository.getAllAccounts().filter { it.telegramUserId != 0L }
        if (accounts.isNotEmpty()) {
            hasHadLocalDataInSession = true
            _detectedBackup.value = null
            return@withLock null
        }

        val found = findBestExternalBackup(prefs)
        _detectedBackup.value = found
        found
    }

    suspend fun importBackupFromUri(uri: Uri): Result<RestoreSummary> {
        val raw = runCatching { readTextFromUri(context.contentResolver, uri) }.getOrNull()
            ?: return Result.failure(IllegalArgumentException("Unable to read backup file"))
        val payload = TeleflowBackupCodec.decodeOrNull(raw)
            ?: return Result.failure(IllegalArgumentException("Invalid TELEFLOW backup JSON"))
        if (payload.accounts.none { it.telegramUserId != 0L } && payload.tasks.isEmpty() && payload.workflows.isEmpty()) {
            return Result.failure(IllegalArgumentException("Backup file contains no accounts or tasks"))
        }
        val info = DetectedBackupInfo(
            payload = payload,
            sourceUri = uri.toString(),
            sourceDisplayPath = DEFAULT_PUBLIC_DISPLAY_PATH
        )
        return restoreBackup(info).also { res ->
            if (res.isSuccess) {
                exportBackupNow(allowEmptyOverwrite = false)
            }
        }
    }

    suspend fun restoreBackup(info: DetectedBackupInfo): Result<RestoreSummary> = ioMutex.withLock {
        runCatching {
            val now = System.currentTimeMillis()
            val payload = info.payload
            val materializedAccounts = TeleflowBackupCodec.materializeAccounts(
                payload = payload,
                hasLocalSessionDir = { slotId ->
                    val tdDir = File(context.filesDir, "tdlib_slot_$slotId")
                    tdDir.exists() && (tdDir.list()?.isNotEmpty() == true)
                }
            )
            val materializedPeers = TeleflowBackupCodec.materializePeers(payload)
            val materializedTasks = TeleflowBackupCodec.materializeTasks(payload, now)
            val materializedWorkflows = TeleflowBackupCodec.materializeWorkflows(payload, now)
            val materializedBlocks = TeleflowBackupCodec.materializeWorkflowBlocks(payload)

            repository.restoreSnapshot(
                accounts = materializedAccounts,
                peers = materializedPeers,
                tasks = materializedTasks,
                workflows = materializedWorkflows,
                workflowBlocks = materializedBlocks
            )

            // Restore Preferences
            val p = payload.preferences
            settingsDataStore.setLanguage(AppLanguage.fromCode(p.languageCode))
            settingsDataStore.setThemeVariant(TeleflowThemeVariant.fromCode(p.themeVariantCode))
            settingsDataStore.setNotificationsEnabled(p.notificationsEnabled)
            settingsDataStore.setUse24HourTime(p.use24HourTime)
            settingsDataStore.setIsoDateFormat(p.useIsoDateFormat)
            settingsDataStore.setHapticFeedbackEnabled(p.hapticFeedbackEnabled)
            settingsDataStore.setAnimationsEnabled(p.animationsEnabled)
            settingsDataStore.setAnimationSpeed(AnimationSpeedPreset.fromCode(p.animationSpeedCode))
            settingsDataStore.setAutoRestartOnBoot(p.autoRestartOnBoot)
            val preferredSlot = materializedAccounts.firstOrNull { it.slotId == p.activeAccountSlot }?.slotId
                ?: materializedAccounts.firstOrNull()?.slotId
                ?: 1
            settingsDataStore.setActiveAccountSlot(preferredSlot)
            settingsDataStore.setBackupPromptHandled(true)
            settingsDataStore.updateBackupWriteMetadata(
                timestampMs = now,
                displayPath = info.sourceDisplayPath.ifBlank { DEFAULT_PUBLIC_DISPLAY_PATH }
            )

            if (materializedAccounts.isNotEmpty() || materializedTasks.isNotEmpty() || materializedWorkflows.isNotEmpty()) {
                hasHadLocalDataInSession = true
            }
            _detectedBackup.value = null

            repository.addLog(
                accountSlot = preferredSlot,
                eventType = LogEventType.ACCOUNT_CONNECTED,
                title = "Backup restored (.json)",
                detail = "${materializedAccounts.size} account(s) • ${materializedTasks.size} task(s) • ${materializedWorkflows.size} workflow(s)"
            )

            RestoreSummary(
                restoredAccounts = materializedAccounts.size,
                restoredTasks = materializedTasks.size + materializedWorkflows.size,
                restoredPeers = materializedPeers.size
            )
        }
    }

    private fun writeJsonToDevice(jsonText: String, prefs: AppPreferences): Pair<String, String?> {
        val bytes = jsonText.toByteArray(Charsets.UTF_8)
        var resolvedPath = DEFAULT_PUBLIC_DISPLAY_PATH
        var updatedMediaUri: String? = null

        // 1. Write to custom SAF tree if configured
        if (prefs.backupTreeUri.isNotBlank()) {
            val treeUri = runCatching { Uri.parse(prefs.backupTreeUri) }.getOrNull()
            if (treeUri != null && writeToSafTree(treeUri, bytes)) {
                resolvedPath = treeUri.lastPathSegment ?: resolvedPath
            }
        }

        // 2. Write to persistent shared MediaStore location (survives uninstall)
        val publicWritten = writeToPublicSharedStorage(bytes, prefs.backupMediaStoreUri)
        if (publicWritten != null) {
            resolvedPath = publicWritten.second
            updatedMediaUri = publicWritten.first
        }

        // 3. Always maintain fast atomic internal app mirror
        runCatching {
            val internalFile = File(context.filesDir, BACKUP_FILE_NAME)
            val tmpFile = File(context.filesDir, "$BACKUP_FILE_NAME.tmp")
            tmpFile.writeBytes(bytes)
            if (!tmpFile.renameTo(internalFile)) {
                internalFile.writeBytes(bytes)
                tmpFile.delete()
            }
        }

        return resolvedPath to updatedMediaUri
    }

    private fun writeToPublicSharedStorage(bytes: ByteArray, cachedMediaUriStr: String): Pair<String, String>? {
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // Try cached MediaStore URI from this install first so edits update in-place
            if (cachedMediaUriStr.isNotBlank()) {
                val existingUri = runCatching { Uri.parse(cachedMediaUriStr) }.getOrNull()
                if (existingUri != null && writeBytesToUri(resolver, existingUri, bytes, isFreshPending = false)) {
                    return existingUri.toString() to DEFAULT_PUBLIC_DISPLAY_PATH
                }
            }

            // Query existing entry created by this install
            queryOwnedMediaStoreUri(MediaStore.Downloads.EXTERNAL_CONTENT_URI)?.let { uri ->
                if (writeBytesToUri(resolver, uri, bytes, isFreshPending = false)) {
                    return uri.toString() to DEFAULT_PUBLIC_DISPLAY_PATH
                }
            }
            queryOwnedMediaStoreUri(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY))?.let { uri ->
                if (writeBytesToUri(resolver, uri, bytes, isFreshPending = false)) {
                    return uri.toString() to DEFAULT_PUBLIC_DISPLAY_PATH
                }
            }

            // Clean up any stale un-truncatable owned rows before inserting fresh copy (prevents "(1).json" suffixes)
            deleteStaleOwnedBackupEntries(MediaStore.Downloads.EXTERNAL_CONTENT_URI)
            deleteStaleOwnedBackupEntries(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY))

            // Standard visible Scoped Storage locations (avoid dot-prefixed folders rejected by MediaProvider)
            val candidatePaths = listOf(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI to "${Environment.DIRECTORY_DOWNLOADS}/$BACKUP_FOLDER_NAME",
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to "${Environment.DIRECTORY_DOCUMENTS}/$BACKUP_FOLDER_NAME"
            )
            for ((collection, relPath) in candidatePaths) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, BACKUP_FILE_NAME)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val inserted = runCatching { resolver.insert(collection, values) }.getOrNull()
                if (inserted != null) {
                    if (writeBytesToUri(resolver, inserted, bytes, isFreshPending = true)) {
                        runCatching {
                            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                            resolver.update(inserted, done, null, null)
                        }
                        return inserted.toString() to DEFAULT_PUBLIC_DISPLAY_PATH
                    } else {
                        runCatching { resolver.delete(inserted, null, null) }
                    }
                }
            }
            return null
        } else {
            @Suppress("DEPRECATION")
            val docsDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
                BACKUP_FOLDER_NAME
            )
            return runCatching {
                if (!docsDir.exists()) docsDir.mkdirs()
                val file = File(docsDir, BACKUP_FILE_NAME)
                val tmp = File(docsDir, "$BACKUP_FILE_NAME.tmp")
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(file)) {
                    file.writeBytes(bytes)
                    tmp.delete()
                }
                Uri.fromFile(file).toString() to DEFAULT_PUBLIC_DISPLAY_PATH
            }.getOrNull()
        }
    }

    private fun deleteStaleOwnedBackupEntries(collectionUri: Uri) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        runCatching {
            val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ? AND (${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?)"
            val args = arrayOf("teleflow_backup%", "%$BACKUP_FOLDER_NAME%", "%$HIDDEN_BACKUP_FOLDER_NAME%")
            context.contentResolver.delete(collectionUri, selection, args)
        }
    }

    private fun writeBytesToUri(
        resolver: ContentResolver,
        uri: Uri,
        bytes: ByteArray,
        isFreshPending: Boolean = false
    ): Boolean {
        // 1. Explicit ParcelFileDescriptor modes; guard channel.truncate(0) against FUSE empty-file EINVAL
        val pfdModes = if (isFreshPending) listOf("rw", "w", "rwt") else listOf("rwt", "rw")
        for (mode in pfdModes) {
            val ok = runCatching {
                val pfd = resolver.openFileDescriptor(uri, mode) ?: return@runCatching false
                pfd.use { descriptor ->
                    FileOutputStream(descriptor.fileDescriptor).use { fos ->
                        val channel = fos.channel
                        if (!isFreshPending && runCatching { channel.size() }.getOrDefault(0L) > 0L) {
                            channel.truncate(0L)
                        }
                        channel.position(0L)
                        val buffer = ByteBuffer.wrap(bytes)
                        while (buffer.hasRemaining()) {
                            channel.write(buffer)
                        }
                        runCatching { channel.force(true) }
                        fos.flush()
                    }
                }
                true
            }.getOrDefault(false)
            if (ok) return true
        }

        // 2. OutputStream fallback ("wt" for existing files, "w" for fresh pending entries)
        val streamModes = if (isFreshPending) listOf("w", "wt") else listOf("wt")
        for (mode in streamModes) {
            val ok = runCatching {
                val stream = resolver.openOutputStream(uri, mode) ?: return@runCatching false
                stream.use { out ->
                    out.write(bytes)
                    out.flush()
                }
                true
            }.getOrDefault(false)
            if (ok) return true
        }
        return false
    }

    private fun writeToSafTree(treeUri: Uri, bytes: ByteArray): Boolean {
        return runCatching {
            val resolver = context.contentResolver
            val treeId = DocumentsContract.getTreeDocumentId(treeUri)
            val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeId)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeId)

            var existingDocUri: Uri? = null
            resolver.query(
                childrenUri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME
                ),
                null,
                null,
                null
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                    if (name == BACKUP_FILE_NAME && idIdx >= 0) {
                        existingDocUri = DocumentsContract.buildDocumentUriUsingTree(
                            treeUri,
                            cursor.getString(idIdx)
                        )
                        break
                    }
                }
            }

            val targetDocUri = existingDocUri ?: DocumentsContract.createDocument(
                resolver,
                parentDocUri,
                "application/json",
                BACKUP_FILE_NAME
            ) ?: return false

            writeBytesToUri(resolver, targetDocUri, bytes)
        }.getOrDefault(false)
    }

    private fun queryOwnedMediaStoreUri(collectionUri: Uri): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return runCatching {
            val projection = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.RELATIVE_PATH,
                MediaStore.MediaColumns.DATE_MODIFIED
            )
            val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND (${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?)"
            val args = arrayOf(BACKUP_FILE_NAME, "%$HIDDEN_BACKUP_FOLDER_NAME%", "%$BACKUP_FOLDER_NAME%")
            context.contentResolver.query(
                collectionUri,
                projection,
                selection,
                args,
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID))
                    ContentUris.withAppendedId(collectionUri, id)
                } else null
            }
        }.getOrNull()
    }

    private fun findBestExternalBackup(prefs: AppPreferences): DetectedBackupInfo? {
        val candidates = mutableListOf<DetectedBackupInfo>()

        // 1. Check custom SAF tree if present
        if (prefs.backupTreeUri.isNotBlank()) {
            val treeUri = runCatching { Uri.parse(prefs.backupTreeUri) }.getOrNull()
            if (treeUri != null) {
                readFromSafTree(treeUri)?.let { raw ->
                    TeleflowBackupCodec.decodeOrNull(raw)?.let { payload ->
                        candidates.add(DetectedBackupInfo(payload, treeUri.toString(), DEFAULT_PUBLIC_DISPLAY_PATH))
                    }
                }
            }
        }

        // 2. Check internal backup mirror (preserved across uninstall/reinstall by Android Auto Backup)
        runCatching {
            val internalFile = File(context.filesDir, BACKUP_FILE_NAME)
            if (internalFile.exists() && internalFile.canRead()) {
                TeleflowBackupCodec.decodeOrNull(internalFile.readText(Charsets.UTF_8))?.let { payload ->
                    candidates.add(DetectedBackupInfo(payload, Uri.fromFile(internalFile).toString(), DEFAULT_PUBLIC_DISPLAY_PATH))
                }
            }
        }

        // 3. Query MediaStore Files & Downloads across managed backup locations (sorted newest first)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            listOf(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI to DEFAULT_PUBLIC_DISPLAY_PATH,
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to DEFAULT_PUBLIC_DISPLAY_PATH
            ).forEach { (collection, label) ->
                findCandidatesInMediaStore(collection, label).forEach { candidates.add(it) }
            }
        }

        // 4. Direct File check (API <= 29 or accessible external storage)
        @Suppress("DEPRECATION")
        val directFiles = listOf(
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "$HIDDEN_BACKUP_FOLDER_NAME/$BACKUP_FILE_NAME") to DEFAULT_PUBLIC_DISPLAY_PATH,
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "$HIDDEN_BACKUP_FOLDER_NAME/$BACKUP_FILE_NAME") to DEFAULT_PUBLIC_DISPLAY_PATH,
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "$BACKUP_FOLDER_NAME/$BACKUP_FILE_NAME") to DEFAULT_PUBLIC_DISPLAY_PATH,
            File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "$BACKUP_FOLDER_NAME/$BACKUP_FILE_NAME") to DEFAULT_PUBLIC_DISPLAY_PATH
        )
        directFiles.forEach { (file, label) ->
            runCatching {
                if (file.exists() && file.canRead()) {
                    TeleflowBackupCodec.decodeOrNull(file.readText(Charsets.UTF_8))?.let { payload ->
                        candidates.add(DetectedBackupInfo(payload, Uri.fromFile(file).toString(), label))
                    }
                }
            }
        }

        return candidates
            .filter { it.accountCount > 0 || it.taskCount > 0 }
            .maxByOrNull { it.exportedAtMs }
    }

    private fun findCandidatesInMediaStore(collectionUri: Uri, label: String): List<DetectedBackupInfo> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return emptyList()
        val found = mutableListOf<DetectedBackupInfo>()
        runCatching {
            val projection = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.DATE_MODIFIED
            )
            val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ? AND (${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?)"
            val args = arrayOf("teleflow_backup%.json", "%$HIDDEN_BACKUP_FOLDER_NAME%", "%$BACKUP_FOLDER_NAME%", "%TELEFLOW%")
            context.contentResolver.query(
                collectionUri,
                projection,
                selection,
                args,
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val uri = ContentUris.withAppendedId(collectionUri, id)
                    val text = readTextFromUri(context.contentResolver, uri) ?: continue
                    val payload = TeleflowBackupCodec.decodeOrNull(text) ?: continue
                    if (payload.accounts.isNotEmpty() || payload.tasks.isNotEmpty() || payload.workflows.isNotEmpty()) {
                        found.add(DetectedBackupInfo(payload, uri.toString(), label))
                    }
                }
            }
        }
        return found
    }

    private fun readFromSafTree(treeUri: Uri): String? {
        return runCatching {
            val resolver = context.contentResolver
            val treeId = DocumentsContract.getTreeDocumentId(treeUri)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeId)
            resolver.query(
                childrenUri,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME
                ),
                null,
                null,
                null
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
                    if (name == BACKUP_FILE_NAME && idIdx >= 0) {
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, cursor.getString(idIdx))
                        return readTextFromUri(resolver, docUri)
                    }
                }
            }
            null
        }.getOrNull()
    }

    private fun readTextFromUri(resolver: ContentResolver, uri: Uri): String? {
        return runCatching {
            resolver.openInputStream(uri)?.use { input ->
                input.bufferedReader(Charsets.UTF_8).readText()
            }
        }.getOrNull()
    }

    companion object {
        const val HIDDEN_BACKUP_FOLDER_NAME = ".teleflow_vault"
        const val BACKUP_FOLDER_NAME = "TeleflowData"
        const val BACKUP_FILE_NAME = "teleflow_backup.json"
        const val DEFAULT_PUBLIC_DISPLAY_PATH = "App Managed Device Backup"
    }
}
