package aob.gis.map

/** One value that the graphics card reads for every instance. */
public enum class Attribute(public val ints: Int) {
    /** Two whole numbers, `ivec2` in a shader. */
    INT2(2),

    /** One whole number, `int` in a shader. */
    INT1(1),

    /** Two floats, `vec2` in a shader. */
    FLOAT2(2),

    /** Four bytes from 0 to 255 that become 0 to 1, `vec4` in a shader. */
    COLOR(1),
}

/**
 * The few drawing commands the map needs. OpenGL 3.3 and WebGL 2 both offer them, so the renderer
 * and its shaders are shared, and a platform only adds this small class.
 *
 * Everything is drawn as instances of a four-corner strip. Attributes take shader locations in
 * the order given, from 0. Uniforms are named `ints` (`ivec4`) and `floats` (`vec4` array), and a
 * shader may read one texture, a `sampler2D` on unit 0.
 */
public interface GraphicsDevice {
    /**
     * Compiles a shader pair and returns its number. The device adds the `#version` line and the
     * precision statements.
     *
     * @param blends true to mix the colours with what is already drawn, by their alpha. The shader
     *   must multiply its colours by alpha itself.
     */
    public fun createPipeline(
        vertexShader: String,
        fragmentShader: String,
        attributes: List<Attribute>,
        blends: Boolean = false,
    ): Int

    /** Creates an empty buffer of instances for [pipeline] and returns its number. */
    public fun createBuffer(pipeline: Int): Int

    /** Gives the buffer room for [size] ints. The old content is lost. */
    public fun resizeBuffer(buffer: Int, size: Int)

    /** Copies ints `from until to` of [data] to the same place in the buffer. */
    public fun writeBuffer(buffer: Int, data: IntArray, from: Int, to: Int)

    /** Creates an empty texture and returns its number. */
    public fun createTexture(): Int

    /** Replaces the texture with a picture, whose size may differ from the last one. */
    public fun writeTexture(texture: Int, image: RasterImage)

    /** Selects the texture for the next [draw] calls. */
    public fun bindTexture(texture: Int)

    /** Starts a frame of this many pixels, filled with one colour. */
    public fun beginFrame(width: Int, height: Int, rgb: Int)

    /** Draws the first [instances] of a buffer with these uniform values. */
    public fun draw(pipeline: Int, buffer: Int, instances: Int, ints: IntArray, floats: FloatArray)
}
