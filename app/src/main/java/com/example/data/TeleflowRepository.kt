package com.example.data

import androidx.room.withTransaction
import com.example.data.db.AccountDao
import com.example.data.db.AccountEntity
import com.example.data.db.ActivityLogDao
import com.example.data.db.ActivityLogEntity
import com.example.data.db.AppSettingsDao
import com.example.data.db.AppSettingsEntity
import com.example.data.db.AutomationBlockEntity
import com.example.data.db.AutomationTaskDao
import com.example.data.db.AutomationTaskEntity
import com.example.data.db.AutomationWorkflowDao
import com.example.data.db.AutomationWorkflowEntity
import com.example.data.db.CachedPeerDao
import com.example.data.db.CachedPeerEntity
import com.example.data.db.LogEventType
import com.example.data.db.PendingInlineConfirmationDao
import com.example.data.db.PendingInlineConfirmationEntity
import com.example.data.db.TaskStatus
import com.example.data.db.TeleflowDatabase
import com.example.data.db.WorkflowStepStatus
import com.example.i18n.AppLanguage
import com.example.security.KeystoreCrypto
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.text.Collator
import java.util.Locale

interface TeleflowTaskStore {
    suspend fun getAllActiveTasks(): List<AutomationTaskEntity>
    suspend fun getAllEnabledTasks(): List<AutomationTaskEntity>
    suspend fun claimTaskForExecution(taskId: Long, expectedSlotKey: String, executionId: String): Boolean
    suspend fun recoverStuckRunningTasks(): Int
    suspend fun getTaskById(taskId: Long): AutomationTaskEntity?
    suspend fun updateTask(task: AutomationTaskEntity)
    suspend fun updateTaskRuntime(task: AutomationTaskEntity, triggerBackup: Boolean = false) {
        updateTask(task)
    }
    suspend fun addLog(accountSlot: Int, eventType: LogEventType, title: String, detail: String)
    suspend fun insertPendingConfirmation(item: PendingInlineConfirmationEntity): Long
    suspend fun deletePendingConfirmation(id: Long)
}

interface TeleflowWorkflowStore {
    suspend fun getActiveWorkflows(): List<AutomationWorkflowEntity>
    suspend fun getEnabledWorkflows(): List<AutomationWorkflowEntity>
    suspend fun getWorkflowById(workflowId: Long): AutomationWorkflowEntity?
    suspend fun getBlocksForWorkflow(workflowId: Long): List<AutomationBlockEntity>
    suspend fun getBlockById(blockId: Long): AutomationBlockEntity?
    suspend fun claimWorkflowForExecution(workflowId: Long, executionId: String): Boolean
    suspend fun recoverStuckRunningWorkflows(): Int
    suspend fun updateWorkflowRuntime(workflow: AutomationWorkflowEntity, triggerBackup: Boolean = false)
    suspend fun updateBlockRuntime(block: AutomationBlockEntity, triggerBackup: Boolean = false)
}

class TeleflowRepository(private val db: TeleflowDatabase) : TeleflowTaskStore, TeleflowWorkflowStore {
    private val accountDao: AccountDao = db.accountDao()
    private val peerDao: CachedPeerDao = db.cachedPeerDao()
    private val taskDao: AutomationTaskDao = db.automationTaskDao()
    private val logDao: ActivityLogDao = db.activityLogDao()
    private val pendingDao: PendingInlineConfirmationDao = db.pendingInlineConfirmationDao()
    private val appSettingsDao: AppSettingsDao = db.appSettingsDao()
    private val workflowDao: AutomationWorkflowDao = db.automationWorkflowDao()

