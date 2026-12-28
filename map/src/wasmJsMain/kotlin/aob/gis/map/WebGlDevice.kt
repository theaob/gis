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
 * Draws with WebGL 2.
 *
 * @param gl a `WebGL2RenderingContext`.
 */
public class WebGlDevice(private val gl: JsAny) : GraphicsDevice {
    /** Asking for a program waits until it is compiled, so nothing asks before the first drawing with it. */
    private class Pipeline(gl: JsAny, val program: JsAny, val attributes: List<Attribute>, val blends: Boolean) {
        val ints: JsAny? by lazy {
            checkProgram(gl, program)
            uniform(gl, program, "ints")
        }

        /** The array from its first, fourth and seventh `vec4` on, or null where it is shorter. */
        val floats: List<JsAny?> by lazy { List(3) { uniform(gl, program, "floats[${3 * it}]") } }
    }
    private class Texture(val texture: JsAny, val mipmaps: Boolean)
    private class Buffer(val buffer: JsAny, val vertexArray: JsAny)

    private val pipelines = ArrayList<Pipeline>()
    private val buffers = ArrayList<Buffer>()
    private val textures = ArrayList<Texture>()

    init {
        useFirstVertex(gl)
    }

    override fun createPipeline(
        vertexShader: String,
        fragmentShader: String,
        attributes: List<Attribute>,
        blends: Boolean,
    ): Int {
        pipelines += Pipeline(gl, linkProgram(gl, HEADER + vertexShader, HEADER + fragmentShader), attributes, blends)
        return pipelines.size - 1
    }

    override fun createBuffer(pipeline: Int): Int {
        val attributes = pipelines[pipeline].attributes
        val buffer = createBuffer(gl)
        val vertexArray = createVertexArray(gl)
        bindVertexArray(gl, vertexArray)
        bindBuffer(gl, buffer)
        val stride = attributes.sumOf { it.ints } * Int.SIZE_BYTES
        var offset = 0
        for ((location, attribute) in attributes.withIndex()) {
            when (attribute) {
                Attribute.INT1, Attribute.INT2 -> intAttribute(gl, location, attribute.ints, stride, offset)
                Attribute.FLOAT2 -> floatAttribute(gl, location, 2, stride, offset)
                Attribute.COLOR -> byteAttribute(gl, location, 4, stride, offset)
            }
            offset += attribute.ints * Int.SIZE_BYTES
        }
        buffers += Buffer(buffer, vertexArray)
        return buffers.size - 1
    }

    override fun resizeBuffer(buffer: Int, size: Int) {
        bindBuffer(gl, buffers[buffer].buffer)
        allocateBuffer(gl, size * Int.SIZE_BYTES)
    }

    override fun writeBuffer(buffer: Int, data: IntArray, from: Int, to: Int) {
        if (from >= to) return
        bindBuffer(gl, buffers[buffer].buffer)
        // JavaScript cannot see a Kotlin array, only the module's linear memory. Copying through
        // it is a plain loop inside Wasm, where one JavaScript call per number would be slow.
        withScopedMemoryAllocator { allocator ->
            val staging = allocator.allocate(minOf(to - from, STAGING_INTS) * Int.SIZE_BYTES)
            var start = from
            while (start < to) {
                val count = minOf(STAGING_INTS, to - start)
                for (i in 0 until count) {
                    Pointer(staging.address + (i * Int.SIZE_BYTES).toUInt()).storeInt(data[start + i])
                }
                writeBufferFromMemory(gl, start * Int.SIZE_BYTES, wasmMemory, staging.address.toInt(), count)
                start += count
            }
        }
    }

    override fun createTexture(mipmaps: Boolean): Int {
        textures += Texture(createTexture(gl, mipmaps), mipmaps)
        return textures.size - 1
    }

    override fun resizeTexture(texture: Int, width: Int, height: Int) {
        bindTexture(texture)
        allocateTexture(gl, width, height)
    }

