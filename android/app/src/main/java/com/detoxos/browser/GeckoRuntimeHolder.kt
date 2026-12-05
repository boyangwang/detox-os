package com.detoxos.browser

import android.content.Context
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings

object GeckoRuntimeHolder {
    @Volatile
    private var runtime: GeckoRuntime? = null

    @Synchronized
    fun getOrCreate(context: Context): GeckoRuntime {
        val existing = runtime
        if (existing != null) return existing

        val settings = GeckoRuntimeSettings.Builder()
            .javaScriptEnabled(true)
            .consoleOutput(false)
            .build()

        return GeckoRuntime.create(context.applicationContext, settings).also {
            runtime = it
        }
    }
}
