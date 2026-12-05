package com.detoxos.model

import org.json.JSONArray
import org.json.JSONObject

data class DefaultUtilities(
    val calculator: Boolean = true,
    val camera: Boolean = true,
    val sms: Boolean = true,
    val phone: Boolean = true,
    val contacts: Boolean = true,
    val maps: Boolean = true
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("calculator", calculator)
        put("camera", camera)
        put("sms", sms)
        put("phone", phone)
        put("contacts", contacts)
        put("maps", maps)
    }

    companion object {
        fun fromJson(obj: JSONObject?): DefaultUtilities {
            if (obj == null) return DefaultUtilities()
            return DefaultUtilities(
                calculator = obj.optBoolean("calculator", true),
                camera = obj.optBoolean("camera", true),
                sms = obj.optBoolean("sms", true),
                phone = obj.optBoolean("phone", true),
                contacts = obj.optBoolean("contacts", true),
                maps = obj.optBoolean("maps", true)
            )
        }
    }
}

data class AllowedApp(
    val packageName: String,
    val label: String? = null
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("packageName", packageName)
        if (!label.isNullOrBlank()) {
            put("label", label)
        }
    }

    companion object {
        fun fromJson(obj: JSONObject): AllowedApp {
            val pkg = obj.getString("packageName").trim()
            require(pkg.isNotEmpty()) { "allowedApps.packageName cannot be blank" }
            val lbl = if (obj.has("label") && !obj.isNull("label")) {
                obj.getString("label").trim().ifEmpty { null }
            } else {
                null
            }
            return AllowedApp(packageName = pkg, label = lbl)
        }
    }
}

data class AllowedWebsite(
    val id: String,
    val label: String,
    val url: String,
    val blockedTopLevelHosts: List<String> = emptyList()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("label", label)
        put("url", url)
        put("blockedTopLevelHosts", JSONArray(blockedTopLevelHosts))
    }

    companion object {
        fun fromJson(obj: JSONObject): AllowedWebsite {
            val url = obj.getString("url").trim()
            val label = obj.getString("label").trim()
            val id = obj.optString("id", "").trim().ifEmpty {
                label.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
            }
            require(url.startsWith("https://") || url.startsWith("http://")) {
                "allowedWebsites.url must start with http:// or https://"
            }
            require(label.isNotEmpty()) { "allowedWebsites.label cannot be blank" }
            val blocked = obj.optJSONArray("blockedTopLevelHosts").toStringList()
            return AllowedWebsite(
                id = id.ifEmpty { "site" },
                label = label,
                url = url,
                blockedTopLevelHosts = blocked
            )
        }
    }
}