    override fun writeTexture(texture: Int, x: Int, y: Int, width: Int, height: Int, pixels: IntArray, from: Int) {
        if (width <= 0 || height <= 0) return
        bindTexture(texture)
        withScopedMemoryAllocator { allocator ->
            val rowsAtOnce = (STAGING_INTS / width).coerceIn(1, height)
            val staging = allocator.allocate(rowsAtOnce * width * Int.SIZE_BYTES)
            var row = 0
            while (row < height) {
                val rows = minOf(rowsAtOnce, height - row)
                for (i in 0 until rows * width) {
                    Pointer(staging.address + (i * Int.SIZE_BYTES).toUInt()).storeInt(pixels[from + row * width + i])
                }
                writeTextureFromMemory(gl, x, y + row, width, rows, wasmMemory, staging.address.toInt())
                row += rows
            }
        }
        if (textures[texture].mipmaps) generateMipmaps(gl)
    }

    override fun writeTexture(texture: Int, image: RasterImage) {
        if (image !is WebImage) return super.writeTexture(texture, image)
        bindTexture(texture)
        writeTextureFromImage(gl, image.bitmap)
        if (textures[texture].mipmaps) generateMipmaps(gl)
    }

    override fun bindTexture(texture: Int) {
        bindTexture(gl, textures[texture].texture)
    }

    private var frameWidth = 0
    private var frameHeight = 0

    /** Where groups are drawn. It is made when the first one begins. */
    private var group: JsAny? = null
    private var groupTexture = -1
    private var groupWidth = 0
    private var groupHeight = 0
    private var framesWithoutGroup = 0

    override fun beginGroup() {
        framesWithoutGroup = 0
        if (groupTexture < 0) {
            groupTexture = createTexture()
            group = createGroup(gl, textures[groupTexture].texture)
        }
        if (groupWidth != frameWidth || groupHeight != frameHeight) resizeGroup(frameWidth, frameHeight)
        startGroup(gl, checkNotNull(group))
    }

    override fun endGroup(): Int {
        finishGroup(gl, checkNotNull(group), groupWidth, groupHeight)
        return groupTexture
    }

    private fun resizeGroup(width: Int, height: Int) {
        resizeTexture(groupTexture, width, height)
        allocateGroup(gl, checkNotNull(group), width, height)
        groupWidth = width
        groupHeight = height
    }

    override fun beginFrame(width: Int, height: Int, rgb: Int) {
        frameWidth = width
        frameHeight = height
        // The pictures of a group take more memory than the screen, so they don't stay for nothing.
        if (framesWithoutGroup++ == KEEP_GROUP_FRAMES && groupWidth > 1) resizeGroup(1, 1)
        clear(gl, width, height, (rgb shr 16 and 0xFF) / 255f, (rgb shr 8 and 0xFF) / 255f, (rgb and 0xFF) / 255f)
    }

    override fun draw(pipeline: Int, buffer: Int, instances: Int, ints: IntArray, floats: FloatArray) {
        val target = pipelines[pipeline]
        val intsPlace = target.ints
        useProgram(gl, target.program)
        setBlending(gl, target.blends)
        setInts(gl, intsPlace, ints[0], ints[1], ints[2], ints[3])
        for (from in floats.indices step 12) target.floats[from / 12]?.let { setFloats(it, floats, from) }
        bindVertexArray(gl, buffers[buffer].vertexArray)
        drawInstances(gl, instances)
    }

    private fun setFloats(location: JsAny?, floats: FloatArray, from: Int) = setFloats(
        gl, location,
        floats[from], floats[from + 1], floats[from + 2], floats[from + 3], floats[from + 4], floats[from + 5],
        floats[from + 6], floats[from + 7], floats[from + 8], floats[from + 9], floats[from + 10], floats[from + 11],
    )

    private companion object {
        const val HEADER = "#version 300 es\nprecision highp float;\nprecision highp int;\n"
        const val STAGING_INTS = 1 shl 16
        const val KEEP_GROUP_FRAMES = 300
    }
}

/**
 * Browsers on Apple devices imitate how OpenGL picks the corner for `flat` values, which is slow. Ours are the
 * same at all corners, so any will do. See https://bugs.webkit.org/show_bug.cgi?id=246335
 */
