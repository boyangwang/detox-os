package com.detoxos

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Process
import android.service.notification.StatusBarNotification
import androidx.test.core.app.ApplicationProvider
import com.detoxos.model.DetoxPolicy
import com.detoxos.model.UrgentAlertType
import com.detoxos.notifications.DetoxNotificationListener
import com.detoxos.notifications.UrgentAlertNotifier
import com.detoxos.storage.AlertHistoryStore
import com.detoxos.storage.PolicyStore
import com.detoxos.ui.AlertHistoryActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

class TestableDetoxNotificationListener : DetoxNotificationListener() {
    val cancelledKeys = mutableListOf<String>()
    val channelNamesByKey = mutableMapOf<String, String>()

    override fun resolveChannelName(key: String): String? = channelNamesByKey[key]

    override fun cancelSafe(key: String) {
        cancelledKeys.add(key)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = DetoxApp::class)
class LarkFeishuGatekeeperTest {

    private lateinit var context: Context
    private lateinit var nm: NotificationManager
    private lateinit var listener: TestableDetoxNotificationListener

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancelAll()
        PolicyStore(context).savePolicy(DetoxTestFixtures.fullUserPolicy())
        AlertHistoryStore(context).clearAlerts()
        AlertHistoryStore(context).clearDebugEvents()
        listener = Robolectric.buildService(TestableDetoxNotificationListener::class.java).create().get()
    }

    @Test
    fun regularLarkChatAndFeishuDocNotificationsAreCancelledWithNoDetoxAlert() {
        val chatSbn = buildSbn(
            pkg = DetoxPolicy.LARK_INTERNATIONAL_PACKAGE,
            id = 101,
            channelId = "im_message_default",
            category = Notification.CATEGORY_MESSAGE,
            title = "Alice",
            text = "Please read this doc when free"
        )
        val docSbn = buildSbn(
            pkg = DetoxPolicy.FEISHU_PACKAGE,
            id = 102,
            channelId = "docs_comment",
            category = Notification.CATEGORY_MESSAGE,
            title = "Q4 Roadmap",
            text = "Bob mentioned you in a comment"
        )

        listener.onNotificationPosted(chatSbn)
        listener.onNotificationPosted(docSbn)

        assertEquals(listOf(chatSbn.key, docSbn.key), listener.cancelledKeys)
        assertTrue(AlertHistoryStore(context).getAlerts().isEmpty())
        assertTrue(Shadows.shadowOf(nm).allNotifications.isEmpty())
        assertEquals(
            listOf("SUPPRESSED", "SUPPRESSED"),
            AlertHistoryStore(context).getDebugEvents().map { it.decision }
        )
    }

    @Test
    fun larkBuzzCancelsClickableLarkNotificationAndPostsReadOnlyAlertHistoryAlert() {
        val trapPendingIntent = PendingIntent.getActivity(
            context,
            1,
            Intent().setClassName(DetoxPolicy.LARK_INTERNATIONAL_PACKAGE, "com.larksuite.suite.MainActivity"),
            PendingIntent.FLAG_IMMUTABLE
        )
        val buzzSbn = buildSbn(
            pkg = DetoxPolicy.LARK_INTERNATIONAL_PACKAGE,
            id = 201,
            channelId = "buzz_urgent_channel",
            category = Notification.CATEGORY_MESSAGE,
            title = "Ops Lead",
            text = "Buzzed you: Production cluster down",
            contentIntent = trapPendingIntent
        )
        listener.channelNamesByKey[buzzSbn.key] = "Urgent Buzz"

        listener.onNotificationPosted(buzzSbn)

        // Original clickable Lark notification MUST be cancelled
        assertEquals(listOf(buzzSbn.key), listener.cancelledKeys)

        val alerts = AlertHistoryStore(context).getAlerts()
        assertEquals(1, alerts.size)
        assertEquals(UrgentAlertType.BUZZ, alerts.first().alertType)
        assertEquals(DetoxPolicy.LARK_INTERNATIONAL_PACKAGE, alerts.first().sourcePackage)

        val reposted = Shadows.shadowOf(nm).allNotifications
        assertEquals(1, reposted.size)
        val notif = reposted.first()
        assertEquals(UrgentAlertNotifier.CHANNEL_ID, notif.channelId)
        assertNotNull(notif.contentIntent)
        val targetIntent = Shadows.shadowOf(notif.contentIntent).savedIntent
        assertEquals(AlertHistoryActivity::class.java.name, targetIntent.component?.className)
        assertFalse(DetoxPolicy.LARK_INTERNATIONAL_PACKAGE == targetIntent.`package`)
    }

