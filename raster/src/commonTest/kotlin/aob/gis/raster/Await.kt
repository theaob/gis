package aob.gis.raster

import kotlin.concurrent.Volatile
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

private class Answer<T> {
    @Volatile
    var result: Result<T>? = null
}

/** Runs a coroutine to its end. In Wasm that only works if it never really waits. */
internal fun <T> await(block: suspend () -> T): T {
    val answer = Answer<T>()
    block.startCoroutine(Continuation(EmptyCoroutineContext) { answer.result = it })
    val start = TimeSource.Monotonic.markNow()
    while (true) {
        answer.result?.let { return it.getOrThrow() }
        check(start.elapsedNow() < 30.seconds) { "The coroutine did not finish" }
    }
}
