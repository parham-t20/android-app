package com.example.data.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

enum class AccountConnectionStatus {
    CONNECTED,
    CONNECTING,
    DISCONNECTED,
    AUTH_REQUIRED,
    FLOOD_WAIT
}

enum class PeerType {
    CONTACT,
    GROUP,
    CHANNEL
}

enum class TaskCategory {
    SCHEDULED_MESSAGE,
    INLINE_KEYBOARD
}

enum class ScheduleType {
    ONE_TIME,
    DAILY,
    WEEKLY,
    MONTHLY,
    CUSTOM_INTERVAL,
    ALWAYS
}

enum class TaskStatus {
    ACTIVE,
    WAITING,
    RUNNING,
    PAUSED,
    COMPLETED,
    FAILED,
    WAITING_FOR_NETWORK,
    FLOOD_WAIT
}

enum class InlineMatchMode {
    CONTAINS,
    EXACT,
    STARTS_WITH
}

enum class ButtonAutomationMode {
    MATCH_ANY_BUTTON,
    MATCH_REPLY_MESSAGE,
    FALLBACK_BUTTON,
    CLICK_LAST_BUTTON
}

enum class AutomationBlockType {
    MESSAGE,
    BUTTON,
    DELAY
}

enum class WorkflowStepStatus {
    IDLE,
    RUNNING,
    WAITING_DELAY,
    WAITING_TRIGGER,
    COMPLETED,
    FAILED
}

enum class InlineActionStage {
    NONE,
    BUTTON_FOUND,
    BUTTON_VALIDATED,
    ACTION_PENDING,
    ACTION_COMPLETED,
    BUTTON_NOT_FOUND,
    ACTION_TIMEOUT,
    NETWORK_ERROR,
    ACTION_FAILED
}

enum class LogEventType {
    ACCOUNT_CONNECTED,
    ACCOUNT_DISCONNECTED,
    ACCOUNT_SWITCHED,
    TASK_CREATED,
    TASK_UPDATED,
    TASK_EXECUTED,
    TASK_PAUSED,
    TASK_FAILED,
    INLINE_MATCHED,
    INLINE_CONFIRM_REQUIRED,
    TELEGRAM_ERROR,
    CLOUD_SYNC
}

@Entity(tableName = "accounts")
data class AccountEntity(
    @PrimaryKey val slotId: Int, // 1 or 2
    val telegramUserId: Long = 0L,
    val displayName: String = "",
    val username: String = "",
    val maskedPhone: String = "",
    val encryptedApiId: String = "",
    val encryptedApiHash: String = "",
    val encryptedPhoneE164: String = "",
    val tdlibDirName: String = "",
    val avatarLocalPath: String? = null,
    val connectionStatus: String = AccountConnectionStatus.DISCONNECTED.name,
    val floodWaitSeconds: Int = 0,
    val contactsCount: Int = 0,
    val groupsCount: Int = 0,
    val channelsCount: Int = 0,
    val lastSyncedAt: Long = 0L,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "cached_peers",
    indices = [Index(value = ["accountSlot", "peerType"])]
)
data class CachedPeerEntity(
    @PrimaryKey val compositeId: String, // "$accountSlot:$chatId"
    val accountSlot: Int,
    val chatId: Long,
    val userId: Long = 0L,
    val peerType: String, // PeerType.name
    val title: String,
    val firstName: String = "",
    val lastName: String = "",
    val username: String = "",
    val memberCount: Int = 0,
    val isReachable: Boolean = true,
    val avatarLocalPath: String? = null,
    val avatarFileId: Int = 0,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "automation_tasks",
    indices = [Index(value = ["accountSlot", "status"]), Index(value = ["nextRunAtMs"])]
)
data class AutomationTaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val accountSlot: Int,
    val name: String,
    val taskCategory: String, // TaskCategory.name
    val targetPeerIdsJson: String, // JSON array of chatIds
    val targetPeerNamesJson: String, // JSON array of display names
    val messageText: String = "",
    val scheduleType: String = ScheduleType.ONE_TIME.name,
    val scheduledTimestampMs: Long = 0L,
    val timeHour: Int = 9,
    val timeMinute: Int = 0,
    val timeSecond: Int = 0,
    val weekdaysCsv: String = "1", // ISO day of week 1=Mon..7=Sun
    val dayOfMonth: Int = 1,
    val intervalSeconds: Int = 60,
    val minIntervalSeconds: Int = 60,
    val maxIntervalSeconds: Int = 65,
    val inlineKeyword: String = "پیشی",
    val fallbackKeyword: String = "",
    val inlineMatchMode: String = InlineMatchMode.CONTAINS.name,
    val caseSensitive: Boolean = false,
    val buttonAutomationMode: String = ButtonAutomationMode.MATCH_ANY_BUTTON.name,
    val timeoutSeconds: Int = 10,
    val inlineStatusStage: String = InlineActionStage.NONE.name,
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
    val lastExecutionId: String = "",
    val lastExecutedSlotKey: String = "",
    val cloudManaged: Boolean = false,
    val successCount: Int = 0,
    val failureCount: Int = 0,
    val lastErrorMessage: String = "",
    val createdAtMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "activity_logs",
    indices = [Index(value = ["accountSlot", "timestampMs"])]
)
data class ActivityLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val accountSlot: Int,
    val eventType: String, // LogEventType.name
    val title: String,
    val detail: String,
    val timestampMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "pending_inline_confirmations")
