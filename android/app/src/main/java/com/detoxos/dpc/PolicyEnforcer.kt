package com.detoxos.dpc

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.app.admin.DevicePolicyManager
import android.app.admin.FactoryResetProtectionPolicy
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.UserManager
import android.util.Log
import com.detoxos.model.DetoxPolicy
import com.detoxos.storage.PolicyStore
import com.detoxos.ui.LauncherActivity

object PolicyEnforcer {
    private const val TAG = "PolicyEnforcer"
    const val ACTION_MAINTENANCE_EXPIRED = "com.detoxos.action.MAINTENANCE_EXPIRED"

    private val LOCK_USER_RESTRICTIONS = listOf(
        UserManager.DISALLOW_INSTALL_APPS,
        UserManager.DISALLOW_UNINSTALL_APPS,
        UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES,
        UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY,
        UserManager.DISALLOW_SAFE_BOOT,
        UserManager.DISALLOW_FACTORY_RESET,
        UserManager.DISALLOW_ADD_USER,
        UserManager.DISALLOW_REMOVE_USER,
        UserManager.DISALLOW_MOUNT_PHYSICAL_MEDIA
    )

    fun isDeviceOwner(context: Context): Boolean {
        val dpm = context.getSystemService(DevicePolicyManager::class.java) ?: return false
        return dpm.isDeviceOwnerApp(context.packageName)
    }

    fun applyLock(context: Context, policy: DetoxPolicy): Result<String> {
        val appContext = context.applicationContext
        val dpm = appContext.getSystemService(DevicePolicyManager::class.java)
            ?: return Result.failure(IllegalStateException("DevicePolicyManager unavailable"))
        val admin = DetoxDeviceAdminReceiver.componentName(appContext)
        if (!dpm.isDeviceOwnerApp(appContext.packageName)) {
            return Result.failure(IllegalStateException("App is not Device Owner"))
        }

        val store = PolicyStore(appContext)
        store.savePolicy(policy)

        val resolvedUtilities = UtilityResolver.resolveUtilities(appContext, policy.defaultUtilities)
        val utilityPackages = resolvedUtilities.mapTo(mutableSetOf()) { it.packageName }
        val activeIme = UtilityResolver.getActiveImePackage(appContext)
        val extraIncall = UtilityResolver.resolveExtraIncallPackages(appContext)

        // 1. Ensure notification-only apps & allowed apps are NEVER hidden or suspended
        val allowedSet = policy.allowedApps.mapTo(mutableSetOf()) { it.packageName }
        val ensureVisible = buildSet {
            addAll(utilityPackages)
            addAll(allowedSet)
            addAll(UtilityResolver.expandRuntimeDependencies(allowedSet))
            policy.notificationOnlyApps.forEach { add(it.packageName) }
            add("com.android.vending")
            add("com.google.android.gms")
            add("com.google.android.gsf")
            add(UtilityResolver.MIUI_SECURITY_CENTER_PACKAGE)
            if (policy.lockOptions.allowChromeCustomTabs) {
                add(UtilityResolver.CHROME_PACKAGE)
            }
            activeIme?.let { add(it) }
        }
        ensureVisible.forEach { pkg ->
            runCatching { dpm.setApplicationHidden(admin, pkg, false) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                runCatching { dpm.setPackagesSuspended(admin, arrayOf(pkg), false) }
            }
        }

        // 2. Configure Lock Task Mode packages & features
        if (policy.lockOptions.useLockTaskMode) {
            val lockTaskPackages = UtilityResolver.buildLockTaskPackages(
                policy = policy,
                resolvedUtilityPackages = utilityPackages,
                extraResolvedIncallPackages = extraIncall
            )
            dpm.setLockTaskPackages(admin, lockTaskPackages.toTypedArray())

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                var features = DevicePolicyManager.LOCK_TASK_FEATURE_HOME or
                    DevicePolicyManager.LOCK_TASK_FEATURE_SYSTEM_INFO or
                    DevicePolicyManager.LOCK_TASK_FEATURE_GLOBAL_ACTIONS or
                    DevicePolicyManager.LOCK_TASK_FEATURE_KEYGUARD
                if (policy.lockOptions.enableNotificationsInLockTask) {
                    features = features or DevicePolicyManager.LOCK_TASK_FEATURE_NOTIFICATIONS
                }
                if (policy.lockOptions.enableOverviewRecentsInLockTask) {
                    features = features or DevicePolicyManager.LOCK_TASK_FEATURE_OVERVIEW
                }
                runCatching { dpm.setLockTaskFeatures(admin, features) }
                    .onFailure { Log.w(TAG, "setLockTaskFeatures failed: ${it.message}") }
            }
        } else {
            runCatching { dpm.setLockTaskPackages(admin, emptyArray()) }
        }

