package com.notwearable.app.dial

import android.content.Context
import com.notwearable.app.ble.BondManager
import com.notwearable.app.classic.ClassicLink
import com.notwearable.app.classic.MessageSender
import com.notwearable.app.classic.ObexSession
import com.notwearable.app.notification.QuickReplies
import com.notwearable.app.notification.ReplyReceiver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Who a new message goes to: [address] is a number or an email, [name] what the screen calls them. */
data class Recipient(val name: String, val address: String) {
    /** The address under the name, or nothing when the name is the address. */
    val detail: String? get() = address.takeIf { it != name }
}

/** The quick replies to offer for a new message: the ones the Reply action has, edited on the iPhone. */
fun quickReplyChoices(context: Context): List<String> = QuickReplies.get(context)

/** Whether a failed send certainly never reached the iPhone's Messages. */
object SendFailure {

    /**
     * True only when the iPhone said no, never opened the connection, or the watch wasn't
     * allowed to try: nothing was handed over. A link that broke while sending could have delivered the message, so it isn't
     * counted as safe to send again.
     */
    fun neverSent(e: Throwable): Boolean =
        e is ClassicLink.NotAllowed || e is SecurityException || (e is ObexSession.ObexException && e.code != 0)
}

/**
 * Sends the new message through [MessageSender], the same way Reply does, and remembers how it
 * went so the screen can say it even after leaving and coming back. One at a time, and a
 * failed send is never retried here: only a new tap sends again, and only when the iPhone
 * certainly didn't get the message. The text and the recipient are kept only in memory, only
 * while the screen shows them, and never logged.
 */
object OutgoingMessage {

    sealed interface State {
        data object Idle : State
        data class Sending(val to: String) : State
        data class Sent(val to: String) : State
        /** Not sent, for sure. [reason] says what to do. */
        data class NotSent(val to: String, val reason: String) : State
        /** The link broke while sending: it may or may not have gone. */
        data class Unsure(val to: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Starts sending. False if a message is still on its way: nothing is started then. */
    fun send(context: Context, to: Recipient, text: String): Boolean {
        val app = context.applicationContext
        synchronized(this) {
            if (_state.value is State.Sending) return false
            _state.value = State.Sending(to.name)
        }
        scope.launch {
            val paired = runCatching { BondManager(app).getBondedDevice() != null }.getOrDefault(true)
            if (!paired) {
                _state.value = State.NotSent(to.name, "No iPhone is paired.")
                return@launch
            }
            _state.value = try {
                MessageSender.send(app, to.address, to.name, text)
                State.Sent(to.name)
            } catch (e: Exception) {
                when {
                    e is ObexSession.ObexException && e.isRefused -> State.NotSent(to.name, ReplyReceiver.ALLOW_HINT)
                    SendFailure.neverSent(e) -> State.NotSent(to.name, "The iPhone didn't take it. Try again near it.")
                    else -> State.Unsure(to.name)
                }
            }
        }
        return true
    }

    /** Forgets a result that was read (and a send that is still going stays shown). */
    fun dismiss() {
        synchronized(this) { if (_state.value !is State.Sending) _state.value = State.Idle }
    }

    /** One line about the last message, or null. */
    fun summary(state: State): String? = when (state) {
        State.Idle -> null
        is State.Sending -> "Sending to ${state.to}…"
        is State.Sent -> "Message sent to ${state.to}."
        is State.NotSent -> "Not sent to ${state.to}. ${state.reason}"
        is State.Unsure -> "Couldn't tell if the message to ${state.to} went. Check Messages on the iPhone before sending it again."
    }
}