    val accountsFlow: Flow<List<AccountEntity>> = accountDao.observeAccounts()
    val allTasksFlow: Flow<List<AutomationTaskEntity>> = taskDao.observeAllTasks()
    val allWorkflowsFlow: Flow<List<AutomationWorkflowEntity>> = workflowDao.observeAllWorkflows()
    val allWorkflowBlocksFlow: Flow<List<AutomationBlockEntity>> = workflowDao.observeAllBlocks()
    val recentLogsFlow: Flow<List<ActivityLogEntity>> = logDao.observeRecentLogs()
    val pendingConfirmationsFlow: Flow<List<PendingInlineConfirmationEntity>> = pendingDao.observeAll()
    val appSettingsFlow: Flow<AppSettingsEntity?> = appSettingsDao.observeSettings()

    @Volatile
    var onDataMutated: ((allowEmptyOverwrite: Boolean) -> Unit)? = null

    fun observePeersForAccount(slotId: Int): Flow<List<CachedPeerEntity>> =
        peerDao.observePeersForAccount(slotId)

    fun observeTasksForAccount(slotId: Int): Flow<List<AutomationTaskEntity>> =
        taskDao.observeTasksForAccount(slotId)

    fun observeWorkflowsForGroup(slotId: Int, chatId: Long): Flow<List<AutomationWorkflowEntity>> =
        workflowDao.observeWorkflowsForGroup(slotId, chatId)

    suspend fun getAllAccounts(): List<AccountEntity> = accountDao.getAllAccounts()
    suspend fun getAccount(slotId: Int): AccountEntity? = accountDao.getAccount(slotId)

    suspend fun getAppSettings(): AppSettingsEntity? = appSettingsDao.getSettings()

    suspend fun upsertAppSettings(settings: AppSettingsEntity, triggerBackup: Boolean = false) {
        db.withTransaction {
            appSettingsDao.upsertSettings(settings)
        }
        if (triggerBackup) {
            onDataMutated?.invoke(false)
        }
    }

    suspend fun syncPreferencesToDb(prefs: AppPreferences, triggerBackup: Boolean = false) {
        val entity = AppSettingsEntity(
            id = 1,
            languageCode = prefs.language.code,
            themeVariantCode = prefs.themeVariant.code,
            notificationsEnabled = prefs.notificationsEnabled,
            use24HourTime = prefs.use24HourTime,
            useIsoDateFormat = prefs.useIsoDateFormat,
            hapticFeedbackEnabled = prefs.hapticFeedbackEnabled,
            animationsEnabled = prefs.animationsEnabled,
            animationSpeedCode = prefs.animationSpeed.code,
            autoRestartOnBoot = prefs.autoRestartOnBoot,
            appLockEnabled = prefs.appLockEnabled,
            lockTypeCode = prefs.lockType.code,
            biometricEnabled = prefs.biometricEnabled,
            pinHash = prefs.pinHash,
            activeAccountSlot = prefs.activeAccountSlot,
            cloudBackendEnabled = prefs.cloudBackendEnabled,
            cloudBackendUrl = prefs.cloudBackendUrl,
            encryptedCloudToken = prefs.encryptedCloudToken,
            updatedAtMs = System.currentTimeMillis()
        )
        upsertAppSettings(entity, triggerBackup = triggerBackup)
    }

    suspend fun upsertAccount(account: AccountEntity) {
        db.withTransaction {
            accountDao.upsertAccount(account)
        }
        if (account.telegramUserId != 0L) {
            onDataMutated?.invoke(false)
        }
    }

    suspend fun deleteAccount(slotId: Int) {
        db.withTransaction {
            accountDao.deleteAccount(slotId)
            peerDao.clearPeersForAccount(slotId)
            taskDao.deleteTasksForAccount(slotId)
            workflowDao.deleteWorkflowsForAccount(slotId)
            logDao.clearLogsForAccount(slotId)
            pendingDao.deleteByAccountSlot(slotId)
            val currentSettings = appSettingsDao.getSettings()
            if (currentSettings != null && currentSettings.activeAccountSlot == slotId) {
                val remainingSlot = accountDao.getAllAccounts().firstOrNull()?.slotId ?: 1
                appSettingsDao.upsertSettings(
                    currentSettings.copy(
                        activeAccountSlot = remainingSlot,
                        updatedAtMs = System.currentTimeMillis()
                    )
                )
            }
        }
        onDataMutated?.invoke(true)
    }

