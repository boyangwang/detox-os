package com.detoxos

import com.detoxos.dpc.UtilityResolver
import com.detoxos.model.AllowedApp
import com.detoxos.model.DetoxPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UtilityResolverTest {

    private val samplePolicy = DetoxPolicy.defaultPolicy().copy(
        allowedApps = listOf(AllowedApp("com.teslamotors.tesla", "Tesla"))
    )
    private val sampleUtilities = setOf(
        "com.google.android.dialer",
        "com.google.android.apps.messaging",
        "com.android.camera",
        "com.miui.calculator",
        "com.google.android.apps.maps"
    )

    @Test
    fun protectedPackagesKeepLarkFeishuPlayStoreGmsWebViewAndImeUnhidden() {
        val protectedPkgs = UtilityResolver.buildProtectedPackages(
            policy = samplePolicy,
            resolvedUtilityPackages = sampleUtilities,
            activeImePackage = "com.google.android.inputmethod.latin"
        )

        assertTrue(DetoxPolicy.LARK_INTERNATIONAL_PACKAGE in protectedPkgs)
        assertTrue(DetoxPolicy.FEISHU_PACKAGE in protectedPkgs)
        assertTrue("com.teslamotors.tesla" in protectedPkgs)
        assertTrue("com.android.vending" in protectedPkgs)
        assertTrue("com.google.android.gms" in protectedPkgs)
        assertTrue("com.google.android.webview" in protectedPkgs)
        assertTrue("com.google.android.inputmethod.latin" in protectedPkgs)
        assertFalse("com.google.android.youtube" in protectedPkgs)
        assertFalse("com.android.chrome" in protectedPkgs)
    }

    @Test
    fun lockTaskAndAccessibilityGuardBlockLarkFeishuPlayStoreSettingsAndBrowsers() {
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
        assertTrue("com.teslamotors.tesla" in lockTaskPkgs)
        assertTrue("com.google.android.gms" in lockTaskPkgs)
        assertTrue("com.miui.calculator" in lockTaskPkgs)

        assertFalse(DetoxPolicy.LARK_INTERNATIONAL_PACKAGE in lockTaskPkgs)
        assertFalse(DetoxPolicy.FEISHU_PACKAGE in lockTaskPkgs)
        assertFalse("com.android.vending" in lockTaskPkgs)
        assertFalse("com.android.settings" in lockTaskPkgs)
        assertFalse("com.android.chrome" in lockTaskPkgs)
        assertFalse("com.mi.globalbrowser" in lockTaskPkgs)

        assertFalse(DetoxPolicy.LARK_INTERNATIONAL_PACKAGE in guardAllowed)
        assertFalse(DetoxPolicy.FEISHU_PACKAGE in guardAllowed)
        assertFalse("com.android.vending" in guardAllowed)
        assertFalse("com.android.settings" in guardAllowed)
        assertTrue("com.android.systemui" in guardAllowed)
        assertTrue("com.google.android.inputmethod.latin" in guardAllowed)
    }
}
