package com.detoxos

import android.app.Application
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import com.detoxos.browser.LockedBrowserActivity
import com.detoxos.dpc.PolicyEnforcer
import com.detoxos.model.DetoxPolicy
import com.detoxos.model.UrgentAlert
import com.detoxos.model.UrgentAlertType
import com.detoxos.storage.AlertHistoryStore
import com.detoxos.storage.PolicyStore
import com.detoxos.ui.AlertHistoryActivity
import com.detoxos.ui.LauncherActivity
import com.detoxos.ui.QuickControlsActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = DetoxApp::class)
class DetoxLauncherAndAlertUiTest {

    private lateinit var context: Context
    private lateinit var app: Application

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        app = context.applicationContext as Application
        PolicyStore(context).clearAllOnUnprovision()
        AlertHistoryStore(context).clearAlerts()
        DetoxTestFixtures.installRealisticDeviceApps(context)
        DetoxTestFixtures.enableDeviceOwner(context)
        PolicyEnforcer.applyLock(context, DetoxTestFixtures.fullUserPolicy())
    }

    @Test
    fun lockedLauncherShowsMinimalAllowlistBlocksBackAndLaunchesTeslaRekoopBrowserAndQuickControls() {
        val controller = Robolectric.buildActivity(LauncherActivity::class.java).setup()
        val activity = controller.get()

        val statusBanner = activity.findViewById<TextView>(R.id.txt_status_banner)
        assertEquals(View.GONE, statusBanner.visibility)

        // Back button must never dismiss the locked Detox Launcher
        activity.onBackPressedDispatcher.onBackPressed()
        assertFalse(activity.isFinishing)

        val recycler = activity.findViewById<RecyclerView>(R.id.recycler_launcher)
        layoutRecycler(recycler)

        // Collapsed view shows top 6 apps + More apps toggle + Web section immediately
        val collapsedTitles = (0 until recycler.childCount).mapNotNull { idx ->
            recycler.getChildAt(idx).findViewById<TextView?>(R.id.txt_item_title)?.text?.toString()
        }
        assertTrue(collapsedTitles.any { it.startsWith("More apps (") })
        assertTrue(collapsedTitles.any { it == "REKOOP Asia" })
        assertEquals(8, collapsedTitles.size)

        // Expand More apps to see the rest of the allowlist
        findRowContaining(recycler, "More apps (")!!.performClick()
        layoutRecycler(recycler)

        val renderedTitles = (0 until recycler.childCount).mapNotNull { idx ->
            recycler.getChildAt(idx).findViewById<TextView?>(R.id.txt_item_title)?.text?.toString()
        }
        assertTrue(renderedTitles.any { it.contains("Tesla") })
        assertTrue(renderedTitles.any { it.contains("ChatGPT") })
        assertTrue(renderedTitles.any { it.contains("Claude") })
        assertTrue(renderedTitles.any { it.contains("REKOOP Asia") })
        assertFalse(renderedTitles.any { it.equals("Lark", ignoreCase = true) || it.equals("Feishu", ignoreCase = true) })
        assertEquals(1, renderedTitles.count { it == "Maps" || it == "Google Maps" })

        val shadowApp = Shadows.shadowOf(app)
        shadowApp.clearNextStartedActivities()

        // Tapping Tesla launches com.teslamotors.tesla
        val teslaRow = findRowContaining(recycler, "Tesla")
        assertNotNull(teslaRow)
        teslaRow!!.performClick()
        assertEquals(DetoxTestFixtures.PKG_TESLA, shadowApp.nextStartedActivity?.`package`)

        // Tapping REKOOP Asia launches LockedBrowserActivity with https://www.app.rekoop.asia/
        shadowApp.clearNextStartedActivities()
        val rekoopRow = findRowContaining(recycler, "REKOOP Asia")
        assertNotNull(rekoopRow)
        rekoopRow!!.performClick()
        val browserIntent = shadowApp.nextStartedActivity
        assertNotNull(browserIntent)
        assertEquals(LockedBrowserActivity::class.java.name, browserIntent?.component?.className)
        assertEquals("https://www.app.rekoop.asia/", browserIntent?.getStringExtra(LockedBrowserActivity.EXTRA_START_URL))

        // Tapping Quick Controls opens QuickControlsActivity
        shadowApp.clearNextStartedActivities()
        activity.findViewById<Button>(R.id.btn_quick_controls).performClick()
        assertEquals(QuickControlsActivity::class.java.name, shadowApp.nextStartedActivity?.component?.className)
    }

    @Test
    fun urgentAlertBadgeUpdatesAndAlertHistoryScreenIsStrictlyReadOnly() {
        val alertStore = AlertHistoryStore(context)
        alertStore.addAlert(
            UrgentAlert(
                id = "a1",
                timestampMs = 1_700_000_000_000L,
                sourcePackage = DetoxPolicy.LARK_INTERNATIONAL_PACKAGE,
                sourceLabel = "Lark",
                alertType = UrgentAlertType.BUZZ,
                title = "Alice",
                body = "Buzzed you: Server down",
                channelId = "buzz_urgent_channel",
                unread = true
            )
        )
        alertStore.addAlert(
            UrgentAlert(
                id = "a2",
                timestampMs = 1_700_000_001_000L,
                sourcePackage = DetoxPolicy.FEISHU_PACKAGE,
                sourceLabel = "Feishu",
                alertType = UrgentAlertType.CALL,
                title = "张三",
                body = "Incoming voice call",
                channelId = "voip_call_channel",
                unread = true
            )
        )

        val launcher = Robolectric.buildActivity(LauncherActivity::class.java).setup().get()
        val alertsBtn = launcher.findViewById<Button>(R.id.btn_urgent_alerts)
        assertEquals("Urgent Alerts (2)", alertsBtn.text.toString())

        val shadowApp = Shadows.shadowOf(app)
        shadowApp.clearNextStartedActivities()
        alertsBtn.performClick()
        assertEquals(AlertHistoryActivity::class.java.name, shadowApp.nextStartedActivity?.component?.className)

        // Open AlertHistoryActivity -> marks all read, renders both alerts, and clicking rows starts NOTHING
        val historyActivity = Robolectric.buildActivity(AlertHistoryActivity::class.java).setup().get()
        assertEquals(0, alertStore.getUnreadCount())

        val recycler = historyActivity.findViewById<RecyclerView>(R.id.recycler_alerts)
        layoutRecycler(recycler)
        assertEquals(2, recycler.childCount)

        shadowApp.clearNextStartedActivities()
        for (i in 0 until recycler.childCount) {
            recycler.getChildAt(i).performClick()
            assertNull(
                "Tapping an alert row must NEVER open Lark, Feishu, or any activity",
                shadowApp.nextStartedActivity
            )
        }

        // Clear button removes stored alerts and shows empty state
        historyActivity.findViewById<Button>(R.id.btn_alerts_clear).performClick()
        assertEquals(0, alertStore.getAlerts().size)
        assertEquals(View.VISIBLE, historyActivity.findViewById<TextView>(R.id.txt_alerts_empty).visibility)
    }

    @Test
    fun tappingLauncherItemsPushesLastActivatedToTop() {
        val controller = Robolectric.buildActivity(LauncherActivity::class.java).setup()
        val activity = controller.get()
        val recycler = activity.findViewById<RecyclerView>(R.id.recycler_launcher)
        layoutRecycler(recycler)

        // Expand More apps, tap Tesla -> auto-collapses and pushes Tesla to top 1
        findRowContaining(recycler, "More apps (")!!.performClick()
        layoutRecycler(recycler)
        findRowContaining(recycler, "Tesla")!!.performClick()
        layoutRecycler(recycler)

        var rowTitles = (0 until recycler.childCount).mapNotNull { idx ->
            recycler.getChildAt(idx).findViewById<TextView?>(R.id.txt_item_title)?.text?.toString()
        }
        assertEquals("Tesla", rowTitles[0])
        assertTrue(rowTitles.any { it.startsWith("More apps (") })
        assertTrue(rowTitles.any { it == "REKOOP Asia" })

        // Expand More apps, tap Claude -> auto-collapses and pushes Claude to row 0, Tesla to row 1
        findRowContaining(recycler, "More apps (")!!.performClick()
        layoutRecycler(recycler)
        findRowContaining(recycler, "Claude")!!.performClick()
        layoutRecycler(recycler)

        rowTitles = (0 until recycler.childCount).mapNotNull { idx ->
            recycler.getChildAt(idx).findViewById<TextView?>(R.id.txt_item_title)?.text?.toString()
        }
        assertEquals("Claude", rowTitles[0])
        assertEquals("Tesla", rowTitles[1])
        assertTrue(rowTitles.any { it.startsWith("More apps (") })
        assertEquals("REKOOP Asia", rowTitles.last())
    }

    private fun layoutRecycler(rv: RecyclerView) {
        rv.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(4096, View.MeasureSpec.EXACTLY)
        )
        rv.layout(0, 0, 1080, 4096)
    }

    private fun findRowContaining(rv: RecyclerView, needle: String): View? {
        for (i in 0 until rv.childCount) {
            val child = rv.getChildAt(i)
            if (collectTexts(child).any { it.contains(needle) }) return child
        }
        return null
    }

    private fun collectTexts(view: View): List<String> = when (view) {
        is TextView -> listOf(view.text.toString())
        is ViewGroup -> buildList {
            for (i in 0 until view.childCount) {
                addAll(collectTexts(view.getChildAt(i)))
            }
        }
        else -> emptyList()
    }
}
