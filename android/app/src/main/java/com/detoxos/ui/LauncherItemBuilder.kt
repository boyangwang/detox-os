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

    fun appKey(packageName: String): String = "app:$packageName"

    fun websiteKey(site: AllowedWebsite): String = "web:${site.id.ifBlank { site.url }}"

    fun build(
        policy: DetoxPolicy,
        resolvedUtilities: List<ResolvedUtility>,
        showUninstalledHints: Boolean,
        isPackageInstalled: (String) -> Boolean,
        resolveAppLabel: (String) -> String?,
        lastActivatedMs: Map<String, Long> = emptyMap()
    ): List<LauncherItem> {
        val seenPackages = mutableSetOf<String>()
        val notificationOnlyPackages = policy.notificationOnlyApps.mapTo(mutableSetOf()) { it.packageName }
        val appEntries = mutableListOf<LauncherItem.AppEntry>()

        // 1. Essential Utilities
        for (util in resolvedUtilities) {
            if (util.packageName in notificationOnlyPackages) continue
            if (seenPackages.add(util.packageName)) {
                appEntries.add(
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
            appEntries.add(
                LauncherItem.AppEntry(
                    label = if (installed) label else "$label (not installed)",
                    packageName = app.packageName,
                    utilityKey = null,
                    installed = installed
                )
            )
        }

        // 3. Allowed Websites
        val websiteEntries = policy.allowedWebsites.map { LauncherItem.WebsiteEntry(it) }

        val activated = mutableListOf<Triple<LauncherItem, Long, Int>>()
        val unactivatedApps = mutableListOf<LauncherItem.AppEntry>()
        val unactivatedWebsites = mutableListOf<LauncherItem.WebsiteEntry>()
        var orderIdx = 0

        for (entry in appEntries) {
            val ts = if (entry.installed) lastActivatedMs[appKey(entry.packageName)] ?: 0L else 0L
            if (ts > 0L) {
                activated.add(Triple(entry, ts, orderIdx++))
            } else {
                unactivatedApps.add(entry)
            }
        }

        for (entry in websiteEntries) {
            val ts = lastActivatedMs[websiteKey(entry.site)] ?: 0L
            if (ts > 0L) {
                activated.add(Triple(entry, ts, orderIdx++))
            } else {
                unactivatedWebsites.add(entry)
            }
        }

        activated.sortWith(compareByDescending<Triple<LauncherItem, Long, Int>> { it.second }.thenBy { it.third })

        val items = mutableListOf<LauncherItem>()
        activated.forEach { items.add(it.first) }
        items.addAll(unactivatedApps)

        if (unactivatedWebsites.isNotEmpty()) {
            items.add(LauncherItem.SectionHeader("Web"))
            items.addAll(unactivatedWebsites)
        }

        if (items.isEmpty()) {
            items.add(LauncherItem.SectionHeader("No apps configured yet"))
        }

        return items
    }
}
