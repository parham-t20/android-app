package com.example.telegram

import android.content.Context
import android.os.Build
import com.example.data.db.AccountConnectionStatus
import com.example.data.db.CachedPeerEntity
import com.example.data.db.PeerType
import com.example.i18n.AppLanguage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

class TdLibSession(
    private val context: Context,
    val slotId: Int,
    private val apiId: Int,
    private val apiHash: String,
    private val languageCode: String = "en"
) {
    private val exceptionHandler = CoroutineExceptionHandler { _, _ -> }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)

    private val _authState = MutableStateFlow<SessionAuthState>(SessionAuthState.Initializing)
    val authState: StateFlow<SessionAuthState> = _authState.asStateFlow()

    private val _connectionStatus = MutableStateFlow(AccountConnectionStatus.CONNECTING)
    val connectionStatus: StateFlow<AccountConnectionStatus> = _connectionStatus.asStateFlow()

    private val _floodWaitSeconds = MutableStateFlow(0)
    val floodWaitSeconds: StateFlow<Int> = _floodWaitSeconds.asStateFlow()

    private val _inlineMessageEvents = MutableSharedFlow<IncomingInlineMessageEvent>(extraBufferCapacity = 256)
    val inlineMessageEvents: SharedFlow<IncomingInlineMessageEvent> = _inlineMessageEvents.asSharedFlow()

    private val _peerDeltaSignals = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val peerDeltaSignals: SharedFlow<Unit> = _peerDeltaSignals.asSharedFlow()

    private val chatTitlesCache = ConcurrentHashMap<Long, String>()
    val ownRefTracker = OwnReferenceTracker()

    private val dirtyChatIds = ConcurrentHashMap.newKeySet<Long>()
    private val dirtyUserIds = ConcurrentHashMap.newKeySet<Long>()
    private val removedChatIds = ConcurrentHashMap.newKeySet<Long>()
    private val userIdToPrivateChatId = ConcurrentHashMap<Long, Long>()
    private val basicGroupIdToChatId = ConcurrentHashMap<Long, Long>()
    private val supergroupIdToChatId = ConcurrentHashMap<Long, Long>()

    private val myUserIdLock = Mutex()
    private val startLock = Any()
    private val closedDeferred = CompletableDeferred<Unit>()
    private val messageInspectSemaphore = Semaphore(4)
    private val inFlightInspectKeys = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var myUserId: Long = 0L

    @Volatile
    private var client: Client? = null

    @Volatile
    private var tdlibParamsSubmitted = false

    @Volatile
    private var hasStarted = false

    @Volatile
    private var isClosed = false

    @Volatile
    private var monitoredInlineChatIds: Set<Long>? = null

    private val baseDir: File by lazy {
        File(context.filesDir, "tdlib_slot_$slotId").apply { mkdirs() }
    }

    fun updateMonitoredInlineChatIds(chatIds: Set<Long>) {
        monitoredInlineChatIds = chatIds.toSet()
    }

    fun start() {
        synchronized(startLock) {
            if (hasStarted || client != null || isClosed) return
            hasStarted = true
            _authState.value = SessionAuthState.Initializing
            _connectionStatus.value = AccountConnectionStatus.CONNECTING

            try {
                synchronized(logLock) {
                    if (!logConfigured) {
                        runCatching { Client.execute(TdApi.SetLogVerbosityLevel(1)) }
                        logConfigured = true
                    }
                }

                client = Client.create(
                    { obj -> handleUpdate(obj) },
                    { /* update exception handler - avoid logging sensitive payloads */ },
                    { /* default exception handler */ }
                )
            } catch (t: Throwable) {
                hasStarted = false
                _connectionStatus.value = AccountConnectionStatus.DISCONNECTED
                _authState.value = SessionAuthState.Error(t.message ?: "Failed to initialize Telegram client")
            }
        }
    }

    private fun handleUpdate(obj: TdApi.Object?) {
        if (isClosed) return
        runCatching {
            when (obj) {
                is TdApi.UpdateAuthorizationState -> {
                    handleAuthStateUpdate(obj.authorizationState)
                }
                is TdApi.UpdateConnectionState -> {
                    val mapped = when (obj.state) {
                        is TdApi.ConnectionStateReady -> AccountConnectionStatus.CONNECTED
                        is TdApi.ConnectionStateConnecting,
                        is TdApi.ConnectionStateConnectingToProxy,
                        is TdApi.ConnectionStateUpdating -> AccountConnectionStatus.CONNECTING
                        is TdApi.ConnectionStateWaitingForNetwork -> AccountConnectionStatus.DISCONNECTED
                        else -> AccountConnectionStatus.DISCONNECTED
                    }
                    if (_floodWaitSeconds.value <= 0) {
                        _connectionStatus.value = mapped
                    }
                }
                is TdApi.UpdateNewChat -> {
                    chatTitlesCache[obj.chat.id] = obj.chat.title
                    indexChatTypeMapping(obj.chat)
                    markChatDirty(obj.chat.id)
                }
                is TdApi.UpdateChatTitle -> {
                    chatTitlesCache[obj.chatId] = obj.title
                    markChatDirty(obj.chatId)
                }
                is TdApi.UpdateChatPhoto,
                is TdApi.UpdateChatPermissions -> {
                    val chatId = when (obj) {
                        is TdApi.UpdateChatPhoto -> obj.chatId
                        is TdApi.UpdateChatPermissions -> obj.chatId
                        else -> 0L
                    }
                    markChatDirty(chatId)
                }
                is TdApi.UpdateChatPosition -> {
                    if (obj.position.list is TdApi.ChatListMain) {
                        if (obj.position.order == 0L) {
                            markChatRemoved(obj.chatId)
                        } else {
                            markChatDirty(obj.chatId)
                        }
                    }
                }
                is TdApi.UpdateChatAddedToList -> {
                    if (obj.chatList is TdApi.ChatListMain) {
                        markChatDirty(obj.chatId)
                    }
                }
                is TdApi.UpdateChatRemovedFromList -> {
                    if (obj.chatList is TdApi.ChatListMain) {
                        markChatRemoved(obj.chatId)
                    }
                }
                is TdApi.UpdateUser -> {
                    val mappedChatId = userIdToPrivateChatId[obj.user.id]
                    if (mappedChatId != null) {
                        markChatDirty(mappedChatId)
                    } else if (obj.user.id > 0L) {
                        dirtyUserIds.add(obj.user.id)
                        _peerDeltaSignals.tryEmit(Unit)
                    }
                }
                is TdApi.UpdateBasicGroup -> {
                    basicGroupIdToChatId[obj.basicGroup.id]?.let { markChatDirty(it) }
                }
                is TdApi.UpdateSupergroup -> {
                    supergroupIdToChatId[obj.supergroup.id]?.let { markChatDirty(it) }
                }
                is TdApi.UpdateNewMessage -> {
                    trackOwnMessage(obj.message)
                    runCatching { inspectMessageForInlineKeyboard(obj.message, "NEW_MESSAGE") }
                }
                is TdApi.UpdateMessageSendSucceeded -> {
                    if (isOwnMessage(obj.message)) {
                        ownRefTracker.onSendSucceeded(
                            chatId = obj.message.chatId,
                            oldLocalMessageId = obj.oldMessageId,
                            serverMessageId = obj.message.id
                        )
                    }
                }
                is TdApi.UpdateMessageSendFailed -> {
                    ownRefTracker.onSendFailed(obj.message.chatId, obj.oldMessageId)
                }
                is TdApi.UpdateDeleteMessages -> {
                    ownRefTracker.onMessagesDeleted(
                        chatId = obj.chatId,
                        messageIds = obj.messageIds ?: LongArray(0),
                        isPermanent = obj.isPermanent,
                        fromCache = obj.fromCache
                    )
                }
                is TdApi.UpdateMessageContent -> {
                    val monitored = monitoredInlineChatIds
                    if (monitored != null && obj.chatId !in monitored) return@runCatching
                    val key = "edit:${obj.chatId}:${obj.messageId}"
                    if (inFlightInspectKeys.add(key)) {
                        scope.launch {
                            try {
                                messageInspectSemaphore.withPermit {
                                    if (isClosed) return@withPermit
                                    runCatching {
                                        val msg = send<TdApi.Message>(TdApi.GetMessage(obj.chatId, obj.messageId))
                                        inspectMessageForInlineKeyboard(msg, "MESSAGE_CONTENT")
                                    }
                                }
                            } finally {
                                inFlightInspectKeys.remove(key)
                            }
                        }
                    }
                }
                is TdApi.UpdateMessageEdited -> {
                    val monitored = monitoredInlineChatIds
                    if (monitored != null && obj.chatId !in monitored) return@runCatching
                    val key = "edit:${obj.chatId}:${obj.messageId}"
                    if (inFlightInspectKeys.add(key)) {
                        scope.launch {
                            try {
                                messageInspectSemaphore.withPermit {
                                    if (isClosed) return@withPermit
                                    runCatching {
                                        val msg = send<TdApi.Message>(TdApi.GetMessage(obj.chatId, obj.messageId))
                                        inspectMessageForInlineKeyboard(msg, "MESSAGE_EDITED")
                                    }
                                }
                            } finally {
                                inFlightInspectKeys.remove(key)
                            }
                        }
                    }
                }
                is TdApi.UpdateChatReplyMarkup -> {
                    val markupMsg = obj.replyMarkupMessage
                    if (markupMsg != null) {
                        runCatching { inspectMessageForInlineKeyboard(markupMsg, "CHAT_REPLY_MARKUP") }
                    }
                }
            }
        }
    }

    private fun indexChatTypeMapping(chat: TdApi.Chat) {
        when (val t = chat.type) {
            is TdApi.ChatTypePrivate -> userIdToPrivateChatId[t.userId] = chat.id
            is TdApi.ChatTypeBasicGroup -> basicGroupIdToChatId[t.basicGroupId] = chat.id
            is TdApi.ChatTypeSupergroup -> supergroupIdToChatId[t.supergroupId] = chat.id
        }
    }

    private fun markChatDirty(chatId: Long) {
        if (chatId == 0L) return
        removedChatIds.remove(chatId)
        dirtyChatIds.add(chatId)
        _peerDeltaSignals.tryEmit(Unit)
    }

    private fun markChatRemoved(chatId: Long) {
        if (chatId == 0L) return
        dirtyChatIds.remove(chatId)
        removedChatIds.add(chatId)
        _peerDeltaSignals.tryEmit(Unit)
    }

    private fun isOwnMessage(message: TdApi.Message?): Boolean {
        if (message == null) return false
        if (message.isOutgoing) return true
        val senderUser = message.senderId as? TdApi.MessageSenderUser
        return myUserId != 0L && senderUser?.userId == myUserId
    }

    private fun trackOwnMessage(message: TdApi.Message?) {
        if (message == null || message.id <= 0L) return
        val sending = message.sendingState
        ownRefTracker.onMessageObserved(
            chatId = message.chatId,
            messageId = message.id,
            isOwn = isOwnMessage(message),
            isPending = sending is TdApi.MessageSendingStatePending,
            isFailed = sending is TdApi.MessageSendingStateFailed
        )
    }

    private fun extractMessageText(message: TdApi.Message): String {
        return when (val c = message.content) {
            is TdApi.MessageText -> c.text?.text.orEmpty()
            is TdApi.MessagePhoto -> c.caption?.text.orEmpty()
            is TdApi.MessageVideo -> c.caption?.text.orEmpty()
            is TdApi.MessageDocument -> c.caption?.text.orEmpty()
            is TdApi.MessageAnimation -> c.caption?.text.orEmpty()
            is TdApi.MessageAudio -> c.caption?.text.orEmpty()
            is TdApi.MessageVoiceNote -> c.caption?.text.orEmpty()
            else -> ""
        }
    }

    private fun extractButtons(message: TdApi.Message): List<InlineButtonInfo> {
        val markup = message.replyMarkup as? TdApi.ReplyMarkupInlineKeyboard ?: return emptyList()
        val rows = markup.rows ?: return emptyList()
        val buttons = mutableListOf<InlineButtonInfo>()
        for (row in rows) {
            if (row == null) continue
            for (btn in row) {
                if (btn == null) continue
                val text = btn.text?.takeIf { it.isNotBlank() } ?: continue
                when (val type = btn.type) {
                    is TdApi.InlineKeyboardButtonTypeCallback -> {
                        val data = type.data ?: continue
                        if (data.isEmpty()) continue
                        val sensitiveReason = detectSensitiveButtonReason(text, url = null)
                        buttons.add(
                            InlineButtonInfo(
                                text = text,
                                callbackData = data,
                                isSensitive = sensitiveReason != null,
                                sensitiveReason = sensitiveReason.orEmpty()
                            )
                        )
                    }
                    is TdApi.InlineKeyboardButtonTypeCallbackWithPassword -> {
                        val data = type.data
                        buttons.add(
                            InlineButtonInfo(
                                text = text,
                                callbackData = data,
                                isSensitive = true,
                                sensitiveReason = "Password-protected callback"
                            )
                        )
                    }
                    is TdApi.InlineKeyboardButtonTypeUrl -> {
                        val safeUrl = type.url.orEmpty()
                        buttons.add(
                            InlineButtonInfo(
                                text = text,
                                url = safeUrl,
                                isSensitive = true,
                                sensitiveReason = "External URL: ${safeUrl.take(40)}"
                            )
                        )
                    }
                    is TdApi.InlineKeyboardButtonTypeBuy -> {
                        buttons.add(
                            InlineButtonInfo(
                                text = text,
                                isSensitive = true,
                                sensitiveReason = "Payment / Purchase button"
                            )
                        )
                    }
                    else -> {
                        val reason = detectSensitiveButtonReason(text, null)
                        if (reason != null) {
                            buttons.add(
                                InlineButtonInfo(
                                    text = text,
                                    isSensitive = true,
                                    sensitiveReason = reason
                                )
                            )
                        }
                    }
                }
            }
        }
        return buttons
    }

    private fun inspectMessageForInlineKeyboard(message: TdApi.Message?, updateKind: String = "NEW_MESSAGE") {
        if (message == null || isClosed) return
        val monitored = monitoredInlineChatIds
        if (monitored != null && message.chatId !in monitored) return
        val buttons = extractButtons(message)
        val rawReplyTo = message.replyTo
        val messageText = extractMessageText(message)
        val title = chatTitlesCache[message.chatId] ?: "Chat ${message.chatId}"

        if (rawReplyTo == null) {
            if (buttons.isEmpty()) return
            _inlineMessageEvents.tryEmit(
                IncomingInlineMessageEvent(
                    accountSlot = slotId,
                    chatId = message.chatId,
                    chatTitle = title,
                    messageId = message.id,
                    messageText = messageText,
                    buttons = buttons,
                    updateKind = updateKind
                )
            )
            return
        }

        val reply = rawReplyTo as? TdApi.MessageReplyToMessage
        if (reply == null || reply.messageId <= 0L) {
            _inlineMessageEvents.tryEmit(
                IncomingInlineMessageEvent(
                    accountSlot = slotId,
                    chatId = message.chatId,
                    chatTitle = title,
                    messageId = message.id,
                    messageText = messageText,
                    replyHeaderMissingOrIncomplete = true,
                    buttons = buttons,
                    updateKind = updateKind
                )
            )
            return
        }

        val replyMsgId = reply.messageId
        val replyChatId = if (reply.chatId != 0L) reply.chatId else message.chatId
        val currentConfirmedRef = ownRefTracker.confirmedIdFor(message.chatId)

        // Cross-chat quote / external peer reply: never accept as valid same-chat reference
        if (replyChatId != message.chatId) {
            _inlineMessageEvents.tryEmit(
                IncomingInlineMessageEvent(
                    accountSlot = slotId,
                    chatId = message.chatId,
                    chatTitle = title,
                    messageId = message.id,
                    messageText = messageText,
                    replyToChatId = replyChatId,
                    replyToMessageId = replyMsgId,
                    isReplyToLatestOwnMessage = false,
                    buttons = buttons,
                    referenceOwnMessageId = currentConfirmedRef,
                    updateKind = updateKind
                )
            )
            return
        }

        // Known deleted reference message
        if (ownRefTracker.isDeletedReference(message.chatId, replyMsgId)) {
            _inlineMessageEvents.tryEmit(
                IncomingInlineMessageEvent(
                    accountSlot = slotId,
                    chatId = message.chatId,
                    chatTitle = title,
                    messageId = message.id,
                    messageText = messageText,
                    replyToChatId = replyChatId,
                    replyToMessageId = replyMsgId,
                    isReplyToLatestOwnMessage = false,
                    buttons = buttons,
                    referenceOwnMessageId = currentConfirmedRef,
                    isReferenceDeleted = true,
                    updateKind = updateKind
                )
            )
            return
        }

        // Exact server-confirmed latest own message match
        if (currentConfirmedRef > 0L && replyMsgId == currentConfirmedRef) {
            _inlineMessageEvents.tryEmit(
                IncomingInlineMessageEvent(
                    accountSlot = slotId,
                    chatId = message.chatId,
                    chatTitle = title,
                    messageId = message.id,
                    messageText = messageText,
                    replyToChatId = replyChatId,
                    replyToMessageId = replyMsgId,
                    isReplyToLatestOwnMessage = true,
                    buttons = buttons,
                    referenceOwnMessageId = currentConfirmedRef,
                    updateKind = updateKind
                )
            )
            return
        }

        // Cold-start, unknown own ID, or reply ID >= known confirmed ref: resolve via GetMe + GetChatHistory + GetRepliedMessage
        if (myUserId == 0L || currentConfirmedRef == 0L || replyMsgId > currentConfirmedRef) {
            val coldKey = "reply:${message.chatId}:${message.id}"
            if (inFlightInspectKeys.add(coldKey)) {
                scope.launch {
                    try {
                        messageInspectSemaphore.withPermit {
                            if (isClosed) return@withPermit
                            ensureMyUserIdLoaded()
                            withTimeoutOrNull(2_000L) {
                                runCatching {
                                    val history = send<TdApi.Messages>(TdApi.GetChatHistory(message.chatId, 0L, 0, 50, false))
                                    history.messages?.filterNotNull()?.forEach { histMsg ->
                                        trackOwnMessage(histMsg)
                                    }
                                }

                    var refDeleted = ownRefTracker.isDeletedReference(message.chatId, replyMsgId)
                    var repliedIsOwn = false
                    if (!refDeleted) {
                        val repliedResult = runCatching {
                            send<TdApi.Message>(TdApi.GetRepliedMessage(message.chatId, message.id))
                        }
                        repliedResult.onSuccess { repliedMsg ->
                            if (isOwnMessage(repliedMsg)) {
                                trackOwnMessage(repliedMsg)
                                repliedIsOwn = repliedMsg.chatId == message.chatId
                            }
                        }.onFailure { err ->
                            val errMsg = err.message.orEmpty()
                            if (errMsg.contains("NOT_FOUND", ignoreCase = true) ||
                                errMsg.contains("404") ||
                                errMsg.contains("deleted", ignoreCase = true)
                            ) {
                                refDeleted = true
                                ownRefTracker.onMessagesDeleted(
                                    chatId = message.chatId,
                                    messageIds = longArrayOf(replyMsgId),
                                    isPermanent = true,
                                    fromCache = false
                                )
                            }
                        }
                    }

                    val effectiveConfirmed = ownRefTracker.confirmedIdFor(message.chatId)
                    val matchesLatestOwn = !refDeleted &&
                        effectiveConfirmed > 0L &&
                        replyMsgId == effectiveConfirmed &&
                        (repliedIsOwn || ownRefTracker.confirmedIdFor(message.chatId) == replyMsgId)

                    _inlineMessageEvents.tryEmit(
                        IncomingInlineMessageEvent(
                            accountSlot = slotId,
                            chatId = message.chatId,
                            chatTitle = title,
                            messageId = message.id,
                            messageText = messageText,
                            replyToChatId = replyChatId,
                            replyToMessageId = replyMsgId,
                            isReplyToLatestOwnMessage = matchesLatestOwn,
                            buttons = buttons,
                            referenceOwnMessageId = effectiveConfirmed,
                            isReferenceDeleted = refDeleted,
                            updateKind = updateKind
                        )
                    )
                } ?: run {
                    // Fallback emission on slow/unavailable GetRepliedMessage so Mode 01 still receives buttons immediately
                    val fallbackConfirmed = ownRefTracker.confirmedIdFor(message.chatId)
                    _inlineMessageEvents.tryEmit(
                        IncomingInlineMessageEvent(
                            accountSlot = slotId,
                            chatId = message.chatId,
                            chatTitle = title,
                            messageId = message.id,
                            messageText = messageText,
                            replyToChatId = replyChatId,
                            replyToMessageId = replyMsgId,
                            isReplyToLatestOwnMessage = fallbackConfirmed > 0L && replyMsgId == fallbackConfirmed,
                            buttons = buttons,
                            referenceOwnMessageId = fallbackConfirmed,
                            updateKind = updateKind
                        )
                    )
                }
                        }
                    } finally {
                        inFlightInspectKeys.remove(coldKey)
                    }
                }
            }
            return
        }

        // Reply points to an older message (< currentConfirmedRef)
        _inlineMessageEvents.tryEmit(
            IncomingInlineMessageEvent(
                accountSlot = slotId,
                chatId = message.chatId,
                chatTitle = title,
                messageId = message.id,
                messageText = messageText,
                replyToChatId = replyChatId,
                replyToMessageId = replyMsgId,
                isReplyToLatestOwnMessage = false,
                buttons = buttons,
                referenceOwnMessageId = currentConfirmedRef,
                updateKind = updateKind
            )
        )
    }

    private fun handleAuthStateUpdate(state: TdApi.AuthorizationState) {
        when (state) {
            is TdApi.AuthorizationStateWaitTdlibParameters -> {
                if (!tdlibParamsSubmitted) {
                    tdlibParamsSubmitted = true
                    scope.launch {
                        submitTdlibParameters()
                    }
                }
            }
            is TdApi.AuthorizationStateWaitPhoneNumber -> {
                _connectionStatus.value = AccountConnectionStatus.AUTH_REQUIRED
                _authState.value = SessionAuthState.WaitingPhoneNumber
            }
            is TdApi.AuthorizationStateWaitCode -> {
                _connectionStatus.value = AccountConnectionStatus.AUTH_REQUIRED
                val challenge = extractOtpChallenge(state.codeInfo)
                _authState.value = SessionAuthState.WaitingCode(challenge)
            }
            is TdApi.AuthorizationStateWaitPassword -> {
                _connectionStatus.value = AccountConnectionStatus.AUTH_REQUIRED
                _authState.value = SessionAuthState.WaitingPassword(state.passwordHint ?: "")
            }
            is TdApi.AuthorizationStateReady -> {
                _connectionStatus.value = AccountConnectionStatus.CONNECTED
                _floodWaitSeconds.value = 0
                scope.launch { loadCurrentProfile() }
            }
            is TdApi.AuthorizationStateClosed -> {
                _connectionStatus.value = AccountConnectionStatus.DISCONNECTED
                _authState.value = SessionAuthState.Closed
                closedDeferred.complete(Unit)
            }
            is TdApi.AuthorizationStateLoggingOut,
            is TdApi.AuthorizationStateClosing -> {
                _connectionStatus.value = AccountConnectionStatus.DISCONNECTED
            }
        }
    }

    private suspend fun submitTdlibParameters() {
        val dbDir = File(baseDir, "db").apply { mkdirs() }.absolutePath
        val filesDir = File(baseDir, "files").apply { mkdirs() }.absolutePath
        val lang = languageCode.ifBlank { "en" }
        val req = TdApi.SetTdlibParameters(
            false,
            dbDir,
            filesDir,
            ByteArray(0),
            true,
            true,
            true,
            false,
            apiId,
            apiHash,
            lang,
            "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Android" },
            "Android ${Build.VERSION.RELEASE}".ifBlank { "Android" },
            "1.0.0"
        )
        runCatching { send<TdApi.Ok>(req) }
            .onFailure { err ->
                tdlibParamsSubmitted = false
                _authState.value = SessionAuthState.Error(err.message ?: "TDLib initialization failed")
            }
    }

    private fun extractOtpChallenge(info: TdApi.AuthenticationCodeInfo?): OtpChallengeInfo {
        if (info == null) {
            return OtpChallengeInfo(5, OtpDeliveryType.TELEGRAM_MESSAGE, 60)
        }
        val timeout = info.timeout.coerceAtLeast(30)
        return when (val type = info.type) {
            is TdApi.AuthenticationCodeTypeTelegramMessage ->
                OtpChallengeInfo(type.length.coerceIn(4, 8), OtpDeliveryType.TELEGRAM_MESSAGE, timeout)
            is TdApi.AuthenticationCodeTypeSms ->
                OtpChallengeInfo(type.length.coerceIn(4, 8), OtpDeliveryType.SMS, timeout)
            is TdApi.AuthenticationCodeTypeCall ->
                OtpChallengeInfo(type.length.coerceIn(4, 8), OtpDeliveryType.CALL, timeout)
            is TdApi.AuthenticationCodeTypeFlashCall ->
                OtpChallengeInfo(0, OtpDeliveryType.FLASH_CALL, timeout, type.pattern ?: "")
            is TdApi.AuthenticationCodeTypeMissedCall ->
                OtpChallengeInfo(type.length.coerceIn(4, 8), OtpDeliveryType.MISSED_CALL, timeout, type.phoneNumberPrefix ?: "")
            is TdApi.AuthenticationCodeTypeFragment ->
                OtpChallengeInfo(type.length.coerceIn(4, 8), OtpDeliveryType.FRAGMENT, timeout)
            else ->
                OtpChallengeInfo(5, OtpDeliveryType.UNKNOWN, timeout)
        }
    }

    private suspend fun loadCurrentProfile() {
        runCatching {
            val me = send<TdApi.User>(TdApi.GetMe())
            myUserId = me.id
            val fullName = listOf(me.firstName, me.lastName)
                .filter { it.isNotBlank() }
                .joinToString(" ")
                .ifBlank { me.usernames?.activeUsernames?.firstOrNull() ?: "Telegram User" }
            val username = me.usernames?.activeUsernames?.firstOrNull()?.let { "@$it" } ?: ""
            val avatarPath = me.profilePhoto?.small?.let { downloadSmallFile(it) }
            _authState.value = SessionAuthState.Ready(
                userId = me.id,
                displayName = fullName,
                username = username,
                phoneNumber = me.phoneNumber ?: "",
                avatarLocalPath = avatarPath
            )
        }.onFailure { err ->
            _authState.value = SessionAuthState.Error(err.message ?: "Failed to load profile")
        }
    }

    private suspend fun downloadSmallFile(file: TdApi.File): String? {
        if (file.local?.isDownloadingCompleted == true && !file.local.path.isNullOrBlank()) {
            return file.local.path
        }
        return runCatching {
            val downloaded = send<TdApi.File>(TdApi.DownloadFile(file.id, 1, 0, 0, true))
            downloaded.local?.path?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private suspend fun ensureMyUserIdLoaded(): Long {
        if (myUserId != 0L) return myUserId
        return myUserIdLock.withLock {
            if (myUserId != 0L) return@withLock myUserId
            val loaded = runCatching { send<TdApi.User>(TdApi.GetMe()).id }.getOrDefault(0L)
            if (loaded != 0L) {
                myUserId = loaded
            }
            loaded
        }
    }

    suspend fun submitPhoneNumber(phoneE164: String): Result<Unit> = runCatching {
        val settings = TdApi.PhoneNumberAuthenticationSettings(
            false,
            false,
            false,
            false,
            false,
            null,
            emptyArray()
        )
        send<TdApi.Ok>(TdApi.SetAuthenticationPhoneNumber(phoneE164, settings))
    }.map { Unit }

    suspend fun submitAuthCode(code: String): Result<Unit> = runCatching {
        send<TdApi.Ok>(TdApi.CheckAuthenticationCode(code.trim()))
    }.map { Unit }

    suspend fun resendAuthCode(): Result<Unit> = runCatching {
        send<TdApi.Ok>(TdApi.ResendAuthenticationCode(TdApi.ResendCodeReasonUserRequest()))
    }.map { Unit }

    suspend fun submitPassword(password: String): Result<Unit> = runCatching {
        send<TdApi.Ok>(TdApi.CheckAuthenticationPassword(password))
    }.map { Unit }

    suspend fun syncPeers(language: AppLanguage): Result<List<CachedPeerEntity>> = runCatching {
        // Paginate LoadChats rapidly (without blocking on file downloads)
        repeat(3) {
            val loaded = runCatching { send<TdApi.Ok>(TdApi.LoadChats(TdApi.ChatListMain(), 200)) }
            if (loaded.isFailure) return@repeat
        }

        val peersByChatId = ConcurrentHashMap<Long, CachedPeerEntity>()
        val semaphore = Semaphore(12)

        // 1. Parallel Contacts fetch
        val contacts = runCatching { send<TdApi.Users>(TdApi.GetContacts()) }.getOrNull()
        val contactUserIds = contacts?.userIds?.toList().orEmpty()
        coroutineScope {
            contactUserIds.map { userId ->
                async {
                    semaphore.withPermit {
                        runCatching {
                            val user = send<TdApi.User>(TdApi.GetUser(userId))
                            val chat = send<TdApi.Chat>(TdApi.CreatePrivateChat(userId, false))
                            val displayTitle = listOf(user.firstName, user.lastName)
                                .filter { it.isNotBlank() }
                                .joinToString(" ")
                                .ifBlank { user.usernames?.activeUsernames?.firstOrNull() ?: "User $userId" }
                            chatTitlesCache[chat.id] = displayTitle
                            val smallPhoto = user.profilePhoto?.small
                            val cachedAvatar = smallPhoto?.local?.path?.takeIf {
                                smallPhoto.local?.isDownloadingCompleted == true && it.isNotBlank()
                            }
                            val isReachable = user.type is TdApi.UserTypeRegular && user.haveAccess
                            peersByChatId[chat.id] = CachedPeerEntity(
                                compositeId = "$slotId:${chat.id}",
                                accountSlot = slotId,
                                chatId = chat.id,
                                userId = user.id,
                                peerType = PeerType.CONTACT.name,
                                title = displayTitle,
                                firstName = user.firstName ?: "",
                                lastName = user.lastName ?: "",
                                username = user.usernames?.activeUsernames?.firstOrNull() ?: "",
                                memberCount = 0,
                                isReachable = isReachable,
                                avatarLocalPath = cachedAvatar,
                                avatarFileId = smallPhoto?.id ?: 0
                            )
                        }
                    }
                }
            }.awaitAll()
        }

        // 2. Parallel Chats (Private, BasicGroups, Supergroups, Channels)
        val chats = runCatching { send<TdApi.Chats>(TdApi.GetChats(TdApi.ChatListMain(), 400)) }.getOrNull()
        val chatIds = chats?.chatIds?.toList().orEmpty()
        coroutineScope {
            chatIds.map { chatId ->
                async {
                    semaphore.withPermit {
                        runCatching {
                            val chat = send<TdApi.Chat>(TdApi.GetChat(chatId))
                            val entity = buildPeerEntityFromChat(chat, existingPeer = peersByChatId[chat.id])
                            if (entity != null) {
                                peersByChatId[chat.id] = entity
                            }
                        }
                    }
                }
            }.awaitAll()
        }

        dirtyChatIds.clear()
        dirtyUserIds.clear()
        removedChatIds.clear()
        com.example.data.TeleflowRepository.sortPeers(peersByChatId.values.toList(), language)
    }

    data class PeerSyncDelta(
        val upserts: List<CachedPeerEntity>,
        val removedChatIds: Set<Long>
    )

    suspend fun syncIncrementalPeers(): Result<PeerSyncDelta> = runCatching {
        val drainedRemoved = mutableSetOf<Long>()
        val remIt = removedChatIds.iterator()
        while (remIt.hasNext()) {
            val id = remIt.next()
            remIt.remove()
            drainedRemoved.add(id)
        }

        val targetChatIds = mutableSetOf<Long>()
        val dirtyIt = dirtyChatIds.iterator()
        while (dirtyIt.hasNext()) {
            val id = dirtyIt.next()
            dirtyIt.remove()
            if (id !in drainedRemoved) targetChatIds.add(id)
        }

        val drainedUsers = mutableListOf<Long>()
        val userIt = dirtyUserIds.iterator()
        while (userIt.hasNext()) {
            val uid = userIt.next()
            userIt.remove()
            val knownChatId = userIdToPrivateChatId[uid]
            if (knownChatId != null && knownChatId !in drainedRemoved) {
                targetChatIds.add(knownChatId)
            } else {
                drainedUsers.add(uid)
            }
        }

        if (drainedUsers.isNotEmpty()) {
            val userSem = Semaphore(8)
            coroutineScope {
                drainedUsers.map { uid ->
                    async {
                        userSem.withPermit {
                            runCatching {
                                val chat = send<TdApi.Chat>(TdApi.CreatePrivateChat(uid, false))
                                userIdToPrivateChatId[uid] = chat.id
                                if (chat.id !in drainedRemoved) {
                                    targetChatIds.add(chat.id)
                                }
                            }
                        }
                    }
                }.awaitAll()
            }
        }

        if (targetChatIds.isEmpty()) {
            return@runCatching PeerSyncDelta(emptyList(), drainedRemoved)
        }

        val upserts = java.util.Collections.synchronizedList(mutableListOf<CachedPeerEntity>())
        val semaphore = Semaphore(8)
        coroutineScope {
            targetChatIds.map { chatId ->
                async {
                    semaphore.withPermit {
                        runCatching {
                            val chat = send<TdApi.Chat>(TdApi.GetChat(chatId))
                            val entity = buildPeerEntityFromChat(chat, existingPeer = null)
                            if (entity != null) {
                                upserts.add(entity)
                            }
                        }.onFailure { err ->
                            val msg = err.message.orEmpty()
                            if (msg.contains("NOT_FOUND", ignoreCase = true) || msg.contains("404")) {
                                drainedRemoved.add(chatId)
                            }
                        }
                    }
                }
            }.awaitAll()
        }

        PeerSyncDelta(upserts = upserts.toList(), removedChatIds = drainedRemoved)
    }

    private suspend fun buildPeerEntityFromChat(
        chat: TdApi.Chat,
        existingPeer: CachedPeerEntity?
    ): CachedPeerEntity? {
        chatTitlesCache[chat.id] = chat.title
        indexChatTypeMapping(chat)
        val smallPhoto = chat.photo?.small
        val cachedAvatar = smallPhoto?.local?.path?.takeIf {
            smallPhoto.local?.isDownloadingCompleted == true && it.isNotBlank()
        }
        val fileId = smallPhoto?.id ?: 0
        return when (val chatType = chat.type) {
            is TdApi.ChatTypePrivate -> {
                if (existingPeer != null) return existingPeer
                val user = send<TdApi.User>(TdApi.GetUser(chatType.userId))
                val reachable = user.type is TdApi.UserTypeRegular && user.haveAccess
                val userPhoto = user.profilePhoto?.small
                val resolvedAvatar = cachedAvatar ?: userPhoto?.local?.path?.takeIf {
                    userPhoto.local?.isDownloadingCompleted == true && it.isNotBlank()
                }
                val resolvedFileId = if (fileId != 0) fileId else (userPhoto?.id ?: 0)
                CachedPeerEntity(
                    compositeId = "$slotId:${chat.id}",
                    accountSlot = slotId,
                    chatId = chat.id,
                    userId = user.id,
                    peerType = PeerType.CONTACT.name,
                    title = chat.title.ifBlank {
                        listOf(user.firstName, user.lastName).filter { it.isNotBlank() }.joinToString(" ")
                            .ifBlank { "User ${user.id}" }
                    },
                    firstName = user.firstName ?: "",
                    lastName = user.lastName ?: "",
                    username = user.usernames?.activeUsernames?.firstOrNull() ?: "",
                    memberCount = 0,
                    isReachable = reachable,
                    avatarLocalPath = resolvedAvatar,
                    avatarFileId = resolvedFileId
                )
            }
            is TdApi.ChatTypeBasicGroup -> {
                val group = send<TdApi.BasicGroup>(TdApi.GetBasicGroup(chatType.basicGroupId))
                CachedPeerEntity(
                    compositeId = "$slotId:${chat.id}",
                    accountSlot = slotId,
                    chatId = chat.id,
                    peerType = PeerType.GROUP.name,
                    title = chat.title,
                    memberCount = group.memberCount,
                    isReachable = group.status !is TdApi.ChatMemberStatusLeft && group.status !is TdApi.ChatMemberStatusBanned,
                    avatarLocalPath = cachedAvatar,
                    avatarFileId = fileId
                )
            }
            is TdApi.ChatTypeSupergroup -> {
                val sg = send<TdApi.Supergroup>(TdApi.GetSupergroup(chatType.supergroupId))
                val type = if (sg.isChannel) PeerType.CHANNEL else PeerType.GROUP
                val username = sg.usernames?.activeUsernames?.firstOrNull() ?: ""
                val canSend = chat.permissions?.canSendBasicMessages ?: true
                CachedPeerEntity(
                    compositeId = "$slotId:${chat.id}",
                    accountSlot = slotId,
                    chatId = chat.id,
                    peerType = type.name,
                    title = chat.title,
                    username = username,
                    memberCount = sg.memberCount,
                    isReachable = canSend && sg.status !is TdApi.ChatMemberStatusBanned,
                    avatarLocalPath = cachedAvatar,
                    avatarFileId = fileId
                )
            }
            else -> null
        }
    }

    /**
     * Progressively downloads peer avatars in background without delaying contact list availability.
     */
    suspend fun downloadMissingAvatars(
        peers: List<CachedPeerEntity>,
        onAvatarDownloaded: suspend (compositeId: String, path: String) -> Unit
    ) {
        val candidates = peers.filter { it.avatarFileId != 0 && it.avatarLocalPath.isNullOrBlank() }.take(80)
        if (candidates.isEmpty()) return
        val avatarSemaphore = Semaphore(4)
        coroutineScope {
            candidates.map { peer ->
                async {
                    avatarSemaphore.withPermit {
                        runCatching {
                            val file = send<TdApi.File>(TdApi.DownloadFile(peer.avatarFileId, 1, 0, 0, true))
                            val path = file.local?.path?.takeIf { it.isNotBlank() }
                            if (path != null) {
                                onAvatarDownloaded(peer.compositeId, path)
                            }
                        }
                    }
                }
            }.awaitAll()
        }
    }

    suspend fun nudgeConnectionWake() {
        runCatching {
            send<TdApi.Ok>(TdApi.SetOption("online", TdApi.OptionValueBoolean(true)))
        }
    }

    suspend fun sendTextMessage(chatId: Long, text: String): Result<Long> = runCatching {
        val formatted = TdApi.FormattedText(text, emptyArray())
        val content = TdApi.InputMessageText(formatted, null, true)
        val options = TdApi.MessageSendOptions().apply {
            disableNotification = false
            fromBackground = true
        }
        val msg = try {
            send<TdApi.Message>(TdApi.SendMessage(chatId, null, null, options, null, content))
        } catch (err: TelegramApiException.ApiError) {
            if (err.message.contains("Chat not found", ignoreCase = true) ||
                err.message.contains("not found", ignoreCase = true)
            ) {
                runCatching { send<TdApi.Chat>(TdApi.GetChat(chatId)) }
                send<TdApi.Message>(TdApi.SendMessage(chatId, null, null, options, null, content))
            } else {
                throw err
            }
        }
        trackOwnMessage(msg)
        msg.id
    }

    suspend fun clickInlineButton(chatId: Long, messageId: Long, callbackData: ByteArray): Result<String> {
        if (callbackData.isEmpty()) {
            return Result.failure(TelegramApiException.InvalidButtonError("Empty callback payload"))
        }
        return runCatching {
            val payload = TdApi.CallbackQueryPayloadData(callbackData)
            val answer = send<TdApi.CallbackQueryAnswer>(
                TdApi.GetCallbackQueryAnswer(chatId, messageId, payload)
            )
            answer.text ?: ""
        }.recoverCatching { err ->
            val msg = err.message ?: ""
            when {
                err is TelegramApiException -> throw err
                msg.contains("BUTTON_DATA_INVALID", ignoreCase = true) ||
                    msg.contains("MESSAGE_ID_INVALID", ignoreCase = true) ||
                    msg.contains("QUERY_ID_INVALID", ignoreCase = true) ||
                    msg.contains("MESSAGE_NOT_FOUND", ignoreCase = true) ->
                    throw TelegramApiException.InvalidButtonError(msg.ifBlank { "Inline button expired or unavailable" })
                msg.contains("timeout", ignoreCase = true) ||
                    msg.contains("network", ignoreCase = true) ||
                    msg.contains("connection", ignoreCase = true) ->
                    throw TelegramApiException.NetworkError(msg.ifBlank { "Network error executing inline button" })
                else -> throw err
            }
        }
    }

    suspend fun scanRecentGroupMessagesForInlineButtons(chatId: Long, limit: Int = 15): Result<Unit> = runCatching {
        if (myUserId == 0L) {
            ensureMyUserIdLoaded()
        }
        val history = try {
            send<TdApi.Messages>(TdApi.GetChatHistory(chatId, 0L, 0, limit, false))
        } catch (err: TelegramApiException.ApiError) {
            runCatching { send<TdApi.Chat>(TdApi.GetChat(chatId)) }
            send<TdApi.Messages>(TdApi.GetChatHistory(chatId, 0L, 0, limit, false))
        }
        val messages = history.messages?.filterNotNull().orEmpty()
        messages.forEach { trackOwnMessage(it) }
        messages.forEachIndexed { idx, msg ->
            if (idx < 6 || msg.replyMarkup is TdApi.ReplyMarkupInlineKeyboard) {
                runCatching { inspectMessageForInlineKeyboard(msg, "FALLBACK_SCAN") }
            }
        }
    }

    suspend fun logOutAndClose(): Result<Unit> = runCatching {
        runCatching {
            withTimeoutOrNull(2_500L) {
                send<TdApi.Ok>(TdApi.LogOut())
            }
        }
        closeAndAwait(timeoutMs = 3_500L)
    }

    suspend fun closeAndAwait(timeoutMs: Long = 3_500L) {
        if (isClosed && client == null) {
            closedDeferred.complete(Unit)
            return
        }
        val activeClient = client
        isClosed = true
        if (activeClient != null) {
            runCatching { activeClient.send(TdApi.Close()) { } }
            withTimeoutOrNull(timeoutMs) {
                closedDeferred.await()
            }
        } else {
            closedDeferred.complete(Unit)
        }
        client = null
        scope.cancel()
    }

    fun close() {
        isClosed = true
        runCatching {
            client?.send(TdApi.Close()) { }
        }
        if (client == null) {
            closedDeferred.complete(Unit)
        }
        client = null
        scope.cancel()
    }

    private suspend fun <T : TdApi.Object> send(function: TdApi.Function<T>): T {
        val activeClient = client ?: throw TelegramApiException.ApiError(-1, "TDLib client not initialized")
        return suspendCancellableCoroutine { cont ->
            try {
                activeClient.send(function) { result ->
                    when (result) {
                        is TdApi.Error -> {
                            val waitSec = parseFloodWaitSeconds(result.message ?: "")
                            if (result.code == 429 || waitSec > 0) {
                                val seconds = if (waitSec > 0) waitSec else 30
                                _floodWaitSeconds.value = seconds
                                _connectionStatus.value = AccountConnectionStatus.FLOOD_WAIT
                                if (cont.isActive) {
                                    cont.resumeWith(
                                        Result.failure(
                                            TelegramApiException.FloodWait(
                                                seconds,
                                                result.message ?: "FLOOD_WAIT_$seconds"
                                            )
                                        )
                                    )
                                }
                            } else {
                                if (cont.isActive) {
                                    cont.resumeWith(
                                        Result.failure(
                                            TelegramApiException.ApiError(
                                                result.code,
                                                result.message ?: "Telegram API error ${result.code}"
                                            )
                                        )
                                    )
                                }
                            }
                        }
                        else -> {
                            @Suppress("UNCHECKED_CAST")
                            if (cont.isActive) {
                                cont.resume(result as T)
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                if (cont.isActive) {
                    cont.resumeWith(
                        Result.failure(
                            TelegramApiException.NetworkError(t.message ?: "TDLib send failed")
                        )
                    )
                }
            }
        }
    }

    companion object {
        private val logLock = Any()
        @Volatile
        private var logConfigured = false

        private val SENSITIVE_KEYWORDS = listOf(
            "pay", "buy", "purchase", "checkout", "wallet", "ton", "stars", "confirm", "contract",
            "پرداخت", "خرید", "تراکنش", "تایید نهایی", "قرارداد", "کیف پول",
            "bezahlen", "kaufen", "vertrag", "bestätigen",
            "دفع", "شراء", "تأكيد العقد", "محفظة"
        )

        fun detectSensitiveButtonReason(buttonText: String, url: String?): String? {
            if (!url.isNullOrBlank()) return "External URL action"
            val lower = buttonText.lowercase()
            val matched = SENSITIVE_KEYWORDS.firstOrNull { lower.contains(it) }
            return matched?.let { "Sensitive keyword: $it" }
        }
    }
}
