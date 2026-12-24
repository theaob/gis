package aob.gis.prototype

import aob.gis.map.Attribute
import aob.gis.map.GraphicsDevice
import org.lwjgl.opengl.GL33C.*
import org.lwjgl.system.MemoryUtil

/** Draws with OpenGL 3.3 through LWJGL. Every call needs a current OpenGL context. */
class OpenGlDevice : GraphicsDevice {
    private class Pipeline(
        val program: Int,
        val attributes: List<Attribute>,
        val blends: Boolean,
        val ints: Int,
        val floats: Int,
    )
    private class Texture(val texture: Int, val mipmaps: Boolean)
    private class Buffer(val buffer: Int, val vertexArray: Int)

    private val pipelines = ArrayList<Pipeline>()
    private val buffers = ArrayList<Buffer>()
    private val textures = ArrayList<Texture>()

    override fun createPipeline(
        vertexShader: String,
        fragmentShader: String,
        attributes: List<Attribute>,
        blends: Boolean,
    ): Int {
        val program = glCreateProgram()
        for ((type, source) in listOf(GL_VERTEX_SHADER to vertexShader, GL_FRAGMENT_SHADER to fragmentShader)) {
            val shader = glCreateShader(type)
            glShaderSource(shader, "#version 330 core\n$source")
            glCompileShader(shader)
            check(glGetShaderi(shader, GL_COMPILE_STATUS) == GL_TRUE) { glGetShaderInfoLog(shader) }
            glAttachShader(program, shader)
        }
        glLinkProgram(program)
        check(glGetProgrami(program, GL_LINK_STATUS) == GL_TRUE) { glGetProgramInfoLog(program) }
        val ints = glGetUniformLocation(program, "ints")
        pipelines += Pipeline(program, attributes, blends, ints, glGetUniformLocation(program, "floats"))
        return pipelines.size - 1
    }

    override fun createBuffer(pipeline: Int): Int {
        val attributes = pipelines[pipeline].attributes
        val buffer = Buffer(glGenBuffers(), glGenVertexArrays())
        glBindVertexArray(buffer.vertexArray)
        glBindBuffer(GL_ARRAY_BUFFER, buffer.buffer)
        val stride = attributes.sumOf { it.ints } * Int.SIZE_BYTES
        var offset = 0L
        for ((location, attribute) in attributes.withIndex()) {
            glEnableVertexAttribArray(location)
            when (attribute) {
                Attribute.INT1, Attribute.INT2 ->
                    glVertexAttribIPointer(location, attribute.ints, GL_INT, stride, offset)
                Attribute.FLOAT2 -> glVertexAttribPointer(location, 2, GL_FLOAT, false, stride, offset)
                Attribute.COLOR -> glVertexAttribPointer(location, 4, GL_UNSIGNED_BYTE, true, stride, offset)
            }
            glVertexAttribDivisor(location, 1)
            offset += attribute.ints * Int.SIZE_BYTES
        }
        buffers += buffer
        return buffers.size - 1
    }

    override fun resizeBuffer(buffer: Int, size: Int) {
        glBindBuffer(GL_ARRAY_BUFFER, buffers[buffer].buffer)
        glBufferData(GL_ARRAY_BUFFER, size.toLong() * Int.SIZE_BYTES, GL_DYNAMIC_DRAW)
    }

    override fun writeBuffer(buffer: Int, data: IntArray, from: Int, to: Int) {
        if (from >= to) return
        glBindBuffer(GL_ARRAY_BUFFER, buffers[buffer].buffer)
        val staging = MemoryUtil.memAllocInt(to - from)
        try {
            staging.put(data, from, to - from).flip()
            glBufferSubData(GL_ARRAY_BUFFER, from.toLong() * Int.SIZE_BYTES, staging)
        } finally {
            MemoryUtil.memFree(staging)
        }
    }

