package com.notwearable.app.phone

import org.json.JSONArray
import org.json.JSONObject

/** The earbuds' own messages. The iPhone app writes them; the watch only passes on the kinds it knows. */
internal object BudsFrames {
    const val RING = 0xA0
    const val STOP_RINGING = 0xA1

    /** Settings the iPhone app can send. Anything else, such as a firmware message, is refused. */
    private val settings = setOf(
        0x48, 0x6A, 0x6C, 0x6E, 0x6F, 0x78, 0x79, 0x7A, 0x7B, 0x80, 0x82, 0x83, 0x84, 0x86, 0x89, 0x8B, 0x8F,
        0x90, 0x92, 0x98, RING, STOP_RINGING, 0xAF, 0xC9, 0xDA, 0xDE
    )

    fun build(id: Int, vararg payload: Int): ByteArray {
        val body = byteArrayOf(id.toByte()) + payload.map(Int::toByte)
        val size = payload.size + 3
        val crc = crc(body)
        return byteArrayOf(0xFD.toByte(), size.toByte(), (size shr 8).toByte()) + body +
            byteArrayOf(crc.toByte(), (crc shr 8).toByte(), 0xDD.toByte())
    }

    /** What kind of message this is, or null when it's damaged or not a setting. */
    fun kind(frame: ByteArray): Int? {
        if (frame.size !in 7..64) return null
        fun at(index: Int) = frame[index].toInt() and 0xFF
        val (size, end) = when (at(0)) {
            0xFD -> (at(1) or (at(2) shl 8)) to 0xDD
            0xFE -> at(2) to 0xEE
            else -> return null
        }
        if (size != frame.size - 4 || at(frame.size - 1) != end) return null
        val crc = at(frame.size - 3) or (at(frame.size - 2) shl 8)
        if (crc != crc(frame.copyOfRange(3, frame.size - 3))) return null
        return at(3).takeIf { it in settings }
    }

    fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02X".format(it) }

    fun bytes(hex: String): ByteArray? {
        if (hex.length % 2 != 0) return null
        return hex.chunked(2).map { (it.toIntOrNull(16) ?: return null).toByte() }.toByteArray()
    }

    /** Frames from a message, or null if any of them may not be sent. */
    fun parse(json: JSONArray?): List<String>? {
        val frames = (0 until (json?.length() ?: 0)).map { json!!.optString(it) }
        return frames.takeIf { it.size in 1..8 && it.all { frame -> bytes(frame)?.let(::kind) != null } }
    }

    private fun crc(bytes: ByteArray): Int = bytes.fold(0) { start, byte ->
        (0 until 8).fold(start xor ((byte.toInt() and 0xFF) shl 8)) { value, _ ->
            (if (value and 0x8000 != 0) (value shl 1) xor 0x1021 else value shl 1) and 0xFFFF
        }
    }
}

/** The selected earbuds, as the watch can recognise them, and what may be set on them. */
internal data class BudsTarget(val pair: String, val color: Int?, val controls: List<Control>) {
    data class Option(val title: String, val frames: List<String>)

    data class Control(val id: String, val title: String, val options: List<Option>, val on: Int?) {
        val isRing get() = id == RING
    }

    fun control(id: String) = controls.find { it.id == id }

    fun with(id: String, option: Int) = copy(
        controls = controls.map { if (it.id == id && !it.isRing) it.copy(on = option) else it }
    )

    fun selecting(on: JSONObject) = copy(
        controls = controls.map { it.copy(on = (on.opt(it.id) as? Int)?.takeIf { option -> option in it.options.indices }) }
    )

    fun toJson(): JSONObject = JSONObject().put("color", color).put("controls", JSONArray(controls.map { control ->
        JSONObject().put("id", control.id).put("on", control.on).put("options", JSONArray(control.options.map {
            JSONObject().put("frames", JSONArray(it.frames)).put("title", it.title)
        })).put("title", control.title)
    })).put("pair", pair)

