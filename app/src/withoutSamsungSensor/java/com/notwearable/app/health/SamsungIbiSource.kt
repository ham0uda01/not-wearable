package com.notwearable.app.health

import android.content.Context

internal object SamsungIbiSource {
    const val available = false

    fun connect(context: Context, deliver: (IbiEvent) -> Unit): IbiConnection? {
        deliver(IbiEvent.Failed(IbiProblem.SDK_MISSING))
        return null
    }
}