    override fun createTexture(mipmaps: Boolean): Int {
        val texture = glGenTextures()
        glBindTexture(GL_TEXTURE_2D, texture)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, if (mipmaps) GL_LINEAR_MIPMAP_LINEAR else GL_LINEAR)
        textures += Texture(texture, mipmaps)
        return textures.size - 1
    }

    override fun resizeTexture(texture: Int, width: Int, height: Int) {
        bindTexture(texture)
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, 0L)
    }

    override fun writeTexture(texture: Int, x: Int, y: Int, width: Int, height: Int, pixels: IntArray, from: Int) {
        if (width <= 0 || height <= 0) return
        bindTexture(texture)
        val staging = MemoryUtil.memAllocInt(width * height)
        try {
            staging.put(pixels, from, width * height).flip()
            glTexSubImage2D(GL_TEXTURE_2D, 0, x, y, width, height, GL_RGBA, GL_UNSIGNED_BYTE, staging)
        } finally {
            MemoryUtil.memFree(staging)
        }
        if (textures[texture].mipmaps) glGenerateMipmap(GL_TEXTURE_2D)
    }

    override fun bindTexture(texture: Int) = glBindTexture(GL_TEXTURE_2D, textures[texture].texture)

    private var frameWidth = 0
    private var frameHeight = 0

    /** Where groups are drawn: a frame with smooth edges, and one with the texture that gets the result. */
    private class Group(val smooth: Int, val pixels: Int, val plain: Int, val texture: Int) {
        var width = 0
        var height = 0
    }

    /** It is made when the first group begins. */
    private var group: Group? = null
    private var framesWithoutGroup = 0

    /** What the window draws in, which is not 0 on every system. */
    private var screen = 0

    override fun beginGroup() {
        framesWithoutGroup = 0
        screen = glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING)
        val group = group ?: createGroup().also { group = it }
        if (group.width != frameWidth || group.height != frameHeight) resize(group, frameWidth, frameHeight)
        glBindFramebuffer(GL_FRAMEBUFFER, group.smooth)
        glClearColor(0f, 0f, 0f, 0f)
        glClear(GL_COLOR_BUFFER_BIT)
    }

    override fun endGroup(): Int {
        val group = checkNotNull(group)
        glBindFramebuffer(GL_READ_FRAMEBUFFER, group.smooth)
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, group.plain)
        glBlitFramebuffer(
            0, 0, group.width, group.height, 0, 0, group.width, group.height, GL_COLOR_BUFFER_BIT, GL_NEAREST,
        )
        glBindFramebuffer(GL_FRAMEBUFFER, screen)
        return group.texture
    }

    private fun createGroup(): Group {
        val group = Group(glGenFramebuffers(), glGenRenderbuffers(), glGenFramebuffers(), createTexture())
        glBindFramebuffer(GL_FRAMEBUFFER, group.smooth)
        glBindRenderbuffer(GL_RENDERBUFFER, group.pixels)
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_RENDERBUFFER, group.pixels)
        glBindFramebuffer(GL_FRAMEBUFFER, group.plain)
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, textures[group.texture].texture, 0)
        glBindFramebuffer(GL_FRAMEBUFFER, screen)
        return group
    }

    private fun resize(group: Group, width: Int, height: Int) {
        resizeTexture(group.texture, width, height)
        glBindRenderbuffer(GL_RENDERBUFFER, group.pixels)
        glRenderbufferStorageMultisample(GL_RENDERBUFFER, glGetInteger(GL_SAMPLES), GL_RGBA8, width, height)
        group.width = width
        group.height = height
    }

    override fun beginFrame(width: Int, height: Int, rgb: Int) {
        frameWidth = width
        frameHeight = height
        // The pictures of a group take more memory than the screen, so they don't stay for nothing.
        if (framesWithoutGroup++ == KEEP_GROUP_FRAMES) group?.let { resize(it, 1, 1) }
        glViewport(0, 0, width, height)
        glClearColor((rgb shr 16 and 0xFF) / 255f, (rgb shr 8 and 0xFF) / 255f, (rgb and 0xFF) / 255f, 1f)
        glClear(GL_COLOR_BUFFER_BIT)
        glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA)
    }

    override fun draw(pipeline: Int, buffer: Int, instances: Int, ints: IntArray, floats: FloatArray) {
        val target = pipelines[pipeline]
        glUseProgram(target.program)
        if (target.blends) glEnable(GL_BLEND) else glDisable(GL_BLEND)
        glUniform4iv(target.ints, ints)
        glUniform4fv(target.floats, floats)
        glBindVertexArray(buffers[buffer].vertexArray)
        glDrawArraysInstanced(GL_TRIANGLE_STRIP, 0, 4, instances)
    }

    private companion object {
        const val KEEP_GROUP_FRAMES = 300
    }
}
