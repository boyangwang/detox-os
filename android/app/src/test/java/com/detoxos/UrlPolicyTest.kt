package com.detoxos

import com.detoxos.browser.UrlPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlPolicyTest {

    @Test
    fun validStartUrlsAcceptsHttpAndHttpsOnly() {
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
        assertFalse(UrlPolicy.isTopLevelHostBlocked("https://www.youtube.com", emptyList()))
        assertEquals("accounts.google.com", UrlPolicy.extractHost("https://ACCOUNTS.Google.com/login"))
    }
}
