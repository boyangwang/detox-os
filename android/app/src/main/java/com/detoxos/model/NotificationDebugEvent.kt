package com.detoxos.model

import org.json.JSONObject

data class NotificationDebugEvent(
    val timestampMs: Long,
    val packageName: String,
    val channelId: String?,
    val channelName: String?,
    val category: String?,
    val hasFullScreenIntent: Boolean,
    val isForegroundService: Boolean,
    val titlePreview: String,
    val textPreview: String,
    val decision: String,
    val matchedReason: String
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("timestampMs", timestampMs)
        put("packageName", packageName)
        put("channelId", channelId ?: JSONObject.NULL)
        put("channelName", channelName ?: JSONObject.NULL)
        put("category", category ?: JSONObject.NULL)
        put("hasFullScreenIntent", hasFullScreenIntent)
        put("isForegroundService", isForegroundService)
        put("titlePreview", titlePreview)
        put("textPreview", textPreview)
        put("decision", decision)
        put("matchedReason", matchedReason)
    }

    companion object {
        fun fromJson(obj: JSONObject): NotificationDebugEvent = NotificationDebugEvent(
            timestampMs = obj.getLong("timestampMs"),
            packageName = obj.getString("packageName"),
            channelId = if (obj.isNull("channelId")) null else obj.optString("channelId", "").ifEmpty { null },
            channelName = if (obj.isNull("channelName")) null else obj.optString("channelName", "").ifEmpty { null },
            category = if (obj.isNull("category")) null else obj.optString("category", "").ifEmpty { null },
            hasFullScreenIntent = obj.optBoolean("hasFullScreenIntent", false),
            isForegroundService = obj.optBoolean("isForegroundService", false),
            titlePreview = obj.optString("titlePreview", ""),
            textPreview = obj.optString("textPreview", ""),
            decision = obj.optString("decision", ""),
            matchedReason = obj.optString("matchedReason", "")
        )
    }
}
