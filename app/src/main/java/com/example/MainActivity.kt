package com.example

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.data.db.TaskCategory
import com.example.telegram.SessionAuthState
import com.example.ui.navigation.TeleflowDestination
import com.example.ui.screens.AppLockScreen
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.InlineRuleEditorScreen
import com.example.ui.screens.MainShell
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SplashScreen
import com.example.ui.screens.TaskComposerScreen
import com.example.ui.screens.VisualAutomationBuilderScreen
import com.example.ui.screens.WelcomeRestoreScreen
import com.example.ui.theme.LocalTeleflowMotion
import com.example.ui.theme.TeleflowTheme
import com.example.viewmodel.TeleflowViewModel

class MainActivity : FragmentActivity() {
    override fun onStop() {
        super.onStop()
        (application as? TeleflowApp)?.databaseBackupManager?.flushAutoBackupAsync()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val viewModel: TeleflowViewModel = viewModel()
            val state by viewModel.mainState.collectAsStateWithLifecycle()
            val currentTimeMs by viewModel.currentTimeMs.collectAsStateWithLifecycle()
            val isSyncingPeers by viewModel.isSyncingPeers.collectAsStateWithLifecycle()
            val cloudFeedback by viewModel.cloudFeedback.collectAsStateWithLifecycle()
            val isUnlocked by viewModel.isUnlocked.collectAsStateWithLifecycle()
            val showAuthFlow by viewModel.showAuthFlow.collectAsStateWithLifecycle()
            val authTargetSlot by viewModel.authTargetSlot.collectAsStateWithLifecycle()
            val taskSavedSignal by viewModel.taskSavedSignal.collectAsStateWithLifecycle()
            val detectedBackup by viewModel.detectedBackup.collectAsStateWithLifecycle()
            val backupFeedback by viewModel.backupFeedback.collectAsStateWithLifecycle()
            val authPrefill by viewModel.authPrefillCredentials.collectAsStateWithLifecycle()

            val backupDetectionState by viewModel.backupDetectionState.collectAsStateWithLifecycle()

            var splashDone by remember { mutableStateOf(false) }

            val authenticatedAccounts = state.accounts.filter { it.telegramUserId != 0L }

            // Ensure Foreground Service lifecycle matches active tasks & workflows when UI launches
            LaunchedEffect(state.allTasks, state.allWorkflows) {
                viewModel.syncBackgroundEngineLifecycle()
            }

            // Automatically close AuthScreen once the target slot reaches Ready
            val targetAuthState = state.authFlowStates[authTargetSlot]
            LaunchedEffect(targetAuthState, showAuthFlow) {
                if (showAuthFlow && targetAuthState is SessionAuthState.Ready) {
                    viewModel.switchToSlot(authTargetSlot)
                    viewModel.closeAuthFlow()
                }
            }

            TeleflowTheme(
                language = state.preferences.language,
                themeVariant = state.preferences.themeVariant,
                animationsEnabled = state.preferences.animationsEnabled,
                animationSpeed = state.preferences.animationSpeed
            ) {
                when {
                    !splashDone -> {
                        SplashScreen(onFinished = { splashDone = true })
                    }

                    state.preferences.appLockEnabled && !isUnlocked -> {
                        AppLockScreen(
                            lockType = state.preferences.lockType,
                            biometricEnabled = state.preferences.biometricEnabled,
                            onVerifySecret = { secret -> viewModel.verifySecretAndUnlock(secret) },
                            onBiometricSuccess = { viewModel.unlockApp() },
                            onSelectLanguage = viewModel::setLanguage
                        )
                    }

                    authenticatedAccounts.isEmpty() && !showAuthFlow && (backupDetectionState is com.example.backup.BackupDetectionState.ValidBackup || backupDetectionState is com.example.backup.BackupDetectionState.CorruptBackup) -> {
                        WelcomeRestoreScreen(
                            currentLanguage = state.preferences.language,
                            detectionState = backupDetectionState,
                            onSelectLanguage = viewModel::setLanguage,
                            onRestoreBackup = viewModel::confirmRestoreDetectedBackup,
                            onStartFresh = viewModel::confirmStartFreshDatabase,
                            onImportBackupUri = viewModel::importBackupFromUri,
                            onRefresh = viewModel::refreshDetectedBackup
                        )
                    }

                    authenticatedAccounts.isEmpty() || showAuthFlow -> {
                        val slot = if (authenticatedAccounts.isEmpty()) 1 else authTargetSlot
                        val slotPrefill = authPrefill?.takeIf { it.first == slot }?.second
                        AuthScreen(
                            slotId = slot,
                            authState = state.authFlowStates[slot],
                            canClose = authenticatedAccounts.isNotEmpty(),
                            detectedBackup = if (authenticatedAccounts.isEmpty()) detectedBackup else null,
                            backupFeedback = backupFeedback,
                            prefillCredentials = slotPrefill,
                            onRefreshDetectedBackup = viewModel::refreshDetectedBackup,
                            onConfirmRestore = viewModel::confirmRestoreDetectedBackup,
                            onClose = { viewModel.closeAuthFlow() },
                            onCancelPending = { viewModel.cancelPendingLogin(slot) },
                            onSelectLanguage = viewModel::setLanguage,
                            onConnectAccount = { apiId, apiHash, phoneE164 ->
                                viewModel.startLogin(slot, apiId, apiHash, phoneE164)
                            },
                            onSubmitOtp = { code -> viewModel.submitOtpCode(slot, code) },
                            onResendOtp = { viewModel.resendOtpCode(slot) },
                            onSubmitTwoFactorPassword = { pwd ->
                                viewModel.submitTwoFactorPassword(slot, pwd)
                            }
                        )
                    }

                    else -> {
                        val navController = rememberNavController()
                        val motion = LocalTeleflowMotion.current
                        val safePopBackStack: () -> Unit = {
                            if (navController.previousBackStackEntry != null) {
                                navController.popBackStack()
                            }
                        }
                        NavHost(
                            navController = navController,
                            startDestination = TeleflowDestination.MainTabs,
                            enterTransition = {
                                fadeIn(tween(motion.screenMs)) +
                                    slideInHorizontally(tween(motion.screenMs, easing = FastOutSlowInEasing)) { it / 16 }
                            },
                            exitTransition = {
                                fadeOut(tween(motion.screenExitMs))
                            },
                            popEnterTransition = {
                                fadeIn(tween(motion.screenMs))
                            },
                            popExitTransition = {
                                fadeOut(tween(motion.screenExitMs)) +
                                    slideOutHorizontally(tween(motion.screenExitMs, easing = FastOutSlowInEasing)) { it / 16 }
                            }
                        ) {
                            composable<TeleflowDestination.MainTabs> {
                                MainShell(
                                    state = state,
                                    currentTimeMs = currentTimeMs,
                                    isSyncingPeers = isSyncingPeers,
                                    taskSavedSignal = taskSavedSignal,
                                    onSelectLanguage = viewModel::setLanguage,
                                    onSwitchAccount = viewModel::switchAccount,
                                    onSelectSlot = viewModel::switchToSlot,
                                    onAddAccount = viewModel::openAddAccount,
                                    onReconnectAccount = viewModel::reconnectAccount,
                                    onSyncPeers = viewModel::syncActiveAccountPeers,
                                    onOpenSettings = {
                                        navController.navigate(TeleflowDestination.Settings) {
                                            launchSingleTop = true
                                        }
                                    },
                                    onOpenTaskComposer = { targetIds ->
                                        navController.navigate(
                                            TeleflowDestination.TaskComposer(
                                                targetPeerIdsCsv = targetIds.joinToString(","),
                                                editingTaskId = -1L
                                            )
                                        ) {
                                            launchSingleTop = true
                                        }
                                    },
                                    onOpenButtonAutomation = { groupIds ->
                                        navController.navigate(
                                            TeleflowDestination.InlineRuleEditor(
                                                targetGroupIdsCsv = groupIds.joinToString(","),
                                                editingRuleId = -1L
                                            )
                                        ) {
                                            launchSingleTop = true
                                        }
                                    },
                                    onEditTask = { task ->
                                        if (task.taskCategory == TaskCategory.INLINE_KEYBOARD.name) {
                                            navController.navigate(
                                                TeleflowDestination.InlineRuleEditor(
                                                    targetGroupIdsCsv = "",
                                                    editingRuleId = task.id
                                                )
                                            ) {
                                                launchSingleTop = true
                                            }
                                        } else {
                                            navController.navigate(
                                                TeleflowDestination.TaskComposer(
                                                    targetPeerIdsCsv = "",
                                                    editingTaskId = task.id
                                                )
                                            ) {
                                                launchSingleTop = true
                                            }
                                        }
                                    },
                                    onToggleTask = viewModel::toggleTaskEnabled,
                                    onDeleteTask = viewModel::deleteTask,
                                    onEmergencyStopAll = viewModel::emergencyStopAllTasks,
                                    onApprovePending = viewModel::approvePendingConfirmation,
                                    onRejectPending = viewModel::rejectPendingConfirmation,
                                    onOpenVisualAutomation = { groupIds ->
                                        val firstGroupId = groupIds.firstOrNull() ?: return@MainShell
                                        navController.navigate(
                                            TeleflowDestination.VisualAutomationBuilder(
                                                accountSlot = state.activeSlot,
                                                targetGroupChatId = firstGroupId,
                                                editingWorkflowId = -1L
                                            )
                                        ) {
                                            launchSingleTop = true
                                        }
                                    },
                                    onEditWorkflow = { wf ->
                                        navController.navigate(
                                            TeleflowDestination.VisualAutomationBuilder(
                                                accountSlot = wf.accountSlot,
                                                targetGroupChatId = wf.targetChatId,
                                                editingWorkflowId = wf.id
                                            )
                                        ) {
                                            launchSingleTop = true
                                        }
                                    },
                                    onDuplicateWorkflow = { wf -> viewModel.duplicateWorkflow(wf.id) },
                                    onToggleWorkflowEnabled = viewModel::toggleWorkflowEnabled,
                                    onStopWorkflow = viewModel::stopWorkflow,
                                    onDeleteWorkflow = viewModel::deleteWorkflow
                                )
                            }

                            composable<TeleflowDestination.Settings> {
                                SettingsScreen(
                                    state = state,
                                    cloudFeedback = cloudFeedback,
                                    backupFeedback = backupFeedback,
                                    onBack = safePopBackStack,
                                    onSelectLanguage = viewModel::setLanguage,
                                    onSelectTheme = viewModel::setThemeVariant,
                                    onToggle24HourTime = viewModel::setUse24HourTime,
                                    onToggleIsoDate = viewModel::setIsoDateFormat,
                                    onToggleHapticFeedback = viewModel::setHapticFeedbackEnabled,
                                    onToggleAnimations = viewModel::setAnimationsEnabled,
                                    onSelectAnimationSpeed = viewModel::setAnimationSpeed,
                                    onToggleNotifications = viewModel::setNotificationsEnabled,
                                    onSwitchAccount = viewModel::switchAccount,
                                    onSelectSlot = viewModel::switchToSlot,
                                    onAddAccount = viewModel::openAddAccount,
                                    onReconnectAccount = viewModel::reconnectAccount,
                                    onDisconnectAccount = viewModel::disconnectAccount,
                                    onToggleAutoRestart = viewModel::setAutoRestartOnBoot,
                                    onVerifyCurrentSecret = viewModel::verifyCurrentLockSecret,
                                    onSetAppLockSecret = viewModel::setAppLockSecret,
                                    onDisableAppLock = viewModel::disableAppLock,
                                    onToggleBiometric = viewModel::setBiometricEnabled,
                                    onSaveCloudConfig = viewModel::saveCloudBackendConfig,
                                    onTestCloudConnection = viewModel::testCloudBackendConnection,
                                    onSyncCloudNow = viewModel::syncTasksToCloudNow,
                                    onExportBackupNow = viewModel::exportBackupNow,
                                    onImportBackupUri = viewModel::importBackupFromUri,
                                    onSetPersistentBackupFolder = viewModel::setPersistentBackupFolder,
                                    onStartFreshDatabase = viewModel::confirmStartFreshDatabase
                                )
                            }

                            composable<TeleflowDestination.TaskComposer> { backStackEntry ->
                                val route = backStackEntry.toRoute<TeleflowDestination.TaskComposer>()
                                val existingTask = state.allTasks.firstOrNull { it.id == route.editingTaskId }
                                val targetIds = route.targetPeerIdsCsv
                                    .split(",")
                                    .mapNotNull { it.trim().toLongOrNull() }
                                    .toSet()
                                val selectedPeers = state.activeAccountPeers.filter { it.chatId in targetIds }

                                TaskComposerScreen(
                                    accountSlot = existingTask?.accountSlot ?: state.activeSlot,
                                    targetPeers = selectedPeers,
                                    existingTask = existingTask,
                                    useIsoDate = state.preferences.useIsoDateFormat,
                                    use24HourTime = state.preferences.use24HourTime,
                                    onSelectLanguage = viewModel::setLanguage,
                                    onCancel = safePopBackStack,
                                    onSave = { name, ids, names, msg, schedType, ts, h, m, s, days, dom, intervalSec, minSec, maxSec ->
                                        viewModel.saveScheduledTask(
                                            editingTaskId = existingTask?.id,
                                            accountSlot = existingTask?.accountSlot ?: state.activeSlot,
                                            name = name,
                                            targetIds = ids,
                                            targetNames = names,
                                            messageText = msg,
                                            scheduleType = schedType,
                                            scheduledTimestampMs = ts,
                                            hour = h,
                                            minute = m,
                                            second = s,
                                            weekdays = days,
                                            dayOfMonth = dom,
                                            intervalSeconds = intervalSec,
                                            minIntervalSeconds = minSec,
                                            maxIntervalSeconds = maxSec
                                        )
                                        safePopBackStack()
                                    }
                                )
                            }

                            composable<TeleflowDestination.InlineRuleEditor> { backStackEntry ->
                                val route = backStackEntry.toRoute<TeleflowDestination.InlineRuleEditor>()
                                val existingRule = state.allTasks.firstOrNull { it.id == route.editingRuleId }
                                val preselectedGroupIds = route.targetGroupIdsCsv
                                    .split(",")
                                    .mapNotNull { it.trim().toLongOrNull() }
                                    .toSet()

                                InlineRuleEditorScreen(
                                    availableGroups = state.activeAccountPeers,
                                    preselectedGroupIds = preselectedGroupIds,
                                    existingRule = existingRule,
                                    onSelectLanguage = viewModel::setLanguage,
                                    onCancel = safePopBackStack,
                                    onSaveRule = { name, groupIds, groupNames, keyword, matchMode, automationMode, maxClicks, timeoutSec, pollSec, isEnabled, fallbackKeyword, caseSensitive ->
                                        viewModel.saveInlineRule(
                                            editingTaskId = existingRule?.id,
                                            accountSlot = existingRule?.accountSlot ?: state.activeSlot,
                                            name = name,
                                            groupIds = groupIds,
                                            groupNames = groupNames,
                                            keyword = keyword,
                                            matchMode = matchMode,
                                            buttonAutomationMode = automationMode,
                                            maxClicks = maxClicks,
                                            timeoutSeconds = timeoutSec,
                                            pollIntervalSeconds = pollSec,
                                            isEnabled = isEnabled,
                                            fallbackKeyword = fallbackKeyword,
                                            caseSensitive = caseSensitive
                                        )
                                        safePopBackStack()
                                    }
                                )
                            }

                            composable<TeleflowDestination.VisualAutomationBuilder> { backStackEntry ->
                                val route = backStackEntry.toRoute<TeleflowDestination.VisualAutomationBuilder>()
                                val existingWorkflow = state.allWorkflows.firstOrNull { it.id == route.editingWorkflowId }
                                val existingBlocks = existingWorkflow?.let { wf ->
                                    state.allWorkflowBlocks.filter { it.workflowId == wf.id }.sortedBy { it.orderIndex }
                                } ?: emptyList()
                                val targetChatId = existingWorkflow?.targetChatId ?: route.targetGroupChatId
                                val targetSlot = existingWorkflow?.accountSlot ?: route.accountSlot
                                val resolvedTitle = existingWorkflow?.targetChatTitle?.takeIf { it.isNotBlank() }
                                    ?: state.activeAccountPeers.firstOrNull { it.chatId == targetChatId }?.title
                                    ?: "Group $targetChatId"

                                VisualAutomationBuilderScreen(
                                    accountSlot = targetSlot,
                                    targetGroupChatId = targetChatId,
                                    targetGroupTitle = resolvedTitle,
                                    existingWorkflow = existingWorkflow,
                                    existingBlocks = existingBlocks,
                                    useIsoDate = state.preferences.useIsoDateFormat,
                                    use24HourTime = state.preferences.use24HourTime,
                                    onSelectLanguage = viewModel::setLanguage,
                                    onCancel = safePopBackStack,
                                    onSaveWorkflow = { name, repeatEnabled, maxCycles, cycleDelaySeconds, enableImmediately, blocks ->
                                        viewModel.saveWorkflowWithBlocks(
                                            editingWorkflowId = existingWorkflow?.id,
                                            accountSlot = targetSlot,
                                            targetChatId = targetChatId,
                                            targetChatTitle = resolvedTitle,
                                            name = name,
                                            repeatEnabled = repeatEnabled,
                                            maxCycles = maxCycles,
                                            cycleDelaySeconds = cycleDelaySeconds,
                                            enableImmediately = enableImmediately,
                                            blocks = blocks
                                        )
                                        safePopBackStack()
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