    suspend fun replacePeersForAccount(slotId: Int, peers: List<CachedPeerEntity>) {
        syncDiffPeersForAccount(slotId, peers)
    }

    /**
     * Diff-based sync inside a Room transaction so cached peers & avatars never land half-written.
     */
    suspend fun syncDiffPeersForAccount(slotId: Int, freshPeers: List<CachedPeerEntity>) {
        var mutated = false
        db.withTransaction {
            val existingByChat = peerDao.getPeersForAccount(slotId).associateBy { it.chatId }
            val freshByChat = freshPeers.associateBy { it.chatId }

            val toDelete = existingByChat.keys.filter { it !in freshByChat }
            toDelete.chunked(500).forEach { chunk ->
                peerDao.deletePeersByChatIds(slotId, chunk)
                mutated = true
            }

            val toUpsert = mutableListOf<CachedPeerEntity>()
            for (fresh in freshPeers) {
                val existing = existingByChat[fresh.chatId]
                val merged = if (existing != null && fresh.avatarLocalPath.isNullOrBlank() &&
                    existing.avatarFileId == fresh.avatarFileId && !existing.avatarLocalPath.isNullOrBlank()
                ) {
                    fresh.copy(avatarLocalPath = existing.avatarLocalPath)
                } else {
                    fresh
                }
                if (existing == null ||
                    existing.title != merged.title ||
                    existing.firstName != merged.firstName ||
                    existing.lastName != merged.lastName ||
                    existing.username != merged.username ||
                    existing.peerType != merged.peerType ||
                    existing.memberCount != merged.memberCount ||
                    existing.isReachable != merged.isReachable ||
                    existing.avatarLocalPath != merged.avatarLocalPath ||
                    existing.avatarFileId != merged.avatarFileId
                ) {
                    toUpsert.add(merged)
                }
            }
            if (toUpsert.isNotEmpty()) {
                toUpsert.chunked(500).forEach { chunk ->
                    peerDao.upsertPeers(chunk)
                }
                mutated = true
            }
        }
        if (mutated) {
            onDataMutated?.invoke(false)
        }
    }

    /**
     * Applies only dirty/added/removed chats inside an atomic transaction.
     */
    suspend fun applyIncrementalPeerDiff(
        slotId: Int,
        upserts: List<CachedPeerEntity>,
        removedChatIds: Set<Long>
    ): Boolean {
        if (upserts.isEmpty() && removedChatIds.isEmpty()) return false
        var changed = false
        db.withTransaction {
            val existingPeers = peerDao.getPeersForAccount(slotId)
            val delta = computeIncrementalPeerDelta(existingPeers, upserts, removedChatIds)
            if (!delta.hasChanges) return@withTransaction

            if (delta.toDeleteChatIds.isNotEmpty()) {
                delta.toDeleteChatIds.chunked(500).forEach { chunk ->
                    peerDao.deletePeersByChatIds(slotId, chunk)
                }
            }
            if (delta.toUpsert.isNotEmpty()) {
                delta.toUpsert.chunked(500).forEach { chunk ->
                    peerDao.upsertPeers(chunk)
                }
            }

            val currentAcc = accountDao.getAccount(slotId)
            if (currentAcc != null && (
                    currentAcc.contactsCount != delta.contactsCount ||
                        currentAcc.groupsCount != delta.groupsCount ||
                        currentAcc.channelsCount != delta.channelsCount
                    )
            ) {
                accountDao.upsertAccount(
                    currentAcc.copy(
                        contactsCount = delta.contactsCount,
                        groupsCount = delta.groupsCount,
                        channelsCount = delta.channelsCount,
                        lastSyncedAt = System.currentTimeMillis()
                    )
                )
            }
            changed = true
        }
        if (changed) {
            onDataMutated?.invoke(false)
        }
        return changed
    }

