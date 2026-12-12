package com.example.telegram

import com.example.data.db.AccountConnectionStatus

enum class OtpDeliveryType {
    TELEGRAM_MESSAGE,
    SMS,
    CALL,
    FLASH_CALL,
    MISSED_CALL,
    FRAGMENT,
    UNKNOWN
}

data class OtpChallengeInfo(
    val codeLength: Int, // 0 means variable/pattern-based (e.g. FlashCall)
    val deliveryType: OtpDeliveryType,
    val resendTimeoutSeconds: Int,
    val pattern: String = ""
)

sealed interface SessionAuthState {
    data object Idle : SessionAuthState
    data object Initializing : SessionAuthState
    data object WaitingPhoneNumber : SessionAuthState
    data class WaitingCode(val challenge: OtpChallengeInfo) : SessionAuthState
    data class WaitingPassword(val hint: String) : SessionAuthState
    data class Ready(
        val userId: Long,
        val displayName: String,
        val username: String,
        val phoneNumber: String,
        val avatarLocalPath: String?
    ) : SessionAuthState
    data class Error(val message: String, val floodWaitSeconds: Int = 0) : SessionAuthState
    data object Closed : SessionAuthState
}

data class InlineButtonInfo(
    val text: String,
    val callbackData: ByteArray? = null,
    val url: String? = null,
    val isSensitive: Boolean = false,
    val sensitiveReason: String = ""
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is InlineButtonInfo) return false
        return text == other.text &&
            callbackData.contentEquals(other.callbackData) &&
            url == other.url &&
            isSensitive == other.isSensitive
    }

    override fun hashCode(): Int {
        var result = text.hashCode()
        result = 31 * result + (callbackData?.contentHashCode() ?: 0)
        result = 31 * result + (url?.hashCode() ?: 0)
        result = 31 * result + isSensitive.hashCode()
        return result
    }
}

data class IncomingInlineMessageEvent(
    val accountSlot: Int,
    val chatId: Long,
    val chatTitle: String,
    val messageId: Long,
    val messageText: String = "",
    val replyToChatId: Long = 0L,
    val replyToMessageId: Long = 0L,
    val isReplyToLatestOwnMessage: Boolean = false,
    val buttons: List<InlineButtonInfo>,
    val receivedAtMs: Long = System.currentTimeMillis(),
    val referenceOwnMessageId: Long = 0L,
    val isReferenceDeleted: Boolean = false,
    val replyHeaderMissingOrIncomplete: Boolean = false,
    val updateKind: String = "NEW_MESSAGE"
)

data class OwnReferenceState(
    val confirmedMessageId: Long = 0L,
    val pendingLocalIds: Set<Long> = emptySet(),
    val deletedConfirmedIds: Set<Long> = emptySet()
)

class OwnReferenceTracker {
    private val byChat = java.util.concurrent.ConcurrentHashMap<Long, OwnReferenceState>()

    fun stateFor(chatId: Long): OwnReferenceState = byChat[chatId] ?: OwnReferenceState()

    fun confirmedIdFor(chatId: Long): Long = byChat[chatId]?.confirmedMessageId ?: 0L

    fun isDeletedReference(chatId: Long, messageId: Long): Boolean {
        if (messageId <= 0L) return false
        return messageId in (byChat[chatId]?.deletedConfirmedIds ?: emptySet())
    }

    fun onMessageObserved(
        chatId: Long,
        messageId: Long,
        isOwn: Boolean,
        isPending: Boolean,
        isFailed: Boolean
    ) {
        if (!isOwn || messageId <= 0L) return
        byChat.compute(chatId) { _, current ->
            val state = current ?: OwnReferenceState()
            when {
                isFailed -> state.copy(pendingLocalIds = state.pendingLocalIds - messageId)
                isPending -> state.copy(pendingLocalIds = state.pendingLocalIds + messageId)
                else -> {
                    val nextConfirmed = maxOf(state.confirmedMessageId, messageId)
                    state.copy(
                        confirmedMessageId = nextConfirmed,
                        pendingLocalIds = state.pendingLocalIds - messageId,
                        deletedConfirmedIds = state.deletedConfirmedIds - messageId
                    )
                }
            }
        }
    }

    fun onSendSucceeded(chatId: Long, oldLocalMessageId: Long, serverMessageId: Long) {
        if (serverMessageId <= 0L) return
        byChat.compute(chatId) { _, current ->
            val state = current ?: OwnReferenceState()
            val cleanedPending = state.pendingLocalIds - oldLocalMessageId - serverMessageId
            // If confirmedMessageId somehow held the temp ID, replace it unconditionally even if serverMessageId < oldLocalMessageId
            val baseConfirmed = if (state.confirmedMessageId == oldLocalMessageId) 0L else state.confirmedMessageId
            state.copy(
                confirmedMessageId = maxOf(baseConfirmed, serverMessageId),
                pendingLocalIds = cleanedPending,
                deletedConfirmedIds = state.deletedConfirmedIds - serverMessageId
            )
        }
    }

