package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MarkEmailRead
import androidx.compose.material.icons.rounded.Numbers
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.backup.DetectedBackupInfo
import com.example.i18n.AppLanguage
import com.example.i18n.CountryCatalog
import com.example.i18n.CountryInfo
import com.example.scheduler.ScheduleCalculator
import com.example.telegram.OtpChallengeInfo
import com.example.telegram.OtpDeliveryType
import com.example.telegram.SessionAuthState
import com.example.telegram.StoredLoginCredentials
import com.example.ui.components.CountryFlagBadge
import com.example.ui.components.GlassCard
import com.example.ui.components.GlassSecondaryButton
import com.example.ui.components.GlassTextField
import com.example.ui.components.KineticProgressBar
import com.example.ui.components.KineticWaveformBars
import com.example.ui.components.LanguagePickerButton
import com.example.ui.components.LiquidGlassBackground
import com.example.ui.components.NeonPrimaryButton
import com.example.ui.components.StatusPill
import com.example.ui.components.TeleflowLogo
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalAnimationsEnabled
import com.example.ui.theme.LocalAppLanguage
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.LocalTeleflowColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class AuthScreenStage(val stepIndex: Int) {
    CREDENTIALS(0),
    OTP(1),
    TWO_FACTOR(2)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuthScreen(
    slotId: Int,
    authState: SessionAuthState?,
    canClose: Boolean,
    detectedBackup: DetectedBackupInfo? = null,
    backupFeedback: String? = null,
    prefillCredentials: StoredLoginCredentials? = null,
    onRefreshDetectedBackup: () -> Unit = {},
    onConfirmRestore: (DetectedBackupInfo) -> Unit = {},
    onClose: () -> Unit,
    onCancelPending: () -> Unit,
    onSelectLanguage: (AppLanguage) -> Unit,
    onConnectAccount: (apiId: Int, apiHash: String, phoneE164: String) -> Unit,
    onSubmitOtp: suspend (String) -> Result<Unit>,
    onResendOtp: suspend () -> Result<Unit>,
    onSubmitTwoFactorPassword: suspend (String) -> Result<Unit>
) {
    val strings = LocalAppStrings.current
    val colors = LocalTeleflowColors.current
    val language = LocalAppLanguage.current
    val scope = rememberCoroutineScope()

    var apiIdText by remember { mutableStateOf("") }
    var apiHashText by remember { mutableStateOf("") }
    var showApiHash by remember { mutableStateOf(false) }
    var phoneNational by remember { mutableStateOf("") }
    var submittedPhoneE164 by remember { mutableStateOf("") }

    val sortedCountries = remember(language) { CountryCatalog.sortedFor(language) }
    var selectedCountry by remember {
        mutableStateOf(
            sortedCountries.firstOrNull { it.iso == "US" } ?: sortedCountries.first()
        )
    }
    var showCountrySheet by remember { mutableStateOf(false) }
    var formError by remember { mutableStateOf<String?>(null) }
    var isSubmitting by remember { mutableStateOf(false) }
    var isRestoringBackup by remember { mutableStateOf(false) }
    var currentStage by remember { mutableStateOf(AuthScreenStage.CREDENTIALS) }

    LaunchedEffect(canClose) {
        if (!canClose) {
            onRefreshDetectedBackup()
        }
    }

    LaunchedEffect(detectedBackup, backupFeedback) {
        if (detectedBackup == null || !backupFeedback.isNullOrBlank()) {
            isRestoringBackup = false
        }
    }

    LaunchedEffect(prefillCredentials) {
        val creds = prefillCredentials ?: return@LaunchedEffect
        apiIdText = creds.apiId.toString()
        apiHashText = creds.apiHash
        val e164 = creds.phoneE164.trim()
        val matchedCountry = sortedCountries
            .sortedByDescending { it.dialCode.length }
            .firstOrNull { e164.startsWith(it.dialCode) }
        if (matchedCountry != null) {
            selectedCountry = matchedCountry
            phoneNational = e164.removePrefix(matchedCountry.dialCode).filter { it.isDigit() }
        } else {
            phoneNational = e164.filter { it.isDigit() }
        }
        submittedPhoneE164 = e164
    }

    val goBackToCredentials: () -> Unit = {
        onCancelPending()
        isSubmitting = false
        formError = null
        currentStage = AuthScreenStage.CREDENTIALS
    }

    LaunchedEffect(authState) {
        when (authState) {
            is SessionAuthState.WaitingCode -> {
                isSubmitting = false
                formError = null
                currentStage = AuthScreenStage.OTP
            }
            is SessionAuthState.WaitingPassword -> {
                isSubmitting = false
                formError = null
                currentStage = AuthScreenStage.TWO_FACTOR
            }
            is SessionAuthState.Ready -> {
                isSubmitting = false
                formError = null
            }
            is SessionAuthState.Error -> {
                isSubmitting = false
                formError = authState.message
            }
            else -> Unit
        }
    }

    BackHandler(enabled = currentStage != AuthScreenStage.CREDENTIALS || canClose) {
        if (currentStage != AuthScreenStage.CREDENTIALS) {
            goBackToCredentials()
        } else if (canClose) {
            onClose()
        }
    }

    LiquidGlassBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top Header with Back (on OTP/2FA sub-screens or when adding Account 02) & Top-Right Language Picker
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (currentStage != AuthScreenStage.CREDENTIALS || canClose) {
                        IconButton(
                            onClick = {
                                if (currentStage != AuthScreenStage.CREDENTIALS) {
                                    goBackToCredentials()
                                } else {
                                    onClose()
                                }
                            },
                            modifier = Modifier.testTag("auth_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = strings.back,
                                tint = colors.textPrimary
                            )
                        }
                    }
                    TeleflowLogo(compact = true)
                }
                LanguagePickerButton(onSelectLanguage = onSelectLanguage)
            }

            Spacer(Modifier.height(14.dp))

            // Animated 3-stage kinetic progress rail
            Column(
                modifier = Modifier
                    .widthIn(max = 500.dp)
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                KineticProgressBar(
                    progress = (currentStage.stepIndex + 1) / 3f,
                    primaryColor = colors.neonPrimary,
                    secondaryColor = colors.neonSecondary,
                    height = 5.dp
                )
            }

            Box(
                modifier = Modifier
                    .widthIn(max = 500.dp)
                    .fillMaxWidth()
            ) {
                AnimatedContent(
                    targetState = currentStage,
                    transitionSpec = {
                        val forward = targetState.stepIndex >= initialState.stepIndex
                        if (forward) {
                            (slideInHorizontally(tween(300)) { it / 2 } + fadeIn(tween(280)))
                                .togetherWith(slideOutHorizontally(tween(240)) { -it / 3 } + fadeOut(tween(200)))
                        } else {
                            (slideInHorizontally(tween(300)) { -it / 2 } + fadeIn(tween(280)))
                                .togetherWith(slideOutHorizontally(tween(240)) { it / 3 } + fadeOut(tween(200)))
                        }
                    },
                    label = "auth_stage_transition"
                ) { stage ->
                    when (stage) {
                        AuthScreenStage.OTP -> {
                            val challenge = (authState as? SessionAuthState.WaitingCode)?.challenge
                                ?: OtpChallengeInfo(5, OtpDeliveryType.TELEGRAM_MESSAGE, 60)
                            OtpVerificationCard(
                                targetPhoneE164 = submittedPhoneE164,
                                challenge = challenge,
                                onSubmitCode = { code ->
                                    scope.launch {
                                        isSubmitting = true
                                        formError = null
                                        val res = onSubmitOtp(code)
                                        res.onFailure {
                                            isSubmitting = false
                                            formError = it.message ?: strings.invalidCodeError
                                        }
                                    }
                                },
                                onResendCode = {
                                    scope.launch {
                                        formError = null
                                        onResendOtp().onFailure {
                                            formError = it.message
                                        }
                                    }
                                },
                                onChangeNumber = goBackToCredentials,
                                isSubmitting = isSubmitting,
                                errorMessage = formError
                            )
                        }

                        AuthScreenStage.TWO_FACTOR -> {
                            val hint = (authState as? SessionAuthState.WaitingPassword)?.hint ?: ""
                            TwoFactorPasswordCard(
                                passwordHint = hint,
                                isSubmitting = isSubmitting,
                                errorMessage = formError,
                                onSubmitPassword = { pwd ->
                                    scope.launch {
                                        isSubmitting = true
                                        formError = null
                                        val res = onSubmitTwoFactorPassword(pwd)
                                        res.onFailure {
                                            isSubmitting = false
                                            formError = it.message ?: strings.invalidPasswordError
                                        }
                                    }
                                },
                                onGoBack = goBackToCredentials
                            )
                        }

                        AuthScreenStage.CREDENTIALS -> {
                            GlassCard(
                                elevated = true,
                                accentBorder = true,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = strings.authTitle,
                                                style = MaterialTheme.typography.headlineMedium,
                                                color = colors.textPrimary
                                            )
                                            Spacer(Modifier.height(4.dp))
                                            Text(
                                                text = strings.authSubtitle,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.textSecondary
                                            )
                                        }
                                        StatusPill(
                                            text = if (slotId == 1) strings.accountSlot1 else strings.accountSlot2,
                                            color = colors.neonPrimary
                                        )
                                    }

                                    // API ID (Numeric Only)
                                    GlassTextField(
                                        value = apiIdText,
                                        onValueChange = { input ->
                                            apiIdText = input.filter { it.isDigit() }.take(12)
                                            formError = null
                                        },
                                        label = strings.apiIdLabel,
                                        placeholder = strings.apiIdHint,
                                        leadingIcon = {
                                            Icon(Icons.Rounded.Numbers, null, tint = colors.neonPrimary)
                                        },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        modifier = Modifier.testTag("api_id_input")
                                    )

                                    // API HASH (Password-masked with Eye Toggle)
                                    GlassTextField(
                                        value = apiHashText,
                                        onValueChange = { input ->
                                            apiHashText = input.trim()
                                            formError = null
                                        },
                                        label = strings.apiHashLabel,
                                        placeholder = strings.apiHashHint,
                                        leadingIcon = {
                                            Icon(Icons.Rounded.Key, null, tint = colors.neonSecondary)
                                        },
                                        trailingIcon = {
                                            IconButton(
                                                onClick = { showApiHash = !showApiHash },
                                                modifier = Modifier.testTag("toggle_api_hash_visibility")
                                            ) {
                                                Icon(
                                                    imageVector = if (showApiHash) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                                    contentDescription = if (showApiHash) strings.hideApiHash else strings.showApiHash,
                                                    tint = colors.textSecondary
                                                )
                                            }
                                        },
                                        visualTransformation = if (showApiHash) VisualTransformation.None else PasswordVisualTransformation(),
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                        modifier = Modifier.testTag("api_hash_input")
                                    )

                                    // Country Code + Phone Number (LTR: Country Left / Phone Right; RTL: naturally mirrored)
                                    Text(
                                        text = strings.phoneNumberLabel,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.textSecondary
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Surface(
                                            onClick = { showCountrySheet = true },
                                            shape = RoundedCornerShape(16.dp),
                                            color = colors.glassCardElevated.copy(alpha = 0.78f),
                                            border = BorderStroke(1.dp, colors.neonPrimary.copy(alpha = 0.45f)),
                                            modifier = Modifier
                                                .height(56.dp)
                                                .padding(top = 6.dp)
                                                .testTag("country_selector_button")
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 12.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                CountryFlagBadge(
                                                    country = selectedCountry,
                                                    width = 28.dp,
                                                    height = 20.dp,
                                                    emojiFontSize = 20.sp
                                                )
                                                Spacer(Modifier.width(7.dp))
                                                Text(
                                                    text = selectedCountry.dialCode,
                                                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFamily),
                                                    color = colors.textPrimary
                                                )
                                                Icon(
                                                    imageVector = Icons.Rounded.ExpandMore,
                                                    contentDescription = strings.selectCountryTitle,
                                                    tint = colors.neonPrimary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }

                                        Box(modifier = Modifier.weight(1f)) {
                                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                                GlassTextField(
                                                    value = phoneNational,
                                                    onValueChange = { input ->
                                                        phoneNational = input.filter { it.isDigit() || it == ' ' }.take(16)
                                                        formError = null
                                                    },
                                                    label = "${selectedCountry.iso} (${selectedCountry.dialCode})",
                                                    placeholder = strings.phoneNumberHint,
                                                    leadingIcon = {
                                                        Icon(Icons.Rounded.Phone, null, tint = colors.neonPrimary)
                                                    },
                                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                                                    modifier = Modifier.testTag("phone_number_input")
                                                )
                                            }
                                        }
                                    }

                                    // Helper Banner
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(colors.neonPrimary.copy(alpha = 0.10f))
                                            .border(1.dp, colors.neonPrimary.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
                                            .padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Shield,
                                            contentDescription = null,
                                            tint = colors.neonPrimary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = strings.apiCredsHelper,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.textSecondary
                                        )
                                    }

                                    val currentFormError = formError
                                    AnimatedVisibility(
                                        visible = currentFormError != null,
                                        enter = expandVertically(tween(220)) + fadeIn(tween(220)),
                                        exit = shrinkVertically(tween(180)) + fadeOut(tween(160))
                                    ) {
                                        Text(
                                            text = currentFormError.orEmpty(),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.error
                                        )
                                    }

                                    val connectingNow = isSubmitting || authState is SessionAuthState.Initializing
                                    AnimatedVisibility(
                                        visible = connectingNow,
                                        enter = expandVertically(tween(240)) + fadeIn(tween(220)),
                                        exit = shrinkVertically(tween(180)) + fadeOut(tween(160))
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            StatusPill(
                                                text = strings.connectingToTelegram,
                                                color = colors.neonPrimary,
                                                pulsing = true
                                            )
                                            KineticWaveformBars(color = colors.neonPrimary, active = true)
                                        }
                                    }

                                    NeonPrimaryButton(
                                        text = strings.connectAccountButton,
                                        isLoading = connectingNow,
                                        onClick = {
                                            val apiId = apiIdText.toIntOrNull()
                                            when {
                                                apiId == null || apiId <= 0 -> {
                                                    formError = strings.invalidApiIdError
                                                }
                                                apiHashText.length < 16 -> {
                                                    formError = strings.invalidApiHashError
                                                }
                                                !CountryCatalog.validatePhone(selectedCountry, phoneNational) -> {
                                                    formError = strings.invalidPhoneError
                                                }
                                                else -> {
                                                    formError = null
                                                    isSubmitting = true
                                                    val e164 = CountryCatalog.toE164(selectedCountry, phoneNational)
                                                    submittedPhoneE164 = e164
                                                    onConnectAccount(apiId, apiHashText, e164)
                                                }
                                            }
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("connect_account_button")
                                    )

                                    if (connectingNow) {
                                        GlassSecondaryButton(
                                            text = strings.cancel,
                                            onClick = goBackToCredentials,
                                            tint = colors.textSecondary,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }

                                    if (!canClose) {
                                        if (!backupFeedback.isNullOrBlank()) {
                                            Text(
                                                text = backupFeedback,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.neonPrimary,
                                                textAlign = TextAlign.Center,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }
                                        if (detectedBackup != null) {
                                            val formattedTime = remember(detectedBackup.exportedAtMs, language) {
                                                if (detectedBackup.exportedAtMs > 0L) {
                                                    ScheduleCalculator.formatTimestamp(
                                                        detectedBackup.exportedAtMs,
                                                        language,
                                                        useIso = detectedBackup.payload.preferences.useIsoDateFormat,
                                                        use24HourTime = detectedBackup.payload.preferences.use24HourTime
                                                    )
                                                } else {
                                                    "—"
                                                }
                                            }
                                            Column(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                NeonPrimaryButton(
                                                    text = strings.restoreAccountsButton,
                                                    isLoading = isRestoringBackup,
                                                    enabled = !isRestoringBackup,
                                                    onClick = {
                                                        isRestoringBackup = true
                                                        onConfirmRestore(detectedBackup)
                                                    },
                                                    leadingIcon = {
                                                        Icon(
                                                            imageVector = Icons.Rounded.Restore,
                                                            contentDescription = null
                                                        )
                                                    },
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .testTag("restore_accounts_button")
                                                )
                                                Text(
                                                    text = String.format(
                                                        strings.restoreBackupSummaryFormat,
                                                        detectedBackup.accountCount,
                                                        detectedBackup.taskCount,
                                                        formattedTime
                                                    ),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = colors.textSecondary,
                                                    textAlign = TextAlign.Center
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

        if (showCountrySheet) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            var searchQuery by remember { mutableStateOf("") }
            val filtered = remember(sortedCountries, searchQuery, language) {
                if (searchQuery.isBlank()) sortedCountries
                else sortedCountries.filter {
                    it.localizedName(language).contains(searchQuery, ignoreCase = true) ||
                        it.dialCode.contains(searchQuery) ||
                        it.iso.contains(searchQuery, ignoreCase = true)
                }
            }

            ModalBottomSheet(
                onDismissRequest = { showCountrySheet = false },
                sheetState = sheetState,
                containerColor = colors.glassCardElevated,
                contentColor = colors.textPrimary
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 24.dp)
                ) {
                    Text(
                        text = strings.selectCountryTitle,
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.textPrimary
                    )
                    Spacer(Modifier.height(10.dp))
                    GlassTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = strings.search,
                        placeholder = strings.searchCountryHint,
                        leadingIcon = { Icon(Icons.Rounded.Search, null, tint = colors.neonPrimary) },
                        modifier = Modifier.testTag("country_search_input")
                    )
                    Spacer(Modifier.height(12.dp))
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 380.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(filtered, key = { it.iso + it.dialCode }) { country ->
                            CountryRowItem(
                                country = country,
                                language = language,
                                selected = country.iso == selectedCountry.iso,
                                onClick = {
                                    selectedCountry = country
                                    showCountrySheet = false
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CountryRowItem(
    country: CountryInfo,
    language: AppLanguage,
    selected: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalTeleflowColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("country_row_${country.iso}")
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) colors.neonPrimary.copy(alpha = 0.18f) else colors.glassCard.copy(alpha = 0.5f))
            .border(
                1.dp,
                if (selected) colors.neonPrimary.copy(alpha = 0.6f) else Color.White.copy(alpha = 0.08f),
                RoundedCornerShape(14.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            CountryFlagBadge(
                country = country,
                width = 30.dp,
                height = 21.dp,
                emojiFontSize = 21.sp
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = country.localizedName(language),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = country.dialCode,
            style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFamily),
            color = colors.neonPrimary
        )
    }
}

@Composable
private fun OtpVerificationCard(
    targetPhoneE164: String,
    challenge: OtpChallengeInfo,
    isSubmitting: Boolean,
    errorMessage: String?,
    onSubmitCode: (String) -> Unit,
    onResendCode: () -> Unit,
    onChangeNumber: () -> Unit
) {
    val strings = LocalAppStrings.current
    val colors = LocalTeleflowColors.current
    val expectedLen = challenge.codeLength // 0 = variable (e.g. FlashCall)
    var code by remember(challenge) { mutableStateOf("") }
    var remainingSec by remember(challenge) { mutableIntStateOf(challenge.resendTimeoutSeconds.coerceAtLeast(30)) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    LaunchedEffect(challenge) {
        remainingSec = challenge.resendTimeoutSeconds.coerceAtLeast(30)
        while (remainingSec > 0) {
            delay(1000L)
            remainingSec--
        }
    }

    val deliverySubtitle = when (challenge.deliveryType) {
        OtpDeliveryType.TELEGRAM_MESSAGE -> strings.verifySubtitleTelegram
        OtpDeliveryType.SMS -> strings.verifySubtitleSms
        OtpDeliveryType.CALL -> strings.verifySubtitleCall
        OtpDeliveryType.FLASH_CALL -> strings.verifySubtitleFlashCall
        OtpDeliveryType.MISSED_CALL -> strings.verifySubtitleMissedCall
        OtpDeliveryType.FRAGMENT -> strings.verifySubtitleFragment
        OtpDeliveryType.UNKNOWN -> strings.verifySubtitleTelegram
    }

    GlassCard(elevated = true, accentBorder = true, modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(colors.neonPrimary.copy(alpha = 0.14f))
                    .border(1.dp, colors.neonPrimary.copy(alpha = 0.45f), RoundedCornerShape(18.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.MarkEmailRead,
                    contentDescription = null,
                    tint = colors.neonPrimary,
                    modifier = Modifier.size(30.dp)
                )
            }

            Text(
                text = strings.verifyTitle,
                style = MaterialTheme.typography.headlineMedium,
                color = colors.textPrimary,
                textAlign = TextAlign.Center
            )

            if (targetPhoneE164.isNotBlank()) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    StatusPill(
                        text = targetPhoneE164,
                        color = colors.neonPrimary
                    )
                }
            }

            Text(
                text = deliverySubtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
                textAlign = TextAlign.Center
            )

            if (expectedLen > 0) {
                StatusPill(
                    text = String.format(strings.codeDigitsDetectedFormat, expectedLen),
                    color = colors.neonSecondary
                )
            }

            if (expectedLen in 4..8) {
                // Separate glowing glass digit boxes driven by real TDLib codeLength
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    BasicTextField(
                        value = code,
                        onValueChange = { next ->
                            val clean = next.filter { it.isDigit() }.take(expectedLen)
                            code = clean
                            if (clean.length == expectedLen && !isSubmitting) {
                                onSubmitCode(clean)
                            }
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        cursorBrush = SolidColor(colors.neonPrimary),
                        decorationBox = {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { runCatching { focusRequester.requestFocus() } },
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
                            ) {
                                repeat(expectedLen) { idx ->
                                    val char = code.getOrNull(idx)?.toString() ?: ""
                                    val isFocused = idx == code.length
                                    val animationsEnabled = LocalAnimationsEnabled.current
                                    val boxScale by animateFloatAsState(
                                        targetValue = when {
                                            !animationsEnabled -> 1f
                                            isFocused -> 1.05f
                                            char.isNotEmpty() -> 1.02f
                                            else -> 1f
                                        },
                                        animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMedium),
                                        label = "otp_box_scale_$idx"
                                    )
                                    val focusPulse = if (isFocused && animationsEnabled) {
                                        val inf = rememberInfiniteTransition(label = "otp_pulse_$idx")
                                        val v by inf.animateFloat(
                                            initialValue = 0.55f,
                                            targetValue = 1f,
                                            animationSpec = infiniteRepeatable(
                                                animation = tween(700, easing = FastOutSlowInEasing),
                                                repeatMode = RepeatMode.Reverse
                                            ),
                                            label = "border_alpha"
                                        )
                                        v
                                    } else {
                                        1f
                                    }
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .scale(boxScale)
                                            .height(58.dp)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(colors.glassCardElevated.copy(alpha = 0.85f))
                                            .border(
                                                width = if (isFocused) 2.dp else 1.dp,
                                                color = when {
                                                    errorMessage != null -> colors.error
                                                    isFocused -> colors.neonPrimary.copy(alpha = focusPulse)
                                                    char.isNotEmpty() -> colors.neonSecondary.copy(alpha = 0.78f)
                                                    else -> Color.White.copy(alpha = 0.16f)
                                                },
                                                shape = RoundedCornerShape(14.dp)
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        AnimatedContent(
                                            targetState = char,
                                            transitionSpec = {
                                                (slideInVertically(tween(180)) { it / 2 } + fadeIn(tween(160)))
                                                    .togetherWith(slideOutVertically(tween(120)) { -it / 2 } + fadeOut(tween(120)))
                                            },
                                            label = "otp_digit_anim_$idx"
                                        ) { digit ->
                                            Text(
                                                text = digit,
                                                style = MaterialTheme.typography.headlineMedium.copy(
                                                    fontFamily = JetBrainsMonoFamily
                                                ),
                                                color = colors.textPrimary
                                            )
                                        }
                                    }
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester)
                            .testTag("otp_code_input")
                    )
                }
            } else {
                GlassTextField(
                    value = code,
                    onValueChange = { code = it.filter { ch -> ch.isDigit() }.take(12) },
                    label = strings.verifyTitle,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .focusRequester(focusRequester)
                        .testTag("otp_code_input")
                )
            }

            if (isSubmitting) {
                StatusPill(text = strings.verifyingCode, color = colors.neonPrimary, pulsing = true)
            }
            if (errorMessage != null) {
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error,
                    textAlign = TextAlign.Center
                )
            }

            val requiredDigits = if (expectedLen > 0) expectedLen else 1
            NeonPrimaryButton(
                text = strings.confirm,
                isLoading = isSubmitting,
                enabled = code.length >= requiredDigits && !isSubmitting,
                onClick = { onSubmitCode(code) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("verify_otp_button")
            )

            // Resend Timer & Button
            if (remainingSec > 0) {
                Text(
                    text = String.format(strings.resendAvailableInFormat, remainingSec / 60, remainingSec % 60),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                    color = colors.textSecondary
                )
            } else {
                GlassSecondaryButton(
                    text = strings.resendCode,
                    onClick = {
                        remainingSec = challenge.resendTimeoutSeconds.coerceAtLeast(30)
                        onResendCode()
                    },
                    leadingIcon = { Icon(Icons.Rounded.Refresh, null, tint = colors.neonPrimary) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("resend_code_button")
                )
            }

            GlassSecondaryButton(
                text = strings.wrongNumberGoBack,
                onClick = onChangeNumber,
                tint = colors.textSecondary,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("change_phone_button")
            )
        }
    }
}

@Composable
private fun TwoFactorPasswordCard(
    passwordHint: String,
    isSubmitting: Boolean,
    errorMessage: String?,
    onSubmitPassword: (String) -> Unit,
    onGoBack: () -> Unit
) {
    val strings = LocalAppStrings.current
    val colors = LocalTeleflowColors.current
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }

    GlassCard(elevated = true, accentBorder = true, modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Icons.Rounded.Lock,
                contentDescription = null,
                tint = colors.neonSecondary,
                modifier = Modifier.size(44.dp)
            )
            Text(
                text = strings.twoFactorTitle,
                style = MaterialTheme.typography.headlineMedium,
                color = colors.textPrimary,
                textAlign = TextAlign.Center
            )
            Text(
                text = strings.twoFactorSubtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
                textAlign = TextAlign.Center
            )
            if (passwordHint.isNotBlank()) {
                StatusPill(text = "${strings.twoFactorHintPrefix}$passwordHint", color = colors.neonPrimary)
            }
            GlassTextField(
                value = password,
                onValueChange = { password = it },
                label = strings.twoFactorPasswordLabel,
                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showPassword = !showPassword }) {
                        Icon(
                            imageVector = if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = null,
                            tint = colors.textSecondary
                        )
                    }
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.testTag("two_factor_password_input")
            )
            if (errorMessage != null) {
                Text(errorMessage, style = MaterialTheme.typography.bodySmall, color = colors.error)
            }
            NeonPrimaryButton(
                text = strings.verifyPasswordButton,
                enabled = password.isNotEmpty() && !isSubmitting,
                isLoading = isSubmitting,
                onClick = { onSubmitPassword(password) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("verify_two_factor_button")
            )
            GlassSecondaryButton(
                text = strings.wrongNumberGoBack,
                onClick = onGoBack,
                tint = colors.textSecondary,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
