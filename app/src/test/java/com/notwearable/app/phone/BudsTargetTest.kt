package com.notwearable.app.phone

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Recorded from Buds4 Pro, with the pair's own numbers replaced by made-up ones. */
class BudsTargetTest {
    private val pair = "0A1B2C3D4E5F"
    private val color = 0x0167
    private val pairRecord = bytes(
        "1AFF7500420981021415062101112233016705445566000000007700", "0FFF7500000A1B2C3D4E5F655B5C000505"
    )
    private val left = bytes("016712340E")
    private val right = bytes("016712340F")
    private val stranger = bytes("0167A1B20F")

    @Test
    fun framesMatchTheOnesTheBudsAccepted() {
        assertArrayEquals(bytes("FD04007801D191DD"), BudsFrames.build(0x78, 1))
        assertArrayEquals(bytes("FD04007802B2A1DD"), BudsFrames.build(0x78, 2))
        assertArrayEquals(bytes("FD04007800F081DD"), BudsFrames.build(0x78, 0))
        assertEquals(0x78, BudsFrames.kind(BudsFrames.build(0x78, 1)))
        assertEquals(BudsFrames.STOP_RINGING, BudsFrames.kind(BudsFrames.build(BudsFrames.STOP_RINGING)))
    }

    @Test
    fun damagedAndUnknownFramesAreRefused() {
        assertNull(BudsFrames.kind(bytes("FD04007801D192DD")))
        assertNull(BudsFrames.kind(bytes("FD05007801D191DD")))
        assertNull(BudsFrames.kind(bytes("FD04007801D191EE")))
        assertNull(BudsFrames.kind(byteArrayOf()))
        // A firmware update message: well formed, but not a setting
        assertNull(BudsFrames.kind(BudsFrames.build(0xBC, 1)))
        assertNull(BudsFrames.parse(JSONArray(listOf("FD04007801D191DD", "00"))))
        assertNull(BudsFrames.parse(JSONArray()))
        assertNull(BudsFrames.parse(null))
        assertNotNull(BudsFrames.parse(JSONArray(listOf("FD04007801D191DD"))))
    }

    @Test
    fun targetMatchesTheIphone() {
        val target = BudsTarget(pair, color, listOf(
            BudsTarget.Control("noise", "Noise control", listOf(
                BudsTarget.Option("Off", listOf("FD04007800F081DD")),
                BudsTarget.Option("Noise cancelling", listOf("FD04007801D191DD"))
            ), 1)
        ))
        // The same text is in BudsRelayTests.swift
        val json = """{"color":359,"controls":[{"id":"noise","on":1,"options":[{"frames":["FD04007800F081DD"],"title":"Off"},{"frames":["FD04007801D191DD"],"title":"Noise cancelling"}],"title":"Noise control"}],"pair":"0A1B2C3D4E5F"}"""
        assertEquals(target, BudsTarget.parse(JSONObject(json)))
        assertEquals(target, BudsTarget.parse(target.toJson()))
        assertEquals(0, target.with("noise", 0).control("noise")?.on)
        assertNull(BudsTarget.parse(JSONObject(json.replace("D191DD", "D192DD"))))
        assertNull(BudsTarget.parse(JSONObject(json.replace(pair, "D84B"))))
    }

    @Test
    fun pairedWithTheWatch() {
        assertEquals("1234", BudsMatcher.tagOf("00:11:22:33:34:12"))
        val matcher = BudsMatcher(pair, color, null, setOf("1234"))
        matcher.hear("A", -60, null, stranger, 0)
        assertNull(matcher.pick(5_000))
        matcher.hear("B", -80, null, left, 100)
        assertEquals("B", matcher.pick(100)?.address)
        assertFalse(matcher.isUnclear)
    }

    @Test
    fun neverPairedWithTheWatch() {
        val matcher = BudsMatcher(pair, color, null, emptySet())
        matcher.hear("B", -60, null, right, 0)
        // One pair is near, but the selected pair wasn't heard
        assertNull(matcher.pick(5_000))
        matcher.hear("S", -70, pairRecord, null, 200)
        assertNull("another pair may still turn up", matcher.pick(1_000))
        assertEquals("1234", matcher.pick(1_600)?.tag)
    }

    @Test
    fun aStrangersPairIsNotUsed() {
        val unclear = BudsMatcher(pair, color, null, emptySet())
        unclear.hear("S", -70, pairRecord, null, 0)
        unclear.hear("A", -60, null, left, 0)
        unclear.hear("B", -50, null, stranger, 0)
        assertNull(unclear.pick(9_000))
        assertTrue(unclear.isUnclear)

        val inCase = BudsMatcher(pair, color, null, emptySet())
        val closed = pairRecord.copyOf().also { it[13] = 0xC9.toByte() }
        inCase.hear("S", -60, closed, null, 0)
        inCase.hear("B", -60, null, stranger, 0)
        assertNull(inCase.pick(9_000))

        val far = BudsMatcher(pair, color, null, emptySet())
        far.hear("S", -70, pairRecord, null, 0)
        far.hear("B", -90, null, stranger, 0)
        assertNull(far.pick(9_000))

        val known = BudsMatcher(pair, color, "1234", emptySet())
        known.hear("B", -40, null, stranger, 0)
        assertNull(known.pick(9_000))
        known.hear("A", -90, null, left, 0)
        assertEquals("A", known.pick(9_000)?.address)

        val otherModel = BudsMatcher(pair, 0x0154, "1234", emptySet())
        otherModel.hear("A", -40, null, left, 0)
        assertNull(otherModel.pick(9_000))
    }

    @Test
    fun theOtherEarbudAfterAFailure() {
        val matcher = BudsMatcher(pair, color, "1234", emptySet())
        matcher.hear("L", -50, null, left, 0)
        assertEquals("L", matcher.pick(0, avoid = "L")?.address)
        matcher.hear("R", -80, null, right, 0)
        assertEquals("L", matcher.pick(0)?.address)
        assertEquals("R", matcher.pick(0, avoid = "L")?.address)
    }

    private fun bytes(vararg hex: String) = BudsFrames.bytes(hex.joinToString("").replace(" ", ""))!!
}
