package com.detoxos

import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.detoxos.dpc.AdminCommandReceiver
import com.detoxos.model.AllowedApp
import com.detoxos.model.AllowedWebsite
import com.detoxos.model.DetoxPolicy
import com.detoxos.model.UrgentAlert
import com.detoxos.model.UrgentAlertType
import com.detoxos.notifications.UrgentAlertNotifier
import com.detoxos.storage.AlertHistoryStore
import com.detoxos.storage.PolicyStore
import com.detoxos.ui.AlertHistoryActivity
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = DetoxApp::class)
class DetoxAndroidComponentsTest {

    private lateinit var context: Context
    private lateinit var receiver: AdminCommandReceiver
    private val adminToken = "test-admin-secret-token"
    private lateinit var adminTokenHash: String

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        receiver = AdminCommandReceiver()
        adminTokenHash = sha256Hex(adminToken.toByteArray(Charsets.UTF_8))
        PolicyStore(context).clearAllOnUnprovision()
        AlertHistoryStore(context).clearAlerts()
        AlertHistoryStore(context).clearDebugEvents()
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancelAll()
    }

    @Test
    fun policyStoreAndAlertHistoryStoreRoundTripAndDeduplicate() {
        val policyStore = PolicyStore(context)
        val customPolicy = DetoxPolicy.defaultPolicy().copy(
            allowedApps = listOf(AllowedApp("com.teslamotors.tesla", "Tesla")),
            allowedWebsites = listOf(AllowedWebsite("rekoop-asia", "REKOOP Asia", "https://www.app.rekoop.asia/"))
        )
        policyStore.savePolicy(customPolicy)
        assertTrue(policyStore.hasSavedPolicy())
        assertEquals("https://www.app.rekoop.asia/", policyStore.getPolicy().allowedWebsites.first().url)

        val alertStore = AlertHistoryStore(context)
        val alert = UrgentAlert(
            id = "a1",
            timestampMs = 1_000_000L,
            sourcePackage = DetoxPolicy.LARK_INTERNATIONAL_PACKAGE,
            sourceLabel = "Lark",
            alertType = UrgentAlertType.BUZZ,
            title = "Alice",
            body = "Urgent Buzz: outage",
            channelId = "buzz_urgent_channel",
            unread = true
        )
        alertStore.addAlert(alert)
        assertEquals(1, alertStore.getAlerts().size)
        assertEquals(1, alertStore.getUnreadCount())
        assertTrue(
            alertStore.shouldDeduplicate(
                sourcePackage = DetoxPolicy.LARK_INTERNATIONAL_PACKAGE,
                title = "Alice",
                body = "Urgent Buzz: outage",
                windowSeconds = 10,
                nowMs = 1_005_000L
            )
        )
        assertFalse(
            alertStore.shouldDeduplicate(
                sourcePackage = DetoxPolicy.LARK_INTERNATIONAL_PACKAGE,
                title = "Alice",
                body = "Urgent Buzz: outage",
                windowSeconds = 10,
                nowMs = 1_020_000L
            )
        )
        alertStore.markAllRead()
        assertEquals(0, alertStore.getUnreadCount())
    }

    @Test
    fun adminReceiverInitTokenAuthPolicyShaValidationAndFileCleanup() {
        val initIntent = Intent(AdminCommandReceiver.ACTION_ADMIN_COMMAND).apply {
            putExtra(AdminCommandReceiver.EXTRA_COMMAND, AdminCommandReceiver.CMD_INIT_TOKEN)
            putExtra(AdminCommandReceiver.EXTRA_TOKEN_HASH, adminTokenHash)
        }
        val (initCode, initBody) = receiver.executeForResult(context, initIntent)
        assertEquals(Activity.RESULT_OK, initCode)
        assertTrue(JSONObject(initBody).getBoolean("ok"))

        // Second INIT_TOKEN without existing token must fail
        val (reinitCode, reinitBody) = receiver.executeForResult(context, initIntent)
        assertEquals(Activity.RESULT_CANCELED, reinitCode)
        assertFalse(JSONObject(reinitBody).getBoolean("ok"))

        // Unauthenticated STATUS succeeds and reports current flags
        val statusIntent = Intent(AdminCommandReceiver.ACTION_ADMIN_COMMAND).apply {
            putExtra(AdminCommandReceiver.EXTRA_COMMAND, AdminCommandReceiver.CMD_STATUS)
        }
        val (statusCode, statusBody) = receiver.executeForResult(context, statusIntent)
        assertEquals(Activity.RESULT_OK, statusCode)
        assertTrue(JSONObject(statusBody).getBoolean("ok"))

        // Wrong token must fail privileged commands (e.g. LOCK)
        val badAuthIntent = Intent(AdminCommandReceiver.ACTION_ADMIN_COMMAND).apply {
            putExtra(AdminCommandReceiver.EXTRA_COMMAND, AdminCommandReceiver.CMD_LOCK)
            putExtra(AdminCommandReceiver.EXTRA_TOKEN, "wrong-token")
        }
        val (badCode, badBody) = receiver.executeForResult(context, badAuthIntent)
        assertEquals(Activity.RESULT_CANCELED, badCode)
        assertFalse(JSONObject(badBody).getBoolean("ok"))

        // APPLY_POLICY rejects wrong SHA-256
        val tempPolicyFile = File(context.cacheDir, "staged_policy_test.json")
        val testPolicy = DetoxPolicy.defaultPolicy().copy(
            allowedApps = listOf(AllowedApp("com.teslamotors.tesla", "Tesla")),
            allowedWebsites = listOf(AllowedWebsite("rekoop-asia", "REKOOP Asia", "https://www.app.rekoop.asia/"))
        )
        val policyBytes = testPolicy.toJsonString(2).toByteArray(Charsets.UTF_8)
        tempPolicyFile.writeBytes(policyBytes)

        val badShaIntent = Intent(AdminCommandReceiver.ACTION_ADMIN_COMMAND).apply {
            putExtra(AdminCommandReceiver.EXTRA_COMMAND, AdminCommandReceiver.CMD_APPLY_POLICY)
            putExtra(AdminCommandReceiver.EXTRA_TOKEN, adminToken)
            putExtra(AdminCommandReceiver.EXTRA_POLICY_PATH, tempPolicyFile.absolutePath)
            putExtra(AdminCommandReceiver.EXTRA_POLICY_SHA256, "0".repeat(64))
        }
        val (badShaCode, badShaBody) = receiver.executeForResult(context, badShaIntent)
        assertEquals(Activity.RESULT_CANCELED, badShaCode)
        assertFalse(JSONObject(badShaBody).getBoolean("ok"))

        // APPLY_POLICY accepts matching SHA-256 and deletes staged file
        val goodShaIntent = Intent(AdminCommandReceiver.ACTION_ADMIN_COMMAND).apply {
            putExtra(AdminCommandReceiver.EXTRA_COMMAND, AdminCommandReceiver.CMD_APPLY_POLICY)
            putExtra(AdminCommandReceiver.EXTRA_TOKEN, adminToken)
            putExtra(AdminCommandReceiver.EXTRA_POLICY_PATH, tempPolicyFile.absolutePath)
            putExtra(AdminCommandReceiver.EXTRA_POLICY_SHA256, sha256Hex(policyBytes))
        }
        val (okCode, okBody) = receiver.executeForResult(context, goodShaIntent)
        assertEquals(Activity.RESULT_OK, okCode)
        assertTrue(JSONObject(okBody).getBoolean("ok"))
        assertFalse(tempPolicyFile.exists())
        assertEquals("https://www.app.rekoop.asia/", PolicyStore(context).getPolicy().allowedWebsites.first().url)
    }

    @Test
    fun simulateAlertSuppressesLarkChatAndRoutesBuzzAndFeishuCallOnlyToAlertHistoryActivity() {
        val initIntent = Intent(AdminCommandReceiver.ACTION_ADMIN_COMMAND).apply {
            putExtra(AdminCommandReceiver.EXTRA_COMMAND, AdminCommandReceiver.CMD_INIT_TOKEN)
            putExtra(AdminCommandReceiver.EXTRA_TOKEN_HASH, adminTokenHash)
        }
        receiver.executeForResult(context, initIntent)

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val shadowNm = Shadows.shadowOf(nm)

        // 1. Normal Lark chat must be suppressed without creating an urgent alert or notification
        val chatIntent = Intent(AdminCommandReceiver.ACTION_ADMIN_COMMAND).apply {
            putExtra(AdminCommandReceiver.EXTRA_COMMAND, AdminCommandReceiver.CMD_SIMULATE_ALERT)
            putExtra(AdminCommandReceiver.EXTRA_TOKEN, adminToken)
            putExtra(AdminCommandReceiver.EXTRA_ALERT_PACKAGE, DetoxPolicy.LARK_INTERNATIONAL_PACKAGE)
            putExtra(AdminCommandReceiver.EXTRA_ALERT_CHANNEL, "im_message_default")
            putExtra(AdminCommandReceiver.EXTRA_ALERT_CATEGORY, "msg")
            putExtra(AdminCommandReceiver.EXTRA_ALERT_TITLE, "Alice")
            putExtra(AdminCommandReceiver.EXTRA_ALERT_BODY, "Please review this doc")
        }
        val (chatCode, chatBody) = receiver.executeForResult(context, chatIntent)
        assertEquals(Activity.RESULT_OK, chatCode)
        val chatJson = JSONObject(chatBody)
        assertTrue(chatJson.getBoolean("ok"))
        assertEquals("SUPPRESSED", chatJson.getString("decision"))
        assertEquals(0, AlertHistoryStore(context).getAlerts().size)
        assertEquals(0, shadowNm.allNotifications.size)

        // 2. Lark Buzz must repost as DetoxOS alert opening AlertHistoryActivity (never Lark)
        val buzzIntent = Intent(AdminCommandReceiver.ACTION_ADMIN_COMMAND).apply {
            putExtra(AdminCommandReceiver.EXTRA_COMMAND, AdminCommandReceiver.CMD_SIMULATE_ALERT)
            putExtra(AdminCommandReceiver.EXTRA_TOKEN, adminToken)
            putExtra(AdminCommandReceiver.EXTRA_ALERT_PACKAGE, DetoxPolicy.LARK_INTERNATIONAL_PACKAGE)
            putExtra(AdminCommandReceiver.EXTRA_ALERT_CHANNEL, "buzz_urgent_channel")
            putExtra(AdminCommandReceiver.EXTRA_ALERT_CATEGORY, "msg")
            putExtra(AdminCommandReceiver.EXTRA_ALERT_TITLE, "Ops Team")
            putExtra(AdminCommandReceiver.EXTRA_ALERT_BODY, "Urgent Buzz: check prod")
        }
        val (buzzCode, buzzBody) = receiver.executeForResult(context, buzzIntent)
        assertEquals(Activity.RESULT_OK, buzzCode)
        val buzzJson = JSONObject(buzzBody)
        assertTrue(buzzJson.getBoolean("ok"))
        assertEquals("URGENT_BUZZ", buzzJson.getString("decision"))

        // 3. Feishu Call must repost as DetoxOS alert opening AlertHistoryActivity (never Feishu)
        val callIntent = Intent(AdminCommandReceiver.ACTION_ADMIN_COMMAND).apply {
            putExtra(AdminCommandReceiver.EXTRA_COMMAND, AdminCommandReceiver.CMD_SIMULATE_ALERT)
            putExtra(AdminCommandReceiver.EXTRA_TOKEN, adminToken)
            putExtra(AdminCommandReceiver.EXTRA_ALERT_PACKAGE, DetoxPolicy.FEISHU_PACKAGE)
            putExtra(AdminCommandReceiver.EXTRA_ALERT_CHANNEL, "voip_call_channel")
            putExtra(AdminCommandReceiver.EXTRA_ALERT_CATEGORY, "call")
            putExtra(AdminCommandReceiver.EXTRA_ALERT_TITLE, "Bob")
            putExtra(AdminCommandReceiver.EXTRA_ALERT_BODY, "Incoming voice call")
        }
        val (callCode, callBody) = receiver.executeForResult(context, callIntent)
        assertEquals(Activity.RESULT_OK, callCode)
        val callJson = JSONObject(callBody)
        assertTrue(callJson.getBoolean("ok"))
        assertEquals("URGENT_CALL", callJson.getString("decision"))

        val storedAlerts = AlertHistoryStore(context).getAlerts()
        assertEquals(2, storedAlerts.size)
        assertEquals(UrgentAlertType.CALL, storedAlerts[0].alertType)
        assertEquals(UrgentAlertType.BUZZ, storedAlerts[1].alertType)

        val posted = shadowNm.allNotifications
        assertEquals(2, posted.size)
        for (notif in posted) {
            assertEquals(UrgentAlertNotifier.CHANNEL_ID, notif.channelId)
            assertNotNull(notif.contentIntent)
            val savedIntent = Shadows.shadowOf(notif.contentIntent).savedIntent
            assertEquals(AlertHistoryActivity::class.java.name, savedIntent.component?.className)
            assertFalse(DetoxPolicy.LARK_INTERNATIONAL_PACKAGE == savedIntent.`package`)
            assertFalse(DetoxPolicy.FEISHU_PACKAGE == savedIntent.`package`)
        }

        // 4. INSPECT_NOTIFICATIONS returns stored debug events
        val inspectIntent = Intent(AdminCommandReceiver.ACTION_ADMIN_COMMAND).apply {
            putExtra(AdminCommandReceiver.EXTRA_COMMAND, AdminCommandReceiver.CMD_INSPECT_NOTIFICATIONS)
            putExtra(AdminCommandReceiver.EXTRA_TOKEN, adminToken)
        }
        val (inspCode, inspBody) = receiver.executeForResult(context, inspectIntent)
        assertEquals(Activity.RESULT_OK, inspCode)
        val inspJson = JSONObject(inspBody)
        assertTrue(inspJson.getBoolean("ok"))
        assertTrue(inspJson.has("debugEvents"))
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
