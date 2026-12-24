@file:OptIn(
    kotlin.js.ExperimentalWasmJsInterop::class,
    kotlin.wasm.ExperimentalWasmInterop::class,
    kotlin.wasm.unsafe.UnsafeWasmMemoryApi::class,
)

package aob.gis.wfs

import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import kotlin.wasm.unsafe.Pointer
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator

private const val COPY_BYTES = 1 shl 18

internal actual suspend fun fetch(url: String, headers: Map<String, String>): Answer = suspendCoroutine { continuation ->
    // Header names and values can't contain line breaks.
    val lines = headers.entries.joinToString("\n") { "${it.key}\n${it.value}" }
    fetchBytes(
        url, lines,
        { status, bytes, size -> continuation.resume(Answer(status, copyFromJs(bytes, size))) },
        { continuation.resumeWithException(WfsException(it)) },
    )
}

private fun copyFromJs(source: JsAny, size: Int): ByteArray {
    val result = ByteArray(size)
    withScopedMemoryAllocator { allocator ->
        val staging = allocator.allocate(minOf(size, COPY_BYTES))
        for (start in 0 until size step COPY_BYTES) {
            val count = minOf(COPY_BYTES, size - start)
            copyIn(source, start, wasmMemory, staging.address.toInt(), count)
            for (i in 0 until count) result[start + i] = Pointer(staging.address + i.toUInt()).loadByte()
        }
    }
    return result
}

private fun copyIn(source: JsAny, offset: Int, memory: JsAny, address: Int, count: Int): Unit =
    js("new Uint8Array(memory.buffer, address, count).set(source.subarray(offset, offset + count))")

private fun fetchBytes(url: String, headers: String, done: (Int, JsAny, Int) -> Unit, fail: (String) -> Unit): Unit = js(
    """{
    const load = async () => {
        const lines = headers ? headers.split("\n") : [], sent = {};
        for (let i = 0; i < lines.length; i += 2) sent[lines[i]] = lines[i + 1];
        const response = await fetch(url, { headers: sent, signal: AbortSignal.timeout(60000) });
        return [response.status, new Uint8Array(await response.arrayBuffer())];
    };
    load().then(([status, bytes]) => done(status, bytes, bytes.length), error => fail(
        error.name === "TimeoutError" ? "The server took too long to answer" :
        "The server can't be reached, or it does not allow other websites to use it"));
}""",
)
