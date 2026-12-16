package com.notwearable.app.phone

import android.content.Context
import com.notwearable.app.medical.MedicalCard
import com.notwearable.app.medical.MedicalCardStore
import com.notwearable.app.cycle.CycleEntry
import com.notwearable.app.cycle.CycleStore
import com.notwearable.app.medication.MedicationAlarms
import com.notwearable.app.medication.MedicationConfig
import com.notwearable.app.medication.MedicationStore
import com.notwearable.app.personal.AckQueue
import org.json.JSONArray
import org.json.JSONObject

/**
 * The messages for medication and cycle tracking, kept apart from [PhoneLink]'s. Must match
 * Medication.swift and Cycle.swift.
 *
 *  - "medcfg": the iPhone's setup, or that it's off. "med": doses answered here, for its history.
 *    "medack": ids the iPhone has.
 *  - "cyclecfg": the iPhone's whole log, or that it's off. "cycle": what was logged here.
 *    "cycleack": ids the iPhone has.
 *
 * This is personal health data: it goes nowhere but between the two devices, and it isn't
 * written to the log, so nothing here logs anything but that a message was too big or wrong.
 */
object PersonalLink {
    private lateinit var app: Context
    private val kinds = setOf("medcfg", "med", "medack", "cyclecfg", "cycle", "cycleack", MedicalCard.KIND, MedicalCard.ACK)

    /** Called once, when the app's process starts. */
    fun init(context: Context) {
        app = context.applicationContext
        MedicationStore.load(app)
        MedicalCardStore.load(app)
        CycleStore.load(app)
        // Alarms are lost when the app is force-stopped: this puts them back
        MedicationAlarms.refresh(app)
    }

    /** Whether the message is one of these, so the caller leaves it out of the log. */
    fun owns(kind: String) = kind in kinds

    /** Handles the message when it's one of these. */
    fun handle(kind: String, json: JSONObject): Boolean {
        when (kind) {
            MedicalCard.KIND -> MedicalCardStore.receive(app, json)?.let { id ->
                PhoneLink.send(MedicalCard.ACK) { put("id", id) }
            }
            "medcfg" -> MedicationAlarms.apply(app, MedicationConfig.parse(json))
            // A message holds a limited number, so there may be more to send after an answer
            "medack" -> {
                MedicationStore.use(app) { it.outbox.confirm(AckQueue.ids(json)) }
                sendMedication()
            }
            "cyclecfg" -> receiveCycle(json)
            "cycleack" -> {
                CycleStore.use(app) { it.confirm(AckQueue.ids(json)) }
                sendCycle()
            }
            else -> return false
        }
        return true
    }

    private fun receiveCycle(json: JSONObject) {
        if (!json.optBoolean("on")) {
            CycleStore.wipe(app)
            return
        }
        val entries = CycleEntry.parseAll(json.optJSONArray("entries"))
        CycleStore.use(app) { data ->
            data.on = true
            // The iPhone's log was deleted: what was waiting here would bring it back
            if (json.optBoolean("clear")) data.outbox.clear()
            data.confirmed = entries
            data.outbox.confirm(entries.map { it.id })
        }
    }

    /** The iPhone app is there: everything it hasn't confirmed is sent. */
    fun flush() {
        sendMedication()
        sendCycle()
    }

    /** The iPhone is gone: what was sent may not have arrived. */
    fun connectionLost() {
        MedicationStore.use(app) { it.outbox.connectionLost() }
        CycleStore.use(app) { it.outbox.connectionLost() }
    }

    /** Doses answered or missed that the iPhone hasn't confirmed. */
    fun sendMedication() {
        if (!PhoneLink.connected.value) return
        val batch = MedicationStore.use(app) { it.outbox.toSend() }
        if (batch.isNotEmpty()) PhoneLink.send("med") { put("events", JSONArray(batch)) }
    }

    /** What was logged here that the iPhone hasn't confirmed. */
    fun sendCycle() {
        if (!PhoneLink.connected.value) return
        val batch = CycleStore.use(app) { it.outbox.toSend() }
        if (batch.isNotEmpty()) PhoneLink.send("cycle") { put("entries", JSONArray(batch)) }
    }
}
