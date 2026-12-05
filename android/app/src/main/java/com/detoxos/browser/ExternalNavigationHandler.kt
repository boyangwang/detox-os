package com.detoxos.browser

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build

sealed class ExternalLaunchOutcome {
    data class Launched(val targetPackage: String, val intent: Intent) : ExternalLaunchOutcome()
    data class LoadFallback(val fallbackUrl: String) : ExternalLaunchOutcome()
    data class Blocked(val reason: String) : ExternalLaunchOutcome()
}

object ExternalNavigationHandler {

    fun handle(
        context: Context,
        uri: String,
        explicitPkg: String?,
        fallbackUrl: String?,
        allowedExternalPackages: Set<String>,
        launcher: (Intent) -> Boolean = { intent ->
            runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
        }
    ): ExternalLaunchOutcome {
        val targetIntent = runCatching {
            if (uri.startsWith("intent:", ignoreCase = true)) {
                Intent.parseUri(uri, Intent.URI_INTENT_SCHEME)
            } else {
                Intent(Intent.ACTION_VIEW, Uri.parse(uri))
            }
        }.getOrNull()

        if (targetIntent == null) {
            return if (fallbackUrl != null) {
                ExternalLaunchOutcome.LoadFallback(fallbackUrl)
            } else {
                ExternalLaunchOutcome.Blocked("invalid_external_uri")
            }
        }

        // Anti-spoofing: match browsers/deep links, clear explicit component/selector, and verify target package.
        targetIntent.addCategory(Intent.CATEGORY_BROWSABLE)
        targetIntent.component = null
        targetIntent.selector = null
        targetIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        if (explicitPkg != null) {
            if (explicitPkg !in allowedExternalPackages) {
                return if (fallbackUrl != null) {
                    ExternalLaunchOutcome.LoadFallback(fallbackUrl)
                } else {
                    ExternalLaunchOutcome.Blocked("disallowed_explicit_package:$explicitPkg")
                }
            }
            targetIntent.setPackage(explicitPkg)
        }

        val resolved = queryHandlers(context.packageManager, targetIntent)
        val matchingAllowedPkg = resolved
            .mapNotNull { it.activityInfo?.packageName }
            .firstOrNull { it in allowedExternalPackages }

        if (matchingAllowedPkg != null) {
            targetIntent.setPackage(matchingAllowedPkg)
            if (launcher(targetIntent)) {
                return ExternalLaunchOutcome.Launched(matchingAllowedPkg, targetIntent)
            }
        }

        return if (fallbackUrl != null) {
            ExternalLaunchOutcome.LoadFallback(fallbackUrl)
        } else {
            ExternalLaunchOutcome.Blocked("no_allowed_external_handler")
        }
    }

    private fun queryHandlers(pm: PackageManager, intent: Intent) =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(
                intent,
                PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }
}
