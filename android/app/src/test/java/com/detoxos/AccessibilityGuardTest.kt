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

    @Suppress("DEPRECATION")
    private fun windowChangedEvent(pkg: String): AccessibilityEvent =
        AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED).apply {
            packageName = pkg
        }
}
