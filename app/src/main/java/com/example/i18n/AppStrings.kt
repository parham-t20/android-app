package com.example.i18n

interface AppStrings {
    val appName: String
    val appTagline: String
    val chooseLanguage: String

    // Navigation Tabs
    val tabHome: String
    val tabContacts: String
    val tabTasks: String
    val tabAutomation: String
    val tabSettings: String

    // Common Actions & States
    val continueLabel: String
    val save: String
    val cancel: String
    val edit: String
    val delete: String
    val confirm: String
    val close: String
    val retry: String
    val refresh: String
    val search: String
    val selectAll: String
    val clearSelection: String
    val selectedCountFormat: String // "%d selected"
    val preview: String
    val details: String
    val enable: String
    val disable: String
    val enabled: String
    val disabled: String
    val loading: String
    val noData: String
    val back: String

    // Auth & Onboarding
    val authTitle: String
    val authSubtitle: String
    val apiIdLabel: String
    val apiIdHint: String
    val apiHashLabel: String
    val apiHashHint: String
    val showApiHash: String
    val hideApiHash: String
    val phoneNumberLabel: String
    val phoneNumberHint: String
    val selectCountryTitle: String
    val searchCountryHint: String
    val connectAccountButton: String
    val connectingToTelegram: String
    val invalidApiIdError: String
    val invalidApiHashError: String
    val invalidPhoneError: String
    val apiCredsHelper: String

    // Verification (OTP)
    val verifyTitle: String
    val verifySubtitleTelegram: String
    val verifySubtitleSms: String
    val verifySubtitleCall: String
    val verifySubtitleFlashCall: String
    val verifySubtitleMissedCall: String
    val verifySubtitleFragment: String
    val codeDigitsDetectedFormat: String // "%d-digit verification code"
    val resendCode: String
    val resendAvailableInFormat: String // "Resend in %02d:%02d"
    val verifyingCode: String
    val invalidCodeError: String
    val wrongNumberGoBack: String

    // Two-Factor Auth (2FA)
    val twoFactorTitle: String
    val twoFactorSubtitle: String
    val twoFactorPasswordLabel: String
    val twoFactorHintPrefix: String
    val verifyPasswordButton: String
    val invalidPasswordError: String

    // Connection & Account Status
    val statusConnected: String
    val statusConnecting: String
    val statusDisconnected: String
    val statusAuthRequired: String
    val statusFloodWaitFormat: String // "Rate limited: wait %ds"

    // Home Dashboard
    val accountSlot1: String
    val accountSlot2: String
    val addAccount: String
    val switchAccount: String
    val activeBadge: String
    val statContacts: String
    val statGroups: String
    val statChannels: String
    val statActiveTasks: String
    val statPausedTasks: String
    val backgroundServiceStatus: String
    val serviceRunning: String
    val serviceStandby: String
    val serviceStatusEngineIdle: String
    val serviceStatusPaused: String
    val recentActivity: String
    val noRecentActivity: String
    val stopAllTasks: String
    val allTasksStoppedMsg: String

    // Contacts / Groups / Channels
    val contactsSearchHint: String
    val sectionContacts: String
    val sectionGroups: String
    val sectionChannels: String
    val reachableLabel: String
    val restrictedLabel: String
    val membersFormat: String // "%s members"
    val subscribersFormat: String // "%s subscribers"
    val peerIdFormat: String // "ID: %d"
    val noTargetsFound: String
    val syncTargetsNow: String
    val selectAtLeastOneTarget: String
    val connectAccountFirst: String
    val continueWithMessage: String
    val continueWithButtonAutomation: String
    val selectGroupForButtonAutomation: String

