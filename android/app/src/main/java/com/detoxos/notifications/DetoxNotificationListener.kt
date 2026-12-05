package com.detoxos.notifications

import android.app.Notification
import android.content.Intent
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.detoxos.model.NotificationDebugEvent
import com.detoxos.model.UrgentAlert
import com.detoxos.storage.AlertHistoryStore
import com.detoxos.storage.PolicyStore
import java.util.UUID

open class DetoxNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.i(TAG, "DetoxNotificationListener connected")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName ?: return
        if (pkg == packageName) return

        val policyStore = PolicyStore(this)
        val policy = policyStore.getPolicy()
        val ruleExists = policy.notificationOnlyApps.any { it.packageName == pkg }
        if (!ruleExists) return

        val notification = sbn.notification ?: return
        val extras = notification.extras

        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val bigText = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim()
        val subText = extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim()
        val template = extras?.getString(Notification.EXTRA_TEMPLATE)
        val channelId = notification.channelId
        val channelName = resolveChannelName(sbn.key)
        val category = notification.category
        val hasFullScreenIntent = notification.fullScreenIntent != null
        val isForegroundService = (notification.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0

        val input = NotificationRuleMatcher.NotificationInput(
            packageName = pkg,
            channelId = channelId,
            channelName = channelName,
            category = category,
            template = template,
            hasFullScreenIntent = hasFullScreenIntent,
            isForegroundService = isForegroundService,
            title = title,
            text = text,
            bigText = bigText,
            subText = subText
        )

        val result = NotificationRuleMatcher.evaluate(input, policy.notificationOnlyApps)
        val alertStore = AlertHistoryStore(this)

        val decisionLabel = when (result) {
            is NotificationRuleMatcher.MatchResult.NotMonitored -> "NOT_MONITORED"
            is NotificationRuleMatcher.MatchResult.Suppress -> "SUPPRESSED"
            is NotificationRuleMatcher.MatchResult.UrgentMatch -> "URGENT_${result.alertType.name}"
        }
        val reason = when (result) {
            is NotificationRuleMatcher.MatchResult.NotMonitored -> "not_monitored"
            is NotificationRuleMatcher.MatchResult.Suppress -> result.reason
            is NotificationRuleMatcher.MatchResult.UrgentMatch -> result.reason
        }

        alertStore.addDebugEvent(
            NotificationDebugEvent(
                timestampMs = System.currentTimeMillis(),
                packageName = pkg,
                channelId = channelId,
                channelName = channelName,
                category = category,
                hasFullScreenIntent = hasFullScreenIntent,
                isForegroundService = isForegroundService,
                titlePreview = title.take(120),
                textPreview = (bigText ?: text).take(240),
                decision = decisionLabel,
                matchedReason = reason
            )
        )

        when (result) {
            is NotificationRuleMatcher.MatchResult.NotMonitored -> Unit

            is NotificationRuleMatcher.MatchResult.Suppress -> {
                Log.d(TAG, "Suppressing $pkg notification (${result.reason})")
                cancelSafe(sbn.key)
            }

            is NotificationRuleMatcher.MatchResult.UrgentMatch -> {
                Log.i(TAG, "Urgent match for $pkg (${result.alertType}, ${result.reason})")
                if (result.rule.alwaysCancelOriginal) {
                    cancelSafe(sbn.key)
                }

                val effectiveTitle = title.ifBlank { "${result.rule.label} ${result.alertType.name}" }
                val effectiveBody = (bigText ?: text).ifBlank {
                    "Incoming ${result.alertType.name.lowercase()} from ${result.rule.label}"
                }

                val now = System.currentTimeMillis()
                val isDuplicate = alertStore.shouldDeduplicate(
                    sourcePackage = pkg,
                    title = effectiveTitle,
                    body = effectiveBody,
                    windowSeconds = result.rule.dedupWindowSeconds,
                    nowMs = now
                )
                if (!isDuplicate) {
                    val alert = UrgentAlert(
                        id = UUID.randomUUID().toString(),
                        timestampMs = now,
                        sourcePackage = pkg,
                        sourceLabel = result.rule.label,
                        alertType = result.alertType,
                        title = effectiveTitle,
                        body = effectiveBody,
                        channelId = channelId
                    )
                    alertStore.addAlert(alert)
                    if (result.rule.repostAsDetoxAlert) {
                        UrgentAlertNotifier.notifyUrgent(this, alert)
                    } else {
                        sendBroadcast(Intent(UrgentAlertNotifier.ACTION_ALERTS_UPDATED).setPackage(packageName))
                    }
                }
            }
        }
    }

    protected open fun resolveChannelName(key: String): String? = runCatching {
        val ranking = Ranking()
        if (currentRanking?.getRanking(key, ranking) == true) {
            ranking.channel?.name?.toString()
        } else {
            null
        }
    }.getOrNull()

    protected open fun cancelSafe(key: String) {
        runCatching { cancelNotification(key) }
            .onFailure { Log.w(TAG, "cancelNotification failed: ${it.message}") }
    }

    companion object {
        private const val TAG = "DetoxNotifListener"
    }
}
