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
import com.example.data.db.AppSettingsEntity
import com.example.data.db.LogEventType
import com.example.security.KeystoreCrypto
import com.example.i18n.AppLanguage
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
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer

sealed class BackupDetectionState {
    data object None : BackupDetectionState()
    data class ValidBackup(val info: DetectedBackupInfo) : BackupDetectionState()
    data class CorruptBackup(val reason: String, val displayPath: String, val sourceUri: String) : BackupDetectionState()
}

/**
 * Manages automatic `.db` backups, rotating backup copies (up to 3 copies),
 * storage across SAF tree & MediaStore, startup backup detection, restore, and
 * Start Fresh rollback database protection.
 */
class DatabaseBackupManager(
    private val context: Context,
    private val repository: TeleflowRepository,
    private val settingsDataStore: SettingsDataStore
) {
    private val exceptionHandler = CoroutineExceptionHandler { _, _ -> }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private val ioMutex = Mutex()
    private var debouncedSaveJob: Job? = null

    private val _backupDetectionState = MutableStateFlow<BackupDetectionState>(BackupDetectionState.None)
    val backupDetectionState: StateFlow<BackupDetectionState> = _backupDetectionState.asStateFlow()

    // Backward-compatible flow for existing references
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
                delay(35L)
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
                val peers = accounts.flatMap { repository.getPeersForAccount(it.slotId) }
                val logs = repository.getRecentLogsSnapshot(250)
                val prefs = settingsDataStore.preferencesFlow.first()

                val hasData = accounts.any { it.telegramUserId != 0L } || tasks.isNotEmpty() || workflows.isNotEmpty()
                if (!hasData && !allowEmptyOverwrite && !hasHadLocalDataInSession) {
                    return@withLock Result.success(prefs.backupDisplayPath)
                }
                if (hasData) {
                    hasHadLocalDataInSession = true
                }

                val signingMaterial = KeystoreCrypto.getAppSigningIdentityMaterial(context)
                val stagingFile = File(context.filesDir, "db_backups/teleflow_backup.staging.db")

                val tdlibBytesBySlot = mutableMapOf<Int, ByteArray>()
                accounts.forEach { acc ->
                    val slotDir = File(context.filesDir, acc.tdlibDirName)
                    TeleflowSqliteBackupCodec.captureTdlibAuthSnapshot(slotDir)?.let { zipBytes ->
                        tdlibBytesBySlot[acc.slotId] = zipBytes
                    }
                }

                val writeResult = TeleflowSqliteBackupCodec.writeEncryptedBackupDatabase(
                    stagingFile = stagingFile,
                    accounts = accounts,
                    peers = peers,
                    tasks = tasks,
                    logs = logs,
                    prefs = prefs,
                    signingMaterial = signingMaterial,
                    tdlibDbBytesBySlot = tdlibBytesBySlot,
                    nowMs = System.currentTimeMillis(),
                    workflows = workflows,
                    workflowBlocks = workflowBlocks
                )
                if (writeResult.isFailure) {
                    throw writeResult.exceptionOrNull() ?: IllegalStateException("Encrypted SQLite backup write failed")
                }

                // Rotate backup copies: r2 <- r1 <- primary
                val backupsDir = File(context.filesDir, "db_backups")
                backupsDir.mkdirs()
                val primaryDb = File(backupsDir, "teleflow_backup.db")
                val r1Db = File(backupsDir, "teleflow_backup_r1.db")
                val r2Db = File(backupsDir, "teleflow_backup_r2.db")

                if (primaryDb.exists()) {
                    if (r1Db.exists()) r1Db.copyTo(r2Db, overwrite = true)
                    primaryDb.copyTo(r1Db, overwrite = true)
                }
                stagingFile.copyTo(primaryDb, overwrite = true)
                stagingFile.delete()

                val dbBytes = primaryDb.readBytes()
                var resolvedPath = DEFAULT_PUBLIC_DISPLAY_PATH
                var updatedMediaUri: String? = null

                // 1. Write to custom SAF tree if configured
                if (prefs.backupTreeUri.isNotBlank()) {
                    val treeUri = runCatching { Uri.parse(prefs.backupTreeUri) }.getOrNull()
                    if (treeUri != null && writeBytesToSafTree(treeUri, dbBytes)) {
                        resolvedPath = treeUri.lastPathSegment ?: resolvedPath
                    }
                }

                // 2. Write to MediaStore shared storage
                val publicWritten = writeBytesToPublicMediaStore(dbBytes, prefs.backupMediaStoreUri)
                if (publicWritten != null) {
                    resolvedPath = publicWritten.second
                    updatedMediaUri = publicWritten.first
                }

                // 3. Maintain fast internal mirror
                runCatching {
                    val internalPrimary = File(context.filesDir, "teleflow_backup.db")
                    dbBytes.let { internalPrimary.writeBytes(it) }
                }

                if (!updatedMediaUri.isNullOrBlank() && updatedMediaUri != prefs.backupMediaStoreUri) {
                    settingsDataStore.setBackupMediaStoreUri(updatedMediaUri)
                }
                settingsDataStore.updateBackupWriteMetadata(
                    timestampMs = System.currentTimeMillis(),
                    displayPath = resolvedPath
                )
                resolvedPath
            }
        }
    }

    suspend fun refreshDetectedBackupOnStartup(): BackupDetectionState = ioMutex.withLock {
        val prefs = settingsDataStore.preferencesFlow.first()
        val accounts = repository.getAllAccounts().filter { it.telegramUserId != 0L }
        if (accounts.isNotEmpty()) {
            hasHadLocalDataInSession = true
            _backupDetectionState.value = BackupDetectionState.None
            _detectedBackup.value = null
            return@withLock BackupDetectionState.None
        }

        val signingMaterial = KeystoreCrypto.getAppSigningIdentityMaterial(context)
        val candidateFiles = mutableListOf<Triple<File, String, Int>>() // file, sourceUri, rotatingCopyCount
        val tempFilesToClean = mutableListOf<File>()

        val backupsDir = File(context.filesDir, "db_backups")
        listOf(
            File(backupsDir, "teleflow_backup.db") to 1,
            File(backupsDir, "teleflow_backup_r1.db") to 2,
            File(backupsDir, "teleflow_backup_r2.db") to 3,
            File(context.filesDir, "teleflow_backup.db") to 1,
            File(context.filesDir, "teleflow_backup.json") to 1
        ).forEach { (f, count) ->
            if (f.exists() && f.canRead()) {
                candidateFiles.add(Triple(f, Uri.fromFile(f).toString(), count))
            }
        }

        // Also inspect custom SAF tree backup if configured
        if (prefs.backupTreeUri.isNotBlank()) {
            val treeUri = runCatching { Uri.parse(prefs.backupTreeUri) }.getOrNull()
            if (treeUri != null) {
                copySafBackupToTemp(treeUri)?.let { (tmpFile, docUriStr) ->
                    tempFilesToClean.add(tmpFile)
                    candidateFiles.add(Triple(tmpFile, docUriStr, 1))
                }
            }
        }

        // Also inspect MediaStore backup files (survives app uninstall/reinstall)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            listOf(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            ).forEach { collection ->
                copyMediaStoreBackupsToTemp(collection).forEach { (tmpFile, uriStr) ->
                    tempFilesToClean.add(tmpFile)
                    candidateFiles.add(Triple(tmpFile, uriStr, 1))
                }
            }
        }

        val results = mutableListOf<DetectedBackupInfo>()
        var corruptReason: String? = null
        val corruptPath = DEFAULT_PUBLIC_DISPLAY_PATH
        var corruptUri = ""

        try {
            for ((file, uri, copyCount) in candidateFiles) {
                val header = ByteArray(100)
                val readLen = runCatching { file.inputStream().use { it.read(header) } }.getOrDefault(0)
                if (readLen >= 100 && TeleflowSqliteBackupCodec.isSqliteHeader(header)) {
                    val res = TeleflowSqliteBackupCodec.readAndValidateBackupDatabase(
                        dbFile = file,
                        signingMaterial = signingMaterial,
                        sourceUri = uri,
                        sourceDisplayPath = DEFAULT_PUBLIC_DISPLAY_PATH,
                        rotatingCopyCount = copyCount
                    )
                    when (res) {
                        is SqliteBackupReadResult.Success -> {
                            results.add(res.info)
                        }
                        is SqliteBackupReadResult.CorruptOrIncompatible -> {
                            if (corruptReason == null) {
                                corruptReason = res.reason
                                corruptUri = uri
                            }
                        }
                        is SqliteBackupReadResult.Empty -> {}
                    }
                } else if (file.name.endsWith(".json", ignoreCase = true)) {
                    // Legacy JSON codec fallback
                    val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
                    val payload = raw?.let { TeleflowBackupCodec.decodeOrNull(it) }
                    if (payload != null && (payload.accounts.isNotEmpty() || payload.tasks.isNotEmpty() || payload.workflows.isNotEmpty())) {
                        results.add(
                            DetectedBackupInfo(
                                payload = payload,
                                sourceUri = uri,
                                sourceDisplayPath = DEFAULT_PUBLIC_DISPLAY_PATH,
                                isDatabaseFile = false
                            )
                        )
                    }
                }
            }
        } finally {
            tempFilesToClean.forEach { runCatching { it.delete() } }
        }

        val best = results.maxByOrNull { it.exportedAtMs }
        val state = if (best != null) {
            BackupDetectionState.ValidBackup(best)
        } else if (!corruptReason.isNullOrBlank()) {
            BackupDetectionState.CorruptBackup(corruptReason, corruptPath, corruptUri)
        } else {
            BackupDetectionState.None
        }

        _backupDetectionState.value = state
        _detectedBackup.value = (state as? BackupDetectionState.ValidBackup)?.info
        state
    }

    private fun copySafBackupToTemp(treeUri: Uri): Pair<File, String>? {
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
                    if (name == BACKUP_DB_FILE_NAME && idIdx >= 0) {
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, cursor.getString(idIdx))
                        val tmp = File.createTempFile("saf_backup_", ".db", context.cacheDir)
                        val copied = resolver.openInputStream(docUri)?.use { input ->
                            tmp.outputStream().use { out -> input.copyTo(out) }
                            true
                        } ?: false
                        if (copied) return tmp to docUri.toString()
                        tmp.delete()
                    }
                }
            }
            null
        }.getOrNull()
    }

    private fun copyMediaStoreBackupsToTemp(collectionUri: Uri): List<Pair<File, String>> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return emptyList()
        val found = mutableListOf<Pair<File, String>>()
        runCatching {
            val projection = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME
            )
            val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ? AND (${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?)"
            val args = arrayOf("teleflow_backup%", "%$BACKUP_FOLDER_NAME%", "%TELEFLOW%")
            context.contentResolver.query(
                collectionUri,
                projection,
                selection,
                args,
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val name = cursor.getString(nameCol) ?: continue
                    if (!name.endsWith(".db", ignoreCase = true) && !name.endsWith(".json", ignoreCase = true)) continue
                    val uri = ContentUris.withAppendedId(collectionUri, id)
                    val suffix = if (name.endsWith(".json", ignoreCase = true)) ".json" else ".db"
                    val tmp = File.createTempFile("ms_backup_", suffix, context.cacheDir)
                    val copied = context.contentResolver.openInputStream(uri)?.use { input ->
                        tmp.outputStream().use { out -> input.copyTo(out) }
                        true
                    } ?: false
                    if (copied) {
                        found.add(tmp to uri.toString())
                    } else {
                        tmp.delete()
                    }
                }
            }
        }
        return found
    }

    suspend fun restoreBackup(info: DetectedBackupInfo): Result<RestoreSummary> = ioMutex.withLock {
        runCatching {
            val now = System.currentTimeMillis()
            val payload = info.payload

            val materializedAccounts = if (info.isDatabaseFile && info.restoredSessionBlobs.isNotEmpty()) {
                val base = TeleflowBackupCodec.materializeAccounts(
                    payload = payload,
                    hasLocalSessionDir = { slotId ->
                        val slotDir = File(context.filesDir, "tdlib_slot_$slotId")
                        val hasDir = slotDir.exists() && (slotDir.list()?.isNotEmpty() == true)
                        hasDir || info.restoredSessionBlobs.containsKey(slotId)
                    }
                )
                // Restore TDLib auth snapshots for each slot
                info.restoredSessionBlobs.forEach { (slotId, zipBytes) ->
                    val slotDir = File(context.filesDir, "tdlib_slot_$slotId")
                    TeleflowSqliteBackupCodec.restoreTdlibAuthSnapshot(zipBytes, slotDir)
                }
                base
            } else {
                TeleflowBackupCodec.materializeAccounts(
                    payload = payload,
                    hasLocalSessionDir = { slotId ->
                        val tdDir = File(context.filesDir, "tdlib_slot_$slotId")
                        tdDir.exists() && (tdDir.list()?.isNotEmpty() == true)
                    }
                )
            }

            val materializedPeers = TeleflowBackupCodec.materializePeers(payload)
            val materializedTasks = TeleflowBackupCodec.materializeTasks(payload, now)
            val materializedWorkflows = TeleflowBackupCodec.materializeWorkflows(payload, now)
            val materializedBlocks = TeleflowBackupCodec.materializeWorkflowBlocks(payload)
            val materializedLogs = info.restoredLogs.take(500)

            val appSettings = AppSettingsEntity(
                id = 1,
                languageCode = payload.preferences.languageCode,
                themeVariantCode = payload.preferences.themeVariantCode,
                notificationsEnabled = payload.preferences.notificationsEnabled,
                use24HourTime = payload.preferences.use24HourTime,
                useIsoDateFormat = payload.preferences.useIsoDateFormat,
                hapticFeedbackEnabled = payload.preferences.hapticFeedbackEnabled,
                animationsEnabled = payload.preferences.animationsEnabled,
                animationSpeedCode = payload.preferences.animationSpeedCode,
                autoRestartOnBoot = payload.preferences.autoRestartOnBoot,
                appLockEnabled = info.restoredAppLockEnabled,
                lockTypeCode = info.restoredLockTypeCode,
                biometricEnabled = info.restoredBiometricEnabled,
                pinHash = info.restoredPinHash,
                activeAccountSlot = payload.preferences.activeAccountSlot,
                cloudBackendEnabled = payload.preferences.cloudBackendEnabled,
                cloudBackendUrl = payload.preferences.cloudBackendUrl,
                encryptedCloudToken = info.restoredCloudToken,
                updatedAtMs = now
            )

            repository.restoreSnapshot(
                accounts = materializedAccounts,
                peers = materializedPeers,
                tasks = materializedTasks,
                logs = materializedLogs,
                appSettings = appSettings,
                workflows = materializedWorkflows,
                workflowBlocks = materializedBlocks
            )

            // Sync DataStore preferences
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
            settingsDataStore.setActiveAccountSlot(p.activeAccountSlot.coerceIn(1, maxOf(1, materializedAccounts.size)))
            settingsDataStore.setCloudBackendConfig(p.cloudBackendEnabled, p.cloudBackendUrl, null)
            settingsDataStore.setBackupPromptHandled(true)
            settingsDataStore.updateBackupWriteMetadata(now, info.sourceDisplayPath)

            if (info.restoredPinHash.isNotBlank()) {
                // App lock restored
            }

            hasHadLocalDataInSession = true
            _backupDetectionState.value = BackupDetectionState.None
            _detectedBackup.value = null

            RestoreSummary(
                restoredAccounts = materializedAccounts.size,
                restoredTasks = materializedTasks.size + materializedWorkflows.size,
                restoredPeers = materializedPeers.size,
                restoredSessions = info.restoredSessionBlobs.size
            )
        }
    }

    suspend fun importBackupFromUri(uri: Uri): Result<RestoreSummary> {
        val signingMaterial = KeystoreCrypto.getAppSigningIdentityMaterial(context)
        val tempFile = File(context.filesDir, "db_backups/import_temp.db")
        val success = runCatching {
            tempFile.parentFile?.mkdirs()
            context.contentResolver.openInputStream(uri)?.use { input ->
                tempFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            } ?: return Result.failure(IllegalArgumentException("Cannot open backup URI"))
        }.isSuccess
        if (!success) return Result.failure(IllegalArgumentException("Failed to read backup stream"))

        val readRes = TeleflowSqliteBackupCodec.readAndValidateBackupDatabase(
            dbFile = tempFile,
            signingMaterial = signingMaterial,
            sourceUri = uri.toString()
        )
        tempFile.delete()

        return when (readRes) {
            is SqliteBackupReadResult.Success -> {
                restoreBackup(readRes.info).also { res ->
                    if (res.isSuccess) {
                        exportBackupNow(allowEmptyOverwrite = false)
                    }
                }
            }
            is SqliteBackupReadResult.CorruptOrIncompatible -> {
                // Try JSON import fallback
                val rawJson = runCatching {
                    context.contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText() }
                }.getOrNull()
                val payload = rawJson?.let { TeleflowBackupCodec.decodeOrNull(it) }
                if (payload != null && (payload.accounts.isNotEmpty() || payload.tasks.isNotEmpty() || payload.workflows.isNotEmpty())) {
                    val info = DetectedBackupInfo(payload = payload, sourceUri = uri.toString(), isDatabaseFile = false)
                    restoreBackup(info).also { res ->
                        if (res.isSuccess) exportBackupNow(allowEmptyOverwrite = false)
                    }
                } else {
                    Result.failure(IllegalArgumentException(readRes.reason))
                }
            }
            is SqliteBackupReadResult.Empty -> {
                Result.failure(IllegalArgumentException("Backup file contains no valid accounts or tasks."))
            }
        }
    }

    suspend fun startFreshReplacingDatabase(): Result<Unit> = ioMutex.withLock {
        runCatching {
            val vaultDb = File(context.getDatabasePath("teleflow_vault.db").absolutePath)
            val rollbackVault = File(context.filesDir, "db_backups/teleflow_vault.db.rollback")
            val backupsDir = File(context.filesDir, "db_backups")
            backupsDir.mkdirs()

            if (vaultDb.exists()) {
                vaultDb.copyTo(rollbackVault, overwrite = true)
            }

            // Replace with fresh empty DB inside repository
            repository.replaceWithFreshDatabase()
            settingsDataStore.setBackupPromptHandled(true)

            // Clear old backups and session folders so it doesn't re-prompt
            File(backupsDir, "teleflow_backup.db").delete()
            File(backupsDir, "teleflow_backup_r1.db").delete()
            File(backupsDir, "teleflow_backup_r2.db").delete()
            File(context.filesDir, "teleflow_backup.db").delete()
            File(context.filesDir, "teleflow_backup.json").delete()

            _backupDetectionState.value = BackupDetectionState.None
            _detectedBackup.value = null
            rollbackVault.delete()
            Unit
        }.onFailure { err ->
            // Rollback if failed
            runCatching {
                val vaultDb = File(context.getDatabasePath("teleflow_vault.db").absolutePath)
                val rollbackVault = File(context.filesDir, "db_backups/teleflow_vault.db.rollback")
                if (rollbackVault.exists()) {
                    rollbackVault.copyTo(vaultDb, overwrite = true)
                    rollbackVault.delete()
                }
            }
        }
    }

    suspend fun setBackupTreeUri(treeUri: Uri) {
        settingsDataStore.setBackupTreeUri(treeUri.toString())
        exportBackupNow(allowEmptyOverwrite = true)
    }

    private fun writeBytesToSafTree(treeUri: Uri, bytes: ByteArray): Boolean {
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
                    if (name == BACKUP_DB_FILE_NAME && idIdx >= 0) {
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
                "application/octet-stream",
                BACKUP_DB_FILE_NAME
            ) ?: return false

            writeBytesToUri(resolver, targetDocUri, bytes)
        }.getOrDefault(false)
    }

    private fun writeBytesToPublicMediaStore(bytes: ByteArray, cachedMediaUriStr: String): Pair<String, String>? {
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (cachedMediaUriStr.isNotBlank()) {
                val existingUri = runCatching { Uri.parse(cachedMediaUriStr) }.getOrNull()
                if (existingUri != null && writeBytesToUri(resolver, existingUri, bytes, isFreshPending = false)) {
                    return existingUri.toString() to DEFAULT_PUBLIC_DISPLAY_PATH
                }
            }

            queryOwnedMediaStoreUri(MediaStore.Downloads.EXTERNAL_CONTENT_URI)?.let { uri ->
                if (writeBytesToUri(resolver, uri, bytes, isFreshPending = false)) {
                    return uri.toString() to DEFAULT_PUBLIC_DISPLAY_PATH
                }
            }

            val candidatePaths = listOf(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI to "${Environment.DIRECTORY_DOWNLOADS}/$BACKUP_FOLDER_NAME",
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) to "${Environment.DIRECTORY_DOCUMENTS}/$BACKUP_FOLDER_NAME"
            )
            for ((collection, relPath) in candidatePaths) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, BACKUP_DB_FILE_NAME)
                    put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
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
            val docsDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), BACKUP_FOLDER_NAME)
            return runCatching {
                if (!docsDir.exists()) docsDir.mkdirs()
                val file = File(docsDir, BACKUP_DB_FILE_NAME)
                file.writeBytes(bytes)
                Uri.fromFile(file).toString() to DEFAULT_PUBLIC_DISPLAY_PATH
            }.getOrNull()
        }
    }

    private fun writeBytesToUri(resolver: ContentResolver, uri: Uri, bytes: ByteArray, isFreshPending: Boolean = false): Boolean {
        val modes = if (isFreshPending) listOf("rw", "w", "rwt") else listOf("rwt", "rw")
        for (mode in modes) {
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
        return runCatching {
            resolver.openOutputStream(uri, "wt")?.use { out ->
                out.write(bytes)
                out.flush()
            } != null
        }.getOrDefault(false)
    }

    private fun queryOwnedMediaStoreUri(collectionUri: Uri): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return runCatching {
            val projection = arrayOf(MediaStore.MediaColumns._ID)
            val selection = "${MediaStore.MediaColumns.DISPLAY_NAME} = ?"
            val args = arrayOf(BACKUP_DB_FILE_NAME)
            context.contentResolver.query(collectionUri, projection, selection, args, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID))
                    ContentUris.withAppendedId(collectionUri, id)
                } else null
            }
        }.getOrNull()
    }

    companion object {
        const val BACKUP_FOLDER_NAME = "TeleflowData"
        const val BACKUP_DB_FILE_NAME = "teleflow_backup.db"
        const val DEFAULT_PUBLIC_DISPLAY_PATH = "App Managed Device Backup"
    }
}