    suspend fun updatePeerAvatar(compositeId: String, localPath: String) {
        peerDao.updatePeerAvatar(compositeId, localPath, System.currentTimeMillis())
    }

    suspend fun getPeersForAccount(slotId: Int): List<CachedPeerEntity> =
        peerDao.getPeersForAccount(slotId)

    suspend fun getAllTasksSnapshot(): List<AutomationTaskEntity> = taskDao.getAllTasksSnapshot()
    suspend fun getRecentLogsSnapshot(limit: Int = 250): List<ActivityLogEntity> =
        logDao.getRecentLogsSnapshot(limit)
    suspend fun getPendingConfirmationsSnapshot(): List<PendingInlineConfirmationEntity> =
        pendingDao.getAllSnapshot()

    override suspend fun getAllActiveTasks(): List<AutomationTaskEntity> = taskDao.getAllActiveTasks()
    override suspend fun getAllEnabledTasks(): List<AutomationTaskEntity> = taskDao.getAllEnabledTasks()
    override suspend fun claimTaskForExecution(taskId: Long, expectedSlotKey: String, executionId: String): Boolean =
        taskDao.claimTaskForExecution(taskId, expectedSlotKey, executionId) > 0

    override suspend fun recoverStuckRunningTasks(): Int = taskDao.recoverStuckRunningTasks()
    override suspend fun getTaskById(taskId: Long): AutomationTaskEntity? = taskDao.getTaskById(taskId)

    suspend fun insertTask(task: AutomationTaskEntity): Long {
        val id = db.withTransaction {
            taskDao.insertTask(task)
        }
        onDataMutated?.invoke(false)
        return id
    }

    override suspend fun updateTask(task: AutomationTaskEntity) {
        db.withTransaction {
            taskDao.updateTask(task)
        }
        onDataMutated?.invoke(false)
    }

    override suspend fun updateTaskRuntime(task: AutomationTaskEntity, triggerBackup: Boolean) {
        db.withTransaction {
            taskDao.updateTask(task)
        }
        if (triggerBackup) {
            onDataMutated?.invoke(false)
        }
    }

    suspend fun deleteTaskById(taskId: Long) {
        db.withTransaction {
            taskDao.deleteTaskById(taskId)
            pendingDao.deleteByTaskId(taskId)
        }
        onDataMutated?.invoke(true)
    }

    suspend fun pauseAllTasks() {
        db.withTransaction {
            taskDao.pauseAllTasks()
            workflowDao.pauseAllWorkflows()
        }
        onDataMutated?.invoke(false)
    }

    suspend fun pauseTasksForAccount(slotId: Int) {
        db.withTransaction {
            taskDao.pauseTasksForAccount(slotId)
            workflowDao.pauseWorkflowsForAccount(slotId)
        }
        onDataMutated?.invoke(false)
    }

    // --- Visual Block-Based Workflows ---
    suspend fun getAllWorkflowsSnapshot(): List<AutomationWorkflowEntity> = workflowDao.getAllWorkflowsSnapshot()
    suspend fun getAllWorkflowBlocksSnapshot(): List<AutomationBlockEntity> = workflowDao.getAllBlocksSnapshot()
    override suspend fun getActiveWorkflows(): List<AutomationWorkflowEntity> = workflowDao.getActiveWorkflows()
    override suspend fun getEnabledWorkflows(): List<AutomationWorkflowEntity> = workflowDao.getEnabledWorkflows()
    override suspend fun getWorkflowById(workflowId: Long): AutomationWorkflowEntity? =
        workflowDao.getWorkflowById(workflowId)
    override suspend fun getBlocksForWorkflow(workflowId: Long): List<AutomationBlockEntity> =
        workflowDao.getBlocksForWorkflow(workflowId)
    override suspend fun getBlockById(blockId: Long): AutomationBlockEntity? =
        workflowDao.getBlockById(blockId)

    override suspend fun claimWorkflowForExecution(workflowId: Long, executionId: String): Boolean =
        workflowDao.claimWorkflowForExecution(workflowId, executionId) > 0

