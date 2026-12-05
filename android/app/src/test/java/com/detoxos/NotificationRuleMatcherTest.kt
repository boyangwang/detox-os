package com.detoxos

import com.detoxos.model.DetoxPolicy
import com.detoxos.model.NotificationOnlyAppRule
import com.detoxos.model.UrgentAlertType
import com.detoxos.notifications.NotificationRuleMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationRuleMatcherTest {

    private val rules = DetoxPolicy.defaultNotificationOnlyRules()

    @Test
    fun unmonitoredPackageReturnsNotMonitored() {
        val res = NotificationRuleMatcher.evaluate(
            NotificationRuleMatcher.NotificationInput(
                packageName = "com.teslamotors.tesla",
                channelId = "default",
                channelName = "Vehicle Alerts",
                category = null,
                template = null,
                hasFullScreenIntent = false,
                isForegroundService = false,
                title = "Car unlocked",
                text = "Doors unlocked"
            ),
            rules
        )
        assertEquals(NotificationRuleMatcher.MatchResult.NotMonitored, res)
    }

    @Test
    fun larkNormalChatMessageIsSuppressed() {
        val res = NotificationRuleMatcher.evaluate(
            NotificationRuleMatcher.NotificationInput(
                packageName = DetoxPolicy.LARK_INTERNATIONAL_PACKAGE,
                channelId = "im_message_default",
                channelName = "Messages",
                category = "msg",
                template = null,
                hasFullScreenIntent = false,
                isForegroundService = false,
                title = "Alice",
                text = "Hey, check out the doc when you have time"
            ),
            rules
        )
        assertTrue(res is NotificationRuleMatcher.MatchResult.Suppress)
    }

    @Test
    fun feishuNormalChatSayingUrgentDoesNotFalselyTrigger() {
        val res = NotificationRuleMatcher.evaluate(
            NotificationRuleMatcher.NotificationInput(
                packageName = DetoxPolicy.FEISHU_PACKAGE,
                channelId = "chat_normal",
                channelName = "Chat",
                category = "msg",
                template = null,
                hasFullScreenIntent = false,
                isForegroundService = false,
                title = "Bob",
                text = "Not super urgent, look tomorrow"
            ),
            rules
        )
        assertTrue(res is NotificationRuleMatcher.MatchResult.Suppress)
    }

    @Test
    fun larkBuzzByChannelMatchesUrgentBuzz() {
        val res = NotificationRuleMatcher.evaluate(
            NotificationRuleMatcher.NotificationInput(
                packageName = DetoxPolicy.LARK_INTERNATIONAL_PACKAGE,
                channelId = "lark_buzz_urgent_channel",
                channelName = "Buzz",
                category = "msg",
                template = null,
                hasFullScreenIntent = false,
                isForegroundService = false,
                title = "Alice",
                text = "Server down, please call me"
            ),
            rules
        )
        assertTrue(res is NotificationRuleMatcher.MatchResult.UrgentMatch)
        val match = res as NotificationRuleMatcher.MatchResult.UrgentMatch
        assertEquals(UrgentAlertType.BUZZ, match.alertType)
        assertEquals("Lark", match.rule.label)
    }

    @Test
    fun feishuBuzzChineseTextMatchesUrgentBuzz() {
        val res = NotificationRuleMatcher.evaluate(
            NotificationRuleMatcher.NotificationInput(
                packageName = DetoxPolicy.FEISHU_PACKAGE,
                channelId = "default_notify",
                channelName = "通知",
                category = null,
                template = null,
                hasFullScreenIntent = false,
                isForegroundService = false,
                title = "张三",
                text = "向你发送了加急：线上故障需要处理"
            ),
            rules
        )
        assertTrue(res is NotificationRuleMatcher.MatchResult.UrgentMatch)
        val match = res as NotificationRuleMatcher.MatchResult.UrgentMatch
        assertEquals(UrgentAlertType.BUZZ, match.alertType)
        assertEquals("Feishu", match.rule.label)
    }

    @Test
    fun larkIncomingCallWithCallCategoryOrFullScreenMatchesCallEvenWithForegroundFlag() {
        val res = NotificationRuleMatcher.evaluate(
            NotificationRuleMatcher.NotificationInput(
                packageName = DetoxPolicy.LARK_INTERNATIONAL_PACKAGE,
                channelId = "voip_channel",
                channelName = "Calls",
                category = "call",
                template = "android.app.Notification\$CallStyle",
                hasFullScreenIntent = true,
                isForegroundService = true,
                title = "Carol",
                text = "Incoming video call"
            ),
            rules
        )
        assertTrue(res is NotificationRuleMatcher.MatchResult.UrgentMatch)
        assertEquals(UrgentAlertType.CALL, (res as NotificationRuleMatcher.MatchResult.UrgentMatch).alertType)
    }

    @Test
    fun foregroundServiceKeepaliveIsSuppressed() {
        val res = NotificationRuleMatcher.evaluate(
            NotificationRuleMatcher.NotificationInput(
                packageName = DetoxPolicy.FEISHU_PACKAGE,
                channelId = "keepalive_service",
                channelName = "Background Service",
                category = "service",
                template = null,
                hasFullScreenIntent = false,
                isForegroundService = true,
                title = "Feishu",
                text = "Running in background for calls"
            ),
            rules
        )
        assertTrue(res is NotificationRuleMatcher.MatchResult.Suppress)
    }

    @Test
    fun feishuChineseVoiceOrMissedCallMatchesUrgentCall() {
        val res = NotificationRuleMatcher.evaluate(
            NotificationRuleMatcher.NotificationInput(
                packageName = DetoxPolicy.FEISHU_PACKAGE,
                channelId = "feishu_av_call",
                channelName = "音视频通话",
                category = "call",
                template = null,
                hasFullScreenIntent = false,
                isForegroundService = false,
                title = "李四",
                text = "邀请你进行语音通话"
            ),
            rules
        )
        assertTrue(res is NotificationRuleMatcher.MatchResult.UrgentMatch)
        val match = res as NotificationRuleMatcher.MatchResult.UrgentMatch
        assertEquals(UrgentAlertType.CALL, match.alertType)
        assertEquals("Feishu", match.rule.label)
    }

    @Test
    fun larkDocMentionAndCalendarNoiseAreSuppressed() {
        val res = NotificationRuleMatcher.evaluate(
            NotificationRuleMatcher.NotificationInput(
                packageName = DetoxPolicy.LARK_INTERNATIONAL_PACKAGE,
                channelId = "docs_comment",
                channelName = "Docs",
                category = "msg",
                template = null,
                hasFullScreenIntent = false,
                isForegroundService = false,
                title = "Q4 Roadmap Doc",
                text = "Alice mentioned you in a comment"
            ),
            rules
        )
        assertTrue(res is NotificationRuleMatcher.MatchResult.Suppress)
    }

    @Test
    fun genericSlackRuleFollowsSameUrgentOnlyGatekeeperModel() {
        val slackRules = listOf(
            NotificationOnlyAppRule(
                packageName = "com.Slack",
                label = "Slack"
            )
        )
        val normalDm = NotificationRuleMatcher.evaluate(
            NotificationRuleMatcher.NotificationInput(
                packageName = "com.Slack",
                channelId = "dm_messages",
                channelName = "Direct Messages",
                category = "msg",
                template = null,
                hasFullScreenIntent = false,
                isForegroundService = false,
                title = "#general",
                text = "Lunch anyone?"
            ),
            slackRules
        )
        assertTrue(normalDm is NotificationRuleMatcher.MatchResult.Suppress)

        val slackHuddleCall = NotificationRuleMatcher.evaluate(
            NotificationRuleMatcher.NotificationInput(
                packageName = "com.Slack",
                channelId = "huddle_call",
                channelName = "Calls",
                category = "call",
                template = null,
                hasFullScreenIntent = true,
                isForegroundService = true,
                title = "On-Call Huddle",
                text = "Incoming huddle call"
            ),
            slackRules
        )
        assertTrue(slackHuddleCall is NotificationRuleMatcher.MatchResult.UrgentMatch)
        assertEquals(UrgentAlertType.CALL, (slackHuddleCall as NotificationRuleMatcher.MatchResult.UrgentMatch).alertType)
    }
}

