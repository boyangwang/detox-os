package com.detoxos.dpc

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.detoxos.storage.PolicyStore
import com.detoxos.ui.LauncherActivity

class BootAndMaintenanceReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val store = PolicyStore(context)
        Log.i(TAG, "Received $action")

        when (action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                val maintenanceUntil = store.getMaintenanceUntilMs()
                val shouldLock = store.isLocked() ||
                    (maintenanceUntil > 0L && System.currentTimeMillis() >= maintenanceUntil)

                if (shouldLock && PolicyEnforcer.isDeviceOwner(context)) {
                    PolicyEnforcer.applyLock(context, store.getPolicy())
                    runCatching {
                        context.startActivity(
                            Intent(context, LauncherActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            }
                        )
                    }
                }
            }

            PolicyEnforcer.ACTION_MAINTENANCE_EXPIRED -> {
                if (PolicyEnforcer.isDeviceOwner(context)) {
                    PolicyEnforcer.applyLock(context, store.getPolicy())
                    runCatching {
                        context.startActivity(
                            Intent(context, LauncherActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            }
                        )
                    }
                }
            }
        }
    }

    companion object {
        private const val TAG = "BootMaintReceiver"
    }
}
