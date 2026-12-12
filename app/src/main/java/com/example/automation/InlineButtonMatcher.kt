package com.example.automation

import com.example.data.db.ButtonAutomationMode
import com.example.data.db.InlineMatchMode
import com.example.telegram.IncomingInlineMessageEvent
import com.example.telegram.InlineButtonInfo
import com.example.telegram.matchesInlineKeyword

sealed class ButtonMatchEvaluation {
    data class Matched(
        val buttons: List<InlineButtonInfo>,
        val usedFallback: Boolean = false
    ) : ButtonMatchEvaluation()

    data class NonMatch(val detailLog: String? = null) : ButtonMatchEvaluation()

    data class ButtonNotFound(val reason: String) : ButtonMatchEvaluation()
}

object InlineButtonMatcher {

    fun requiresKeyword(mode: ButtonAutomationMode): Boolean {
        return mode != ButtonAutomationMode.CLICK_LAST_BUTTON
    }

    fun evaluate(
        modeRaw: String,
        primaryKeyword: String,
        fallbackKeyword: String,
        matchModeRaw: String,
        caseSensitive: Boolean,
        event: IncomingInlineMessageEvent,
        shouldEvaluateReplyDiagnostics: () -> Boolean = { true }
    ): ButtonMatchEvaluation {
        val mode = runCatching { ButtonAutomationMode.valueOf(modeRaw) }
            .getOrDefault(ButtonAutomationMode.MATCH_ANY_BUTTON)
        val primary = primaryKeyword.trim()
        val fallback = fallbackKeyword.trim()
        val safeMatchMode = runCatching { InlineMatchMode.valueOf(matchModeRaw).name }
            .getOrDefault(InlineMatchMode.CONTAINS.name)

        return when (mode) {
            ButtonAutomationMode.MATCH_ANY_BUTTON -> {
                if (primary.isEmpty() || event.buttons.isEmpty()) {
                    ButtonMatchEvaluation.NonMatch()
                } else {
                    val matched = event.buttons.filter {
                        matchesInlineKeyword(it.text, primary, safeMatchMode, caseSensitive)
                    }
                    if (matched.isNotEmpty()) {
                        ButtonMatchEvaluation.Matched(matched)
                    } else {
                        ButtonMatchEvaluation.NonMatch()
                    }
                }
            }

            ButtonAutomationMode.MATCH_REPLY_MESSAGE -> {
                if (primary.isEmpty()) return ButtonMatchEvaluation.NonMatch()
                if (!shouldEvaluateReplyDiagnostics()) return ButtonMatchEvaluation.NonMatch()
                when {
                    event.replyHeaderMissingOrIncomplete -> ButtonMatchEvaluation.NonMatch(
                        "${event.chatTitle} • Msg #${event.messageId} reply header missing or unsupported"
                    )
                    event.replyToMessageId <= 0L -> ButtonMatchEvaluation.NonMatch()
                    event.replyToChatId != 0L && event.replyToChatId != event.chatId -> ButtonMatchEvaluation.NonMatch(
                        "${event.chatTitle} • Cross-chat Peer ID mismatch (${event.replyToChatId} != ${event.chatId})"
                    )
                    event.isReferenceDeleted -> ButtonMatchEvaluation.NonMatch(
                        "${event.chatTitle} • Referenced own message #${event.replyToMessageId} was deleted"
                    )
                    !event.isReplyToLatestOwnMessage -> ButtonMatchEvaluation.NonMatch(
                        "${event.chatTitle} • Reply #${event.messageId} targets #${event.replyToMessageId}, latest own ref is #${event.referenceOwnMessageId}"
                    )
                    else -> {
                        val textMatches = matchesInlineKeyword(event.messageText, primary, safeMatchMode, caseSensitive)
                        val matchingButtons = event.buttons.filter {
                            matchesInlineKeyword(it.text, primary, safeMatchMode, caseSensitive)
                        }
                        when {
                            !textMatches && matchingButtons.isEmpty() -> ButtonMatchEvaluation.NonMatch(
                                "${event.chatTitle} • Reply #${event.messageId} phrase did not match \"$primary\""
                            )
                            event.buttons.isEmpty() -> ButtonMatchEvaluation.ButtonNotFound(
                                "Reply matched phrase, but no inline button was attached"
                            )
                            else -> ButtonMatchEvaluation.Matched(
                                buttons = listOf(matchingButtons.firstOrNull() ?: event.buttons.first())
                            )
                        }
                    }
                }
            }

            ButtonAutomationMode.FALLBACK_BUTTON -> {
                if (event.buttons.isEmpty() || (primary.isEmpty() && fallback.isEmpty())) {
                    ButtonMatchEvaluation.NonMatch()
                } else {
                    val primaryMatches = if (primary.isNotEmpty()) {
                        event.buttons.filter {
                            matchesInlineKeyword(it.text, primary, safeMatchMode, caseSensitive)
                        }
                    } else {
                        emptyList()
                    }
                    if (primaryMatches.isNotEmpty()) {
                        ButtonMatchEvaluation.Matched(primaryMatches, usedFallback = false)
                    } else if (fallback.isNotEmpty()) {
                        val fallbackMatches = event.buttons.filter {
                            matchesInlineKeyword(it.text, fallback, safeMatchMode, caseSensitive)
                        }
                        if (fallbackMatches.isNotEmpty()) {
                            ButtonMatchEvaluation.Matched(fallbackMatches, usedFallback = true)
                        } else {
                            ButtonMatchEvaluation.ButtonNotFound(
                                "Neither primary \"$primary\" nor fallback \"$fallback\" matched on Msg #${event.messageId}"
                            )
                        }
                    } else {
                        ButtonMatchEvaluation.ButtonNotFound(
                            "Primary \"$primary\" not found and no fallback configured on Msg #${event.messageId}"
                        )
                    }
                }
            }

            ButtonAutomationMode.CLICK_LAST_BUTTON -> {
                val lastBtn = event.buttons.lastOrNull()
                if (lastBtn == null) {
                    ButtonMatchEvaluation.NonMatch()
                } else {
                    ButtonMatchEvaluation.Matched(listOf(lastBtn))
                }
            }
        }
    }
}
