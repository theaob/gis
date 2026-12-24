package aob.gis.benchmarks

import earth.worldwind.util.kgl.*

/** Does for WorldWind Kotlin what NullDevice does for our map: accepts every OpenGL call and does nothing. */
internal class NullKgl : Kgl {
    private var last = 0

    /** Drawing commands so far. */
    var draws = 0L

    override val hasMaliOOMBug = false
    override val supportsMultisampleFBO = true
    override val supportsSizedTextureFormats = true

    override fun createShader(type: Int): KglShader = KglShader(++last)
    override fun shaderSource(shader: KglShader, source: String) = Unit
    override fun compileShader(shader: KglShader) = Unit
    override fun deleteShader(shader: KglShader) = Unit
    override fun getShaderParameteri(shader: KglShader, pname: Int): Int = 1
    override fun getProgramInfoLog(program: KglProgram): String = ""
    override fun getShaderInfoLog(shader: KglShader): String = ""
    override fun createProgram(): KglProgram = KglProgram(++last)
    override fun attachShader(program: KglProgram, shader: KglShader) = Unit
    override fun linkProgram(program: KglProgram) = Unit
    override fun useProgram(program: KglProgram) = Unit
    override fun deleteProgram(program: KglProgram) = Unit
    override fun getProgramParameteri(program: KglProgram, pname: Int): Int = 1
    override fun getUniformLocation(program: KglProgram, name: String): KglUniformLocation = KglUniformLocation(++last)
    override fun bindAttribLocation(program: KglProgram, index: Int, name: String) = Unit
    override fun enable(cap: Int) = Unit
    override fun disable(cap: Int) = Unit
    override fun enableVertexAttribArray(location: Int) = Unit
    override fun disableVertexAttribArray(location: Int) = Unit
    override fun getParameteri(pname: Int): Int = 16
    override fun getParameterf(pname: Int): Float = 1f
    override fun getParameteriv(pname: Int): IntArray = IntArray(16)
    override fun getParameterfv(pname: Int): FloatArray = FloatArray(16)
    override fun createBuffer(): KglBuffer = KglBuffer(++last)
    override fun bindBuffer(target: Int, buffer: KglBuffer) = Unit
    override fun bufferData(target: Int, size: Int, sourceData: ShortArray?, usage: Int, offset: Int) = Unit
    override fun bufferData(target: Int, size: Int, sourceData: IntArray?, usage: Int, offset: Int) = Unit
    override fun bufferData(target: Int, size: Int, sourceData: FloatArray?, usage: Int, offset: Int) = Unit
    override fun bufferData(target: Int, size: Int, sourceData: ByteArray?, usage: Int, offset: Int) = Unit
    override fun bufferData(target: Int, size: Int, usage: Int) = Unit
    override fun bufferSubData(target: Int, offset: Int, size: Int, sourceData: ShortArray) = Unit
    override fun bufferSubData(target: Int, offset: Int, size: Int, sourceData: IntArray) = Unit
    override fun bufferSubData(target: Int, offset: Int, size: Int, sourceData: FloatArray) = Unit
    override fun bufferSubData(target: Int, offset: Int, size: Int, sourceData: ByteArray) = Unit
    override fun mapAndCopyBufferRange(
        target: Int, offset: Int, length: Int, source: ByteArray, srcOffset: Int, access: Int,
    ) = Unit
    override fun deleteBuffer(buffer: KglBuffer) = Unit
    override fun vertexAttribPointer(
        location: Int, size: Int, type: Int, normalized: Boolean, stride: Int, offset: Int,
    ) = Unit
    override fun uniform1f(location: KglUniformLocation, f: Float) = Unit
    override fun uniform1fv(location: KglUniformLocation, count: Int, value: FloatArray, offset: Int) = Unit
    override fun uniform1i(location: KglUniformLocation, i: Int) = Unit
    override fun uniform2f(location: KglUniformLocation, x: Float, y: Float) = Unit
    override fun uniform2fv(location: KglUniformLocation, count: Int, value: FloatArray, offset: Int) = Unit
    override fun uniform2i(location: KglUniformLocation, x: Int, y: Int) = Unit
    override fun uniform3f(location: KglUniformLocation, x: Float, y: Float, z: Float) = Unit
    override fun uniform3fv(location: KglUniformLocation, count: Int, value: FloatArray, offset: Int) = Unit
    override fun uniform3i(location: KglUniformLocation, x: Int, y: Int, z: Int) = Unit
    override fun uniform4f(location: KglUniformLocation, x: Float, y: Float, z: Float, w: Float) = Unit
    override fun uniform4fv(location: KglUniformLocation, count: Int, value: FloatArray, offset: Int) = Unit
    override fun uniform4i(location: KglUniformLocation, x: Int, y: Int, z: Int, w: Int) = Unit
    override fun uniformMatrix3fv(
        location: KglUniformLocation, count: Int, transpose: Boolean, value: FloatArray, offset: Int,
    ) = Unit
    override fun uniformMatrix4fv(
        location: KglUniformLocation, count: Int, transpose: Boolean, value: FloatArray, offset: Int,
    ) = Unit
    override fun cullFace(mode: Int) = Unit
    override fun frontFace(mode: Int) = Unit
    override fun polygonOffset(factor: Float, units: Float) = Unit
    override fun depthFunc(func: Int) = Unit
    override fun depthMask(mask: Boolean) = Unit
    override fun stencilFunc(func: Int, ref: Int, mask: Int) = Unit
    override fun stencilOp(fail: Int, zFail: Int, zPass: Int) = Unit
    override fun stencilMask(mask: Int) = Unit
    override fun clearStencil(s: Int) = Unit
    override fun blendFunc(sFactor: Int, dFactor: Int) = Unit
    override fun viewport(x: Int, y: Int, width: Int, height: Int) = Unit
    override fun scissor(x: Int, y: Int, width: Int, height: Int) = Unit
    override fun clearColor(r: Float, g: Float, b: Float, a: Float) = Unit
    override fun clear(mask: Int) = Unit
    override fun createTexture(): KglTexture = KglTexture(++last)
    override fun deleteTexture(texture: KglTexture) = Unit
    override fun texImage2D(
        target: Int, level: Int, internalFormat: Int, width: Int, height: Int, border: Int, format: Int, type: Int, buffer: ByteArray?,
    ) = Unit
    override fun texImage2D(
        target: Int, level: Int, internalFormat: Int, width: Int, height: Int, border: Int, format: Int, type: Int, buffer: FloatArray?,
    ) = Unit
    override fun texSubImage2D(
        target: Int, level: Int, xoffset: Int, yoffset: Int, width: Int, height: Int, format: Int, type: Int, buffer: ByteArray?,
    ) = Unit
    override fun texSubImage2D(
        target: Int, level: Int, xoffset: Int, yoffset: Int, width: Int, height: Int, format: Int, type: Int, offset: Int,
    ) = Unit
    override fun activeTexture(texture: Int) = Unit
    override fun bindTexture(target: Int, texture: KglTexture) = Unit
    override fun generateMipmap(target: Int) = Unit
    override fun texParameteri(target: Int, pname: Int, value: Int) = Unit
    override fun drawArrays(mode: Int, first: Int, count: Int) { draws++ }
    override fun drawElements(mode: Int, count: Int, type: Int, offset: Int) { draws++ }
    override fun getError(): Int = 0
    override fun finish() = Unit
    override fun bindFramebuffer(target: Int, framebuffer: KglFramebuffer) = Unit
    override fun createFramebuffer(): KglFramebuffer = KglFramebuffer(++last)
    override fun deleteFramebuffer(framebuffer: KglFramebuffer) = Unit
    override fun checkFramebufferStatus(target: Int): Int = GL_FRAMEBUFFER_COMPLETE
    override fun framebufferTexture2D(
        target: Int, attachment: Int, textarget: Int, texture: KglTexture, level: Int,
    ) = Unit
    override fun texImage3D(
        target: Int, level: Int, internalFormat: Int, width: Int, height: Int, depth: Int, border: Int, format: Int, type: Int, buffer: ByteArray?,
    ) = Unit
    override fun texImage3D(
        target: Int, level: Int, internalFormat: Int, width: Int, height: Int, depth: Int, border: Int, format: Int, type: Int, buffer: FloatArray?,
    ) = Unit
    override fun texSubImage3D(
        target: Int, level: Int, xoffset: Int, yoffset: Int, zoffset: Int, width: Int, height: Int, depth: Int, format: Int, type: Int, buffer: ByteArray?,
    ) = Unit
    override fun framebufferTextureLayer(
        target: Int, attachment: Int, texture: KglTexture, level: Int, layer: Int,
    ) = Unit
    override fun createRenderbuffer(): KglRenderbuffer = KglRenderbuffer(++last)
    override fun deleteRenderbuffer(renderbuffer: KglRenderbuffer) = Unit
    override fun bindRenderbuffer(target: Int, renderbuffer: KglRenderbuffer) = Unit
    override fun renderbufferStorageMultisample(
        target: Int, samples: Int, internalFormat: Int, width: Int, height: Int,
    ) = Unit
    override fun framebufferRenderbuffer(
        target: Int, attachment: Int, renderbufferTarget: Int, renderbuffer: KglRenderbuffer,
    ) = Unit
    override fun blitFramebuffer(
        srcX0: Int, srcY0: Int, srcX1: Int, srcY1: Int, dstX0: Int, dstY0: Int, dstX1: Int, dstY1: Int, mask: Int, filter: Int,
    ) = Unit
    override fun readPixels(x: Int, y: Int, width: Int, height: Int, format: Int, type: Int, buffer: ByteArray) = Unit
    override fun readPixelsToBuffer(x: Int, y: Int, width: Int, height: Int, format: Int, type: Int, offset: Int) = Unit
    override fun getBufferSubData(target: Int, srcOffset: Int, dst: ByteArray) = Unit
    override fun fenceSync(): KglSync = KglSync(0L)
    override fun isSyncSignalled(sync: KglSync): Boolean = true
    override fun deleteSync(sync: KglSync) = Unit
    override fun colorMask(r: Boolean, g: Boolean, b: Boolean, a: Boolean) = Unit
    override fun lineWidth(width: Float) = Unit
    override fun pixelStorei(pname: Int, param: Int) = Unit
    override fun drawBuffers(bufs: IntArray) = Unit
    override fun readBuffer(src: Int) = Unit
}
