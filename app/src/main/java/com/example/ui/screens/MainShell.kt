package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Contacts
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.data.db.AutomationTaskEntity
import com.example.data.db.AutomationWorkflowEntity
import com.example.data.db.PendingInlineConfirmationEntity
import com.example.i18n.AppLanguage
import com.example.ui.components.LanguagePickerButton
import com.example.ui.components.LiquidGlassBackground
import com.example.ui.components.StatusPill
import com.example.ui.components.TeleflowLogo
import com.example.ui.navigation.BottomTab
import com.example.ui.theme.LocalAppStrings
import com.example.ui.theme.LocalTeleflowColors
import com.example.ui.theme.LocalTeleflowMotion
import com.example.viewmodel.TeleflowMainState

@Composable
fun MainShell(
    state: TeleflowMainState,
    currentTimeMs: Long,
    isSyncingPeers: Boolean,
    taskSavedSignal: Int = 0,
    onSelectLanguage: (AppLanguage) -> Unit,
    onSwitchAccount: () -> Unit,
    onSelectSlot: (Int) -> Unit,
    onAddAccount: (Int) -> Unit,
    onReconnectAccount: (Int) -> Unit = {},
    onSyncPeers: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenTaskComposer: (List<Long>) -> Unit,
    onOpenButtonAutomation: (List<Long>) -> Unit,
    onEditTask: (AutomationTaskEntity) -> Unit,
    onToggleTask: (AutomationTaskEntity, Boolean) -> Unit,
    onDeleteTask: (AutomationTaskEntity) -> Unit,
    onEmergencyStopAll: () -> Unit,
    onApprovePending: (PendingInlineConfirmationEntity) -> Unit,
    onRejectPending: (PendingInlineConfirmationEntity) -> Unit,
    onOpenVisualAutomation: (List<Long>) -> Unit = {},
    onEditWorkflow: (AutomationWorkflowEntity) -> Unit = {},
    onDuplicateWorkflow: (AutomationWorkflowEntity) -> Unit = {},
    onToggleWorkflowEnabled: (AutomationWorkflowEntity, Boolean) -> Unit = { _, _ -> },
    onStopWorkflow: (AutomationWorkflowEntity) -> Unit = {},
    onDeleteWorkflow: (AutomationWorkflowEntity) -> Unit = {}
) {
    val strings = LocalAppStrings.current
    val colors = LocalTeleflowColors.current
    val motion = LocalTeleflowMotion.current
    var currentTab by rememberSaveable(
        stateSaver = Saver<BottomTab, String>(
            save = { it.name },
            restore = { runCatching { BottomTab.valueOf(it) }.getOrDefault(BottomTab.HOME) }
        )
    ) { mutableStateOf(BottomTab.HOME) }

    // Android 13+ notification permission request
    val notifLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { }
    )
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val tabs = listOf(
        Triple(BottomTab.HOME, strings.tabHome, Icons.Filled.Home to Icons.Outlined.Home),
        Triple(BottomTab.CONTACTS, strings.tabContacts, Icons.Filled.Contacts to Icons.Outlined.Contacts),
        Triple(BottomTab.TASKS, strings.tabTasks, Icons.Filled.Checklist to Icons.Outlined.Checklist)
    )

    LiquidGlassBackground {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useNavigationRail = maxWidth >= 700.dp

            val topHeader: @Composable () -> Unit = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TeleflowLogo(compact = true)
                        Spacer(Modifier.width(10.dp))
                        val (connText, connColor) = resolveConnectionStatus(state.activeAccount, strings, colors)
                        StatusPill(text = connText, color = connColor)
                    }

                    // Strictly 2 minimal Liquid Glass icons: 1. Globe (Language) 2. Gear (Settings) to its right
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            LanguagePickerButton(onSelectLanguage = onSelectLanguage)

                            Surface(
                                onClick = onOpenSettings,
                                shape = RoundedCornerShape(14.dp),
                                color = colors.glassCardElevated.copy(alpha = 0.78f),
                                border = BorderStroke(1.dp, colors.neonPrimary.copy(alpha = 0.35f)),
                                modifier = Modifier
                                    .size(44.dp)
                                    .minimumInteractiveComponentSize()
                                    .testTag("top_settings_button")
                            ) {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                    Icon(
                                        imageVector = Icons.Rounded.Settings,
                                        contentDescription = strings.tabSettings,
                                        tint = colors.neonPrimary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            val bodyContent: @Composable (Modifier) -> Unit = { contentMod ->
                AnimatedContent(
                    targetState = currentTab,
                    transitionSpec = {
                        (slideInVertically(tween(motion.screenMs, easing = FastOutSlowInEasing)) { it / 22 } +
                            fadeIn(tween(motion.screenMs)))
                            .togetherWith(
                                slideOutVertically(tween(motion.screenExitMs, easing = FastOutSlowInEasing)) { -it / 26 } +
                                    fadeOut(tween(motion.screenExitMs))
                            )
                    },
                    label = "bottom_tab_transition",
                    modifier = contentMod
                ) { tab ->
                    when (tab) {
                        BottomTab.HOME -> HomeScreen(
                            state = state,
                            onSwitchAccount = onSwitchAccount,
                            onSelectSlot = onSelectSlot,
                            onAddAccount = onAddAccount,
                            onReconnectAccount = onReconnectAccount,
                            onEmergencyStopAll = onEmergencyStopAll
                        )
                        BottomTab.CONTACTS -> ContactsScreen(
                            state = state,
                            isSyncing = isSyncingPeers,
                            taskSavedSignal = taskSavedSignal,
                            onSyncPeers = onSyncPeers,
                            onContinueWithMessage = onOpenTaskComposer,
                            onContinueWithButtonAutomation = onOpenButtonAutomation,
                            onApprovePending = onApprovePending,
                            onRejectPending = onRejectPending,
                            onEditRule = onEditTask,
                            onToggleRule = onToggleTask,
                            onDeleteRule = onDeleteTask,
                            onContinueWithAutomation = onOpenVisualAutomation
                        )
                        BottomTab.TASKS -> TasksScreen(
                            state = state,
                            currentTimeMs = currentTimeMs,
                            onToggleTask = onToggleTask,
                            onEditTask = onEditTask,
                            onDeleteTask = onDeleteTask,
                            onEditWorkflow = onEditWorkflow,
                            onDuplicateWorkflow = onDuplicateWorkflow,
                            onToggleWorkflowEnabled = onToggleWorkflowEnabled,
                            onStopWorkflow = onStopWorkflow,
                            onDeleteWorkflow = onDeleteWorkflow
                        )
                    }
                }
            }

            if (useNavigationRail) {
                Row(modifier = Modifier.fillMaxSize()) {
                    NavigationRail(
                        containerColor = colors.glassCard.copy(alpha = if (colors.isLight) 0.94f else 0.85f),
                        modifier = Modifier
                            .fillMaxHeight()
                            .border(1.dp, colors.glassBorder)
                    ) {
                        Spacer(Modifier.weight(0.2f))
                        tabs.forEach { (tab, label, icons) ->
                            val selected = currentTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) icons.first else icons.second,
                                        contentDescription = label
                                    )
                                },
                                label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = colors.neonPrimary,
                                    selectedTextColor = colors.neonPrimary,
                                    indicatorColor = colors.neonPrimary.copy(alpha = 0.18f),
                                    unselectedIconColor = colors.textSecondary,
                                    unselectedTextColor = colors.textSecondary
                                ),
                                modifier = Modifier.testTag("nav_tab_${tab.name.lowercase()}")
                            )
                        }
                        Spacer(Modifier.weight(1f))
                    }
                    Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        topHeader()
                        bodyContent(Modifier.weight(1f).fillMaxWidth())
                    }
                }
            } else {
                Scaffold(
                    containerColor = Color.Transparent,
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    topBar = topHeader,
                    bottomBar = {
                        NavigationBar(
                            containerColor = colors.glassCardElevated.copy(alpha = if (colors.isLight) 0.96f else 0.90f),
                            modifier = Modifier
                                .windowInsetsPadding(WindowInsets.navigationBars)
                                .padding(horizontal = 16.dp, vertical = 6.dp)
                                .clip(RoundedCornerShape(24.dp))
                                .border(1.dp, colors.glassBorder, RoundedCornerShape(24.dp))
                        ) {
                            tabs.forEach { (tab, label, icons) ->
                                val selected = currentTab == tab
                                val iconScale by animateFloatAsState(
                                    targetValue = if (motion.enabled && selected) 1.16f else 1f,
                                    animationSpec = tween(durationMillis = motion.microMs, easing = FastOutSlowInEasing),
                                    label = "nav_icon_scale_${tab.name}"
                                )
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { currentTab = tab },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) icons.first else icons.second,
                                            contentDescription = label,
                                            modifier = Modifier.scale(iconScale)
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = colors.neonPrimary,
                                        selectedTextColor = colors.neonPrimary,
                                        indicatorColor = colors.neonPrimary.copy(alpha = 0.18f),
                                        unselectedIconColor = colors.textSecondary,
                                        unselectedTextColor = colors.textSecondary
                                    ),
                                    modifier = Modifier.testTag("nav_tab_${tab.name.lowercase()}")
                                )
                            }
                        }
                    }
                ) { innerPadding ->
                    bodyContent(
                        Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                    )
                }
            }
        }
    }
}
