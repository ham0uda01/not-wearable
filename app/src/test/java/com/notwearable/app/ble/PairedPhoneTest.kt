package com.notwearable.app.ble

import android.bluetooth.BluetoothClass.Device.Major
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PairedPhoneTest {
    private val iphone = PairedDevice("iphone", "My iPhone", Major.PHONE)
    private val mac = PairedDevice("mac", "MacBook", Major.COMPUTER)
    private val buds = PairedDevice("buds", "Buds4 Pro", Major.AUDIO_VIDEO)

    @Test fun keepsAPhone() = assertEquals("iphone", PairedPhone.repair("iphone", listOf(mac, iphone, buds)))

    @Test fun keepsADeviceOfUnknownKind() {
        assertEquals("x", PairedPhone.repair("x", listOf(PairedDevice("x", null, null), iphone)))
        assertEquals("x", PairedPhone.repair("x", listOf(PairedDevice("x", null, Major.UNCATEGORIZED), iphone)))
        assertEquals("gone", PairedPhone.repair("gone", listOf(iphone)))
    }

    @Test fun replacesAMacOrEarbuds() {
        assertEquals("iphone", PairedPhone.repair("mac", listOf(mac, iphone, buds)))
        assertEquals("iphone", PairedPhone.repair("buds", listOf(buds, iphone)))
    }

    @Test fun prefersTheIphoneToAnAndroidPhone() {
        val android = PairedDevice("android", "Galaxy S26", Major.PHONE)
        assertEquals("iphone", PairedPhone.repair("mac", listOf(mac, android, iphone)))
    }

    @Test fun findsARenamedPhone() {
        val renamed = PairedDevice("renamed", "Work", Major.PHONE)
        assertEquals("renamed", PairedPhone.repair("mac", listOf(mac, renamed)))
    }

    @Test fun asksWhenItIsNotClear() {
        assertNull(PairedPhone.repair("mac", listOf(mac, buds)))
        assertNull(PairedPhone.repair("mac", listOf(mac, iphone, iphone.copy(address = "second"))))
    }
}