        // 3. Pin DetoxOS Launcher as the persistent Home activity
        pinHomeLauncher(appContext, dpm, admin)

        // 4. Apply UserManager restrictions
        LOCK_USER_RESTRICTIONS.forEach { restriction ->
            runCatching { dpm.addUserRestriction(admin, restriction) }
                .onFailure { Log.w(TAG, "addUserRestriction($restriction) failed: ${it.message}") }
        }
        if (policy.lockOptions.blockUsbDebugging) {
            runCatching { dpm.addUserRestriction(admin, UserManager.DISALLOW_DEBUGGING_FEATURES) }
        } else {
            runCatching { dpm.clearUserRestriction(admin, UserManager.DISALLOW_DEBUGGING_FEATURES) }
        }

        // 5. Block uninstall of DetoxOS and notification-only apps (Lark / Feishu)
        runCatching { dpm.setUninstallBlocked(admin, appContext.packageName, true) }
        policy.notificationOnlyApps.forEach { rule ->
            runCatching { dpm.setUninstallBlocked(admin, rule.packageName, true) }
        }

        // 6. Hide unallowed launcher apps & third-party browsers (safely preserving protected apps)
        val protectedPackages = UtilityResolver.buildProtectedPackages(
            policy = policy,
            resolvedUtilityPackages = utilityPackages,
            activeImePackage = activeIme,
            extraProtected = extraIncall
        )
        val previouslyHidden = store.getHiddenPackages()
        if (policy.lockOptions.hideUnallowedLauncherApps) {
            val candidatesToHide = findHideableLauncherAndBrowserPackages(appContext, protectedPackages)
            val nowHidden = mutableSetOf<String>()

            // Unhide anything that was previously hidden but is now allowed/protected; preserve still-hidden ones
            for (oldPkg in previouslyHidden) {
                if (oldPkg in protectedPackages) {
                    runCatching { dpm.setApplicationHidden(admin, oldPkg, false) }
                } else {
                    nowHidden.add(oldPkg)
                }
            }
            for (pkg in candidatesToHide) {
                val hidden = runCatching { dpm.setApplicationHidden(admin, pkg, true) }.getOrDefault(false)
                if (hidden) {
                    nowHidden.add(pkg)
                }
            }
            store.setHiddenPackages(nowHidden)
        } else {
            unhideTrackedPackages(appContext, dpm, admin, store)
        }

        // 7. Auto-grant key runtime permissions to DetoxOS
        autoGrantDetoxPermissions(appContext, dpm, admin)

        // 8. Restrict third-party Accessibility Services (allow DetoxOS + system services)
        runCatching {
            dpm.setPermittedAccessibilityServices(admin, listOf(appContext.packageName))
        }

