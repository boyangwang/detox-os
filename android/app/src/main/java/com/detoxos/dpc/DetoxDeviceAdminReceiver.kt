package com.detoxos.dpc

import android.app.admin.DeviceAdminReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import com.detoxos.storage.PolicyStore

class DetoxDeviceAdminReceiver : DeviceAdminReceiver() {
    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        Log.i(TAG, "DetoxDeviceAdminReceiver enabled")
        val store = PolicyStore(context)
        if (store.isLocked()) {
            PolicyEnforcer.applyLock(context, store.getPolicy())
        }
    }

    override fun onProfileProvisioningComplete(context: Context, intent: Intent) {
        super.onProfileProvisioningComplete(context, intent)
        Log.i(TAG, "Profile provisioning complete")
    }

    companion object {
        private const val TAG = "DetoxDeviceAdmin"

        fun componentName(context: Context): ComponentName =
            ComponentName(context.applicationContext, DetoxDeviceAdminReceiver::class.java)
    }
}
