package com.example

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.cloud.CloudBackendClient
import com.example.data.db.AccountEntity
import com.example.data.db.CachedPeerEntity
import com.example.data.db.PeerType
import com.example.i18n.AppLanguage
import com.example.telegram.OtpChallengeInfo
import com.example.telegram.OtpDeliveryType
import com.example.telegram.SessionAuthState
import com.example.ui.components.LanguagePickerButton
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.ContactsScreen
import com.example.ui.screens.MainShell
import com.example.ui.theme.TeleflowTheme
import com.example.ui.theme.TeleflowThemeVariant
import com.example.viewmodel.TeleflowMainState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("TELEFLOW", appName)
    }

    @Test
    fun `cloud backend validates https url and encrypts payload`() {
        val client = CloudBackendClient()
        assertEquals("https://relay.teleflow.app", client.validateServerUrl("https://relay.teleflow.app/"))
        assertThrows(IllegalArgumentException::class.java) {
            client.validateServerUrl("http://insecure.example.com")
        }
        val envelope = client.encryptVaultEnvelope("{\"tasks\":[]}", "super-secret-token-123")
        assertEquals("AES-256-GCM-PBKDF2", envelope.algorithm)
        assertTrue(envelope.ciphertextBase64.isNotBlank())
        assertNotEquals("{\"tasks\":[]}", envelope.ciphertextBase64)
    }

    @Test
    fun `language picker renders globe icon only without text or flag`() {
        composeRule.setContent {
            TeleflowTheme(
                language = AppLanguage.EN,
                themeVariant = TeleflowThemeVariant.DARK_MIDNIGHT
            ) {
                LanguagePickerButton(onSelectLanguage = {})
            }
        }
        composeRule.onNodeWithTag("language_picker_button").assertIsDisplayed()
        composeRule.onNodeWithText("EN").assertDoesNotExist()
    }

    @Test
    fun `authScreen places country selector left of phone in LTR and mirrors in RTL`() {
        composeRule.setContent {
            TeleflowTheme(
                language = AppLanguage.EN,
                themeVariant = TeleflowThemeVariant.DARK_MIDNIGHT
            ) {
                AuthScreen(
                    slotId = 1,
                    authState = null,
                    canClose = false,
                    onClose = {},
                    onCancelPending = {},
                    onSelectLanguage = {},
                    onConnectAccount = { _, _, _ -> },
                    onSubmitOtp = { Result.success(Unit) },
                    onResendOtp = { Result.success(Unit) },
                    onSubmitTwoFactorPassword = { Result.success(Unit) }
                )
            }
        }
        val countryBoundsLtr = composeRule.onNodeWithTag("country_selector_button").performScrollTo().getBoundsInRoot()
        val phoneBoundsLtr = composeRule.onNodeWithTag("phone_number_input").performScrollTo().getBoundsInRoot()
        assertTrue(
            "In LTR, country selector (${countryBoundsLtr.left}) must be to the left of phone input (${phoneBoundsLtr.left})",
            countryBoundsLtr.left < phoneBoundsLtr.left
        )
    }

    @Test
    fun `authScreen rtl puts country selector right of phone input`() {
        composeRule.setContent {
            TeleflowTheme(
                language = AppLanguage.FA,
                themeVariant = TeleflowThemeVariant.DARK_MIDNIGHT
            ) {
                AuthScreen(
                    slotId = 1,
                    authState = null,
                    canClose = false,
                    onClose = {},
                    onCancelPending = {},
                    onSelectLanguage = {},
                    onConnectAccount = { _, _, _ -> },
                    onSubmitOtp = { Result.success(Unit) },
                    onResendOtp = { Result.success(Unit) },
                    onSubmitTwoFactorPassword = { Result.success(Unit) }
                )
            }
        }
        val countryBoundsRtl = composeRule.onNodeWithTag("country_selector_button").performScrollTo().getBoundsInRoot()
        val phoneBoundsRtl = composeRule.onNodeWithTag("phone_number_input").performScrollTo().getBoundsInRoot()
        assertTrue(
            "In RTL, country selector (${countryBoundsRtl.left}) must be to the right of phone input (${phoneBoundsRtl.left})",
            countryBoundsRtl.left > phoneBoundsRtl.left
        )
    }

    @Test
    fun `mainShell renders 3 bottom tabs and top globe plus settings icons`() {
        var settingsOpened = false
        val state = TeleflowMainState(
            accounts = listOf(AccountEntity(slotId = 1, telegramUserId = 100L, displayName = "Test")),
            activeSlot = 1
        )
        composeRule.setContent {
            TeleflowTheme(
                language = AppLanguage.EN,
                themeVariant = TeleflowThemeVariant.DARK_MIDNIGHT
            ) {
                MainShell(
                    state = state,
                    currentTimeMs = 1_700_000_000_000L,
                    isSyncingPeers = false,
                    onSelectLanguage = {},
                    onSwitchAccount = {},
                    onSelectSlot = {},
                    onAddAccount = {},
                    onSyncPeers = {},
                    onOpenSettings = { settingsOpened = true },
                    onOpenTaskComposer = {},
                    onOpenButtonAutomation = {},
                    onEditTask = {},
                    onToggleTask = { _, _ -> },
                    onDeleteTask = {},
                    onEmergencyStopAll = {},
                    onApprovePending = {},
                    onRejectPending = {}
                )
            }
        }
        composeRule.onNodeWithTag("nav_tab_home").assertIsDisplayed()
        composeRule.onNodeWithTag("nav_tab_contacts").assertIsDisplayed()
        composeRule.onNodeWithTag("nav_tab_tasks").assertIsDisplayed()
        composeRule.onNodeWithTag("nav_tab_automation").assertDoesNotExist()
        composeRule.onNodeWithTag("nav_tab_settings").assertDoesNotExist()

        val globeBounds = composeRule.onNodeWithTag("language_picker_button").getBoundsInRoot()
        val gearBounds = composeRule.onNodeWithTag("top_settings_button").getBoundsInRoot()
        assertTrue(
            "Globe (${globeBounds.left}) must sit immediately to the left of Settings gear (${gearBounds.left})",
            globeBounds.left < gearBounds.left
        )

        composeRule.onNodeWithTag("top_settings_button").performClick()
        assertTrue(settingsOpened)
    }

    @Test
    fun `contactsScreen shows two independent buttons when group selected`() {
        var messageTargets = emptyList<Long>()
        var buttonGroupTargets = emptyList<Long>()
        val groupPeer = CachedPeerEntity(
            compositeId = "1:555",
            accountSlot = 1,
            chatId = 555L,
            peerType = PeerType.GROUP.name,
            title = "Dev Group",
            memberCount = 42
        )
        val state = TeleflowMainState(
            accounts = listOf(AccountEntity(slotId = 1, telegramUserId = 100L, displayName = "User")),
            activeSlot = 1,
            activeAccount = AccountEntity(slotId = 1, telegramUserId = 100L, displayName = "User"),
            activeAccountPeers = listOf(groupPeer)
        )
        composeRule.setContent {
            TeleflowTheme(
                language = AppLanguage.EN,
                themeVariant = TeleflowThemeVariant.DARK_MIDNIGHT
            ) {
                ContactsScreen(
                    state = state,
                    isSyncing = false,
                    onSyncPeers = {},
                    onContinueWithMessage = { messageTargets = it },
                    onContinueWithButtonAutomation = { buttonGroupTargets = it },
                    onApprovePending = {},
                    onRejectPending = {},
                    onEditRule = {},
                    onToggleRule = { _, _ -> },
                    onDeleteRule = {}
                )
            }
        }

        composeRule.onNodeWithTag("peer_card_555").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("continue_with_message_button").assertIsDisplayed()
        composeRule.onNodeWithTag("continue_with_button_automation_button").assertIsDisplayed()

        composeRule.onNodeWithTag("continue_with_button_automation_button").performClick()
        assertEquals(listOf(555L), buttonGroupTargets)

        composeRule.onNodeWithTag("continue_with_message_button").performClick()
        assertEquals(listOf(555L), messageTargets)
    }

    @Test
    fun `authScreen transitions to 5-digit otp verification screen and submits code`() {
        var authState by mutableStateOf<SessionAuthState?>(null)
        var submittedPhone = ""
        var submittedOtp = ""
        var cancelledPending = false

        composeRule.setContent {
            TeleflowTheme(
                language = AppLanguage.EN,
                themeVariant = TeleflowThemeVariant.DARK_MIDNIGHT
            ) {
                AuthScreen(
                    slotId = 1,
                    authState = authState,
                    canClose = false,
                    onClose = {},
                    onCancelPending = { cancelledPending = true },
                    onSelectLanguage = {},
                    onConnectAccount = { _, _, phone ->
                        submittedPhone = phone
                        authState = SessionAuthState.Initializing
                    },
                    onSubmitOtp = { code ->
                        submittedOtp = code
                        Result.success(Unit)
                    },
                    onResendOtp = { Result.success(Unit) },
                    onSubmitTwoFactorPassword = { Result.success(Unit) }
                )
            }
        }

        composeRule.onNodeWithText("US (+1)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("api_id_input").performScrollTo().performTextInput("123456")
        composeRule.onNodeWithTag("api_hash_input").performScrollTo().performTextInput("0123456789abcdef0123456789abcdef")
        composeRule.onNodeWithTag("phone_number_input").performScrollTo().performTextInput("2025550199")
        composeRule.onNodeWithTag("connect_account_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals("+12025550199", submittedPhone)

        authState = SessionAuthState.WaitingCode(
            OtpChallengeInfo(
                codeLength = 5,
                deliveryType = OtpDeliveryType.TELEGRAM_MESSAGE,
                resendTimeoutSeconds = 60
            )
        )
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("otp_code_input").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("verify_otp_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("otp_code_input").performScrollTo().performTextInput("54321")
        composeRule.waitForIdle()

        assertEquals("54321", submittedOtp)

        composeRule.onNodeWithTag("change_phone_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(cancelledPending)
        composeRule.onNodeWithTag("api_id_input").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `authScreen country picker selects Iran with Lion and Sun flag and submits +98`() {
        var submittedPhone = ""
        composeRule.setContent {
            TeleflowTheme(
                language = AppLanguage.EN,
                themeVariant = TeleflowThemeVariant.DARK_MIDNIGHT
            ) {
                AuthScreen(
                    slotId = 1,
                    authState = null,
                    canClose = false,
                    onClose = {},
                    onCancelPending = {},
                    onSelectLanguage = {},
                    onConnectAccount = { _, _, phone ->
                        submittedPhone = phone
                    },
                    onSubmitOtp = { Result.success(Unit) },
                    onResendOtp = { Result.success(Unit) },
                    onSubmitTwoFactorPassword = { Result.success(Unit) }
                )
            }
        }

        // Open country picker sheet and select Iran
        composeRule.onNodeWithTag("country_selector_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("country_search_input").performTextInput("Iran")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("iran_lion_sun_flag", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("country_row_IR").performClick()
        composeRule.waitForIdle()

        // Selected badge must render the custom Lion and Sun Canvas flag and +98 label
        composeRule.onNodeWithTag("iran_lion_sun_flag", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("IR (+98)").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("api_id_input").performScrollTo().performTextInput("123456")
        composeRule.onNodeWithTag("api_hash_input").performScrollTo().performTextInput("0123456789abcdef0123456789abcdef")
        composeRule.onNodeWithTag("phone_number_input").performScrollTo().performTextInput("09123456789")
        composeRule.onNodeWithTag("connect_account_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals("+989123456789", submittedPhone)
    }
}
