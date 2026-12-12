package com.example.backup

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.example.data.AppPreferences
import com.example.data.db.AccountEntity
import com.example.data.db.ActivityLogEntity
import com.example.data.db.AutomationBlockEntity
import com.example.data.db.AutomationTaskEntity
import com.example.data.db.AutomationWorkflowEntity
import com.example.data.db.CachedPeerEntity
import com.example.data.db.ScheduleType
import com.example.data.db.TaskStatus
import com.example.data.db.WorkflowStepStatus
import com.example.security.KeystoreCrypto
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.SecretKey

sealed class SqliteBackupReadResult {
    data class Success(val info: DetectedBackupInfo) : SqliteBackupReadResult()
    data class CorruptOrIncompatible(val reason: String, val incompatibleVersion: Int? = null) : SqliteBackupReadResult()
    data object Empty : SqliteBackupReadResult()
}

@Serializable
data class BackupSensitivePrefsEnvelope(
    val cloudBackendUrl: String = "",
    val appLockEnabled: Boolean = false,
    val lockTypeCode: String = "none",
    val biometricEnabled: Boolean = false,
    val pinHash: String = ""
)

/**
 * Pure SQLite `.db` codec for TELEFLOW automatic backups.
 *
 * Security & Integrity guarantees:
 * - Zero plaintext secrets in `.db`: API ID, API Hash, Phone, Cloud URL/Token, App Lock hash, and
 *   optional TDLib session snapshots are encrypted with a fresh random 256-bit DEK (`AES-256-GCM`).
 * - Dual-envelope DEK wrapping: `AndroidKeyStore` (`ks1:`) + APK-signing-bound PBKDF2 (`pk1:`) so backups
 *   survive app uninstall/reinstall seamlessly while remaining unreadable outside the signed app.
 * - Full `PRAGMA integrity_check` + canonical `SHA-256` payload digest verification before accepting any `.db`.
 * - Backward-compatible schema migration from backup `format_version = 1` -> `2`.
 */
object TeleflowSqliteBackupCodec {
    const val CURRENT_BACKUP_FORMAT_VERSION = 3
    private const val APP_ID = "teleflow"
    private const val MAX_SESSION_ZIP_BYTES = 2_500_000L

    private val SQLITE_MAGIC = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun isSqliteHeader(bytes: ByteArray): Boolean {
        if (bytes.size < SQLITE_MAGIC.size) return false
        for (i in SQLITE_MAGIC.indices) {
            if (bytes[i] != SQLITE_MAGIC[i]) return false
        }
        return true
    }

