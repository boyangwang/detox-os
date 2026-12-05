package com.detoxos.dpc

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import com.detoxos.storage.PolicyStore
import com.detoxos.ui.LauncherActivity

class DetoxGuardService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var lastRedirectMs = -1000L
    private var inChromeCustomTab = false

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            return
        }
        val pkg = event.packageName?.toString()?.trim().orEmpty()
        if (pkg.isEmpty()) return

        val store = PolicyStore(this)
        if (!store.isLocked()) {
            inChromeCustomTab = false
            return
        }

        val policy = store.getPolicy()
        if (!policy.lockOptions.useAccessibilityGuard) {
            inChromeCustomTab = false
            return
        }

        val resolvedUtilities = UtilityResolver.resolveUtilities(this, policy.defaultUtilities)
            .mapTo(mutableSetOf()) { it.packageName }
        val activeIme = UtilityResolver.getActiveImePackage(this)
        val extraIncall = UtilityResolver.resolveExtraIncallPackages(this)

        val allowed = UtilityResolver.buildAccessibilityAllowedPackages(
            policy = policy,
            resolvedUtilityPackages = resolvedUtilities,
            activeImePackage = activeIme,
            extraResolvedIncallPackages = extraIncall
        )

        if (pkg in allowed) {
            if (!isOverlayPreservingPackage(pkg, activeIme)) {
                inChromeCustomTab = false
            }
            return
        }

        val className = event.className?.toString()?.trim().orEmpty()
        if (pkg == UtilityResolver.CHROME_PACKAGE && policy.lockOptions.allowChromeCustomTabs) {
            if (UtilityResolver.isChromeCustomTabActivity(className)) {
                inChromeCustomTab = true
                return
            }
            if (UtilityResolver.isChromeLauncherTrampoline(className)) {
                return
            }
            if (inChromeCustomTab && UtilityResolver.isChromeCustomTabOverlay(className)) {
                return
            }
        }

        inChromeCustomTab = false

        val now = SystemClock.elapsedRealtime()
        if (now - lastRedirectMs < 350L) return
        lastRedirectMs = now

        Log.w(TAG, "Blocked non-allowlisted foreground window: $pkg/$className")
        performGlobalAction(GLOBAL_ACTION_HOME)
        handler.postDelayed({
            runCatching {
                startActivity(
                    Intent(this, LauncherActivity::class.java).apply {
                        addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP
                        )
                    }
                )
            }
        }, 80L)
    }

    override fun onInterrupt() {
        // No-op
    }

    private fun isOverlayPreservingPackage(pkg: String, activeIme: String?): Boolean =
        pkg in OVERLAY_PRESERVING_PACKAGES || (!activeIme.isNullOrBlank() && pkg == activeIme)

    companion object {
        private const val TAG = "DetoxGuardService"
        private val OVERLAY_PRESERVING_PACKAGES = setOf(
            "android",
            "com.android.systemui",
            "com.google.android.gms",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.lbe.security.miui",
            UtilityResolver.MIUI_SECURITY_CENTER_PACKAGE,
            "com.google.android.documentsui",
            "com.android.documentsui",
            "com.android.providers.media",
            "com.android.providers.media.module",
            "com.android.intentresolver",
            "com.google.android.inputmethod.latin"
        )
    }
}
