package com.detoxos.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.wifi.ScanResult
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import com.detoxos.R
import com.detoxos.dpc.DetoxDeviceAdminReceiver
import com.detoxos.dpc.PolicyEnforcer
import com.detoxos.storage.PolicyStore

class QuickControlsActivity : AppCompatActivity() {

    private lateinit var wifiSwitch: SwitchCompat
    private lateinit var wifiStatusTxt: TextView
    private lateinit var wifiListContainer: LinearLayout

    private lateinit var btSwitch: SwitchCompat
    private lateinit var btStatusTxt: TextView
    private lateinit var btListContainer: LinearLayout

    private lateinit var torchButton: Button
    private var torchEnabled = false

    private val wifiManager: WifiManager? by lazy {
        applicationContext.getSystemService(WifiManager::class.java)
    }
    private val bluetoothAdapter: BluetoothAdapter? by lazy {
        getSystemService(BluetoothManager::class.java)?.adapter
    }

    private val scanReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                WifiManager.SCAN_RESULTS_AVAILABLE_ACTION -> renderWifiScanResults()
                BluetoothDevice.ACTION_FOUND -> {
                    val device: BluetoothDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    }
                    if (device != null) {
                        addDiscoveredBtDevice(device)
                    }
                }
            }
        }
    }

    private val discoveredBtDevices = linkedMapOf<String, BluetoothDevice>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_quick_controls)

        findViewById<ImageButton>(R.id.btn_controls_back).setOnClickListener { finish() }

        setupSliders()
        setupTorch()
        setupWifiUi()
        setupBluetoothUi()
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter().apply {
            addAction(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
            addAction(BluetoothDevice.ACTION_FOUND)
        }
        ContextCompat.registerReceiver(this, scanReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
    }

    override fun onStop() {
        runCatching { unregisterReceiver(scanReceiver) }
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        refreshWifiState()
        refreshBluetoothState()
        val store = PolicyStore(this)
        if (store.isLocked() && store.getPolicy().lockOptions.useLockTaskMode && PolicyEnforcer.isDeviceOwner(this)) {
            val am = getSystemService(ActivityManager::class.java)
            if (am != null && am.lockTaskModeState == ActivityManager.LOCK_TASK_MODE_NONE) {
                runCatching { startLockTask() }
            }
        }
    }

    private fun setupSliders() {
        val brightnessSeek = findViewById<SeekBar>(R.id.seek_brightness)
        val currentBrightness = runCatching {
            Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS)
        }.getOrDefault(128).coerceIn(10, 255)
        brightnessSeek.max = 255
        brightnessSeek.progress = currentBrightness
        brightnessSeek.setOnSeekBarChangeListener(simpleSeekListener { progress ->
            val clamped = progress.coerceIn(10, 255)
            val dpm = getSystemService(DevicePolicyManager::class.java)
            if (dpm != null && PolicyEnforcer.isDeviceOwner(this)) {
                val admin = DetoxDeviceAdminReceiver.componentName(this)
                runCatching {
                    dpm.setSystemSetting(
                        admin,
                        Settings.System.SCREEN_BRIGHTNESS_MODE,
                        Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL.toString()
                    )
                    dpm.setSystemSetting(
                        admin,
                        Settings.System.SCREEN_BRIGHTNESS,
                        clamped.toString()
                    )
                }
            }
            window.attributes = window.attributes.apply {
                screenBrightness = clamped / 255f
            }
        })

        val audioManager = getSystemService(AudioManager::class.java) ?: return
        bindVolumeSeek(audioManager, AudioManager.STREAM_RING, R.id.seek_ring_volume)
        bindVolumeSeek(audioManager, AudioManager.STREAM_MUSIC, R.id.seek_media_volume)
        bindVolumeSeek(audioManager, AudioManager.STREAM_ALARM, R.id.seek_alarm_volume)
    }

    private fun bindVolumeSeek(audioManager: AudioManager, stream: Int, seekId: Int) {
        val seek = findViewById<SeekBar>(seekId)
        val maxVol = audioManager.getStreamMaxVolume(stream).coerceAtLeast(1)
        seek.max = maxVol
        seek.progress = audioManager.getStreamVolume(stream)
        seek.setOnSeekBarChangeListener(simpleSeekListener { progress ->
            runCatching { audioManager.setStreamVolume(stream, progress, 0) }
        })
    }

    private fun setupTorch() {
        torchButton = findViewById(R.id.btn_toggle_torch)
        torchButton.setOnClickListener {
            val camMgr = getSystemService(CameraManager::class.java) ?: return@setOnClickListener
            val torchCamId = runCatching {
                camMgr.cameraIdList.firstOrNull { id ->
                    camMgr.getCameraCharacteristics(id)
                        .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                }
            }.getOrNull()

            if (torchCamId == null) {
                Toast.makeText(this, "Flashlight unavailable", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val next = !torchEnabled
            val ok = runCatching {
                camMgr.setTorchMode(torchCamId, next)
                true
            }.getOrDefault(false)
            if (ok) {
                torchEnabled = next
                torchButton.text = if (torchEnabled) "Flashlight: ON" else "Flashlight: OFF"
            }
        }
    }

    private fun setupWifiUi() {
        wifiSwitch = findViewById(R.id.switch_wifi)
        wifiStatusTxt = findViewById(R.id.txt_wifi_status)
        wifiListContainer = findViewById(R.id.container_wifi_networks)

        wifiSwitch.setOnCheckedChangeListener { buttonView, isChecked ->
            if (!buttonView.isPressed) return@setOnCheckedChangeListener
            val wm = wifiManager ?: return@setOnCheckedChangeListener
            @Suppress("DEPRECATION")
            val ok = runCatching { wm.setWifiEnabled(isChecked) }.getOrDefault(false)
            if (!ok) {
                Toast.makeText(this, "Wi-Fi toggle requires Device Owner privilege", Toast.LENGTH_SHORT).show()
                buttonView.isChecked = wm.isWifiEnabled
            } else {
                refreshWifiState()
            }
        }

        findViewById<Button>(R.id.btn_scan_wifi).setOnClickListener {
            val wm = wifiManager ?: return@setOnClickListener
            @Suppress("DEPRECATION")
            runCatching { wm.startScan() }
            renderWifiScanResults()
        }
    }

    private fun refreshWifiState() {
        val wm = wifiManager
        if (wm == null) {
            wifiStatusTxt.text = "Wi-Fi unavailable"
            wifiSwitch.isEnabled = false
            return
        }
        wifiSwitch.isChecked = wm.isWifiEnabled
        @Suppress("DEPRECATION")
        val rawSsid = runCatching { wm.connectionInfo?.ssid }.getOrNull()
        val ssid = rawSsid?.trim('"')?.takeIf { it.isNotBlank() && it != "<unknown ssid>" }
        wifiStatusTxt.text = when {
            !wm.isWifiEnabled -> "Off"
            ssid != null -> "Connected: $ssid"
            else -> "On (not connected)"
        }
    }

    @SuppressLint("MissingPermission")
    private fun renderWifiScanResults() {
        val wm = wifiManager ?: return
        wifiListContainer.removeAllViews()
        if (!hasLocationPermission()) {
            addSimpleInfoRow(wifiListContainer, "Grant Location permission to list Wi-Fi SSIDs")
            return
        }
        val results: List<ScanResult> = runCatching { wm.scanResults }.getOrDefault(emptyList())
            .filter {
                @Suppress("DEPRECATION")
                it.SSID.isNotBlank()
            }
            .distinctBy {
                @Suppress("DEPRECATION")
                it.SSID
            }
            .sortedByDescending { it.level }
            .take(12)

        if (results.isEmpty()) {
            addSimpleInfoRow(wifiListContainer, "No nearby Wi-Fi networks found yet")
            return
        }

        for (scan in results) {
            @Suppress("DEPRECATION")
            val ssid = scan.SSID
            val isOpen = !scan.capabilities.contains("WPA") && !scan.capabilities.contains("WEP")
            val row = Button(this).apply {
                text = if (isOpen) "$ssid (Open)" else "$ssid (Secured)"
                isAllCaps = false
                textAlignment = View.TEXT_ALIGNMENT_TEXT_START
                setOnClickListener { promptConnectWifi(ssid, isOpen) }
            }
            wifiListContainer.addView(row)
        }
    }

    private fun promptConnectWifi(ssid: String, isOpen: Boolean) {
        if (isOpen) {
            connectWifiWithDeviceOwner(ssid, null)
            return
        }
        val input = EditText(this).apply {
            hint = "Wi-Fi password"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle("Connect to $ssid")
            .setView(input)
            .setPositiveButton("Connect") { _, _ ->
                connectWifiWithDeviceOwner(ssid, input.text.toString())
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    @Suppress("DEPRECATION")
    private fun connectWifiWithDeviceOwner(ssid: String, password: String?) {
        val wm = wifiManager ?: return
        val config = WifiConfiguration().apply {
            SSID = "\"$ssid\""
            if (password.isNullOrEmpty()) {
                allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE)
            } else {
                preSharedKey = "\"$password\""
            }
        }
        val netId = runCatching { wm.addNetwork(config) }.getOrDefault(-1)
        if (netId == -1) {
            Toast.makeText(this, "Failed to save Wi-Fi config (Device Owner required)", Toast.LENGTH_SHORT).show()
            return
        }
        wm.disconnect()
        wm.enableNetwork(netId, true)
        wm.reconnect()
        Toast.makeText(this, "Connecting to $ssid…", Toast.LENGTH_SHORT).show()
        refreshWifiState()
    }

    private fun setupBluetoothUi() {
        btSwitch = findViewById(R.id.switch_bluetooth)
        btStatusTxt = findViewById(R.id.txt_bluetooth_status)
        btListContainer = findViewById(R.id.container_bluetooth_devices)

        btSwitch.setOnCheckedChangeListener { buttonView, isChecked ->
            if (!buttonView.isPressed) return@setOnCheckedChangeListener
            val adapter = bluetoothAdapter ?: return@setOnCheckedChangeListener
            if (isChecked) {
                @Suppress("DEPRECATION")
                val enabledDirect = runCatching { adapter.enable() }.getOrDefault(false)
                if (!enabledDirect) {
                    runCatching { startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) }
                }
            } else {
                @Suppress("DEPRECATION")
                val disabledDirect = runCatching { adapter.disable() }.getOrDefault(false)
                if (!disabledDirect) {
                    Toast.makeText(this, "Android restricted turning Bluetooth off directly", Toast.LENGTH_SHORT).show()
                }
            }
            refreshBluetoothState()
        }

        findViewById<Button>(R.id.btn_scan_bluetooth).setOnClickListener {
            val adapter = bluetoothAdapter ?: return@setOnClickListener
            if (!hasBluetoothScanPermission()) {
                Toast.makeText(this, "Bluetooth scan permission missing", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            discoveredBtDevices.clear()
            @SuppressLint("MissingPermission")
            runCatching {
                if (adapter.isDiscovering) adapter.cancelDiscovery()
                adapter.startDiscovery()
            }
            refreshBluetoothState()
        }
    }

    @SuppressLint("MissingPermission")
    private fun refreshBluetoothState() {
        val adapter = bluetoothAdapter
        if (adapter == null) {
            btStatusTxt.text = "Bluetooth unavailable"
            btSwitch.isEnabled = false
            return
        }
        btSwitch.isChecked = adapter.isEnabled
        btStatusTxt.text = if (adapter.isEnabled) "On" else "Off"
        renderBluetoothDevices()
    }

    @SuppressLint("MissingPermission")
    private fun addDiscoveredBtDevice(device: BluetoothDevice) {
        val addr = device.address ?: return
        discoveredBtDevices[addr] = device
        renderBluetoothDevices()
    }

    @SuppressLint("MissingPermission")
    private fun renderBluetoothDevices() {
        val adapter = bluetoothAdapter ?: return
        btListContainer.removeAllViews()
        if (!adapter.isEnabled || !hasBluetoothConnectPermission()) {
            return
        }
        val bonded = runCatching { adapter.bondedDevices.orEmpty() }.getOrDefault(emptySet())
        bonded.forEach { dev ->
            val label = dev.name?.takeIf { it.isNotBlank() } ?: dev.address
            addSimpleInfoRow(btListContainer, "Paired: $label")
        }
        discoveredBtDevices.values
            .filter { dev -> bonded.none { it.address == dev.address } }
            .take(10)
            .forEach { dev ->
                val label = dev.name?.takeIf { it.isNotBlank() } ?: dev.address
                val btn = Button(this).apply {
                    text = "Pair: $label"
                    isAllCaps = false
                    textAlignment = View.TEXT_ALIGNMENT_TEXT_START
                    setOnClickListener {
                        runCatching { dev.createBond() }
                        Toast.makeText(this@QuickControlsActivity, "Pairing with $label…", Toast.LENGTH_SHORT).show()
                    }
                }
                btListContainer.addView(btn)
            }
    }

    private fun addSimpleInfoRow(container: LinearLayout, text: String) {
        val tv = TextView(this).apply {
            this.text = text
            setPadding(16, 12, 16, 12)
            setTextColor(ContextCompat.getColor(this@QuickControlsActivity, R.color.detox_text_secondary))
        }
        container.addView(tv)
    }

    private fun hasLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun hasBluetoothScanPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    private fun hasBluetoothConnectPermission(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    private fun simpleSeekListener(onChanged: (Int) -> Unit) =
        object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) onChanged(progress)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        }
}
