package com.notwearable.app.phone

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.ZoneId
import java.util.UUID

/**
 * Ticks and new events on their way to the iPhone, kept across restarts. See [AgendaOutbox]
 * for the rules; [PhoneLink] does the sending and hands the answers over.
 */
object AgendaActions {
    private const val PREFS_NAME = "agenda_actions"
    private const val KEY_OUTBOX = "outbox"
    private const val KEY_PHONE_ACTS = "phone_acts"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var app: Context
    private lateinit var send: (AgendaAction) -> Unit
    private val prefs get() = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _outbox = MutableStateFlow(AgendaOutbox())
    val outbox: StateFlow<AgendaOutbox> = _outbox.asStateFlow()

    private val _notice = MutableStateFlow<String?>(null)
    /** What the iPhone said last. */
    val notice: StateFlow<String?> = _notice.asStateFlow()

    fun init(context: Context, send: (AgendaAction) -> Unit) {
        app = context.applicationContext
        this.send = send
        // Whatever was sent before a restart and not answered goes again
        _outbox.value = AgendaOutbox.parse(prefs.getString(KEY_OUTBOX, null)).resendAll()
    }

    /** An older iPhone app never answers: it only knows the plain "done" for a reminder. */
    val isPhoneOld get() = !prefs.getBoolean(KEY_PHONE_ACTS, true)

    fun setPhoneActs(acts: Boolean) {
        prefs.edit().putBoolean(KEY_PHONE_ACTS, acts).apply()
    }

    fun tick(reminder: Agenda.Reminder) {
        if (!reminder.canTick) return
        val now = System.currentTimeMillis()
        change {
            it.add(
                AgendaAction(
                    UUID.randomUUID().toString(), AgendaAction.Kind.TICK, reminder.title,
                    reminderId = reminder.id, due = reminder.due ?: 0, sendAfter = now + AgendaOutbox.UNDO_MS
                )
            )
        }
        _notice.value = null
        scope.launch {
            delay(AgendaOutbox.UNDO_MS)
            flush()
        }
    }

    fun addEvent(title: String, start: Long, minutes: Int) {
        change {
            it.add(
                AgendaAction(
                    UUID.randomUUID().toString(), AgendaAction.Kind.EVENT, title,
                    start = start, minutes = minutes, zone = ZoneId.systemDefault().id
                )
            )
        }
        _notice.value = null
        flush()
    }

    fun undo(aid: String) = change { it.undo(aid) }

    fun clearNotice() {
        _notice.value = null
    }

    /** Sends what's waiting, if the iPhone is there. */
    @Synchronized
    fun flush() {
        if (!PhoneLink.connected.value) return
        val now = System.currentTimeMillis()
        for (action in _outbox.value.due(now)) {
            change { it.sent(action.aid, now) }
            send(action)
        }
    }

    fun onDisconnected() = change { it.resendAll() }

    fun answered(json: JSONObject) {
        val answer = AgendaAnswer.parse(json)
        val action = _outbox.value.actions.firstOrNull { it.aid == answer.aid } ?: return
        change { it.finish(answer.aid) }
        // A tick that went through shows by itself
        if (!answer.ok || action.kind == AgendaAction.Kind.EVENT) _notice.value = answer.say(action)
    }

    /** Forgets what an older iPhone app would never answer. */
    fun giveUp(action: AgendaAction) {
        change { it.finish(action.aid) }
        if (action.kind == AgendaAction.Kind.EVENT) _notice.value = AgendaAnswer(action.aid, false, "old").say(action)
    }

    @Synchronized
    private fun change(edit: (AgendaOutbox) -> AgendaOutbox) {
        val new = edit(_outbox.value)
        if (new == _outbox.value) return
        _outbox.value = new
        // Written at once: it has to survive the app being killed
        prefs.edit().putString(KEY_OUTBOX, new.toJson()).commit()
    }
}
