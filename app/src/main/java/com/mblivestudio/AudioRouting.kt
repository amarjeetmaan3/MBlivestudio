package com.mblivestudio

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.ImageButton
import android.widget.Toast

internal fun MainActivity.registerAudioDeviceMonitoring() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
    val activity = this
    audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            val btAdded = addedDevices.any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET) }
            if (btAdded && !isBluetoothMicActive) {
                // Bluetooth mics are low quality (call-grade audio), so never switch to them automatically.
                activity.runOnUiThread { Toast.makeText(activity, "Bluetooth connected. Phone mic stays in use - tap the Bluetooth mic button only if you want the buds' mic.", Toast.LENGTH_LONG).show() }
            }
            updateDetectedMicRoute(false)
        }
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
            if (removedDevices.any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET) } && isBluetoothMicActive) {
                isBluetoothMicActive = false; clearBluetoothRoute(); activity.findViewById<ImageButton>(R.id.btnBluetoothMic).apply { clearColorFilter(); setBackgroundResource(R.drawable.bg_dock_icon_btn) }; restartCameraForAudioChange(250)
            }
            updateDetectedMicRoute(false)
        }
    }
    audioManager.registerAudioDeviceCallback(audioDeviceCallback, null)
}

internal fun MainActivity.updateDetectedMicRoute(showToast: Boolean) {
    val btInput = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET) } else null
    val wiredInput = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_DEVICE || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && it.type == AudioDeviceInfo.TYPE_USB_HEADSET) } else null
    val route = when {
        isBluetoothMicActive && btInput != null -> MicRoute.BLUETOOTH
        wiredInput != null -> MicRoute.WIRED
        else -> MicRoute.PHONE
    }
    val changed = route != detectedMicRoute
    detectedMicRoute = route
    if (showToast && changed) Toast.makeText(this, "Mic: $route", Toast.LENGTH_SHORT).show()
}

@SuppressLint("MissingPermission")
internal fun MainActivity.toggleBluetoothMic(button: ImageButton) {
    val activity = this
    if (!isBluetoothMicActive) {
        val btInput = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET) } else null
        if (btInput == null) { Toast.makeText(activity, "Bluetooth mic not found.", Toast.LENGTH_SHORT).show(); return }
        try {
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val commDevice = audioManager.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET } ?: return
                audioManager.setCommunicationDevice(commDevice)
                Handler(Looper.getMainLooper()).postDelayed({ updateDetectedMicRoute(false) }, 150)
            } else {
                val receiver = object : android.content.BroadcastReceiver() {
                    override fun onReceive(context: Context?, intent: Intent?) {
                        when (intent?.getIntExtra(AudioManager.EXTRA_SCO_AUDIO_STATE, -1)) {
                            AudioManager.SCO_AUDIO_STATE_CONNECTED -> { scoConnectTimeoutHandler.removeCallbacksAndMessages(null); try { activity.unregisterReceiver(this) } catch (e: Exception) {}; scoStateReceiver = null; restartCameraForAudioChange(150) }
                            AudioManager.SCO_AUDIO_STATE_DISCONNECTED -> { scoConnectTimeoutHandler.removeCallbacksAndMessages(null); try { activity.unregisterReceiver(this) } catch (e: Exception) {}; scoStateReceiver = null; isBluetoothMicActive = false; updateDetectedMicRoute(false); activity.findViewById<ImageButton>(R.id.btnBluetoothMic).apply { clearColorFilter(); setBackgroundResource(R.drawable.bg_dock_icon_btn) } }
                        }
                    }
                }
                scoStateReceiver = receiver
                registerReceiver(receiver, android.content.IntentFilter(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED))
                audioManager.startBluetoothSco(); audioManager.isBluetoothScoOn = true
                scoConnectTimeoutHandler.postDelayed({ scoStateReceiver?.let { try { activity.unregisterReceiver(it) } catch (e: Exception) {} }; scoStateReceiver = null; isBluetoothMicActive = false; try { audioManager.stopBluetoothSco(); audioManager.isBluetoothScoOn = false; audioManager.mode = AudioManager.MODE_NORMAL } catch (e: Exception) {}; updateDetectedMicRoute(false); activity.findViewById<ImageButton>(R.id.btnBluetoothMic).apply { clearColorFilter(); setBackgroundResource(R.drawable.bg_dock_icon_btn) } }, 8000)
            }
            isBluetoothMicActive = true
            button.setColorFilter(android.graphics.Color.parseColor("#60A5FA"))
            button.setBackgroundResource(R.drawable.bg_dock_icon_active_blue)
            Toast.makeText(activity, "Bluetooth mic selected", Toast.LENGTH_SHORT).show(); restartCameraForAudioChange(300)
        } catch (e: Exception) { e.printStackTrace() }
    } else {
        clearBluetoothRoute(); isBluetoothMicActive = false; button.clearColorFilter(); button.setBackgroundResource(R.drawable.bg_dock_icon_btn)
        Toast.makeText(activity, "Bluetooth mic off", Toast.LENGTH_SHORT).show(); restartCameraForAudioChange(250)
    }
}

@SuppressLint("MissingPermission")
internal fun MainActivity.clearBluetoothRoute() {
    val activity = this
    isBluetoothMicActive = false
    scoStateReceiver?.let { try { activity.unregisterReceiver(it) } catch (e: Exception) {} }; scoStateReceiver = null; scoConnectTimeoutHandler.removeCallbacksAndMessages(null)
    try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) { audioManager.clearCommunicationDevice() } else { audioManager.stopBluetoothSco(); audioManager.isBluetoothScoOn = false }
        audioManager.mode = AudioManager.MODE_NORMAL
    } catch (e: Exception) {}
    findViewById<ImageButton>(R.id.btnBluetoothMic).apply {
        clearColorFilter()
        setBackgroundResource(R.drawable.bg_dock_icon_btn)
    }
}

internal fun MainActivity.restartCameraForAudioChange(delayMs: Long) {
    if (rtmpCamera.isStreaming) {
        val message = if (isBluetoothMicActive) "Bluetooth mic selected. It will take effect after the next stream start." else "Phone mic selected. It will take effect after the next stream start."
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        return
    }
    if (!rtmpCamera.isOnPreview) return
    try { rtmpCamera.stopPreview() } catch (e: Exception) {}
    Handler(Looper.getMainLooper()).postDelayed({ tryStartCameraPreview() }, delayMs)
}
