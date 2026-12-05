package com.detoxos.notifications

import com.detoxos.model.NotificationOnlyAppRule
import com.detoxos.model.UrgentAlertType

object NotificationRuleMatcher {

    data class NotificationInput(
        val packageName: String,
        val channelId: String?,
        val channelName: String?,
        val category: String?,
        val template: String?,
        val hasFullScreenIntent: Boolean,
        val isForegroundService: Boolean,
        val title: String,
        val text: String,
        val bigText: String? = null,
        val subText: String? = null
    )

    sealed class MatchResult {
        data object NotMonitored : MatchResult()
        data class Suppress(
            val rule: NotificationOnlyAppRule,
            val reason: String
        ) : MatchResult()

        data class UrgentMatch(
            val rule: NotificationOnlyAppRule,
            val alertType: UrgentAlertType,
            val reason: String
        ) : MatchResult()
    }

    private val callSignalHintRegex = Regex(
        "call|voip|vc|ring|video|audio|meeting|通话|语音|视频|来电",
        RegexOption.IGNORE_CASE
    )

    fun evaluate(
        input: NotificationInput,
        rules: List<NotificationOnlyAppRule>
    ): MatchResult {
        val rule = rules.firstOrNull { it.packageName == input.packageName }
            ?: return MatchResult.NotMonitored

        // 1. Call notifications (highest priority, even if posted as foreground service)
        if (rule.allowCallNotifications) {
            if (input.category.equals("call", ignoreCase = true)) {
                return MatchResult.UrgentMatch(rule, UrgentAlertType.CALL, "category=call")
            }
            if (input.template?.contains("CallStyle", ignoreCase = true) == true) {
                return MatchResult.UrgentMatch(rule, UrgentAlertType.CALL, "template=CallStyle")
            }
            if (input.hasFullScreenIntent) {
                return MatchResult.UrgentMatch(rule, UrgentAlertType.CALL, "fullScreenIntent=true")
            }
        }

        // 2. Suppress ongoing background/foreground-service status notifications
        if (input.isForegroundService) {
            return MatchResult.Suppress(rule, "foreground_service_status")
        }

        // 3. Match allowed notification channel ID / channel name
        val channelCandidates = listOfNotNull(input.channelId, input.channelName)
            .filter { it.isNotBlank() }
        for (pattern in rule.allowedChannelIdRegexes) {
            val regex = compileRegexSafe(pattern) ?: continue
            for (candidate in channelCandidates) {
                if (regex.containsMatchIn(candidate)) {
                    val type = if (callSignalHintRegex.containsMatchIn(pattern) ||
                        callSignalHintRegex.containsMatchIn(candidate)
                    ) {
                        UrgentAlertType.CALL
                    } else {
                        UrgentAlertType.BUZZ
                    }
                    return MatchResult.UrgentMatch(rule, type, "channel_match:$pattern")
                }
            }
        }

        // 4. Match allowed text/title patterns (Buzz / urgent / call phrasing)
        val combinedText = listOfNotNull(
            input.title,
            input.text,
            input.bigText,
            input.subText
        ).filter { it.isNotBlank() }.joinToString("\n")

        if (combinedText.isNotBlank()) {
            for (pattern in rule.allowedTextRegexes) {
                val regex = compileRegexSafe(pattern) ?: continue
                if (regex.containsMatchIn(combinedText)) {
                    val type = if (callSignalHintRegex.containsMatchIn(pattern)) {
                        UrgentAlertType.CALL
                    } else {
                        UrgentAlertType.BUZZ
                    }
                    return MatchResult.UrgentMatch(rule, type, "text_match:$pattern")
                }
            }
        }

        return MatchResult.Suppress(rule, "non_urgent_message")
    }

    private fun compileRegexSafe(pattern: String): Regex? {
        if (pattern.isBlank()) return null
        return runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }.getOrNull()
    }
}