data class NotificationOnlyAppRule(
    val packageName: String,
    val label: String,
    val allowCallNotifications: Boolean = true,
    val allowedChannelIdRegexes: List<String> = DEFAULT_CHANNEL_REGEXES,
    val allowedTextRegexes: List<String> = DEFAULT_TEXT_REGEXES,
    val alwaysCancelOriginal: Boolean = true,
    val repostAsDetoxAlert: Boolean = true,
    val dedupWindowSeconds: Int = 10
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("packageName", packageName)
        put("label", label)
        put("allowCallNotifications", allowCallNotifications)
        put("allowedChannelIdRegexes", JSONArray(allowedChannelIdRegexes))
        put("allowedTextRegexes", JSONArray(allowedTextRegexes))
        put("alwaysCancelOriginal", alwaysCancelOriginal)
        put("repostAsDetoxAlert", repostAsDetoxAlert)
        put("dedupWindowSeconds", dedupWindowSeconds)
    }

    companion object {
        val DEFAULT_CHANNEL_REGEXES = listOf(
            "buzz",
            "urgent",
            "ding",
            "call",
            "voip",
            "vc",
            "ring",
            "video",
            "audio",
            "meeting",
            "加急",
            "紧急",
            "通话",
            "语音",
            "视频",
            "来电"
        )

        val DEFAULT_TEXT_REGEXES = listOf(
            "\\bbuzz(ed)?\\b",
            "buzzed you",
            "\\[buzz\\]",
            "^buzz[:\\s]",
            "urgent alert",
            "incoming (voice |video |audio )?call",
            "voice call",
            "video call",
            "audio call",
            "is calling you",
            "invited you to (a )?(voice |video |audio )?call",
            "加急",
            "向你发送了加急",
            "\\[加急\\]",
            "语音通话",
            "视频通话",
            "邀请你.*通话",
            "来电"
        )

        fun fromJson(obj: JSONObject): NotificationOnlyAppRule {
            val pkg = obj.getString("packageName").trim()
            require(pkg.isNotEmpty()) { "notificationOnlyApps.packageName cannot be blank" }
            val lbl = obj.optString("label", pkg).trim().ifEmpty { pkg }
            val channels = if (obj.has("allowedChannelIdRegexes")) {
                obj.optJSONArray("allowedChannelIdRegexes").toStringList()
            } else {
                DEFAULT_CHANNEL_REGEXES
            }
            val texts = if (obj.has("allowedTextRegexes")) {
                obj.optJSONArray("allowedTextRegexes").toStringList()
            } else {
                DEFAULT_TEXT_REGEXES
            }
            return NotificationOnlyAppRule(
                packageName = pkg,
                label = lbl,
                allowCallNotifications = obj.optBoolean("allowCallNotifications", true),
                allowedChannelIdRegexes = channels,
                allowedTextRegexes = texts,
                alwaysCancelOriginal = obj.optBoolean("alwaysCancelOriginal", true),
                repostAsDetoxAlert = obj.optBoolean("repostAsDetoxAlert", true),
                dedupWindowSeconds = obj.optInt("dedupWindowSeconds", 10).coerceAtLeast(0)
            )
        }
    }
}

data class LockOptions(
    val useLockTaskMode: Boolean = true,
    val useAccessibilityGuard: Boolean = true,
    val hideUnallowedLauncherApps: Boolean = true,
    val allowChromeCustomTabs: Boolean = true,
    val blockUsbDebugging: Boolean = false,
    val enableNotificationsInLockTask: Boolean = true,
    val enableOverviewRecentsInLockTask: Boolean = true,
    val frpGoogleAccountIds: List<String> = emptyList(),
    val extraSystemLockTaskPackages: List<String> = emptyList()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("useLockTaskMode", useLockTaskMode)
        put("useAccessibilityGuard", useAccessibilityGuard)
        put("hideUnallowedLauncherApps", hideUnallowedLauncherApps)
        put("allowChromeCustomTabs", allowChromeCustomTabs)
        put("blockUsbDebugging", blockUsbDebugging)
        put("enableNotificationsInLockTask", enableNotificationsInLockTask)
        put("enableOverviewRecentsInLockTask", enableOverviewRecentsInLockTask)
        put("frpGoogleAccountIds", JSONArray(frpGoogleAccountIds))
        put("extraSystemLockTaskPackages", JSONArray(extraSystemLockTaskPackages))
    }

    companion object {
        fun fromJson(obj: JSONObject?): LockOptions {
            if (obj == null) return LockOptions()
            return LockOptions(
                useLockTaskMode = obj.optBoolean("useLockTaskMode", true),
                useAccessibilityGuard = obj.optBoolean("useAccessibilityGuard", true),
                hideUnallowedLauncherApps = obj.optBoolean("hideUnallowedLauncherApps", true),
                allowChromeCustomTabs = obj.optBoolean("allowChromeCustomTabs", true),
                blockUsbDebugging = obj.optBoolean("blockUsbDebugging", false),
                enableNotificationsInLockTask = obj.optBoolean("enableNotificationsInLockTask", true),
                enableOverviewRecentsInLockTask = obj.optBoolean("enableOverviewRecentsInLockTask", true),
                frpGoogleAccountIds = obj.optJSONArray("frpGoogleAccountIds").toStringList(),
                extraSystemLockTaskPackages = obj.optJSONArray("extraSystemLockTaskPackages").toStringList()
            )
        }
    }
}