    // Task Composer & Scheduler
    val createScheduledTask: String
    val editScheduledTask: String
    val taskNameLabel: String
    val taskNameHint: String
    val messageContentLabel: String
    val messageContentHint: String
    val messagePreviewTitle: String
    val scheduleTypeLabel: String
    val scheduleOneTime: String
    val scheduleDaily: String
    val scheduleWeekly: String
    val scheduleMonthly: String
    val scheduleCustomInterval: String
    val scheduleAlways: String
    val dateLabel: String
    val timeLabel: String
    val hourLabel: String
    val minuteLabel: String
    val secondLabel: String
    val selectWeekdays: String
    val dayOfMonthFormat: String // "Day %d"
    val intervalDurationLabel: String
    val minIntervalLabel: String
    val maxIntervalLabel: String
    val safeMinIntervalNotice: String
    val invalidIntervalRangeError: String
    val nextExecutionFormat: String // "Next run: %s"
    val timeRemainingFormat: String // "In %s"
    val deviceTimezoneFormat: String // "Timezone: %s"
    val saveTask: String
    val taskSavedMsg: String
    val selectTimePicker: String
    val invalidTimeRangeError: String
    val targetRecipientsFormat: String // "%d targets selected"
    val weekdayShortNames: List<String> // Mon..Sun (7 items)

    // Tasks Tab
    val tasksSearchHint: String
    val filterAll: String
    val filterActive: String
    val filterPaused: String
    val filterCompleted: String
    val filterFailed: String
    val categoryScheduledTasks: String
    val categoryInlineTasks: String
    val taskCreatedAtFormat: String // "Created: %s"
    val taskLastRunFormat: String // "Last run: %s"
    val taskSuccessCountFormat: String // "Success runs: %d"
    val taskStatusActive: String
    val taskStatusWaiting: String
    val taskStatusRunning: String
    val taskStatusPaused: String
    val taskStatusCompleted: String
    val taskStatusFailed: String
    val taskStatusWaitingForNetwork: String
    val taskStatusFloodWait: String
    val scheduledVsActualFormat: String
    val deleteTaskTitle: String
    val deleteTaskConfirmMsg: String
    val noTasksYet: String

    // Automation & Inline Keyboard Monitor
    val automationTitle: String
    val automationSubtitle: String
    val createInlineRule: String
    val editInlineRule: String
    val selectGroupsForMonitor: String
    val keywordLabel: String
    val keywordDefaultValue: String
    val keywordHelper: String
    val maxClicksLabel: String
    val clickPreset1: String
    val clickPreset2: String
    val clickPreset5: String
    val clickPresetCustom: String
    val checkIntervalLabel: String
    val trustedCallbackNotice: String
    val sensitiveButtonBlockedMsg: String
    val ruleTargetGroupsFormat: String // "%d groups monitored"
    val clicksUsedFormat: String // "%d / %d executions"
    val scheduledRulesCountFormat: String // "%d scheduled rules"
    val inlineRulesCountFormat: String // "%d inline rules"
    val pendingConfirmTitle: String
    val pendingConfirmDesc: String
    val approveAction: String
    val rejectAction: String
    val monitoringActiveBadge: String
    val inlineMatchModeLabel: String
    val matchModeContains: String
    val matchModeExact: String
    val matchModeStartsWith: String
    val inlineStageFound: String
    val inlineStageValidated: String
    val inlineStagePending: String
    val inlineStageCompleted: String
    val inlineStageFailed: String
    val inlineStageNotFound: String
    val inlineStageTimeout: String
    val inlineStageNetworkError: String
    val selectedGroupsTitle: String
    val changeGroupsButton: String
    val buttonAutomationModeLabel: String
    val modeMatchAnyButtonTitle: String
    val modeMatchAnyButtonDesc: String
    val modeMatchReplyMessageTitle: String
    val modeMatchReplyMessageDesc: String
    val searchPhraseLabel: String
    val searchPhraseDescMode1: String
    val searchPhraseDescMode2: String
    val maximumActionsLabel: String
    val timeOutSecondsLabel: String
    val timeOutHelper: String
    val additionalSettingsTitle: String

