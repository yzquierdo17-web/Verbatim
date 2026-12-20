package com.verbatim.recorder.audio

import com.verbatim.recorder.S
import com.verbatim.recorder.R

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager

enum class InputKind { PHONE, WIRED, USB, BLUETOOTH }

data class InputOption(val key: String, val label: String, val kind: InputKind, val device: AudioDeviceInfo?)

/** Lists external mics (USB, wired, Bluetooth) so the user can pick one. */
object AudioInputs {
    const val AUTO = "auto"
    private const val TYPE_BLE_HEADSET = 26 // AudioDeviceInfo.TYPE_BLE_HEADSET (API 31)

    private val supported = setOf(
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_USB_DEVICE,
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        TYPE_BLE_HEADSET,
    )

    fun list(context: Context): List<InputOption> {
        val am = context.getSystemService(AudioManager::class.java)
        val options = mutableListOf(InputOption(AUTO, S(R.string.phone_mic), InputKind.PHONE, null))
        am.getDevices(AudioManager.GET_DEVICES_INPUTS)
            .filter { it.type in supported }
            .distinctBy { key(it) }
            .forEach { options += InputOption(key(it), label(it), kind(it), it) }
        return options
    }

    fun resolve(context: Context, key: String?): AudioDeviceInfo? =
        if (key == null || key == AUTO) null else list(context).firstOrNull { it.key == key }?.device

    fun isBluetooth(d: AudioDeviceInfo) =
        d.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || d.type == TYPE_BLE_HEADSET

    private fun key(d: AudioDeviceInfo) = "${d.type}:${d.productName}"

    private fun kind(d: AudioDeviceInfo) = when (d.type) {
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> InputKind.WIRED
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> InputKind.USB
        else -> InputKind.BLUETOOTH
    }

    private fun label(d: AudioDeviceInfo) = when (kind(d)) {
        InputKind.WIRED -> S(R.string.wired_mic)
        InputKind.USB -> "USB · ${d.productName}"
        InputKind.BLUETOOTH -> "Bluetooth · ${d.productName}"
        InputKind.PHONE -> S(R.string.phone_mic)
    }
}
