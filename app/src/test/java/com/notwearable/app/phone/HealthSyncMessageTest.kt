package com.notwearable.app.phone

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HealthSyncMessageTest {
    @Test
    fun readsStatusWithoutChangingTheSetting() {
        assertEquals(
            HealthSyncMessage.Request(4, turnOn = false),
            HealthSyncMessage.parse(JSONObject("""{"id":4,"t":"health-sync?"}"""))
        )
    }

    @Test
    fun onlyAnExplicitBooleanTrueRequestsOptIn() {
        assertEquals(
            HealthSyncMessage.Request(5, turnOn = true),
            HealthSyncMessage.parse(JSONObject("""{"id":5,"on":true,"t":"health-sync?"}"""))
        )
        assertNull(HealthSyncMessage.parse(JSONObject("""{"id":5,"on":"true","t":"health-sync?"}""")))
        assertNull(HealthSyncMessage.parse(JSONObject("""{"id":5,"on":1,"t":"health-sync?"}""")))
        assertNull(HealthSyncMessage.parse(JSONObject("""{"on":true,"t":"health-sync?"}""")))
        assertNull(HealthSyncMessage.parse(JSONObject("""{"id":0,"on":true,"t":"health-sync?"}""")))
        assertNull(HealthSyncMessage.parse(JSONObject("""{"id":5,"on":true,"t":"hello"}""")))
    }
}
