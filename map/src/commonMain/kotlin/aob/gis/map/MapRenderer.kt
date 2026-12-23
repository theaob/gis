package aob.gis.map

import kotlin.math.floor

/** Draws a [MapScene] on a graphics card. Create it, and call it, with the device ready to use. */
public class MapRenderer(
    private val device: GraphicsDevice,
    private val scene: MapScene,
    private val backgroundRgb: Int,
) {
    private val rasterPipeline = device.createPipeline(
        RASTER_VERTEX,
        RASTER_FRAGMENT,
        listOf(
            Attribute.INT2, Attribute.INT2, Attribute.INT2, Attribute.INT2, Attribute.FLOAT2, Attribute.FLOAT2,
        ),
        blends = true,
    )
    private val linePipeline = device.createPipeline(LINE_VERTEX, LINE_FRAGMENT, listOf(Attribute.INT2, Attribute.INT2))
    private val clusterPipeline = device.createPipeline(
        CLUSTER_VERTEX,
        CLUSTER_FRAGMENT,
        listOf(
            Attribute.INT2, Attribute.FLOAT2, Attribute.INT1, Attribute.COLOR,
            Attribute.FLOAT2, Attribute.FLOAT2, Attribute.FLOAT2,
        ),
        blends = true,
    )
    private val itemPipeline = device.createPipeline(
        ITEM_VERTEX,
        ITEM_FRAGMENT,
        listOf(Attribute.INT2, Attribute.FLOAT2, Attribute.INT1, Attribute.COLOR, Attribute.INT1),
        blends = true,
    )
    private val quadPipeline = device.createPipeline(
        QUAD_VERTEX,
        ITEM_FRAGMENT,
        listOf(Attribute.FLOAT2, Attribute.FLOAT2, Attribute.FLOAT2, Attribute.INT1, Attribute.COLOR),
        blends = true,
    )
    private val lineBuffers = IntArray(scene.lines.size) { device.createBuffer(linePipeline) }
    private val lineVersions = IntArray(scene.lines.size)
    private val itemBuffer = device.createBuffer(itemPipeline)
    private val quadBuffer = device.createBuffer(quadPipeline)
    private var quadBufferSize = 0
    private val iconTexture = device.createTexture(mipmaps = true)
    private var iconTextureHeight = 0

    private var itemBufferSize = scene.items.records.size

    // Used only with clustering. The items that are not in a group have a small buffer of their own.
    private val singleBuffer = device.createBuffer(itemPipeline)
    private val highlightBuffer = device.createBuffer(itemPipeline)
    private val clusterBuffer = device.createBuffer(clusterPipeline)
    private val markers = ClusterMarkers()
    private var uploadedClustering: ItemClustering? = null
    private var clusteringVersion = 0

    private val ints = IntArray(4)
    private val floats = FloatArray(UNIFORM_FLOATS)

    init {
        device.resizeBuffer(itemBuffer, itemBufferSize)
        // Textures and buffers of an earlier renderer are gone.
        scene.rasters.forEach(RasterLayer::reload)
        scene.tileSlots.freeTextures.clear()
        scene.tileSlots.freeBuffers.clear()
        // A new buffer needs every item, whatever an earlier renderer has already seen.
        device.writeBuffer(itemBuffer, scene.items.records, 0, scene.items.records.size)
    }

    /**
     * Draws one frame.
     *
     * @param nowMillis the current time, on the clock used for [MovingItems.update].
     * @param itemSizePixels length of an arrow on screen, for items without an icon.
     * @param iconScale size of the icons, where 1 is the size of their pictures.
     */
    public fun draw(nowMillis: Int, itemSizePixels: Float, iconScale: Float = 1f) {
        val clustering = scene.refreshClustering(nowMillis)
        // Labels may add letters to the icons, so they come before the upload.
        scene.labels?.build(scene, nowMillis, itemSizePixels, iconScale)
        uploadLines()
        if (clustering == null) uploadItems() else uploadClustering(clustering)
        val highlights = scene.highlights
        if (highlights != null) {
            highlights.build(clustering)
            replaceBuffer(highlightBuffer, highlights.records, highlights.drawnCount * MovingItems.RECORD_SIZE)
        }
        uploadIcons()
        uploadLabels()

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
        for (layer in scene.rasters) drawRaster(layer, nowMillis)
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
        floats[7] = iconScale
        device.bindTexture(iconTexture)
        if (clustering == null) {
            device.draw(itemPipeline, itemBuffer, scene.items.capacity, ints, floats)
        } else {
            device.draw(itemPipeline, singleBuffer, clustering.singleCount, ints, floats)
            device.draw(clusterPipeline, clusterBuffer, markers.count, ints, floats)
        }
        val quads = scene.labels?.quadCount ?: 0
        if (quads > 0) device.draw(quadPipeline, quadBuffer, quads, ints, floats)
        if (highlights != null && highlights.drawnCount > 0) {
            floats[7] = highlights.scale(iconScale)
            device.draw(itemPipeline, highlightBuffer, highlights.drawnCount, ints, floats)
        }
    }

    private fun drawRaster(layer: RasterLayer, nowMillis: Int) {
        layer.update(scene.view, nowMillis)
        val screenWidth = scene.view.width * scene.view.metresPerPixel * scene.grid.unitsPerMetre
        for (i in layer.shapes.indices) {
            val shape = layer.shapes[i]
            val picture = layer.pictures[i]
            upload(layer, shape)
            upload(picture)
            floats[3] = 0f
            floats[6] = layer.opacity
            // A coarser picture covers more than this shape, so only a part of it is used.
            val levels = shape.zoom - picture.zoom
            val part = 1f / (1 shl levels)
            floats[8] = (shape.column - (picture.column shl levels)) * part
            floats[9] = (shape.row - (picture.row shl levels)) * part
            floats[10] = part
            device.bindTexture(picture.texture)
            device.draw(rasterPipeline, shape.buffer, shape.cellCount, ints, floats)
            // On a screen as wide as the world, a cell at one edge also shows at the other edge.
            if (scene.view.projection.wrapsAround && screenWidth + shape.cellWidth > WorldGrid.RANGE) {
                floats[3] = -WorldGrid.RANGE.toFloat()
                device.draw(rasterPipeline, shape.buffer, shape.cellCount, ints, floats)
            }
        }
    }

    private fun upload(layer: RasterLayer, shape: RasterTile) {
        if (shape.buffer >= 0 && shape.bufferVersion == shape.geometryVersion) return
        shape.buildCells(layer.source.grid, scene.view.projection, scene.grid)
        if (shape.buffer < 0) {
            shape.buffer = scene.tileSlots.freeBuffers.removeLastOrNull() ?: device.createBuffer(rasterPipeline)
        }
        val size = shape.cellCount * RasterTile.CELL_SIZE
        device.resizeBuffer(shape.buffer, size)
        device.writeBuffer(shape.buffer, shape.cells, 0, size)
        shape.bufferVersion = shape.geometryVersion
    }

    private fun upload(picture: RasterTile) {
        val image = picture.image ?: return
        if (picture.texture < 0) {
            picture.texture = scene.tileSlots.freeTextures.removeLastOrNull() ?: device.createTexture()
        }
        device.writeTexture(picture.texture, image)
        image.close()
        picture.image = null
    }

    private fun uploadLines() {
        for (i in scene.lines.indices) {
            val layer = scene.lines[i]
            if (lineVersions[i] == layer.version) continue
            device.resizeBuffer(lineBuffers[i], layer.segmentCount * 4)
            device.writeBuffer(lineBuffers[i], layer.segments, 0, layer.segmentCount * 4)
            lineVersions[i] = layer.version
        }
    }

    /** While clustering is on this is not called, and the changes wait until it is off again. */
    private fun uploadItems() {
        val items = scene.items
        if (itemBufferSize != items.records.size) {
            // After a resize, all items count as changed.
            itemBufferSize = items.records.size
            device.resizeBuffer(itemBuffer, itemBufferSize)
        }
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

    private fun uploadLabels() {
        val labels = scene.labels ?: return
        if (quadBufferSize < labels.quads.size) {
            quadBufferSize = labels.quads.size
            device.resizeBuffer(quadBuffer, quadBufferSize)
        }
        device.writeBuffer(quadBuffer, labels.quads, 0, labels.quadCount * ItemLabels.QUAD_SIZE)
    }

    private fun uploadIcons() {
        val icons = scene.icons
        if (iconTextureHeight != icons.height) {
            // The atlas grew, or this renderer is new.
            iconTextureHeight = icons.height
            device.resizeTexture(iconTexture, IconAtlas.WIDTH, icons.height)
            device.writeTexture(iconTexture, 0, 0, IconAtlas.WIDTH, icons.height, icons.pixels)
        } else if (icons.changedFrom < icons.changedTo) {
            val from = icons.changedFrom
            device.writeTexture(iconTexture, 0, 0, IconAtlas.WIDTH, IconAtlas.DIRECTORY_ROWS, icons.pixels)
            device.writeTexture(
                iconTexture, 0, from, IconAtlas.WIDTH, icons.changedTo - from, icons.pixels, from * IconAtlas.WIDTH,
            )
        }
        icons.clearChanges()
    }

    private fun uploadClustering(clustering: ItemClustering) {
        if (clustering === uploadedClustering && clustering.version == clusteringVersion) return
        uploadedClustering = clustering
        clusteringVersion = clustering.version
        markers.build(clustering)
        replaceBuffer(singleBuffer, clustering.singleRecords, clustering.singleCount * MovingItems.RECORD_SIZE)
        replaceBuffer(clusterBuffer, markers.records, markers.count * ClusterMarkers.RECORD_SIZE)
    }

    private fun replaceBuffer(buffer: Int, data: IntArray, size: Int) {
        device.resizeBuffer(buffer, size)
        device.writeBuffer(buffer, data, 0, size)
    }

    private companion object {
        /**
         * Uniform layout, shared by both shaders:
         * `ints` = centre of the screen in grid units, time in milliseconds, unused.
         * `floats[0]` = fraction of the centre, pixels per grid unit, size in pixels.
         * `floats[1]` = pixels to screen coordinates, longest prediction in seconds, icon scale.
         * `floats[2]` = colour.
         *
         * For raster tiles, the size in pixels is a shift in grid units, the longest prediction is
         * the opacity, and the colour is the place and size of the tile in its picture.
         */
        const val UNIFORM_FLOATS = 12

        const val UNIFORMS = """
uniform ivec4 ints;
uniform vec4 floats[3];
"""

        const val RASTER_VERTEX = """
layout(location = 0) in ivec2 bottomLeft;
layout(location = 1) in ivec2 bottomRight;
layout(location = 2) in ivec2 topLeft;
layout(location = 3) in ivec2 topRight;
layout(location = 4) in vec2 picture;
layout(location = 5) in vec2 pictureSize;
$UNIFORMS
out vec2 place;
out float fromCentre;
void main() {
    // The world repeats to the left and right, but not above the top and below the bottom.
    if (abs(float(bottomLeft.y) - float(ints.y)) > 2147483648.0) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }
    ivec2 corner = gl_VertexID == 0 ? ivec2(0) : gl_VertexID == 1 ? bottomRight : gl_VertexID == 2 ? topLeft : topRight;
    vec2 units = vec2(bottomLeft - ints.xy) + vec2(corner) - floats[0].xy;
    units.x += floats[0].w;
    fromCentre = units.x;
    vec2 inTile = picture + pictureSize * vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1));
    place = floats[2].xy + inTile * floats[2].z;
    gl_Position = vec4(units * floats[0].z * floats[1].xy, 0.0, 1.0);
}
"""

        const val RASTER_FRAGMENT = """
$UNIFORMS
uniform sampler2D image;
in vec2 place;
in float fromCentre;
out vec4 color;
void main() {
    // Half a world from the centre the other edge begins, which is drawn from its own copy.
    if (abs(fromCentre) > 2147483648.0) discard;
    color = texture(image, place) * floats[1].z;
}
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

        /** Reads the directory at the top of [IconAtlas.pixels]. */
        const val ICONS = """
uniform sampler2D image;
ivec2 iconPart(int icon, int part) {
    ivec2 place = ivec2(icon % ${IconAtlas.ICONS_PER_ROW} * 3 + part, icon / ${IconAtlas.ICONS_PER_ROW});
    ivec4 bytes = ivec4(texelFetch(image, place, 0) * 255.0 + 0.5);
    return ivec2(bytes.r | bytes.g << 8, bytes.b | bytes.a << 8);
}
vec2 iconPlace(vec2 pixel) { return pixel / vec2(textureSize(image, 0)); }
"""

        const val ITEM_VERTEX = """
layout(location = 0) in ivec2 position;
layout(location = 1) in vec2 velocity;
layout(location = 2) in int time;
layout(location = 3) in vec4 itemColor;
layout(location = 4) in int icon;
$UNIFORMS
$ICONS
flat out vec4 vertexColor;
out vec2 place;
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
    ivec2 size = icon == 0 ? ivec2(0) : iconPart(icon, 1);
    if (size.x > 0) {
        vec2 corner = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1)) * vec2(size);
        vec2 center = vec2(iconPart(icon, 2) - ${IconAtlas.CENTER_OFFSET}) / ${IconAtlas.CENTER_STEPS.toInt()}.0;
        pixels += (corner - center) * vec2(1.0, -1.0) * floats[1].w;
        vertexColor = vec4(1.0);
        place = iconPlace(vec2(iconPart(icon, 0)) + corner);
        gl_Position = vec4(pixels * floats[1].xy, 0.0, 1.0);
        return;
    }
    // Icon 0 is white all over.
    place = iconPlace(vec2(iconPart(0, 0)) + 4.0);
    float speed = length(velocity);
    vec2 up = speed > 0.0 ? velocity / speed : vec2(0.0, 1.0);
    vec2 corner = SHAPE[gl_VertexID] * floats[0].w;
    pixels += up * corner.y + vec2(up.y, -up.x) * corner.x;
    gl_Position = vec4(pixels * floats[1].xy, 0.0, 1.0);
}
"""

        /** Rectangles of [ItemLabels], in pixels. */
        const val QUAD_VERTEX = """
