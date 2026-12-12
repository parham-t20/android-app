package com.example.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface AccountDao {
    @Query("SELECT * FROM accounts ORDER BY slotId ASC")
    fun observeAccounts(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts ORDER BY slotId ASC")
    suspend fun getAllAccounts(): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE slotId = :slotId LIMIT 1")
    suspend fun getAccount(slotId: Int): AccountEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAccount(account: AccountEntity)

    @Query("DELETE FROM accounts WHERE slotId = :slotId")
    suspend fun deleteAccount(slotId: Int)

    @Query("DELETE FROM accounts")
    suspend fun clearAllAccounts()
}

@Dao
interface CachedPeerDao {
    @Query("SELECT * FROM cached_peers WHERE accountSlot = :slotId")
    fun observePeersForAccount(slotId: Int): Flow<List<CachedPeerEntity>>

    @Query("SELECT * FROM cached_peers WHERE accountSlot = :slotId")
    suspend fun getPeersForAccount(slotId: Int): List<CachedPeerEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPeers(peers: List<CachedPeerEntity>)

    @Query("UPDATE cached_peers SET avatarLocalPath = :path, updatedAt = :updatedAt WHERE compositeId = :compositeId")
    suspend fun updatePeerAvatar(compositeId: String, path: String, updatedAt: Long)

    @Query("DELETE FROM cached_peers WHERE accountSlot = :slotId AND chatId IN (:chatIds)")
    suspend fun deletePeersByChatIds(slotId: Int, chatIds: List<Long>)

    @Query("DELETE FROM cached_peers WHERE accountSlot = :slotId")
    suspend fun clearPeersForAccount(slotId: Int)

    @Query("DELETE FROM cached_peers")
    suspend fun clearAllPeers()
}

@Dao
interface AutomationTaskDao {
    @Query("SELECT * FROM automation_tasks ORDER BY createdAtMs DESC")
    fun observeAllTasks(): Flow<List<AutomationTaskEntity>>

    @Query("SELECT * FROM automation_tasks ORDER BY createdAtMs DESC")
    suspend fun getAllTasksSnapshot(): List<AutomationTaskEntity>

    @Query("SELECT * FROM automation_tasks WHERE accountSlot = :slotId ORDER BY createdAtMs DESC")
    fun observeTasksForAccount(slotId: Int): Flow<List<AutomationTaskEntity>>

    @Query("SELECT * FROM automation_tasks WHERE isEnabled = 1 AND status IN ('ACTIVE', 'WAITING', 'WAITING_FOR_NETWORK', 'FLOOD_WAIT')")
    suspend fun getAllActiveTasks(): List<AutomationTaskEntity>

    @Query("SELECT * FROM automation_tasks WHERE isEnabled = 1")
    suspend fun getAllEnabledTasks(): List<AutomationTaskEntity>

    @Query("SELECT * FROM automation_tasks WHERE id = :taskId LIMIT 1")
    suspend fun getTaskById(taskId: Long): AutomationTaskEntity?

    @Query(
        """
        UPDATE automation_tasks
        SET status = 'RUNNING', lastExecutionId = :executionId
        WHERE id = :taskId
          AND isEnabled = 1
          AND status IN ('ACTIVE', 'WAITING', 'WAITING_FOR_NETWORK', 'FLOOD_WAIT')
          AND lastExecutedSlotKey != :expectedSlotKey
        """
    )
    suspend fun claimTaskForExecution(
        taskId: Long,
        expectedSlotKey: String,
        executionId: String
    ): Int

    @Query("UPDATE automation_tasks SET status = 'WAITING' WHERE status = 'RUNNING' AND isEnabled = 1")
    suspend fun recoverStuckRunningTasks(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTask(task: AutomationTaskEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTasks(tasks: List<AutomationTaskEntity>)

    @Update
    suspend fun updateTask(task: AutomationTaskEntity)

    @Query("DELETE FROM automation_tasks WHERE id = :taskId")
    suspend fun deleteTaskById(taskId: Long)

    @Query("DELETE FROM automation_tasks WHERE accountSlot = :slotId")
    suspend fun deleteTasksForAccount(slotId: Int)

    @Query("DELETE FROM automation_tasks")
    suspend fun clearAllTasks()

    @Query("UPDATE automation_tasks SET isEnabled = 0, status = 'PAUSED' WHERE isEnabled = 1")
    suspend fun pauseAllTasks()

    @Query("UPDATE automation_tasks SET isEnabled = 0, status = 'PAUSED' WHERE accountSlot = :slotId AND isEnabled = 1")
    suspend fun pauseTasksForAccount(slotId: Int)
}

@Dao
interface ActivityLogDao {
    @Query("SELECT * FROM activity_logs ORDER BY timestampMs DESC LIMIT 120")
    fun observeRecentLogs(): Flow<List<ActivityLogEntity>>

    @Query("SELECT * FROM activity_logs WHERE accountSlot = :slotId ORDER BY timestampMs DESC LIMIT 100")
    fun observeLogsForAccount(slotId: Int): Flow<List<ActivityLogEntity>>

    @Query("SELECT * FROM activity_logs ORDER BY timestampMs DESC, id DESC LIMIT :limit")
    suspend fun getRecentLogsSnapshot(limit: Int = 250): List<ActivityLogEntity>

    @Insert
    suspend fun insertLog(log: ActivityLogEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLogs(logs: List<ActivityLogEntity>)

    @Query("DELETE FROM activity_logs WHERE accountSlot = :slotId")
    suspend fun clearLogsForAccount(slotId: Int)

    @Query("DELETE FROM activity_logs")
    suspend fun clearAllLogs()

    @Query("DELETE FROM activity_logs WHERE id NOT IN (SELECT id FROM activity_logs ORDER BY timestampMs DESC, id DESC LIMIT :keepCount)")
    suspend fun pruneOldLogs(keepCount: Int = 500)
}

@Dao
interface PendingInlineConfirmationDao {
    @Query("SELECT * FROM pending_inline_confirmations ORDER BY detectedAtMs DESC")
    fun observeAll(): Flow<List<PendingInlineConfirmationEntity>>

    @Query("SELECT * FROM pending_inline_confirmations ORDER BY detectedAtMs DESC")
    suspend fun getAllSnapshot(): List<PendingInlineConfirmationEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: PendingInlineConfirmationEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<PendingInlineConfirmationEntity>)

    @Query("DELETE FROM pending_inline_confirmations WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM pending_inline_confirmations WHERE accountSlot = :slotId")
    suspend fun deleteByAccountSlot(slotId: Int)

    @Query("DELETE FROM pending_inline_confirmations WHERE taskId = :taskId")
    suspend fun deleteByTaskId(taskId: Long)

    @Query("DELETE FROM pending_inline_confirmations")
    suspend fun clearAll()
}

@Dao
interface AppSettingsDao {
    @Query("SELECT * FROM app_settings WHERE id = 1 LIMIT 1")
    fun observeSettings(): Flow<AppSettingsEntity?>

    @Query("SELECT * FROM app_settings WHERE id = 1 LIMIT 1")
    suspend fun getSettings(): AppSettingsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSettings(settings: AppSettingsEntity)

    @Query("DELETE FROM app_settings")
    suspend fun clearSettings()
}

@Dao
interface AutomationWorkflowDao {
    @Query("SELECT * FROM automation_workflows ORDER BY createdAtMs DESC")
    fun observeAllWorkflows(): Flow<List<AutomationWorkflowEntity>>

    @Query("SELECT * FROM automation_blocks ORDER BY workflowId ASC, orderIndex ASC")
    fun observeAllBlocks(): Flow<List<AutomationBlockEntity>>

    @Query("SELECT * FROM automation_workflows WHERE accountSlot = :slotId AND targetChatId = :chatId ORDER BY createdAtMs DESC")
    fun observeWorkflowsForGroup(slotId: Int, chatId: Long): Flow<List<AutomationWorkflowEntity>>

    @Query("SELECT * FROM automation_workflows ORDER BY createdAtMs DESC")
    suspend fun getAllWorkflowsSnapshot(): List<AutomationWorkflowEntity>

    @Query("SELECT * FROM automation_blocks ORDER BY workflowId ASC, orderIndex ASC")
    suspend fun getAllBlocksSnapshot(): List<AutomationBlockEntity>

    @Query("SELECT * FROM automation_workflows WHERE isEnabled = 1")
    suspend fun getEnabledWorkflows(): List<AutomationWorkflowEntity>

    @Query("SELECT * FROM automation_workflows WHERE isEnabled = 1 AND status IN ('ACTIVE', 'WAITING', 'WAITING_FOR_NETWORK', 'FLOOD_WAIT')")
    suspend fun getActiveWorkflows(): List<AutomationWorkflowEntity>

    @Query("SELECT * FROM automation_workflows WHERE id = :workflowId LIMIT 1")
    suspend fun getWorkflowById(workflowId: Long): AutomationWorkflowEntity?

    @Query("SELECT * FROM automation_blocks WHERE workflowId = :workflowId ORDER BY orderIndex ASC")
    suspend fun getBlocksForWorkflow(workflowId: Long): List<AutomationBlockEntity>

    @Query("SELECT * FROM automation_blocks WHERE id = :blockId LIMIT 1")
    suspend fun getBlockById(blockId: Long): AutomationBlockEntity?

    @Query(
        """
        UPDATE automation_workflows
        SET status = 'RUNNING', lastExecutionId = :executionId
        WHERE id = :workflowId
          AND isEnabled = 1
          AND status IN ('ACTIVE', 'WAITING', 'WAITING_FOR_NETWORK', 'FLOOD_WAIT')
        """
    )
    suspend fun claimWorkflowForExecution(workflowId: Long, executionId: String): Int

    @Query("UPDATE automation_workflows SET status = CASE WHEN waitingUntilMs > 0 THEN 'WAITING' ELSE 'ACTIVE' END WHERE status = 'RUNNING' AND isEnabled = 1")
    suspend fun recoverStuckRunningWorkflows(): Int

    @Query("UPDATE automation_blocks SET stepStatus = 'IDLE' WHERE stepStatus = 'RUNNING'")
    suspend fun resetRunningBlockSteps(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertWorkflow(workflow: AutomationWorkflowEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertWorkflows(workflows: List<AutomationWorkflowEntity>)

    @Update
    suspend fun updateWorkflow(workflow: AutomationWorkflowEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBlocks(blocks: List<AutomationBlockEntity>)

    @Update
    suspend fun updateBlock(block: AutomationBlockEntity)

    @Query("DELETE FROM automation_blocks WHERE workflowId = :workflowId")
    suspend fun deleteBlocksForWorkflow(workflowId: Long)

    @Query("DELETE FROM automation_workflows WHERE id = :workflowId")
    suspend fun deleteWorkflowById(workflowId: Long)

    @Query("DELETE FROM automation_workflows WHERE accountSlot = :slotId")
    suspend fun deleteWorkflowsForAccount(slotId: Int)

    @Query("DELETE FROM automation_workflows")
    suspend fun clearAllWorkflows()

    @Query("DELETE FROM automation_blocks")
    suspend fun clearAllBlocks()

    @Query("UPDATE automation_workflows SET isEnabled = 0, status = 'PAUSED' WHERE isEnabled = 1")
    suspend fun pauseAllWorkflows()

    @Query("UPDATE automation_workflows SET isEnabled = 0, status = 'PAUSED' WHERE accountSlot = :slotId AND isEnabled = 1")
    suspend fun pauseWorkflowsForAccount(slotId: Int)
}

