package com.notwearable.app.phone

import org.json.JSONArray
import org.json.JSONObject

/**
 * Something to change in the iPhone's Calendar or Reminders. It stays on the watch until the
 * iPhone answers; [aid] is its own, so the iPhone does it at most once however often it's sent.
 */
data class AgendaAction(
    val aid: String,
    val kind: Kind,
    val title: String,
    /** For a tick: which reminder, and the due time the watch showed (seconds, 0 without one). */
    val reminderId: String = "",
    val due: Long = 0,
    /** For an event: seconds since 1970, length, and the zone the time was chosen in. */
    val start: Long = 0,
    val minutes: Int = 0,
    val zone: String = "",
    /** Milliseconds. Not sent before this, so there's time to undo. */
    val sendAfter: Long = 0,
    /** Milliseconds; 0 while it hasn't been sent, -1 when it has to go again. */
    val sentAt: Long = 0
) {
    enum class Kind(val message: String) { TICK("tick"), EVENT("event") }

    /** Once it's on its way it can't be taken back. */
    val canUndo get() = sentAt == 0L

    fun fill(json: JSONObject): JSONObject = json.put("aid", aid).apply {
        if (kind == Kind.TICK) put("id", reminderId).put("due", due)
        else put("title", title).put("start", start).put("mins", minutes).put("tz", zone)
    }

    fun toJson(): JSONObject = fill(JSONObject()).put("kind", kind.name).put("title", title)
        .put("after", sendAfter).put("sent", sentAt)

    companion object {
        fun parse(json: JSONObject) = AgendaAction(
            aid = json.getString("aid"), kind = Kind.valueOf(json.getString("kind")), title = json.getString("title"),
            reminderId = json.optString("id"), due = json.optLong("due"),
            start = json.optLong("start"), minutes = json.optInt("mins"), zone = json.optString("tz"),
            sendAfter = json.optLong("after"), sentAt = json.optLong("sent")
        )
    }
}

/** The actions waiting for the iPhone, oldest first. */
data class AgendaOutbox(val actions: List<AgendaAction> = emptyList()) {
    /** Reminders that are ticked but not confirmed: not to be listed as still to do. */
    val tickedIds get() = actions.filter { it.kind == AgendaAction.Kind.TICK }.map { it.reminderId }.toSet()

    /** Ticking the same reminder again while the first waits adds nothing. */
    fun add(action: AgendaAction): AgendaOutbox =
        if (action.kind == AgendaAction.Kind.TICK && action.reminderId in tickedIds) this
        else AgendaOutbox(actions + action)

    fun undo(aid: String) = AgendaOutbox(actions.filterNot { it.aid == aid && it.canUndo })

    /** What to send now: never sent, or sent [RETRY_MS] ago with no answer. */
    fun due(now: Long) = actions.filter {
        now >= it.sendAfter && (it.sentAt <= 0L || now - it.sentAt >= RETRY_MS)
    }

    fun sent(aid: String, now: Long) = AgendaOutbox(actions.map { if (it.aid == aid) it.copy(sentAt = now) else it })

    /** The connection dropped: whatever wasn't answered goes again on the next one. */
    fun resendAll() = AgendaOutbox(actions.map { if (it.sentAt == 0L) it else it.copy(sentAt = -1) })

    /** The iPhone answered. */
    fun finish(aid: String) = AgendaOutbox(actions.filterNot { it.aid == aid })

    fun toJson(): String = JSONArray().apply { actions.forEach { put(it.toJson()) } }.toString()

    companion object {
        const val UNDO_MS = 5_000L
        const val RETRY_MS = 60_000L

        fun parse(text: String?): AgendaOutbox = runCatching {
            val array = JSONArray(text.orEmpty())
            AgendaOutbox(List(array.length()) { AgendaAction.parse(array.getJSONObject(it)) })
        }.getOrDefault(AgendaOutbox())
    }
}

/** What the iPhone said about an action. */
data class AgendaAnswer(val aid: String, val ok: Boolean, val why: String) {
    /** For the watch's screen. */
    fun say(action: AgendaAction): String {
        val name = "“${action.title}”"
        val isTick = action.kind == AgendaAction.Kind.TICK
        if (ok) return if (isTick) "Completed $name." else "Added $name to Calendar."
        return when (why) {
            "access" -> "Not Wearable may not change " + (if (isTick) "Reminders" else "Calendar") +
                " on the iPhone. Allow it in Settings there."
            "gone" -> "$name is already done or no longer on the iPhone."
            "changed" -> "$name has changed on the iPhone, so it wasn't completed."
            "nocalendar" -> "The iPhone has no calendar that can be written to, so $name wasn't added."
            "unsure" -> "The iPhone can't tell whether $name was saved. Check it there."
            "old" -> "Update Not Wearable on the iPhone to add events from the watch."
            else -> "The iPhone couldn't " + (if (isTick) "complete $name." else "add $name.")
        }
    }

    companion object {
        fun parse(json: JSONObject) =
            AgendaAnswer(json.getString("aid"), json.getBoolean("ok"), json.optString("why"))
    }
}
