package aob.gis.map

import kotlin.math.floor

/** Draws a [MapScene] on a graphics card. Create it, and call it, with the device ready to use. */
public class MapRenderer(
    private val device: GraphicsDevice,
    private val scene: MapScene,
    private val backgroundRgb: Int,
) {
    private val linePipeline = device.createPipeline(LINE_VERTEX, LINE_FRAGMENT, listOf(Attribute.INT2, Attribute.INT2))
    private val itemPipeline = device.createPipeline(
        ITEM_VERTEX,
        ITEM_FRAGMENT,
        listOf(Attribute.INT2, Attribute.FLOAT2, Attribute.INT1, Attribute.COLOR),
    )
    private val lineBuffers = IntArray(scene.lines.size) { device.createBuffer(linePipeline) }
    private val lineVersions = IntArray(scene.lines.size)
    private val itemBuffer = device.createBuffer(itemPipeline)

    private val ints = IntArray(4)
    private val floats = FloatArray(UNIFORM_FLOATS)

    init {
        device.resizeBuffer(itemBuffer, scene.items.records.size)
        // A new buffer needs every item, whatever an earlier renderer has already seen.
        device.writeBuffer(itemBuffer, scene.items.records, 0, scene.items.records.size)
    }

    /**
     * Draws one frame.
     *
     * @param nowMillis the current time, on the clock used for [MovingItems.update].
     * @param itemSizePixels length of an item on screen.
     */
    public fun draw(nowMillis: Int, itemSizePixels: Float) {
        uploadChanges()

        val view = scene.view
        val grid = scene.grid
        val centerX = grid.toUnitsX(view.centerX)
        val centerY = grid.toUnitsY(view.centerY)
        // The whole part is subtracted exactly, and the rest is small enough for a float.
        ints[0] = floor(centerX).toLong().toInt()
        ints[1] = floor(centerY).toLong().toInt()
        ints[2] = nowMillis
        floats[0] = (centerX - floor(centerX)).toFloat()
        floats[1] = (centerY - floor(centerY)).toFloat()
        floats[2] = (1.0 / (view.metresPerPixel * grid.unitsPerMetre)).toFloat()
        floats[4] = 2f / view.width
        floats[5] = 2f / view.height

        device.beginFrame(view.width, view.height, backgroundRgb)
        for (i in scene.lines.indices) {
            val layer = scene.lines[i]
            floats[3] = layer.widthPixels
            floats[8] = (layer.rgb shr 16 and 0xFF) / 255f
            floats[9] = (layer.rgb shr 8 and 0xFF) / 255f
            floats[10] = (layer.rgb and 0xFF) / 255f
            floats[11] = 1f
            device.draw(linePipeline, lineBuffers[i], layer.segmentCount, ints, floats)
        }
        floats[3] = itemSizePixels
        floats[6] = MovingItems.MAX_PREDICTION_SECONDS
        device.draw(itemPipeline, itemBuffer, scene.items.capacity, ints, floats)
    }

    private fun uploadChanges() {
        for (i in scene.lines.indices) {
            val layer = scene.lines[i]
            if (lineVersions[i] == layer.version) continue
            device.resizeBuffer(lineBuffers[i], layer.segmentCount * 4)
            device.writeBuffer(lineBuffers[i], layer.segments, 0, layer.segmentCount * 4)
            lineVersions[i] = layer.version
        }
        val items = scene.items
        if (items.changedFrom < items.changedTo) {
            device.writeBuffer(
                itemBuffer,
                items.records,
                items.changedFrom * MovingItems.RECORD_SIZE,
                items.changedTo * MovingItems.RECORD_SIZE,
            )
            items.clearChanges()
        }
    }

    private companion object {
        /**
         * Uniform layout, shared by both shaders:
         * `ints` = centre of the screen in grid units, time in milliseconds, unused.
         * `floats[0]` = fraction of the centre, pixels per grid unit, size in pixels.
         * `floats[1]` = pixels to screen coordinates, longest prediction in seconds, unused.
         * `floats[2]` = colour.
         */
        const val UNIFORM_FLOATS = 12

        const val UNIFORMS = """
uniform ivec4 ints;
uniform vec4 floats[3];
"""

        const val LINE_VERTEX = """
layout(location = 0) in ivec2 start;
layout(location = 1) in ivec2 end;
$UNIFORMS
void main() {
    vec2 a = (vec2(start - ints.xy) - floats[0].xy) * floats[0].z;
    vec2 along = vec2(end - start) * floats[0].z;
    float size = length(along);
    vec2 direction = size > 0.0 ? along / size : vec2(1.0, 0.0);
    vec2 corner = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1) - 0.5);
    vec2 pixels = a + along * corner.x + vec2(-direction.y, direction.x) * corner.y * floats[0].w;
    gl_Position = vec4(pixels * floats[1].xy, 0.0, 1.0);
}
"""

        const val LINE_FRAGMENT = """
$UNIFORMS
out vec4 color;
void main() { color = floats[2]; }
"""

        const val ITEM_VERTEX = """
layout(location = 0) in ivec2 position;
layout(location = 1) in vec2 velocity;
layout(location = 2) in int time;
layout(location = 3) in vec4 itemColor;
$UNIFORMS
flat out vec4 vertexColor;
// An arrowhead that points up: left, tip, notch, right.
const vec2 SHAPE[4] = vec2[4](vec2(-0.4, -0.5), vec2(0.0, 0.5), vec2(0.0, -0.25), vec2(0.4, -0.5));
void main() {
    vertexColor = itemColor;
    if (itemColor.a == 0.0) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }
    float seconds = clamp(float(ints.z - time) * 0.001, 0.0, floats[1].z);
    vec2 pixels = (vec2(position - ints.xy) - floats[0].xy + velocity * seconds) * floats[0].z;
    float speed = length(velocity);
    vec2 up = speed > 0.0 ? velocity / speed : vec2(0.0, 1.0);
    vec2 corner = SHAPE[gl_VertexID] * floats[0].w;
    pixels += up * corner.y + vec2(up.y, -up.x) * corner.x;
    gl_Position = vec4(pixels * floats[1].xy, 0.0, 1.0);
}
"""

        const val ITEM_FRAGMENT = """
flat in vec4 vertexColor;
out vec4 color;
void main() { color = vertexColor; }
"""
    }
}