    companion object {
        const val NOISE = "noise"
        const val AMBIENT = "ambient"
        const val RING = "find"

        fun isPair(value: String) = value.length == 12 && BudsFrames.bytes(value) != null

        fun parse(json: JSONObject): BudsTarget? = runCatching {
            val pair = json.getString("pair").takeIf(::isPair) ?: return null
            val controls = json.getJSONArray("controls")
            BudsTarget(pair, json.opt("color") as? Int, (0 until controls.length()).map { index ->
                val control = controls.getJSONObject(index)
                val options = control.getJSONArray("options")
                Control(
                    control.getString("id"), control.getString("title"),
                    (0 until options.length()).map {
                        val option = options.getJSONObject(it)
                        Option(option.getString("title"), BudsFrames.parse(option.optJSONArray("frames")) ?: return null)
                    },
                    (control.opt("on") as? Int)?.takeIf { it in 0 until options.length() }
                )
            })
        }.getOrNull()
    }
}

/**
 * Finds the selected pair among the broadcasts nearby. The earbuds accept settings from any watch, so
 * this decides whose they are. They send two broadcasts: one names the pair, as the iPhone knows it.
 * The other takes the settings and carries the end of the earbuds' own address, the [Entry.tag].
 */
internal class BudsMatcher(
    private val pair: String, private val color: Int?,
    /** The tag this pair had before. */
    private val known: String?,
    /** The ends of the addresses of things paired with this watch. */
    private val paired: Set<String>
) {
    data class Entry(val address: String, val tag: String, val rssi: Int)

    private val entries = mutableMapOf<String, Entry>()
    private val pairBytes = BudsFrames.bytes(pair) ?: ByteArray(0)
    private var firstEntryAt = 0L
    private var pairIsOut = false

    /** [record] is the whole broadcast, [service] what it says for the settings service. */
    fun hear(address: String, rssi: Int, record: ByteArray?, service: ByteArray?, now: Long) {
        if (record != null && pairBytes.isNotEmpty() && record.contains(pairBytes) && !isInClosedCase(record)) pairIsOut = true
        if (service == null || service.size < 4) return
        fun at(index: Int) = service[index].toInt() and 0xFF
        if (color != null && color != (at(0) shl 8 or at(1))) return
        if (entries.isEmpty()) firstEntryAt = now
        val strongest = maxOf(rssi, entries[address]?.rssi ?: rssi)
        entries[address] = Entry(address, BudsFrames.hex(service.copyOfRange(2, 4)), strongest)
    }

    /** The earbud to connect to, once it's clear whose it is. The one to [avoid] just failed. */
    fun pick(now: Long, avoid: String? = null): Entry? {
        val tag = tag(now) ?: return null
        return entries.values.filter { it.tag == tag }.maxByOrNull { if (it.address == avoid) it.rssi - 200 else it.rssi }
    }

    /** More than one pair of this kind is near, and nothing tells which is the owner's. */
    val isUnclear get() = known == null && tags.size > 1 && paired.intersect(tags).size != 1

    private val tags get() = entries.values.map { it.tag }.toSet()

    private fun tag(now: Long): String? {
        if (known != null) return known.takeIf { it in tags }
        paired.intersect(tags).singleOrNull()?.let { return it }
        // Never paired with this watch: only the one pair that is near while the selected one is out
        val only = tags.singleOrNull() ?: return null
        val isNear = entries.values.any { it.rssi >= NEAR }
        return only.takeIf { pairIsOut && isNear && now - firstEntryAt >= SETTLE_MS }
    }

    private fun isInClosedCase(record: ByteArray): Boolean {
        val start = record.indexOf(STATUS)
        val state = record.getOrNull(start + STATUS.size + 7)?.toInt() ?: return false
        return start >= 0 && state and 0xFF shr 6 == 3
    }

    companion object {
        private const val NEAR = -75
        private const val SETTLE_MS = 1_500L
        /** Samsung's company number, then the kind of broadcast that names the pair. */
        private val STATUS = byteArrayOf(0x75, 0x00, 0x42, 0x09)

        /** The tag the earbuds at this address would have. */
        fun tagOf(address: String): String? = address.split(':').takeIf { it.size == 6 }?.let { it[5] + it[4] }?.uppercase()

        private fun ByteArray.indexOf(part: ByteArray): Int =
            (0..size - part.size).firstOrNull { start -> part.indices.all { this[start + it] == part[it] } } ?: -1

        private fun ByteArray.contains(part: ByteArray) = indexOf(part) >= 0
    }
}
