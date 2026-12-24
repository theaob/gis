package aob.gis.raster

import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/**
 * Divides long work into short pieces where the thread that draws has to do it, which is the case in a browser.
 * The work calls [pause] often, and [goOn] gives it time in each frame. Where files have a thread of their own,
 * the work runs there without a stop.
 */
internal class Slices {
    private var waiting: Continuation<Unit>? = null
    private var started = TimeSource.Monotonic.markNow()

    /** Waits for the next [goOn] if the time is used up. Nothing that others wait for may be held meanwhile. */
    suspend fun pause() {
        if (hasFileThread || started.elapsedNow() < MOST) return
        suspendCoroutine { waiting = it }
    }

    fun goOn() {
        started = TimeSource.Monotonic.markNow()
        waiting?.let {
            waiting = null
            it.resume(Unit)
        }
    }

    private companion object {
        val MOST = 5.milliseconds
    }
}
