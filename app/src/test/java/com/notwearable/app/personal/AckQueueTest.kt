package com.notwearable.app.personal

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AckQueueTest {
    private fun entry(id: String) = JSONObject().put("id", id).put("x", 1)

    @Test
    fun `an id is only queued once`() {
        val queue = AckQueue()
        assertTrue(queue.add(entry("a")))
        assertFalse(queue.add(entry("a")))
        assertEquals(1, queue.size)
    }

    @Test
    fun `entries are sent once until the connection drops`() {
        val queue = AckQueue()
        queue.add(entry("a"))
        queue.add(entry("b"))
        assertEquals(listOf("a", "b"), queue.toSend().map { it.getString("id") })
        assertTrue(queue.toSend().isEmpty())
        queue.add(entry("c"))
        assertEquals(listOf("c"), queue.toSend().map { it.getString("id") })
        queue.connectionLost()
        assertEquals(listOf("a", "b", "c"), queue.toSend().map { it.getString("id") })
    }

    @Test
    fun `sends in batches`() {
        val queue = AckQueue()
        repeat(5) { queue.add(entry("e$it")) }
        assertEquals(2, queue.toSend(2).size)
        assertEquals(2, queue.toSend(2).size)
        assertEquals(1, queue.toSend(2).size)
    }

    @Test
    fun `confirmed entries are gone, and unknown ids do no harm`() {
        val queue = AckQueue()
        queue.add(entry("a"))
        queue.add(entry("b"))
        queue.toSend()
        assertEquals(1, queue.confirm(listOf("a", "zzz")))
        assertEquals(0, queue.confirm(listOf("a")))
        queue.connectionLost()
        assertEquals(listOf("b"), queue.toSend().map { it.getString("id") })
    }

    @Test
    fun `reads the ids of a confirmation`() {
        val json = JSONObject().put("t", "medack").put("ids", JSONArray(listOf("a", "", "b")))
        assertEquals(listOf("a", "b"), AckQueue.ids(json))
        assertTrue(AckQueue.ids(JSONObject()).isEmpty())
    }

    @Test
    fun `survives being saved, and sends again afterwards`() {
        val queue = AckQueue()
        queue.add(entry("a"))
        queue.toSend()
        val copy = AckQueue.parse(JSONArray(queue.toJson().toString()))
        assertEquals(listOf("a"), copy.toSend().map { it.getString("id") })
        assertEquals(0, AckQueue.parse(null).size)
    }

    @Test
    fun `a private file is written in one piece and can be removed`() {
        val file = File.createTempFile("personal", ".json").apply { delete() }
        val private = PrivateFile(file)
        assertEquals(null, private.read())
        private.write("one")
        private.write("two")
        assertEquals("two", private.read())
        assertFalse(File(file.path + ".tmp").exists())
        private.delete()
        assertEquals(null, private.read())
    }
}