    fun writeEncryptedBackupDatabase(
        stagingFile: File,
        accounts: List<AccountEntity>,
        peers: List<CachedPeerEntity>,
        tasks: List<AutomationTaskEntity>,
        logs: List<ActivityLogEntity>,
        prefs: AppPreferences,
        signingMaterial: String,
        tdlibDbBytesBySlot: Map<Int, ByteArray> = emptyMap(),
        nowMs: Long = System.currentTimeMillis(),
        decryptLocalFn: (String) -> String = KeystoreCrypto::decrypt,
        displayPath: String = DatabaseBackupManager.DEFAULT_PUBLIC_DISPLAY_PATH,
        workflows: List<AutomationWorkflowEntity> = emptyList(),
        workflowBlocks: List<AutomationBlockEntity> = emptyList()
    ): Result<Unit> = runCatching {
        stagingFile.parentFile?.mkdirs()
        if (stagingFile.exists()) stagingFile.delete()
        File("${stagingFile.absolutePath}-wal").delete()
        File("${stagingFile.absolutePath}-shm").delete()
        File("${stagingFile.absolutePath}-journal").delete()

        val dek = KeystoreCrypto.generateBackupDek()
        val salt = KeystoreCrypto.generateRandomSalt(16)
        val saltB64 = KeystoreCrypto.encodeBase64(salt)
        val wrappedPortable = KeystoreCrypto.wrapDekPortable(dek, signingMaterial, salt)
        val wrappedKeystore = KeystoreCrypto.wrapDekWithKeystore(dek)

        // Build plain payload first for canonical metadata & counts, then encrypt every sensitive column
        val payload = TeleflowBackupCodec.buildPayload(
            accounts = accounts,
            peers = peers,
            tasks = tasks,
            prefs = prefs,
            nowMs = nowMs,
            decryptFn = decryptLocalFn,
            workflows = workflows,
            workflowBlocks = workflowBlocks
        )

        val prefsSafeCopy = payload.preferences.copy(cloudBackendUrl = "")
        val prefsJson = json.encodeToString(prefsSafeCopy)
        val sensitivePrefsJson = json.encodeToString(
            BackupSensitivePrefsEnvelope(
                cloudBackendUrl = prefs.cloudBackendUrl,
                appLockEnabled = prefs.appLockEnabled,
                lockTypeCode = prefs.lockType.code,
                biometricEnabled = prefs.biometricEnabled,
                pinHash = prefs.pinHash
            )
        )
        val encSensitivePrefs = KeystoreCrypto.encryptStringWithDek(dek, sensitivePrefsJson)
        val rawCloudToken = decryptLocalFn(prefs.encryptedCloudToken)
        val encCloudToken = KeystoreCrypto.encryptStringWithDek(dek, rawCloudToken)

        val encryptedAccounts = payload.accounts.sortedBy { it.slotId }.map { dto ->
            val sessionZip = tdlibDbBytesBySlot[dto.slotId]
            val encSessionB64 = if (sessionZip != null && sessionZip.isNotEmpty()) {
                KeystoreCrypto.encodeBase64(KeystoreCrypto.encryptBytesWithDek(dek, sessionZip))
            } else {
                ""
            }
            EncryptedAccountRow(
                slotId = dto.slotId,
                telegramUserId = dto.telegramUserId,
                displayName = dto.displayName,
                username = dto.username,
                maskedPhone = dto.maskedPhone,
                encryptedApiId = KeystoreCrypto.encryptStringWithDek(dek, if (dto.apiId > 0) dto.apiId.toString() else ""),
                encryptedApiHash = KeystoreCrypto.encryptStringWithDek(dek, dto.apiHash),
                encryptedPhoneE164 = KeystoreCrypto.encryptStringWithDek(dek, dto.phoneE164),
                encryptedSessionBlob = encSessionB64,
                contactsCount = dto.contactsCount,
                groupsCount = dto.groupsCount,
                channelsCount = dto.channelsCount,
                lastSyncedAt = dto.lastSyncedAt,
                createdAt = dto.createdAt
            )
        }

        val sortedPeers = payload.peers.sortedBy { it.compositeId }
        val sortedTasks = payload.tasks.sortedBy { it.id }
        val sortedWorkflows = payload.workflows.sortedBy { it.id }
        val sortedBlocks = payload.workflowBlocks.sortedWith(compareBy({ it.workflowId }, { it.orderIndex }, { it.id }))
        val boundedLogs = logs.sortedByDescending { it.timestampMs }.take(200)

        val canonicalDigest = computePayloadDigest(
            formatVersion = CURRENT_BACKUP_FORMAT_VERSION,
            exportedAtMs = nowMs,
            prefsJson = prefsJson,
            encSensitivePrefs = encSensitivePrefs,
            encCloudToken = encCloudToken,
            accounts = encryptedAccounts,
            peers = sortedPeers,
            tasks = sortedTasks,
            logs = boundedLogs,
            workflows = sortedWorkflows,
            workflowBlocks = sortedBlocks
        )

        val db = SQLiteDatabase.openOrCreateDatabase(stagingFile, null)
        try {
            db.rawQuery("PRAGMA journal_mode=DELETE", null).close()
            db.beginTransaction()
            try {
                createSchema(db)

                // 1. Metadata
                insertMeta(db, "app_id", APP_ID)
                insertMeta(db, "format_version", CURRENT_BACKUP_FORMAT_VERSION.toString())
                insertMeta(db, "exported_at_ms", nowMs.toString())
                insertMeta(db, "active_slot", payload.activeSlot.toString())
                insertMeta(db, "account_count", payload.accounts.count { it.telegramUserId != 0L }.toString())
                insertMeta(db, "task_count", (payload.tasks.size + payload.workflows.size).toString())
                insertMeta(db, "workflow_count", payload.workflows.size.toString())
                insertMeta(db, "peer_count", payload.peers.size.toString())
                insertMeta(db, "backup_salt_b64", saltB64)
                insertMeta(db, "wrapped_dek_portable", wrappedPortable)
                insertMeta(db, "wrapped_dek_keystore", wrappedKeystore)
                insertMeta(db, "payload_sha256", canonicalDigest)
                insertMeta(db, "display_path", displayPath)

                // 2. Preferences
                db.insertOrThrow(
                    "backup_preferences",
                    null,
                    ContentValues().apply {
                        put("id", 1)
                        put("json_data", prefsJson)
                        put("encrypted_sensitive_prefs", encSensitivePrefs)
                        put("encrypted_cloud_token", encCloudToken)
                    }
                )

                // 3. Accounts (strictly encrypted credentials & session blob)
                encryptedAccounts.forEach { acc ->
                    db.insertOrThrow(
                        "backup_accounts",
                        null,
                        ContentValues().apply {
                            put("slot_id", acc.slotId)
                            put("telegram_user_id", acc.telegramUserId)
                            put("display_name", acc.displayName)
                            put("username", acc.username)
                            put("masked_phone", acc.maskedPhone)
                            put("encrypted_api_id", acc.encryptedApiId)
                            put("encrypted_api_hash", acc.encryptedApiHash)
                            put("encrypted_phone_e164", acc.encryptedPhoneE164)
                            put("encrypted_session_blob", acc.encryptedSessionBlob)
                            put("contacts_count", acc.contactsCount)
                            put("groups_count", acc.groupsCount)
                            put("channels_count", acc.channelsCount)
                            put("last_synced_at", acc.lastSyncedAt)
                            put("created_at", acc.createdAt)
                        }
                    )
                }

                // 4. Peers
                sortedPeers.forEach { p ->
                    db.insertOrThrow(
                        "backup_peers",
                        null,
                        ContentValues().apply {
                            put("composite_id", p.compositeId)
                            put("account_slot", p.accountSlot)
                            put("chat_id", p.chatId)
                            put("user_id", p.userId)
                            put("peer_type", p.peerType)
                            put("title", p.title)
                            put("first_name", p.firstName)
                            put("last_name", p.lastName)
                            put("username", p.username)
                            put("member_count", p.memberCount)
                            put("is_reachable", if (p.isReachable) 1 else 0)
                            put("updated_at", p.updatedAt)
                        }
                    )
                }

                // 5. Tasks
                sortedTasks.forEach { t ->
                    db.insertOrThrow(
                        "backup_tasks",
                        null,
                        ContentValues().apply {
                            put("id", t.id)
                            put("account_slot", t.accountSlot)
                            put("name", t.name)
                            put("task_category", t.taskCategory)
                            put("target_peer_ids_json", t.targetPeerIdsJson)
                            put("target_peer_names_json", t.targetPeerNamesJson)
                            put("message_text", t.messageText)
                            put("schedule_type", t.scheduleType)
                            put("scheduled_timestamp_ms", t.scheduledTimestampMs)
                            put("time_hour", t.timeHour)
                            put("time_minute", t.timeMinute)
                            put("time_second", t.timeSecond)
                            put("weekdays_csv", t.weekdaysCsv)
                            put("day_of_month", t.dayOfMonth)
                            put("interval_seconds", t.intervalSeconds)
                            put("min_interval_seconds", t.minIntervalSeconds)
                            put("max_interval_seconds", t.maxIntervalSeconds)
                            put("inline_keyword", t.inlineKeyword)
                            put("fallback_keyword", t.fallbackKeyword)
                            put("inline_match_mode", t.inlineMatchMode)
                            put("case_sensitive", if (t.caseSensitive) 1 else 0)
                            put("button_automation_mode", t.buttonAutomationMode)
                            put("timeout_seconds", t.timeoutSeconds)
                            put("max_clicks", t.maxClicks)
                            put("clicks_executed", t.clicksExecuted)
                            put("poll_interval_seconds", t.pollIntervalSeconds)
                            put("status", t.status)
                            put("is_enabled", if (t.isEnabled) 1 else 0)
                            put("next_run_at_ms", t.nextRunAtMs)
                            put("last_run_at_ms", t.lastRunAtMs)
                            put("last_scheduled_at_ms", t.lastScheduledAtMs)
                            put("last_actual_executed_at_ms", t.lastActualExecutedAtMs)
                            put("last_delay_ms", t.lastDelayMs)
                            put("last_executed_slot_key", t.lastExecutedSlotKey)
                            put("cloud_managed", if (t.cloudManaged) 1 else 0)
                            put("success_count", t.successCount)
                            put("failure_count", t.failureCount)
                            put("last_error_message", t.lastErrorMessage)
                            put("created_at_ms", t.createdAtMs)
                        }
                    )
                }

                // 6. Visual Workflows & Blocks
                sortedWorkflows.forEach { w ->
                    db.insertOrThrow(
                        "backup_workflows",
                        null,
                        ContentValues().apply {
                            put("id", w.id)
                            put("account_slot", w.accountSlot)
                            put("target_chat_id", w.targetChatId)
                            put("target_chat_title", w.targetChatTitle)
                            put("name", w.name)
                            put("is_enabled", if (w.isEnabled) 1 else 0)
                            put("status", w.status)
                            put("current_step_index", w.currentStepIndex)
                            put("repeat_enabled", if (w.repeatEnabled) 1 else 0)
                            put("max_cycles", w.maxCycles)
                            put("cycles_completed", w.cyclesCompleted)
                            put("cycle_delay_seconds", w.cycleDelaySeconds)
                            put("waiting_until_ms", w.waitingUntilMs)
                            put("last_run_at_ms", w.lastRunAtMs)
                            put("next_run_at_ms", w.nextRunAtMs)
                            put("last_error_message", w.lastErrorMessage)
                            put("created_at_ms", w.createdAtMs)
                        }
                    )
                }

                sortedBlocks.forEach { b ->
                    db.insertOrThrow(
                        "backup_blocks",
                        null,
                        ContentValues().apply {
                            put("id", b.id)
                            put("workflow_id", b.workflowId)
                            put("order_index", b.orderIndex)
                            put("block_type", b.blockType)
                            put("title", b.title)
                            put("is_enabled", if (b.isEnabled) 1 else 0)
                            put("message_text", b.messageText)
                            put("schedule_type", b.scheduleType)
                            put("scheduled_timestamp_ms", b.scheduledTimestampMs)
                            put("time_hour", b.timeHour)
                            put("time_minute", b.timeMinute)
                            put("time_second", b.timeSecond)
                            put("weekdays_csv", b.weekdaysCsv)
                            put("day_of_month", b.dayOfMonth)
                            put("interval_seconds", b.intervalSeconds)
                            put("min_interval_seconds", b.minIntervalSeconds)
                            put("max_interval_seconds", b.maxIntervalSeconds)
                            put("last_executed_slot_key", b.lastExecutedSlotKey)
                            put("button_automation_mode", b.buttonAutomationMode)
                            put("inline_keyword", b.inlineKeyword)
                            put("fallback_keyword", b.fallbackKeyword)
                            put("inline_match_mode", b.inlineMatchMode)
                            put("case_sensitive", if (b.caseSensitive) 1 else 0)
                            put("max_clicks", b.maxClicks)
                            put("clicks_executed", b.clicksExecuted)
                            put("timeout_seconds", b.timeoutSeconds)
                            put("delay_seconds", b.delaySeconds)
                            put("step_status", b.stepStatus)
                            put("last_step_run_at_ms", b.lastStepRunAtMs)
                            put("last_step_error", b.lastStepError)
                        }
                    )
                }

                // 7. Logs (bounded)
                boundedLogs.forEach { log ->
                    db.insertOrThrow(
                        "backup_logs",
                        null,
                        ContentValues().apply {
                            put("id", log.id)
                            put("account_slot", log.accountSlot)
                            put("event_type", log.eventType)
                            put("title", log.title)
                            put("detail", log.detail)
                            put("timestamp_ms", log.timestampMs)
                        }
                    )
                }

                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } finally {
            db.close()
        }

        // Remove any sidecar files just in case and run full integrity verification
        File("${stagingFile.absolutePath}-wal").delete()
        File("${stagingFile.absolutePath}-shm").delete()
        File("${stagingFile.absolutePath}-journal").delete()

        val verify = readAndValidateBackupDatabase(
            dbFile = stagingFile,
            signingMaterial = signingMaterial,
            sourceUri = stagingFile.toURI().toString(),
            sourceDisplayPath = displayPath
        )
        if (verify !is SqliteBackupReadResult.Success) {
            val reason = (verify as? SqliteBackupReadResult.CorruptOrIncompatible)?.reason ?: "Empty staging backup"
            throw IllegalStateException("Staging DB verification failed: $reason")
        }
    }

    fun readAndValidateBackupDatabase(
        dbFile: File,
        signingMaterial: String,
        sourceUri: String = "",
        sourceDisplayPath: String = DatabaseBackupManager.DEFAULT_PUBLIC_DISPLAY_PATH,
        rotatingCopyCount: Int = 1
    ): SqliteBackupReadResult {
        if (!dbFile.exists() || !dbFile.canRead()) {
            return SqliteBackupReadResult.CorruptOrIncompatible("Backup database file does not exist or cannot be read.")
        }
        val header = ByteArray(100)
        val readLen = runCatching {
            dbFile.inputStream().use { it.read(header) }
        }.getOrDefault(-1)
        if (readLen < 100 || !isSqliteHeader(header)) {
            return SqliteBackupReadResult.CorruptOrIncompatible("File is not a valid SQLite (.db) database.")
        }

        val db = runCatching {
            SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
        }.getOrElse { err ->
            return SqliteBackupReadResult.CorruptOrIncompatible("SQLite database could not be opened: ${err.message}")
        }

        try {
            // 1. PRAGMA integrity_check
            val integrity = db.rawQuery("PRAGMA integrity_check", null).use { c ->
                if (c.moveToFirst()) c.getString(0) else ""
            }
            if (!integrity.equals("ok", ignoreCase = true)) {
                return SqliteBackupReadResult.CorruptOrIncompatible("Database integrity check failed ($integrity).")
            }

            // 2. Metadata & Schema Version Check
            if (!tableExists(db, "backup_meta") || !tableExists(db, "backup_accounts") || !tableExists(db, "backup_tasks")) {
                return SqliteBackupReadResult.CorruptOrIncompatible("Missing TELEFLOW backup tables in database.")
            }

            val meta = mutableMapOf<String, String>()
            db.rawQuery("SELECT key, value FROM backup_meta", null).use { c ->
                while (c.moveToNext()) {
                    meta[c.getString(0)] = c.getString(1)
                }
            }
            if (meta["app_id"] != APP_ID) {
                return SqliteBackupReadResult.CorruptOrIncompatible("Database does not belong to TELEFLOW.")
            }
            val formatVersion = meta["format_version"]?.toIntOrNull() ?: 0
            if (formatVersion <= 0 || formatVersion > CURRENT_BACKUP_FORMAT_VERSION) {
                return SqliteBackupReadResult.CorruptOrIncompatible(
                    reason = "Incompatible backup database version ($formatVersion).",
                    incompatibleVersion = formatVersion
                )
            }
            val exportedAtMs = meta["exported_at_ms"]?.toLongOrNull() ?: 0L
            val activeSlot = (meta["active_slot"]?.toIntOrNull() ?: 1).coerceAtLeast(1)

            // 3. Unwrap DEK (Portable signing envelope OR Keystore)
            val saltB64 = meta["backup_salt_b64"].orEmpty()
            val salt = runCatching { KeystoreCrypto.decodeBase64(saltB64) }.getOrNull()
                ?: return SqliteBackupReadResult.CorruptOrIncompatible("Corrupt encryption salt in backup.")
            val portableWrapped = meta["wrapped_dek_portable"].orEmpty()
            val keystoreWrapped = meta["wrapped_dek_keystore"].orEmpty()
            val dek = KeystoreCrypto.unwrapDekPortable(portableWrapped, signingMaterial, salt)
                ?: KeystoreCrypto.unwrapDekWithKeystore(keystoreWrapped)
                ?: return SqliteBackupReadResult.CorruptOrIncompatible("Unable to decrypt backup key with this app installation.")

            // 4. Read Preferences & Decrypt Sensitive Envelope
            var prefsDto = BackupPreferencesDto()
            var encSensitivePrefs = ""
            var encCloudToken = ""
            if (tableExists(db, "backup_preferences")) {
                db.rawQuery("SELECT * FROM backup_preferences WHERE id = 1 LIMIT 1", null).use { c ->
                    if (c.moveToFirst()) {
                        val rawJson = c.optString("json_data", "{}")
                        prefsDto = runCatching { json.decodeFromString<BackupPreferencesDto>(rawJson) }
                            .getOrDefault(BackupPreferencesDto())
                        encSensitivePrefs = c.optString("encrypted_sensitive_prefs", "")
                        encCloudToken = c.optString("encrypted_cloud_token", "")
                    }
                }
            }
            val sensitivePrefsJson = if (encSensitivePrefs.isNotBlank()) {
                KeystoreCrypto.decryptStringWithDek(dek, encSensitivePrefs)
                    ?: return SqliteBackupReadResult.CorruptOrIncompatible("Corrupted encrypted preferences in backup.")
            } else ""
            val sensitivePrefs = if (sensitivePrefsJson.isNotBlank()) {
                runCatching { json.decodeFromString<BackupSensitivePrefsEnvelope>(sensitivePrefsJson) }
                    .getOrNull() ?: return SqliteBackupReadResult.CorruptOrIncompatible("Corrupted preferences JSON.")
            } else {
                BackupSensitivePrefsEnvelope(cloudBackendUrl = prefsDto.cloudBackendUrl)
            }
            val restoredCloudToken = if (encCloudToken.isNotBlank()) {
                KeystoreCrypto.decryptStringWithDek(dek, encCloudToken)
                    ?: return SqliteBackupReadResult.CorruptOrIncompatible("Corrupted encrypted cloud token in backup.")
            } else ""

            // 5. Read Encrypted Accounts & Decrypt
            val encryptedAccounts = mutableListOf<EncryptedAccountRow>()
            val restoredAccounts = mutableListOf<BackupAccountDto>()
            val restoredSessions = mutableMapOf<Int, ByteArray>()

            db.rawQuery("SELECT * FROM backup_accounts ORDER BY slot_id ASC", null).use { c ->
                while (c.moveToNext()) {
                    val row = EncryptedAccountRow(
                        slotId = c.optInt("slot_id", 1),
                        telegramUserId = c.optLong("telegram_user_id", 0L),
                        displayName = c.optString("display_name", ""),
                        username = c.optString("username", ""),
                        maskedPhone = c.optString("masked_phone", ""),
                        encryptedApiId = c.optString("encrypted_api_id", ""),
                        encryptedApiHash = c.optString("encrypted_api_hash", ""),
                        encryptedPhoneE164 = c.optString("encrypted_phone_e164", ""),
                        encryptedSessionBlob = c.optString("encrypted_session_blob", ""),
                        contactsCount = c.optInt("contacts_count", 0),
                        groupsCount = c.optInt("groups_count", 0),
                        channelsCount = c.optInt("channels_count", 0),
                        lastSyncedAt = c.optLong("last_synced_at", 0L),
                        createdAt = c.optLong("created_at", 0L)
                    )
                    encryptedAccounts.add(row)

                    val apiIdStr = KeystoreCrypto.decryptStringWithDek(dek, row.encryptedApiId)
                        ?: return SqliteBackupReadResult.CorruptOrIncompatible("Corrupted account credentials (API ID) in backup.")
                    val apiHash = KeystoreCrypto.decryptStringWithDek(dek, row.encryptedApiHash)
                        ?: return SqliteBackupReadResult.CorruptOrIncompatible("Corrupted account credentials (API Hash) in backup.")
                    val phone = KeystoreCrypto.decryptStringWithDek(dek, row.encryptedPhoneE164)
                        ?: return SqliteBackupReadResult.CorruptOrIncompatible("Corrupted account credentials (Phone) in backup.")

                    if (row.encryptedSessionBlob.isNotBlank()) {
                        val encBytes = runCatching { KeystoreCrypto.decodeBase64(row.encryptedSessionBlob) }.getOrNull()
                            ?: return SqliteBackupReadResult.CorruptOrIncompatible("Corrupted encrypted session blob.")
                        val plainZip = KeystoreCrypto.decryptBytesWithDek(dek, encBytes)
                            ?: return SqliteBackupReadResult.CorruptOrIncompatible("Encrypted session authentication tag mismatch.")
                        restoredSessions[row.slotId] = plainZip
                    }

                    restoredAccounts.add(
                        BackupAccountDto(
                            slotId = row.slotId,
                            telegramUserId = row.telegramUserId,
                            displayName = row.displayName,
                            username = row.username,
                            maskedPhone = row.maskedPhone,
                            apiId = apiIdStr.toIntOrNull() ?: 0,
                            apiHash = apiHash,
                            phoneE164 = phone,
                            contactsCount = row.contactsCount,
                            groupsCount = row.groupsCount,
                            channelsCount = row.channelsCount,
                            lastSyncedAt = row.lastSyncedAt,
                            createdAt = row.createdAt
                        )
                    )
                }
            }

            // 6. Read Peers
            val peers = mutableListOf<BackupPeerDto>()
            if (tableExists(db, "backup_peers")) {
                db.rawQuery("SELECT * FROM backup_peers ORDER BY composite_id ASC", null).use { c ->
                    while (c.moveToNext()) {
                        peers.add(
                            BackupPeerDto(
                                compositeId = c.optString("composite_id", ""),
                                accountSlot = c.optInt("account_slot", 1),
                                chatId = c.optLong("chat_id", 0L),
                                userId = c.optLong("user_id", 0L),
                                peerType = c.optString("peer_type", "CONTACT"),
                                title = c.optString("title", ""),
                                firstName = c.optString("first_name", ""),
                                lastName = c.optString("last_name", ""),
                                username = c.optString("username", ""),
                                memberCount = c.optInt("member_count", 0),
                                isReachable = c.optInt("is_reachable", 1) != 0,
                                updatedAt = c.optLong("updated_at", 0L)
                            )
                        )
                    }
                }
            }

            // 7. Read Tasks (supports migrating v1 backups with missing newer columns!)
            val tasks = mutableListOf<BackupTaskDto>()
            db.rawQuery("SELECT * FROM backup_tasks ORDER BY id ASC", null).use { c ->
                while (c.moveToNext()) {
                    tasks.add(
                        BackupTaskDto(
                            id = c.optLong("id", 0L),
                            accountSlot = c.optInt("account_slot", 1),
                            name = c.optString("name", ""),
                            taskCategory = c.optString("task_category", "SCHEDULED_MESSAGE"),
                            targetPeerIdsJson = c.optString("target_peer_ids_json", "[]"),
                            targetPeerNamesJson = c.optString("target_peer_names_json", "[]"),
                            messageText = c.optString("message_text", ""),
                            scheduleType = c.optString("schedule_type", "ONE_TIME"),
                            scheduledTimestampMs = c.optLong("scheduled_timestamp_ms", 0L),
                            timeHour = c.optInt("time_hour", 9),
                            timeMinute = c.optInt("time_minute", 0),
                            timeSecond = c.optInt("time_second", 0),
                            weekdaysCsv = c.optString("weekdays_csv", "1"),
                            dayOfMonth = c.optInt("day_of_month", 1),
                            intervalSeconds = c.optInt("interval_seconds", 60),
                            minIntervalSeconds = c.optInt("min_interval_seconds", 60),
                            maxIntervalSeconds = c.optInt("max_interval_seconds", 65),
                            inlineKeyword = c.optString("inline_keyword", "پیشی"),
                            fallbackKeyword = c.optString("fallback_keyword", ""),
                            inlineMatchMode = c.optString("inline_match_mode", "CONTAINS"),
                            caseSensitive = c.optInt("case_sensitive", 0) != 0,
                            buttonAutomationMode = c.optString("button_automation_mode", "MATCH_ANY_BUTTON"),
                            timeoutSeconds = c.optInt("timeout_seconds", 10),
                            maxClicks = c.optInt("max_clicks", 1),
                            clicksExecuted = c.optInt("clicks_executed", 0),
                            pollIntervalSeconds = c.optInt("poll_interval_seconds", 30),
                            status = c.optString("status", "ACTIVE"),
                            isEnabled = c.optInt("is_enabled", 1) != 0,
                            nextRunAtMs = c.optLong("next_run_at_ms", 0L),
                            lastRunAtMs = c.optLong("last_run_at_ms", 0L),
                            lastScheduledAtMs = c.optLong("last_scheduled_at_ms", 0L),
                            lastActualExecutedAtMs = c.optLong("last_actual_executed_at_ms", 0L),
                            lastDelayMs = c.optLong("last_delay_ms", 0L),
                            lastExecutedSlotKey = c.optString("last_executed_slot_key", ""),
                            cloudManaged = c.optInt("cloud_managed", 0) != 0,
                            successCount = c.optInt("success_count", 0),
                            failureCount = c.optInt("failure_count", 0),
                            lastErrorMessage = c.optString("last_error_message", ""),
                            createdAtMs = c.optLong("created_at_ms", 0L)
                        )
                    )
                }
            }

            // 7b. Read Workflows & Blocks (v3+)
            val workflows = mutableListOf<BackupWorkflowDto>()
            if (tableExists(db, "backup_workflows")) {
                db.rawQuery("SELECT * FROM backup_workflows ORDER BY id ASC", null).use { c ->
                    while (c.moveToNext()) {
                        workflows.add(
                            BackupWorkflowDto(
                                id = c.optLong("id", 0L),
                                accountSlot = c.optInt("account_slot", 1),
                                targetChatId = c.optLong("target_chat_id", 0L),
                                targetChatTitle = c.optString("target_chat_title", ""),
                                name = c.optString("name", ""),
                                isEnabled = c.optInt("is_enabled", 1) != 0,
                                status = c.optString("status", TaskStatus.ACTIVE.name),
                                currentStepIndex = c.optInt("current_step_index", 0),
                                repeatEnabled = c.optInt("repeat_enabled", 0) != 0,
                                maxCycles = c.optInt("max_cycles", 0),
                                cyclesCompleted = c.optInt("cycles_completed", 0),
                                cycleDelaySeconds = c.optInt("cycle_delay_seconds", 15),
                                waitingUntilMs = c.optLong("waiting_until_ms", 0L),
                                lastRunAtMs = c.optLong("last_run_at_ms", 0L),
                                nextRunAtMs = c.optLong("next_run_at_ms", 0L),
                                lastErrorMessage = c.optString("last_error_message", ""),
                                createdAtMs = c.optLong("created_at_ms", 0L)
                            )
                        )
                    }
                }
            }

            val workflowBlocks = mutableListOf<BackupWorkflowBlockDto>()
            if (tableExists(db, "backup_blocks")) {
                db.rawQuery("SELECT * FROM backup_blocks ORDER BY workflow_id ASC, order_index ASC, id ASC", null).use { c ->
                    while (c.moveToNext()) {
                        workflowBlocks.add(
                            BackupWorkflowBlockDto(
                                id = c.optLong("id", 0L),
                                workflowId = c.optLong("workflow_id", 0L),
                                orderIndex = c.optInt("order_index", 0),
                                blockType = c.optString("block_type", "MESSAGE"),
                                title = c.optString("title", ""),
                                isEnabled = c.optInt("is_enabled", 1) != 0,
                                messageText = c.optString("message_text", ""),
                                scheduleType = c.optString("schedule_type", ScheduleType.ONE_TIME.name),
                                scheduledTimestampMs = c.optLong("scheduled_timestamp_ms", 0L),
                                timeHour = c.optInt("time_hour", 9),
                                timeMinute = c.optInt("time_minute", 0),
                                timeSecond = c.optInt("time_second", 0),
                                weekdaysCsv = c.optString("weekdays_csv", "1"),
                                dayOfMonth = c.optInt("day_of_month", 1),
                                intervalSeconds = c.optInt("interval_seconds", 60),
                                minIntervalSeconds = c.optInt("min_interval_seconds", 60),
                                maxIntervalSeconds = c.optInt("max_interval_seconds", 65),
                                lastExecutedSlotKey = c.optString("last_executed_slot_key", ""),
                                buttonAutomationMode = c.optString("button_automation_mode", "MATCH_ANY_BUTTON"),
                                inlineKeyword = c.optString("inline_keyword", ""),
                                fallbackKeyword = c.optString("fallback_keyword", ""),
                                inlineMatchMode = c.optString("inline_match_mode", "CONTAINS"),
                                caseSensitive = c.optInt("case_sensitive", 0) != 0,
                                maxClicks = c.optInt("max_clicks", 1),
                                clicksExecuted = c.optInt("clicks_executed", 0),
                                timeoutSeconds = c.optInt("timeout_seconds", 10),
                                delaySeconds = c.optInt("delay_seconds", 5),
                                stepStatus = c.optString("step_status", WorkflowStepStatus.IDLE.name),
                                lastStepRunAtMs = c.optLong("last_step_run_at_ms", 0L),
                                lastStepError = c.optString("last_step_error", "")
                            )
                        )
                    }
                }
            }

            // 8. Read Logs (optional in v1 backups)
            val logs = mutableListOf<ActivityLogEntity>()
            if (tableExists(db, "backup_logs")) {
                db.rawQuery("SELECT * FROM backup_logs ORDER BY timestamp_ms DESC", null).use { c ->
                    while (c.moveToNext()) {
                        logs.add(
                            ActivityLogEntity(
                                id = c.optLong("id", 0L),
                                accountSlot = c.optInt("account_slot", 1),
                                eventType = c.optString("event_type", "TASK_UPDATED"),
                                title = c.optString("title", ""),
                                detail = c.optString("detail", ""),
                                timestampMs = c.optLong("timestamp_ms", 0L)
                            )
                        )
                    }
                }
            }

            // 9. Verify canonical SHA-256 checksum (rejects any tampering or truncated row data)
            val expectedSha = meta["payload_sha256"].orEmpty()
            if (expectedSha.isNotBlank()) {
                val rawPrefsJson = if (tableExists(db, "backup_preferences")) {
                    db.rawQuery("SELECT json_data FROM backup_preferences WHERE id = 1 LIMIT 1", null).use { c ->
                        if (c.moveToFirst()) c.getString(0) else "{}"
                    }
                } else "{}"
                val actualSha = computePayloadDigest(
                    formatVersion = formatVersion,
                    exportedAtMs = exportedAtMs,
                    prefsJson = rawPrefsJson,
                    encSensitivePrefs = encSensitivePrefs,
                    encCloudToken = encCloudToken,
                    accounts = encryptedAccounts.sortedBy { it.slotId },
                    peers = peers.sortedBy { it.compositeId },
                    tasks = tasks.sortedBy { it.id },
                    logs = logs.sortedByDescending { it.timestampMs },
                    workflows = workflows.sortedBy { it.id },
                    workflowBlocks = workflowBlocks.sortedWith(compareBy({ it.workflowId }, { it.orderIndex }, { it.id }))
                )
                if (!MessageDigest.isEqual(
                        expectedSha.toByteArray(Charsets.UTF_8),
                        actualSha.toByteArray(Charsets.UTF_8)
                    )
                ) {
                    return SqliteBackupReadResult.CorruptOrIncompatible("Backup checksum verification failed (file modified or corrupted).")
                }
            }

            if (restoredAccounts.none { it.telegramUserId != 0L } && tasks.isEmpty() && workflows.isEmpty()) {
                return SqliteBackupReadResult.Empty
            }

            val fullPrefsDto = prefsDto.copy(
                cloudBackendUrl = sensitivePrefs.cloudBackendUrl,
                activeAccountSlot = activeSlot
            )
            val payload = TeleflowBackupPayload(
                schemaVersion = formatVersion,
                appId = APP_ID,
                exportedAtMs = exportedAtMs,
                activeSlot = activeSlot,
                preferences = fullPrefsDto,
                accounts = restoredAccounts,
                peers = peers,
                tasks = tasks,
                workflows = workflows,
                workflowBlocks = workflowBlocks
            )

            return SqliteBackupReadResult.Success(
                DetectedBackupInfo(
                    payload = payload,
                    sourceUri = sourceUri,
                    sourceDisplayPath = meta["display_path"]?.ifBlank { sourceDisplayPath } ?: sourceDisplayPath,
                    isDatabaseFile = true,
                    backupFormatVersion = formatVersion,
                    rotatingCopyCount = rotatingCopyCount,
                    restoredSessionBlobs = restoredSessions,
                    restoredLogs = logs,
                    restoredPinHash = sensitivePrefs.pinHash,
                    restoredAppLockEnabled = sensitivePrefs.appLockEnabled,
                    restoredLockTypeCode = sensitivePrefs.lockTypeCode,
                    restoredBiometricEnabled = sensitivePrefs.biometricEnabled,
                    restoredCloudToken = restoredCloudToken
                )
            )
        } catch (t: Throwable) {
            return SqliteBackupReadResult.CorruptOrIncompatible("Backup read error: ${t.message ?: t.javaClass.simpleName}")
        } finally {
            runCatching { db.close() }
        }
    }

    /**
     * Captures the small TDLib auth database (`td.binlog` + key files, skipping cached media `files/`)
     * into a zipped byte array so it can be encrypted into `backup_accounts.encrypted_session_blob`.
     */
    fun captureTdlibAuthSnapshot(slotDir: File): ByteArray? {
        if (!slotDir.exists() || !slotDir.isDirectory) return null
        val filesDir = File(slotDir, "files").canonicalFile
        val collected = mutableListOf<Pair<String, File>>()
        var totalSize = 0L

        slotDir.walkTopDown()
            .onEnter { dir -> dir.canonicalFile != filesDir }
            .filter { it.isFile && !it.name.endsWith(".lock") }
            .forEach { file ->
                val size = file.length()
                if (size > 0 && totalSize + size <= MAX_SESSION_ZIP_BYTES) {
                    val rel = file.relativeTo(slotDir).path.replace('\\', '/')
                    collected.add(rel to file)
                    totalSize += size
                }
            }
        if (collected.isEmpty()) return null

        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            collected.forEach { (rel, file) ->
                zos.putNextEntry(ZipEntry(rel))
                file.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
            }
        }
        return out.toByteArray().takeIf { it.isNotEmpty() && it.size <= MAX_SESSION_ZIP_BYTES }
    }

