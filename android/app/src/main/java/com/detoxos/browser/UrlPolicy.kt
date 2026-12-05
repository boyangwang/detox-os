package com.detoxos.browser

import java.net.URI
import java.util.Locale

object UrlPolicy {
    private val ALLOWED_START_SCHEMES = setOf("http", "https")
    private val ALLOWED_BROWSER_SCHEMES = setOf("http", "https", "about", "blob", "data")

    fun isValidStartUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return runCatching {
            val uri = URI(url.trim())
            val scheme = uri.scheme?.lowercase(Locale.US) ?: return false
            val host = uri.host ?: return false
            scheme in ALLOWED_START_SCHEMES && host.isNotBlank()
        }.getOrElse { false }
    }

    fun isAllowedBrowserScheme(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val trimmed = url.trim()
        val colonIdx = trimmed.indexOf(':')
        if (colonIdx <= 0) return false
        val scheme = trimmed.substring(0, colonIdx).lowercase(Locale.US)
        return scheme in ALLOWED_BROWSER_SCHEMES
    }

    fun extractHost(url: String?): String? {
        if (url.isNullOrBlank()) return null
        return runCatching {
            URI(url.trim()).host?.lowercase(Locale.US)?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    fun isTopLevelHostBlocked(url: String?, blockedTopLevelHosts: List<String>): Boolean {
        if (blockedTopLevelHosts.isEmpty()) return false
        val host = extractHost(url) ?: return false
        return blockedTopLevelHosts.any { rawBlocked ->
            val blocked = rawBlocked.trim().lowercase(Locale.US).trimStart('.')
            blocked.isNotEmpty() && (host == blocked || host.endsWith(".$blocked"))
        }
    }
}
