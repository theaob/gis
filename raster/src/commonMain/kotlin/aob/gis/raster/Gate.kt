package aob.gis.raster

import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/** Lets one coroutine through at a time. All of them must run on the same thread. */
internal class Gate {
    private var isTaken = false
    private val waiting = ArrayDeque<Continuation<Unit>>()

    suspend inline fun <T> pass(block: () -> T): T {
        enter()
        try {
            return block()
        } finally {
            leave()
        }
    }

    suspend fun enter() {
        if (isTaken) suspendCoroutine { waiting += it } else isTaken = true
    }

    fun leave() {
        val next = waiting.removeFirstOrNull()
        if (next == null) isTaken = false else next.resume(Unit)
    }
}
