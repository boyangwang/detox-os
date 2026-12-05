package com.detoxos.dpc

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.provider.Telephony
import android.telecom.TelecomManager
import com.detoxos.model.DefaultUtilities
import com.detoxos.model.DetoxPolicy

data class ResolvedUtility(
    val key: String,
    val label: String,
    val packageName: String
)

object UtilityResolver {
    const val KEY_PHONE = "phone"
    const val KEY_SMS = "sms"
    const val KEY_CAMERA = "camera"
    const val KEY_CALCULATOR = "calculator"
    const val KEY_CONTACTS = "contacts"
    const val KEY_MAPS = "maps"
    const val CHROME_PACKAGE = "com.android.chrome"
    const val MIUI_SECURITY_CENTER_PACKAGE = "com.miui.securitycenter"

    val OS_INTERACTION_HELPER_PACKAGES: Set<String> = setOf(
        MIUI_SECURITY_CENTER_PACKAGE,
        "com.google.android.documentsui",
        "com.android.documentsui",
        "com.android.externalstorage",
        "com.android.providers.media",
        "com.android.providers.media.module",
        "com.android.intentresolver",
        "com.android.bluetooth",
        "com.android.nfc",
        "com.android.captiveportallogin",
        "com.google.android.captiveportallogin",
        "com.android.vpndialogs",
        "com.miui.screenshot",
        "com.android.printspooler",
        "com.android.cellbroadcastreceiver",
        "com.google.android.gsf"
    )

    val CORE_SYSTEM_PROTECTED_PACKAGES: Set<String> = setOf(
        "android",
        "com.detoxos",
        "com.android.settings",
        "com.android.systemui",
        "com.android.server.telecom",
        "com.android.incallui",
        "com.android.phone",
        "com.android.providers.telephony",
        "com.android.providers.contacts",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
        "com.lbe.security.miui",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.miui.packageinstaller",
        "com.google.android.gms",
        "com.android.vending",
        "com.google.android.webview",
        "com.android.webview",
        "com.google.android.trichromelibrary",
        "com.google.android.ext.services",
        "com.xiaomi.xmsf"
    ) + OS_INTERACTION_HELPER_PACKAGES

    val LOCK_TASK_SYSTEM_HELPERS: Set<String> = setOf(
        "com.detoxos",
        "com.google.android.gms",
        "com.google.android.permissioncontroller",
        "com.android.permissioncontroller",
        "com.lbe.security.miui",
        "com.android.server.telecom",
        "com.android.incallui",
        "com.android.phone"
    ) + OS_INTERACTION_HELPER_PACKAGES

    val KNOWN_BROWSER_PACKAGES: Set<String> = setOf(
        "com.android.chrome",
        "com.chrome.beta",
        "com.chrome.dev",
        "com.mi.globalbrowser",
        "com.android.browser",
        "org.mozilla.firefox",
        "org.mozilla.fenix",
        "com.microsoft.emmx",
        "com.brave.browser",
        "com.opera.browser",
        "com.opera.mini.native",
        "com.sec.android.app.sbrowser",
        "com.UCMobile.intl",
        "com.duckduckgo.mobile.android"
    )

    val EXPLICITLY_BLOCKED_UI_PACKAGES: Set<String> = KNOWN_BROWSER_PACKAGES + setOf(
        "com.android.vending",
        "com.android.settings",
        "com.google.android.youtube",
        "com.google.android.apps.youtube.music"
    )

    fun resolveUtilities(context: Context, utilities: DefaultUtilities): List<ResolvedUtility> {
        val pm = context.packageManager
        val result = mutableListOf<ResolvedUtility>()

        if (utilities.phone) {
            resolvePhonePackage(context, pm)?.let {
                result.add(ResolvedUtility(KEY_PHONE, "Phone", it))
            }
        }
        if (utilities.sms) {
            resolveSmsPackage(context, pm)?.let {
                result.add(ResolvedUtility(KEY_SMS, "Messages", it))
            }
        }
        if (utilities.camera) {
            resolveCameraPackage(pm)?.let {
                result.add(ResolvedUtility(KEY_CAMERA, "Camera", it))
            }
        }
        if (utilities.calculator) {
            resolveCalculatorPackage(pm)?.let {
                result.add(ResolvedUtility(KEY_CALCULATOR, "Calculator", it))
            }
        }
        if (utilities.contacts) {
            resolveContactsPackage(pm)?.let {
                result.add(ResolvedUtility(KEY_CONTACTS, "Contacts", it))
            }
        }
        if (utilities.maps) {
            resolveMapsPackage(pm)?.let {
                result.add(ResolvedUtility(KEY_MAPS, "Maps", it))
            }
        }
        return result
    }