    override suspend fun recoverStuckRunningWorkflows(): Int = db.withTransaction {
        workflowDao.resetRunningBlockSteps()
        workflowDao.recoverStuckRunningWorkflows()
    }

    suspend fun saveWorkflowWithBlocks(
        workflow: AutomationWorkflowEntity,
        blocks: List<AutomationBlockEntity>
    ): Long {
        val savedId = db.withTransaction {
            val wfId = if (workflow.id == 0L) {
                workflowDao.insertWorkflow(workflow)
            } else {
                workflowDao.updateWorkflow(workflow)
                workflow.id
            }
            workflowDao.deleteBlocksForWorkflow(wfId)
            val normalized = blocks.mapIndexed { idx, b ->
                b.copy(
                    id = 0L,
                    workflowId = wfId,
                    orderIndex = idx
                )
            }
            if (normalized.isNotEmpty()) {
                workflowDao.insertBlocks(normalized)
            }
            wfId
        }
        onDataMutated?.invoke(false)
        return savedId
    }

    suspend fun duplicateWorkflow(workflowId: Long, copySuffix: String = "Copy"): Long? {
        val duplicatedId = db.withTransaction {
            val orig = workflowDao.getWorkflowById(workflowId) ?: return@withTransaction null
            val origBlocks = workflowDao.getBlocksForWorkflow(workflowId)
            val now = System.currentTimeMillis()
            val newWorkflowId = workflowDao.insertWorkflow(
                orig.copy(
                    id = 0L,
                    name = "${orig.name} ($copySuffix)",
                    isEnabled = false,
                    status = TaskStatus.PAUSED.name,
                    currentStepIndex = 0,
                    cyclesCompleted = 0,
                    waitingUntilMs = 0L,
                    lastRunAtMs = 0L,
                    nextRunAtMs = 0L,
                    lastExecutionId = "",
                    lastErrorMessage = "",
                    createdAtMs = now
                )
            )
            if (origBlocks.isNotEmpty()) {
                workflowDao.insertBlocks(
                    origBlocks.mapIndexed { idx, b ->
                        b.copy(
                            id = 0L,
                            workflowId = newWorkflowId,
                            orderIndex = idx,
                            clicksExecuted = 0,
                            lastExecutedSlotKey = "",
                            stepStatus = WorkflowStepStatus.IDLE.name,
                            lastStepRunAtMs = 0L,
                            lastStepError = ""
                        )
                    }
                )
            }
            newWorkflowId
        }
        if (duplicatedId != null) {
            onDataMutated?.invoke(false)
        }
        return duplicatedId
    }

    override suspend fun updateWorkflowRuntime(workflow: AutomationWorkflowEntity, triggerBackup: Boolean) {
        db.withTransaction {
            workflowDao.updateWorkflow(workflow)
        }
        if (triggerBackup) {
            onDataMutated?.invoke(false)
        }
    }

    override suspend fun updateBlockRuntime(block: AutomationBlockEntity, triggerBackup: Boolean) {
        db.withTransaction {
            workflowDao.updateBlock(block)
        }
        if (triggerBackup) {
            onDataMutated?.invoke(false)
        }
    }

    suspend fun deleteWorkflowById(workflowId: Long) {
        db.withTransaction {
            workflowDao.deleteBlocksForWorkflow(workflowId)
            workflowDao.deleteWorkflowById(workflowId)
        }
        onDataMutated?.invoke(true)
    }

