package com.notwearable.app.phone

import org.json.JSONObject

/** Health diagnostics and the explicit opt-in from iPhone Summary. */
internal object HealthSyncMessage {
    const val REQUEST = "health-sync?"
    const val STATUS = "health-sync"

    data class Request(val id: Int, val turnOn: Boolean)

    fun parse(json: JSONObject): Request? {
        if (json.optString("t") != REQUEST) return null
        val id = (json.opt("id") as? Int)?.takeIf { it > 0 } ?: return null
        val turnOn = if (json.has("on")) json.opt("on") as? Boolean ?: return null else false
        return Request(id, turnOn)
    }
}
