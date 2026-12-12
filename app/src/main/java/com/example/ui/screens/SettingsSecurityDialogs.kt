package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.security.AppLockType
import com.example.ui.components.GlassSecondaryButton
import com.example.ui.components.GlassTextField
import com.example.ui.components.PatternLockGrid
import com.example.ui.components.StandardDialogActionRow
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.LocalTeleflowColors

@Composable
internal fun ConfigureAppLockDialog(
    currentLockType: AppLockType,
    initialTargetType: AppLockType,
    onVerifyCurrentSecret: (String) -> Boolean,
    onSaveNewLock: (AppLockType, String) -> Unit,
    onDismiss: () -> Unit
) {
    val strings = LocalAppStrings.current
    val colors = LocalTeleflowColors.current
    val requiresOldVerification = currentLockType != AppLockType.NONE

    // Step 0 = verify current lock (only when changing existing lock)
    // Step 1 = enter new secret
    // Step 2 = confirm new secret
    var step by remember { mutableIntStateOf(if (requiresOldVerification) 0 else 1) }
    var targetType by remember {
        mutableStateOf(
            if (initialTargetType == AppLockType.NONE) AppLockType.PIN else initialTargetType
        )
    }

    var currentInput by remember { mutableStateOf("") }
    var currentPattern by remember { mutableStateOf<List<Int>>(emptyList()) }

    var newInput by remember { mutableStateOf("") }
    var newPattern by remember { mutableStateOf<List<Int>>(emptyList()) }

    var confirmInput by remember { mutableStateOf("") }
    var confirmPattern by remember { mutableStateOf<List<Int>>(emptyList()) }

    var showPwd by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val dialogTitle = when (step) {
        0 -> strings.changeLockButton
        1 -> strings.newSecretLabel
        else -> strings.confirmSecretLabel
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.glassCardElevated,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textSecondary,
        title = { Text(dialogTitle) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (step) {
                    0 -> {
                        Text(
                            text = strings.currentSecretLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary
                        )
                        when (currentLockType) {
                            AppLockType.PATTERN -> {
                                PatternLockGrid(
                                    selectedNodes = currentPattern,
                                    onNodesChanged = {
                                        currentPattern = it
                                        errorMsg = null
                                    },
                                    onPatternFinished = { patternStr ->
                                        if (currentPattern.size >= 4) {
                                            if (onVerifyCurrentSecret(patternStr)) {
                                                step = 1
                                                errorMsg = null
                                            } else {
                                                errorMsg = strings.wrongCurrentSecretError
                                            }
                                        }
                                    },
                                    isError = errorMsg != null
                                )
                            }
                            AppLockType.PASSWORD -> {
                                GlassTextField(
                                    value = currentInput,
                                    onValueChange = {
                                        currentInput = it
                                        errorMsg = null
                                    },
                                    label = strings.enterPasswordLabel,
                                    isError = errorMsg != null,
                                    visualTransformation = if (showPwd) VisualTransformation.None else PasswordVisualTransformation(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                    trailingIcon = {
                                        IconButton(onClick = { showPwd = !showPwd }) {
                                            Icon(
                                                imageVector = if (showPwd) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                                contentDescription = null
                                            )
                                        }
                                    },
                                    modifier = Modifier.testTag("verify_current_secret_input")
                                )
                            }
                            else -> {
                                GlassTextField(
                                    value = currentInput,
                                    onValueChange = { next ->
                                        if (next.length <= 12 && next.all(Char::isDigit)) {
                                            currentInput = next
                                            errorMsg = null
                                        }
                                    },
                                    label = strings.enterPinLabel,
                                    isError = errorMsg != null,
                                    visualTransformation = PasswordVisualTransformation(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                                    modifier = Modifier.testTag("verify_current_secret_input")
                                )
                            }
                        }
                    }

                    1 -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                AppLockType.PIN to strings.lockMethodPin,
                                AppLockType.PATTERN to strings.lockMethodPattern,
                                AppLockType.PASSWORD to strings.lockMethodPassword
                            ).forEach { (method, label) ->
                                FilterChip(
                                    selected = targetType == method,
                                    onClick = {
                                        targetType = method
                                        newInput = ""
                                        confirmInput = ""
                                        newPattern = emptyList()
                                        confirmPattern = emptyList()
                                        errorMsg = null
                                    },
                                    label = { Text(label) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = colors.neonPrimary.copy(alpha = 0.24f),
                                        selectedLabelColor = colors.textPrimary
                                    ),
                                    modifier = Modifier.testTag("lock_method_chip_${method.code}")
                                )
                            }
                        }

                        when (targetType) {
                            AppLockType.PATTERN -> {
                                Text(
                                    text = strings.drawPatternPrompt,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary
                                )
                                PatternLockGrid(
                                    selectedNodes = newPattern,
                                    onNodesChanged = {
                                        newPattern = it
                                        errorMsg = null
                                    },
                                    onPatternFinished = {
                                        if (newPattern.size >= 4) {
                                            newInput = newPattern.joinToString("-")
                                            step = 2
                                            errorMsg = null
                                        } else {
                                            errorMsg = strings.patternMinNodesError
                                        }
                                    },
                                    isError = errorMsg != null
                                )
                                if (newPattern.isNotEmpty()) {
                                    GlassSecondaryButton(
                                        text = strings.resetPatternButton,
                                        onClick = { newPattern = emptyList(); newInput = "" }
                                    )
                                }
                            }
                            AppLockType.PASSWORD -> {
                                GlassTextField(
                                    value = newInput,
                                    onValueChange = {
                                        newInput = it
                                        errorMsg = null
                                    },
                                    label = strings.newSecretLabel,
                                    isError = errorMsg != null,
                                    visualTransformation = if (showPwd) VisualTransformation.None else PasswordVisualTransformation(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                    trailingIcon = {
                                        IconButton(onClick = { showPwd = !showPwd }) {
                                            Icon(
                                                imageVector = if (showPwd) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                                contentDescription = null
                                            )
                                        }
                                    },
                                    modifier = Modifier.testTag("new_lock_secret_input")
                                )
                            }
                            else -> {
                                GlassTextField(
                                    value = newInput,
                                    onValueChange = { next ->
                                        if (next.length <= 12 && next.all(Char::isDigit)) {
                                            newInput = next
                                            errorMsg = null
                                        }
                                    },
                                    label = strings.newSecretLabel,
                                    isError = errorMsg != null,
                                    visualTransformation = PasswordVisualTransformation(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                                    modifier = Modifier.testTag("new_lock_secret_input")
                                )
                            }
                        }
                    }

                    else -> {
                        when (targetType) {
                            AppLockType.PATTERN -> {
                                Text(
                                    text = strings.confirmSecretLabel,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary
                                )
                                PatternLockGrid(
                                    selectedNodes = confirmPattern,
                                    onNodesChanged = {
                                        confirmPattern = it
                                        errorMsg = null
                                    },
                                    onPatternFinished = { confirmStr ->
                                        if (confirmPattern.size < 4) {
                                            errorMsg = strings.patternMinNodesError
                                        } else if (confirmStr != newInput) {
                                            errorMsg = strings.secretsMismatchError
                                        } else {
                                            onSaveNewLock(AppLockType.PATTERN, confirmStr)
                                        }
                                    },
                                    isError = errorMsg != null
                                )
                                if (confirmPattern.isNotEmpty()) {
                                    GlassSecondaryButton(
                                        text = strings.resetPatternButton,
                                        onClick = { confirmPattern = emptyList() }
                                    )
                                }
                            }
                            AppLockType.PASSWORD -> {
                                GlassTextField(
                                    value = confirmInput,
                                    onValueChange = {
                                        confirmInput = it
                                        errorMsg = null
                                    },
                                    label = strings.confirmSecretLabel,
                                    isError = errorMsg != null,
                                    visualTransformation = if (showPwd) VisualTransformation.None else PasswordVisualTransformation(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                    modifier = Modifier.testTag("confirm_lock_secret_input")
                                )
                            }
                            else -> {
                                GlassTextField(
                                    value = confirmInput,
                                    onValueChange = { next ->
                                        if (next.length <= 12 && next.all(Char::isDigit)) {
                                            confirmInput = next
                                            errorMsg = null
                                        }
                                    },
                                    label = strings.confirmSecretLabel,
                                    isError = errorMsg != null,
                                    visualTransformation = PasswordVisualTransformation(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                                    modifier = Modifier.testTag("confirm_lock_secret_input")
                                )
                            }
                        }
                    }
                }

                val currentError = errorMsg
                if (currentError != null) {
                    Text(
                        text = currentError,
                        color = colors.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            StandardDialogActionRow(
                dismissText = strings.cancel,
                confirmText = if (step == 2) strings.save else strings.continueLabel,
                onDismiss = onDismiss,
                onConfirm = {
                    when (step) {
                        0 -> {
                            val candidate = if (currentLockType == AppLockType.PATTERN) {
                                currentPattern.joinToString("-")
                            } else {
                                currentInput
                            }
                            if (onVerifyCurrentSecret(candidate)) {
                                step = 1
                                errorMsg = null
                            } else {
                                errorMsg = strings.wrongCurrentSecretError
                            }
                        }
                        1 -> {
                            when (targetType) {
                                AppLockType.PIN -> {
                                    if (newInput.length < 4) {
                                        errorMsg = strings.pinTooShortError
                                    } else {
                                        step = 2
                                        errorMsg = null
                                    }
                                }
                                AppLockType.PASSWORD -> {
                                    if (newInput.length < 6) {
                                        errorMsg = strings.passwordMinLengthError
                                    } else {
                                        step = 2
                                        errorMsg = null
                                    }
                                }
                                AppLockType.PATTERN -> {
                                    if (newPattern.size < 4) {
                                        errorMsg = strings.patternMinNodesError
                                    } else {
                                        newInput = newPattern.joinToString("-")
                                        step = 2
                                        errorMsg = null
                                    }
                                }
                                AppLockType.NONE -> Unit
                            }
                        }
                        else -> {
                            val confirmValue = if (targetType == AppLockType.PATTERN) {
                                confirmPattern.joinToString("-")
                            } else {
                                confirmInput
                            }
                            if (confirmValue != newInput) {
                                errorMsg = strings.secretsMismatchError
                            } else {
                                onSaveNewLock(targetType, confirmValue)
                            }
                        }
                    }
                }
            )
        },
        dismissButton = null
    )
}

@Composable
internal fun VerifyAndDisableLockDialog(
    currentLockType: AppLockType,
    onVerifyCurrentSecret: (String) -> Boolean,
    onConfirmDisable: () -> Unit,
    onDismiss: () -> Unit
) {
    val strings = LocalAppStrings.current
    val colors = LocalTeleflowColors.current
    var input by remember { mutableStateOf("") }
    var pattern by remember { mutableStateOf<List<Int>>(emptyList()) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.glassCardElevated,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textSecondary,
        title = { Text(strings.verifyAndDisableTitle) },
        text = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (currentLockType) {
                    AppLockType.PATTERN -> {
                        PatternLockGrid(
                            selectedNodes = pattern,
                            onNodesChanged = { pattern = it; errorMsg = null },
                            onPatternFinished = { str ->
                                if (pattern.size >= 4) {
                                    if (onVerifyCurrentSecret(str)) {
                                        onConfirmDisable()
                                    } else {
                                        errorMsg = strings.wrongCurrentSecretError
                                    }
                                }
                            },
                            isError = errorMsg != null
                        )
                    }
                    AppLockType.PASSWORD -> {
                        GlassTextField(
                            value = input,
                            onValueChange = { input = it; errorMsg = null },
                            label = strings.enterPasswordLabel,
                            isError = errorMsg != null,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                        )
                    }
                    else -> {
                        GlassTextField(
                            value = input,
                            onValueChange = { next ->
                                if (next.length <= 12 && next.all(Char::isDigit)) {
                                    input = next
                                    errorMsg = null
                                }
                            },
                            label = strings.enterPinLabel,
                            isError = errorMsg != null,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
                        )
                    }
                }
                val currentError = errorMsg
                if (currentError != null) {
                    Text(currentError, color = colors.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            StandardDialogActionRow(
                dismissText = strings.cancel,
                confirmText = strings.disableLockButton,
                onDismiss = onDismiss,
                onConfirm = {
                    val secret = if (currentLockType == AppLockType.PATTERN) {
                        pattern.joinToString("-")
                    } else {
                        input
                    }
                    if (onVerifyCurrentSecret(secret)) {
                        onConfirmDisable()
                    } else {
                        errorMsg = strings.wrongCurrentSecretError
                    }
                },
                confirmIsDestructive = true
            )
        },
        dismissButton = null
    )
}