    // Settings (3-Tab Redesign)
    val settingsGeneral: String
    val settingsLanguage: String
    val appearanceAndThemes: String
    val settingsTheme: String
    val themeDarkMidnight: String
    val themeDarkAurora: String
    val themeLightPearl: String
    val themeLightCrystal: String
    val themeTeleflowObsidian: String
    val themeTeleflowRadiance: String
    val permissionsReadinessTitle: String
    val permNotifications: String
    val permNotificationsDesc: String
    val permServiceStatusTitle: String
    val permServiceStatusDesc: String
    val permServiceRunningBadge: String
    val permServiceIdleBadge: String
    val permServiceNote: String
    val permBackgroundData: String
    val permNetworkDesc: String
    val permExactAlarms: String
    val permExactAlarmsDesc: String
    val permBatteryOptimization: String
    val permBatteryOptimizationDesc: String
    val permGranted: String
    val permNotGranted: String
    val permOpenSettings: String
    val oemBatteryGuideTitle: String
    val oemBatteryGuideBody: String
    val generalPreferencesTitle: String
    val timeFormatTitle: String
    val timeFormat24h: String
    val timeFormat12h: String
    val settingsNotifications: String
    val notificationPreferencesDesc: String
    val settingsTimezone: String
    val settingsDateFormat: String
    val dateFormatIso: String
    val dateFormatRegional: String
    val hapticFeedbackTitle: String
    val hapticFeedbackDesc: String
    val animationSettingsTitle: String
    val animationSettingsDesc: String
    val settingsAccounts: String
    val manageAccount01: String
    val manageAccount02: String
    val reconnectAccount: String
    val disconnectAccount: String
    val disconnectConfirmMsg: String
    val sessionStatusEncrypted: String
    val accountActiveTasksFormat: String // "%d active tasks"
    val autoRestartTitle: String
    val autoRestartDesc: String
    val deviceOffLimitationTitle: String
    val deviceOffLimitationDesc: String
    val cloudBackendTitle: String
    val cloudBackendDesc: String
    val cloudBackendEnableLabel: String
    val cloudBackendUrlLabel: String
    val cloudBackendUrlHint: String
    val cloudBackendTokenLabel: String
    val cloudBackendTestConnection: String
    val cloudBackendSyncNow: String
    val cloudBackendConnectedOk: String
    val cloudBackendLastSyncFormat: String
    val settingsPrivacySecurity: String
    val appLockTitle: String
    val appLockDesc: String
    val lockMethodTitle: String
    val lockMethodNone: String
    val lockMethodPin: String
    val lockMethodPattern: String
    val lockMethodPassword: String
    val setLockButton: String
    val changeLockButton: String
    val disableLockButton: String
    val verifyAndDisableTitle: String
    val currentSecretLabel: String
    val newSecretLabel: String
    val confirmSecretLabel: String
    val secretsMismatchError: String
    val wrongCurrentSecretError: String
    val patternMinNodesError: String
    val passwordMinLengthError: String
    val drawPatternPrompt: String
    val resetPatternButton: String
    val lockUpdatedSuccess: String
    val biometricAuthTitle: String
    val biometricAuthDesc: String
    val biometricNotAvailableDesc: String
    val encryptedSessionTitle: String
    val encryptedSessionDesc: String
    val settingsAbout: String
    val appVersionLabel: String
    val buildNumberLabel: String
    val developerInfoLabel: String
    val developerNameValue: String
    val telegramApiInfoLabel: String
    val privacyPolicyLabel: String
    val termsOfServiceLabel: String
    val privacyPolicyText: String
    val termsOfServiceText: String

    // App Lock Screen
    val unlockTitle: String
    val unlockSubtitle: String
    val unlockWithBiometric: String
    val enterPinLabel: String
    val enterPasswordLabel: String
    val setPinTitle: String
    val pinTooShortError: String
    val wrongPinError: String
    val wrongPatternError: String
    val wrongPasswordError: String

    // Notifications & Logs
    val notifTaskStarted: String
    val notifTaskPaused: String
    val notifTaskCompleted: String
    val notifConnectionLost: String
    val notifConnectionRestored: String
    val notifAuthRequired: String
    val notifTaskFailed: String
    val notifAutomationDetected: String
    val notifServiceChannelName: String
    val notifEventsChannelName: String
    val notifServiceRunningTitle: String
    val notifServiceRunningBodyFormat: String // "Active Accounts: %d • Active Tasks: %d • Status: %s"

