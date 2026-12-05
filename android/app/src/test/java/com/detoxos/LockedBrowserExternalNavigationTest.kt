package com.detoxos

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import androidx.test.core.app.ApplicationProvider
import com.detoxos.browser.ExternalLaunchOutcome
import com.detoxos.browser.ExternalNavigationHandler
import com.detoxos.model.DetoxPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = DetoxApp::class)
class LockedBrowserExternalNavigationTest {

    private lateinit var context: Context
    private val allowedPackages = setOf(
        DetoxTestFixtures.PKG_GMS,
        DetoxTestFixtures.PKG_TESLA,
        DetoxTestFixtures.PKG_DIALER
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        DetoxTestFixtures.installRealisticDeviceApps(context)
    }

    @Test
    fun allowlistedIntentUriLaunchesTargetAndStripsSpoofedComponentAndSelector() {
        registerSchemeHandler(
            pkg = DetoxTestFixtures.PKG_GMS,
            activity = "${DetoxTestFixtures.PKG_GMS}.AuthActivity",
            scheme = "https",
            host = "fido.example"
        )
        val launched = mutableListOf<Intent>()
        val uri =
            "intent://fido.example/auth#Intent;scheme=https;package=${DetoxTestFixtures.PKG_GMS};" +
                "component=com.android.settings/.Settings;end"

        val outcome = ExternalNavigationHandler.handle(
            context = context,
            uri = uri,
            explicitPkg = DetoxTestFixtures.PKG_GMS,
            fallbackUrl = null,
            allowedExternalPackages = allowedPackages,
            launcher = { launched.add(it); true }
        )

        assertTrue(outcome is ExternalLaunchOutcome.Launched)
        val launchedOutcome = outcome as ExternalLaunchOutcome.Launched
        assertEquals(DetoxTestFixtures.PKG_GMS, launchedOutcome.targetPackage)
        assertNull(launchedOutcome.intent.component)
        assertNull(launchedOutcome.intent.selector)
        assertTrue(launchedOutcome.intent.hasCategory(Intent.CATEGORY_BROWSABLE))
        assertEquals(1, launched.size)
    }

    @Test
    fun disallowedExplicitIntentNeverLaunchesLarkOrYouTubeAndFallsBackOrBlocks() {
        registerSchemeHandler(
            pkg = DetoxTestFixtures.PKG_YOUTUBE,
            activity = "${DetoxTestFixtures.PKG_YOUTUBE}.WatchActivity",
            scheme = "https",
            host = "youtube.com"
        )
        registerSchemeHandler(
            pkg = DetoxPolicy.LARK_INTERNATIONAL_PACKAGE,
            activity = "${DetoxPolicy.LARK_INTERNATIONAL_PACKAGE}.DeepLinkActivity",
            scheme = "https",
            host = "applink.larksuite.com"
        )

        val launched = mutableListOf<Intent>()
        val youtubeFallback = ExternalNavigationHandler.handle(
            context = context,
            uri = "intent://youtube.com/watch?v=1#Intent;scheme=https;package=${DetoxTestFixtures.PKG_YOUTUBE};" +
                "S.browser_fallback_url=https%3A%2F%2Fwww.app.rekoop.asia%2Fsso;end",
            explicitPkg = DetoxTestFixtures.PKG_YOUTUBE,
            fallbackUrl = "https://www.app.rekoop.asia/sso",
            allowedExternalPackages = allowedPackages,
            launcher = { launched.add(it); true }
        )
        assertEquals(ExternalLaunchOutcome.LoadFallback("https://www.app.rekoop.asia/sso"), youtubeFallback)
        assertTrue(launched.isEmpty())

        val larkNoFallback = ExternalNavigationHandler.handle(
            context = context,
            uri = "intent://applink.larksuite.com#Intent;scheme=https;package=${DetoxPolicy.LARK_INTERNATIONAL_PACKAGE};end",
            explicitPkg = DetoxPolicy.LARK_INTERNATIONAL_PACKAGE,
            fallbackUrl = null,
            allowedExternalPackages = allowedPackages,
            launcher = { launched.add(it); true }
        )
        assertTrue(larkNoFallback is ExternalLaunchOutcome.Blocked)
        assertTrue(launched.isEmpty())
    }

    @Test
    fun customSchemeSelectsOnlyAllowlistedHandlerOverDisallowedBrowserAndBlocksUnlistedScheme() {
        registerSchemeHandler(
            pkg = DetoxTestFixtures.PKG_CHROME,
            activity = "${DetoxTestFixtures.PKG_CHROME}.SchemeTrapActivity",
            scheme = "rekoop"
        )
        registerSchemeHandler(
            pkg = DetoxTestFixtures.PKG_GMS,
            activity = "${DetoxTestFixtures.PKG_GMS}.RekoopAuthActivity",
            scheme = "rekoop"
        )
        registerSchemeHandler(
            pkg = DetoxTestFixtures.PKG_CHROME,
            activity = "${DetoxTestFixtures.PKG_CHROME}.EvilSchemeActivity",
            scheme = "evilbrowser"
        )

        val launched = mutableListOf<Intent>()
        val rekoopRes = ExternalNavigationHandler.handle(
            context = context,
            uri = "rekoop://oauth-callback?code=abc",
            explicitPkg = null,
            fallbackUrl = null,
            allowedExternalPackages = allowedPackages,
            launcher = { launched.add(it); true }
        )
        assertTrue(rekoopRes is ExternalLaunchOutcome.Launched)
        assertEquals(DetoxTestFixtures.PKG_GMS, (rekoopRes as ExternalLaunchOutcome.Launched).targetPackage)
        assertEquals(DetoxTestFixtures.PKG_GMS, launched.single().`package`)

        launched.clear()
        val blockedScheme = ExternalNavigationHandler.handle(
            context = context,
            uri = "evilbrowser://escape",
            explicitPkg = null,
            fallbackUrl = null,
            allowedExternalPackages = allowedPackages,
            launcher = { launched.add(it); true }
        )
        assertTrue(blockedScheme is ExternalLaunchOutcome.Blocked)
        assertTrue(launched.isEmpty())
    }

    private fun registerSchemeHandler(
        pkg: String,
        activity: String,
        scheme: String,
        host: String? = null
    ) {
        val shadowPm = Shadows.shadowOf(context.packageManager)
        val component = ComponentName(pkg, activity)
        shadowPm.addOrUpdateActivity(
            ActivityInfo().apply {
                packageName = pkg
                name = activity
                applicationInfo = ApplicationInfo().apply { packageName = pkg }
                exported = true
            }
        )
        val filter = IntentFilter(Intent.ACTION_VIEW).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            addCategory(Intent.CATEGORY_BROWSABLE)
            addDataScheme(scheme)
            if (host != null) {
                addDataAuthority(host, null)
            }
        }
        shadowPm.addIntentFilterForActivity(component, filter)
    }
}