data class DetoxPolicy(
    val schemaVersion: Int = 1,
    val deviceName: String = "My Detox Phone",
    val defaultUtilities: DefaultUtilities = DefaultUtilities(),
    val allowedApps: List<AllowedApp> = emptyList(),
    val allowedWebsites: List<AllowedWebsite> = emptyList(),
    val notificationOnlyApps: List<NotificationOnlyAppRule> = defaultNotificationOnlyRules(),
    val lockOptions: LockOptions = LockOptions()
) {
    fun toJsonString(indentSpaces: Int = 2): String = toJson().toString(indentSpaces)

    fun toJson(): JSONObject = JSONObject().apply {
        put("schemaVersion", schemaVersion)
        put("deviceName", deviceName)
        put("defaultUtilities", defaultUtilities.toJson())
        put("allowedApps", JSONArray().apply { allowedApps.forEach { put(it.toJson()) } })
        put("allowedWebsites", JSONArray().apply { allowedWebsites.forEach { put(it.toJson()) } })
        put("notificationOnlyApps", JSONArray().apply { notificationOnlyApps.forEach { put(it.toJson()) } })
        put("lockOptions", lockOptions.toJson())
    }

    companion object {
        const val LARK_INTERNATIONAL_PACKAGE = "com.larksuite.suite"
        const val FEISHU_PACKAGE = "com.ss.android.lark"

        fun defaultNotificationOnlyRules(): List<NotificationOnlyAppRule> = listOf(
            NotificationOnlyAppRule(
                packageName = LARK_INTERNATIONAL_PACKAGE,
                label = "Lark"
            ),
            NotificationOnlyAppRule(
                packageName = FEISHU_PACKAGE,
                label = "Feishu"
            )
        )

        fun defaultPolicy(): DetoxPolicy = DetoxPolicy(
            schemaVersion = 1,
            deviceName = "My Detox Phone",
            defaultUtilities = DefaultUtilities(),
            allowedApps = emptyList(),
            allowedWebsites = emptyList(),
            notificationOnlyApps = defaultNotificationOnlyRules(),
            lockOptions = LockOptions()
        )

        fun fromJsonString(raw: String): DetoxPolicy {
            val root = JSONObject(raw)
            val schemaVersion = root.optInt("schemaVersion", 1)
            require(schemaVersion == 1) { "Unsupported schemaVersion: $schemaVersion" }

            val deviceName = root.optString("deviceName", "My Detox Phone").trim().ifEmpty { "My Detox Phone" }
            val utilities = DefaultUtilities.fromJson(root.optJSONObject("defaultUtilities"))

            val appsArray = root.optJSONArray("allowedApps")
            val apps = buildList {
                if (appsArray != null) {
                    for (i in 0 until appsArray.length()) {
                        add(AllowedApp.fromJson(appsArray.getJSONObject(i)))
                    }
                }
            }

            val sitesArray = root.optJSONArray("allowedWebsites")
            val sites = buildList {
                if (sitesArray != null) {
                    for (i in 0 until sitesArray.length()) {
                        add(AllowedWebsite.fromJson(sitesArray.getJSONObject(i)))
                    }
                }
            }

            val notifRules = if (root.has("notificationOnlyApps")) {
                val arr = root.optJSONArray("notificationOnlyApps")
                buildList {
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            add(NotificationOnlyAppRule.fromJson(arr.getJSONObject(i)))
                        }
                    }
                }
            } else {
                defaultNotificationOnlyRules()
            }

            val lockOptions = LockOptions.fromJson(root.optJSONObject("lockOptions"))

            return DetoxPolicy(
                schemaVersion = schemaVersion,
                deviceName = deviceName,
                defaultUtilities = utilities,
                allowedApps = apps,
                allowedWebsites = sites,
                notificationOnlyApps = notifRules,
                lockOptions = lockOptions
            )
        }
    }
}

private fun JSONArray?.toStringList(): List<String> {
    if (this == null) return emptyList()
    val result = mutableListOf<String>()
    for (i in 0 until length()) {
        val item = optString(i, "").trim()
        if (item.isNotEmpty()) {
            result.add(item)
        }
    }
    return result
}
