package com.detoxos

import com.detoxos.browser.NavigationDecision
import com.detoxos.browser.UrlPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlPolicyTest {

    @Test
    fun validStartUrlsAcceptsHttpAndHttpsOnly() {
        assertTrue(UrlPolicy.isValidStartUrl("https://www.app.rekoop.asia/"))
        assertTrue(UrlPolicy.isValidStartUrl("https://claude.ai"))
        assertTrue(UrlPolicy.isValidStartUrl("http://localhost:3000"))
        assertFalse(UrlPolicy.isValidStartUrl("intent://youtube.com"))
        assertFalse(UrlPolicy.isValidStartUrl("file:///etc/passwd"))
        assertFalse(UrlPolicy.isValidStartUrl("not a url"))
    }

    @Test
    fun browserSchemesAllowWebAndBlockExternalAppIntents() {
        assertTrue(UrlPolicy.isAllowedBrowserScheme("https://accounts.google.com/o/oauth2"))
        assertTrue(UrlPolicy.isAllowedBrowserScheme("about:blank"))
        assertTrue(UrlPolicy.isAllowedBrowserScheme("blob:https://claude.ai/123"))
        assertFalse(UrlPolicy.isAllowedBrowserScheme("intent://scan/#Intent;scheme=zxing;end"))
        assertFalse(UrlPolicy.isAllowedBrowserScheme("market://details?id=com.google.android.youtube"))
    }

    @Test
    fun blockedHostsMatchExactAndSubdomainsWhenConfigured() {
        val blocked = listOf("youtube.com", "tiktok.com")
        assertTrue(UrlPolicy.isTopLevelHostBlocked("https://www.youtube.com/watch?v=1", blocked))
        assertTrue(UrlPolicy.isTopLevelHostBlocked("https://youtube.com", blocked))
        assertFalse(UrlPolicy.isTopLevelHostBlocked("https://notyoutube.com", blocked))
        assertFalse(UrlPolicy.isTopLevelHostBlocked("https://accounts.google.com", blocked))
        assertFalse(UrlPolicy.isTopLevelHostBlocked("https://www.app.rekoop.asia/", blocked))
        assertFalse(UrlPolicy.isTopLevelHostBlocked("https://www.youtube.com", emptyList()))
        assertEquals("accounts.google.com", UrlPolicy.extractHost("https://ACCOUNTS.Google.com/login"))
    }

    @Test
    fun parseIntentUriMetadataExtractsPackageAndDecodesFallbackUrl() {
        val intentUri =
            "intent://auth#Intent;scheme=https;package=com.google.android.gms;" +
                "S.browser_fallback_url=https%3A%2F%2Fwww.app.rekoop.asia%2Flogin;end"
        val meta = UrlPolicy.parseIntentUriMetadata(intentUri)
        assertEquals("com.google.android.gms", meta.explicitPackage)
        assertEquals("https://www.app.rekoop.asia/login", meta.fallbackUrl)

        val invalidFallback =
            "intent://evil#Intent;package=com.example.app;S.browser_fallback_url=file%3A%2F%2F%2Fetc%2Fpasswd;end"
        val metaInvalid = UrlPolicy.parseIntentUriMetadata(invalidFallback)
        assertEquals("com.example.app", metaInvalid.explicitPackage)
        assertNull(metaInvalid.fallbackUrl)
    }

    @Test
    fun decideNavigationAllowsAllowlistedIntentPackageAndFallsBackOrBlocksDisallowed() {
        val allowed = setOf("com.google.android.gms", "com.teslamotors.tesla")
        val blockedHosts = listOf("youtube.com")

        val gmsIntent =
            "intent://fido#Intent;scheme=https;package=com.google.android.gms;end"
        assertEquals(
            NavigationDecision.LaunchExternal(gmsIntent, "com.google.android.gms"),
            UrlPolicy.decideNavigation(gmsIntent, blockedHosts, allowed)
        )

        val disallowedWithFallback =
            "intent://open#Intent;scheme=https;package=com.google.android.youtube;" +
                "S.browser_fallback_url=https%3A%2F%2Fwww.app.rekoop.asia%2Fsso;end"
        assertEquals(
            NavigationDecision.LoadFallbackInBrowser("https://www.app.rekoop.asia/sso"),
            UrlPolicy.decideNavigation(disallowedWithFallback, blockedHosts, allowed)
        )

        val disallowedWithBlockedFallback =
            "intent://watch#Intent;scheme=https;package=com.google.android.youtube;" +
                "S.browser_fallback_url=https%3A%2F%2Fwww.youtube.com%2Fwatch%3Fv%3D1;end"
        assertEquals(
            NavigationDecision.Block("disallowed_intent_package:com.google.android.youtube"),
            UrlPolicy.decideNavigation(disallowedWithBlockedFallback, blockedHosts, allowed)
        )

        val implicitIntent =
            "intent://callback#Intent;scheme=rekoop;S.browser_fallback_url=https%3A%2F%2Fwww.app.rekoop.asia%2F;end"
        assertEquals(
            NavigationDecision.ResolveAndLaunchIfAllowed(implicitIntent, "https://www.app.rekoop.asia/"),
            UrlPolicy.decideNavigation(implicitIntent, blockedHosts, allowed)
        )
    }

    @Test
    fun decideNavigationAlwaysBlocksMarketJavascriptFileAndContentSchemesAndAllowsCustomAuthSchemesToResolve() {
        val allowed = setOf("com.google.android.gms")

        assertTrue(
            UrlPolicy.decideNavigation("market://details?id=com.ss.android.ugc.trill", emptyList(), allowed)
                is NavigationDecision.Block
        )
        assertTrue(
            UrlPolicy.decideNavigation("javascript:alert(1)", emptyList(), allowed)
                is NavigationDecision.Block
        )
        assertTrue(
            UrlPolicy.decideNavigation("file:///etc/hosts", emptyList(), allowed)
                is NavigationDecision.Block
        )
        assertTrue(
            UrlPolicy.decideNavigation("content://com.android.providers/test", emptyList(), allowed)
                is NavigationDecision.Block
        )

        assertEquals(
            NavigationDecision.ResolveAndLaunchIfAllowed("fido://passkey-auth", null),
            UrlPolicy.decideNavigation("fido://passkey-auth", emptyList(), allowed)
        )
        assertEquals(
            NavigationDecision.ResolveAndLaunchIfAllowed("tel:+6512345678", null),
            UrlPolicy.decideNavigation("tel:+6512345678", emptyList(), allowed)
        )
        assertEquals(
            NavigationDecision.ResolveAndLaunchIfAllowed("rekoop://oauth-callback?code=123", null),
            UrlPolicy.decideNavigation("rekoop://oauth-callback?code=123", emptyList(), allowed)
        )
        assertEquals(
            NavigationDecision.LoadInBrowser,
            UrlPolicy.decideNavigation("https://www.app.rekoop.asia/home", emptyList(), allowed)
        )
    }
}

