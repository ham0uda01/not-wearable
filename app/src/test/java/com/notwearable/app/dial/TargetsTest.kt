package com.notwearable.app.dial

import com.notwearable.app.classic.ClassicLink
import com.notwearable.app.classic.ObexSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class TargetsTest {

    @Test
    fun oneNumberSpelledTwiceIsOneChoice() {
        val targets = Targets.forCall(listOf("050 123 4567", "0501234567", "04 222 3333", "n/a"))
        assertEquals(listOf("0501234567", "042223333"), targets.map { it.value })
        assertEquals("050 123 4567", targets[0].label)
    }

    @Test
    fun messagesCanGoToNumbersAndEmails() {
        val targets = Targets.forMessage(listOf("*123#", "050 123 4567"), listOf("a@example.com", "not an address"))
        assertEquals(listOf("0501234567", "a@example.com"), targets.map { it.value })
    }

    @Test
    fun onlyACertainFailureIsSafeToSendAgain() {
        assertTrue(SendFailure.neverSent(ClassicLink.NotAllowed("no")))
        assertTrue(SendFailure.neverSent(ObexSession.ObexException("refused", 0xC3)))
        assertFalse(SendFailure.neverSent(ObexSession.ObexException("Connection closed")))
        assertFalse(SendFailure.neverSent(IOException("socket closed")))
    }
}
