package com.notwearable.app.medical

import org.json.JSONObject

/** The fields and wire format of the opt-in card supplied by the iPhone. */
object MedicalCard {
    const val KIND = "medicalCard"
    const val ACK = "medicalCardAck"
    private const val MAX_FIELD = 240
    private const val MAX_PACKET_BYTES = 7_000

    enum class Field(val key: String, val title: String) {
        NAME("name", "Name"),
        BLOOD("blood", "Blood type"),
        ALLERGIES("allergies", "Allergies"),
        CONDITIONS("conditions", "Conditions"),
        MEDICATION("medication", "Medication"),
        CONTACTS("contacts", "Emergency contacts")
    }

    internal data class Packet(val id: String, val fields: Map<Field, String>?)

    internal fun fields(json: JSONObject): Map<Field, String>? {
        val card = linkedMapOf<Field, String>()
        for (field in Field.entries) {
            if (!json.has(field.key)) continue
            val text = (json.opt(field.key) as? String)?.takeIf { it.length <= MAX_FIELD } ?: return null
            if (text.isNotBlank()) card[field] = text
        }
        return card
    }

    internal fun parse(json: JSONObject): Packet? {
        val id = (json.opt("id") as? String)?.takeIf { it.length in 1..64 } ?: return null
        val on = json.opt("on") as? Boolean ?: return null
        if (!on) return Packet(id, null)
        val card = json.optJSONObject("card") ?: return null
        if (card.toString().toByteArray().size > MAX_PACKET_BYTES) return null
        val fields = fields(card)?.takeIf { it.isNotEmpty() } ?: return null
        return Packet(id, fields)
    }
}
