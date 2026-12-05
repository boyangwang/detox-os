package com.detoxos.storage

import android.content.Context
import android.content.SharedPreferences
import com.detoxos.model.NotificationDebugEvent
import com.detoxos.model.UrgentAlert
import org.json.JSONArray

class AlertHistoryStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun addAlert(alert: UrgentAlert) {
        val current = getAlerts().toMutableList()
        current.add(0, alert)
        val trimmed = if (current.size > MAX_ALERTS) current.subList(0, MAX_ALERTS) else current
        saveAlerts(trimmed)
    }

    @Synchronized
    fun getAlerts(): List<UrgentAlert> {
        val raw = prefs.getString(KEY_ALERTS_JSON, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    add(UrgentAlert.fromJson(arr.getJSONObject(i)))
                }
            }
        }.getOrElse { emptyList() }
    }

    @Synchronized
    fun getUnreadCount(): Int = getAlerts().count { it.unread }

    @Synchronized
    fun markAllRead() {
        val updated = getAlerts().map { if (it.unread) it.copy(unread = false) else it }
        saveAlerts(updated)
    }

    @Synchronized
    fun clearAlerts() {
        prefs.edit().remove(KEY_ALERTS_JSON).apply()
    }

    @Synchronized
    fun shouldDeduplicate(
        sourcePackage: String,
        title: String,
        body: String,
        windowSeconds: Int,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (windowSeconds <= 0) return false
        val cutoff = nowMs - (windowSeconds * 1000L)
        return getAlerts().any { existing ->
            existing.timestampMs >= cutoff &&
                existing.sourcePackage == sourcePackage &&
                existing.title == title &&
                existing.body == body
        }
    }

    @Synchronized
    fun addDebugEvent(event: NotificationDebugEvent) {
        val current = getDebugEvents().toMutableList()
        current.add(0, event)
        val trimmed = if (current.size > MAX_DEBUG_EVENTS) current.subList(0, MAX_DEBUG_EVENTS) else current
        val arr = JSONArray()
        trimmed.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_DEBUG_EVENTS_JSON, arr.toString()).apply()
    }

    @Synchronized
    fun getDebugEvents(): List<NotificationDebugEvent> {
        val raw = prefs.getString(KEY_DEBUG_EVENTS_JSON, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    add(NotificationDebugEvent.fromJson(arr.getJSONObject(i)))
                }
            }
        }.getOrElse { emptyList() }
    }

    @Synchronized
    fun clearDebugEvents() {
        prefs.edit().remove(KEY_DEBUG_EVENTS_JSON).apply()
    }

    private fun saveAlerts(alerts: List<UrgentAlert>) {
        val arr = JSONArray()
        alerts.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_ALERTS_JSON, arr.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "detox_alert_history_prefs"
        private const val KEY_ALERTS_JSON = "urgent_alerts_json"
        private const val KEY_DEBUG_EVENTS_JSON = "debug_events_json"
        private const val MAX_ALERTS = 100
        private const val MAX_DEBUG_EVENTS = 50
    }
}
