# TELEFLOW (Android)

TELEFLOW is a native Android application built with Kotlin and Jetpack Compose for Telegram MTProto (TDLib) multi-account management, scheduled messaging, visual inline keyboard automation workflows, and encrypted backup/restore.

## Features
- **MTProto / TDLib Integration**: Multi-account Telegram authentication (phone, code, 2FA password), real-time chat/contact loading, and message sending (`TdLibSession`, `TelegramAccountManager`).
- **Scheduled Messaging**: Exact alarm (`ExactAlarmScheduler`) and `WorkManager` / foreground service (`TeleflowForegroundService`, `TeleflowWorkScheduler`) task scheduling with repeat intervals.
- **Visual Automation Builder**: Node/block-based workflow builder and execution engine (`VisualAutomationBuilderScreen`, `TaskExecutionEngine`, `WorkflowExecutionCoordinator`, `InlineButtonMatcher`) for automated inline keyboard interactions.
- **Local Persistence & Security**: Room database (`TeleflowDatabase`), DataStore preferences (`SettingsDataStore`), Android Keystore encryption (`KeystoreCrypto`), biometric/PIN/pattern app lock (`AppLockScreen`), and encrypted SQLite/JSON backup & restore (`DatabaseBackupManager`, `DeviceJsonBackupManager`).
- **Localization**: Multi-language support (`en`, `fa`, `ar`, `de`) with bundled fonts.
- **Optional Cloud Relay**: Companion Node.js worker in `cloud-backend/` with client-side AES-256-GCM encrypted payload sync (`CloudBackendClient`).

## Run Locally

**Prerequisites:** [Android Studio](https://developer.android.com/studio) (JDK 21, Android SDK 36)

1. Open the project root in Android Studio.
2. Allow Gradle sync to complete.
3. Build and run the `app` configuration on an emulator or physical device.
