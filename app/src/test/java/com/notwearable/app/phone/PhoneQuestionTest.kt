package com.notwearable.app.phone

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneQuestionTest {
    @Test
    fun `a burst asks once and all get the answer`() = runBlocking {
        var sent = 0
        val question = PhoneQuestion(5000) { sent++ }
        val asking = List(3) { async { question.ask() } }
        yield()
        question.answer(true)
        assertEquals(listOf(true, true, true), asking.map { it.await() })
        assertEquals(1, sent)
    }

    @Test
    fun `no answer is null, and the next one asks again`() = runBlocking {
        var sent = 0
        val question = PhoneQuestion(20) { sent++ }
        assertNull(question.ask())
        // Too late: nobody is waiting
        question.answer(true)
        assertNull(question.ask())
        assertEquals(2, sent)
    }
}
