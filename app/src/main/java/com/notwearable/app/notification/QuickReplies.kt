package com.notwearable.app.notification

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.BreakIterator
import java.util.Locale

/**
 * The quick replies offered on a notification. The iPhone app owns the list: it is edited there
 * and sent over the link, and this is only the watch's copy, so the replies still work when the
 * iPhone is away. The copy is in its own file, outside the settings backup, so restoring a backup
 * can't bring an old list back. With no copy, the originals are used. Same limits as QuickReplies.swift.
 */
object QuickReplies {
    const val MAX_COUNT = 10
    const val MAX_LENGTH = 100

    /** Characters read from one reply before it is cut: more than any reply, less than a flood. */
    private const val READ_LIMIT = 1000

    val DEFAULTS = listOf("OK", "On my way", "Can't talk now", "Call you later", "Thanks!", "👍")

    private const val PREFS = "quick_replies"
    private const val KEY_LIST = "list"

    /** The list to offer now. Also for the New Message feature. May be empty. */
    fun get(context: Context): List<String> = saved(context) ?: DEFAULTS

    /** The list from the iPhone, if it ever sent one: what the iPhone may adopt after a reinstall. */
    fun saved(context: Context): List<String>? {
        val text = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_LIST, null) ?: return null
        return runCatching { texts(JSONArray(text)) }.getOrNull()?.let(::clean)
    }

    /** Keeps what the iPhone sent, cleaned again here since the link isn't trusted. */
    fun receive(context: Context, json: JSONObject) {
        val list = parse(json) ?: return
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_LIST, JSONArray(list).toString()).apply()
    }

    /** The list in a message ("list": array of text), cleaned. Null if the message has none. */
    fun parse(json: JSONObject): List<String>? = json.optJSONArray("list")?.let { clean(texts(it)) }

    private fun texts(array: JSONArray): List<String> =
        (0 until minOf(array.length(), MAX_COUNT * 5)).mapNotNull { (array.opt(it) as? String) }

    /**
     * Trimmed, on one line, cut to [MAX_LENGTH] characters (as a person sees them, so an emoji
     * is never cut in half), without blanks or repeats (capitals aside), at most [MAX_COUNT].
     */
    fun clean(raw: List<String>): List<String> {
        val seen = HashSet<String>()
        val result = ArrayList<String>()
        for (item in raw) {
            val text = limit(oneLine(item.take(READ_LIMIT)))
            if (text.isEmpty() || !seen.add(text.lowercase(Locale.ROOT))) continue
            result += text
            if (result.size == MAX_COUNT) break
        }
        return result
    }

    /** Line breaks and other control characters become spaces; the ends are trimmed. */
    private fun oneLine(text: String): String =
        buildString { for (c in text) append(if (Character.isISOControl(c)) ' ' else c) }.trim()

    private fun limit(text: String): String {
        val breaks = BreakIterator.getCharacterInstance().apply { setText(text) }
        var end = 0
        repeat(MAX_LENGTH) {
            end = breaks.next()
            if (end == BreakIterator.DONE) return text
        }
        return text.substring(0, end).trim()
    }
}
