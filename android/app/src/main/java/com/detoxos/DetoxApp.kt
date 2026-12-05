package com.detoxos

import android.app.Application
import com.detoxos.notifications.UrgentAlertNotifier

class DetoxApp : Application() {
    override fun onCreate() {
        super.onCreate()
        UrgentAlertNotifier.ensureChannel(this)
    }
}
