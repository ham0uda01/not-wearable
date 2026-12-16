package com.notwearable.app.phone

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.telephony.TelephonyManager
import android.telephony.euicc.EuiccManager
import org.json.JSONObject

/** The watch's mobile plan, as the Mobile Plan page and the iPhone show it. Never holds the number, IMEI, EID or ICCID. */
data class MobilePlanInfo(val lte: Boolean, val plan: MobilePlan.Plan, val carrier: String?)

/** Pure rules for the Mobile Plan page, and the message about it. Must match MobilePlan.swift. */
object MobilePlan {
    enum class Plan(val code: String) {
        /** An eSIM plan is on. */
        ESIM("esim"),
        /** A plan is on; the watch doesn't say whether it's an eSIM. */
        ACTIVE("on"),
        NONE("none"),
        UNKNOWN("?");

        companion object {
            fun of(code: String?) = entries.firstOrNull { it.code == code } ?: UNKNOWN
        }
    }

    /** Where the button can take someone, best first, and where to tap from there. */
    enum class Screen(val hint: String) {
        PLAN("Opens the eSIM screen."),
        NETWORKS("Opens Mobile networks. Then look for Mobile plans."),
        SETTINGS("Opens Settings. Then tap Connections, Mobile networks, and look for Mobile plans.")
    }

    const val MANUAL = "On the watch, open Settings, then Connections, Mobile networks, and look for Mobile plans."

    val STEPS = listOf(
        "On the watch, open Settings, then Connections, then Mobile networks. Look for Mobile plans (the name can differ).",
        "Choose to add a plan and follow your carrier's steps.",
        "The sure way is Galaxy Wearable on an Android phone, during the watch's first setup. Samsung's pages disagree on whether a plan can be added without one.",
        "Using your iPhone's number on the watch is up to your carrier. Ask them."
    )

    /** Whether the SIM is working, from a TelephonyManager SIM state. Null when it doesn't say. */
    fun simReady(state: Int): Boolean? = when (state) {
        TelephonyManager.SIM_STATE_READY -> true
        TelephonyManager.SIM_STATE_ABSENT -> false
        else -> null
    }

    fun plan(simReady: Boolean?, embeddedActive: Boolean?): Plan = when {
        embeddedActive == true -> Plan.ESIM
        simReady == true -> Plan.ACTIVE
        simReady == false -> Plan.NONE
        else -> Plan.UNKNOWN
    }

    /** A carrier's name, or null when it's blank or looks like a number or code. */
    fun cleanCarrier(raw: String?): String? {
        val name = raw?.trim()?.take(32) ?: return null
        if (name.isEmpty() || name.equals("null", true) || name.count { it.isDigit() } * 2 > name.length) return null
        return name
    }

    /** The first screen that exists, in the order of [Screen]. */
    fun pick(available: Set<Screen>): Screen? = Screen.entries.firstOrNull { it in available }

    fun message(info: MobilePlanInfo): JSONObject = JSONObject().put("t", "plan").also { fill(it, info) }

    fun fill(json: JSONObject, info: MobilePlanInfo) {
        json.put("lte", info.lte).put("plan", info.plan.code)
        info.carrier?.let { json.put("carrier", it) }
    }

    /** Fields are optional: a missing one is "no LTE" or unknown. */
    fun parse(json: JSONObject) = MobilePlanInfo(
        json.optBoolean("lte"), Plan.of(json.optString("plan")), cleanCarrier(json.optString("carrier").ifEmpty { null })
    )

    // --- The watch itself ----------------------------------------------------------------------

    @SuppressLint("MissingPermission")
    fun read(context: Context): MobilePlanInfo {
        val pm = context.packageManager
        val lte = pm.hasSystemFeature(PackageManager.FEATURE_TELEPHONY) || pm.hasSystemFeature(PackageManager.FEATURE_TELEPHONY_DATA)
        if (!lte) return MobilePlanInfo(false, Plan.NONE, null)
        val phone = context.getSystemService(TelephonyManager::class.java)
        val ready = runCatching { simReady(phone.simState) }.getOrNull()
        // Needs READ_PHONE_STATE, which Calls on Watch asks for. Without it: unknown, never asked for here
        val embedded = runCatching {
            context.getSystemService(android.telephony.SubscriptionManager::class.java)
                .activeSubscriptionInfoList?.any { it.isEmbedded }
        }.getOrNull()
        val plan = plan(ready, embedded)
        val carrier = if (plan == Plan.NONE) null else runCatching {
            cleanCarrier(phone.simOperatorName) ?: cleanCarrier(phone.networkOperatorName)
        }.getOrNull()
        return MobilePlanInfo(true, plan, carrier)
    }

    private fun intentFor(context: Context, screen: Screen) = when (screen) {
        Screen.PLAN -> Intent(EuiccManager.ACTION_MANAGE_EMBEDDED_SUBSCRIPTIONS)
            .takeIf { runCatching { context.getSystemService(EuiccManager::class.java)?.isEnabled }.getOrNull() == true }
        Screen.NETWORKS -> Intent(Settings.ACTION_NETWORK_OPERATOR_SETTINGS)
        Screen.SETTINGS -> Intent(Settings.ACTION_SETTINGS)
    }?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Each screen's intent, only when something on the watch can handle it. */
    fun intents(context: Context): Map<Screen, Intent> = Screen.entries.mapNotNull { screen ->
        intentFor(context, screen)?.takeIf { context.packageManager.resolveActivity(it, 0) != null }?.let { screen to it }
    }.toMap()

    /** Opens the best screen from the watch's own UI. Null when none would open. */
    fun open(context: Context): Screen? {
        val found = intents(context)
        for (screen in Screen.entries) {
            val intent = found[screen] ?: continue
            if (runCatching { context.startActivity(intent) }.isSuccess) return screen
        }
        return null
    }
}
