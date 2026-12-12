package com.example.telegram

import android.content.Context
import com.example.data.SettingsDataStore
import com.example.data.TeleflowRepository
import com.example.data.db.AccountConnectionStatus
import com.example.data.db.AccountEntity
import com.example.data.db.LogEventType
import com.example.data.db.PeerType
import com.example.i18n.AppLanguage
import com.example.notifications.TeleflowNotifier
import com.example.security.KeystoreCrypto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.ConcurrentHashMap

data class StoredLoginCredentials(
    val apiId: Int,
    val apiHash: String,
    val phoneE164: String
)

private data class PendingLoginCredentials(
    val apiId: Int,
    val apiHash: String,
    val phoneE164: String
)

class TelegramAccountManager(
    private val context: Context,
    private val repository: TeleflowRepository,
    private val settingsDataStore: SettingsDataStore,
    private val notifier: TeleflowNotifier
) : TelegramDispatcher {
    private val exceptionHandler = CoroutineExceptionHandler { _, _ -> }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private val sessions = ConcurrentHashMap<Int, TdLibSession>()
    private val sessionCollectorJobs = ConcurrentHashMap<Int, Job>()
    private val syncLocks = ConcurrentHashMap<Int, Mutex>()
    private val sessionInitLocks = ConcurrentHashMap<Int, Mutex>()
    private val pendingCredentials = ConcurrentHashMap<Int, PendingLoginCredentials>()
    private val monitoredInlineChatIdsBySlot = ConcurrentHashMap<Int, Set<Long>>()

    private val _authFlowStates = MutableStateFlow<Map<Int, SessionAuthState>>(emptyMap())
    val authFlowStates: StateFlow<Map<Int, SessionAuthState>> = _authFlowStates.asStateFlow()

    private val _inlineEvents = MutableSharedFlow<IncomingInlineMessageEvent>(extraBufferCapacity = 256)
    val inlineEvents: SharedFlow<IncomingInlineMessageEvent> = _inlineEvents.asSharedFlow()

    fun restoreSavedSessions(language: AppLanguage) {
        scope.launch {
            restoreSavedSessionsAndAwait(language, timeoutMs = 12_000L)
        }
    }

    suspend fun restoreSavedSessionsAndAwait(language: AppLanguage, timeoutMs: Long = 12_000L) {
        val savedAccounts = repository.getAllAccounts()
        if (savedAccounts.isEmpty()) return
        coroutineScope {
            savedAccounts.map { account ->
                async {
                    val apiId = KeystoreCrypto.decrypt(account.encryptedApiId).toIntOrNull()
                    val apiHash = KeystoreCrypto.decrypt(account.encryptedApiHash)
                    if (apiId != null && apiId > 0 && apiHash.isNotBlank()) {
                        val session = ensureSessionStarted(account.slotId, apiId, apiHash, language.code)
                        session.nudgeConnectionWake()
                        waitForSessionConnected(session, timeoutMs)
                    }
                }
            }.awaitAll()
        }
    }

    suspend fun nudgeAllSessionsWake() {
        sessions.values.forEach { session ->
            runCatching { session.nudgeConnectionWake() }
        }
    }

    private suspend fun waitForSessionConnected(session: TdLibSession, timeoutMs: Long): Boolean {
        val alreadyReady = session.authState.value is SessionAuthState.Ready &&
            session.connectionStatus.value == AccountConnectionStatus.CONNECTED
        if (alreadyReady) return true
        if (session.authState.value is SessionAuthState.WaitingPhoneNumber) return false
        return withTimeoutOrNull(timeoutMs) {
            combine(session.authState, session.connectionStatus) { auth, conn ->
                (auth is SessionAuthState.Ready && conn == AccountConnectionStatus.CONNECTED) ||
                    auth is SessionAuthState.WaitingPhoneNumber
            }.first { it }
            session.authState.value is SessionAuthState.Ready
        } ?: (session.authState.value is SessionAuthState.Ready)
    }

    override suspend fun ensureSessionReady(accountSlot: Int, timeoutMs: Long): Boolean {
        val existing = sessions[accountSlot]
        if (existing != null) {
            if (existing.authState.value is SessionAuthState.Ready &&
                existing.connectionStatus.value == AccountConnectionStatus.CONNECTED
            ) {
                return true
            }
            existing.nudgeConnectionWake()
            return waitForSessionConnected(existing, timeoutMs)
        }
        val account = repository.getAccount(accountSlot) ?: return false
        val apiId = KeystoreCrypto.decrypt(account.encryptedApiId).toIntOrNull() ?: return false
        val apiHash = KeystoreCrypto.decrypt(account.encryptedApiHash)
        if (apiId <= 0 || apiHash.isBlank()) return false
        val prefs = settingsDataStore.preferencesFlow.first()
        val session = ensureSessionStarted(accountSlot, apiId, apiHash, prefs.language.code)
        session.nudgeConnectionWake()
        return waitForSessionConnected(session, timeoutMs)
    }

    suspend fun getStoredCredentials(slotId: Int): StoredLoginCredentials? {
        val account = repository.getAccount(slotId) ?: return null
        val apiId = KeystoreCrypto.decrypt(account.encryptedApiId).toIntOrNull() ?: return null
        val apiHash = KeystoreCrypto.decrypt(account.encryptedApiHash)
        val phone = KeystoreCrypto.decrypt(account.encryptedPhoneE164)
        if (apiId <= 0 || apiHash.isBlank() || phone.isBlank()) return null
        return StoredLoginCredentials(apiId, apiHash, phone)
    }

    override suspend fun sendTextMessage(accountSlot: Int, chatId: Long, text: String): Result<Unit> {
        val session = sessions[accountSlot]
            ?: return Result.failure(TelegramApiException.NetworkError("Session not initialized for slot $accountSlot"))
        return session.sendTextMessage(chatId, text).map { Unit }
    }

    override suspend fun clickInlineButton(
        accountSlot: Int,
        chatId: Long,
        messageId: Long,
        callbackData: ByteArray
    ): Result<String> {
        val session = sessions[accountSlot]
            ?: return Result.failure(TelegramApiException.NetworkError("Session not initialized for slot $accountSlot"))
        return session.clickInlineButton(chatId, messageId, callbackData)
    }

    override suspend fun scanRecentGroupMessages(accountSlot: Int, chatId: Long, limit: Int) {
        val session = sessions[accountSlot] ?: return
        session.scanRecentGroupMessagesForInlineButtons(chatId, limit)
    }

    override suspend fun refreshAccountTick(accountSlot: Int) {
        val account = repository.getAccount(accountSlot) ?: return
        if (account.telegramUserId == 0L) return
        if (account.connectionStatus == AccountConnectionStatus.AUTH_REQUIRED.name) return
        if (account.connectionStatus == AccountConnectionStatus.FLOOD_WAIT.name) {
            val session = sessions[accountSlot]
            if (session != null && session.floodWaitSeconds.value <= 0) {
                repository.upsertAccount(
                    account.copy(
                        connectionStatus = session.connectionStatus.value.name,
                        floodWaitSeconds = 0
                    )
                )
            }
            return
        }

        val ready = ensureSessionReady(accountSlot, timeoutMs = 2_500L)
        val session = sessions[accountSlot] ?: return
        val liveConn = session.connectionStatus.value
        val liveFlood = session.floodWaitSeconds.value
        if (account.connectionStatus != liveConn.name || account.floodWaitSeconds != liveFlood) {
            repository.upsertAccount(
                account.copy(
                    connectionStatus = liveConn.name,
                    floodWaitSeconds = liveFlood
                )
            )
        }
        if (ready && session.authState.value is SessionAuthState.Ready) {
            syncIncrementalPeersForSlot(accountSlot, session)
        }
    }

    fun startLoginSession(
        slotId: Int,
        apiId: Int,
        apiHash: String,
        phoneE164: String,
        languageCode: String
    ) {
        scope.launch {
            val slotMutex = sessionInitLocks.getOrPut(slotId) { Mutex() }
            slotMutex.withLock {
                // Keep credentials in memory ONLY until Telegram confirms AuthorizationStateReady!
                // Never insert an unauthenticated AccountEntity into Room before OTP/2FA finishes.
                pendingCredentials[slotId] = PendingLoginCredentials(
                    apiId = apiId,
                    apiHash = apiHash,
                    phoneE164 = phoneE164
                )

                val prevSession = sessions.remove(slotId)
                sessionCollectorJobs.remove(slotId)?.cancel()
                prevSession?.closeAndAwait()

                // If this slot is not already logged in in Room (or its session requires fresh auth after restore), clean TDLib db
                val existingAccount = repository.getAccount(slotId)
                if (existingAccount == null ||
                    existingAccount.telegramUserId == 0L ||
                    existingAccount.connectionStatus == AccountConnectionStatus.AUTH_REQUIRED.name
                ) {
                    File(context.filesDir, "tdlib_slot_$slotId").deleteRecursively()
                }

                _authFlowStates.value = _authFlowStates.value + (slotId to SessionAuthState.Initializing)

                val session = TdLibSession(context, slotId, apiId, apiHash, languageCode).apply {
                    monitoredInlineChatIdsBySlot[slotId]?.let { updateMonitoredInlineChatIds(it) }
                }
                sessions[slotId] = session
                attachCollectors(slotId, session, pendingPhoneE164 = phoneE164)
                session.start()
            }
        }
    }

    fun prepareSlotForLogin(slotId: Int) {
        scope.launch {
            val saved = repository.getAccount(slotId)
            if (saved == null || saved.telegramUserId == 0L) {
                _authFlowStates.value = _authFlowStates.value - slotId
            }
        }
    }

    fun cancelPendingLogin(slotId: Int) {
        scope.launch {
            val slotMutex = sessionInitLocks.getOrPut(slotId) { Mutex() }
            slotMutex.withLock {
                val saved = repository.getAccount(slotId)
                if (saved == null || saved.telegramUserId == 0L) {
                    pendingCredentials.remove(slotId)
                    val prevSession = sessions.remove(slotId)
                    sessionCollectorJobs.remove(slotId)?.cancel()
                    prevSession?.closeAndAwait()
                    File(context.filesDir, "tdlib_slot_$slotId").deleteRecursively()
                    _authFlowStates.value = _authFlowStates.value - slotId
                }
            }
        }
    }

    private suspend fun ensureSessionStarted(
        slotId: Int,
        apiId: Int,
        apiHash: String,
        languageCode: String
    ): TdLibSession {
        val slotMutex = sessionInitLocks.getOrPut(slotId) { Mutex() }
        return slotMutex.withLock {
            sessions[slotId]?.let { return@withLock it }
            val session = TdLibSession(context, slotId, apiId, apiHash, languageCode).apply {
                monitoredInlineChatIdsBySlot[slotId]?.let { updateMonitoredInlineChatIds(it) }
            }
            sessions[slotId] = session
            attachCollectors(slotId, session, pendingPhoneE164 = null)
            session.start()
            session
        }
    }

    private fun attachCollectors(
        slotId: Int,
        session: TdLibSession,
        pendingPhoneE164: String?
    ) {
        var phoneSubmitted = false
        val job = scope.launch {
            launch {
                try {
                    session.authState.collect { state ->
                        runCatching {
                            when (state) {
                                is SessionAuthState.WaitingPhoneNumber -> {
                                    _authFlowStates.value = _authFlowStates.value + (slotId to state)
                                    if (!phoneSubmitted && !pendingPhoneE164.isNullOrBlank()) {
                                        phoneSubmitted = true
                                        val res = session.submitPhoneNumber(pendingPhoneE164)
                                        res.onFailure { err ->
                                            _authFlowStates.value = _authFlowStates.value + (
                                                slotId to SessionAuthState.Error(
                                                    err.message ?: "Phone number rejected",
                                                    (err as? TelegramApiException.FloodWait)?.seconds ?: 0
                                                )
                                            )
                                        }
                                    } else if (pendingPhoneE164 == null) {
                                        repository.getAccount(slotId)?.let { acc ->
                                            if (acc.connectionStatus != AccountConnectionStatus.AUTH_REQUIRED.name) {
                                                repository.upsertAccount(
                                                    acc.copy(connectionStatus = AccountConnectionStatus.AUTH_REQUIRED.name)
                                                )
                                            }
                                        }
                                        val prefs = settingsDataStore.preferencesFlow.first()
                                        notifier.notifyAuthRequired(slotId, prefs)
                                    }
                                }
                                is SessionAuthState.Ready -> {
                                    val existing = repository.getAccount(slotId)
                                    val creds = pendingCredentials.remove(slotId)
                                    val e164 = creds?.phoneE164
                                        ?: if (state.phoneNumber.isNotBlank()) "+" + state.phoneNumber.trimStart('+') else ""

                                    val entity = (existing ?: AccountEntity(slotId = slotId)).copy(
                                        telegramUserId = state.userId,
                                        displayName = state.displayName,
                                        username = state.username,
                                        maskedPhone = if (e164.isNotBlank()) {
                                            KeystoreCrypto.maskPhoneNumber(e164)
                                        } else existing?.maskedPhone.orEmpty(),
                                        encryptedApiId = creds?.let { KeystoreCrypto.encrypt(it.apiId.toString()) }
                                            ?: existing?.encryptedApiId.orEmpty(),
                                        encryptedApiHash = creds?.let { KeystoreCrypto.encrypt(it.apiHash) }
                                            ?: existing?.encryptedApiHash.orEmpty(),
                                        encryptedPhoneE164 = if (e164.isNotBlank()) KeystoreCrypto.encrypt(e164)
                                            else existing?.encryptedPhoneE164.orEmpty(),
                                        tdlibDirName = "tdlib_slot_$slotId",
                                        avatarLocalPath = state.avatarLocalPath ?: existing?.avatarLocalPath,
                                        connectionStatus = AccountConnectionStatus.CONNECTED.name,
                                        floodWaitSeconds = 0
                                    )
                                    repository.upsertAccount(entity)
                                    repository.addLog(
                                        accountSlot = slotId,
                                        eventType = LogEventType.ACCOUNT_CONNECTED,
                                        title = "Account 0$slotId connected",
                                        detail = "${state.displayName} (${entity.maskedPhone})"
                                    )
                                    // Emit Ready ONLY after Room persistence finishes so closeAuthFlow() sees the saved account.
                                    _authFlowStates.value = _authFlowStates.value + (slotId to state)
                                    syncPeersForAccount(slotId)
                                }
                                is SessionAuthState.Error -> {
                                    _authFlowStates.value = _authFlowStates.value + (slotId to state)
                                    repository.addLog(
                                        accountSlot = slotId,
                                        eventType = LogEventType.TELEGRAM_ERROR,
                                        title = "Telegram auth error",
                                        detail = state.message
                                    )
                                }
                                else -> {
                                    _authFlowStates.value = _authFlowStates.value + (slotId to state)
                                }
                            }
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                }
            }

            launch {
                try {
                    session.connectionStatus.collect { status ->
                        runCatching {
                            val existing = repository.getAccount(slotId) ?: return@runCatching
                            val prev = existing.connectionStatus
                            if (prev != status.name) {
                                repository.upsertAccount(
                                    existing.copy(
                                        connectionStatus = status.name,
                                        floodWaitSeconds = session.floodWaitSeconds.value
                                    )
                                )
                                val prefs = settingsDataStore.preferencesFlow.first()
                                if (status == AccountConnectionStatus.DISCONNECTED && prev == AccountConnectionStatus.CONNECTED.name) {
                                    notifier.notifyConnectionLost(slotId, prefs)
                                    repository.addLog(slotId, LogEventType.ACCOUNT_DISCONNECTED, "Connection lost", existing.displayName)
                                } else if (status == AccountConnectionStatus.CONNECTED && prev == AccountConnectionStatus.DISCONNECTED.name) {
                                    notifier.notifyConnectionRestored(slotId, prefs)
                                    repository.addLog(slotId, LogEventType.ACCOUNT_CONNECTED, "Connection restored", existing.displayName)
                                }
                            }
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                }
            }

            launch {
                try {
                    session.inlineMessageEvents.collect { event ->
                        runCatching { _inlineEvents.emit(event) }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                }
            }

            launch {
                try {
                    session.peerDeltaSignals.conflate().collect {
                        delay(300L)
                        if (session.authState.value is SessionAuthState.Ready) {
                            runCatching { syncIncrementalPeersForSlot(slotId, session) }
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                }
            }
        }
        sessionCollectorJobs[slotId] = job
    }

    private suspend fun syncIncrementalPeersForSlot(slotId: Int, session: TdLibSession) {
        val mutex = syncLocks.getOrPut(slotId) { Mutex() }
        mutex.withLock {
            if (session.authState.value !is SessionAuthState.Ready) return
            val delta = session.syncIncrementalPeers().getOrNull() ?: return
            if (delta.upserts.isEmpty() && delta.removedChatIds.isEmpty()) return
            val changed = repository.applyIncrementalPeerDiff(
                slotId = slotId,
                upserts = delta.upserts,
                removedChatIds = delta.removedChatIds
            )
            if (changed) {
                val missingAvatars = delta.upserts.filter {
                    it.avatarFileId != 0 && it.avatarLocalPath.isNullOrBlank()
                }
                if (missingAvatars.isNotEmpty()) {
                    scope.launch {
                        session.downloadMissingAvatars(missingAvatars) { compositeId, localPath ->
                            repository.updatePeerAvatar(compositeId, localPath)
                        }
                    }
                }
            }
        }
    }

    suspend fun submitAuthCode(slotId: Int, code: String): Result<Unit> {
        val session = sessions[slotId] ?: return Result.failure(IllegalStateException("No active session"))
        return session.submitAuthCode(code)
    }

    suspend fun resendAuthCode(slotId: Int): Result<Unit> {
        val session = sessions[slotId] ?: return Result.failure(IllegalStateException("No active session"))
        return session.resendAuthCode()
    }

    suspend fun submitTwoFactorPassword(slotId: Int, password: String): Result<Unit> {
        val session = sessions[slotId] ?: return Result.failure(IllegalStateException("No active session"))
        return session.submitPassword(password)
    }

    suspend fun syncPeersForAccount(slotId: Int): Result<Int> {
        val mutex = syncLocks.getOrPut(slotId) { Mutex() }
        return mutex.withLock {
            val session = sessions[slotId] ?: return@withLock Result.failure(IllegalStateException("Session not connected"))
            val prefs = settingsDataStore.preferencesFlow.first()
            val result = session.syncPeers(prefs.language)
            result.onSuccess { peers ->
                repository.syncDiffPeersForAccount(slotId, peers)
                val contacts = peers.count { it.peerType == PeerType.CONTACT.name }
                val groups = peers.count { it.peerType == PeerType.GROUP.name }
                val channels = peers.count { it.peerType == PeerType.CHANNEL.name }
                repository.getAccount(slotId)?.let { acc ->
                    repository.upsertAccount(
                        acc.copy(
                            contactsCount = contacts,
                            groupsCount = groups,
                            channelsCount = channels,
                            lastSyncedAt = System.currentTimeMillis()
                        )
                    )
                }
                // Background progressive avatar fetch after list is already displayed
                scope.launch {
                    val savedPeers = repository.getPeersForAccount(slotId)
                    session.downloadMissingAvatars(savedPeers) { compositeId, localPath ->
                        repository.updatePeerAvatar(compositeId, localPath)
                    }
                }
            }
            result.map { it.size }
        }
    }

    suspend fun reconnectAccount(slotId: Int) {
        val account = repository.getAccount(slotId) ?: return
        val apiId = KeystoreCrypto.decrypt(account.encryptedApiId).toIntOrNull() ?: return
        val apiHash = KeystoreCrypto.decrypt(account.encryptedApiHash)
        if (apiId <= 0 || apiHash.isBlank()) return
        val prefs = settingsDataStore.preferencesFlow.first()
        val slotMutex = sessionInitLocks.getOrPut(slotId) { Mutex() }
        val prev = slotMutex.withLock {
            sessionCollectorJobs.remove(slotId)?.cancel()
            sessions.remove(slotId)
        }
        prev?.closeAndAwait()
        ensureSessionStarted(slotId, apiId, apiHash, prefs.language.code)
    }

    suspend fun disconnectAndRemoveAccount(slotId: Int) {
        val account = repository.getAccount(slotId)
        val slotMutex = sessionInitLocks.getOrPut(slotId) { Mutex() }
        slotMutex.withLock {
            pendingCredentials.remove(slotId)
            val prevSession = sessions.remove(slotId)
            sessionCollectorJobs.remove(slotId)?.cancel()
            prevSession?.logOutAndClose()
            File(context.filesDir, "tdlib_slot_$slotId").deleteRecursively()
        }
        _authFlowStates.value = _authFlowStates.value - slotId
        repository.pauseTasksForAccount(slotId)
        repository.deleteAccount(slotId)
        repository.addLog(
            slotId,
            LogEventType.ACCOUNT_DISCONNECTED,
            "Account 0$slotId disconnected",
            account?.displayName ?: "Slot $slotId"
        )
        val remaining = repository.getAllAccounts().firstOrNull()
        if (remaining != null) {
            settingsDataStore.setActiveAccountSlot(remaining.slotId)
        }
    }

    fun updateMonitoredInlineChatIds(slotsToChatIds: Map<Int, Set<Long>>) {
        listOf(1, 2).forEach { slot ->
            val chatIds = slotsToChatIds[slot] ?: emptySet()
            monitoredInlineChatIdsBySlot[slot] = chatIds
            sessions[slot]?.updateMonitoredInlineChatIds(chatIds)
        }
    }

    fun getSession(slotId: Int): TdLibSession? = sessions[slotId]
}
