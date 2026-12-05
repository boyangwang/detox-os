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
    data class AppListToggle(val hiddenCount: Int, val expanded: Boolean) : LauncherItem()
}

object LauncherItemBuilder {

    const val DEFAULT_COLLAPSED_APP_LIMIT = 6

    fun appKey(packageName: String): String = "app:$packageName"

    fun websiteKey(site: AllowedWebsite): String = "web:${site.id.ifBlank { site.url }}"

    fun build(
        policy: DetoxPolicy,
        resolvedUtilities: List<ResolvedUtility>,
        showUninstalledHints: Boolean,
        isPackageInstalled: (String) -> Boolean,
        resolveAppLabel: (String) -> String?,
        lastActivatedMs: Map<String, Long> = emptyMap(),
        expandMoreApps: Boolean = false,
        collapsedAppLimit: Int = DEFAULT_COLLAPSED_APP_LIMIT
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

        val activatedApps = mutableListOf<Triple<LauncherItem.AppEntry, Long, Int>>()
        val unactivatedApps = mutableListOf<LauncherItem.AppEntry>()
        appEntries.forEachIndexed { idx, entry ->
            val ts = if (entry.installed) lastActivatedMs[appKey(entry.packageName)] ?: 0L else 0L
            if (ts > 0L) {
                activatedApps.add(Triple(entry, ts, idx))
            } else {
                unactivatedApps.add(entry)
            }
        }
        activatedApps.sortWith(compareByDescending<Triple<LauncherItem.AppEntry, Long, Int>> { it.second }.thenBy { it.third })
        val sortedApps = activatedApps.map { it.first } + unactivatedApps

        val activatedWebsites = mutableListOf<Triple<LauncherItem.WebsiteEntry, Long, Int>>()
        val unactivatedWebsites = mutableListOf<LauncherItem.WebsiteEntry>()
        websiteEntries.forEachIndexed { idx, entry ->
            val ts = lastActivatedMs[websiteKey(entry.site)] ?: 0L
            if (ts > 0L) {
                activatedWebsites.add(Triple(entry, ts, idx))
            } else {
                unactivatedWebsites.add(entry)
            }
        }
        activatedWebsites.sortWith(compareByDescending<Triple<LauncherItem.WebsiteEntry, Long, Int>> { it.second }.thenBy { it.third })
        val sortedWebsites = activatedWebsites.map { it.first } + unactivatedWebsites

        val items = mutableListOf<LauncherItem>()
        if (collapsedAppLimit > 0 && sortedApps.size > collapsedAppLimit) {
            items.addAll(sortedApps.take(collapsedAppLimit))
            items.add(
                LauncherItem.AppListToggle(
                    hiddenCount = sortedApps.size - collapsedAppLimit,
                    expanded = expandMoreApps
                )
            )
            if (expandMoreApps) {
                items.addAll(sortedApps.drop(collapsedAppLimit))
            }
        } else {
            items.addAll(sortedApps)
        }

        if (sortedWebsites.isNotEmpty()) {
            items.add(LauncherItem.SectionHeader("Web"))
            items.addAll(sortedWebsites)
        }

        if (items.isEmpty()) {
            items.add(LauncherItem.SectionHeader("No apps configured yet"))
        }

        return items
    }
}