    suspend fun restoreSnapshot(
        accounts: List<AccountEntity>,
        peers: List<CachedPeerEntity>,
        tasks: List<AutomationTaskEntity>,
        logs: List<ActivityLogEntity> = emptyList(),
        pendingConfirmations: List<PendingInlineConfirmationEntity> = emptyList(),
        appSettings: AppSettingsEntity? = null,
        workflows: List<AutomationWorkflowEntity> = emptyList(),
        workflowBlocks: List<AutomationBlockEntity> = emptyList()
    ) {
        db.withTransaction {
            accountDao.clearAllAccounts()
            peerDao.clearAllPeers()
            taskDao.clearAllTasks()
            workflowDao.clearAllBlocks()
            workflowDao.clearAllWorkflows()
            logDao.clearAllLogs()
            pendingDao.clearAll()

            accounts.forEach { accountDao.upsertAccount(it) }
            if (peers.isNotEmpty()) {
                peers.chunked(500).forEach { chunk ->
                    peerDao.upsertPeers(chunk)
                }
            }
            if (tasks.isNotEmpty()) {
                taskDao.insertTasks(tasks)
            }
            if (workflows.isNotEmpty()) {
                workflowDao.insertWorkflows(workflows)
            }
            val validWorkflowIds = workflows.map { it.id }.toSet()
            val blocksToInsert = workflowBlocks.filter { it.workflowId in validWorkflowIds }
            if (blocksToInsert.isNotEmpty()) {
                workflowDao.insertBlocks(blocksToInsert)
            }
            if (logs.isNotEmpty()) {
                logDao.insertLogs(logs.take(MAX_STORED_LOGS))
                logDao.pruneOldLogs(MAX_STORED_LOGS)
            }
            if (pendingConfirmations.isNotEmpty()) {
                pendingDao.insertAll(pendingConfirmations)
            }
            if (appSettings != null) {
                appSettingsDao.upsertSettings(appSettings)
            }
        }
    }

    suspend fun replaceWithFreshDatabase(freshSettings: AppSettingsEntity = AppSettingsEntity()) {
        db.withTransaction {
            accountDao.clearAllAccounts()
            peerDao.clearAllPeers()
            taskDao.clearAllTasks()
            workflowDao.clearAllBlocks()
            workflowDao.clearAllWorkflows()
            logDao.clearAllLogs()
            pendingDao.clearAll()
            appSettingsDao.upsertSettings(freshSettings)
        }
    }

    override suspend fun addLog(
        accountSlot: Int,
        eventType: LogEventType,
        title: String,
        detail: String
    ) {
        db.withTransaction {
            logDao.insertLog(
                ActivityLogEntity(
                    accountSlot = accountSlot,
                    eventType = eventType.name,
                    title = KeystoreCrypto.sanitizeLogMessage(title),
                    detail = KeystoreCrypto.sanitizeLogMessage(detail),
                    timestampMs = System.currentTimeMillis()
                )
            )
            logDao.pruneOldLogs(MAX_STORED_LOGS)
        }
    }

    override suspend fun insertPendingConfirmation(item: PendingInlineConfirmationEntity): Long =
        db.withTransaction { pendingDao.insert(item) }

    override suspend fun deletePendingConfirmation(id: Long) {
        db.withTransaction { pendingDao.deleteById(id) }
    }

    data class IncrementalPeerDeltaResult(
        val toUpsert: List<CachedPeerEntity>,
        val toDeleteChatIds: List<Long>,
        val contactsCount: Int,
        val groupsCount: Int,
        val channelsCount: Int
    ) {
        val hasChanges: Boolean get() = toUpsert.isNotEmpty() || toDeleteChatIds.isNotEmpty()
    }

