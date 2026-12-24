package com.notificationreader.app.audio

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

data class HeadphoneStatus(
    val isConnected: Boolean,
    val deviceName: String? = null
)

object HeadphoneDetector {

    fun getHeadphoneStatus(context: Context): HeadphoneStatus {
        val audioManager = context.applicationContext
            .getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return HeadphoneStatus(isConnected = false)

        val outputDevices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val matched = outputDevices.firstOrNull { isHeadphoneDeviceType(it.type) }
            ?: return HeadphoneStatus(isConnected = false)

        return HeadphoneStatus(
            isConnected = true,
            deviceName = resolveDeviceName(matched)
        )
    }

    fun observeHeadphoneStatus(context: Context): Flow<HeadphoneStatus> = callbackFlow {
        val appContext = context.applicationContext
        val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

        if (audioManager == null) {
            trySend(HeadphoneStatus(isConnected = false))
            close()
            return@callbackFlow
        }

        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                trySend(getHeadphoneStatus(appContext))
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                trySend(getHeadphoneStatus(appContext))
            }
        }

        val handler = Handler(Looper.getMainLooper())
        audioManager.registerAudioDeviceCallback(callback, handler)
        trySend(getHeadphoneStatus(appContext))

        awaitClose {
            audioManager.unregisterAudioDeviceCallback(callback)
        }
    }.distinctUntilChanged()

    fun isHeadphoneDeviceType(type: Int): Boolean {
        if (type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
            type == AudioDeviceInfo.TYPE_USB_HEADSET ||
            type == AudioDeviceInfo.TYPE_USB_DEVICE ||
            type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
        ) {
            return true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            type == AudioDeviceInfo.TYPE_HEARING_AID
        ) {
            return true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            type == AudioDeviceInfo.TYPE_BLE_HEADSET
        ) {
            return true
        }
        return false
    }

    private fun resolveDeviceName(device: AudioDeviceInfo): String {
        val productName = device.productName?.toString()?.trim().orEmpty()
        if (productName.isNotBlank() && !productName.equals(Build.MODEL, ignoreCase = true)) {
            return productName
        }

        return when {
            device.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                device.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Дротові навушники"

            device.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                device.type == AudioDeviceInfo.TYPE_USB_DEVICE -> "USB-навушники"

            device.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                device.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth-навушники"

            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                device.type == AudioDeviceInfo.TYPE_HEARING_AID -> "Слуховий апарат"

            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                device.type == AudioDeviceInfo.TYPE_BLE_HEADSET -> "BLE-навушники"

            else -> "Навушники"
        }
    }
}
