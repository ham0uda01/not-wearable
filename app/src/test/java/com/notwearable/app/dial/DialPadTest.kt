package com.notwearable.app.dial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DialPadTest {

    @Test
    fun cleansNumbers() {
        assertEquals("+971501234567", DialPad.clean(" +971 (50) 123-45.67 "))
        assertEquals("+971501234567", DialPad.clean("(+971) 50 123 4567"))
        assertEquals("*123*4#", DialPad.clean("*123*4#"))
        assertEquals("0501", DialPad.clean("05+01"))
        assertEquals("+97141234567", DialPad.clean("+971 4 123 4567;ext=12"))
        assertEquals("800123", DialPad.clean("800123,,4"))
        assertEquals("0501234567", DialPad.clean("٠٥٠ ١٢٣ ٤٥٦٧"))
        assertEquals("", DialPad.clean("call me"))
    }

    @Test
    fun dialableNeedsADigit() {
        assertTrue(DialPad.isDialable("*#06#"))
        assertFalse(DialPad.isDialable("#"))
        assertFalse(DialPad.isDialable("+"))
        assertFalse(DialPad.isDialable(""))
    }

    @Test
    fun textsOnlyGoToRealNumbers() {
        assertEquals("+971501234567", DialPad.forMessage("+971 50 123 4567"))
        assertNull(DialPad.forMessage("*123#"))
        assertNull(DialPad.forMessage("12"))
    }

    @Test
    fun keypadInput() {
        assertEquals("05", DialPad.press("0", '5'))
        assertEquals("+", DialPad.press("", '+'))
        assertEquals("05", DialPad.press("05", '+'))
        assertEquals("05", DialPad.press("05", 'a'))
        assertEquals("+", DialPad.pressZeroLong(""))
        assertEquals("50", DialPad.pressZeroLong("5"))
        assertEquals("5", DialPad.backspace("50"))
        assertEquals("", DialPad.backspace(""))
        val full = "1".repeat(DialPad.MAX_LENGTH)
        assertEquals(full, DialPad.press(full, '2'))
    }

    @Test
    fun showsTheEndOfALongNumber() {
        assertEquals("12345", DialPad.visible("12345", 5))
        assertEquals("…3456", DialPad.visible("123456", 5))
    }

    @Test
    fun knowsEmergencyNumbers() {
        assertTrue(DialPad.isEmergency("112"))
        assertTrue(DialPad.isEmergency("911"))
        assertFalse(DialPad.isEmergency("9112"))
        assertFalse(DialPad.isEmergency("+971501234999"))
    }
}
