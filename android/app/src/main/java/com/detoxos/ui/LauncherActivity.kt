package com.detoxos.ui

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.detoxos.R
import com.detoxos.browser.LockedBrowserActivity
import com.detoxos.dpc.PolicyEnforcer
import com.detoxos.dpc.UtilityResolver
import com.detoxos.model.AllowedWebsite
import com.detoxos.model.DetoxPolicy
import com.detoxos.notifications.UrgentAlertNotifier
import com.detoxos.storage.AlertHistoryStore
import com.detoxos.storage.PolicyStore

class LauncherActivity : AppCompatActivity() {

    private lateinit var statusBanner: TextView
    private lateinit var recyclerView: RecyclerView
    private lateinit var alertsButton: Button
    private lateinit var controlsButton: Button
    private lateinit var adapter: LauncherAdapter
    private var moreAppsExpanded: Boolean = false

    private val alertReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshAlertsBadge()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_launcher)
        runCatching { getExternalFilesDir(null)?.mkdirs() }

        statusBanner = findViewById(R.id.txt_status_banner)
        recyclerView = findViewById(R.id.recycler_launcher)
        alertsButton = findViewById(R.id.btn_urgent_alerts)
        controlsButton = findViewById(R.id.btn_quick_controls)

        adapter = LauncherAdapter { item -> onLauncherItemClick(item) }
        recyclerView.layoutManager = LinearLayoutManager(this)
        recyclerView.adapter = adapter

        alertsButton.setOnClickListener {
            startActivity(Intent(this, AlertHistoryActivity::class.java))
        }
        controlsButton.setOnClickListener {
            startActivity(Intent(this, QuickControlsActivity::class.java))
        }

        // Prevent leaving home screen with Back gesture/button
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // Intentionally keep user on Detox Launcher
            }
        })
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(UrgentAlertNotifier.ACTION_ALERTS_UPDATED)
        ContextCompat.registerReceiver(
            this,
            alertReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onStop() {
        runCatching { unregisterReceiver(alertReceiver) }
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        moreAppsExpanded = false
        refreshUi()
        if (adapter.itemCount > 0) {
            recyclerView.scrollToPosition(0)
        }
        enforceLockTaskIfRequired()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            enforceLockTaskIfRequired()
        }
    }

    private fun refreshUi() {
        val store = PolicyStore(this)
        val policy = store.getPolicy()
        val isDeviceOwner = PolicyEnforcer.isDeviceOwner(this)
        val isLocked = store.isLocked()

        when {
            !isDeviceOwner -> {
                statusBanner.visibility = View.VISIBLE
                statusBanner.text = getString(R.string.status_not_provisioned)
            }
            !isLocked -> {
                val untilMs = store.getMaintenanceUntilMs()
                val remainingMin = ((untilMs - System.currentTimeMillis()) / 60_000L).coerceAtLeast(0L)
                statusBanner.visibility = View.VISIBLE
                statusBanner.text = if (untilMs > 0L) {
                    "MAINTENANCE MODE · auto-locks in ${remainingMin}m"
                } else {
                    "MAINTENANCE MODE · run detoxctl.py lock when ready"
                }
            }
            else -> {
                statusBanner.visibility = View.GONE
            }
        }

        val utilities = UtilityResolver.resolveUtilities(this, policy.defaultUtilities)
        val items = LauncherItemBuilder.build(
            policy = policy,
            resolvedUtilities = utilities,
            showUninstalledHints = !isLocked,
            isPackageInstalled = { pkg -> UtilityResolver.isPackageInstalled(packageManager, pkg) },
            resolveAppLabel = { pkg -> resolveAppLabel(packageManager, pkg) },
            lastActivatedMs = store.getLastActivatedMap(),
            expandMoreApps = moreAppsExpanded
        )
        adapter.submitList(items)
        refreshAlertsBadge()
    }

    private fun refreshAlertsBadge() {
        val unread = AlertHistoryStore(this).getUnreadCount()
        alertsButton.text = if (unread > 0) {
            "Urgent Alerts ($unread)"
        } else {
            "Urgent Alerts"
        }
        alertsButton.setTextColor(
            ContextCompat.getColor(
                this,
                if (unread > 0) R.color.detox_alert_red else R.color.detox_text_primary
            )
        )
    }

    private fun onLauncherItemClick(item: LauncherItem) {
        when (item) {
            is LauncherItem.SectionHeader -> Unit
            is LauncherItem.AppEntry -> {
                if (!item.installed) {
                    Toast.makeText(this, "${item.packageName} is not installed", Toast.LENGTH_SHORT).show()
                    return
                }
                PolicyStore(this).recordActivated(LauncherItemBuilder.appKey(item.packageName))
                moreAppsExpanded = false
                refreshUi()
                launchPackageSafely(item.packageName, item.utilityKey)
            }
            is LauncherItem.WebsiteEntry -> {
                PolicyStore(this).recordActivated(LauncherItemBuilder.websiteKey(item.site))
                refreshUi()
                val intent = Intent(this, LockedBrowserActivity::class.java).apply {
                    putExtra(LockedBrowserActivity.EXTRA_SITE_LABEL, item.site.label)
                    putExtra(LockedBrowserActivity.EXTRA_START_URL, item.site.url)
                    putStringArrayListExtra(
                        LockedBrowserActivity.EXTRA_BLOCKED_HOSTS,
                        ArrayList(item.site.blockedTopLevelHosts)
                    )
                }
                startActivity(intent)
            }
            is LauncherItem.AppListToggle -> {
                moreAppsExpanded = !moreAppsExpanded
                refreshUi()
            }
        }
    }

    private fun launchPackageSafely(packageName: String, utilityKey: String?) {
        val pm = packageManager
        val launchIntent = pm.getLaunchIntentForPackage(packageName)
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { startActivity(launchIntent) }
                .onFailure { Toast.makeText(this, "Cannot launch $packageName", Toast.LENGTH_SHORT).show() }
            return
        }

        val fallback = when (utilityKey) {
            UtilityResolver.KEY_PHONE -> Intent(Intent.ACTION_DIAL)
            UtilityResolver.KEY_CAMERA -> Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            UtilityResolver.KEY_CONTACTS -> Intent(Intent.ACTION_VIEW, ContactsContract.Contacts.CONTENT_URI)
            UtilityResolver.KEY_SMS -> Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MESSAGING)
            UtilityResolver.KEY_CALCULATOR -> Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_CALCULATOR)
            UtilityResolver.KEY_MAPS -> Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0"))
            else -> null
        }

        if (fallback != null) {
            fallback.setPackage(packageName)
            fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val started = runCatching {
                startActivity(fallback)
                true
            }.getOrDefault(false)
            if (started) return
        }

        Toast.makeText(this, "No launchable screen for $packageName", Toast.LENGTH_SHORT).show()
    }

    private fun resolveAppLabel(pm: PackageManager, packageName: String): String? =
        runCatching {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
            pm.getApplicationLabel(info).toString()
        }.getOrNull()

    private fun enforceLockTaskIfRequired() {
        val store = PolicyStore(this)
        if (!store.isLocked()) return
        if (!PolicyEnforcer.isDeviceOwner(this)) return
        if (!store.getPolicy().lockOptions.useLockTaskMode) return

        val am = getSystemService(ActivityManager::class.java) ?: return
        if (am.lockTaskModeState == ActivityManager.LOCK_TASK_MODE_NONE) {
            runCatching { startLockTask() }
        }
    }

    private class LauncherAdapter(
        private val onClick: (LauncherItem) -> Unit
    ) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        private var items: List<LauncherItem> = emptyList()

        fun submitList(newItems: List<LauncherItem>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun getItemViewType(position: Int): Int = when (items[position]) {
            is LauncherItem.SectionHeader -> VIEW_TYPE_HEADER
            is LauncherItem.AppEntry, is LauncherItem.WebsiteEntry, is LauncherItem.AppListToggle -> VIEW_TYPE_ROW
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            return if (viewType == VIEW_TYPE_HEADER) {
                HeaderVH(inflater.inflate(R.layout.item_launcher_section, parent, false))
            } else {
                RowVH(inflater.inflate(R.layout.item_launcher_row, parent, false))
            }
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val item = items[position]) {
                is LauncherItem.SectionHeader -> (holder as HeaderVH).bind(item.title)
                is LauncherItem.AppEntry -> (holder as RowVH).bind(
                    title = item.label,
                    tag = null,
                    dimmed = !item.installed
                ) { onClick(item) }
                is LauncherItem.WebsiteEntry -> (holder as RowVH).bind(
                    title = item.site.label,
                    tag = "WEB",
                    dimmed = false
                ) { onClick(item) }
                is LauncherItem.AppListToggle -> (holder as RowVH).bind(
                    title = if (item.expanded) "Show fewer apps" else "More apps (${item.hiddenCount})",
                    tag = if (item.expanded) "HIDE ▴" else "SHOW ▾",
                    dimmed = true
                ) { onClick(item) }
            }
        }

        class HeaderVH(view: View) : RecyclerView.ViewHolder(view) {
            private val txt: TextView = view.findViewById(R.id.txt_section_title)
            fun bind(title: String) {
                txt.text = title
            }
        }

        class RowVH(view: View) : RecyclerView.ViewHolder(view) {
            private val titleTxt: TextView = view.findViewById(R.id.txt_item_title)
            private val tagTxt: TextView = view.findViewById(R.id.txt_item_tag)
            fun bind(title: String, tag: String?, dimmed: Boolean, click: () -> Unit) {
                titleTxt.text = title
                titleTxt.alpha = if (dimmed) 0.45f else 1.0f
                if (tag != null) {
                    tagTxt.visibility = View.VISIBLE
                    tagTxt.text = tag
                } else {
                    tagTxt.visibility = View.GONE
                }
                itemView.setOnClickListener { click() }
            }
        }

        companion object {
            private const val VIEW_TYPE_HEADER = 0
            private const val VIEW_TYPE_ROW = 1
        }
    }
}
