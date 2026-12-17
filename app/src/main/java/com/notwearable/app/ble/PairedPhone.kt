package com.notwearable.app.ble

import android.bluetooth.BluetoothClass

/** Something in the watch's list of paired Bluetooth devices. [majorClass] is null when it isn't known. */
internal data class PairedDevice(val address: String, val name: String?, val majorClass: Int?)

/** Tells the iPhone from the earbuds, computers and other things paired with the watch. */
internal object PairedPhone {
    private val neverPhones = setOf(
        BluetoothClass.Device.Major.COMPUTER,
        BluetoothClass.Device.Major.AUDIO_VIDEO,
        BluetoothClass.Device.Major.PERIPHERAL,
        BluetoothClass.Device.Major.WEARABLE
    )

    /**
     * The address to keep as the phone. Earlier versions saved whatever paired last, such as a Mac
     * or earbuds: then it's the paired iPhone, or null if it isn't clear which one that is.
     */
    fun repair(saved: String, paired: List<PairedDevice>): String? {
        // Not listed, or of an unknown kind: it may well be the iPhone
        if (paired.find { it.address == saved }?.majorClass !in neverPhones) return saved
        val others = paired.filter { it.address != saved && it.majorClass !in neverPhones }
        others.singleOrNull { it.name?.contains("iPhone", ignoreCase = true) == true }?.let { return it.address }
        return others.singleOrNull { it.majorClass == BluetoothClass.Device.Major.PHONE }?.address
    }
}
