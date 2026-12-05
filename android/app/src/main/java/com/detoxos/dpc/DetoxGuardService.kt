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

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            return
        }
        val pkg = event.packageName?.toString()?.trim().orEmpty()
        if (pkg.isEmpty()) return

        val store = PolicyStore(this)
        if (!store.isLocked()) return

        val policy = store.getPolicy()
        if (!policy.lockOptions.useAccessibilityGuard) return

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

        if (pkg in allowed) return

        val now = SystemClock.elapsedRealtime()
        if (now - lastRedirectMs < 350L) return
        lastRedirectMs = now

        Log.w(TAG, "Blocked non-allowlisted foreground window: $pkg")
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

    companion object {
        private const val TAG = "DetoxGuardService"
    }
}