    fun onSendFailed(chatId: Long, oldLocalMessageId: Long) {
        if (oldLocalMessageId <= 0L) return
        byChat.compute(chatId) { _, current ->
            val state = current ?: return@compute null
            state.copy(pendingLocalIds = state.pendingLocalIds - oldLocalMessageId)
        }
    }

    fun onMessagesDeleted(
        chatId: Long,
        messageIds: LongArray,
        isPermanent: Boolean,
        fromCache: Boolean
    ) {
        if (messageIds.isEmpty()) return
        if (fromCache && !isPermanent) return
        val deletedSet = messageIds.filter { it > 0L }.toSet()
        if (deletedSet.isEmpty()) return
        byChat.compute(chatId) { _, current ->
            val state = current ?: OwnReferenceState()
            val nextDeleted = (state.deletedConfirmedIds + deletedSet).toList().takeLast(32).toSet()
            val nextConfirmed = if (state.confirmedMessageId in deletedSet) 0L else state.confirmedMessageId
            state.copy(
                confirmedMessageId = nextConfirmed,
                pendingLocalIds = state.pendingLocalIds - deletedSet,
                deletedConfirmedIds = nextDeleted
            )
        }
    }
}

sealed class TelegramApiException(override val message: String) : Exception(message) {
    data class FloodWait(val seconds: Int, override val message: String) : TelegramApiException(message)
    data class ApiError(val code: Int, override val message: String) : TelegramApiException(message)
    data class NetworkError(override val message: String) : TelegramApiException(message)
    data class InvalidButtonError(override val message: String) : TelegramApiException(message)
}

fun parseFloodWaitSeconds(errorMessage: String): Int {
    val regex = Regex("FLOOD_WAIT_(\\d+)|retry after (\\d+)", RegexOption.IGNORE_CASE)
    val match = regex.find(errorMessage) ?: return 0
    return (match.groupValues.getOrNull(1)?.toIntOrNull()
        ?: match.groupValues.getOrNull(2)?.toIntOrNull()
        ?: 0)
}

private val ARABIC_DIACRITICS_REGEX = Regex("[\\u064B-\\u065F\\u0670\\u0640]")
private val INVISIBLE_AND_SPACE_REGEX = Regex("[\\u200B-\\u200F\\u00A0\\s]+")

fun normalizeInlineMatchText(raw: String): String {
    if (raw.isBlank()) return ""
    val sb = StringBuilder(raw.length)
    for (ch in raw) {
        when (ch) {
            'ي', 'ى' -> sb.append('ی')
            'ك' -> sb.append('ک')
            'ة', 'ۀ' -> sb.append('ه')
            else -> sb.append(ch)
        }
    }
    return sb.toString()
        .replace(ARABIC_DIACRITICS_REGEX, "")
        .replace(INVISIBLE_AND_SPACE_REGEX, " ")
        .trim()
}

fun matchesInlineKeyword(
    buttonText: String,
    keyword: String,
    matchModeRaw: String = com.example.data.db.InlineMatchMode.CONTAINS.name,
    caseSensitive: Boolean = false
): Boolean {
    val cleanText = normalizeInlineMatchText(buttonText)
    val cleanKeyword = normalizeInlineMatchText(keyword)
    if (cleanText.isEmpty() || cleanKeyword.isEmpty()) return false
    val mode = runCatching { com.example.data.db.InlineMatchMode.valueOf(matchModeRaw) }
        .getOrDefault(com.example.data.db.InlineMatchMode.CONTAINS)
    val ignoreCase = !caseSensitive
    return when (mode) {
        com.example.data.db.InlineMatchMode.CONTAINS -> cleanText.contains(cleanKeyword, ignoreCase = ignoreCase)
        com.example.data.db.InlineMatchMode.EXACT -> cleanText.equals(cleanKeyword, ignoreCase = ignoreCase)
        com.example.data.db.InlineMatchMode.STARTS_WITH -> cleanText.startsWith(cleanKeyword, ignoreCase = ignoreCase)
    }
}

fun isValidInlineButtonPayload(button: InlineButtonInfo?): Boolean {
    if (button == null || button.text.isBlank()) return false
    if (!button.url.isNullOrBlank()) return true
    val data = button.callbackData ?: return false
    return data.isNotEmpty()
}

interface TelegramDispatcher {
    suspend fun ensureSessionReady(accountSlot: Int, timeoutMs: Long = 10_000L): Boolean
    suspend fun sendTextMessage(accountSlot: Int, chatId: Long, text: String): Result<Unit>
    suspend fun clickInlineButton(
        accountSlot: Int,
        chatId: Long,
        messageId: Long,
        callbackData: ByteArray
    ): Result<String>
    suspend fun scanRecentGroupMessages(accountSlot: Int, chatId: Long, limit: Int)
    suspend fun refreshAccountTick(accountSlot: Int) {}
}

fun mapConnectionState(status: AccountConnectionStatus): String = status.name
