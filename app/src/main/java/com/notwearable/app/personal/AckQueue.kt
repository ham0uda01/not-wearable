package com.notwearable.app.personal

import org.json.JSONArray
import org.json.JSONObject

/**
 * Entries made on the watch that the iPhone hasn't confirmed yet. Each has an "id"; one is sent
 * once per connection and stays here until the iPhone answers with its id, so nothing is lost
 * while the iPhone is away, and nothing is counted twice when it comes back.
 */
class AckQueue(entries: List<JSONObject> = emptyList()) {
    private val waiting = entries.toMutableList()
    private val sent = mutableSetOf<String>()

    val size get() = waiting.size

    fun all(): List<JSONObject> = waiting.toList()

    /** Adds an entry, unless one with the same id is already here. */
    fun add(entry: JSONObject): Boolean {
        val id = entry.getString("id")
        if (waiting.any { it.getString("id") == id }) return false
        waiting.add(entry)
        return true
    }

    /** Up to [limit] entries that haven't been sent on this connection; they count as sent now. */
    fun toSend(limit: Int = 20): List<JSONObject> {
        val batch = waiting.filter { it.getString("id") !in sent }.take(limit)
        batch.forEach { sent.add(it.getString("id")) }
        return batch
    }

    /** The iPhone has these. Returns how many were here. */
    fun confirm(ids: Collection<String>): Int {
        val before = waiting.size
        waiting.removeAll { it.getString("id") in ids }
        sent.removeAll(ids.toSet())
        return before - waiting.size
    }

    /** The connection dropped: whatever was sent may not have arrived, so it is sent again. */
    fun connectionLost() = sent.clear()

    fun clear() {
        waiting.clear()
        sent.clear()
    }

    fun toJson(): JSONArray = JSONArray(waiting)

    companion object {
        fun parse(array: JSONArray?): AckQueue = AckQueue(
            (0 until (array?.length() ?: 0)).mapNotNull { index ->
                array!!.optJSONObject(index)?.takeIf { it.has("id") }
            }
        )

        /** The ids in a message that confirms entries. */
        fun ids(json: JSONObject): List<String> {
            val array = json.optJSONArray("ids") ?: return emptyList()
            return (0 until array.length()).map { array.optString(it) }.filter { it.isNotEmpty() }
        }
    }
}
