@file:OptIn(
    kotlin.js.ExperimentalWasmJsInterop::class,
    kotlin.wasm.ExperimentalWasmInterop::class,
    kotlin.wasm.unsafe.UnsafeWasmMemoryApi::class,
)

package aob.gis.raster

import aob.gis.map.PixelImage
import aob.gis.map.RasterImage
import aob.gis.map.WebImage
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import kotlin.wasm.unsafe.Pointer
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator

/** A file that the user has chosen on a web page. @param blob a `File` or `Blob`. */
public class BlobSource(private val blob: JsAny) : ByteSource {
    override val size: Long = blobSize(blob).toLong()

    override suspend fun read(offset: Long, length: Int): ByteArray {
        checkRange(offset, length)
        val bytes = await { done, fail -> readBlob(blob, offset.toDouble(), length, done, fail) }
        return copyFromJs(checkNotNull(bytes), length)
    }
}

/** Loads a file from a web address, for example for [DtedPack.open]. */
public suspend fun fetchBytes(url: String): ByteArray {
    val bytes = checkNotNull(await { done, fail -> fetchFile(url, done, fail) })
    return copyFromJs(bytes, byteCount(bytes))
}

internal actual suspend fun enterFileThread() {}

internal actual suspend fun enterWorkThread() {}

internal actual suspend fun pause(): Unit = suspendCoroutine { continuation -> runLater { continuation.resume(Unit) } }

internal actual suspend fun fetchImage(url: String, headers: Map<String, String>): RasterImage? =
    await { done, fail -> fetchBitmap(url, done, fail) }?.let(::WebImage)

internal actual suspend fun decodeImage(bytes: ByteArray): RasterImage {
    val data = bytes.toJs()
    return WebImage(checkNotNull(await { done, fail -> decodeBitmap(data, done, fail) }))
}

internal actual suspend fun decodePixels(bytes: ByteArray): PixelImage {
    val data = bytes.toJs()
    val bitmap = checkNotNull(await { done, fail -> decodeBitmap(data, done, fail) })
    val image = WebImage(bitmap)
    // Only used for JPEG, which has no alpha to premultiply.
    val copied = copyFromJs(readBitmap(bitmap), image.width * image.height * 4)
    val pixels = IntArray(image.width * image.height) {
        (copied[4 * it].toInt() and 0xFF) or (copied[4 * it + 1].toInt() and 0xFF shl 8) or
            (copied[4 * it + 2].toInt() and 0xFF shl 16) or (copied[4 * it + 3].toInt() shl 24)
    }
    image.close()
    return PixelImage(image.width, image.height, pixels)
}

/** Waits for JavaScript to call one of two functions. */
private suspend fun await(start: (done: (JsAny?) -> Unit, fail: (String) -> Unit) -> Unit): JsAny? =
    suspendCoroutine { continuation ->
        start({ continuation.resume(it) }, { continuation.resumeWithException(RasterException(it)) })
    }

private const val COPY_BYTES = 1 shl 18

private fun ByteArray.toJs(): JsAny {
    val target = newBytes(size)
    withScopedMemoryAllocator { allocator ->
        val staging = allocator.allocate(minOf(size, COPY_BYTES))
        for (start in indices step COPY_BYTES) {
            val count = minOf(COPY_BYTES, size - start)
            for (i in 0 until count) Pointer(staging.address + i.toUInt()).storeByte(this[start + i])
            copyOut(target, start, wasmMemory, staging.address.toInt(), count)
        }
    }
    return target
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

private fun runLater(action: () -> Unit): Unit = js("setTimeout(action)")

private fun newBytes(size: Int): JsAny = js("new Uint8Array(size)")

private fun copyOut(target: JsAny, offset: Int, memory: JsAny, address: Int, count: Int): Unit =
    js("target.set(new Uint8Array(memory.buffer, address, count), offset)")

private fun copyIn(source: JsAny, offset: Int, memory: JsAny, address: Int, count: Int): Unit =
    js("new Uint8Array(memory.buffer, address, count).set(source.subarray(offset, offset + count))")

private fun blobSize(blob: JsAny): Double = js("blob.size")

private fun readBlob(blob: JsAny, offset: Double, length: Int, done: (JsAny?) -> Unit, fail: (String) -> Unit): Unit = js(
    """{
    blob.slice(offset, offset + length).arrayBuffer().then(
        buffer => done(new Uint8Array(buffer)),
        error => fail("The file can't be read: " + error.message));
}""",
)

private fun byteCount(bytes: JsAny): Int = js("bytes.length")

private fun fetchFile(url: String, done: (JsAny?) -> Unit, fail: (String) -> Unit): Unit = js(
    """{
    const load = async () => {
        const response = await fetch(url);
        if (!response.ok) throw new Error("error " + response.status);
        return new Uint8Array(await response.arrayBuffer());
    };
    load().then(done, error => fail("A file could not be loaded: " + error.message));
}""",
)

private fun fetchBitmap(url: String, done: (JsAny?) -> Unit, fail: (String) -> Unit): Unit = js(
    """{
    const load = async () => {
        let response;
        try {
            response = await fetch(url);
        } catch (error) {
            throw new Error("The map server can't be reached, or it does not allow other websites to use it");
        }
        if ([204, 404, 410].includes(response.status)) return null;
        if (!response.ok) throw new Error("The map server answered with error " + response.status);
        const blob = await response.blob();
        // Services report errors as text in place of the picture.
        if (/xml|json|text|html/.test(blob.type) && !blob.type.includes("svg")) {
            const text = (await blob.text()).replace(/<[^>]*>|\s+/g, " ").trim();
            throw new Error("The map server sent a message instead of a picture: " + text.slice(0, 300));
        }
        return createImageBitmap(blob, { premultiplyAlpha: "premultiply", colorSpaceConversion: "none" });
    };
    load().then(done, error => fail(error.message));
}""",
)

private fun decodeBitmap(bytes: JsAny, done: (JsAny?) -> Unit, fail: (String) -> Unit): Unit = js(
    """{
    createImageBitmap(new Blob([bytes]), { premultiplyAlpha: "premultiply", colorSpaceConversion: "none" }).then(
        done, () => fail("A map picture is damaged or has an unknown format"));
}""",
)

private fun readBitmap(bitmap: JsAny): JsAny = js(
    """{
    const context = new OffscreenCanvas(bitmap.width, bitmap.height).getContext("2d", { willReadFrequently: true });
    context.drawImage(bitmap, 0, 0);
    return new Uint8Array(context.getImageData(0, 0, bitmap.width, bitmap.height).data.buffer);
}""",
)

internal actual val hasFileThread: Boolean get() = false
