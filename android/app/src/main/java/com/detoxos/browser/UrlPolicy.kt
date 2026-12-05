package com.detoxos.browser

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale

data class IntentUriInfo(
    val explicitPackage: String?,
    val fallbackUrl: String?
)

sealed class NavigationDecision {
    data object LoadInBrowser : NavigationDecision()
    data class LoadFallbackInBrowser(val fallbackUrl: String) : NavigationDecision()
    data class LaunchExternal(val uri: String, val explicitPackage: String) : NavigationDecision()
    data class ResolveAndLaunchIfAllowed(val uri: String, val fallbackUrl: String?) : NavigationDecision()
    data class Block(val reason: String) : NavigationDecision()
}

object UrlPolicy {
    private val ALLOWED_START_SCHEMES = setOf("http", "https")
    private val ALLOWED_BROWSER_SCHEMES = setOf("http", "https", "about", "blob", "data")
    private val ALWAYS_BLOCKED_SCHEMES = setOf("market", "javascript", "file", "content")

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
        val scheme = extractScheme(url) ?: return false
        return scheme in ALLOWED_BROWSER_SCHEMES
    }

    fun extractScheme(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val trimmed = url.trim()
        val colonIdx = trimmed.indexOf(':')
        if (colonIdx <= 0) return null
        return trimmed.substring(0, colonIdx).lowercase(Locale.US)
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

    fun parseIntentUriMetadata(uri: String?): IntentUriInfo {
        if (uri.isNullOrBlank()) return IntentUriInfo(null, null)
        val markerIdx = uri.indexOf("#Intent;", ignoreCase = true)
        if (markerIdx < 0) return IntentUriInfo(null, null)

        val fragment = uri.substring(markerIdx + "#Intent;".length)
        var explicitPackage: String? = null
        var fallbackUrl: String? = null

        for (rawPart in fragment.split(';')) {
            val part = rawPart.trim()
            if (part.isEmpty() || part == "end") continue
            when {
                part.startsWith("package=") -> {
                    explicitPackage = part.removePrefix("package=").trim().ifEmpty { null }
                }
                part.startsWith("S.browser_fallback_url=") -> {
                    val encoded = part.removePrefix("S.browser_fallback_url=").trim()
                    val decoded = runCatching {
                        URLDecoder.decode(encoded, StandardCharsets.UTF_8.name())
                    }.getOrNull()
                    if (isValidStartUrl(decoded)) {
                        fallbackUrl = decoded
                    }
                }
            }
        }
        return IntentUriInfo(explicitPackage = explicitPackage, fallbackUrl = fallbackUrl)
    }

    fun decideNavigation(
        uri: String?,
        blockedTopLevelHosts: List<String>,
        allowedExternalPackages: Set<String>
    ): NavigationDecision {
        if (uri.isNullOrBlank()) return NavigationDecision.Block("empty_uri")
        val trimmed = uri.trim()
        val scheme = extractScheme(trimmed) ?: return NavigationDecision.Block("missing_scheme")

        if (scheme in ALLOWED_BROWSER_SCHEMES) {
            return if (isTopLevelHostBlocked(trimmed, blockedTopLevelHosts)) {
                NavigationDecision.Block("blocked_host")
            } else {
                NavigationDecision.LoadInBrowser
            }
        }

        if (scheme in ALWAYS_BLOCKED_SCHEMES) {
            return NavigationDecision.Block("blocked_scheme:$scheme")
        }

        if (scheme == "intent") {
            val meta = parseIntentUriMetadata(trimmed)
            val fallback = meta.fallbackUrl?.takeUnless { isTopLevelHostBlocked(it, blockedTopLevelHosts) }
            val explicitPkg = meta.explicitPackage
            if (explicitPkg != null) {
                return if (explicitPkg in allowedExternalPackages) {
                    NavigationDecision.LaunchExternal(trimmed, explicitPkg)
                } else if (fallback != null) {
                    NavigationDecision.LoadFallbackInBrowser(fallback)
                } else {
                    NavigationDecision.Block("disallowed_intent_package:$explicitPkg")
                }
            }
            return NavigationDecision.ResolveAndLaunchIfAllowed(trimmed, fallback)
        }

        // Other deep-link / auth / system schemes (e.g. tel:, sms:, mailto:, fido:, tesla://, etc.)
        return NavigationDecision.ResolveAndLaunchIfAllowed(trimmed, fallbackUrl = null)
    }
}
