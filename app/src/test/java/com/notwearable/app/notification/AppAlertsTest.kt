package com.notwearable.app.notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppAlertsTest {
    private val chat = "net.whatsapp.WhatsApp"
    private val shop = "com.example.shop"

    @Test
    fun `an app has one mode at a time`() {
        var rules = AppAlerts.Rules()
        assertEquals(AppMode.BUZZ, rules.modeOf(chat))
        for (mode in listOf(AppMode.OFF, AppMode.SILENT, AppMode.BUZZ)) {
            rules = rules.with(chat, mode)
            assertEquals(mode, rules.modeOf(chat))
        }
        assertEquals(emptySet<String>(), rules.off + rules.silent)
    }

    @Test
    fun `the mode for new apps is only for new ones`() {
        val rules = AppAlerts.Rules(seen = setOf(chat), newApps = AppMode.OFF).meeting(chat).meeting(shop)
        assertEquals(AppMode.BUZZ, rules.modeOf(chat))
        assertEquals(AppMode.OFF, rules.modeOf(shop))
        // Turned on by hand, it stays on
        assertEquals(AppMode.BUZZ, rules.with(shop, AppMode.BUZZ).meeting(shop).modeOf(shop))
    }

    @Test
    fun `apps turned off in an older version stay off`() {
        val rules = AppAlerts.Rules(off = setOf(shop)).meeting(shop)
        assertEquals(AppMode.OFF, rules.modeOf(shop))
    }

    @Test
    fun `codes and taps`() {
        assertEquals(listOf("buzz", "silent", "off"), AppMode.entries.map { it.code })
        assertEquals(AppMode.SILENT, AppMode.of("silent"))
        assertNull(AppMode.of(""))
        assertEquals(AppMode.BUZZ, AppMode.BUZZ.next.next.next)
    }

    @Test
    fun `alert look defaults to the old behaviour`() {
        val rules = AppAlerts.Rules()
        assertTrue(rules.turnOnScreen)
        assertTrue(rules.fullText)
        assertFalse(rules.hideDetails)
        assertTrue(rules.wakesScreen(silent = false))
    }

    @Test
    fun `silent ones never wake the screen`() {
        assertFalse(AppAlerts.Rules().wakesScreen(silent = true))
        assertFalse(AppAlerts.Rules(turnOnScreen = false).wakesScreen(silent = false))
    }

    @Test
    fun `short text is one short line`() {
        assertEquals("On my way", AlertContent.text("On my way", full = false))
        val long = "Are you free for dinner tonight? We could try the new place downtown"
        val short = AlertContent.short(long)
        assertTrue(short.length <= AlertContent.SHORT_LENGTH)
        assertEquals("Are you free for dinner tonight? We…", short)
        assertEquals(long, AlertContent.text(long, full = true))
        assertEquals("a b", AlertContent.short("a\n\n b"))
        // One long word is cut, but not inside an emoji
        assertTrue(AlertContent.short("x".repeat(100)).length == AlertContent.SHORT_LENGTH)
        assertFalse(AlertContent.short("x".repeat(38) + "\uD83D\uDE00\uD83D\uDE00").last().isHighSurrogate())
    }

    @Test
    fun `only whole text expands`() {
        assertTrue(AlertContent.expands("x".repeat(41), full = true))
        assertFalse(AlertContent.expands("x".repeat(41), full = false))
        assertFalse(AlertContent.expands("short", full = true))
    }

    @Test
    fun `details stay hidden until every message was tapped`() {
        val one = 1u
        val two = 2u
        assertFalse(AlertContent.isHidden(false, listOf(one), emptySet()))
        assertTrue(AlertContent.isHidden(true, listOf(one), emptySet()))
        assertFalse(AlertContent.isHidden(true, listOf(one), setOf(one)))
        // A new message in a chat that was opened is hidden again
        assertTrue(AlertContent.isHidden(true, listOf(one, two), setOf(one)))
    }
}

