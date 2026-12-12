package com.example

import com.example.backup.DetectedBackupInfo
import com.example.backup.TeleflowBackupCodec
import com.example.data.AppPreferences
import com.example.data.TeleflowRepository
import com.example.data.db.AccountConnectionStatus
import com.example.data.db.AccountEntity
import com.example.data.db.AutomationTaskEntity
import com.example.data.db.ButtonAutomationMode
import com.example.data.db.CachedPeerEntity
import com.example.data.db.InlineMatchMode
import com.example.data.db.PeerType
import com.example.data.db.ScheduleType
import com.example.data.db.TaskCategory
import com.example.data.db.TaskStatus
import com.example.i18n.AppLanguage
import com.example.i18n.CountryCatalog
import com.example.scheduler.ScheduleCalculator
import com.example.security.KeystoreCrypto
import com.example.telegram.InlineButtonInfo
import com.example.telegram.TdLibSession
import com.example.telegram.isValidInlineButtonPayload
import com.example.telegram.matchesInlineKeyword
import com.example.telegram.parseFloodWaitSeconds
import com.example.ui.theme.TeleflowThemeVariant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class TeleflowCoreTests {

    @Test
    fun alwaysScheduleRespectsSafeMinAndRandomRange() {
        val now = 1_700_000_000_000L
        val task = AutomationTaskEntity(
            accountSlot = 1,
            name = "Always Ping",
            taskCategory = TaskCategory.SCHEDULED_MESSAGE.name,
            targetPeerIdsJson = "[123]",
            targetPeerNamesJson = "[\"Test\"]",
            scheduleType = ScheduleType.ALWAYS.name,
            minIntervalSeconds = 60,
            maxIntervalSeconds = 65
        )
        val rng = Random(42)
        repeat(20) {
            val next = ScheduleCalculator.computeNextRunAtMs(task, now, rng)
            val deltaSec = (next - now) / 1000L
            assertTrue("Expected $deltaSec in 60..65", deltaSec in 60L..65L)
        }
    }

    @Test
    fun oneTimeScheduleReturnsExactTargetTimestampWithoutArtificialDelay() {
        val now = 1_700_000_000_000L
        val target = ((now + 120_000L) / 60_000L) * 60_000L // exact minute (:00 seconds)
        val task = AutomationTaskEntity(
            accountSlot = 1,
            name = "Exact Shot",
            taskCategory = TaskCategory.SCHEDULED_MESSAGE.name,
            targetPeerIdsJson = "[123]",
            targetPeerNamesJson = "[\"Test\"]",
            scheduleType = ScheduleType.ONE_TIME.name,
            scheduledTimestampMs = target
        )
        assertEquals(target, ScheduleCalculator.computeNextRunAtMs(task, now))
        // Past timestamp does not add +1000ms artificial delay
        val pastTarget = now - 500L
        val pastTask = task.copy(scheduledTimestampMs = pastTarget)
        assertEquals(now, ScheduleCalculator.computeNextRunAtMs(pastTask, now))
    }

    @Test
    fun recomputeAfterClockOrTimezoneChangeUpdatesWallClockSchedules() {
        val now = 1_700_000_000_000L
        val dailyTask = AutomationTaskEntity(
            accountSlot = 1,
            name = "Daily Noon",
            taskCategory = TaskCategory.SCHEDULED_MESSAGE.name,
            targetPeerIdsJson = "[123]",
            targetPeerNamesJson = "[\"Test\"]",
            scheduleType = ScheduleType.DAILY.name,
            timeHour = 12,
            timeMinute = 0,
            timeSecond = 0,
            nextRunAtMs = 123L // stale old clock
        )
        val recomputed = ScheduleCalculator.recomputeAfterClockOrTimezoneChange(dailyTask, now)
        assertTrue(recomputed > now)
    }

    @Test
    fun customIntervalEnforcesAntiFloodMinimum() {
        val now = 1_700_000_000_000L
        val task = AutomationTaskEntity(
            accountSlot = 1,
            name = "Too Fast",
            taskCategory = TaskCategory.SCHEDULED_MESSAGE.name,
            targetPeerIdsJson = "[123]",
            targetPeerNamesJson = "[\"Test\"]",
            scheduleType = ScheduleType.CUSTOM_INTERVAL.name,
            intervalSeconds = 2
        )
        val next = ScheduleCalculator.computeNextRunAtMs(task, now)
        assertEquals(15L, (next - now) / 1000L)
    }

    @Test
    fun peersSortEnglishFirstThenPersian() {
        val peers = listOf(
            CachedPeerEntity("1:1", 1, 1L, peerType = PeerType.CONTACT.name, title = "پویا"),
            CachedPeerEntity("1:2", 1, 2L, peerType = PeerType.CONTACT.name, title = "Zara"),
            CachedPeerEntity("1:3", 1, 3L, peerType = PeerType.CONTACT.name, title = "علی"),
            CachedPeerEntity("1:4", 1, 4L, peerType = PeerType.CONTACT.name, title = "Alice")
        )
        val sorted = TeleflowRepository.sortPeers(peers, AppLanguage.EN)
        assertEquals(listOf("Alice", "Zara", "پویا", "علی"), sorted.map { it.title })
    }

    @Test
    fun inlineMatchModesAndPayloadValidationGuardCrashes() {
        assertTrue(matchesInlineKeyword("سلام پیشی", "پیشی", InlineMatchMode.CONTAINS.name))
        assertFalse(matchesInlineKeyword("سلام پیشی", "پیشی", InlineMatchMode.EXACT.name))
        assertTrue(matchesInlineKeyword("  پیشی ", "پیشی", InlineMatchMode.EXACT.name))
        assertTrue(matchesInlineKeyword("پیشی بازی", "پیشی", InlineMatchMode.STARTS_WITH.name))
        assertFalse(matchesInlineKeyword("سلام پیشی", "پیشی", InlineMatchMode.STARTS_WITH.name))

        // Payload validation handles null/empty callbackData safely without crashing
        assertFalse(isValidInlineButtonPayload(null))
        assertFalse(isValidInlineButtonPayload(InlineButtonInfo(text = "", callbackData = byteArrayOf(1))))
        assertFalse(isValidInlineButtonPayload(InlineButtonInfo(text = "پیشی", callbackData = null, url = null)))
        assertFalse(isValidInlineButtonPayload(InlineButtonInfo(text = "پیشی", callbackData = byteArrayOf(), url = null)))
        assertTrue(isValidInlineButtonPayload(InlineButtonInfo(text = "پیشی", callbackData = byteArrayOf(1, 2))))
        assertTrue(isValidInlineButtonPayload(InlineButtonInfo(text = "پیشی", url = "https://t.me/bot")))

        assertNull(TdLibSession.detectSensitiveButtonReason("سلام پیشی", null))
        assertNotNull(TdLibSession.detectSensitiveButtonReason("پرداخت پیشی", null))
        assertNotNull(TdLibSession.detectSensitiveButtonReason("Open", "https://example.com"))
    }

    @Test
    fun floodWaitAndSecurityHelpersWorkCorrectly() {
        assertEquals(45, parseFloodWaitSeconds("FLOOD_WAIT_45"))
        assertEquals("+989 •••• 6789", KeystoreCrypto.maskPhoneNumber("+989123456789"))
        assertFalse(
            KeystoreCrypto.sanitizeLogMessage("hash=0123456789abcdef0123456789abcdef code=12345")
                .contains("0123456789abcdef")
        )
        assertTrue(CountryCatalog.validatePhone(CountryCatalog.allCountries.first { it.iso == "IR" }, "09123456789"))
        assertFalse(CountryCatalog.validatePhone(CountryCatalog.allCountries.first { it.iso == "IR" }, "123"))
    }

    @Test
    fun cloudBackendClientValidatesServerUrlsStrictly() {
        val client = com.example.cloud.CloudBackendClient()
        assertEquals("https://relay.teleflow.app", client.validateServerUrl("https://relay.teleflow.app/"))
        assertEquals("http://localhost:8080", client.validateServerUrl("http://localhost:8080/"))
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            client.validateServerUrl("http://public-insecure.example.com")
        }
    }

    @Test
    fun lockSecretsHashWithSaltedPbkdf2AndVerifyPinPatternPassword() {
        // PIN
        val pinHash = KeystoreCrypto.hashLockSecret("246810")
        assertTrue(pinHash.startsWith("pbkdf2:"))
        assertFalse(pinHash.contains("246810"))
        assertTrue(KeystoreCrypto.verifyLockSecret("246810", pinHash))
        assertFalse(KeystoreCrypto.verifyLockSecret("246811", pinHash))

        // Pattern 3x3
        val patternHash = KeystoreCrypto.hashLockSecret("0-1-2-5-8")
        assertTrue(patternHash.startsWith("pbkdf2:"))
        assertFalse(patternHash.contains("0-1-2-5-8"))
        assertTrue(KeystoreCrypto.verifyLockSecret("0-1-2-5-8", patternHash))
        assertFalse(KeystoreCrypto.verifyLockSecret("0-1-2-4-8", patternHash))

        // Alphanumeric Password + different salts for identical secrets
        val pwdHash1 = KeystoreCrypto.hashLockSecret("Teleflow#2026")
        val pwdHash2 = KeystoreCrypto.hashLockSecret("Teleflow#2026")
        assertTrue(pwdHash1 != pwdHash2) // per-secret salt
        assertTrue(KeystoreCrypto.verifyLockSecret("Teleflow#2026", pwdHash1))
        assertTrue(KeystoreCrypto.verifyLockSecret("Teleflow#2026", pwdHash2))
        assertFalse(KeystoreCrypto.verifyLockSecret("teleflow#2026", pwdHash1))

        assertEquals(com.example.security.AppLockType.PATTERN, com.example.security.AppLockType.fromCode("pattern"))
        assertEquals(com.example.security.AppLockType.PASSWORD, com.example.security.AppLockType.fromCode("password"))
    }

    @Test
    fun allSixThemesAndLegacyMigrationsMapCorrectly() {
        val variants = com.example.ui.theme.TeleflowThemeVariant.entries
        assertEquals(6, variants.size)
        assertEquals(
            com.example.ui.theme.TeleflowThemeVariant.DARK_MIDNIGHT,
            com.example.ui.theme.TeleflowThemeVariant.fromCode("liquid_dark")
        )
        assertEquals(
            com.example.ui.theme.TeleflowThemeVariant.TELEFLOW_OBSIDIAN,
            com.example.ui.theme.TeleflowThemeVariant.fromCode("obsidian_violet")
        )
        assertEquals(
            com.example.ui.theme.TeleflowThemeVariant.DARK_AURORA,
            com.example.ui.theme.TeleflowThemeVariant.fromCode("cyber_cyan")
        )
        assertTrue(com.example.ui.theme.TeleflowThemeVariant.LIGHT_PEARL.isLight)
        assertTrue(com.example.ui.theme.TeleflowThemeVariant.LIGHT_CRYSTAL.isLight)
        assertTrue(com.example.ui.theme.TeleflowThemeVariant.TELEFLOW_RADIANCE.isLight)
        assertFalse(com.example.ui.theme.TeleflowThemeVariant.DARK_MIDNIGHT.isLight)
        assertFalse(com.example.ui.theme.TeleflowThemeVariant.DARK_AURORA.isLight)
        assertFalse(com.example.ui.theme.TeleflowThemeVariant.TELEFLOW_OBSIDIAN.isLight)
    }

    @Test
    fun formatTimestampSupports24hAnd12hModes() {
        val ts = 1_700_050_000_000L
        val formatted24 = ScheduleCalculator.formatTimestamp(ts, AppLanguage.EN, useIso = true, use24HourTime = true)
        val formatted12 = ScheduleCalculator.formatTimestamp(ts, AppLanguage.EN, useIso = true, use24HourTime = false)
        assertFalse(formatted24.contains("AM") || formatted24.contains("PM"))
        assertTrue(formatted12.contains("AM") || formatted12.contains("PM"))
    }

    @Test
    fun timeRangeValidatorRejectsOutOfRangeValues() {
        assertTrue(com.example.ui.components.TimeRangeValidator.isAcceptableHourInput("00"))
        assertTrue(com.example.ui.components.TimeRangeValidator.isAcceptableHourInput("23"))
        assertFalse(com.example.ui.components.TimeRangeValidator.isAcceptableHourInput("24"))
        assertFalse(com.example.ui.components.TimeRangeValidator.isAcceptableHourInput("99"))

        assertTrue(com.example.ui.components.TimeRangeValidator.isAcceptableMinuteOrSecondInput("00"))
        assertTrue(com.example.ui.components.TimeRangeValidator.isAcceptableMinuteOrSecondInput("59"))
        assertFalse(com.example.ui.components.TimeRangeValidator.isAcceptableMinuteOrSecondInput("60"))
        assertFalse(com.example.ui.components.TimeRangeValidator.isAcceptableMinuteOrSecondInput("75"))

        assertTrue(com.example.ui.components.TimeRangeValidator.isCompleteValidTime("14", "30", requireSecond = false))
        assertFalse(com.example.ui.components.TimeRangeValidator.isCompleteValidTime("24", "00", requireSecond = false))
        assertFalse(com.example.ui.components.TimeRangeValidator.isCompleteValidTime("14", "60", requireSecond = false))
        assertFalse(com.example.ui.components.TimeRangeValidator.isCompleteValidTime("14", "30", "65", requireSecond = true))
        assertTrue(com.example.ui.components.TimeRangeValidator.isCompleteValidTime("00", "01", "05", requireSecond = true))
    }

    @Test
    fun calendarSchedulesForceZeroSecondsEvenIfLegacyTaskHadSeconds() {
        val now = 1_700_000_000_000L
        val dailyWithSeconds = AutomationTaskEntity(
            accountSlot = 1,
            name = "Daily Zero Sec",
            taskCategory = TaskCategory.SCHEDULED_MESSAGE.name,
            targetPeerIdsJson = "[123]",
            targetPeerNamesJson = "[\"Test\"]",
            scheduleType = ScheduleType.DAILY.name,
            timeHour = 18,
            timeMinute = 15,
            timeSecond = 42
        )
        val nextDaily = ScheduleCalculator.computeNextRunAtMs(dailyWithSeconds, now)
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = nextDaily }
        assertEquals(0, cal.get(java.util.Calendar.SECOND))

        val oneTimeWithSeconds = dailyWithSeconds.copy(
            scheduleType = ScheduleType.ONE_TIME.name,
            scheduledTimestampMs = now + 123_456L // non-zero seconds/millis
        )
        val nextOneTime = ScheduleCalculator.computeNextRunAtMs(oneTimeWithSeconds, now)
        val oneCal = java.util.Calendar.getInstance().apply { timeInMillis = nextOneTime }
        assertEquals(0, oneCal.get(java.util.Calendar.SECOND))
    }

    @Test
    fun backupCodecRoundTripPreservesAccountsPeersTasksAndPrefsAcrossReinstall() {
        val now = 1_700_000_000_000L
        val accounts = listOf(
            AccountEntity(
                slotId = 1,
                telegramUserId = 987654321L,
                displayName = "Ali Reza",
                username = "alireza",
                maskedPhone = "+989 •••• 6789",
                encryptedApiId = "oldkey:12345678",
                encryptedApiHash = "oldkey:0123456789abcdef0123456789abcdef",
                encryptedPhoneE164 = "oldkey:+989123456789",
                contactsCount = 42,
                groupsCount = 7,
                channelsCount = 3,
                lastSyncedAt = now - 5_000L,
                createdAt = now - 100_000L
            )
        )
        val peers = listOf(
            CachedPeerEntity(
                compositeId = "1:555001",
                accountSlot = 1,
                chatId = 555001L,
                peerType = PeerType.GROUP.name,
                title = "Developers Chat"
            )
        )
        val tasks = listOf(
            // Expired one-time task -> should restore as COMPLETED + disabled
            AutomationTaskEntity(
                id = 1L,
                accountSlot = 1,
                name = "Expired Ping",
                taskCategory = TaskCategory.SCHEDULED_MESSAGE.name,
                targetPeerIdsJson = "[555001]",
                targetPeerNamesJson = "[\"Developers Chat\"]",
                messageText = "Old ping",
                scheduleType = ScheduleType.ONE_TIME.name,
                scheduledTimestampMs = now - 60_000L,
                nextRunAtMs = now - 60_000L,
                status = TaskStatus.RUNNING.name,
                isEnabled = true
            ),
            // Future recurring daily task stuck in RUNNING -> should reset RUNNING & recompute nextRunAtMs
            AutomationTaskEntity(
                id = 2L,
                accountSlot = 1,
                name = "Daily Digest",
                taskCategory = TaskCategory.SCHEDULED_MESSAGE.name,
                targetPeerIdsJson = "[555001]",
                targetPeerNamesJson = "[\"Developers Chat\"]",
                messageText = "Good morning!",
                scheduleType = ScheduleType.DAILY.name,
                timeHour = 9,
                timeMinute = 30,
                weekdaysCsv = "1,3,5",
                nextRunAtMs = now - 10_000L,
                status = TaskStatus.RUNNING.name,
                isEnabled = true
            ),
            // Inline automation rule -> preserves mode, timeout & keyword cleanly
            AutomationTaskEntity(
                id = 3L,
                accountSlot = 1,
                name = "Cat Reply Clicker",
                taskCategory = TaskCategory.INLINE_KEYBOARD.name,
                targetPeerIdsJson = "[555001]",
                targetPeerNamesJson = "[\"Developers Chat\"]",
                inlineKeyword = "پیشی",
                inlineMatchMode = InlineMatchMode.EXACT.name,
                buttonAutomationMode = ButtonAutomationMode.MATCH_REPLY_MESSAGE.name,
                timeoutSeconds = 25,
                maxClicks = 3,
                clicksExecuted = 1,
                status = TaskStatus.RUNNING.name,
                isEnabled = true
            )
        )
        val prefs = AppPreferences(
            language = AppLanguage.FA,
            themeVariant = TeleflowThemeVariant.DARK_AURORA,
            use24HourTime = false,
            activeAccountSlot = 1
        )

        val payload = TeleflowBackupCodec.buildPayload(
            accounts = accounts,
            peers = peers,
            tasks = tasks,
            prefs = prefs,
            nowMs = now,
            decryptFn = { it.removePrefix("oldkey:") }
        )
        val rawJson = TeleflowBackupCodec.encode(payload)
        val decoded = requireNotNull(TeleflowBackupCodec.decodeOrNull(rawJson))
        // Legacy backups from versions with alwaysOnDisplayEnabled must still decode safely
        val legacyJsonWithAod = rawJson.replace("\"activeAccountSlot\": 1", "\"activeAccountSlot\": 1, \"alwaysOnDisplayEnabled\": true")
        assertNotNull(TeleflowBackupCodec.decodeOrNull(legacyJsonWithAod))
        assertNull(TeleflowBackupCodec.decodeOrNull("{bad json"))

        // Verify shrinking payload (e.g. after deleting tasks) still produces clean decodable JSON
        val shrunkPayload = TeleflowBackupCodec.buildPayload(
            accounts = accounts,
            peers = emptyList(),
            tasks = emptyList(),
            prefs = prefs,
            nowMs = now + 1000L,
            decryptFn = { it.removePrefix("oldkey:") }
        )
        val shrunkJson = TeleflowBackupCodec.encode(shrunkPayload)
        assertTrue(shrunkJson.length < rawJson.length)
        val shrunkDecoded = TeleflowBackupCodec.decodeOrNull(shrunkJson)
        assertNotNull(shrunkDecoded)
        assertEquals(0, shrunkDecoded!!.tasks.size)

        val restoredAccounts = TeleflowBackupCodec.materializeAccounts(
            payload = decoded,
            hasLocalSessionDir = { false },
            encryptFn = { "newkey:$it" }
        )
        assertEquals(1, restoredAccounts.size)
        val restoredAcc = restoredAccounts.first()
        assertEquals(AccountConnectionStatus.AUTH_REQUIRED.name, restoredAcc.connectionStatus)
        assertEquals("newkey:12345678", restoredAcc.encryptedApiId)
        assertEquals("newkey:+989123456789", restoredAcc.encryptedPhoneE164)
        assertEquals("Ali Reza", restoredAcc.displayName)

        val restoredTasks = TeleflowBackupCodec.materializeTasks(decoded, nowMs = now)
        assertEquals(3, restoredTasks.size)
        val t1 = restoredTasks.first { it.id == 1L }
        assertEquals(TaskStatus.COMPLETED.name, t1.status)
        assertFalse(t1.isEnabled)

        val t2 = restoredTasks.first { it.id == 2L }
        assertTrue(t2.isEnabled)
        assertTrue(t2.nextRunAtMs > now)
        assertTrue(t2.status != TaskStatus.RUNNING.name)

        val t3 = restoredTasks.first { it.id == 3L }
        assertEquals(ButtonAutomationMode.MATCH_REPLY_MESSAGE.name, t3.buttonAutomationMode)
        assertEquals(25, t3.timeoutSeconds)
        assertEquals(TaskStatus.ACTIVE.name, t3.status)

        val restoredPeers = TeleflowBackupCodec.materializePeers(decoded)
        assertEquals(1, restoredPeers.size)
        assertEquals("Developers Chat", restoredPeers.first().title)

        // Prompt gating verification
        val info = DetectedBackupInfo(decoded)
        assertTrue(TeleflowBackupCodec.shouldShowFirstScreenRestorePrompt(0, info, promptHandled = false))
        assertFalse(TeleflowBackupCodec.shouldShowFirstScreenRestorePrompt(1, info, promptHandled = false))
        assertFalse(TeleflowBackupCodec.shouldShowFirstScreenRestorePrompt(0, info, promptHandled = true))
        assertFalse(TeleflowBackupCodec.shouldShowFirstScreenRestorePrompt(0, null, promptHandled = false))
    }

    @Test
    fun inlineMatchNormalizesArabicPersianVariantsAndZwnj() {
        assertTrue(matchesInlineKeyword("دریافت پيشي", "پیشی", InlineMatchMode.CONTAINS.name))
        assertTrue(matchesInlineKeyword("تأييد نهايي", "تأیید نهایی", InlineMatchMode.CONTAINS.name))
        assertTrue(matchesInlineKeyword("تأكید كلي", "تأکید کلی", InlineMatchMode.EXACT.name))
        assertTrue(matchesInlineKeyword("می\u200Cخواهم بگیرم", "می خواهم", InlineMatchMode.STARTS_WITH.name))
        assertTrue(matchesInlineKeyword("سلام\u064E عَلَیکُم", "سلام علیکم", InlineMatchMode.EXACT.name))
    }

    @Test
    fun allLanguagesFormatStringsExecuteWithoutException() {
        AppLanguage.entries.forEach { lang ->
            val s = com.example.i18n.stringsFor(lang)
            val locale = java.util.Locale.forLanguageTag(lang.code)
            assertTrue(String.format(locale, s.selectedCountFormat, 3).isNotBlank())
            assertTrue(String.format(locale, s.codeDigitsDetectedFormat, 5).isNotBlank())
            assertTrue(String.format(locale, s.resendAvailableInFormat, 1, 30).isNotBlank())
            assertTrue(String.format(locale, s.statusFloodWaitFormat, 15).isNotBlank())
            assertTrue(String.format(locale, s.membersFormat, "120").isNotBlank())
            assertTrue(String.format(locale, s.subscribersFormat, "500").isNotBlank())
            assertTrue(String.format(locale, s.peerIdFormat, 123456L).isNotBlank())
            assertTrue(String.format(locale, s.dayOfMonthFormat, 15).isNotBlank())
            assertTrue(String.format(locale, s.nextExecutionFormat, "12:00").isNotBlank())
            assertTrue(String.format(locale, s.timeRemainingFormat, "5m").isNotBlank())
            assertTrue(String.format(locale, s.deviceTimezoneFormat, "UTC").isNotBlank())
            assertTrue(String.format(locale, s.targetRecipientsFormat, 2).isNotBlank())
            assertTrue(String.format(locale, s.taskCreatedAtFormat, "2026-01-01").isNotBlank())
            assertTrue(String.format(locale, s.taskLastRunFormat, "12:00").isNotBlank())
            assertTrue(String.format(locale, s.taskSuccessCountFormat, 4).isNotBlank())
            assertTrue(String.format(locale, s.scheduledVsActualFormat, "12:00", "12:00", 50L).isNotBlank())
            assertTrue(String.format(locale, s.ruleTargetGroupsFormat, 2).isNotBlank())
            assertTrue(String.format(locale, s.clicksUsedFormat, 1, 5).isNotBlank())
            assertTrue(String.format(locale, s.scheduledRulesCountFormat, 2).isNotBlank())
            assertTrue(String.format(locale, s.inlineRulesCountFormat, 3).isNotBlank())
            assertTrue(String.format(locale, s.accountActiveTasksFormat, 2).isNotBlank())
            assertTrue(String.format(locale, s.cloudBackendLastSyncFormat, "12:00", "OK").isNotBlank())
            assertTrue(String.format(locale, s.notifServiceRunningBodyFormat, 1, 2, "Running").isNotBlank())
            assertTrue(String.format(locale, s.restoreBackupSummaryFormat, 2, 4, "12:00").isNotBlank())
            assertTrue(String.format(locale, s.backupRestoredSuccessFormat, 2, 4).isNotBlank())
            assertTrue(String.format(locale, s.backupLastSavedFormat, "12:00").isNotBlank())
            assertEquals(7, s.weekdayShortNames.size)
        }
    }
}