    companion object {
        const val MAX_STORED_LOGS = 500
        private val json = Json { ignoreUnknownKeys = true }

        fun computeIncrementalPeerDelta(
            existingPeers: List<CachedPeerEntity>,
            freshUpserts: List<CachedPeerEntity>,
            removedChatIds: Set<Long>
        ): IncrementalPeerDeltaResult {
            val existingByChat = existingPeers.associateBy { it.chatId }
            val resultByChat = existingByChat.toMutableMap()

            val toDelete = removedChatIds.filter { it in existingByChat }
            toDelete.forEach { resultByChat.remove(it) }

            val toUpsert = mutableListOf<CachedPeerEntity>()
            for (fresh in freshUpserts) {
                val existing = existingByChat[fresh.chatId]
                val merged = if (existing != null && fresh.avatarLocalPath.isNullOrBlank() &&
                    existing.avatarFileId == fresh.avatarFileId && !existing.avatarLocalPath.isNullOrBlank()
                ) {
                    fresh.copy(avatarLocalPath = existing.avatarLocalPath)
                } else {
                    fresh
                }
                if (existing == null ||
                    existing.title != merged.title ||
                    existing.firstName != merged.firstName ||
                    existing.lastName != merged.lastName ||
                    existing.username != merged.username ||
                    existing.peerType != merged.peerType ||
                    existing.memberCount != merged.memberCount ||
                    existing.isReachable != merged.isReachable ||
                    existing.avatarLocalPath != merged.avatarLocalPath ||
                    existing.avatarFileId != merged.avatarFileId
                ) {
                    toUpsert.add(merged)
                    resultByChat[merged.chatId] = merged
                }
            }

            val finalPeers = resultByChat.values
            return IncrementalPeerDeltaResult(
                toUpsert = toUpsert,
                toDeleteChatIds = toDelete,
                contactsCount = finalPeers.count { it.peerType == com.example.data.db.PeerType.CONTACT.name },
                groupsCount = finalPeers.count { it.peerType == com.example.data.db.PeerType.GROUP.name },
                channelsCount = finalPeers.count { it.peerType == com.example.data.db.PeerType.CHANNEL.name }
            )
        }

        fun encodeLongList(ids: List<Long>): String = json.encodeToString(ids)
        fun decodeLongList(raw: String): List<Long> =
            runCatching { json.decodeFromString<List<Long>>(raw) }.getOrDefault(emptyList())

        fun encodeStringList(names: List<String>): String = json.encodeToString(names)
        fun decodeStringList(raw: String): List<String> =
            runCatching { json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())

        private const val PERSIAN_ALPHABET_ORDER =
            "آابپتثجچحخدذرزژسشصضطظعغفقکگلمنوهیءأإؤئيكة"

        private fun persianCharRank(ch: Char): Int {
            val normalized = when (ch) {
                'ك' -> 'ک'
                'ي', 'ى' -> 'ی'
                else -> ch
            }
            val idx = PERSIAN_ALPHABET_ORDER.indexOf(normalized)
            return if (idx >= 0) idx else 1000 + ch.code
        }

        private fun comparePersianStrings(a: String, b: String): Int {
            val minLen = minOf(a.length, b.length)
            for (i in 0 until minLen) {
                val rA = persianCharRank(a[i])
                val rB = persianCharRank(b[i])
                if (rA != rB) return rA.compareTo(rB)
            }
            return a.length.compareTo(b.length)
        }

        /**
         * Sorts peers alphabetically:
         * - English/Latin titles first (ordered alphabetically), then Persian/Arabic in authentic alphabetical order
         */
        fun sortPeers(peers: List<CachedPeerEntity>, language: AppLanguage): List<CachedPeerEntity> {
            val enCollator = Collator.getInstance(Locale.ENGLISH).apply { strength = Collator.PRIMARY }
            val localCollator = Collator.getInstance(language.locale).apply { strength = Collator.PRIMARY }

            fun scriptBucket(text: String): Int {
                val first = text.trim().firstOrNull { it.isLetterOrDigit() } ?: return 3
                return when {
                    first in 'A'..'Z' || first in 'a'..'z' -> 0
                    first.code in 0x0600..0x06FF -> 1 // Persian / Arabic block
                    first.isDigit() -> 2
                    else -> 3
                }
            }

            return peers.sortedWith { a, b ->
                val bucketA = scriptBucket(a.title)
                val bucketB = scriptBucket(b.title)
                if (bucketA != bucketB) {
                    bucketA.compareTo(bucketB)
                } else {
                    when (bucketA) {
                        0 -> enCollator.compare(a.title, b.title)
                        1 -> comparePersianStrings(a.title.trim(), b.title.trim())
                        else -> localCollator.compare(a.title, b.title)
                    }
                }
            }
        }
    }
}
