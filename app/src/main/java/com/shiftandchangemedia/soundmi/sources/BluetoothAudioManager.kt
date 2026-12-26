package com.shiftandchangemedia.soundmi.sources

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat

data class BluetoothAudioDeviceItem(
    val name: String,
    val address: String,
    val isConnected: Boolean,
    val deviceTypeLabel: String
)

class BluetoothAudioManager(private val context: Context) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val btAdapter: BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    private var listener: (() -> Unit)? = null
    private var receiverRegistered = false

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            listener?.invoke()
        }
    }

    fun startMonitoring(onChange: () -> Unit) {
        listener = onChange
        if (!receiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
                addAction(BluetoothAdapter.ACTION_CONNECTION_STATE_CHANGED)
                addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
                addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
                addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(btReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                context.registerReceiver(btReceiver, filter)
            }
            receiverRegistered = true
        }
    }

    fun stopMonitoring() {
        listener = null
        if (receiverRegistered) {
            runCatching { context.unregisterReceiver(btReceiver) }
            receiverRegistered = false
        }
    }

    fun hasBluetoothPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun isBluetoothEnabled(): Boolean = runCatching { btAdapter?.isEnabled == true }.getOrDefault(false)

    /**
     * Returns the currently active audio output label (Bluetooth speaker/headphones, HDMI TV, USB DAC, or Speaker).
     */
    fun getActiveAudioOutputSummary(): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            val btA2dp = outputs.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET) ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER)
            }
            if (btA2dp != null) {
                val name = btA2dp.productName?.toString()?.takeIf { it.isNotBlank() } ?: "Bluetooth Audio"
                return "BT · $name"
            }
            val usb = outputs.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET
            }
            if (usb != null) {
                return "USB · ${usb.productName}"
            }
            val wired = outputs.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET
            }
            if (wired != null) return "Wired Audio"

            val hdmi = outputs.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_HDMI || it.type == AudioDeviceInfo.TYPE_HDMI_ARC
            }
            if (hdmi != null) return "TV · HDMI"
        }
        return "Speaker"
    }

    /**
     * Lists paired Bluetooth audio devices and flags which ones are actively connected.
     */
    @SuppressLint("MissingPermission")
    fun getPairedAudioDevices(): List<BluetoothAudioDeviceItem> {
        val connectedNames = mutableSetOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).forEach { dev ->
                if (dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        (dev.type == AudioDeviceInfo.TYPE_BLE_HEADSET || dev.type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
                ) {
                    dev.productName?.toString()?.let { connectedNames.add(it.lowercase()) }
                }
            }
        }

        val adapter = btAdapter
        if (!hasBluetoothPermission() || adapter == null) {
            return connectedNames.map {
                BluetoothAudioDeviceItem(
                    name = it.replaceFirstChar { c -> c.uppercase() },
                    address = "Active Route",
                    isConnected = true,
                    deviceTypeLabel = "A2DP Audio Output"
                )
            }
        }

        val devices = mutableListOf<BluetoothAudioDeviceItem>()
        val a2dpConnected = runCatching {
            adapter.getProfileConnectionState(BluetoothProfile.A2DP) == BluetoothProfile.STATE_CONNECTED
        }.getOrDefault(false)

        val bonded = runCatching { adapter.bondedDevices }.getOrNull().orEmpty()
        for (dev in bonded) {
            val major = runCatching { dev.bluetoothClass?.majorDeviceClass }.getOrNull()
            val isAudio = major == BluetoothClass.Device.Major.AUDIO_VIDEO || major == null
            val name = runCatching { dev.name }.getOrNull().orEmpty().ifBlank { dev.address }
            val connectedByReflection = runCatching {
                val m = dev.javaClass.getMethod("isConnected")
                m.invoke(dev) as? Boolean ?: false
            }.getOrDefault(false)
            val isConnected = connectedByReflection ||
                connectedNames.contains(name.lowercase()) ||
                (a2dpConnected && connectedNames.isEmpty() && isAudio)

            if (isAudio || isConnected) {
                val label = when (runCatching { dev.bluetoothClass?.deviceClass }.getOrNull()) {
                    BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES -> "Headphones"
                    BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER -> "Speaker"
                    BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO -> "Car Audio"
                    BluetoothClass.Device.AUDIO_VIDEO_HIFI_AUDIO -> "Hi-Fi / Soundbar"
                    else -> "Bluetooth Audio"
                }
                devices.add(
                    BluetoothAudioDeviceItem(
                        name = name,
                        address = dev.address,
                        isConnected = isConnected,
                        deviceTypeLabel = label
                    )
                )
            }
        }
        return devices.sortedWith(compareByDescending<BluetoothAudioDeviceItem> { it.isConnected }.thenBy { it.name })
    }

    fun openBluetoothSettings() {
        val intent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }
}
