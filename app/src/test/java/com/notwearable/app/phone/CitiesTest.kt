package com.notwearable.app.phone

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId

/** The message is the one CityTests (Swift) checks that the iPhone app sends: change both. */
class CitiesTest {
    private val message = """
        {"t":"cities","list":[
        {"at":7300,"code":2,"day":true,"days":[[0,61,28,18]],"detail":"Île-de-France, France","feels":23,"hi":28,
        "hours":[[7200,25,2,1],[10800,26,61,1]],"lo":18,"place":"Paris","temp":25,"zone":"Europe/Paris"},
        {"at":7300,"code":2,"day":true,"days":[[0,61,28,18]],"detail":"Texas, United States","feels":23,"hi":28,
        "hours":[[7200,25,2,1],[10800,26,61,1]],"lo":18,"place":"Paris","temp":25,"zone":"America/Chicago"}]}
    """

    @Test
    fun twoCitiesWithTheSameName() {
        val cities = Weather.parseCities(JSONObject(message))
        assertEquals(listOf("Paris", "Paris"), cities.map { it.place })
        assertEquals(listOf("Île-de-France, France", "Texas, United States"), cities.map { it.detail })
        assertEquals(25 to Condition.PARTLY_CLOUDY, cities[0].now(7300))
        assertEquals(Weather.Day(0, Condition.RAIN, 28, 18), cities[1].days.single())
        assertEquals(ZoneId.of("America/Chicago"), cities[1].zoneId)
    }

    @Test
    fun noCities() {
        assertEquals(emptyList<Weather>(), Weather.parseCities(JSONObject("""{"t":"cities","list":[]}""")))
    }

    @Test
    fun theCurrentLocationIsNotACity() {
        // The weather message is as it was: no detail, no zone
        val weather = Weather.parse(
            JSONObject(
                """{"t":"weather","at":1000,"place":"London","temp":24,"feels":26,"code":2,"day":true,
                "hi":28,"lo":19,"hours":[],"days":[]}"""
            )
        )
        assertEquals("", weather.detail)
        assertNull(weather.zoneId)
        // A zone this watch doesn't know falls back to its own
        assertNull(Weather.parse(JSONObject(message.replace("Europe/Paris", "Mars/Olympus")
            .let { JSONObject(it).getJSONArray("list").getJSONObject(0).toString() })).zoneId)
    }

    @Test
    fun oldForecastsAreMarkedLikeTheCurrentOne() {
        val city = Weather.parseCities(JSONObject(message)).first()
        assertEquals(false, city.isOld(7300 + 3600))
        assertEquals(true, city.isOld(7300 + 13 * 3600))
    }
}
