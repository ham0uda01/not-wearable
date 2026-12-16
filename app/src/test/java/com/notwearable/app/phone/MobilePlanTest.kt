package com.notwearable.app.phone

import com.notwearable.app.phone.MobilePlan.Plan
import com.notwearable.app.phone.MobilePlan.Screen
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MobilePlanTest {
    @Test
    fun `an embedded plan wins, then the SIM state`() {
        assertEquals(Plan.ESIM, MobilePlan.plan(false, true))
        assertEquals(Plan.ACTIVE, MobilePlan.plan(true, null))
        assertEquals(Plan.NONE, MobilePlan.plan(false, false))
        assertEquals(Plan.UNKNOWN, MobilePlan.plan(null, null))
    }

    @Test
    fun `carrier names are cleaned and codes dropped`() {
        assertEquals("Vodafone", MobilePlan.cleanCarrier("  Vodafone "))
        assertNull(MobilePlan.cleanCarrier(""))
        assertNull(MobilePlan.cleanCarrier("null"))
        assertNull(MobilePlan.cleanCarrier("+49 170 1234567"))
        assertNull(MobilePlan.cleanCarrier(null))
    }

    @Test
    fun `the first screen that exists is used`() {
        assertEquals(Screen.PLAN, MobilePlan.pick(setOf(Screen.SETTINGS, Screen.PLAN)))
        assertEquals(Screen.NETWORKS, MobilePlan.pick(setOf(Screen.SETTINGS, Screen.NETWORKS)))
        assertEquals(Screen.SETTINGS, MobilePlan.pick(setOf(Screen.SETTINGS)))
        assertNull(MobilePlan.pick(emptySet()))
    }

    @Test
    fun `the message round-trips and old ones still parse`() {
        val info = MobilePlanInfo(true, Plan.ESIM, "Vodafone")
        assertEquals(info, MobilePlan.parse(JSONObject(MobilePlan.message(info).toString())))
        assertEquals(MobilePlanInfo(false, Plan.UNKNOWN, null), MobilePlan.parse(JSONObject("""{"t":"plan"}""")))
    }
}
