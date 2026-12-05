package com.detoxos

import android.accessibilityservice.AccessibilityService
import android.app.Application
import android.content.Context
import android.view.accessibility.AccessibilityEvent
import androidx.test.core.app.ApplicationProvider
import com.detoxos.dpc.DetoxGuardService
import com.detoxos.model.DetoxPolicy
import com.detoxos.storage.PolicyStore
import com.detoxos.ui.LauncherActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = DetoxApp::class)
class AccessibilityGuardTest {

    private lateinit var context: Context
    private lateinit var app: Application
    private lateinit var service: DetoxGuardService

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        app = context.applicationContext as Application
        PolicyStore(context).clearAllOnUnprovision()
        DetoxTestFixtures.installRealisticDeviceApps(context)

        val store = PolicyStore(context)
        store.savePolicy(DetoxTestFixtures.fullUserPolicy())
        store.setLocked(true)

        service = Robolectric.buildService(DetoxGuardService::class.java).create().get()
        Shadows.shadowOf(app).clearNextStartedActivities()
    }

    @Test
    fun lockedGuardRedirectsBlockedAppsIncludingLarkFeishuSettingsPlayStoreChromeAndYouTube() {
        val shadowService = Shadows.shadowOf(service)
        val shadowApp = Shadows.shadowOf(app)

        val blockedPackages = listOf(
            DetoxPolicy.LARK_INTERNATIONAL_PACKAGE,
            DetoxPolicy.FEISHU_PACKAGE,
            DetoxTestFixtures.PKG_SETTINGS,
            DetoxTestFixtures.PKG_PLAY_STORE,
            DetoxTestFixtures.PKG_CHROME,
            DetoxTestFixtures.PKG_YOUTUBE
        )

        var expectedCount = 0
        for (pkg in blockedPackages) {
            // Advance beyond the 350ms redirect cooldown between separate hijack attempts
            ShadowLooper.idleMainLooper(450, TimeUnit.MILLISECONDS)
            val event = windowChangedEvent(pkg)
            service.onAccessibilityEvent(event)
            ShadowLooper.idleMainLooper(120, TimeUnit.MILLISECONDS)

            expectedCount++
            assertEquals(
                "Expected HOME action after blocked $pkg",
                expectedCount,
                shadowService.globalActionsPerformed.count { it == AccessibilityService.GLOBAL_ACTION_HOME }
            )
            assertEquals(
                "Expected redirect to LauncherActivity after blocked $pkg",
                LauncherActivity::class.java.name,
                shadowApp.nextStartedActivity?.component?.className
            )
        }
    }

    @Test
    fun lockedGuardAllowsAllowlistedAppsGeminiCompanionSystemUiAndActiveIme() {
        val shadowService = Shadows.shadowOf(service)
        val shadowApp = Shadows.shadowOf(app)

        val allowedPackages = listOf(
            "com.detoxos",
            DetoxTestFixtures.PKG_TESLA,
            DetoxTestFixtures.PKG_FITNESS_FIRST_SEA,
            DetoxTestFixtures.PKG_CHATGPT,
            DetoxTestFixtures.PKG_GROK,
            DetoxTestFixtures.PKG_GROK_BOT,
            DetoxTestFixtures.PKG_GEMINI,
            DetoxTestFixtures.PKG_GOOGLE_APP,
            DetoxTestFixtures.PKG_CLAUDE,
            DetoxTestFixtures.PKG_MAPS,
            "com.android.systemui",
            DetoxTestFixtures.PKG_SWIFTKEY_IME
        )

        for (pkg in allowedPackages) {
            ShadowLooper.idleMainLooper(450, TimeUnit.MILLISECONDS)
            service.onAccessibilityEvent(windowChangedEvent(pkg))
            ShadowLooper.idleMainLooper(120, TimeUnit.MILLISECONDS)

            assertTrue("Allowed $pkg triggered HOME action", shadowService.globalActionsPerformed.isEmpty())
            assertNull("Allowed $pkg triggered Launcher redirect", shadowApp.nextStartedActivity)
        }
    }

    @Test
    fun guardDoesNotBlockDuringMaintenanceModeOrWhenDisabledInPolicy() {
        val shadowService = Shadows.shadowOf(service)
        val shadowApp = Shadows.shadowOf(app)
        val store = PolicyStore(context)

        // Unlocked / Maintenance Mode
        store.setLocked(false)
        service.onAccessibilityEvent(windowChangedEvent(DetoxTestFixtures.PKG_SETTINGS))
        service.onAccessibilityEvent(windowChangedEvent(DetoxTestFixtures.PKG_PLAY_STORE))
        ShadowLooper.idleMainLooper(120, TimeUnit.MILLISECONDS)
        assertTrue(shadowService.globalActionsPerformed.isEmpty())
        assertNull(shadowApp.nextStartedActivity)

        // Locked, but useAccessibilityGuard = false
        val base = DetoxTestFixtures.fullUserPolicy()
        store.savePolicy(base.copy(lockOptions = base.lockOptions.copy(useAccessibilityGuard = false)))
        store.setLocked(true)
        service.onAccessibilityEvent(windowChangedEvent(DetoxPolicy.LARK_INTERNATIONAL_PACKAGE))
        ShadowLooper.idleMainLooper(120, TimeUnit.MILLISECONDS)
        assertTrue(shadowService.globalActionsPerformed.isEmpty())
        assertNull(shadowApp.nextStartedActivity)
    }

    @Test
    fun lockedGuardAllowsChromeCustomTabsAndInTabOverlaysWhileBlockingFullChrome() {
        val shadowService = Shadows.shadowOf(service)
        val shadowApp = Shadows.shadowOf(app)

        val customTabClasses = listOf(
            "org.chromium.chrome.browser.document.ChromeLauncherActivity",
            "com.google.android.apps.chrome.IntentDispatcher",
            "org.chromium.chrome.browser.customtabs.CustomTabActivity",
            "org.chromium.chrome.browser.customtabs.TranslucentCustomTabActivity",
            "org.chromium.chrome.browser.customtabs.SeparateTaskCustomTabActivity",
            "org.chromium.chrome.browser.customtabs.AuthTabActivity",
            "org.chromium.chrome.browser.firstrun.LightweightFirstRunActivity"
        )
        for (cls in customTabClasses) {
            ShadowLooper.idleMainLooper(450, TimeUnit.MILLISECONDS)
            service.onAccessibilityEvent(windowChangedEvent(DetoxTestFixtures.PKG_CHROME, cls))
            ShadowLooper.idleMainLooper(120, TimeUnit.MILLISECONDS)
            assertTrue("Expected Custom Tab class $cls allowed", shadowService.globalActionsPerformed.isEmpty())
            assertNull("Expected no redirect for Custom Tab $cls", shadowApp.nextStartedActivity)
        }

        // Transient IME / SystemUI plus in-Custom-Tab dialogs & menus remain allowed
        service.onAccessibilityEvent(windowChangedEvent(DetoxTestFixtures.PKG_SWIFTKEY_IME))
        service.onAccessibilityEvent(windowChangedEvent("com.android.systemui"))
        for (overlayCls in listOf(
            "android.app.AlertDialog",
            "android.widget.PopupWindow\$PopupBackgroundView",
            "android.widget.ListView"
        )) {
            ShadowLooper.idleMainLooper(450, TimeUnit.MILLISECONDS)
            service.onAccessibilityEvent(windowChangedEvent(DetoxTestFixtures.PKG_CHROME, overlayCls))
            ShadowLooper.idleMainLooper(120, TimeUnit.MILLISECONDS)
            assertTrue("Expected overlay $overlayCls allowed in Custom Tab", shadowService.globalActionsPerformed.isEmpty())
            assertNull(shadowApp.nextStartedActivity)
        }

        // Launching full Chrome (e.g. "Open in Chrome") from Custom Tab is immediately blocked
        ShadowLooper.idleMainLooper(450, TimeUnit.MILLISECONDS)
        service.onAccessibilityEvent(
            windowChangedEvent(
                DetoxTestFixtures.PKG_CHROME,
                "org.chromium.chrome.browser.ChromeTabbedActivity"
            )
        )
        ShadowLooper.idleMainLooper(120, TimeUnit.MILLISECONDS)
        assertEquals(1, shadowService.globalActionsPerformed.count { it == AccessibilityService.GLOBAL_ACTION_HOME })
        assertEquals(LauncherActivity::class.java.name, shadowApp.nextStartedActivity?.component?.className)
        shadowApp.clearNextStartedActivities()

        // Follow-up Chrome overlay after leaving Custom Tab is also blocked
        ShadowLooper.idleMainLooper(450, TimeUnit.MILLISECONDS)
        service.onAccessibilityEvent(windowChangedEvent(DetoxTestFixtures.PKG_CHROME, "android.app.AlertDialog"))
        ShadowLooper.idleMainLooper(120, TimeUnit.MILLISECONDS)
        assertEquals(2, shadowService.globalActionsPerformed.count { it == AccessibilityService.GLOBAL_ACTION_HOME })
        assertEquals(LauncherActivity::class.java.name, shadowApp.nextStartedActivity?.component?.className)
        shadowApp.clearNextStartedActivities()

        // Returning from Custom Tab -> Tesla clears inChromeCustomTab state
        service.onAccessibilityEvent(
            windowChangedEvent(
                DetoxTestFixtures.PKG_CHROME,
                "org.chromium.chrome.browser.customtabs.CustomTabActivity"
            )
        )
        service.onAccessibilityEvent(windowChangedEvent(DetoxTestFixtures.PKG_TESLA))
        ShadowLooper.idleMainLooper(450, TimeUnit.MILLISECONDS)
        service.onAccessibilityEvent(windowChangedEvent(DetoxTestFixtures.PKG_CHROME, "android.app.AlertDialog"))
        ShadowLooper.idleMainLooper(120, TimeUnit.MILLISECONDS)
        assertEquals(3, shadowService.globalActionsPerformed.count { it == AccessibilityService.GLOBAL_ACTION_HOME })
        shadowApp.clearNextStartedActivities()

        // Other full Chrome activities are always blocked
        for (fullChromeCls in listOf(
            "com.google.android.apps.chrome.Main",
            "org.chromium.chrome.browser.settings.SettingsActivity"
        )) {
            val prevCount = shadowService.globalActionsPerformed.count { it == AccessibilityService.GLOBAL_ACTION_HOME }
            ShadowLooper.idleMainLooper(450, TimeUnit.MILLISECONDS)
            service.onAccessibilityEvent(windowChangedEvent(DetoxTestFixtures.PKG_CHROME, fullChromeCls))
            ShadowLooper.idleMainLooper(120, TimeUnit.MILLISECONDS)
            assertEquals(
                "Expected full Chrome $fullChromeCls blocked",
                prevCount + 1,
                shadowService.globalActionsPerformed.count { it == AccessibilityService.GLOBAL_ACTION_HOME }
            )
            assertEquals(LauncherActivity::class.java.name, shadowApp.nextStartedActivity?.component?.className)
            shadowApp.clearNextStartedActivities()
        }
    }

    @Test
    fun lockedGuardBlocksEvenCustomTabsWhenAllowChromeCustomTabsIsFalse() {
        val shadowService = Shadows.shadowOf(service)
        val shadowApp = Shadows.shadowOf(app)
        val store = PolicyStore(context)
        val base = DetoxTestFixtures.fullUserPolicy()
        store.savePolicy(base.copy(lockOptions = base.lockOptions.copy(allowChromeCustomTabs = false)))

        service.onAccessibilityEvent(
            windowChangedEvent(
                DetoxTestFixtures.PKG_CHROME,
                "org.chromium.chrome.browser.customtabs.CustomTabActivity"
            )
        )
        ShadowLooper.idleMainLooper(120, TimeUnit.MILLISECONDS)

        assertEquals(1, shadowService.globalActionsPerformed.count { it == AccessibilityService.GLOBAL_ACTION_HOME })
        assertEquals(LauncherActivity::class.java.name, shadowApp.nextStartedActivity?.component?.className)
    }

    @Test
    fun lockedGuardAllowsMiuiCrossAppConfirmPromptWhileBlockingMiuiSecurityUi() {
        val shadowService = Shadows.shadowOf(service)
        val shadowApp = Shadows.shadowOf(app)
        val miuiSecPkg = "com.miui.securitycenter"

        service.onAccessibilityEvent(windowChangedEvent(miuiSecPkg, "com.miui.wakepath.ui.ConfirmStartActivity"))
        ShadowLooper.idleMainLooper(120, TimeUnit.MILLISECONDS)
        assertTrue("Expected MIUI ConfirmStartActivity allowed", shadowService.globalActionsPerformed.isEmpty())
        assertNull(shadowApp.nextStartedActivity)

        ShadowLooper.idleMainLooper(450, TimeUnit.MILLISECONDS)
        service.onAccessibilityEvent(windowChangedEvent(miuiSecPkg, "miuix.appcompat.app.AlertDialog"))
        ShadowLooper.idleMainLooper(120, TimeUnit.MILLISECONDS)
        assertTrue("Expected ConfirmStartActivity dialog overlay allowed", shadowService.globalActionsPerformed.isEmpty())
        assertNull(shadowApp.nextStartedActivity)

        // Full MIUI Security UI stays blocked
        ShadowLooper.idleMainLooper(450, TimeUnit.MILLISECONDS)
        service.onAccessibilityEvent(windowChangedEvent(miuiSecPkg, "com.miui.securityscan.MainActivity"))
        ShadowLooper.idleMainLooper(120, TimeUnit.MILLISECONDS)
        assertEquals(1, shadowService.globalActionsPerformed.count { it == AccessibilityService.GLOBAL_ACTION_HOME })
        assertEquals(LauncherActivity::class.java.name, shadowApp.nextStartedActivity?.component?.className)
        shadowApp.clearNextStartedActivities()

        // Bare MIUI Security package without ConfirmStartActivity class is also blocked
        ShadowLooper.idleMainLooper(450, TimeUnit.MILLISECONDS)
        service.onAccessibilityEvent(windowChangedEvent(miuiSecPkg))
        ShadowLooper.idleMainLooper(120, TimeUnit.MILLISECONDS)
        assertEquals(2, shadowService.globalActionsPerformed.count { it == AccessibilityService.GLOBAL_ACTION_HOME })
        assertEquals(LauncherActivity::class.java.name, shadowApp.nextStartedActivity?.component?.className)
    }

    @Suppress("DEPRECATION")
    private fun windowChangedEvent(pkg: String, cls: String? = null): AccessibilityEvent =
        AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED).apply {
            packageName = pkg
            if (cls != null) {
                className = cls
            }
        }
}
