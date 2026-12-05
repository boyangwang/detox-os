package com.detoxos.model

import org.json.JSONObject

enum class UrgentAlertType {
    BUZZ,
    CALL;

    companion object {
        fun fromString(raw: String?): UrgentAlertType = when (raw?.uppercase()) {
            "CALL" -> CALL
            else -> BUZZ
        }
    }
}

data class UrgentAlert(
    val id: String,
    val timestampMs: Long,
    val sourcePackage: String,
    val sourceLabel: String,
    val alertType: UrgentAlertType,
    val title: String,
    val body: String,
    val channelId: String?,
    val unread: Boolean = true
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("timestampMs", timestampMs)
        put("sourcePackage", sourcePackage)
        put("sourceLabel", sourceLabel)
        put("alertType", alertType.name)
        put("title", title)
        put("body", body)
        put("channelId", channelId ?: JSONObject.NULL)
        put("unread", unread)
    }

    companion object {
        fun fromJson(obj: JSONObject): UrgentAlert = UrgentAlert(
            id = obj.getString("id"),
            timestampMs = obj.getLong("timestampMs"),
            sourcePackage = obj.getString("sourcePackage"),
            sourceLabel = obj.optString("sourceLabel", obj.getString("sourcePackage")),
            alertType = UrgentAlertType.fromString(obj.optString("alertType", "BUZZ")),
            title = obj.optString("title", ""),
            body = obj.optString("body", ""),
            channelId = if (obj.isNull("channelId")) null else obj.optString("channelId", "").ifEmpty { null },
            unread = obj.optBoolean("unread", true)
        )
    }
}
