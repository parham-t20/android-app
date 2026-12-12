package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.i18n.AppLanguage
import com.example.security.AppLockType
import com.example.security.KeystoreCrypto
import com.example.ui.theme.TeleflowThemeVariant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.teleflowDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "teleflow_settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

enum class AnimationSpeedPreset(
    val code: String,
    val scale: Float
) {
    FAST("fast", 0.78f),
    BALANCED("balanced", 1.0f),
    REDUCED("reduced", 0.55f);

    companion object {
        fun fromCode(code: String?): AnimationSpeedPreset {
            return entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: FAST
        }
    }
}

data class AppPreferences(
    val language: AppLanguage = AppLanguage.EN,
    val themeVariant: TeleflowThemeVariant = TeleflowThemeVariant.DARK_MIDNIGHT,
    val notificationsEnabled: Boolean = true,
    val use24HourTime: Boolean = true,
    val useIsoDateFormat: Boolean = false,
    val hapticFeedbackEnabled: Boolean = true,
    val animationsEnabled: Boolean = true,
    val animationSpeed: AnimationSpeedPreset = AnimationSpeedPreset.FAST,
    val autoRestartOnBoot: Boolean = true,
    val appLockEnabled: Boolean = false,
    val lockType: AppLockType = AppLockType.NONE,
    val biometricEnabled: Boolean = false,
    val pinHash: String = "",
    val activeAccountSlot: Int = 1,
    val backgroundServiceEnabled: Boolean = true,
    val cloudBackendEnabled: Boolean = false,
    val cloudBackendUrl: String = "",
    val encryptedCloudToken: String = "",
    val cloudLastSyncAtMs: Long = 0L,
    val cloudLastStatus: String = "",
    val backupLastWrittenAtMs: Long = 0L,
    val backupDisplayPath: String = "App Managed Device Backup",
    val backupMediaStoreUri: String = "",
    val backupTreeUri: String = "",
    val backupPromptHandled: Boolean = false
)

class SettingsDataStore(private val context: Context) {

    private object Keys {
        val LANGUAGE = stringPreferencesKey("language_code")
        val THEME = stringPreferencesKey("theme_variant")
        val NOTIFICATIONS = booleanPreferencesKey("notifications_enabled")
        val USE_24H_TIME = booleanPreferencesKey("use_24h_time")
        val ISO_DATE = booleanPreferencesKey("iso_date_format")
        val HAPTIC_FEEDBACK = booleanPreferencesKey("haptic_feedback_enabled")
        val ANIMATIONS_ENABLED = booleanPreferencesKey("animations_enabled")
        val ANIMATION_SPEED = stringPreferencesKey("animation_speed_preset")
        val AUTO_RESTART = booleanPreferencesKey("auto_restart_boot")
        val APP_LOCK = booleanPreferencesKey("app_lock_enabled")
        val LOCK_TYPE = stringPreferencesKey("app_lock_type")
        val BIOMETRIC = booleanPreferencesKey("biometric_enabled")
        val PIN_HASH = stringPreferencesKey("pin_hash")
        val ACTIVE_SLOT = intPreferencesKey("active_account_slot")
        val CLOUD_ENABLED = booleanPreferencesKey("cloud_backend_enabled")
        val CLOUD_URL = stringPreferencesKey("cloud_backend_url")
        val CLOUD_TOKEN_ENC = stringPreferencesKey("cloud_backend_token_enc")
        val CLOUD_LAST_SYNC = longPreferencesKey("cloud_backend_last_sync")
        val CLOUD_LAST_STATUS = stringPreferencesKey("cloud_backend_last_status")
        val BACKUP_LAST_WRITTEN = longPreferencesKey("backup_last_written_ms")
        val BACKUP_DISPLAY_PATH = stringPreferencesKey("backup_display_path")
        val BACKUP_MEDIA_URI = stringPreferencesKey("backup_media_store_uri")
        val BACKUP_TREE_URI = stringPreferencesKey("backup_tree_uri")
        val BACKUP_PROMPT_HANDLED = booleanPreferencesKey("backup_prompt_handled")
    }

