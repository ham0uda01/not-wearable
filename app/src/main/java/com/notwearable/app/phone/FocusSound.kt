package com.notwearable.app.phone

import org.json.JSONObject

/** A Focus owns the sound mode only while the watch stays in the mode it requested. */
internal object FocusSound {
    const val KIND = "focusSound"
    const val ACK = "focusSoundAck"
    const val END = "end"

    data class Request(val id: String, val mode: WatchSound.Mode?)
    data class Reply(val id: String, val reason: String?)
    data class Session(val previous: WatchSound.Mode, val applied: WatchSound.Mode, val overridden: Boolean = false) {
        fun observe(mode: WatchSound.Mode) = copy(overridden = overridden || mode != applied)
    }

    data class Change(val session: Session?, val mode: WatchSound.Mode? = null)

    fun request(json: JSONObject): Request? {
        val id = (json.opt("id") as? String)?.takeIf { it.length in 1..64 } ?: return null
        val mode = json.opt("mode") as? String ?: return null
        return Request(id, if (mode == END) null else WatchSound.Mode.of(mode) ?: return null)
    }

    fun change(saved: Session?, current: WatchSound.Mode, requested: WatchSound.Mode?): Change {
        val session = saved?.observe(current)
        if (requested == null) {
            return Change(null, session?.previous?.takeUnless { session.overridden || it == current })
        }
        if (session?.applied == requested) return Change(session)
        val previous = session?.takeUnless { it.overridden }?.previous ?: current
        return Change(Session(previous, requested), requested.takeUnless { it == current })
    }
}
