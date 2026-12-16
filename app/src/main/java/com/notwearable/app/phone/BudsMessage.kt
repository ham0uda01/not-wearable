package com.notwearable.app.phone

import org.json.JSONArray
import org.json.JSONObject

/** JSON on the watch message channel. Must match BudsWatchMessage.swift. Levels are one-based. */
internal sealed interface BudsMessage {
    enum class Mode(val code: Int, val title: String, val tileTitle: String = title) {
        OFF(0, "Off"),
        ANC(1, "Noise cancelling", "ANC"),
        AMBIENT(2, "Ambient sound", "Ambient"),
        ADAPTIVE(3, "Adaptive");

        companion object {
            fun of(code: Int?) = entries.firstOrNull { it.code == code }
        }
    }

    data class Snapshot(
        val session: String,
        val name: String,
        val connected: Boolean,
        val controls: Boolean,
        val left: Int?,
        val right: Int?,
        val caseLevel: Int?,
        val modes: List<Mode>,
        val mode: Mode?,
        val level: Int?,
        val ambientMax: Int?
    ) {
        fun toJson() = JSONObject()
            .put("ambientMax", ambientMax).put("caseLevel", caseLevel)
            .put("connected", connected).put("controls", controls)
            .put("left", left).put("level", level).put("mode", mode?.code)
            .put("modes", JSONArray(modes.map { it.code })).put("name", name)
            .put("right", right).put("session", session)

        companion object {
            fun parse(json: JSONObject): Snapshot {
                val modes = json.getJSONArray("modes")
                return Snapshot(
                    json.getString("session"), json.getString("name"),
                    json.getBoolean("connected"), json.getBoolean("controls"),
                    json.int("left")?.takeIf { it in 0..100 },
                    json.int("right")?.takeIf { it in 0..100 },
                    json.int("caseLevel")?.takeIf { it in 0..100 },
                    (0 until modes.length()).mapNotNull { Mode.of(modes.opt(it) as? Int) }.distinct(),
                    Mode.of(json.int("mode")), json.int("level")?.takeIf { it in 1..5 },
                    json.int("ambientMax")?.takeIf { it in 1..5 }
                )
            }
        }
    }

    sealed interface Change {
        data class Mode(val code: Int) : Change
        data class Level(val level: Int) : Change
    }

    enum class Result(val code: String) {
        SENT("sent"), NOT_CONNECTED("notConnected"), UNSUPPORTED("unsupported")
    }

    data class State(val snapshot: Snapshot?) : BudsMessage
    data class Request(val id: String, val session: String, val change: Change) : BudsMessage
    data class Reply(val id: String, val result: Result, val busy: Boolean = false) : BudsMessage

    fun toJson(): JSONObject = when (this) {
        is State -> JSONObject().put("state", snapshot?.toJson()).put("t", "buds")
        is Request -> JSONObject().put("id", id).apply {
            when (val value = change) {
                is Change.Level -> put("level", value.level)
                is Change.Mode -> put("mode", value.code)
            }
        }.put("session", session).put("t", "buds-set")
        is Reply -> JSONObject().put("busy", true.takeIf { busy }).put("id", id)
            .put("result", result.code).put("t", "buds-result")
    }

    fun bytes(): ByteArray = toJson().sortedJson().toByteArray()

    companion object {
        fun parse(json: JSONObject): BudsMessage? = runCatching {
            when (json.optString("t")) {
                "buds" -> State(if (json.isNull("state")) null else Snapshot.parse(json.getJSONObject("state")))
                "buds-set" -> {
                    val id = json.getString("id").takeIf { it.isNotEmpty() } ?: return null
                    val session = json.getString("session").takeIf { it.isNotEmpty() } ?: return null
                    val mode = json.int("mode")
                    val level = json.int("level")
                    val change = when {
                        mode != null && json.isNull("level") -> Change.Mode(mode)
                        level != null && json.isNull("mode") -> Change.Level(level)
                        else -> return null
                    }
                    Request(id, session, change)
                }
                "buds-result" -> {
                    val id = json.getString("id").takeIf { it.isNotEmpty() } ?: return null
                    val result = Result.entries.firstOrNull { it.code == json.optString("result") } ?: return null
                    Reply(id, result, json.optBoolean("busy"))
                }
                else -> null
            }
        }.getOrNull()
    }
}

private fun JSONObject.int(key: String): Int? = opt(key) as? Int

// Android and the host org.json library store keys in different orders.
private fun JSONObject.sortedJson(): String =
    keys().asSequence().sorted().joinToString(separator = ",", prefix = "{", postfix = "}") { key ->
        val value = when (val item = get(key)) {
            is JSONObject -> item.sortedJson()
            is String -> JSONObject.quote(item)
            else -> item.toString()
        }
        "${JSONObject.quote(key)}:$value"
    }
