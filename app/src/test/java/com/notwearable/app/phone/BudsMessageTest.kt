package com.notwearable.app.phone

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The UTF-8 fixtures match BudsWatchMessageTests.swift. */
class BudsMessageTest {
    @Test
    fun state() {
        check(
            BudsMessage.State(BudsMessage.Snapshot(
                session = "pair-1", name = "Galaxy Buds4 Pro", connected = true, controls = true,
                left = 94, right = 88, caseLevel = 76,
                modes = listOf(BudsMessage.Mode.OFF, BudsMessage.Mode.AMBIENT, BudsMessage.Mode.ADAPTIVE, BudsMessage.Mode.ANC),
                mode = BudsMessage.Mode.AMBIENT, level = 3, ambientMax = 5
            )),
            """{"state":{"ambientMax":5,"caseLevel":76,"connected":true,"controls":true,"left":94,"level":3,"mode":2,"modes":[0,2,3,1],"name":"Galaxy Buds4 Pro","right":88,"session":"pair-1"},"t":"buds"}"""
        )
        check(
            BudsMessage.State(BudsMessage.Snapshot(
                session = "pair-2", name = "Galaxy Buds", connected = false, controls = false,
                left = null, right = null, caseLevel = null,
                modes = listOf(BudsMessage.Mode.OFF, BudsMessage.Mode.AMBIENT),
                mode = null, level = null, ambientMax = 5
            )),
            """{"state":{"ambientMax":5,"connected":false,"controls":false,"modes":[0,2],"name":"Galaxy Buds","session":"pair-2"},"t":"buds"}"""
        )
        check(BudsMessage.State(null), """{"t":"buds"}""")
    }

    @Test
    fun requests() {
        check(BudsMessage.Request("r1", "pair-1", BudsMessage.Change.Mode(1)),
            """{"id":"r1","mode":1,"session":"pair-1","t":"buds-set"}""")
        check(BudsMessage.Request("r2", "pair-1", BudsMessage.Change.Level(5)),
            """{"id":"r2","level":5,"session":"pair-1","t":"buds-set"}""")
        check(BudsMessage.Request("r3", "pair-1", BudsMessage.Change.Mode(99)),
            """{"id":"r3","mode":99,"session":"pair-1","t":"buds-set"}""")
    }

    @Test
    fun results() {
        check(BudsMessage.Reply("r1", BudsMessage.Result.SENT), """{"id":"r1","result":"sent","t":"buds-result"}""")
        check(BudsMessage.Reply("r1", BudsMessage.Result.NOT_CONNECTED), """{"id":"r1","result":"notConnected","t":"buds-result"}""")
        check(BudsMessage.Reply("r1", BudsMessage.Result.UNSUPPORTED), """{"id":"r1","result":"unsupported","t":"buds-result"}""")
        check(BudsMessage.Reply("r1", BudsMessage.Result.UNSUPPORTED, busy = true),
            """{"busy":true,"id":"r1","result":"unsupported","t":"buds-result"}""")
    }

    @Test
    fun ignoresInvalidMessages() {
        for (json in listOf(
            """{"id":"r1","level":5,"mode":1,"session":"pair-1","t":"buds-set"}""",
            """{"id":"r1","mode":1,"t":"buds-set"}""",
            """{"id":"r1","level":"5","session":"pair-1","t":"buds-set"}""",
            """{"id":"r1","result":"done","t":"buds-result"}""",
            """{"t":"hello"}"""
        )) {
            assertNull(json, BudsMessage.parse(JSONObject(json)))
        }
    }

    private fun check(message: BudsMessage, json: String) {
        assertArrayEquals(json.toByteArray(), message.bytes())
        assertEquals(message, BudsMessage.parse(JSONObject(json)))
    }
}
