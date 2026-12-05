package com.detoxos.ui

import com.detoxos.dpc.ResolvedUtility
import com.detoxos.model.AllowedWebsite
import com.detoxos.model.DetoxPolicy

sealed class LauncherItem {
    data class SectionHeader(val title: String) : LauncherItem()
    data class AppEntry(
        val label: String,
        val packageName: String,
        val utilityKey: String?,
        val installed: Boolean
    ) : LauncherItem()

    data class WebsiteEntry(val site: AllowedWebsite) : LauncherItem()
}

object LauncherItemBuilder {

    fun build(
        policy: DetoxPolicy,
        resolvedUtilities: List<ResolvedUtility>,
        showUninstalledHints: Boolean,
        isPackageInstalled: (String) -> Boolean,
        resolveAppLabel: (String) -> String?
    ): List<LauncherItem> {
        val items = mutableListOf<LauncherItem>()
        val seenPackages = mutableSetOf<String>()
        val notificationOnlyPackages = policy.notificationOnlyApps.mapTo(mutableSetOf()) { it.packageName }

        // 1. Essential Utilities
        for (util in resolvedUtilities) {
            if (util.packageName in notificationOnlyPackages) continue
            if (seenPackages.add(util.packageName)) {
                items.add(
                    LauncherItem.AppEntry(
                        label = util.label,
                        packageName = util.packageName,
                        utilityKey = util.key,
                        installed = true
                    )
                )
            }
        }

        // 2. User-allowed Apps (never show notification-only apps such as Lark/Feishu)
        for (app in policy.allowedApps) {
            if (app.packageName in notificationOnlyPackages) continue
            if (!seenPackages.add(app.packageName)) continue
            val installed = isPackageInstalled(app.packageName)
            if (!installed && !showUninstalledHints) continue

            val label = app.label?.takeIf { it.isNotBlank() }
                ?: resolveAppLabel(app.packageName)
                ?: app.packageName
            items.add(
                LauncherItem.AppEntry(
                    label = if (installed) label else "$label (not installed)",
                    packageName = app.packageName,
                    utilityKey = null,
                    installed = installed
                )
            )
        }

        // 3. Allowed Websites (only when configured)
        if (policy.allowedWebsites.isNotEmpty()) {
            items.add(LauncherItem.SectionHeader("Web"))
            for (site in policy.allowedWebsites) {
                items.add(LauncherItem.WebsiteEntry(site))
            }
        }

        if (items.isEmpty()) {
            items.add(LauncherItem.SectionHeader("No apps configured yet"))
        }

        return items
    }
}