private fun useFirstVertex(gl: JsAny): Unit = js(
    """{
    const extension = gl.getExtension("WEBGL_provoking_vertex");
    if (extension) extension.provokingVertexWEBGL(extension.FIRST_VERTEX_CONVENTION_WEBGL);
}""",
)

private fun linkProgram(gl: JsAny, vertexShader: String, fragmentShader: String): JsAny = js(
    """{
    const program = gl.createProgram();
    for (const [type, source] of [[gl.VERTEX_SHADER, vertexShader], [gl.FRAGMENT_SHADER, fragmentShader]]) {
        const shader = gl.createShader(type);
        gl.shaderSource(shader, source);
        gl.compileShader(shader);
        gl.attachShader(program, shader);
    }
    gl.linkProgram(program);
    return program;
}""",
)

private fun checkProgram(gl: JsAny, program: JsAny): Unit = js(
    """{
    if (gl.getProgramParameter(program, gl.LINK_STATUS)) return;
    throw new Error(gl.getProgramInfoLog(program) + gl.getAttachedShaders(program).map(it => gl.getShaderInfoLog(it)).join(""));
}""",
)

private fun uniform(gl: JsAny, program: JsAny, name: String): JsAny? = js("gl.getUniformLocation(program, name)")
private fun createBuffer(gl: JsAny): JsAny = js("gl.createBuffer()")
private fun createVertexArray(gl: JsAny): JsAny = js("gl.createVertexArray()")
private fun writeTextureFromImage(gl: JsAny, image: JsAny): Unit =
    js("gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA8, gl.RGBA, gl.UNSIGNED_BYTE, image)")

private fun bindBuffer(gl: JsAny, buffer: JsAny): Unit = js("gl.bindBuffer(gl.ARRAY_BUFFER, buffer)")
private fun bindVertexArray(gl: JsAny, array: JsAny): Unit = js("gl.bindVertexArray(array)")
private fun useProgram(gl: JsAny, program: JsAny): Unit = js("gl.useProgram(program)")
private fun bindTexture(gl: JsAny, texture: JsAny): Unit = js("gl.bindTexture(gl.TEXTURE_2D, texture)")
private fun generateMipmaps(gl: JsAny): Unit = js("gl.generateMipmap(gl.TEXTURE_2D)")

private fun createTexture(gl: JsAny, mipmaps: Boolean): JsAny = js(
    """{
    const texture = gl.createTexture();
    gl.bindTexture(gl.TEXTURE_2D, texture);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR);
    gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, mipmaps ? gl.LINEAR_MIPMAP_LINEAR : gl.LINEAR);
    return texture;
}""",
)

private fun allocateTexture(gl: JsAny, width: Int, height: Int): Unit =
    js("gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA8, width, height, 0, gl.RGBA, gl.UNSIGNED_BYTE, null)")

private fun writeTextureFromMemory(
    gl: JsAny, x: Int, y: Int, width: Int, height: Int, memory: JsAny, address: Int,
): Unit = js(
    """{
    const pixels = new Uint8Array(memory.buffer, address, width * height * 4);
    gl.texSubImage2D(gl.TEXTURE_2D, 0, x, y, width, height, gl.RGBA, gl.UNSIGNED_BYTE, pixels);
}""",
)

private fun setBlending(gl: JsAny, on: Boolean): Unit = js("on ? gl.enable(gl.BLEND) : gl.disable(gl.BLEND)")
private fun allocateBuffer(gl: JsAny, bytes: Int): Unit = js("gl.bufferData(gl.ARRAY_BUFFER, bytes, gl.DYNAMIC_DRAW)")
private fun drawInstances(gl: JsAny, count: Int): Unit = js("gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, count)")

private fun intAttribute(gl: JsAny, location: Int, size: Int, stride: Int, offset: Int): Unit = js(
    """{
    gl.enableVertexAttribArray(location);
    gl.vertexAttribIPointer(location, size, gl.INT, stride, offset);
    gl.vertexAttribDivisor(location, 1);
}""",
)

