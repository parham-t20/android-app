package com.example.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.db.AccountConnectionStatus
import com.example.data.db.AccountEntity
import com.example.i18n.AppLanguage
import com.example.scheduler.ExactAlarmScheduler
import com.example.scheduler.ScheduleCalculator
import com.example.security.AppLockType
import com.example.service.NetworkMonitor
import com.example.service.TeleflowForegroundService
import com.example.ui.components.GlassCard
import com.example.ui.components.GlassSecondaryButton
import com.example.ui.components.GlassTextField
import com.example.ui.components.LanguagePickerButton
import com.example.ui.components.LiquidGlassBackground
import com.example.ui.components.NeonPrimaryButton
import com.example.ui.components.StandardDialogActionRow
import com.example.ui.components.StatusPill
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalAppLanguage
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.LocalTeleflowColors
import com.example.ui.theme.TeleflowThemeVariant
import com.example.viewmodel.TeleflowMainState
import java.util.Locale

private enum class SettingsTab {
    GENERAL,
    ACCOUNTS,
    SECURITY
}

@Composable
fun SettingsScreen(
    state: TeleflowMainState,
    cloudFeedback: String?,
    backupFeedback: String? = null,
    onBack: () -> Unit,
    onSelectLanguage: (AppLanguage) -> Unit,
    onSelectTheme: (TeleflowThemeVariant) -> Unit,
    onToggle24HourTime: (Boolean) -> Unit,
    onToggleIsoDate: (Boolean) -> Unit,
    onToggleHapticFeedback: (Boolean) -> Unit,
    onToggleAnimations: (Boolean) -> Unit,
    onSelectAnimationSpeed: (com.example.data.AnimationSpeedPreset) -> Unit = {},
    onToggleNotifications: (Boolean) -> Unit,
    onSwitchAccount: () -> Unit,
    onSelectSlot: (Int) -> Unit,
    onAddAccount: (Int) -> Unit,
    onReconnectAccount: (Int) -> Unit,
    onDisconnectAccount: (Int) -> Unit,
    onToggleAutoRestart: (Boolean) -> Unit,
    onVerifyCurrentSecret: (String) -> Boolean,
    onSetAppLockSecret: (AppLockType, String) -> Unit,
    onDisableAppLock: () -> Unit,
    onToggleBiometric: (Boolean) -> Unit,
    onSaveCloudConfig: (enabled: Boolean, url: String, rawToken: String?) -> Unit,
    onTestCloudConnection: (url: String, rawTokenInput: String) -> Unit,
    onSyncCloudNow: () -> Unit,
    onExportBackupNow: () -> Unit = {},
    onImportBackupUri: (Uri) -> Unit = {},
    onSetPersistentBackupFolder: (Uri) -> Unit = {},
    onStartFreshDatabase: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val colors = LocalTeleflowColors.current
    val language = LocalAppLanguage.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val prefs = state.preferences

    var selectedTab by rememberSaveable(
        stateSaver = Saver<SettingsTab, String>(
            save = { it.name },
            restore = { runCatching { SettingsTab.valueOf(it) }.getOrDefault(SettingsTab.GENERAL) }
        )
    ) { mutableStateOf(SettingsTab.GENERAL) }

    var showLockConfigDialog by remember { mutableStateOf(false) }
    var dialogTargetLockType by remember { mutableStateOf(AppLockType.PIN) }
    var showVerifyDisableDialog by remember { mutableStateOf(false) }
    var securityBannerMessage by remember { mutableStateOf<String?>(null) }

    var confirmDisconnectSlot by remember { mutableStateOf<Int?>(null) }
    var infoDialogContent by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showCloudSection by remember { mutableStateOf(prefs.cloudBackendEnabled) }
    var showResetWarningDialog by remember { mutableStateOf(false) }

    var permissionRefreshTick by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionRefreshTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { permissionRefreshTick++ }
    )

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri ->
            if (uri != null) {
                onImportBackupUri(uri)
            }
        }
    )

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
        onResult = { uri ->
            if (uri != null) {
                onSetPersistentBackupFolder(uri)
            }
        }
    )

    val fgServiceRunning by TeleflowForegroundService.isForegroundRunning.collectAsStateWithLifecycle()

    val notificationsGranted = remember(permissionRefreshTick) {
        val areEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            areEnabled && ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            areEnabled
        }
    }

    val exactAlarmsGranted = remember(permissionRefreshTick) {
        ExactAlarmScheduler.canScheduleExactAlarms(context)
    }

    val batteryUnrestricted = remember(permissionRefreshTick) {
        context.getSystemService(PowerManager::class.java)
            ?.isIgnoringBatteryOptimizations(context.packageName) ?: true
    }

    val backgroundDataUnrestricted = remember(permissionRefreshTick) {
        NetworkMonitor(context).isBackgroundDataUnrestricted()
    }

    val biometricAvailable = remember(permissionRefreshTick) {
        BiometricManager.from(context).canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK
        ) == BiometricManager.BIOMETRIC_SUCCESS
    }

    var cloudEnabled by remember(prefs.cloudBackendEnabled) { mutableStateOf(prefs.cloudBackendEnabled) }
    var cloudUrl by remember(prefs.cloudBackendUrl) { mutableStateOf(prefs.cloudBackendUrl) }
    var cloudTokenInput by remember { mutableStateOf("") }

    LiquidGlassBackground {
        Column(
            modifier = modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Top Settings Bar (Back + Title + Globe ONLY)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("settings_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, strings.back, tint = colors.textPrimary)
                    }
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = strings.tabSettings,
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                }
                LanguagePickerButton(onSelectLanguage = onSelectLanguage)
            }

            // ONLY 3 Settings Tabs: General | Accounts | Security
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    SettingsTab.GENERAL to strings.settingsGeneral,
                    SettingsTab.ACCOUNTS to strings.settingsAccounts,
                    SettingsTab.SECURITY to strings.settingsPrivacySecurity
                ).forEach { (tab, label) ->
                    val selected = selectedTab == tab
                    Surface(
                        onClick = { selectedTab = tab },
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) {
                            colors.neonPrimary.copy(alpha = if (colors.isLight) 0.16f else 0.24f)
                        } else {
                            colors.glassCard.copy(alpha = if (colors.isLight) 0.85f else 0.55f)
                        },
                        border = BorderStroke(
                            1.dp,
                            if (selected) colors.neonPrimary else colors.glassBorder
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings_tab_${tab.name.lowercase()}")
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) colors.neonPrimary else colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                when (selectedTab) {
                    SettingsTab.GENERAL -> {
                        item {
                            GeneralSettingsContent(
                                prefs = prefs,
                                notificationsGranted = notificationsGranted,
                                exactAlarmsGranted = exactAlarmsGranted,
                                batteryUnrestricted = batteryUnrestricted,
                                backgroundDataUnrestricted = backgroundDataUnrestricted,
                                fgServiceRunning = fgServiceRunning,
                                runtimeStatus = state.runtimeStatus,
                                onSelectTheme = onSelectTheme,
                                onOpenNotificationSettings = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    } else {
                                        openAppNotificationSettings(context)
                                    }
                                },
                                onOpenExactAlarmSettings = {
                                    openExactAlarmSettings(context)
                                },
                                onOpenBatterySettings = {
                                    openBatteryOptimizationSettings(context)
                                },
                                onOpenNetworkSettings = {
                                    openBackgroundDataSettings(context)
                                },
                                onToggle24HourTime = onToggle24HourTime,
                                onToggleIsoDate = onToggleIsoDate,
                                onToggleHapticFeedback = onToggleHapticFeedback,
                                onToggleAnimations = onToggleAnimations,
                                onSelectAnimationSpeed = onSelectAnimationSpeed,
                                onToggleNotifications = onToggleNotifications,
                                onShowPrivacyPolicy = {
                                    infoDialogContent = strings.privacyPolicyLabel to strings.privacyPolicyText
                                },
                                onShowTermsOfService = {
                                    infoDialogContent = strings.termsOfServiceLabel to strings.termsOfServiceText
                                }
                            )
                        }
                    }

                    SettingsTab.ACCOUNTS -> {
                        item {
                            SettingsSectionHeader(Icons.Rounded.SwapHoriz, strings.settingsAccounts)
                        }
                        item {
                            val acc1 = state.accounts.firstOrNull { it.slotId == 1 }
                            val tasksSlot1 = state.allTasks.count { it.accountSlot == 1 && it.isEnabled }
                            AccountSettingsSlotCard(
                                slotId = 1,
                                title = strings.manageAccount01,
                                account = acc1,
                                isActiveSlot = state.activeSlot == 1,
                                activeTasksCount = tasksSlot1,
                                onSelectSlot = { onSelectSlot(1) },
                                onAdd = { onAddAccount(1) },
                                onReconnect = { onReconnectAccount(1) },
                                onDisconnect = { confirmDisconnectSlot = 1 }
                            )
                        }
                        item {
                            val acc2 = state.accounts.firstOrNull { it.slotId == 2 }
                            val tasksSlot2 = state.allTasks.count { it.accountSlot == 2 && it.isEnabled }
                            AccountSettingsSlotCard(
                                slotId = 2,
                                title = strings.manageAccount02,
                                account = acc2,
                                isActiveSlot = state.activeSlot == 2,
                                activeTasksCount = tasksSlot2,
                                onSelectSlot = { onSelectSlot(2) },
                                onAdd = { onAddAccount(2) },
                                onReconnect = { onReconnectAccount(2) },
                                onDisconnect = { confirmDisconnectSlot = 2 }
                            )
                        }
                        if (state.accounts.size >= 2) {
                            item {
                                NeonPrimaryButton(
                                    text = strings.switchAccount,
                                    onClick = onSwitchAccount,
                                    leadingIcon = { Icon(Icons.Rounded.SwapHoriz, null) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }

                    SettingsTab.SECURITY -> {
                        item {
                            SettingsSectionHeader(Icons.Rounded.Security, strings.settingsPrivacySecurity)
                        }
                        item {
                            GlassCard(modifier = Modifier.fillMaxWidth().testTag("security_app_lock_card")) {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(Icons.Rounded.Lock, null, tint = colors.neonPrimary, modifier = Modifier.size(20.dp))
                                            Spacer(Modifier.width(10.dp))
                                            Column {
                                                Text(strings.appLockTitle, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                                                Text(strings.appLockDesc, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                                            }
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        val methodBadge = when (prefs.lockType) {
                                            AppLockType.NONE -> strings.lockMethodNone
                                            AppLockType.PIN -> strings.lockMethodPin
                                            AppLockType.PATTERN -> strings.lockMethodPattern
                                            AppLockType.PASSWORD -> strings.lockMethodPassword
                                        }
                                        StatusPill(
                                            text = methodBadge,
                                            color = if (prefs.appLockEnabled) colors.success else colors.textMuted
                                        )
                                    }

                                    val currentSecurityBanner = securityBannerMessage
                                    if (currentSecurityBanner != null) {
                                        Text(
                                            text = currentSecurityBanner,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.success
                                        )
                                    }

                                    if (!prefs.appLockEnabled) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            listOf(
                                                AppLockType.PIN to strings.lockMethodPin,
                                                AppLockType.PATTERN to strings.lockMethodPattern,
                                                AppLockType.PASSWORD to strings.lockMethodPassword
                                            ).forEach { (type, label) ->
                                                GlassSecondaryButton(
                                                    text = label,
                                                    onClick = {
                                                        dialogTargetLockType = type
                                                        securityBannerMessage = null
                                                        showLockConfigDialog = true
                                                    },
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .testTag("setup_lock_${type.code}_button")
                                                )
                                            }
                                        }
                                    } else {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            NeonPrimaryButton(
                                                text = strings.changeLockButton,
                                                onClick = {
                                                    dialogTargetLockType = prefs.lockType
                                                    securityBannerMessage = null
                                                    showLockConfigDialog = true
                                                },
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .testTag("change_lock_button")
                                            )
                                            GlassSecondaryButton(
                                                text = strings.disableLockButton,
                                                onClick = {
                                                    securityBannerMessage = null
                                                    showVerifyDisableDialog = true
                                                },
                                                tint = colors.softError,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .testTag("disable_lock_button")
                                            )
                                        }
                                    }

                                    if (prefs.appLockEnabled) {
                                        SettingsToggleRow(
                                            icon = Icons.Rounded.Fingerprint,
                                            title = strings.biometricAuthTitle,
                                            subtitle = if (biometricAvailable) strings.biometricAuthDesc else strings.biometricNotAvailableDesc,
                                            checked = prefs.biometricEnabled && biometricAvailable,
                                            onCheckedChange = { enabled ->
                                                if (biometricAvailable) {
                                                    onToggleBiometric(enabled)
                                                }
                                            }
                                        )
                                    }

                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(strings.encryptedSessionTitle, style = MaterialTheme.typography.titleMedium, color = colors.success)
                                        Text(strings.encryptedSessionDesc, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                                    }
                                }
                            }
                        }

                        item {
                            GlassCard(
                                accentBorder = prefs.backupLastWrittenAtMs > 0L,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("settings_backup_card")
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                            Icon(Icons.Rounded.Save, null, tint = colors.neonPrimary, modifier = Modifier.size(20.dp))
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                text = strings.backupSectionTitle,
                                                style = MaterialTheme.typography.titleMedium,
                                                color = colors.textPrimary
                                            )
                                        }
                                        StatusPill(
                                            text = strings.autoSaveEnabledBadge,
                                            color = colors.success
                                        )
                                    }

                                    Text(
                                        text = strings.backupAutoSaveDesc,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSecondary
                                    )

                                    val lastSavedText = if (prefs.backupLastWrittenAtMs > 0L) {
                                        String.format(
                                            strings.backupLastSavedFormat,
                                            ScheduleCalculator.formatTimestamp(
                                                prefs.backupLastWrittenAtMs,
                                                language,
                                                prefs.useIsoDateFormat,
                                                prefs.use24HourTime
                                            )
                                        )
                                    } else {
                                        strings.backupNeverSaved
                                    }
                                    Text(
                                        text = lastSavedText,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textMuted
                                    )
                                    Text(
                                        text = String.format(Locale.getDefault(), strings.rotatingBackupsFormat, 3),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.neonPrimary
                                    )

                                    if (!backupFeedback.isNullOrBlank()) {
                                        Text(
                                            text = backupFeedback,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.neonPrimary
                                        )
                                    }

                                    GlassSecondaryButton(
                                        text = strings.chooseBackupFolderButton,
                                        onClick = { folderPickerLauncher.launch(null) },
                                        modifier = Modifier.fillMaxWidth().testTag("choose_backup_folder_button")
                                    )
                                    GlassSecondaryButton(
                                        text = strings.importDatabaseBackupButton,
                                        onClick = {
                                            importBackupLauncher.launch(arrayOf("application/octet-stream", "*/*", "application/json"))
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("settings_restore_backup_button")
                                    )
                                    GlassSecondaryButton(
                                        text = strings.resetDatabaseButton,
                                        onClick = { showResetWarningDialog = true },
                                        tint = colors.softError,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("reset_database_button")
                                    )
                                }
                            }
                        }

                        item {
                            GlassCard(modifier = Modifier.fillMaxWidth()) {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    SettingsToggleRow(
                                        icon = Icons.Rounded.Refresh,
                                        title = strings.autoRestartTitle,
                                        subtitle = strings.autoRestartDesc,
                                        checked = prefs.autoRestartOnBoot,
                                        onCheckedChange = onToggleAutoRestart
                                    )
                                    Text(
                                        text = strings.deviceOffLimitationTitle,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = colors.warning
                                    )
                                    Text(
                                        text = strings.deviceOffLimitationDesc,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSecondary
                                    )
                                }
                            }
                        }

                        item {
                            GlassCard(
                                accentBorder = cloudEnabled,
                                modifier = Modifier.fillMaxWidth().testTag("cloud_relay_card")
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { showCloudSection = !showCloudSection },
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(Icons.Rounded.CloudSync, null, tint = colors.neonPrimary, modifier = Modifier.size(20.dp))
                                            Spacer(Modifier.width(8.dp))
                                            Text(strings.cloudBackendTitle, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                                        }
                                        Icon(
                                            imageVector = if (showCloudSection) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                            contentDescription = null,
                                            tint = colors.textSecondary
                                        )
                                    }

                                    AnimatedVisibility(visible = showCloudSection) {
                                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Text(
                                                text = strings.cloudBackendDesc,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.textSecondary
                                            )
                                            SettingsToggleRow(
                                                icon = null,
                                                title = strings.cloudBackendEnableLabel,
                                                subtitle = null,
                                                checked = cloudEnabled,
                                                onCheckedChange = { next ->
                                                    cloudEnabled = next
                                                    onSaveCloudConfig(next, cloudUrl, cloudTokenInput.takeIf { it.isNotBlank() })
                                                }
                                            )
                                            GlassTextField(
                                                value = cloudUrl,
                                                onValueChange = { cloudUrl = it },
                                                label = strings.cloudBackendUrlLabel,
                                                placeholder = strings.cloudBackendUrlHint,
                                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                                                modifier = Modifier.testTag("cloud_url_input")
                                            )
                                            GlassTextField(
                                                value = cloudTokenInput,
                                                onValueChange = { cloudTokenInput = it },
                                                label = strings.cloudBackendTokenLabel,
                                                placeholder = if (prefs.encryptedCloudToken.isNotBlank()) "•••••••• (Saved)" else "Bearer token",
                                                visualTransformation = PasswordVisualTransformation(),
                                                modifier = Modifier.testTag("cloud_token_input")
                                            )
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                GlassSecondaryButton(
                                                    text = strings.cloudBackendTestConnection,
                                                    onClick = {
                                                        onSaveCloudConfig(cloudEnabled, cloudUrl, cloudTokenInput.takeIf { it.isNotBlank() })
                                                        onTestCloudConnection(cloudUrl, cloudTokenInput)
                                                    },
                                                    modifier = Modifier.weight(1f).testTag("cloud_test_button")
                                                )
                                                NeonPrimaryButton(
                                                    text = strings.cloudBackendSyncNow,
                                                    onClick = {
                                                        onSaveCloudConfig(cloudEnabled, cloudUrl, cloudTokenInput.takeIf { it.isNotBlank() })
                                                        onSyncCloudNow()
                                                    },
                                                    modifier = Modifier.weight(1f).testTag("cloud_sync_button")
                                                )
                                            }
                                            if (!cloudFeedback.isNullOrBlank()) {
                                                Text(cloudFeedback, style = MaterialTheme.typography.bodySmall, color = colors.neonPrimary)
                                            }
                                            if (prefs.cloudLastSyncAtMs > 0L) {
                                                Text(
                                                    text = String.format(
                                                        strings.cloudBackendLastSyncFormat,
                                                        ScheduleCalculator.formatTimestamp(
                                                            prefs.cloudLastSyncAtMs,
                                                            language,
                                                            prefs.useIsoDateFormat,
                                                            prefs.use24HourTime
                                                        )
                                                    ) + if (prefs.cloudLastStatus.isNotBlank()) " (${prefs.cloudLastStatus})" else "",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = colors.textSecondary
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showLockConfigDialog) {
        ConfigureAppLockDialog(
            currentLockType = prefs.lockType,
            initialTargetType = dialogTargetLockType,
            onVerifyCurrentSecret = onVerifyCurrentSecret,
            onSaveNewLock = { type, secret ->
                onSetAppLockSecret(type, secret)
                showLockConfigDialog = false
                securityBannerMessage = strings.lockUpdatedSuccess
            },
            onDismiss = { showLockConfigDialog = false }
        )
    }

    if (showVerifyDisableDialog) {
        VerifyAndDisableLockDialog(
            currentLockType = prefs.lockType,
            onVerifyCurrentSecret = onVerifyCurrentSecret,
            onConfirmDisable = {
                onDisableAppLock()
                showVerifyDisableDialog = false
            },
            onDismiss = { showVerifyDisableDialog = false }
        )
    }

    confirmDisconnectSlot?.let { slot ->
        AlertDialog(
            onDismissRequest = { confirmDisconnectSlot = null },
            containerColor = colors.glassCardElevated,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = { Text(strings.disconnectAccount) },
            text = { Text(strings.disconnectConfirmMsg) },
            confirmButton = {
                StandardDialogActionRow(
                    dismissText = strings.cancel,
                    confirmText = strings.disconnectAccount,
                    onDismiss = { confirmDisconnectSlot = null },
                    onConfirm = {
                        onDisconnectAccount(slot)
                        confirmDisconnectSlot = null
                    },
                    confirmIsDestructive = true
                )
            },
            dismissButton = null
        )
    }

    if (showResetWarningDialog) {
        DatabaseReplaceWarningDialog(
            strings = strings,
            onDismiss = { showResetWarningDialog = false },
            onConfirm = {
                showResetWarningDialog = false
                onStartFreshDatabase()
            }
        )
    }

    infoDialogContent?.let { (title, body) ->
        AlertDialog(
            onDismissRequest = { infoDialogContent = null },
            containerColor = colors.glassCardElevated,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = { Text(title) },
            text = { Text(body) },
            confirmButton = {
                TextButton(onClick = { infoDialogContent = null }) {
                    Text(strings.close, color = colors.neonPrimary)
                }
            }
        )
    }
}

@Composable
private fun AccountSettingsSlotCard(
    slotId: Int,
    title: String,
    account: AccountEntity?,
    isActiveSlot: Boolean,
    activeTasksCount: Int,
    onSelectSlot: () -> Unit,
    onAdd: () -> Unit,
    onReconnect: () -> Unit,
    onDisconnect: () -> Unit
) {
    val strings = LocalAppStrings.current
    val colors = LocalTeleflowColors.current
    GlassCard(
        accentBorder = isActiveSlot && account != null,
        onClick = if (account != null) onSelectSlot else null,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_account_slot_$slotId")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(title, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, fontWeight = FontWeight.Bold)
                        if (isActiveSlot && account != null) {
                            StatusPill(text = strings.activeBadge, color = colors.neonPrimary)
                        }
                    }
                    if (account != null) {
                        Text(
                            text = "${account.displayName} • ${account.maskedPhone}",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
                        )
                        Text(
                            text = String.format(strings.accountActiveTasksFormat, activeTasksCount) + " • ${strings.sessionStatusEncrypted}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textMuted
                        )
                    }
                }
                if (account == null) {
                    NeonPrimaryButton(
                        text = strings.addAccount,
                        onClick = onAdd
                    )
                } else {
                    val (statusText, statusColor) = when (account.connectionStatus) {
                        AccountConnectionStatus.CONNECTED.name -> strings.statusConnected to colors.success
                        AccountConnectionStatus.CONNECTING.name -> strings.statusConnecting to colors.warning
                        AccountConnectionStatus.AUTH_REQUIRED.name -> strings.statusAuthRequired to colors.error
                        else -> strings.statusDisconnected to colors.error
                    }
                    StatusPill(text = statusText, color = statusColor)
                }
            }

            if (account != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassSecondaryButton(
                        text = strings.reconnectAccount,
                        onClick = onReconnect,
                        modifier = Modifier.weight(1f)
                    )
                    GlassSecondaryButton(
                        text = strings.disconnectAccount,
                        onClick = onDisconnect,
                        tint = colors.softError,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

private fun openAppNotificationSettings(context: Context) {
    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    } else {
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
    runCatching { context.startActivity(intent) }.onFailure { openAppDetails(context) }
}

private fun openExactAlarmSettings(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val launched = runCatching { context.startActivity(intent) }.isSuccess
        if (launched) return
    }
    openAppDetails(context)
}

private fun openBatteryOptimizationSettings(context: Context) {
    val batteryIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
        data = Uri.fromParts("package", context.packageName, null)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(batteryIntent) }.onFailure { openAppDetails(context) }
}

private fun openBackgroundDataSettings(context: Context) {
    val dataIntent = Intent(Settings.ACTION_IGNORE_BACKGROUND_DATA_RESTRICTIONS_SETTINGS).apply {
        data = Uri.fromParts("package", context.packageName, null)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(dataIntent) }.onFailure { openAppDetails(context) }
}

private fun openAppDetails(context: Context) {
    val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.fromParts("package", context.packageName, null)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(fallback) }
}
