package com.detoxos

import com.detoxos.dpc.ResolvedUtility
import com.detoxos.dpc.UtilityResolver
import com.detoxos.model.AllowedApp
import com.detoxos.model.AllowedWebsite
import com.detoxos.model.DetoxPolicy
import com.detoxos.ui.LauncherItem
import com.detoxos.ui.LauncherItemBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherItemBuilderTest {

    private val utilities = listOf(
        ResolvedUtility(UtilityResolver.KEY_PHONE, "Phone", "com.google.android.dialer"),
        ResolvedUtility(UtilityResolver.KEY_SMS, "Messages", "com.google.android.apps.messaging"),
        ResolvedUtility(UtilityResolver.KEY_CAMERA, "Camera", "com.android.camera"),
        ResolvedUtility(UtilityResolver.KEY_CALCULATOR, "Calculator", "com.miui.calculator"),
        ResolvedUtility(UtilityResolver.KEY_CONTACTS, "Contacts", "com.google.android.contacts"),
        ResolvedUtility(UtilityResolver.KEY_MAPS, "Maps", "com.google.android.apps.maps")
    )

    private val fullUserPolicy = DetoxPolicy.defaultPolicy().copy(
        allowedApps = listOf(
            AllowedApp("com.teslamotors.tesla", "Tesla"),
            AllowedApp("com.innovatise.fitnessfirst", "Fitness First Asia"),
            AllowedApp("com.flg.kubofitapp.ff", "Fitness First"),
            AllowedApp("com.openai.chatgpt", "ChatGPT"),
            AllowedApp("ai.x.grok", "Grok"),
            AllowedApp("ai.x.grok.bot", "Grok Bot"),
            AllowedApp("com.google.android.apps.bard", "Gemini"),
            AllowedApp("com.anthropic.claude", "Claude"),
            AllowedApp("com.google.android.apps.maps", "Google Maps"),
            // Even if misconfigured in allowedApps, notification-only packages must never appear on launcher.
            AllowedApp(DetoxPolicy.LARK_INTERNATIONAL_PACKAGE, "Lark"),
            AllowedApp(DetoxPolicy.FEISHU_PACKAGE, "Feishu")
        ),
        allowedWebsites = listOf(
            AllowedWebsite(
                id = "rekoop-asia",
                label = "REKOOP Asia",
                url = "https://www.app.rekoop.asia/"
            )
        )
    )

    @Test
    fun buildsMinimalListWithDeduplicatedMapsNoLarkFeishuAndRekoopWebsite() {
        val installed = setOf(
            "com.teslamotors.tesla",
            "com.innovatise.fitnessfirst",
            "com.openai.chatgpt",
            "ai.x.grok",
            "ai.x.grok.bot",
            "com.google.android.apps.bard",
            "com.anthropic.claude",
            "com.google.android.apps.maps"
        )

        val items = LauncherItemBuilder.build(
            policy = fullUserPolicy,
            resolvedUtilities = utilities,
            showUninstalledHints = false,
            isPackageInstalled = { it in installed },
            resolveAppLabel = { null }
        )

        val appEntries = items.filterIsInstance<LauncherItem.AppEntry>()
        val packages = appEntries.map { it.packageName }

        assertFalse(DetoxPolicy.LARK_INTERNATIONAL_PACKAGE in packages)
        assertFalse(DetoxPolicy.FEISHU_PACKAGE in packages)
        assertEquals(1, packages.count { it == "com.google.android.apps.maps" })
        assertTrue("com.teslamotors.tesla" in packages)
        assertTrue("com.innovatise.fitnessfirst" in packages)
        assertFalse("com.flg.kubofitapp.ff" in packages)
        assertTrue("com.openai.chatgpt" in packages)
        assertTrue("ai.x.grok" in packages)
        assertTrue("ai.x.grok.bot" in packages)
        assertTrue("com.google.android.apps.bard" in packages)
        assertTrue("com.anthropic.claude" in packages)

        val webEntries = items.filterIsInstance<LauncherItem.WebsiteEntry>()
        assertEquals(1, webEntries.size)
        assertEquals("https://www.app.rekoop.asia/", webEntries.first().site.url)
        assertEquals("REKOOP Asia", webEntries.first().site.label)
    }

    @Test
    fun showsUninstalledHintOnlyWhenUnlockedOrSetupMode() {
        val installed = setOf("com.teslamotors.tesla")

        val unlockedItems = LauncherItemBuilder.build(
            policy = fullUserPolicy,
            resolvedUtilities = utilities,
            showUninstalledHints = true,
            isPackageInstalled = { it in installed },
            resolveAppLabel = { null }
        ).filterIsInstance<LauncherItem.AppEntry>()

        val fitnessHint = unlockedItems.firstOrNull { it.packageName == "com.innovatise.fitnessfirst" }
        assertTrue(fitnessHint != null)
        assertFalse(fitnessHint!!.installed)
        assertTrue(fitnessHint.label.endsWith("(not installed)"))
    }
}