data class PendingInlineConfirmationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val taskId: Long,
    val accountSlot: Int,
    val chatId: Long,
    val chatTitle: String,
    val messageId: Long,
    val buttonText: String,
    val callbackDataBase64: String = "",
    val url: String = "",
    val reason: String = "",
    val detectedAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "app_settings")
data class AppSettingsEntity(
    @PrimaryKey val id: Int = 1,
    val languageCode: String = "en",
    val themeVariantCode: String = "dark_midnight",
    val notificationsEnabled: Boolean = true,
    val use24HourTime: Boolean = true,
    val useIsoDateFormat: Boolean = false,
    val hapticFeedbackEnabled: Boolean = true,
    val animationsEnabled: Boolean = true,
    val animationSpeedCode: String = "fast",
    val autoRestartOnBoot: Boolean = true,
    val appLockEnabled: Boolean = false,
    val lockTypeCode: String = "none",
    val biometricEnabled: Boolean = false,
    val pinHash: String = "",
    val activeAccountSlot: Int = 1,
    val cloudBackendEnabled: Boolean = false,
    val cloudBackendUrl: String = "",
    val encryptedCloudToken: String = "",
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "automation_workflows",
    indices = [
        Index(value = ["accountSlot", "targetChatId"]),
        Index(value = ["status"])
    ]
)
data class AutomationWorkflowEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val accountSlot: Int,
    val targetChatId: Long,
    val targetChatTitle: String = "",
    val name: String,
    val isEnabled: Boolean = true,
    val status: String = TaskStatus.ACTIVE.name,
    val currentStepIndex: Int = 0,
    val repeatEnabled: Boolean = false,
    val maxCycles: Int = 0, // 0 = unlimited safe cycles
    val cyclesCompleted: Int = 0,
    val cycleDelaySeconds: Int = 15,
    val waitingUntilMs: Long = 0L,
    val lastRunAtMs: Long = 0L,
    val nextRunAtMs: Long = 0L,
    val lastExecutionId: String = "",
    val lastErrorMessage: String = "",
    val createdAtMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "automation_blocks",
    foreignKeys = [
        ForeignKey(
            entity = AutomationWorkflowEntity::class,
            parentColumns = ["id"],
            childColumns = ["workflowId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["workflowId", "orderIndex"])]
)
data class AutomationBlockEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val workflowId: Long,
    val orderIndex: Int,
    val blockType: String, // AutomationBlockType.name
    val title: String = "",
    val isEnabled: Boolean = true,
    // Message block settings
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
    // Button block settings
    val buttonAutomationMode: String = ButtonAutomationMode.MATCH_ANY_BUTTON.name,
    val inlineKeyword: String = "",
    val fallbackKeyword: String = "",
    val inlineMatchMode: String = InlineMatchMode.CONTAINS.name,
    val caseSensitive: Boolean = false,
    val maxClicks: Int = 1,
    val clicksExecuted: Int = 0,
    val timeoutSeconds: Int = 10,
    // Delay block settings
    val delaySeconds: Int = 5,
    // Runtime tracking
    val stepStatus: String = WorkflowStepStatus.IDLE.name,
    val lastStepRunAtMs: Long = 0L,
    val lastStepError: String = ""
)

