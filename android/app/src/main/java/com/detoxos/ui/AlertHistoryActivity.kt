package com.detoxos.ui

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.detoxos.R
import com.detoxos.dpc.PolicyEnforcer
import com.detoxos.model.UrgentAlert
import com.detoxos.model.UrgentAlertType
import com.detoxos.notifications.UrgentAlertNotifier
import com.detoxos.storage.AlertHistoryStore
import com.detoxos.storage.PolicyStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AlertHistoryActivity : AppCompatActivity() {

    private lateinit var recyclerView: RecyclerView
    private lateinit var emptyText: TextView
    private lateinit var adapter: AlertAdapter

    private val updateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            loadAlerts()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_alert_history)

        recyclerView = findViewById(R.id.recycler_alerts)
        emptyText = findViewById(R.id.txt_alerts_empty)
        adapter = AlertAdapter()
        recyclerView.layoutManager = LinearLayoutManager(this)
        recyclerView.adapter = adapter

        findViewById<ImageButton>(R.id.btn_alerts_back).setOnClickListener { finish() }
        findViewById<Button>(R.id.btn_alerts_clear).setOnClickListener {
            AlertHistoryStore(this).clearAlerts()
            loadAlerts()
        }
    }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(
            this,
            updateReceiver,
            IntentFilter(UrgentAlertNotifier.ACTION_ALERTS_UPDATED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onStop() {
        runCatching { unregisterReceiver(updateReceiver) }
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        AlertHistoryStore(this).markAllRead()
        loadAlerts()
        val store = PolicyStore(this)
        if (store.isLocked() && store.getPolicy().lockOptions.useLockTaskMode && PolicyEnforcer.isDeviceOwner(this)) {
            val am = getSystemService(ActivityManager::class.java)
            if (am != null && am.lockTaskModeState == ActivityManager.LOCK_TASK_MODE_NONE) {
                runCatching { startLockTask() }
            }
        }
    }

    private fun loadAlerts() {
        val alerts = AlertHistoryStore(this).getAlerts()
        adapter.submitList(alerts)
        emptyText.visibility = if (alerts.isEmpty()) View.VISIBLE else View.GONE
        recyclerView.visibility = if (alerts.isEmpty()) View.GONE else View.VISIBLE
    }

    private class AlertAdapter : RecyclerView.Adapter<AlertAdapter.AlertVH>() {
        private var items: List<UrgentAlert> = emptyList()
        private val formatter = SimpleDateFormat("MMM dd · HH:mm:ss", Locale.getDefault())

        fun submitList(newItems: List<UrgentAlert>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AlertVH {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_alert_row, parent, false)
            return AlertVH(v, formatter)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: AlertVH, position: Int) {
            holder.bind(items[position])
        }

        class AlertVH(
            view: View,
            private val formatter: SimpleDateFormat
        ) : RecyclerView.ViewHolder(view) {
            private val metaTxt: TextView = view.findViewById(R.id.txt_alert_meta)
            private val titleTxt: TextView = view.findViewById(R.id.txt_alert_title)
            private val bodyTxt: TextView = view.findViewById(R.id.txt_alert_body)

            fun bind(alert: UrgentAlert) {
                val typeLabel = if (alert.alertType == UrgentAlertType.CALL) "CALL" else "BUZZ"
                val timeStr = formatter.format(Date(alert.timestampMs))
                metaTxt.text = "${alert.sourceLabel} · $typeLabel · $timeStr"
                metaTxt.setTextColor(
                    ContextCompat.getColor(
                        itemView.context,
                        if (alert.alertType == UrgentAlertType.CALL) R.color.detox_alert_red else R.color.detox_alert_amber
                    )
                )
                titleTxt.text = alert.title
                bodyTxt.text = alert.body
                // Read-only: intentionally NO click action to open Lark or Feishu
            }
        }
    }
}
