package com.detoxos

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.provider.Settings
import com.detoxos.dpc.DetoxDeviceAdminReceiver
import com.detoxos.model.AllowedApp
import com.detoxos.model.AllowedWebsite
import com.detoxos.model.DefaultUtilities
import com.detoxos.model.DetoxPolicy
import org.robolectric.Shadows

object DetoxTestFixtures {

    const val PKG_TESLA = "com.teslamotors.tesla"
    const val PKG_FITNESS_FIRST_SEA = "com.innovatise.fitnessfirst"
    const val PKG_FITNESS_FIRST_ALT = "com.flg.kubofitapp.ff"
    const val PKG_CHATGPT = "com.openai.chatgpt"
    const val PKG_GROK = "ai.x.grok"
    const val PKG_GROK_BOT = "ai.x.grok.bot"
    const val PKG_GEMINI = "com.google.android.apps.bard"
    const val PKG_GOOGLE_APP = "com.google.android.googlequicksearchbox"
    const val PKG_CLAUDE = "com.anthropic.claude"
    const val PKG_MAPS = "com.google.android.apps.maps"
    const val PKG_DIALER = "com.google.android.dialer"
    const val PKG_SMS = "com.google.android.apps.messaging"
    const val PKG_CAMERA = "com.android.camera"
    const val PKG_CALCULATOR = "com.miui.calculator"
    const val PKG_CONTACTS = "com.google.android.contacts"
    const val PKG_GMS = "com.google.android.gms"
    const val PKG_PLAY_STORE = "com.android.vending"
    const val PKG_SETTINGS = "com.android.settings"
    const val PKG_YOUTUBE = "com.google.android.youtube"
    const val PKG_TIKTOK = "com.ss.android.ugc.trill"
    const val PKG_CHROME = "com.android.chrome"
    const val PKG_MI_BROWSER = "com.mi.globalbrowser"
    const val PKG_SWIFTKEY_IME = "com.touchtype.swiftkey"

    fun fullUserPolicy(): DetoxPolicy = DetoxPolicy(
        schemaVersion = 1,
        deviceName = "My Detox Phone",
        defaultUtilities = DefaultUtilities(
            calculator = true,
            camera = true,
            sms = true,
            phone = true,
            contacts = true,
            maps = true
        ),
        allowedApps = listOf(
            AllowedApp(PKG_TESLA, "Tesla"),
            AllowedApp(PKG_FITNESS_FIRST_SEA, "Fitness First SEA"),
            AllowedApp(PKG_FITNESS_FIRST_ALT, "Fitness First"),
            AllowedApp(PKG_CHATGPT, "ChatGPT"),
            AllowedApp(PKG_GROK, "Grok"),
            AllowedApp(PKG_GROK_BOT, "Grok Bot"),
            AllowedApp(PKG_GEMINI, "Gemini"),
            AllowedApp(PKG_CLAUDE, "Claude"),
            AllowedApp(PKG_MAPS, "Google Maps")
        ),
        allowedWebsites = listOf(
            AllowedWebsite(
                id = "rekoop-asia",
                label = "REKOOP Asia",
                url = "https://www.app.rekoop.asia/"
            )
        ),
        notificationOnlyApps = DetoxPolicy.defaultNotificationOnlyRules()
    )

    fun enableDeviceOwner(context: Context): ComponentName {
        val dpm = context.getSystemService(DevicePolicyManager::class.java)
        val admin = DetoxDeviceAdminReceiver.componentName(context)
        val shadowDpm = Shadows.shadowOf(dpm)
        shadowDpm.setActiveAdmin(admin)
        shadowDpm.setDeviceOwner(admin)
        return admin
    }

    fun installRealisticDeviceApps(context: Context) {
        val launcherApps = linkedMapOf(
            PKG_TESLA to "Tesla",
            PKG_FITNESS_FIRST_SEA to "Fitness First SEA",
            PKG_CHATGPT to "ChatGPT",
            PKG_GROK to "Grok",
            PKG_GROK_BOT to "Grok Bot",
            PKG_GEMINI to "Gemini",
            PKG_GOOGLE_APP to "Google",
            PKG_CLAUDE to "Claude",
            PKG_MAPS to "Google Maps",
            PKG_DIALER to "Phone",
            PKG_SMS to "Messages",
            PKG_CAMERA to "Camera",
            PKG_CALCULATOR to "Calculator",
            PKG_CONTACTS to "Contacts",
            PKG_GMS to "Google Play services",
            PKG_PLAY_STORE to "Google Play Store",
            PKG_SETTINGS to "Settings",
            DetoxPolicy.LARK_INTERNATIONAL_PACKAGE to "Lark",
            DetoxPolicy.FEISHU_PACKAGE to "Feishu",
            PKG_YOUTUBE to "YouTube",
            PKG_TIKTOK to "TikTok",
            PKG_CHROME to "Chrome",
            PKG_MI_BROWSER to "Mi Browser"
        )
        for ((pkg, label) in launcherApps) {
            installLauncherApp(context, pkg, label)
        }
        installPackageOnly(context, PKG_SWIFTKEY_IME, "SwiftKey")
        Settings.Secure.putString(
            context.contentResolver,
            Settings.Secure.DEFAULT_INPUT_METHOD,
            "$PKG_SWIFTKEY_IME/.KeyboardService"
        )
    }

    fun installLauncherApp(context: Context, pkg: String, label: String) {
        installPackageOnly(context, pkg, label)
        val shadowPm = Shadows.shadowOf(context.packageManager)
        val component = ComponentName(pkg, "$pkg.MainActivity")
        val appInfo = ApplicationInfo().apply {
            packageName = pkg
            name = label
            nonLocalizedLabel = label
        }
        shadowPm.addOrUpdateActivity(
            ActivityInfo().apply {
                packageName = pkg
                name = component.className
                applicationInfo = appInfo
                nonLocalizedLabel = label
                exported = true
            }
        )
        shadowPm.addIntentFilterForActivity(
            component,
            IntentFilter(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                addCategory(Intent.CATEGORY_DEFAULT)
            }
        )
    }

    fun installPackageOnly(context: Context, pkg: String, label: String) {
        val shadowPm = Shadows.shadowOf(context.packageManager)
        val appInfo = ApplicationInfo().apply {
            packageName = pkg
            name = label
            nonLocalizedLabel = label
        }
        shadowPm.installPackage(
            PackageInfo().apply {
                packageName = pkg
                applicationInfo = appInfo
            }
        )
    }
}
