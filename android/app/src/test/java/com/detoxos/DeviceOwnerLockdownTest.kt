package com.detoxos

import android.app.Activity
import android.app.AlarmManager
import android.app.Application
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.Intent
import android.os.UserManager
import androidx.test.core.app.ApplicationProvider
import com.detoxos.dpc.AdminCommandReceiver
import com.detoxos.dpc.BootAndMaintenanceReceiver
import com.detoxos.dpc.PolicyEnforcer
import com.detoxos.model.AllowedApp
import com.detoxos.model.DetoxPolicy
import com.detoxos.storage.PolicyStore
import com.detoxos.ui.LauncherActivity
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = DetoxApp::class)
class DeviceOwnerLockdownTest {

    private lateinit var context: Context
    private lateinit var dpm: DevicePolicyManager
    private lateinit var um: UserManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dpm = context.getSystemService(DevicePolicyManager::class.java)
        um = context.getSystemService(UserManager::class.java)
        PolicyStore(context).clearAllOnUnprovision()
        DetoxTestFixtures.installRealisticDeviceApps(context)
        DetoxTestFixtures.enableDeviceOwner(context)
    }

    @Test
    fun applyLockHidesDistractingAppsAndBrowsersWhilePreservingAllowlistUtilitiesAndLarkFeishu() {
        val policy = DetoxTestFixtures.fullUserPolicy()
        val admin = DetoxTestFixtures.enableDeviceOwner(context)

        val result = PolicyEnforcer.applyLock(context, policy)
        assertTrue(result.isSuccess)
        assertTrue(PolicyStore(context).isLocked())

        // Distracting apps & non-Chrome browsers must be hidden and tracked; Chrome stays unhidden for Custom Tabs
        assertTrue(dpm.isApplicationHidden(admin, DetoxTestFixtures.PKG_YOUTUBE))
        assertTrue(dpm.isApplicationHidden(admin, DetoxTestFixtures.PKG_TIKTOK))
        assertTrue(dpm.isApplicationHidden(admin, DetoxTestFixtures.PKG_MI_BROWSER))
        assertFalse(dpm.isApplicationHidden(admin, DetoxTestFixtures.PKG_CHROME))

        // Allowed user apps, Gemini companion, GMS, utilities, and Lark/Feishu must stay UNHIDDEN
        for (pkg in listOf(
            DetoxTestFixtures.PKG_TESLA,
            DetoxTestFixtures.PKG_FITNESS_FIRST_SEA,
            DetoxTestFixtures.PKG_CHATGPT,
            DetoxTestFixtures.PKG_GROK,
            DetoxTestFixtures.PKG_GROK_BOT,
            DetoxTestFixtures.PKG_GEMINI,
            DetoxTestFixtures.PKG_GOOGLE_APP,
            DetoxTestFixtures.PKG_CLAUDE,
            DetoxTestFixtures.PKG_MAPS,
            DetoxTestFixtures.PKG_DIALER,
            DetoxTestFixtures.PKG_GMS,
            DetoxTestFixtures.PKG_PLAY_STORE,
            DetoxPolicy.LARK_INTERNATIONAL_PACKAGE,
            DetoxPolicy.FEISHU_PACKAGE
        )) {
            assertFalse("Expected $pkg to stay unhidden", dpm.isApplicationHidden(admin, pkg))
        }

        // LockTask includes DetoxOS, allowlisted apps, Gemini companion & GMS, and NEVER Lark/Feishu/PlayStore/Settings/browsers
        val lockTaskPkgs = dpm.getLockTaskPackages(admin).toSet()
        assertTrue("com.detoxos" in lockTaskPkgs)
        assertTrue(DetoxTestFixtures.PKG_TESLA in lockTaskPkgs)
        assertTrue(DetoxTestFixtures.PKG_FITNESS_FIRST_SEA in lockTaskPkgs)
        assertTrue(DetoxTestFixtures.PKG_CHATGPT in lockTaskPkgs)
        assertTrue(DetoxTestFixtures.PKG_GEMINI in lockTaskPkgs)
        assertTrue(DetoxTestFixtures.PKG_GOOGLE_APP in lockTaskPkgs)
        assertTrue(DetoxTestFixtures.PKG_GMS in lockTaskPkgs)

        assertFalse(DetoxPolicy.LARK_INTERNATIONAL_PACKAGE in lockTaskPkgs)
        assertFalse(DetoxPolicy.FEISHU_PACKAGE in lockTaskPkgs)
        assertFalse(DetoxTestFixtures.PKG_PLAY_STORE in lockTaskPkgs)
        assertFalse(DetoxTestFixtures.PKG_SETTINGS in lockTaskPkgs)
        assertTrue(DetoxTestFixtures.PKG_CHROME in lockTaskPkgs)
        assertFalse(DetoxTestFixtures.PKG_MI_BROWSER in lockTaskPkgs)
        assertFalse(DetoxTestFixtures.PKG_YOUTUBE in lockTaskPkgs)

        // Uninstall protection for DetoxOS + Lark + Feishu
        assertTrue(dpm.isUninstallBlocked(admin, context.packageName))
        assertTrue(dpm.isUninstallBlocked(admin, DetoxPolicy.LARK_INTERNATIONAL_PACKAGE))
        assertTrue(dpm.isUninstallBlocked(admin, DetoxPolicy.FEISHU_PACKAGE))

        // Hardening user restrictions applied; USB debugging remains open when blockUsbDebugging=false
        for (restriction in listOf(
            UserManager.DISALLOW_INSTALL_APPS,
            UserManager.DISALLOW_UNINSTALL_APPS,
            UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES,
            UserManager.DISALLOW_SAFE_BOOT,
            UserManager.DISALLOW_FACTORY_RESET,
            UserManager.DISALLOW_ADD_USER,
            UserManager.DISALLOW_MOUNT_PHYSICAL_MEDIA
        )) {
            assertTrue("Expected restriction $restriction", um.hasUserRestriction(restriction))
        }
        assertFalse(um.hasUserRestriction(UserManager.DISALLOW_DEBUGGING_FEATURES))

        // Only DetoxOS permitted for Accessibility Services
        assertEquals(listOf("com.detoxos"), dpm.getPermittedAccessibilityServices(admin))
    }

    @Test
    fun disablingChromeCustomTabsHidesChromeAndReenablingUnhidesIt() {
        val admin = DetoxTestFixtures.enableDeviceOwner(context)
        val base = DetoxTestFixtures.fullUserPolicy()
        val strictPolicy = base.copy(
            lockOptions = base.lockOptions.copy(allowChromeCustomTabs = false)
        )

        PolicyEnforcer.applyLock(context, strictPolicy)
        assertTrue(dpm.isApplicationHidden(admin, DetoxTestFixtures.PKG_CHROME))
        assertFalse(DetoxTestFixtures.PKG_CHROME in dpm.getLockTaskPackages(admin))

        PolicyEnforcer.applyLock(context, base)
        assertFalse(dpm.isApplicationHidden(admin, DetoxTestFixtures.PKG_CHROME))
        assertTrue(DetoxTestFixtures.PKG_CHROME in dpm.getLockTaskPackages(admin))
    }

    @Test
    fun repeatedApplyLockPreservesHiddenPackagesAndProtectsMiuiSecurityCenter() {
        val admin = DetoxTestFixtures.enableDeviceOwner(context)
        val miuiSecPkg = "com.miui.securitycenter"
        DetoxTestFixtures.installLauncherApp(context, miuiSecPkg, "MIUI Security")

        val policy = DetoxTestFixtures.fullUserPolicy()
        PolicyEnforcer.applyLock(context, policy)
        PolicyEnforcer.applyLock(context, policy)

        // MIUI SecurityCenter stays unhidden so CHECK_ALLOW_START_ACTIVITY & ADB confirm work
        assertFalse(dpm.isApplicationHidden(admin, miuiSecPkg))

        // Previously hidden apps stay hidden and remain tracked across repeated applyLock calls
        assertTrue(dpm.isApplicationHidden(admin, DetoxTestFixtures.PKG_YOUTUBE))
        assertTrue(dpm.isApplicationHidden(admin, DetoxTestFixtures.PKG_MI_BROWSER))
        val tracked = PolicyStore(context).getHiddenPackages()
        assertTrue(DetoxTestFixtures.PKG_YOUTUBE in tracked)
        assertTrue(DetoxTestFixtures.PKG_MI_BROWSER in tracked)

        // Entering maintenance unhides all tracked hidden apps
        PolicyEnforcer.enterMaintenanceMode(context, durationMinutes = 5)
        assertFalse(dpm.isApplicationHidden(admin, DetoxTestFixtures.PKG_YOUTUBE))
        assertFalse(dpm.isApplicationHidden(admin, DetoxTestFixtures.PKG_MI_BROWSER))
    }

    @Test
    fun disablingHideUnallowedLauncherAppsUnhidesAllPreviouslyHiddenAppsIncludingUntracked() {
        val admin = DetoxTestFixtures.enableDeviceOwner(context)
        val base = DetoxTestFixtures.fullUserPolicy()

        PolicyEnforcer.applyLock(
            context,
            base.copy(lockOptions = base.lockOptions.copy(hideUnallowedLauncherApps = true))
        )
        assertTrue(dpm.isApplicationHidden(admin, DetoxTestFixtures.PKG_YOUTUBE))
        assertTrue(dpm.isApplicationHidden(admin, DetoxTestFixtures.PKG_TIKTOK))
        assertTrue(dpm.isApplicationHidden(admin, DetoxTestFixtures.PKG_MI_BROWSER))

        // Simulate previously-hidden apps that were forgotten in PolicyStore
        PolicyStore(context).setHiddenPackages(emptySet())

        PolicyEnforcer.applyLock(
            context,
            base.copy(lockOptions = base.lockOptions.copy(hideUnallowedLauncherApps = false))
        )
        assertTrue(PolicyStore(context).isLocked())
        assertTrue(um.hasUserRestriction(UserManager.DISALLOW_INSTALL_APPS))
        assertFalse(dpm.isApplicationHidden(admin, DetoxTestFixtures.PKG_YOUTUBE))
        assertFalse(dpm.isApplicationHidden(admin, DetoxTestFixtures.PKG_TIKTOK))
        assertFalse(dpm.isApplicationHidden(admin, DetoxTestFixtures.PKG_MI_BROWSER))
    }

    @Test
    fun updatingPolicyUnhidesNewlyAllowlistedAppAndAddsToLockTask() {
        val admin = DetoxTestFixtures.enableDeviceOwner(context)
        val extraApp = "com.example.newtool"
        DetoxTestFixtures.installLauncherApp(context, extraApp, "New Tool")

        PolicyEnforcer.applyLock(context, DetoxTestFixtures.fullUserPolicy())
        assertTrue(dpm.isApplicationHidden(admin, extraApp))
        assertFalse(extraApp in dpm.getLockTaskPackages(admin))

        val expandedPolicy = DetoxTestFixtures.fullUserPolicy().let {
            it.copy(allowedApps = it.allowedApps + AllowedApp(extraApp, "New Tool"))
        }
        PolicyEnforcer.applyLock(context, expandedPolicy)

        assertFalse(dpm.isApplicationHidden(admin, extraApp))
        assertTrue(extraApp in dpm.getLockTaskPackages(admin))
    }

    @Test
    fun maintenanceModeUnlocksSchedulesRelockAlarmAndAutoRelocksOnExpiry() {
        val admin = DetoxTestFixtures.enableDeviceOwner(context)
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        val shadowAlarm = Shadows.shadowOf(alarmManager)

        PolicyEnforcer.applyLock(context, DetoxTestFixtures.fullUserPolicy())
        assertTrue(dpm.isApplicationHidden(admin, DetoxTestFixtures.PKG_YOUTUBE))

        val maintResult = PolicyEnforcer.enterMaintenanceMode(context, durationMinutes = 15)
        assertTrue(maintResult.isSuccess)
        assertFalse(PolicyStore(context).isLocked())
        assertTrue(PolicyStore(context).getMaintenanceUntilMs() > System.currentTimeMillis())

        // Hidden apps & restrictions restored during maintenance so user can install/sign-in
        assertFalse(dpm.isApplicationHidden(admin, DetoxTestFixtures.PKG_YOUTUBE))
        assertFalse(dpm.isApplicationHidden(admin, DetoxTestFixtures.PKG_CHROME))
        assertFalse(um.hasUserRestriction(UserManager.DISALLOW_INSTALL_APPS))
        assertEquals(0, dpm.getLockTaskPackages(admin).size)

        val scheduled = shadowAlarm.nextScheduledAlarm
        assertNotNull(scheduled)
        val alarmIntent = Shadows.shadowOf(scheduled!!.operation).savedIntent
        assertEquals(PolicyEnforcer.ACTION_MAINTENANCE_EXPIRED, alarmIntent.action)

        // Fire the expiry broadcast -> must automatically re-lock & relaunch Detox Launcher
        val app = context.applicationContext as Application
        Shadows.shadowOf(app).clearNextStartedActivities()
        BootAndMaintenanceReceiver().onReceive(context, Intent(PolicyEnforcer.ACTION_MAINTENANCE_EXPIRED))

        assertTrue(PolicyStore(context).isLocked())
        assertTrue(dpm.isApplicationHidden(admin, DetoxTestFixtures.PKG_YOUTUBE))
        assertTrue(um.hasUserRestriction(UserManager.DISALLOW_INSTALL_APPS))
        assertEquals(LauncherActivity::class.java.name, Shadows.shadowOf(app).nextStartedActivity?.component?.className)
    }

    @Test
    fun bootCompletedReLocksLockedDeviceOrExpiredMaintenanceOnly() {
        val admin = DetoxTestFixtures.enableDeviceOwner(context)
        val store = PolicyStore(context)
        store.savePolicy(DetoxTestFixtures.fullUserPolicy())
        val receiver = BootAndMaintenanceReceiver()
        val app = context.applicationContext as Application

        // Case 1: Active future maintenance window -> reboot keeps phone unlocked
        store.setLocked(false)
        store.setMaintenanceUntilMs(System.currentTimeMillis() + 600_000L)
        Shadows.shadowOf(app).clearNextStartedActivities()
        receiver.onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertFalse(store.isLocked())
        assertNull(Shadows.shadowOf(app).nextStartedActivity)

        // Case 2: Maintenance window already expired while phone was off -> reboot enforces lock
        store.setMaintenanceUntilMs(System.currentTimeMillis() - 10_000L)
        receiver.onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertTrue(store.isLocked())
        assertTrue(dpm.isApplicationHidden(admin, DetoxTestFixtures.PKG_YOUTUBE))
        assertEquals(LauncherActivity::class.java.name, Shadows.shadowOf(app).nextStartedActivity?.component?.className)
    }

    @Test
    fun unprovisionRestoresAllHiddenAppsAndClearsRestrictionsAndUninstallBlocks() {
        val admin = DetoxTestFixtures.enableDeviceOwner(context)
        PolicyEnforcer.applyLock(context, DetoxTestFixtures.fullUserPolicy())
        PolicyStore(context).setAdminTokenHash("a".repeat(64))

        val res = PolicyEnforcer.unprovisionDeviceOwner(context)
        assertTrue(res.isSuccess)

        assertFalse(PolicyStore(context).isLocked())
        assertNull(PolicyStore(context).getAdminTokenHash())
        assertFalse(dpm.isApplicationHidden(admin, DetoxTestFixtures.PKG_YOUTUBE))
        assertFalse(dpm.isApplicationHidden(admin, DetoxTestFixtures.PKG_CHROME))
        assertFalse(um.hasUserRestriction(UserManager.DISALLOW_INSTALL_APPS))
        assertFalse(um.hasUserRestriction(UserManager.DISALLOW_SAFE_BOOT))
        assertFalse(dpm.isUninstallBlocked(admin, context.packageName))
        assertFalse(dpm.isUninstallBlocked(admin, DetoxPolicy.LARK_INTERNATIONAL_PACKAGE))
        assertFalse(dpm.isUninstallBlocked(admin, DetoxPolicy.FEISHU_PACKAGE))
        assertEquals(0, dpm.getLockTaskPackages(admin).size)
        assertNull(dpm.getPermittedAccessibilityServices(admin))
    }

    @Test
    fun pcOnlyAdminCommandsEnforceTokenAuthSha256AndFullLifecycle() {
        val admin = DetoxTestFixtures.enableDeviceOwner(context)
        val receiver = AdminCommandReceiver()
        val secretToken = "pc-only-usb-admin-token"
        val tokenHash = sha256Hex(secretToken.toByteArray(Charsets.UTF_8))

        // 1. Register PC-only token hash once; reject overwriting without token
        val initIntent = Intent(AdminCommandReceiver.ACTION_ADMIN_COMMAND).apply {
            putExtra(AdminCommandReceiver.EXTRA_COMMAND, AdminCommandReceiver.CMD_INIT_TOKEN)
            putExtra(AdminCommandReceiver.EXTRA_TOKEN_HASH, tokenHash)
        }
        assertEquals(Activity.RESULT_OK, receiver.executeForResult(context, initIntent).first)
        assertEquals(Activity.RESULT_CANCELED, receiver.executeForResult(context, initIntent).first)

        // 2. Reject privileged commands without matching PC token
        val unauthorizedLock = Intent(AdminCommandReceiver.ACTION_ADMIN_COMMAND).apply {
            putExtra(AdminCommandReceiver.EXTRA_COMMAND, AdminCommandReceiver.CMD_LOCK)
            putExtra(AdminCommandReceiver.EXTRA_TOKEN, "wrong-token")
        }
        val (unauthCode, unauthBody) = receiver.executeForResult(context, unauthorizedLock)
        assertEquals(Activity.RESULT_CANCELED, unauthCode)
        assertFalse(JSONObject(unauthBody).getBoolean("ok"))

        // 3. Staged policy file rejects mismatched SHA-256 and succeeds + self-deletes with valid SHA-256
        val pendingFile = File(context.cacheDir, "pending_policy.json")
        val policyBytes = DetoxTestFixtures.fullUserPolicy().toJsonString(2).toByteArray(Charsets.UTF_8)
        pendingFile.writeBytes(policyBytes)

        val badSha = Intent(AdminCommandReceiver.ACTION_ADMIN_COMMAND).apply {
            putExtra(AdminCommandReceiver.EXTRA_COMMAND, AdminCommandReceiver.CMD_APPLY_POLICY)
            putExtra(AdminCommandReceiver.EXTRA_TOKEN, secretToken)
            putExtra(AdminCommandReceiver.EXTRA_POLICY_PATH, pendingFile.absolutePath)
            putExtra(AdminCommandReceiver.EXTRA_POLICY_SHA256, "0".repeat(64))
        }
        assertEquals(Activity.RESULT_CANCELED, receiver.executeForResult(context, badSha).first)

        val lockWithPolicy = Intent(AdminCommandReceiver.ACTION_ADMIN_COMMAND).apply {
            putExtra(AdminCommandReceiver.EXTRA_COMMAND, AdminCommandReceiver.CMD_LOCK)
            putExtra(AdminCommandReceiver.EXTRA_TOKEN, secretToken)
            putExtra(AdminCommandReceiver.EXTRA_POLICY_PATH, pendingFile.absolutePath)
            putExtra(AdminCommandReceiver.EXTRA_POLICY_SHA256, sha256Hex(policyBytes))
        }
        val (lockCode, lockBody) = receiver.executeForResult(context, lockWithPolicy)
        assertEquals(Activity.RESULT_OK, lockCode)
        assertTrue(JSONObject(lockBody).getBoolean("ok"))
        assertFalse(pendingFile.exists())
        assertTrue(dpm.isApplicationHidden(admin, DetoxTestFixtures.PKG_YOUTUBE))

        // 4. Maintenance ON / OFF transitions work over authenticated commands
        val maintOn = Intent(AdminCommandReceiver.ACTION_ADMIN_COMMAND).apply {
            putExtra(AdminCommandReceiver.EXTRA_COMMAND, AdminCommandReceiver.CMD_MAINTENANCE_ON)
            putExtra(AdminCommandReceiver.EXTRA_TOKEN, secretToken)
            putExtra(AdminCommandReceiver.EXTRA_MINUTES, 10)
        }
        assertEquals(Activity.RESULT_OK, receiver.executeForResult(context, maintOn).first)
        assertFalse(PolicyStore(context).isLocked())
        assertFalse(dpm.isApplicationHidden(admin, DetoxTestFixtures.PKG_YOUTUBE))

        val maintOff = Intent(AdminCommandReceiver.ACTION_ADMIN_COMMAND).apply {
            putExtra(AdminCommandReceiver.EXTRA_COMMAND, AdminCommandReceiver.CMD_MAINTENANCE_OFF)
            putExtra(AdminCommandReceiver.EXTRA_TOKEN, secretToken)
        }
        assertEquals(Activity.RESULT_OK, receiver.executeForResult(context, maintOff).first)
        assertTrue(PolicyStore(context).isLocked())
        assertTrue(dpm.isApplicationHidden(admin, DetoxTestFixtures.PKG_YOUTUBE))
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
