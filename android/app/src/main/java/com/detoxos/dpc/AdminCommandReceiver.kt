package com.detoxos.dpc

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.detoxos.model.DetoxPolicy
import com.detoxos.model.NotificationDebugEvent
import com.detoxos.model.UrgentAlert
import com.detoxos.model.UrgentAlertType
import com.detoxos.notifications.NotificationRuleMatcher
import com.detoxos.notifications.UrgentAlertNotifier
import com.detoxos.security.AdminAuth
import com.detoxos.storage.AlertHistoryStore
import com.detoxos.storage.PolicyStore
import com.detoxos.ui.LauncherActivity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

class AdminCommandReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val store = PolicyStore(context)
        val cmd = intent.getStringExtra(EXTRA_COMMAND)?.trim().orEmpty()
        Log.i(TAG, "Received admin command: $cmd")

        when (cmd) {
            CMD_INIT_TOKEN -> handleInitToken(store, intent)
            CMD_STATUS -> handleStatus(context, store, intent)
            CMD_APPLY_POLICY -> withAuth(store, intent) { handleApplyPolicy(context, store, intent, lockAfter = false) }
            CMD_LOCK -> withAuth(store, intent) { handleLock(context, store, intent) }
            CMD_MAINTENANCE_ON -> withAuth(store, intent) { handleMaintenanceOn(context, intent) }
            CMD_MAINTENANCE_OFF -> withAuth(store, intent) { handleLock(context, store, intent) }
            CMD_UNPROVISION -> withAuth(store, intent) { handleUnprovision(context) }
            CMD_INSPECT_NOTIFICATIONS -> withAuth(store, intent) { handleInspectNotifications(context) }
            CMD_SIMULATE_ALERT -> withAuth(store, intent) { handleSimulateAlert(context, store, intent) }
            else -> finishWith(Activity.RESULT_CANCELED, """{"ok":false,"error":"unknown_command"}""")
        }
    }

    private fun handleInitToken(store: PolicyStore, intent: Intent) {
        val tokenHash = intent.getStringExtra(EXTRA_TOKEN_HASH)?.trim()?.lowercase()
        if (tokenHash.isNullOrBlank() || tokenHash.length != 64 || !tokenHash.all { it in '0'..'9' || it in 'a'..'f' }) {
            finishWith(Activity.RESULT_CANCELED, """{"ok":false,"error":"invalid_token_hash"}""")
            return
        }
        val existingHash = store.getAdminTokenHash()
        if (!existingHash.isNullOrBlank()) {
            val currentToken = intent.getStringExtra(EXTRA_TOKEN)
            if (!AdminAuth.verifyToken(currentToken, existingHash)) {
                finishWith(Activity.RESULT_CANCELED, """{"ok":false,"error":"token_already_initialized"}""")
                return
            }
        }
        store.setAdminTokenHash(tokenHash)
        finishWith(Activity.RESULT_OK, """{"ok":true,"message":"token_initialized"}""")
    }

    private fun handleStatus(context: Context, store: PolicyStore, intent: Intent) {
        // Basic non-sensitive status for detoxctl doctor
        val policy = store.getPolicy()
        val obj = JSONObject().apply {
            put("ok", true)
            put("isDeviceOwner", PolicyEnforcer.isDeviceOwner(context))
            put("isLocked", store.isLocked())
            put("maintenanceUntilMs", store.getMaintenanceUntilMs())
            put("hasToken", !store.getAdminTokenHash().isNullOrBlank())
            put("hasPolicy", store.hasSavedPolicy())
            put("hiddenPackageCount", store.getHiddenPackages().size)
            put("allowedAppCount", policy.allowedApps.size)
            put("allowedWebsiteCount", policy.allowedWebsites.size)
            put("notificationOnlyAppCount", policy.notificationOnlyApps.size)
            put("alertCount", AlertHistoryStore(context).getAlerts().size)
        }
        finishWith(Activity.RESULT_OK, obj.toString())
    }

    private fun handleApplyPolicy(
        context: Context,
        store: PolicyStore,
        intent: Intent,
        lockAfter: Boolean
    ) {
        val policyFile = resolvePendingPolicyFile(context, intent)
        if (policyFile == null || !policyFile.exists()) {
            finishWith(Activity.RESULT_CANCELED, """{"ok":false,"error":"pending_policy_file_missing"}""")
            return
        }

        val rawBytes = runCatching { policyFile.readBytes() }.getOrElse {
            finishWith(Activity.RESULT_CANCELED, """{"ok":false,"error":"cannot_read_policy"}""")
            return
        }

        val expectedSha = intent.getStringExtra(EXTRA_POLICY_SHA256)?.trim()?.lowercase()
        if (!expectedSha.isNullOrBlank()) {
            val actualSha = AdminAuth.sha256Hex(rawBytes)
            if (!AdminAuth.constantTimeEquals(actualSha, expectedSha)) {
                finishWith(Activity.RESULT_CANCELED, """{"ok":false,"error":"policy_checksum_mismatch"}""")
                return
            }
        }

        val policy = runCatching { DetoxPolicy.fromJsonString(rawBytes.decodeToString()) }.getOrElse { err ->
            finishWith(Activity.RESULT_CANCELED, JSONObject().apply {
                put("ok", false)
                put("error", "invalid_policy_json: ${err.message}")
            }.toString())
            return
        }

        store.savePolicy(policy)
        runCatching { policyFile.delete() }

        if (lockAfter || store.isLocked()) {
            val res = PolicyEnforcer.applyLock(context, policy)
            if (res.isSuccess) {
                bringLauncherToFront(context)
                finishWith(Activity.RESULT_OK, JSONObject().apply {
                    put("ok", true)
                    put("locked", true)
                    put("message", res.getOrNull())
                }.toString())
            } else {
                finishWith(Activity.RESULT_CANCELED, JSONObject().apply {
                    put("ok", false)
                    put("error", res.exceptionOrNull()?.message ?: "lock_failed")
                }.toString())
            }
        } else {
            finishWith(Activity.RESULT_OK, """{"ok":true,"locked":false,"message":"policy_saved_in_maintenance"}""")
        }
    }

    private fun handleLock(context: Context, store: PolicyStore, intent: Intent) {
        val hasPolicyExtra = !intent.getStringExtra(EXTRA_POLICY_PATH).isNullOrBlank() ||
            defaultPendingPolicyFile(context)?.exists() == true
        if (hasPolicyExtra && !intent.getStringExtra(EXTRA_POLICY_SHA256).isNullOrBlank()) {
            handleApplyPolicy(context, store, intent, lockAfter = true)
            return
        }

        val res = PolicyEnforcer.applyLock(context, store.getPolicy())
        if (res.isSuccess) {
            bringLauncherToFront(context)
            finishWith(Activity.RESULT_OK, JSONObject().apply {
                put("ok", true)
                put("locked", true)
                put("message", res.getOrNull())
            }.toString())
        } else {
            finishWith(Activity.RESULT_CANCELED, JSONObject().apply {
                put("ok", false)
                put("error", res.exceptionOrNull()?.message ?: "lock_failed")
            }.toString())
        }
    }

    private fun handleMaintenanceOn(context: Context, intent: Intent) {
        val minutes = intent.getIntExtra(EXTRA_MINUTES, 20).coerceAtLeast(0)
        val res = PolicyEnforcer.enterMaintenanceMode(context, minutes)
        if (res.isSuccess) {
            bringLauncherToFront(context)
            finishWith(Activity.RESULT_OK, JSONObject().apply {
                put("ok", true)
                put("locked", false)
                put("minutes", minutes)
                put("message", res.getOrNull())
            }.toString())
        } else {
            finishWith(Activity.RESULT_CANCELED, JSONObject().apply {
                put("ok", false)
                put("error", res.exceptionOrNull()?.message ?: "maintenance_failed")
            }.toString())
        }
    }

    private fun handleUnprovision(context: Context) {
        val res = PolicyEnforcer.unprovisionDeviceOwner(context)
        if (res.isSuccess) {
            finishWith(Activity.RESULT_OK, JSONObject().apply {
                put("ok", true)
                put("message", res.getOrNull())
            }.toString())
        } else {
            finishWith(Activity.RESULT_CANCELED, JSONObject().apply {
                put("ok", false)
                put("error", res.exceptionOrNull()?.message ?: "unprovision_failed")
            }.toString())
        }
    }

    private fun handleInspectNotifications(context: Context) {
        val alertStore = AlertHistoryStore(context)
        val debugArray = JSONArray().apply {
            alertStore.getDebugEvents().forEach { put(it.toJson()) }
        }
        val alertsArray = JSONArray().apply {
            alertStore.getAlerts().take(20).forEach { put(it.toJson()) }
        }
        val out = JSONObject().apply {
            put("ok", true)
            put("debugEvents", debugArray)
            put("recentAlerts", alertsArray)
        }
        finishWith(Activity.RESULT_OK, out.toString())
    }

    private fun handleSimulateAlert(context: Context, store: PolicyStore, intent: Intent) {
        val pkg = intent.getStringExtra(EXTRA_ALERT_PACKAGE)?.trim().orEmpty()
            .ifEmpty { DetoxPolicy.LARK_INTERNATIONAL_PACKAGE }
        val channelId = intent.getStringExtra(EXTRA_ALERT_CHANNEL)
        val category = intent.getStringExtra(EXTRA_ALERT_CATEGORY)
        val title = intent.getStringExtra(EXTRA_ALERT_TITLE)?.ifEmpty { "Test Urgent Buzz" }
            ?: "Test Urgent Buzz"
        val body = intent.getStringExtra(EXTRA_ALERT_BODY)?.ifEmpty { "Colleague buzzed you (simulated test)" }
            ?: "Colleague buzzed you (simulated test)"

        val policy = store.getPolicy()
        val input = NotificationRuleMatcher.NotificationInput(
            packageName = pkg,
            channelId = channelId,
            channelName = channelId,
            category = category,
            template = null,
            hasFullScreenIntent = category.equals("call", ignoreCase = true),
            isForegroundService = false,
            title = title,
            text = body
        )

        val match = NotificationRuleMatcher.evaluate(input, policy.notificationOnlyApps)
        val alertStore = AlertHistoryStore(context)
        val decisionName = when (match) {
            is NotificationRuleMatcher.MatchResult.NotMonitored -> "NOT_MONITORED"
            is NotificationRuleMatcher.MatchResult.Suppress -> "SUPPRESSED"
            is NotificationRuleMatcher.MatchResult.UrgentMatch -> "URGENT_${match.alertType.name}"
        }
        val reason = when (match) {
            is NotificationRuleMatcher.MatchResult.NotMonitored -> "not_in_rules"
            is NotificationRuleMatcher.MatchResult.Suppress -> match.reason
            is NotificationRuleMatcher.MatchResult.UrgentMatch -> match.reason
        }

        alertStore.addDebugEvent(
            NotificationDebugEvent(
                timestampMs = System.currentTimeMillis(),
                packageName = pkg,
                channelId = channelId,
                channelName = channelId,
                category = category,
                hasFullScreenIntent = input.hasFullScreenIntent,
                isForegroundService = false,
                titlePreview = title,
                textPreview = body,
                decision = decisionName,
                matchedReason = reason
            )
        )

        if (match is NotificationRuleMatcher.MatchResult.UrgentMatch) {
            val alert = UrgentAlert(
                id = UUID.randomUUID().toString(),
                timestampMs = System.currentTimeMillis(),
                sourcePackage = pkg,
                sourceLabel = match.rule.label,
                alertType = match.alertType,
                title = title,
                body = body,
                channelId = channelId
            )
            alertStore.addAlert(alert)
            if (match.rule.repostAsDetoxAlert) {
                UrgentAlertNotifier.notifyUrgent(context, alert)
            }
            finishWith(Activity.RESULT_OK, JSONObject().apply {
                put("ok", true)
                put("decision", decisionName)
                put("reason", reason)
                put("alertType", alert.alertType.name)
            }.toString())
        } else {
            finishWith(Activity.RESULT_OK, JSONObject().apply {
                put("ok", true)
                put("decision", decisionName)
                put("reason", reason)
            }.toString())
        }
    }

    private inline fun withAuth(store: PolicyStore, intent: Intent, block: () -> Unit) {
        val expectedHash = store.getAdminTokenHash()
        val token = intent.getStringExtra(EXTRA_TOKEN)
        if (!AdminAuth.verifyToken(token, expectedHash)) {
            finishWith(Activity.RESULT_CANCELED, """{"ok":false,"error":"unauthorized"}""")
            return
        }
        block()
    }

    private fun resolvePendingPolicyFile(context: Context, intent: Intent): File? {
        val customPath = intent.getStringExtra(EXTRA_POLICY_PATH)?.trim()
        if (!customPath.isNullOrBlank()) {
            val f = File(customPath)
            if (f.exists() && f.canRead()) {
                return f
            }
        }
        return defaultPendingPolicyFile(context)
    }

    private fun defaultPendingPolicyFile(context: Context): File? =
        context.getExternalFilesDir(null)?.let { File(it, "pending_policy.json") }

    private fun bringLauncherToFront(context: Context) {
        runCatching {
            context.startActivity(
                Intent(context, LauncherActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
            )
        }
    }

    private fun finishWith(code: Int, jsonData: String) {
        if (isOrderedBroadcast) {
            resultCode = code
            resultData = jsonData
        }
    }

    companion object {
        private const val TAG = "AdminCommandReceiver"

        const val ACTION_ADMIN_COMMAND = "com.detoxos.ADMIN_COMMAND"
        const val EXTRA_COMMAND = "command"
        const val EXTRA_TOKEN = "token"
        const val EXTRA_TOKEN_HASH = "token_hash"
        const val EXTRA_POLICY_PATH = "policy_path"
        const val EXTRA_POLICY_SHA256 = "policy_sha256"
        const val EXTRA_MINUTES = "minutes"
        const val EXTRA_ALERT_PACKAGE = "alert_package"
        const val EXTRA_ALERT_CHANNEL = "alert_channel"
        const val EXTRA_ALERT_CATEGORY = "alert_category"
        const val EXTRA_ALERT_TITLE = "alert_title"
        const val EXTRA_ALERT_BODY = "alert_body"

        const val CMD_INIT_TOKEN = "INIT_TOKEN"
        const val CMD_STATUS = "STATUS"
        const val CMD_APPLY_POLICY = "APPLY_POLICY"
        const val CMD_LOCK = "LOCK"
        const val CMD_MAINTENANCE_ON = "MAINTENANCE_ON"
        const val CMD_MAINTENANCE_OFF = "MAINTENANCE_OFF"
        const val CMD_UNPROVISION = "UNPROVISION"
        const val CMD_INSPECT_NOTIFICATIONS = "INSPECT_NOTIFICATIONS"
        const val CMD_SIMULATE_ALERT = "SIMULATE_ALERT"
    }
}