    val preferencesFlow: Flow<AppPreferences> = context.teleflowDataStore.data.map { prefs ->
        val rawHash = prefs[Keys.PIN_HASH] ?: ""
        val storedAppLock = prefs[Keys.APP_LOCK] ?: false
        val parsedType = AppLockType.fromCode(prefs[Keys.LOCK_TYPE])
        val effectiveLockType = when {
            !storedAppLock || rawHash.isBlank() -> AppLockType.NONE
            parsedType == AppLockType.NONE -> AppLockType.PIN
            else -> parsedType
        }

        AppPreferences(
            language = AppLanguage.fromCode(prefs[Keys.LANGUAGE]),
            themeVariant = TeleflowThemeVariant.fromCode(prefs[Keys.THEME]),
            notificationsEnabled = prefs[Keys.NOTIFICATIONS] ?: true,
            use24HourTime = prefs[Keys.USE_24H_TIME] ?: true,
            useIsoDateFormat = prefs[Keys.ISO_DATE] ?: false,
            hapticFeedbackEnabled = prefs[Keys.HAPTIC_FEEDBACK] ?: true,
            animationsEnabled = prefs[Keys.ANIMATIONS_ENABLED] ?: true,
            animationSpeed = AnimationSpeedPreset.fromCode(prefs[Keys.ANIMATION_SPEED]),
            autoRestartOnBoot = prefs[Keys.AUTO_RESTART] ?: true,
            appLockEnabled = effectiveLockType != AppLockType.NONE,
            lockType = effectiveLockType,
            biometricEnabled = (prefs[Keys.BIOMETRIC] ?: false) && effectiveLockType != AppLockType.NONE,
            pinHash = rawHash,
            activeAccountSlot = (prefs[Keys.ACTIVE_SLOT] ?: 1).coerceIn(1, 2),
            backgroundServiceEnabled = true,
            cloudBackendEnabled = prefs[Keys.CLOUD_ENABLED] ?: false,
            cloudBackendUrl = prefs[Keys.CLOUD_URL] ?: "",
            encryptedCloudToken = prefs[Keys.CLOUD_TOKEN_ENC] ?: "",
            cloudLastSyncAtMs = prefs[Keys.CLOUD_LAST_SYNC] ?: 0L,
            cloudLastStatus = prefs[Keys.CLOUD_LAST_STATUS] ?: "",
            backupLastWrittenAtMs = prefs[Keys.BACKUP_LAST_WRITTEN] ?: 0L,
            backupDisplayPath = prefs[Keys.BACKUP_DISPLAY_PATH] ?: "App Managed Device Backup",
            backupMediaStoreUri = prefs[Keys.BACKUP_MEDIA_URI] ?: "",
            backupTreeUri = prefs[Keys.BACKUP_TREE_URI] ?: "",
            backupPromptHandled = prefs[Keys.BACKUP_PROMPT_HANDLED] ?: false
        )
    }

    suspend fun setLanguage(language: AppLanguage) {
        context.teleflowDataStore.edit { it[Keys.LANGUAGE] = language.code }
    }

    suspend fun setThemeVariant(variant: TeleflowThemeVariant) {
        context.teleflowDataStore.edit { it[Keys.THEME] = variant.code }
    }

    suspend fun setNotificationsEnabled(enabled: Boolean) {
        context.teleflowDataStore.edit { it[Keys.NOTIFICATIONS] = enabled }
    }

    suspend fun setUse24HourTime(enabled: Boolean) {
        context.teleflowDataStore.edit { it[Keys.USE_24H_TIME] = enabled }
    }

    suspend fun setIsoDateFormat(enabled: Boolean) {
        context.teleflowDataStore.edit { it[Keys.ISO_DATE] = enabled }
    }

    suspend fun setHapticFeedbackEnabled(enabled: Boolean) {
        context.teleflowDataStore.edit { it[Keys.HAPTIC_FEEDBACK] = enabled }
    }

