package com.detoxos.browser

import android.app.Activity
import android.app.ActivityManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.detoxos.R
import com.detoxos.dpc.PolicyEnforcer
import com.detoxos.dpc.UtilityResolver
import com.detoxos.storage.PolicyStore
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView

class LockedBrowserActivity : AppCompatActivity() {

    private lateinit var geckoView: GeckoView
    private lateinit var popupContainer: View
    private lateinit var popupGeckoView: GeckoView
    private lateinit var progressBar: ProgressBar
    private lateinit var backButton: ImageButton
    private lateinit var titleText: TextView

    private lateinit var runtime: GeckoRuntime
    private var mainSession: GeckoSession? = null
    private var popupSession: GeckoSession? = null

    private var startUrl: String = ""
    private var siteLabel: String = "Web"
    private var blockedTopLevelHosts: List<String> = emptyList()
    private var allowedExternalPackages: Set<String> = emptySet()
    private var canGoBack: Boolean = false

    private var pendingIntentResult: GeckoResult<Intent>? = null
    private val intentSenderLauncher =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            val target = pendingIntentResult
            pendingIntentResult = null
            if (target != null) {
                if (result.resultCode == Activity.RESULT_OK) {
                    target.complete(result.data)
                } else {
                    target.completeExceptionally(RuntimeException("Activity prompt cancelled"))
                }
            }
        }

    private val activityDelegate = GeckoRuntime.ActivityDelegate { pendingIntent ->
        val result = GeckoResult<Intent>()
        pendingIntentResult?.completeExceptionally(RuntimeException("Superseded by new prompt"))
        pendingIntentResult = result
        runCatching {
            val req = IntentSenderRequest.Builder(pendingIntent.intentSender).build()
            intentSenderLauncher.launch(req)
        }.onFailure { err ->
            pendingIntentResult = null
            result.completeExceptionally(err)
        }
        result
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_locked_browser)

        startUrl = intent.getStringExtra(EXTRA_START_URL).orEmpty().trim()
        siteLabel = intent.getStringExtra(EXTRA_SITE_LABEL).orEmpty().ifBlank { "Web" }
        blockedTopLevelHosts = intent.getStringArrayListExtra(EXTRA_BLOCKED_HOSTS)?.toList().orEmpty()
        refreshAllowedExternalPackages()

        if (!UrlPolicy.isValidStartUrl(startUrl)) {
            Toast.makeText(this, "Invalid site URL configured", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        geckoView = findViewById(R.id.gecko_view)
        popupContainer = findViewById(R.id.popup_container)
        popupGeckoView = findViewById(R.id.popup_gecko_view)
        progressBar = findViewById(R.id.browser_progress)
        backButton = findViewById(R.id.btn_browser_back)
        titleText = findViewById(R.id.txt_browser_title)

        titleText.text = siteLabel
        backButton.isEnabled = false
        backButton.alpha = 0.4f

        findViewById<ImageButton>(R.id.btn_browser_close).setOnClickListener {
            finish()
        }
        findViewById<ImageButton>(R.id.btn_browser_home).setOnClickListener {
            closePopupSession()
            mainSession?.loadUri(startUrl)
        }
        findViewById<ImageButton>(R.id.btn_browser_reload).setOnClickListener {
            val active = popupSession ?: mainSession
            active?.reload()
        }
        backButton.setOnClickListener {
            handleBackNavigation()
        }
        findViewById<ImageButton>(R.id.btn_close_popup).setOnClickListener {
            closePopupSession()
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBackNavigation()
            }
        })

        runtime = GeckoRuntimeHolder.getOrCreate(this)
        runtime.activityDelegate = activityDelegate

        val session = createConfiguredSession(isPopup = false)
        mainSession = session
        session.open(runtime)
        geckoView.setSession(session)
        session.loadUri(startUrl)
    }

    override fun onResume() {
        super.onResume()
        refreshAllowedExternalPackages()
        if (::runtime.isInitialized) {
            runtime.activityDelegate = activityDelegate
        }
        val store = PolicyStore(this)
        if (store.isLocked() && store.getPolicy().lockOptions.useLockTaskMode && PolicyEnforcer.isDeviceOwner(this)) {
            val am = getSystemService(ActivityManager::class.java)
            if (am != null && am.lockTaskModeState == ActivityManager.LOCK_TASK_MODE_NONE) {
                runCatching { startLockTask() }
            }
        }
    }

    override fun onDestroy() {
        if (::runtime.isInitialized && runtime.activityDelegate === activityDelegate) {
            runtime.activityDelegate = null
        }
        pendingIntentResult = null
        closePopupSession()
        runCatching { geckoView.releaseSession() }
        runCatching { mainSession?.close() }
        mainSession = null
        super.onDestroy()
    }

    private fun refreshAllowedExternalPackages() {
        val policy = PolicyStore(this).getPolicy()
        val utilityPkgs = UtilityResolver.resolveUtilities(this, policy.defaultUtilities)
            .mapTo(mutableSetOf()) { it.packageName }
        val extraIncall = UtilityResolver.resolveExtraIncallPackages(this)
        allowedExternalPackages = UtilityResolver.buildLockTaskPackages(
            policy = policy,
            resolvedUtilityPackages = utilityPkgs,
            extraResolvedIncallPackages = extraIncall
        )
    }

    private fun createConfiguredSession(isPopup: Boolean): GeckoSession {
        val session = GeckoSession()
        session.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onCanGoBack(session: GeckoSession, canGoBackValue: Boolean) {
                if (!isPopup) {
                    canGoBack = canGoBackValue
                    backButton.isEnabled = canGoBackValue
                    backButton.alpha = if (canGoBackValue) 1.0f else 0.4f
                }
            }

            override fun onLoadRequest(
                session: GeckoSession,
                request: GeckoSession.NavigationDelegate.LoadRequest
            ): GeckoResult<AllowOrDeny> {
                val uri = request.uri
                return when (val decision = UrlPolicy.decideNavigation(uri, blockedTopLevelHosts, allowedExternalPackages)) {
                    is NavigationDecision.LoadInBrowser -> GeckoResult.fromValue(AllowOrDeny.ALLOW)
                    is NavigationDecision.LoadFallbackInBrowser -> {
                        session.loadUri(decision.fallbackUrl)
                        GeckoResult.fromValue(AllowOrDeny.DENY)
                    }
                    is NavigationDecision.LaunchExternal -> {
                        launchExternalIfAllowed(session, decision.uri, decision.explicitPackage, fallbackUrl = null)
                        GeckoResult.fromValue(AllowOrDeny.DENY)
                    }
                    is NavigationDecision.ResolveAndLaunchIfAllowed -> {
                        launchExternalIfAllowed(session, decision.uri, explicitPkg = null, fallbackUrl = decision.fallbackUrl)
                        GeckoResult.fromValue(AllowOrDeny.DENY)
                    }
                    is NavigationDecision.Block -> {
                        Toast.makeText(
                            this@LockedBrowserActivity,
                            "Blocked by DetoxOS policy",
                            Toast.LENGTH_SHORT
                        ).show()
                        GeckoResult.fromValue(AllowOrDeny.DENY)
                    }
                }
            }

            override fun onNewSession(
                session: GeckoSession,
                uri: String
            ): GeckoResult<GeckoSession> {
                when (val decision = UrlPolicy.decideNavigation(uri, blockedTopLevelHosts, allowedExternalPackages)) {
                    is NavigationDecision.LoadInBrowser -> Unit
                    is NavigationDecision.LoadFallbackInBrowser -> {
                        session.loadUri(decision.fallbackUrl)
                        return GeckoResult.fromValue(null)
                    }
                    is NavigationDecision.LaunchExternal -> {
                        launchExternalIfAllowed(session, decision.uri, decision.explicitPackage, fallbackUrl = null)
                        return GeckoResult.fromValue(null)
                    }
                    is NavigationDecision.ResolveAndLaunchIfAllowed -> {
                        launchExternalIfAllowed(session, decision.uri, explicitPkg = null, fallbackUrl = decision.fallbackUrl)
                        return GeckoResult.fromValue(null)
                    }
                    is NavigationDecision.Block -> {
                        return GeckoResult.fromValue(null)
                    }
                }
                closePopupSession()
                // Contract: onNewSession MUST return a newly created, unopened GeckoSession
                val child = createConfiguredSession(isPopup = true)
                popupSession = child
                popupGeckoView.setSession(child)
                popupContainer.visibility = View.VISIBLE
                return GeckoResult.fromValue(child)
            }
        }

        session.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onProgressChange(session: GeckoSession, progress: Int) {
                if (progress in 1..99) {
                    progressBar.visibility = View.VISIBLE
                    progressBar.progress = progress
                } else {
                    progressBar.visibility = View.GONE
                }
            }
        }

        session.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onCloseRequest(session: GeckoSession) {
                if (isPopup) {
                    closePopupSession()
                }
            }
        }

        session.promptDelegate = object : GeckoSession.PromptDelegate {
            override fun onAlertPrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.AlertPrompt
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                AlertDialog.Builder(this@LockedBrowserActivity)
                    .setTitle(prompt.title ?: siteLabel)
                    .setMessage(prompt.message.orEmpty())
                    .setPositiveButton(android.R.string.ok) { _, _ -> result.complete(prompt.dismiss()) }
                    .setOnCancelListener { result.complete(prompt.dismiss()) }
                    .show()
                return result
            }

            override fun onButtonPrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.ButtonPrompt
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                AlertDialog.Builder(this@LockedBrowserActivity)
                    .setTitle(prompt.title ?: siteLabel)
                    .setMessage(prompt.message.orEmpty())
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        result.complete(prompt.confirm(GeckoSession.PromptDelegate.ButtonPrompt.Type.POSITIVE))
                    }
                    .setNegativeButton(android.R.string.cancel) { _, _ ->
                        result.complete(prompt.confirm(GeckoSession.PromptDelegate.ButtonPrompt.Type.NEGATIVE))
                    }
                    .setOnCancelListener { result.complete(prompt.dismiss()) }
                    .show()
                return result
            }

            override fun onChoicePrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.ChoicePrompt
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val selectable = prompt.choices.filter { !it.disabled && !it.separator }
                if (selectable.isEmpty()) {
                    return GeckoResult.fromValue(prompt.dismiss())
                }
                val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                val labels = selectable.map { it.label }.toTypedArray()
                AlertDialog.Builder(this@LockedBrowserActivity)
                    .setTitle(prompt.title ?: "Select")
                    .setItems(labels) { _, which ->
                        result.complete(prompt.confirm(selectable[which]))
                    }
                    .setOnCancelListener { result.complete(prompt.dismiss()) }
                    .show()
                return result
            }

            override fun onPopupPrompt(
                session: GeckoSession,
                prompt: GeckoSession.PromptDelegate.PopupPrompt
            ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                val decision = UrlPolicy.decideNavigation(
                    prompt.targetUri,
                    blockedTopLevelHosts,
                    allowedExternalPackages
                )
                val allow = decision !is NavigationDecision.Block
                return GeckoResult.fromValue(
                    prompt.confirm(if (allow) AllowOrDeny.ALLOW else AllowOrDeny.DENY)
                )
            }
        }

        return session
    }

    private fun launchExternalIfAllowed(
        session: GeckoSession,
        uri: String,
        explicitPkg: String?,
        fallbackUrl: String?
    ) {
        val targetIntent = runCatching {
            if (uri.startsWith("intent:", ignoreCase = true)) {
                Intent.parseUri(uri, Intent.URI_INTENT_SCHEME)
            } else {
                Intent(Intent.ACTION_VIEW, Uri.parse(uri))
            }
        }.getOrNull()

        if (targetIntent == null) {
            if (fallbackUrl != null) session.loadUri(fallbackUrl)
            return
        }

        targetIntent.addCategory(Intent.CATEGORY_BROWSABLE)
        targetIntent.component = null
        targetIntent.selector = null
        targetIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        if (explicitPkg != null) {
            if (explicitPkg !in allowedExternalPackages) {
                if (fallbackUrl != null) session.loadUri(fallbackUrl)
                return
            }
            targetIntent.setPackage(explicitPkg)
        }

        val pm = packageManager
        val matchingAllowedPkg = pm.queryIntentActivities(targetIntent, PackageManager.MATCH_DEFAULT_ONLY)
            .mapNotNull { it.activityInfo?.packageName }
            .firstOrNull { it in allowedExternalPackages }

        if (matchingAllowedPkg != null) {
            targetIntent.setPackage(matchingAllowedPkg)
            val launched = runCatching {
                startActivity(targetIntent)
                true
            }.getOrDefault(false)
            if (launched) return
        }

        if (fallbackUrl != null) {
            session.loadUri(fallbackUrl)
        } else {
            Toast.makeText(
                this,
                "App link blocked (target not on DetoxOS allowlist)",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun handleBackNavigation() {
        if (popupSession != null) {
            closePopupSession()
            return
        }
        if (canGoBack) {
            mainSession?.goBack()
        } else {
            finish()
        }
    }

    private fun closePopupSession() {
        val currentPopup = popupSession ?: return
        popupSession = null
        popupContainer.visibility = View.GONE
        runCatching { popupGeckoView.releaseSession() }
        runCatching { currentPopup.close() }
    }

    companion object {
        const val EXTRA_START_URL = "extra_start_url"
        const val EXTRA_SITE_LABEL = "extra_site_label"
        const val EXTRA_BLOCKED_HOSTS = "extra_blocked_hosts"
    }
}
