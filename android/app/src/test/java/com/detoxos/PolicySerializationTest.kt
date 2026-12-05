package com.detoxos

import com.detoxos.model.AllowedApp
import com.detoxos.model.AllowedWebsite
import com.detoxos.model.DefaultUtilities
import com.detoxos.model.DetoxPolicy
import com.detoxos.model.LockOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicySerializationTest {

    @Test
    fun roundTripSerializationPreservesAllFields() {
        val original = DetoxPolicy(
            schemaVersion = 1,
            deviceName = "Pixel Detox",
            defaultUtilities = DefaultUtilities(
                calculator = true,
                camera = true,
                sms = true,
                phone = true,
                contacts = true,
                maps = true
            ),
            allowedApps = listOf(
                AllowedApp("com.teslamotors.tesla", "Tesla"),
                AllowedApp("com.openai.chatgpt", null)
            ),
            allowedWebsites = listOf(
                AllowedWebsite(
                    id = "claude",
                    label = "Claude",
                    url = "https://claude.ai",
                    blockedTopLevelHosts = listOf("youtube.com")
                )
            ),
            notificationOnlyApps = DetoxPolicy.defaultNotificationOnlyRules(),
            lockOptions = LockOptions(
                useLockTaskMode = true,
                useAccessibilityGuard = true,
                hideUnallowedLauncherApps = true,
                blockUsbDebugging = false,
                enableNotificationsInLockTask = true,
                enableOverviewRecentsInLockTask = false,
                frpGoogleAccountIds = listOf("1234567890"),
                extraSystemLockTaskPackages = listOf("com.example.helper")
            )
        )

        val serialized = original.toJsonString()
        val parsed = DetoxPolicy.fromJsonString(serialized)

        assertEquals(original, parsed)
        assertEquals(2, parsed.notificationOnlyApps.size)
        assertEquals(DetoxPolicy.LARK_INTERNATIONAL_PACKAGE, parsed.notificationOnlyApps[0].packageName)
        assertEquals(DetoxPolicy.FEISHU_PACKAGE, parsed.notificationOnlyApps[1].packageName)
    }

    @Test
    fun defaultPolicyIncludesBothLarkAndFeishuAndAllUtilitiesEnabled() {
        val policy = DetoxPolicy.defaultPolicy()
        assertTrue(policy.defaultUtilities.calculator)
        assertTrue(policy.defaultUtilities.camera)
        assertTrue(policy.defaultUtilities.sms)
        assertTrue(policy.defaultUtilities.phone)
        assertTrue(policy.defaultUtilities.contacts)
        assertTrue(policy.defaultUtilities.maps)
        assertFalse(policy.lockOptions.blockUsbDebugging)
        assertEquals(
            setOf(DetoxPolicy.LARK_INTERNATIONAL_PACKAGE, DetoxPolicy.FEISHU_PACKAGE),
            policy.notificationOnlyApps.map { it.packageName }.toSet()
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonHttpWebsiteUrl() {
        val bad = """
            {
              "schemaVersion": 1,
              "allowedWebsites": [
                { "id": "bad", "label": "Bad", "url": "javascript:alert(1)" }
              ]
            }
        """.trimIndent()
        DetoxPolicy.fromJsonString(bad)
    }
}