    suspend fun setAnimationsEnabled(enabled: Boolean) {
        context.teleflowDataStore.edit { it[Keys.ANIMATIONS_ENABLED] = enabled }
    }

    suspend fun setAnimationSpeed(preset: AnimationSpeedPreset) {
        context.teleflowDataStore.edit { it[Keys.ANIMATION_SPEED] = preset.code }
    }

    suspend fun setAutoRestartOnBoot(enabled: Boolean) {
        context.teleflowDataStore.edit { it[Keys.AUTO_RESTART] = enabled }
    }

    suspend fun setAppLockSecret(lockType: AppLockType, rawSecret: String) {
        context.teleflowDataStore.edit { prefs ->
            if (lockType == AppLockType.NONE || rawSecret.isEmpty()) {
                prefs[Keys.APP_LOCK] = false
                prefs[Keys.LOCK_TYPE] = AppLockType.NONE.code
                prefs[Keys.PIN_HASH] = ""
                prefs[Keys.BIOMETRIC] = false
            } else {
                prefs[Keys.APP_LOCK] = true
                prefs[Keys.LOCK_TYPE] = lockType.code
                prefs[Keys.PIN_HASH] = KeystoreCrypto.hashLockSecret(rawSecret)
            }
        }
    }

    suspend fun disableAppLock() {
        context.teleflowDataStore.edit { prefs ->
            prefs[Keys.APP_LOCK] = false
            prefs[Keys.LOCK_TYPE] = AppLockType.NONE.code
            prefs[Keys.PIN_HASH] = ""
            prefs[Keys.BIOMETRIC] = false
        }
    }

    suspend fun setAppLock(enabled: Boolean, pin: String? = null) {
        if (!enabled) {
            disableAppLock()
        } else if (!pin.isNullOrEmpty()) {
            setAppLockSecret(AppLockType.PIN, pin)
        }
    }

    suspend fun setBiometricEnabled(enabled: Boolean) {
        context.teleflowDataStore.edit { it[Keys.BIOMETRIC] = enabled }
    }

    suspend fun setActiveAccountSlot(slot: Int) {
        context.teleflowDataStore.edit { it[Keys.ACTIVE_SLOT] = slot.coerceIn(1, 2) }
    }

    suspend fun setCloudBackendConfig(enabled: Boolean, url: String, rawToken: String?) {
        context.teleflowDataStore.edit { prefs ->
            prefs[Keys.CLOUD_ENABLED] = enabled
            prefs[Keys.CLOUD_URL] = url.trim().trimEnd('/')
            if (rawToken != null) {
                prefs[Keys.CLOUD_TOKEN_ENC] = if (rawToken.isBlank()) "" else KeystoreCrypto.encrypt(rawToken.trim())
            }
        }
    }

    suspend fun updateCloudSyncResult(status: String, timestampMs: Long = System.currentTimeMillis()) {
        context.teleflowDataStore.edit { prefs ->
            prefs[Keys.CLOUD_LAST_STATUS] = status
            prefs[Keys.CLOUD_LAST_SYNC] = timestampMs
        }
    }

    suspend fun updateBackupWriteMetadata(timestampMs: Long, displayPath: String) {
        context.teleflowDataStore.edit { prefs ->
            prefs[Keys.BACKUP_LAST_WRITTEN] = timestampMs
            prefs[Keys.BACKUP_DISPLAY_PATH] = displayPath
        }
    }

    suspend fun setBackupMediaStoreUri(uri: String) {
        context.teleflowDataStore.edit { prefs ->
            prefs[Keys.BACKUP_MEDIA_URI] = uri
        }
    }

    suspend fun setBackupTreeUri(uri: String) {
        context.teleflowDataStore.edit { prefs ->
            prefs[Keys.BACKUP_TREE_URI] = uri
        }
    }

    suspend fun setBackupPromptHandled(handled: Boolean) {
        context.teleflowDataStore.edit { prefs ->
            prefs[Keys.BACKUP_PROMPT_HANDLED] = handled
        }
    }
}