    @Test
    fun feishuIncomingCallWithForegroundFlagCancelsOriginalAndPostsReadOnlyAlertHistoryAlert() {
        val callSbn = buildSbn(
            pkg = DetoxPolicy.FEISHU_PACKAGE,
            id = 301,
            channelId = "voip_call_channel",
            category = Notification.CATEGORY_CALL,
            title = "张三",
            text = "邀请你进行语音通话",
            foregroundService = true
        )

        listener.onNotificationPosted(callSbn)

        assertEquals(listOf(callSbn.key), listener.cancelledKeys)

        val alerts = AlertHistoryStore(context).getAlerts()
        assertEquals(1, alerts.size)
        assertEquals(UrgentAlertType.CALL, alerts.first().alertType)
        assertEquals("Feishu", alerts.first().sourceLabel)

        val posted = Shadows.shadowOf(nm).allNotifications
        assertEquals(1, posted.size)
        val targetIntent = Shadows.shadowOf(posted.first().contentIntent).savedIntent
        assertEquals(AlertHistoryActivity::class.java.name, targetIntent.component?.className)
        assertFalse(DetoxPolicy.FEISHU_PACKAGE == targetIntent.`package`)
    }

    @Test
    fun duplicateBuzzWithinDedupWindowStillCancelsOriginalWithoutDuplicatingAlert() {
        val sbn1 = buildSbn(
            pkg = DetoxPolicy.LARK_INTERNATIONAL_PACKAGE,
            id = 401,
            channelId = "buzz_urgent_channel",
            category = Notification.CATEGORY_MESSAGE,
            title = "OnCall",
            text = "Buzzed you: Check alert"
        )
        val sbn2 = buildSbn(
            pkg = DetoxPolicy.LARK_INTERNATIONAL_PACKAGE,
            id = 402,
            channelId = "buzz_urgent_channel",
            category = Notification.CATEGORY_MESSAGE,
            title = "OnCall",
            text = "Buzzed you: Check alert"
        )

        listener.onNotificationPosted(sbn1)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(2))
        listener.onNotificationPosted(sbn2)

        assertEquals(listOf(sbn1.key, sbn2.key), listener.cancelledKeys)
        assertEquals(1, AlertHistoryStore(context).getAlerts().size)
        assertEquals(1, Shadows.shadowOf(nm).allNotifications.size)
    }

    @Test
    fun unmonitoredAllowedAppNotificationsAreLeftUntouched() {
        val teslaSbn = buildSbn(
            pkg = DetoxTestFixtures.PKG_TESLA,
            id = 501,
            channelId = "phone_key",
            category = Notification.CATEGORY_SERVICE,
            title = "Phone Key",
            text = "Connected",
            foregroundService = true
        )

        listener.onNotificationPosted(teslaSbn)

        assertTrue(listener.cancelledKeys.isEmpty())
        assertTrue(AlertHistoryStore(context).getAlerts().isEmpty())
        assertTrue(Shadows.shadowOf(nm).allNotifications.isEmpty())
    }

    private fun buildSbn(
        pkg: String,
        id: Int,
        channelId: String,
        category: String?,
        title: String,
        text: String,
        foregroundService: Boolean = false,
        contentIntent: PendingIntent? = null
    ): StatusBarNotification {
        val builder = Notification.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_urgent_alert)
            .setContentTitle(title)
            .setContentText(text)
        if (category != null) {
            builder.setCategory(category)
        }
        if (contentIntent != null) {
            builder.setContentIntent(contentIntent)
        }
        val notif = builder.build()
        if (foregroundService) {
            notif.flags = notif.flags or Notification.FLAG_FOREGROUND_SERVICE
        }
        return StatusBarNotification(
            pkg,
            pkg,
            id,
            null,
            1000,
            0,
            0,
            notif,
            Process.myUserHandle(),
            System.currentTimeMillis()
        )
    }
}