        // 9. Apply optional Factory Reset Protection policy (Pixel/Google devices, API 30+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val frpAccounts = policy.lockOptions.frpGoogleAccountIds
            if (frpAccounts.isNotEmpty()) {
                runCatching {
                    val frp = FactoryResetProtectionPolicy.Builder()
                        .setFactoryResetProtectionAccounts(frpAccounts)
                        .setFactoryResetProtectionEnabled(true)
                        .build()
                    dpm.setFactoryResetProtectionPolicy(admin, frp)
                }.onFailure { Log.w(TAG, "setFactoryResetProtectionPolicy failed: ${it.message}") }
            }
        }

        cancelMaintenanceAlarm(appContext)
        store.setMaintenanceUntilMs(0L)
        store.setLocked(true)

        return Result.success(
            "Locked: ${resolvedUtilities.size} utilities, ${policy.allowedApps.size} apps, " +
                "${policy.allowedWebsites.size} sites, ${policy.notificationOnlyApps.size} notification-only apps"
        )
    }

    fun enterMaintenanceMode(context: Context, durationMinutes: Int): Result<String> {
        val appContext = context.applicationContext
        val dpm = appContext.getSystemService(DevicePolicyManager::class.java)
            ?: return Result.failure(IllegalStateException("DevicePolicyManager unavailable"))
        val admin = DetoxDeviceAdminReceiver.componentName(appContext)
        if (!dpm.isDeviceOwnerApp(appContext.packageName)) {
            return Result.failure(IllegalStateException("App is not Device Owner"))
        }

        val store = PolicyStore(appContext)
        store.setLocked(false)

        // Exit lock task mode and restore normal launcher routing
        runCatching { dpm.setLockTaskPackages(admin, emptyArray()) }
        runCatching { dpm.clearPackagePersistentPreferredActivities(admin, appContext.packageName) }

        // Restore restrictions so apps can be installed/signed into/updated
        LOCK_USER_RESTRICTIONS.forEach { restriction ->
            runCatching { dpm.clearUserRestriction(admin, restriction) }
        }
        runCatching { dpm.clearUserRestriction(admin, UserManager.DISALLOW_DEBUGGING_FEATURES) }

        // Unhide all apps previously hidden by DetoxOS
        unhideTrackedPackages(appContext, dpm, admin, store)

        if (durationMinutes > 0) {
            val untilMs = System.currentTimeMillis() + (durationMinutes * 60_000L)
            store.setMaintenanceUntilMs(untilMs)
            scheduleMaintenanceRelock(appContext, untilMs)
            return Result.success("Maintenance mode enabled for $durationMinutes minute(s)")
        } else {
            cancelMaintenanceAlarm(appContext)
            store.setMaintenanceUntilMs(0L)
            return Result.success("Maintenance mode enabled (no auto-relock timer)")
        }
    }

    fun unprovisionDeviceOwner(context: Context): Result<String> {
        val appContext = context.applicationContext
        val dpm = appContext.getSystemService(DevicePolicyManager::class.java)
            ?: return Result.failure(IllegalStateException("DevicePolicyManager unavailable"))
        val admin = DetoxDeviceAdminReceiver.componentName(appContext)
        val store = PolicyStore(appContext)

        cancelMaintenanceAlarm(appContext)
        store.setLocked(false)
        store.setMaintenanceUntilMs(0L)

        if (dpm.isDeviceOwnerApp(appContext.packageName)) {
            runCatching { dpm.setLockTaskPackages(admin, emptyArray()) }
            runCatching { dpm.clearPackagePersistentPreferredActivities(admin, appContext.packageName) }
            LOCK_USER_RESTRICTIONS.forEach { restriction ->
                runCatching { dpm.clearUserRestriction(admin, restriction) }
            }
            runCatching { dpm.clearUserRestriction(admin, UserManager.DISALLOW_DEBUGGING_FEATURES) }

            unhideTrackedPackages(appContext, dpm, admin, store)
            val policy = store.getPolicy()
            runCatching { dpm.setUninstallBlocked(admin, appContext.packageName, false) }
            policy.notificationOnlyApps.forEach {
                runCatching { dpm.setUninstallBlocked(admin, it.packageName, false) }
            }
            runCatching { dpm.setPermittedAccessibilityServices(admin, null) }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                runCatching { dpm.setFactoryResetProtectionPolicy(admin, null) }
            }

            @Suppress("DEPRECATION")
            val cleared = runCatching {
                dpm.clearDeviceOwnerApp(appContext.packageName)
                true
            }.getOrDefault(false)

            store.clearAllOnUnprovision()
            return if (cleared) {
                Result.success("Device Owner cleanly removed and all apps restored")
            } else {
                Result.failure(IllegalStateException("Failed to clear Device Owner app"))
            }
        }

        store.clearAllOnUnprovision()
        return Result.success("App was not Device Owner; local state cleared")
    }

    private fun pinHomeLauncher(
        context: Context,
        dpm: DevicePolicyManager,
        admin: ComponentName
    ) {
        val filter = IntentFilter(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            addCategory(Intent.CATEGORY_DEFAULT)
        }
        val launcher = ComponentName(context, LauncherActivity::class.java)
        runCatching { dpm.addPersistentPreferredActivity(admin, filter, launcher) }
            .onFailure { Log.w(TAG, "addPersistentPreferredActivity failed: ${it.message}") }
    }

    private fun findHideableLauncherAndBrowserPackages(
        context: Context,
        protectedPackages: Set<String>
    ): Set<String> {
        val pm = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = pm.queryIntentActivities(
            launcherIntent,
            PackageManager.MATCH_DISABLED_COMPONENTS or PackageManager.MATCH_ALL
        )
        val candidates = mutableSetOf<String>()
        for (resolveInfo in activities) {
            val pkg = resolveInfo.activityInfo?.packageName ?: continue
            if (pkg !in protectedPackages) {
                candidates.add(pkg)
            }
        }
        for (browserPkg in UtilityResolver.KNOWN_BROWSER_PACKAGES) {
            if (browserPkg !in protectedPackages && UtilityResolver.isPackageInstalled(pm, browserPkg)) {
                candidates.add(browserPkg)
            }
        }
        return candidates
    }

    private fun unhideTrackedPackages(
        context: Context,
        dpm: DevicePolicyManager,
        admin: ComponentName,
        store: PolicyStore
    ) {
        val toUnhide = store.getHiddenPackages().toMutableSet()
        @Suppress("DEPRECATION")
        val allPackages = runCatching {
            context.packageManager.getInstalledPackages(PackageManager.MATCH_UNINSTALLED_PACKAGES)
        }.getOrDefault(emptyList())
        for (pkgInfo in allPackages) {
            val pkg = pkgInfo.packageName ?: continue
            if (runCatching { dpm.isApplicationHidden(admin, pkg) }.getOrDefault(false)) {
                toUnhide.add(pkg)
            }
        }
        for (pkg in toUnhide) {
            runCatching { dpm.setApplicationHidden(admin, pkg, false) }
        }
        store.setHiddenPackages(emptySet())
    }

    private fun autoGrantDetoxPermissions(
        context: Context,
        dpm: DevicePolicyManager,
        admin: ComponentName
    ) {
        val perms = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_CONNECT)
                add(Manifest.permission.BLUETOOTH_SCAN)
            }
            add(Manifest.permission.CAMERA)
        }
        for (perm in perms) {
            runCatching {
                dpm.setPermissionGrantState(
                    admin,
                    context.packageName,
                    perm,
                    DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED
                )
            }
        }
    }

    private fun scheduleMaintenanceRelock(context: Context, triggerAtMs: Long) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val pi = maintenancePendingIntent(context)
        runCatching {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
        }
    }

    private fun cancelMaintenanceAlarm(context: Context) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        alarmManager.cancel(maintenancePendingIntent(context))
    }

    private fun maintenancePendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, BootAndMaintenanceReceiver::class.java).apply {
            action = ACTION_MAINTENANCE_EXPIRED
        }
        return PendingIntent.getBroadcast(
            context,
            9001,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
