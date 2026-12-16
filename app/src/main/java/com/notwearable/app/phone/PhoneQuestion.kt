package com.notwearable.app.phone

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A yes-or-no question for the iPhone app that can't wait long. Asking again before the answer
 * is there waits for the same one, so a burst of notifications asks once.
 */
class PhoneQuestion(private val timeoutMs: Long, private val send: () -> Unit) {
    private var waiting: CompletableDeferred<Boolean>? = null

    /** Null when the iPhone doesn't answer in time. */
    suspend fun ask(): Boolean? {
        var isNew = false
        val question = synchronized(this) {
            waiting ?: CompletableDeferred<Boolean>().also {
                waiting = it
                isNew = true
            }
        }
        if (isNew) send()
        val answer = withTimeoutOrNull(timeoutMs) { question.await() }
        // Unanswered: the next one asks again
        if (answer == null) synchronized(this) { if (waiting === question) waiting = null }
        return answer
    }

    fun answer(yes: Boolean) {
        synchronized(this) { waiting.also { waiting = null } }?.complete(yes)
    }
}
