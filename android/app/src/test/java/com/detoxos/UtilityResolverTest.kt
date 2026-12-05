package com.detoxos

import com.detoxos.dpc.UtilityResolver
import com.detoxos.model.AllowedApp
import com.detoxos.model.DetoxPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UtilityResolverTest {

    private val userAllowedApps = listOf(
        AllowedApp("com.teslamotors.tesla", "Tesla"),
        AllowedApp("com.innovatise.fitnessfirst", "Fitness First Asia"),
        AllowedApp("com.flg.kubofitapp.ff", "Fitness First"),
        AllowedApp("com.openai.chatgpt", "ChatGPT"),
        AllowedApp("ai.x.grok", "Grok"),
        AllowedApp("ai.x.grok.bot", "Grok Bot"),
        AllowedApp("com.google.android.apps.bard", "Gemini"),
        AllowedApp("com.anthropic.claude", "Claude"),
        AllowedApp("com.google.android.apps.maps", "Google Maps")
    )

    private val samplePolicy = DetoxPolicy.defaultPolicy().copy(
        allowedApps = userAllowedApps
    )
    private val sampleUtilities = setOf(
        "com.google.android.dialer",
        "com.google.android.apps.messaging",
        "com.android.camera",
        "com.miui.calculator",
        "com.android.contacts",
        "com.google.android.apps.maps"
    )

    @Test
    fun protectedPackagesKeepUserAllowlistGeminiCompanionLarkFeishuPlayStoreGmsWebViewAndImeUnhidden() {
        val protectedPkgs = UtilityResolver.buildProtectedPackages(
            policy = samplePolicy,
            resolvedUtilityPackages = sampleUtilities,
            activeImePackage = "com.google.android.inputmethod.latin"
        )

        for (app in userAllowedApps) {
            assertTrue("Expected ${app.packageName} in protectedPkgs", app.packageName in protectedPkgs)
        }
        assertTrue("com.google.android.googlequicksearchbox" in protectedPkgs)
        assertTrue(DetoxPolicy.LARK_INTERNATIONAL_PACKAGE in protectedPkgs)
        assertTrue(DetoxPolicy.FEISHU_PACKAGE in protectedPkgs)
        assertTrue("com.android.vending" in protectedPkgs)
        assertTrue("com.google.android.gms" in protectedPkgs)
        assertTrue("com.google.android.webview" in protectedPkgs)
        assertTrue("com.google.android.inputmethod.latin" in protectedPkgs)
        assertTrue("com.android.chrome" in protectedPkgs)
        for (helperPkg in UtilityResolver.OS_INTERACTION_HELPER_PACKAGES) {
            assertTrue("Expected $helperPkg in protectedPkgs", helperPkg in protectedPkgs)
        }
        assertFalse("com.google.android.youtube" in protectedPkgs)
        assertFalse("com.mi.globalbrowser" in protectedPkgs)
    }

    @Test
    fun expandRuntimeDependenciesIncludesGoogleAppOnlyWhenGeminiAllowed() {
        val withGemini = UtilityResolver.expandRuntimeDependencies(
            setOf("com.teslamotors.tesla", "com.google.android.apps.bard")
        )
        assertTrue("com.google.android.googlequicksearchbox" in withGemini)

        val withoutGemini = UtilityResolver.expandRuntimeDependencies(
            setOf("com.teslamotors.tesla", "com.openai.chatgpt")
        )
        assertFalse("com.google.android.googlequicksearchbox" in withoutGemini)
    }

    @Test
    fun lockTaskAndAccessibilityGuardAllowUserAppsPlusGeminiCompanionAndBlockLarkFeishuPlayStoreSettingsAndBrowsers() {
        val lockTaskPkgs = UtilityResolver.buildLockTaskPackages(
            policy = samplePolicy,
            resolvedUtilityPackages = sampleUtilities
        )
        val guardAllowed = UtilityResolver.buildAccessibilityAllowedPackages(
            policy = samplePolicy,
            resolvedUtilityPackages = sampleUtilities,
            activeImePackage = "com.google.android.inputmethod.latin"
        )

        assertTrue("com.detoxos" in lockTaskPkgs)
        for (app in userAllowedApps) {
            assertTrue("Expected ${app.packageName} in lockTaskPkgs", app.packageName in lockTaskPkgs)
            assertTrue("Expected ${app.packageName} in guardAllowed", app.packageName in guardAllowed)
        }
        assertTrue("com.google.android.gms" in lockTaskPkgs)
        assertTrue("com.miui.calculator" in lockTaskPkgs)
        assertTrue("com.google.android.googlequicksearchbox" in lockTaskPkgs)
        assertTrue("com.google.android.googlequicksearchbox" in guardAllowed)

        assertFalse(DetoxPolicy.LARK_INTERNATIONAL_PACKAGE in lockTaskPkgs)
        assertFalse(DetoxPolicy.FEISHU_PACKAGE in lockTaskPkgs)
        assertFalse("com.android.vending" in lockTaskPkgs)
        assertFalse("com.android.settings" in lockTaskPkgs)
        assertTrue("com.android.chrome" in lockTaskPkgs)
        assertFalse("com.mi.globalbrowser" in lockTaskPkgs)
        assertFalse("com.android.browser" in lockTaskPkgs)
        for (helperPkg in UtilityResolver.OS_INTERACTION_HELPER_PACKAGES) {
            assertTrue("Expected $helperPkg in lockTaskPkgs", helperPkg in lockTaskPkgs)
            assertTrue("Expected $helperPkg in guardAllowed", helperPkg in guardAllowed)
        }

        assertFalse(DetoxPolicy.LARK_INTERNATIONAL_PACKAGE in guardAllowed)
        assertFalse(DetoxPolicy.FEISHU_PACKAGE in guardAllowed)
        assertFalse("com.android.vending" in guardAllowed)
        assertFalse("com.android.settings" in guardAllowed)
        assertFalse("com.mi.globalbrowser" in guardAllowed)
        assertFalse("com.android.browser" in guardAllowed)
        assertFalse("com.android.chrome" in guardAllowed)
        assertTrue("com.android.systemui" in guardAllowed)
        assertTrue("com.google.android.inputmethod.latin" in guardAllowed)
    }

    @Test
    fun disablingChromeCustomTabsExcludesChromeFromProtectedLockTaskAndGuard() {
        val strictPolicy = samplePolicy.copy(
            lockOptions = samplePolicy.lockOptions.copy(allowChromeCustomTabs = false)
        )
        val protectedPkgs = UtilityResolver.buildProtectedPackages(
            policy = strictPolicy,
            resolvedUtilityPackages = sampleUtilities,
            activeImePackage = "com.google.android.inputmethod.latin"
        )
        val lockTaskPkgs = UtilityResolver.buildLockTaskPackages(
            policy = strictPolicy,
            resolvedUtilityPackages = sampleUtilities
        )
        val guardAllowed = UtilityResolver.buildAccessibilityAllowedPackages(
            policy = strictPolicy,
            resolvedUtilityPackages = sampleUtilities,
            activeImePackage = "com.google.android.inputmethod.latin"
        )

        assertFalse("com.android.chrome" in protectedPkgs)
        assertFalse("com.android.chrome" in lockTaskPkgs)
        assertFalse("com.android.chrome" in guardAllowed)
    }
}

