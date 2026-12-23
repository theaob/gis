@file:OptIn(
    kotlin.js.ExperimentalWasmJsInterop::class,
    kotlin.wasm.ExperimentalWasmInterop::class,
    kotlin.wasm.unsafe.UnsafeWasmMemoryApi::class,
)

package aob.gis.map

import kotlin.wasm.unsafe.Pointer
import kotlin.wasm.unsafe.wasmMemory
import kotlin.wasm.unsafe.withScopedMemoryAllocator

/**
 * A picture that the browser has decoded.
 *
 * @param bitmap an `ImageBitmap` with premultiplied alpha.
 */
public class WebImage(internal val bitmap: JsAny) : RasterImage {
    override val width: Int = bitmapWidth(bitmap)
    override val height: Int = bitmapHeight(bitmap)
    override fun close(): Unit = closeBitmap(bitmap)
}

/** Copies pixels into a `Uint8Array`, through the memory that JavaScript can see. */
internal fun IntArray.toJsPixels(): JsAny {
    val target = newBytes(size * Int.SIZE_BYTES)
    withScopedMemoryAllocator { allocator ->
        val staging = allocator.allocate(minOf(size, COPY_INTS) * Int.SIZE_BYTES)
        var start = 0
        while (start < size) {
            val count = minOf(COPY_INTS, size - start)
            for (i in 0 until count) {
                Pointer(staging.address + (i * Int.SIZE_BYTES).toUInt()).storeInt(this[start + i])
            }
            copyBytes(target, start * Int.SIZE_BYTES, wasmMemory, staging.address.toInt(), count * Int.SIZE_BYTES)
            start += count
        }
    }
    return target
}

private const val COPY_INTS = 1 shl 16

private fun bitmapWidth(bitmap: JsAny): Int = js("bitmap.width")
private fun bitmapHeight(bitmap: JsAny): Int = js("bitmap.height")
private fun closeBitmap(bitmap: JsAny): Unit = js("bitmap.close()")
private fun newBytes(size: Int): JsAny = js("new Uint8Array(size)")
private fun copyBytes(target: JsAny, offset: Int, memory: JsAny, address: Int, count: Int): Unit =
    js("target.set(new Uint8Array(memory.buffer, address, count), offset)")