private fun floatAttribute(gl: JsAny, location: Int, size: Int, stride: Int, offset: Int): Unit = js(
    """{
    gl.enableVertexAttribArray(location);
    gl.vertexAttribPointer(location, size, gl.FLOAT, false, stride, offset);
    gl.vertexAttribDivisor(location, 1);
}""",
)

private fun byteAttribute(gl: JsAny, location: Int, size: Int, stride: Int, offset: Int): Unit = js(
    """{
    gl.enableVertexAttribArray(location);
    gl.vertexAttribPointer(location, size, gl.UNSIGNED_BYTE, true, stride, offset);
    gl.vertexAttribDivisor(location, 1);
}""",
)

private fun writeBufferFromMemory(gl: JsAny, offset: Int, memory: JsAny, address: Int, count: Int): Unit =
    js("gl.bufferSubData(gl.ARRAY_BUFFER, offset, new Int32Array(memory.buffer, address, count))")

/** One frame with smooth edges to draw in, and one with the texture that gets the result. */
private fun createGroup(gl: JsAny, texture: JsAny): JsAny = js(
    """{
    const group = { smooth: gl.createFramebuffer(), pixels: gl.createRenderbuffer(), plain: gl.createFramebuffer() };
    gl.bindFramebuffer(gl.FRAMEBUFFER, group.smooth);
    gl.bindRenderbuffer(gl.RENDERBUFFER, group.pixels);
    gl.framebufferRenderbuffer(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.RENDERBUFFER, group.pixels);
    gl.bindFramebuffer(gl.FRAMEBUFFER, group.plain);
    gl.framebufferTexture2D(gl.FRAMEBUFFER, gl.COLOR_ATTACHMENT0, gl.TEXTURE_2D, texture, 0);
    gl.bindFramebuffer(gl.FRAMEBUFFER, null);
    return group;
}""",
)

private fun allocateGroup(gl: JsAny, group: JsAny, width: Int, height: Int): Unit = js(
    """{
    gl.bindRenderbuffer(gl.RENDERBUFFER, group.pixels);
    gl.renderbufferStorageMultisample(gl.RENDERBUFFER, gl.getParameter(gl.SAMPLES), gl.RGBA8, width, height);
}""",
)

private fun startGroup(gl: JsAny, group: JsAny): Unit = js(
    """{
    gl.bindFramebuffer(gl.FRAMEBUFFER, group.smooth);
    gl.clearColor(0, 0, 0, 0);
    gl.clear(gl.COLOR_BUFFER_BIT);
}""",
)

private fun finishGroup(gl: JsAny, group: JsAny, width: Int, height: Int): Unit = js(
    """{
    gl.bindFramebuffer(gl.READ_FRAMEBUFFER, group.smooth);
    gl.bindFramebuffer(gl.DRAW_FRAMEBUFFER, group.plain);
    gl.blitFramebuffer(0, 0, width, height, 0, 0, width, height, gl.COLOR_BUFFER_BIT, gl.NEAREST);
    gl.invalidateFramebuffer(gl.READ_FRAMEBUFFER, [gl.COLOR_ATTACHMENT0]);
    gl.bindFramebuffer(gl.FRAMEBUFFER, null);
}""",
)

private fun clear(gl: JsAny, width: Int, height: Int, red: Float, green: Float, blue: Float): Unit = js(
    """{
    gl.viewport(0, 0, width, height);
    gl.clearColor(red, green, blue, 1);
    gl.clear(gl.COLOR_BUFFER_BIT);
    gl.blendFunc(gl.ONE, gl.ONE_MINUS_SRC_ALPHA);
}""",
)

private fun setInts(gl: JsAny, location: JsAny?, a: Int, b: Int, c: Int, d: Int): Unit =
    js("gl.uniform4i(location, a, b, c, d)")

private fun setFloats(
    gl: JsAny, location: JsAny?,
    a: Float, b: Float, c: Float, d: Float, e: Float, f: Float,
    g: Float, h: Float, i: Float, j: Float, k: Float, l: Float,
): Unit = js("gl.uniform4fv(location, [a, b, c, d, e, f, g, h, i, j, k, l])")
