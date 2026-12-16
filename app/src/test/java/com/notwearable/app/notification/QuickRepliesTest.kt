package com.notwearable.app.notification

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickRepliesTest {
    @Test
    fun blanksAndRepeatsAreDropped() {
        assertEquals(listOf("OK", "Yes"), QuickReplies.clean(listOf("  OK ", "", "   ", "ok", "Yes", "OK")))
    }

    @Test
    fun orderIsKept() {
        assertEquals(listOf("b", "a", "c"), QuickReplies.clean(listOf("b", "a", "c")))
    }

    @Test
    fun lineBreaksBecomeSpaces() {
        assertEquals(listOf("a b"), QuickReplies.clean(listOf("a\nb\r")))
    }

    @Test
    fun atMostTen() {
        val many = (1..30).map { "reply $it" }
        assertEquals(QuickReplies.MAX_COUNT, QuickReplies.clean(many).size)
        assertEquals("reply 1", QuickReplies.clean(many).first())
    }

    @Test
    fun longTextIsCutAtTheLimit() {
        val cut = QuickReplies.clean(listOf("a".repeat(5000))).single()
        assertEquals(QuickReplies.MAX_LENGTH, cut.length)
    }

    @Test
    fun emojiIsNeverCutInHalf() {
        // 99 letters, then a family emoji: several code points that show as one character
        val family = "👨‍👩‍👧‍👦"
        val cut = QuickReplies.clean(listOf("a".repeat(99) + family + "b")).single()
        assertEquals("a".repeat(99) + family, cut)
        // Over the limit by one: the whole emoji goes rather than half of it
        val over = QuickReplies.clean(listOf("a".repeat(100) + family)).single()
        assertEquals("a".repeat(100), over)
    }

    @Test
    fun rightToLeftTextIsKept() {
        val arabic = "شكراً جزيلاً"
        assertEquals(listOf(arabic), QuickReplies.clean(listOf(" $arabic ")))
    }

    @Test
    fun theOriginalsAreValid() {
        assertEquals(QuickReplies.DEFAULTS, QuickReplies.clean(QuickReplies.DEFAULTS))
    }

    @Test
    fun parsingAMessage() {
        val json = JSONObject("""{"t":"replies","list":["OK"," ","OK",5,"Later"]}""")
        assertEquals(listOf("OK", "Later"), QuickReplies.parse(json))
    }

    @Test
    fun anEmptyListIsAnEmptyListNotMissing() {
        assertEquals(emptyList<String>(), QuickReplies.parse(JSONObject("""{"t":"replies","list":[]}""")))
        assertNull(QuickReplies.parse(JSONObject("""{"t":"replies"}""")))
        assertNull(QuickReplies.parse(JSONObject("""{"t":"replies","list":"OK"}""")))
    }

    @Test
    fun aFloodIsReadOnlyInPart() {
        val list = org.json.JSONArray((1..100_000).map { "r$it" })
        val result = QuickReplies.parse(JSONObject().put("list", list))!!
        assertTrue(result.size <= QuickReplies.MAX_COUNT)
    }
}