layout(location = 0) in vec2 origin;
layout(location = 1) in vec2 along;
layout(location = 2) in vec2 up;
layout(location = 3) in int icon;
layout(location = 4) in vec4 quadColor;
$UNIFORMS
$ICONS
flat out vec4 vertexColor;
out vec2 place;
void main() {
    vec2 corner = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1));
    vertexColor = quadColor;
    vec2 inside = icon == 0 ? vec2(4.0) : vec2(corner.x, 1.0 - corner.y) * vec2(iconPart(icon, 1));
    place = iconPlace(vec2(iconPart(icon, 0)) + inside);
    gl_Position = vec4((origin + along * corner.x + up * corner.y) * floats[1].xy, 0.0, 1.0);
}
"""

        const val ITEM_FRAGMENT = """
flat in vec4 vertexColor;
in vec2 place;
uniform sampler2D image;
out vec4 color;
void main() { color = texture(image, place) * vertexColor; }
"""

        // Draws a line with round ends, given in pixels from the middle of the marker.
        const val CLUSTER_VERTEX = """
layout(location = 0) in ivec2 position;
layout(location = 1) in vec2 velocity;
layout(location = 2) in int time;
layout(location = 3) in vec4 markerColor;
layout(location = 4) in vec2 start;
layout(location = 5) in vec2 end;
layout(location = 6) in vec2 radiusAndTurn;
$UNIFORMS
flat out vec4 vertexColor;
flat out vec2 lineStart;
flat out vec2 lineEnd;
flat out vec2 shape;
out vec2 place;
void main() {
    vertexColor = markerColor;
    lineStart = start;
    lineEnd = end;
    shape = radiusAndTurn;
    float size = length(end - start);
    vec2 direction = size > 0.0 ? (end - start) / size : vec2(1.0, 0.0);
    vec2 corner = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1)) * 2.0 - 1.0;
    // One pixel more on every side, for the soft edge.
    corner *= radiusAndTurn.x + 1.0;
    place = ((gl_VertexID & 1) == 0 ? start : end) + direction * corner.x + vec2(-direction.y, direction.x) * corner.y;
    float seconds = clamp(float(ints.z - time) * 0.001, 0.0, floats[1].z);
    vec2 pixels = (vec2(position - ints.xy) - floats[0].xy + velocity * seconds) * floats[0].z + place;
    gl_Position = vec4(pixels * floats[1].xy, 0.0, 1.0);
}
"""

        const val CLUSTER_FRAGMENT = """
flat in vec4 vertexColor;
flat in vec2 lineStart;
flat in vec2 lineEnd;
flat in vec2 shape;
in vec2 place;
out vec4 color;
void main() {
    vec2 along = lineEnd - lineStart;
    vec2 offset = place - lineStart;
    float share = clamp(dot(offset, along) / max(dot(along, along), 1e-6), 0.0, 1.0);
    float cover = clamp(shape.x + 0.5 - length(offset - along * share), 0.0, 1.0);
    if (shape.y > 0.0) {
        // Leaves out the part of the disc before the start, clockwise from the top.
        float turn = fract(atan(place.x, place.y) / 6.2831853 + 1.0);
        cover *= clamp((turn - shape.y) * 6.2831853 * length(place) + 0.5, 0.0, 1.0);
    }
    color = vec4(vertexColor.rgb, 1.0) * (vertexColor.a * cover);
}
"""
    }
}