    fun getActiveImePackage(context: Context): String? {
        val raw = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        }.getOrNull() ?: return null
        return raw.substringBefore('/').trim().ifEmpty { null }
    }

    fun resolveExtraIncallPackages(context: Context): Set<String> {
        val pm = context.packageManager
        val candidates = listOf(
            "com.google.android.dialer",
            "com.android.dialer",
            "com.android.incallui",
            "com.android.server.telecom",
            "com.android.phone",
            "com.android.contacts"
        )
        val installed = candidates.filterTo(mutableSetOf()) { isPackageInstalled(pm, it) }
        val telecom = context.getSystemService(TelecomManager::class.java)
        telecom?.defaultDialerPackage?.takeIf { it.isNotBlank() }?.let { installed.add(it) }
        return installed
    }

    val APP_RUNTIME_DEPENDENCIES: Map<String, Set<String>> = mapOf(
        // Gemini Android app delegates assistant UI / login / query handoff to the Google App
        "com.google.android.apps.bard" to setOf("com.google.android.googlequicksearchbox")
    )

    fun expandRuntimeDependencies(allowedPackages: Set<String>): Set<String> = buildSet {
        for (pkg in allowedPackages) {
            APP_RUNTIME_DEPENDENCIES[pkg]?.let { addAll(it) }
        }
    }

    fun buildProtectedPackages(
        policy: DetoxPolicy,
        resolvedUtilityPackages: Set<String>,
        activeImePackage: String?,
        extraProtected: Set<String> = emptySet()
    ): Set<String> {
        val allowed = policy.allowedApps.mapTo(mutableSetOf()) { it.packageName }
        return buildSet {
            addAll(CORE_SYSTEM_PROTECTED_PACKAGES)
            addAll(resolvedUtilityPackages)
            addAll(allowed)
            addAll(expandRuntimeDependencies(allowed))
            policy.notificationOnlyApps.forEach { add(it.packageName) }
            policy.lockOptions.extraSystemLockTaskPackages.forEach { add(it) }
            if (policy.lockOptions.allowChromeCustomTabs) {
                add(CHROME_PACKAGE)
            }
            activeImePackage?.takeIf { it.isNotBlank() }?.let { add(it) }
            addAll(extraProtected)
        }
    }

    fun buildLockTaskPackages(
        policy: DetoxPolicy,
        resolvedUtilityPackages: Set<String>,
        extraResolvedIncallPackages: Set<String> = emptySet()
    ): Set<String> {
        val explicitlyAllowed = policy.allowedApps.mapTo(mutableSetOf()) { it.packageName }
        val notificationOnly = policy.notificationOnlyApps.mapTo(mutableSetOf()) { it.packageName }
        val runtimeDeps = expandRuntimeDependencies(explicitlyAllowed)

        val result = mutableSetOf<String>()
        result.addAll(LOCK_TASK_SYSTEM_HELPERS)
        result.addAll(resolvedUtilityPackages)
        result.addAll(explicitlyAllowed)
        result.addAll(runtimeDeps)
        result.addAll(policy.lockOptions.extraSystemLockTaskPackages)
        result.addAll(extraResolvedIncallPackages)
        if (policy.lockOptions.allowChromeCustomTabs) {
            result.add(CHROME_PACKAGE)
        }

        // Never allow notification-only apps (e.g. Lark/Feishu) inside Lock Task Mode
        result.removeAll(notificationOnly)

        // Never allow blocked UI traps (Play Store, Settings, browsers) unless explicitly allowlisted
        for (blocked in EXPLICITLY_BLOCKED_UI_PACKAGES) {
            if (blocked == CHROME_PACKAGE && policy.lockOptions.allowChromeCustomTabs) {
                continue
            }
            if (blocked !in explicitlyAllowed && blocked !in resolvedUtilityPackages) {
                result.remove(blocked)
            }
        }
        return result
    }

    fun buildAccessibilityAllowedPackages(
        policy: DetoxPolicy,
        resolvedUtilityPackages: Set<String>,
        activeImePackage: String?,
        extraResolvedIncallPackages: Set<String> = emptySet()
    ): Set<String> {
        val result = buildLockTaskPackages(policy, resolvedUtilityPackages, extraResolvedIncallPackages)
            .toMutableSet()
        result.add("android")
        result.add("com.android.systemui")
        result.add("com.detoxos")
        result.add("com.google.android.inputmethod.latin")
        activeImePackage?.takeIf { it.isNotBlank() }?.let { result.add(it) }

        val explicitlyAllowed = policy.allowedApps.mapTo(mutableSetOf()) { it.packageName }
        if (CHROME_PACKAGE !in explicitlyAllowed) {
            // Chrome Custom Tabs are checked selectively by class name inside DetoxGuardService
            result.remove(CHROME_PACKAGE)
        }

        val notificationOnly = policy.notificationOnlyApps.mapTo(mutableSetOf()) { it.packageName }
        result.removeAll(notificationOnly)
        return result
    }

    fun isChromeCustomTabActivity(className: String): Boolean {
        if (className.isBlank()) return false
        return className.contains("CustomTabActivity", ignoreCase = true) ||
            className.contains("AuthTabActivity", ignoreCase = true) ||
            className.contains("LightweightFirstRunActivity", ignoreCase = true)
    }

    fun isChromeLauncherTrampoline(className: String): Boolean =
        className.equals("org.chromium.chrome.browser.document.ChromeLauncherActivity", ignoreCase = true) ||
            className.equals("com.google.android.apps.chrome.IntentDispatcher", ignoreCase = true)

    fun isChromeCustomTabOverlay(className: String): Boolean {
        if (className.isBlank()) return false
        if (className.equals("com.google.android.apps.chrome.Main", ignoreCase = true)) return false
        if (className.contains("Activity", ignoreCase = true)) return false
        if (className.contains("Tabbed", ignoreCase = true)) return false
        if (className.contains("Incognito", ignoreCase = true)) return false
        if (className.endsWith("Launcher", ignoreCase = true)) return false
        return true
    }

    fun isPackageInstalled(pm: PackageManager, packageName: String): Boolean =
        runCatching {
            pm.getPackageInfo(packageName, 0)
            true
        }.getOrDefault(false)

    private fun resolvePhonePackage(context: Context, pm: PackageManager): String? {
        val telecom = context.getSystemService(TelecomManager::class.java)
        val defaultDialer = telecom?.defaultDialerPackage
        if (!defaultDialer.isNullOrBlank() && isPackageInstalled(pm, defaultDialer)) {
            return defaultDialer
        }
        return firstInstalled(
            pm,
            listOf(
                "com.google.android.dialer",
                "com.android.dialer",
                "com.android.contacts"
            )
        ) ?: resolveIntentPackage(pm, Intent(Intent.ACTION_DIAL))
    }

    private fun resolveSmsPackage(context: Context, pm: PackageManager): String? {
        val defaultSms = runCatching { Telephony.Sms.getDefaultSmsPackage(context) }.getOrNull()
        if (!defaultSms.isNullOrBlank() && isPackageInstalled(pm, defaultSms)) {
            return defaultSms
        }
        return resolveCategoryPackage(pm, Intent.CATEGORY_APP_MESSAGING) ?: firstInstalled(
            pm,
            listOf(
                "com.google.android.apps.messaging",
                "com.android.mms",
                "com.android.messaging"
            )
        )
    }

    private fun resolveCameraPackage(pm: PackageManager): String? {
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
        val resolved = resolveIntentPackage(pm, intent)
        if (resolved != null && resolved != "com.detoxos") return resolved
        return firstInstalled(
            pm,
            listOf(
                "com.google.android.GoogleCamera",
                "com.android.camera",
                "com.android.camera2"
            )
        )
    }

    private fun resolveCalculatorPackage(pm: PackageManager): String? {
        return resolveCategoryPackage(pm, Intent.CATEGORY_APP_CALCULATOR) ?: firstInstalled(
            pm,
            listOf(
                "com.google.android.calculator",
                "com.miui.calculator",
                "com.android.calculator2"
            )
        )
    }

    private fun resolveContactsPackage(pm: PackageManager): String? {
        val intent = Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.CONTENT_URI)
        return resolveIntentPackage(pm, intent) ?: firstInstalled(
            pm,
            listOf(
                "com.google.android.contacts",
                "com.android.contacts"
            )
        )
    }

    private fun resolveMapsPackage(pm: PackageManager): String? {
        return firstInstalled(
            pm,
            listOf(
                "com.google.android.apps.maps",
                "com.autonavi.minimap",
                "com.baidu.BaiduMap"
            )
        )
    }

    private fun resolveCategoryPackage(pm: PackageManager, category: String): String? {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(category)
        return resolveIntentPackage(pm, intent)
    }

    private fun resolveIntentPackage(pm: PackageManager, intent: Intent): String? {
        val matches = pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        val preferred = matches.firstOrNull {
            val pkg = it.activityInfo?.packageName
            !pkg.isNullOrBlank() && pkg != "android" && pkg != "com.detoxos"
        }
        return preferred?.activityInfo?.packageName
    }

    private fun firstInstalled(pm: PackageManager, candidates: List<String>): String? =
        candidates.firstOrNull { isPackageInstalled(pm, it) }
}