    // Persistent Device JSON Backup & First-Screen Restore
    val restoreAccountsButton: String
    val restoreBackupSummaryFormat: String // "%d account(s) • %d task(s) • %s"
    val backupRestoredSuccessFormat: String // "Restored %d account(s) & %d task(s)"
    val backupInvalidJsonError: String
    val backupSectionTitle: String
    val backupAutoSaveDesc: String
    val backupLastSavedFormat: String // "Last auto-save: %s"
    val backupNeverSaved: String
    val backupNowButton: String
    val backupWrittenSuccess: String
    val verifyToResumeAccount: String

    // Database Backup, Welcome Back & Replace Warning
    val welcomeBackTitle: String
    val welcomeBackBody: String
    val restorePreviousDataButton: String
    val startFreshButton: String
    val dbReplaceWarningTitle: String
    val dbReplaceWarningBody: String
    val autoSaveEnabledBadge: String
    val rotatingBackupsFormat: String // "%d / 3 rotating .db copies protected"
    val chooseBackupFolderButton: String
    val backupFolderConfiguredFormat: String
    val importDatabaseBackupButton: String
    val resetDatabaseButton: String
    val selectBackupFileButton: String
    val corruptBackupTitle: String
    val corruptBackupDescFormat: String
    val createTaskAction: String
    val updateTaskAction: String
    val createInlineRuleAction: String

    // Animation Speed & Responsiveness
    val animationSpeedTitle: String
    val animationSpeedFast: String
    val animationSpeedBalanced: String
    val animationSpeedReduced: String

    // Per-Group Automation & Tasks 3-Tab Switcher
    val continueWithAutomation: String
    val tasksSubTabMessages: String
    val tasksSubTabButtons: String
    val tasksSubTabAutomations: String
    val noAutomationsYet: String
    val workflowBlocksCountFormat: String
    val workflowCyclesFormat: String
    val workflowPauseAction: String
    val workflowResumeAction: String
    val workflowStopAction: String
    val workflowDuplicateAction: String
    val deleteWorkflowConfirmMsg: String

    // Visual Block-Based Automation Builder
    val visualAutomationTitle: String
    val automationNameLabel: String
    val automationNameHint: String
    val blockLibraryTitle: String
    val workspaceTitle: String
    val emptyWorkspaceTitle: String
    val emptyWorkspaceHint: String
    val dragDropBlocksHint: String
    val toggleBlockLibraryLabel: String
    val saveChangesAction: String
    val saveWorkflowAction: String
    val repeatAutomationLabel: String
    val maxCyclesLabel: String
    val maxCyclesUnlimitedHint: String
    val cycleDelaySecondsLabel: String
    val moveUpAction: String
    val moveDownAction: String
    val duplicateBlockAction: String
    val blockSettingsTitle: String
    val blockTypeMessage: String
    val blockTypeButton: String
    val blockTypeDelay: String
    val blockDescMessage: String
    val blockDescButton: String
    val blockDescDelay: String
    val delaySecondsLabel: String
    val delaySummaryFormat: String
    val delayValidationError: String
    val caseSensitiveLabel: String
    val caseSensitiveDesc: String
    val modeFallbackButtonTitle: String
    val modeFallbackButtonDesc: String
    val modeClickLastButtonTitle: String
    val modeClickLastButtonDesc: String
    val modeClickLastSafetyNotice: String
    val primarySearchPhraseLabel: String
    val fallbackSearchPhraseLabel: String
    val fallbackSearchPhraseHelper: String
    val workflowStepStatusIdle: String
    val workflowStepStatusWaitingDelay: String
    val workflowStepStatusWaitingTrigger: String
    val workflowStepStatusRunning: String
    val workflowStepStatusCompleted: String
    val workflowStepStatusFailed: String
    val workflowEmptySaveError: String
    val workflowMessageEmptyError: String
    val workflowPhraseEmptyError: String
}