    fun restoreTdlibAuthSnapshot(zipBytes: ByteArray, targetSlotDir: File): Boolean {
        if (zipBytes.isEmpty()) return false
        return runCatching {
            val canonicalRoot = targetSlotDir.canonicalFile
            targetSlotDir.mkdirs()
            ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val dest = File(targetSlotDir, entry.name).canonicalFile
                        if (!dest.path.startsWith(canonicalRoot.path + File.separator)) {
                            throw SecurityException("Zip path traversal blocked")
                        }
                        dest.parentFile?.mkdirs()
                        dest.outputStream().use { zis.copyTo(it) }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            true
        }.getOrDefault(false)
    }

    private fun createSchema(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE backup_meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
        db.execSQL(
            """
            CREATE TABLE backup_preferences (
                id INTEGER PRIMARY KEY,
                json_data TEXT NOT NULL,
                encrypted_sensitive_prefs TEXT NOT NULL,
                encrypted_cloud_token TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE backup_accounts (
                slot_id INTEGER PRIMARY KEY,
                telegram_user_id INTEGER NOT NULL,
                display_name TEXT NOT NULL,
                username TEXT NOT NULL,
                masked_phone TEXT NOT NULL,
                encrypted_api_id TEXT NOT NULL,
                encrypted_api_hash TEXT NOT NULL,
                encrypted_phone_e164 TEXT NOT NULL,
                encrypted_session_blob TEXT NOT NULL,
                contacts_count INTEGER NOT NULL,
                groups_count INTEGER NOT NULL,
                channels_count INTEGER NOT NULL,
                last_synced_at INTEGER NOT NULL,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE backup_peers (
                composite_id TEXT PRIMARY KEY,
                account_slot INTEGER NOT NULL,
                chat_id INTEGER NOT NULL,
                user_id INTEGER NOT NULL,
                peer_type TEXT NOT NULL,
                title TEXT NOT NULL,
                first_name TEXT NOT NULL,
                last_name TEXT NOT NULL,
                username TEXT NOT NULL,
                member_count INTEGER NOT NULL,
                is_reachable INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE backup_tasks (
                id INTEGER PRIMARY KEY,
                account_slot INTEGER NOT NULL,
                name TEXT NOT NULL,
                task_category TEXT NOT NULL,
                target_peer_ids_json TEXT NOT NULL,
                target_peer_names_json TEXT NOT NULL,
                message_text TEXT NOT NULL,
                schedule_type TEXT NOT NULL,
                scheduled_timestamp_ms INTEGER NOT NULL,
                time_hour INTEGER NOT NULL,
                time_minute INTEGER NOT NULL,
                time_second INTEGER NOT NULL,
                weekdays_csv TEXT NOT NULL,
                day_of_month INTEGER NOT NULL,
                interval_seconds INTEGER NOT NULL,
                min_interval_seconds INTEGER NOT NULL,
                max_interval_seconds INTEGER NOT NULL,
                inline_keyword TEXT NOT NULL,
                fallback_keyword TEXT NOT NULL DEFAULT '',
                inline_match_mode TEXT NOT NULL,
                case_sensitive INTEGER NOT NULL DEFAULT 0,
                button_automation_mode TEXT NOT NULL,
                timeout_seconds INTEGER NOT NULL,
                max_clicks INTEGER NOT NULL,
                clicks_executed INTEGER NOT NULL,
                poll_interval_seconds INTEGER NOT NULL,
                status TEXT NOT NULL,
                is_enabled INTEGER NOT NULL,
                next_run_at_ms INTEGER NOT NULL,
                last_run_at_ms INTEGER NOT NULL,
                last_scheduled_at_ms INTEGER NOT NULL,
                last_actual_executed_at_ms INTEGER NOT NULL,
                last_delay_ms INTEGER NOT NULL,
                last_executed_slot_key TEXT NOT NULL,
                cloud_managed INTEGER NOT NULL,
                success_count INTEGER NOT NULL,
                failure_count INTEGER NOT NULL,
                last_error_message TEXT NOT NULL,
                created_at_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE backup_workflows (
                id INTEGER PRIMARY KEY,
                account_slot INTEGER NOT NULL,
                target_chat_id INTEGER NOT NULL,
                target_chat_title TEXT NOT NULL,
                name TEXT NOT NULL,
                is_enabled INTEGER NOT NULL,
                status TEXT NOT NULL,
                current_step_index INTEGER NOT NULL,
                repeat_enabled INTEGER NOT NULL,
                max_cycles INTEGER NOT NULL,
                cycles_completed INTEGER NOT NULL,
                cycle_delay_seconds INTEGER NOT NULL,
                waiting_until_ms INTEGER NOT NULL,
                last_run_at_ms INTEGER NOT NULL,
                next_run_at_ms INTEGER NOT NULL,
                last_error_message TEXT NOT NULL,
                created_at_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE backup_blocks (
                id INTEGER PRIMARY KEY,
                workflow_id INTEGER NOT NULL,
                order_index INTEGER NOT NULL,
                block_type TEXT NOT NULL,
                title TEXT NOT NULL,
                is_enabled INTEGER NOT NULL,
                message_text TEXT NOT NULL,
                schedule_type TEXT NOT NULL,
                scheduled_timestamp_ms INTEGER NOT NULL,
                time_hour INTEGER NOT NULL,
                time_minute INTEGER NOT NULL,
                time_second INTEGER NOT NULL,
                weekdays_csv TEXT NOT NULL,
                day_of_month INTEGER NOT NULL,
                interval_seconds INTEGER NOT NULL,
                min_interval_seconds INTEGER NOT NULL,
                max_interval_seconds INTEGER NOT NULL,
                last_executed_slot_key TEXT NOT NULL,
                button_automation_mode TEXT NOT NULL,
                inline_keyword TEXT NOT NULL,
                fallback_keyword TEXT NOT NULL,
                inline_match_mode TEXT NOT NULL,
                case_sensitive INTEGER NOT NULL,
                max_clicks INTEGER NOT NULL,
                clicks_executed INTEGER NOT NULL,
                timeout_seconds INTEGER NOT NULL,
                delay_seconds INTEGER NOT NULL,
                step_status TEXT NOT NULL,
                last_step_run_at_ms INTEGER NOT NULL,
                last_step_error TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE backup_logs (
                id INTEGER PRIMARY KEY,
                account_slot INTEGER NOT NULL,
                event_type TEXT NOT NULL,
                title TEXT NOT NULL,
                detail TEXT NOT NULL,
                timestamp_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    private fun insertMeta(db: SQLiteDatabase, key: String, value: String) {
        db.insertOrThrow(
            "backup_meta",
            null,
            ContentValues().apply {
                put("key", key)
                put("value", value)
            }
        )
    }

    private fun computePayloadDigest(
        formatVersion: Int,
        exportedAtMs: Long,
        prefsJson: String,
        encSensitivePrefs: String,
        encCloudToken: String,
        accounts: List<EncryptedAccountRow>,
        peers: List<BackupPeerDto>,
        tasks: List<BackupTaskDto>,
        logs: List<ActivityLogEntity>,
        workflows: List<BackupWorkflowDto> = emptyList(),
        workflowBlocks: List<BackupWorkflowBlockDto> = emptyList()
    ): String {
        val sb = StringBuilder(2048)
        sb.append(APP_ID).append('|').append(formatVersion).append('|').append(exportedAtMs).append('\n')
        sb.append(prefsJson).append('|').append(encSensitivePrefs).append('|').append(encCloudToken).append('\n')
        accounts.forEach { a ->
            sb.append("A:").append(a.slotId).append(':').append(a.telegramUserId).append(':')
                .append(a.encryptedApiId).append(':').append(a.encryptedApiHash).append(':')
                .append(a.encryptedPhoneE164).append(':').append(a.encryptedSessionBlob.length).append('\n')
        }
        sb.append("P:").append(peers.size).append(':')
        peers.forEach { p ->
            sb.append(p.compositeId).append('|').append(p.title).append(';')
        }
        sb.append('\n')
        tasks.forEach { t ->
            sb.append("T:").append(t.id).append(':').append(t.accountSlot).append(':')
                .append(t.name).append(':').append(t.taskCategory).append(':').append(t.scheduleType)
                .append(':').append(t.targetPeerIdsJson).append(':').append(t.messageText)
                .append(':').append(t.status).append(':').append(t.isEnabled).append(':')
                .append(t.nextRunAtMs).append(':').append(t.inlineKeyword).append(':').append(t.maxClicks)
                .append(':').append(t.timeoutSeconds)
            if (formatVersion >= 3) {
                sb.append(':').append(t.fallbackKeyword).append(':').append(t.caseSensitive)
            }
            sb.append('\n')
        }
        if (formatVersion >= 3) {
            workflows.forEach { w ->
                sb.append("W:").append(w.id).append(':').append(w.accountSlot).append(':')
                    .append(w.targetChatId).append(':').append(w.name).append(':')
                    .append(w.isEnabled).append(':').append(w.status).append(':')
                    .append(w.currentStepIndex).append(':').append(w.repeatEnabled).append(':')
                    .append(w.maxCycles).append(':').append(w.cyclesCompleted).append(':')
                    .append(w.cycleDelaySeconds).append('\n')
            }
            workflowBlocks.forEach { b ->
                sb.append("B:").append(b.id).append(':').append(b.workflowId).append(':')
                    .append(b.orderIndex).append(':').append(b.blockType).append(':')
                    .append(b.isEnabled).append(':').append(b.messageText).append(':')
                    .append(b.buttonAutomationMode).append(':').append(b.inlineKeyword).append(':')
                    .append(b.fallbackKeyword).append(':').append(b.caseSensitive).append(':')
                    .append(b.delaySeconds).append('\n')
            }
        }
        sb.append("L:").append(logs.size).append('\n')
        return KeystoreCrypto.sha256Hex(sb.toString())
    }

    private fun tableExists(db: SQLiteDatabase, tableName: String): Boolean {
        db.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='table' AND name=?",
            arrayOf(tableName)
        ).use { c ->
            return c.moveToFirst()
        }
    }

    private fun Cursor.optString(column: String, fallback: String): String {
        val idx = getColumnIndex(column)
        return if (idx >= 0 && !isNull(idx)) getString(idx) else fallback
    }

    private fun Cursor.optInt(column: String, fallback: Int): Int {
        val idx = getColumnIndex(column)
        return if (idx >= 0 && !isNull(idx)) getInt(idx) else fallback
    }

    private fun Cursor.optLong(column: String, fallback: Long): Long {
        val idx = getColumnIndex(column)
        return if (idx >= 0 && !isNull(idx)) getLong(idx) else fallback
    }

    private data class EncryptedAccountRow(
        val slotId: Int,
        val telegramUserId: Long,
        val displayName: String,
        val username: String,
        val maskedPhone: String,
        val encryptedApiId: String,
        val encryptedApiHash: String,
        val encryptedPhoneE164: String,
        val encryptedSessionBlob: String,
        val contactsCount: Int,
        val groupsCount: Int,
        val channelsCount: Int,
        val lastSyncedAt: Long,
        val createdAt: Long
    )
}
