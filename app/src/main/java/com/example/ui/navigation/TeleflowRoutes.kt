package com.example.ui.navigation

import kotlinx.serialization.Serializable

enum class BottomTab {
    HOME,
    CONTACTS,
    TASKS
}

sealed interface TeleflowDestination {
    @Serializable
    data object MainTabs : TeleflowDestination

    @Serializable
    data object Settings : TeleflowDestination

    @Serializable
    data class TaskComposer(
        val targetPeerIdsCsv: String,
        val editingTaskId: Long = -1L
    ) : TeleflowDestination

    @Serializable
    data class InlineRuleEditor(
        val targetGroupIdsCsv: String = "",
        val editingRuleId: Long = -1L
    ) : TeleflowDestination

    @Serializable
    data class VisualAutomationBuilder(
        val accountSlot: Int,
        val targetGroupChatId: Long,
        val editingWorkflowId: Long = -1L
    ) : TeleflowDestination
}
