package com.detoxos.notifications

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import androidx.core.app.NotificationCompat
import com.detoxos.R
import com.detoxos.model.UrgentAlert
import com.detoxos.model.UrgentAlertType
import com.detoxos.ui.AlertHistoryActivity

object UrgentAlertNotifier {
    const val CHANNEL_ID = "detox_urgent_alerts"
    const val ACTION_ALERTS_UPDATED = "com.detoxos.action.ALERTS_UPDATED"

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val existing = nm.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return

        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val channel = NotificationChannel(
            CHANNEL_ID,
            "Urgent Work Alerts (Buzz & Calls)",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "High-priority Buzz and voice/video call alerts relayed safely without opening Lark/Feishu"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 400, 200, 400, 200, 600)
            setSound(soundUri, audioAttrs)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setShowBadge(true)
        }
        nm.createNotificationChannel(channel)
    }

    fun notifyUrgent(context: Context, alert: UrgentAlert) {
        ensureChannel(context)
        val nm = context.getSystemService(NotificationManager::class.java) ?: return

        // Tapping ONLY opens read-only AlertHistoryActivity inside DetoxOS (never Lark/Feishu)
        val openHistoryIntent = Intent(context, AlertHistoryActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val pi = PendingIntent.getActivity(
            context,
            alert.id.hashCode(),
            openHistoryIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val tag = if (alert.alertType == UrgentAlertType.CALL) "CALL" else "BUZZ"
        val displayTitle = "[${alert.sourceLabel} $tag] ${alert.title}".trim()
        val displayBody = alert.body.ifBlank { "Urgent ${tag.lowercase()} alert — check on your other phone" }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_urgent_alert)
            .setContentTitle(displayTitle)
            .setContentText(displayBody)
            .setStyle(NotificationCompat.BigTextStyle().bigText(displayBody))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(
                if (alert.alertType == UrgentAlertType.CALL) {
                    NotificationCompat.CATEGORY_CALL
                } else {
                    NotificationCompat.CATEGORY_ALARM
                }
            )
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .setVibrate(longArrayOf(0, 400, 200, 400, 200, 600))
            .build()

        val notifId = (alert.sourcePackage + ":" + alert.id).hashCode()
        nm.notify(notifId, notification)

        context.sendBroadcast(
            Intent(ACTION_ALERTS_UPDATED).setPackage(context.packageName)
        )
    }
}
