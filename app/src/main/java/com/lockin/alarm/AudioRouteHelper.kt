package com.lockin.alarm

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build

object AudioRouteHelper {

    data class HeadphoneStatus(
        val connected: Boolean,
        val deviceLabel: String
    )

    fun getHeadphoneStatus(context: Context): HeadphoneStatus {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)

        for (device in outputs) {
            when (device.type) {
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> {
                    val name = device.productName?.toString()?.takeIf { it.isNotBlank() }
                    return HeadphoneStatus(true, name ?: "หูฟังบลูทูธ")
                }
                AudioDeviceInfo.TYPE_WIRED_HEADSET,
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> {
                    return HeadphoneStatus(true, "หูฟังมีสาย")
                }
                AudioDeviceInfo.TYPE_USB_HEADSET -> {
                    return HeadphoneStatus(true, "หูฟัง USB-C")
                }
                AudioDeviceInfo.TYPE_HEARING_AID -> {
                    return HeadphoneStatus(true, "อุปกรณ์ช่วยฟัง")
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (device.type == AudioDeviceInfo.TYPE_BLE_HEADSET) {
                    val name = device.productName?.toString()?.takeIf { it.isNotBlank() }
                    return HeadphoneStatus(true, name ?: "หูฟัง BLE")
                }
            }
        }
        return HeadphoneStatus(false, "ไม่ได้ต่อหูฟัง")
    }

    fun isHeadphoneConnected(context: Context): Boolean = getHeadphoneStatus(context).connected
}
