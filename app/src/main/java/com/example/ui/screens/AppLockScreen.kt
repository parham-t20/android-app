package com.example.ui.screens

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.example.i18n.AppLanguage
import com.example.security.AppLockType
import com.example.ui.components.GlassCard
import com.example.ui.components.GlassSecondaryButton
import com.example.ui.components.GlassTextField
import com.example.ui.components.LanguagePickerButton
import com.example.ui.components.LiquidGlassBackground
import com.example.ui.components.NeonPrimaryButton
import com.example.ui.components.PatternLockGrid
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.LocalTeleflowColors

@Composable
fun AppLockScreen(
    lockType: AppLockType = AppLockType.PIN,
    biometricEnabled: Boolean,
    onVerifySecret: (String) -> Boolean,
    onBiometricSuccess: () -> Unit,
    onSelectLanguage: (AppLanguage) -> Unit
) {
    val strings = LocalAppStrings.current
    val colors = LocalTeleflowColors.current
    val context = LocalContext.current
    var secretInput by remember(lockType) { mutableStateOf("") }
    var patternNodes by remember(lockType) { mutableStateOf<List<Int>>(emptyList()) }
    var passwordVisible by remember { mutableStateOf(false) }
    var showError by remember(lockType) { mutableStateOf(false) }

    fun launchBiometricPrompt() {
        val activity = context as? FragmentActivity ?: return
        val manager = BiometricManager.from(activity)
        val canAuth = manager.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK
        )
        if (canAuth != BiometricManager.BIOMETRIC_SUCCESS) return
        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    onBiometricSuccess()
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(strings.unlockTitle)
            .setSubtitle(strings.unlockSubtitle)
            .setNegativeButtonText(strings.cancel)
            .build()
        prompt.authenticate(info)
    }

    LaunchedEffect(biometricEnabled) {
        if (biometricEnabled) {
            launchBiometricPrompt()
        }
    }

    LiquidGlassBackground {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(20.dp)
        ) {
            LanguagePickerButton(
                onSelectLanguage = onSelectLanguage,
                modifier = Modifier.align(Alignment.TopEnd)
            )

            GlassCard(
                elevated = true,
                accentBorder = true,
                modifier = Modifier
                    .align(Alignment.Center)
                    .widthIn(max = 460.dp)
                    .fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = strings.unlockTitle,
                        tint = colors.neonPrimary,
                        modifier = Modifier.size(44.dp)
                    )
                    Text(
                        text = strings.unlockTitle,
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.textPrimary,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = strings.unlockSubtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                        textAlign = TextAlign.Center
                    )

                    when (lockType) {
                        AppLockType.PATTERN -> {
                            Text(
                                text = strings.drawPatternPrompt,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (showError) colors.error else colors.textSecondary,
                                textAlign = TextAlign.Center
                            )
                            PatternLockGrid(
                                selectedNodes = patternNodes,
                                onNodesChanged = { nodes ->
                                    patternNodes = nodes
                                    showError = false
                                },
                                onPatternFinished = { patternStr ->
                                    if (patternNodes.size >= 4) {
                                        if (!onVerifySecret(patternStr)) {
                                            showError = true
                                        }
                                    } else {
                                        showError = true
                                    }
                                },
                                isError = showError,
                                contentDescriptionLabel = strings.drawPatternPrompt
                            )
                            if (showError) {
                                Text(
                                    text = strings.wrongPatternError,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.error
                                )
                            }
                            if (patternNodes.isNotEmpty()) {
                                GlassSecondaryButton(
                                    text = strings.resetPatternButton,
                                    onClick = {
                                        patternNodes = emptyList()
                                        showError = false
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }

                        AppLockType.PASSWORD -> {
                            GlassTextField(
                                value = secretInput,
                                onValueChange = { next ->
                                    secretInput = next
                                    showError = false
                                },
                                label = strings.enterPasswordLabel,
                                isError = showError,
                                visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                trailingIcon = {
                                    IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                        Icon(
                                            imageVector = if (passwordVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                            contentDescription = null,
                                            tint = colors.textSecondary
                                        )
                                    }
                                },
                                modifier = Modifier.testTag("app_lock_password_input")
                            )
                            if (showError) {
                                Text(
                                    text = strings.wrongPasswordError,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.error
                                )
                            }
                            NeonPrimaryButton(
                                text = strings.confirm,
                                enabled = secretInput.isNotEmpty(),
                                onClick = {
                                    if (!onVerifySecret(secretInput)) {
                                        showError = true
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("app_lock_confirm_button")
                            )
                        }

                        AppLockType.PIN, AppLockType.NONE -> {
                            GlassTextField(
                                value = secretInput,
                                onValueChange = { next ->
                                    if (next.length <= 12 && next.all { it.isDigit() }) {
                                        secretInput = next
                                        showError = false
                                    }
                                },
                                label = strings.enterPinLabel,
                                isError = showError,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                                modifier = Modifier.testTag("app_lock_pin_input")
                            )
                            if (showError) {
                                Text(
                                    text = strings.wrongPinError,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.error
                                )
                            }
                            NeonPrimaryButton(
                                text = strings.confirm,
                                enabled = secretInput.length >= 4,
                                onClick = {
                                    if (!onVerifySecret(secretInput)) {
                                        showError = true
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("app_lock_confirm_button")
                            )
                        }
                    }

                    if (biometricEnabled) {
                        GlassSecondaryButton(
                            text = strings.unlockWithBiometric,
                            onClick = { launchBiometricPrompt() },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Fingerprint,
                                    contentDescription = null,
                                    tint = colors.neonPrimary
                                )
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("biometric_unlock_button")
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                }
            }
        }
    }
}
