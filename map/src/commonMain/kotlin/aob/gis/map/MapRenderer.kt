package aob.gis.map

import kotlin.math.floor
import kotlin.math.hypot

/** Draws a [MapScene] on a graphics card. Create it, and call it, with the device ready to use. */
public class MapRenderer(
    private val device: GraphicsDevice,
    private val scene: MapScene,
    private val backgroundRgb: Int,
) {
    /** The programs for everything that has a place on the map. There is one set for each kind of map. */
    private class Pipelines(device: GraphicsDevice, define: String) {
        val raster = device.createPipeline(
            define + RASTER_VERTEX,
            define + RASTER_FRAGMENT,
            listOf(
                Attribute.INT2, Attribute.INT2, Attribute.INT2, Attribute.INT2, Attribute.FLOAT2, Attribute.FLOAT2,
            ),
            blends = true,
        )
        val line = device.createPipeline(define + LINE_VERTEX, define + LINE_FRAGMENT, listOf(Attribute.INT2, Attribute.INT2))
        val shape = device.createPipeline(
            define + SHAPE_VERTEX,
            define + SHAPE_FRAGMENT,
            listOf(
                Attribute.INT2, Attribute.INT2, Attribute.INT2, Attribute.INT2, Attribute.COLOR, Attribute.INT1,
                Attribute.INT2,
            ),
            blends = true,
        )
        val cluster = device.createPipeline(
            define + CLUSTER_VERTEX,
            CLUSTER_FRAGMENT,
            listOf(
                Attribute.INT2, Attribute.FLOAT2, Attribute.INT1, Attribute.COLOR,
                Attribute.FLOAT2, Attribute.FLOAT2, Attribute.FLOAT2,
            ),
            blends = true,
        )
        val item = device.createPipeline(
            define + ITEM_VERTEX,
            ITEM_FRAGMENT,
            listOf(Attribute.INT2, Attribute.FLOAT2, Attribute.INT1, Attribute.COLOR, Attribute.INT1),
            blends = true,
        )
        val heading = device.createPipeline(
            define + HEADING_VERTEX,
            define + HEADING_FRAGMENT,
            // The same buffers as for the items.
            listOf(Attribute.INT2, Attribute.FLOAT2, Attribute.INT1, Attribute.COLOR, Attribute.INT1),
            blends = true,
        )
    }

    /** What only the globe needs. */
    private class GlobePipelines(device: GraphicsDevice) {
        // The records are the same, so both sets can draw the same buffers.
        val map = Pipelines(device, "#define GLOBE\n")
        val sky = device.createPipeline(SKY_VERTEX, SKY_FRAGMENT, listOf(Attribute.INT1), blends = true)
        val skyBuffer = device.createBuffer(sky).also {
            device.resizeBuffer(it, 1)
            device.writeBuffer(it, IntArray(1), 0, 1)
        }
    }

    private val flat = Pipelines(device, "")

    /**
     * It is made soon after the start. Some graphics drivers need seconds for it. They work on it in the
     * background as long as nobody waits for the result.
     */
    private var globe: GlobePipelines? = null
    private var framesBeforeGlobe = 30

    /** The set for this frame. */
    private var pipelines = flat
    private val quadPipeline = device.createPipeline(
        QUAD_VERTEX,
        ITEM_FRAGMENT,
        listOf(Attribute.FLOAT2, Attribute.FLOAT2, Attribute.FLOAT2, Attribute.INT1, Attribute.COLOR),
        blends = true,
    )

    /** Puts the picture of a group on the screen. */
    private val groupPipeline = device.createPipeline(GROUP_VERTEX, GROUP_FRAGMENT, listOf(Attribute.INT1), blends = true)
    private val groupBuffer = device.createBuffer(groupPipeline).also {
        device.resizeBuffer(it, 1)
        device.writeBuffer(it, IntArray(1), 0, 1)
    }
    private val lineBuffers = IntArray(scene.lines.size) { device.createBuffer(flat.line) }
    private val visibleLines = scene.lines.map(::VisibleLines)
    private val itemBuffer = device.createBuffer(flat.item)
    private val quadBuffer = device.createBuffer(quadPipeline)
    private val outlineBuffer = device.createBuffer(quadPipeline)

    /** What the graphics card has of a layer of shapes. */
    private class ShapeBuffers(val records: Int, val texts: Int) {
        var recordRoom = -1
        var textRoom = 0
    }

    private val shapeBuffers = HashMap<ShapeLayer, ShapeBuffers>()
    private val freeShapeBuffers = ArrayList<ShapeBuffers>()
    private val iconTexture = device.createTexture(mipmaps = true)
    private var iconTextureHeight = 0

    /** The choice of [VisibleItems] that is in [itemBuffer]. */
    private var itemsVersion = 0

    // Used only with clustering. The items that are not in a group have a small buffer of their own.
    private val singleBuffer = device.createBuffer(flat.item)
    private val highlightBuffer = device.createBuffer(flat.item)
    private val clusterBuffer = device.createBuffer(flat.cluster)
    private val markers = ClusterMarkers()
    private var uploadedClustering: ItemClustering? = null
    private var clusteringVersion = 0

    private val ints = IntArray(4)
    private val flatFloats = FloatArray(UNIFORM_FLOATS)
    private val globeFloats = FloatArray(UNIFORM_FLOATS + GlobeCamera.UNIFORM_FLOATS)

    /** The array for this frame. */
    private var floats = flatFloats

    init {
        // Textures and buffers of an earlier renderer are gone.
        scene.rasters.forEach(RasterLayer::reload)
        scene.tileSlots.freeTextures.clear()
        scene.tileSlots.freeBuffers.clear()
    }

    /**
     * Draws one frame.
     *
     * @param nowMillis the current time, on the clock used for [MovingItems.update].
     * @param itemSizePixels length of an arrow on screen, for items without an icon.
     * @param iconScale size of the icons, where 1 is the size of their pictures.
     */
    public fun draw(nowMillis: Int, itemSizePixels: Float, iconScale: Float = 1f) {
        scene.advanceGlobe(nowMillis)
        val showsItems = scene.showsItems
        val clustering = if (showsItems) scene.refreshItems(nowMillis, itemSizePixels, iconScale) else null
        // Labels may add letters to the icons, so they come before the upload.
        scene.labels?.build(scene, nowMillis, itemSizePixels, iconScale)
        uploadShapes()
        uploadLines()
        if (clustering != null) uploadClustering(clustering) else if (showsItems) uploadItems()
        val highlights = if (showsItems) scene.highlights else null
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
        pipelines = flat
        floats = flatFloats
        if (globe == null && (view.isGlobe || framesBeforeGlobe-- == 0)) globe = GlobePipelines(device)
        if (view.isGlobe) {
            pipelines = checkNotNull(globe).map
            floats = globeFloats
            GlobeCamera(view).writeUniforms(floats, UNIFORM_FLOATS)
        }
        ints[0] = floor(centerX).toLong().toInt()
        ints[1] = floor(centerY).toLong().toInt()
        ints[2] = nowMillis
        floats[0] = (centerX - floor(centerX)).toFloat()
        floats[1] = (centerY - floor(centerY)).toFloat()
        floats[2] = (1.0 / (view.metresPerPixel * grid.unitsPerMetre)).toFloat()
        floats[4] = 2f / view.width
        floats[5] = 2f / view.height

        device.beginFrame(view.width, view.height, backgroundRgb)
        val sky = if (view.isGlobe && isEdgeInSight(view)) globe else null
        if (sky != null) drawSky(sky, isAbove = false)
        // The shade at the edge of the globe belongs to the ground, so it lies above the last map layer.
        val ground = scene.layers.indexOfLast { it is RasterLayer || it is LineLayer }
        if (sky != null && ground < 0) drawSky(sky, isAbove = true)
        for (i in scene.layers.indices) {
            val layer = scene.layers[i]
            when {
                // It also receives its tiles here, and its opacity needs no group, because tiles don't overlap.
                layer is RasterLayer -> drawRaster(layer, nowMillis)
                !layer.isShownAt(view.metresPerPixel) -> {}
                layer.opacity < 1f -> {
                    device.beginGroup()
                    drawLayer(layer, clustering, itemSizePixels, iconScale)
                    device.bindTexture(device.endGroup())
                    floats[3] = layer.opacity
                    device.draw(groupPipeline, groupBuffer, 1, ints, floats)
                }
                else -> drawLayer(layer, clustering, itemSizePixels, iconScale)
            }
            if (sky != null && i == ground) drawSky(sky, isAbove = true)
        }
        if (highlights != null && highlights.drawnCount > 0) {
            // Other layers leave their own values here.
            floats[3] = itemSizePixels
            floats[6] = MovingItems.MAX_PREDICTION_SECONDS
            floats[7] = highlights.scale(iconScale)
            device.bindTexture(iconTexture)
            device.draw(pipelines.item, highlightBuffer, highlights.drawnCount, ints, floats)
        }
        scene.areaSelector?.let(::drawOutline)
    }

    private fun drawLayer(layer: MapLayer, clustering: ItemClustering?, itemSizePixels: Float, iconScale: Float) {
        when (layer) {
            is LineLayer -> drawLines(layer)
            is ShapeLayer -> drawShapes(layer)
            is ItemLayer -> drawItems(clustering, itemSizePixels, iconScale)
            is RasterLayer -> error("Raster layers are drawn by themselves")
        }
    }

    private fun drawLines(layer: LineLayer) {
        floats[3] = layer.widthPixels
        floats[8] = (layer.rgb shr 16 and 0xFF) / 255f
        floats[9] = (layer.rgb shr 8 and 0xFF) / 255f
        floats[10] = (layer.rgb and 0xFF) / 255f
        floats[11] = 1f
        val place = scene.lines.indexOf(layer)
        device.draw(pipelines.line, lineBuffers[place], visibleLines[place].count, ints, floats)
    }

    /** Draws the items with their heading lines, groups and labels. */
    private fun drawItems(clustering: ItemClustering?, itemSizePixels: Float, iconScale: Float) {
        floats[3] = itemSizePixels
        floats[6] = MovingItems.MAX_PREDICTION_SECONDS
        floats[7] = iconScale
        device.bindTexture(iconTexture)
        scene.headings?.let {
            floats[8] = it.lengthPixels
            floats[9] = it.widthPixels
            floats[10] = it.headPixels
            val buffer = if (clustering == null) itemBuffer else singleBuffer
            device.draw(pipelines.heading, buffer, scene.drawnCount, ints, floats)
        }
        if (clustering == null) {
            device.draw(pipelines.item, itemBuffer, scene.visibleItems.count, ints, floats)
        } else {
            device.draw(pipelines.item, singleBuffer, clustering.singleCount, ints, floats)
            device.draw(pipelines.cluster, clusterBuffer, markers.count, ints, floats)
        }
        val quads = scene.labels?.quadCount ?: 0
        if (quads > 0) device.draw(quadPipeline, quadBuffer, quads, ints, floats)
    }

    private fun drawOutline(selector: AreaSelector) {
        selector.build()
        if (selector.quadCount == 0) return
        replaceBuffer(outlineBuffer, selector.quads, selector.quadCount * ItemLabels.QUAD_SIZE)
        device.bindTexture(iconTexture)
        device.draw(quadPipeline, outlineBuffer, selector.quadCount, ints, floats)
    }

    /** False if the globe fills the screen, far from its edge. */
    private fun isEdgeInSight(view: MapView) =
        view.globeBend < 1 || view.globeRadius < 2 * hypot(view.width / 2.0, view.height / 2.0)

    /** Draws the space around the globe, or the shade and the bright line at its edge. */
    private fun drawSky(globe: GlobePipelines, isAbove: Boolean) {
        floats[3] = if (isAbove) 1f else 0f
        floats[8] = (backgroundRgb shr 16 and 0xFF) / 255f
        floats[9] = (backgroundRgb shr 8 and 0xFF) / 255f
        floats[10] = (backgroundRgb and 0xFF) / 255f
        device.draw(globe.sky, globe.skyBuffer, 1, ints, floats)
    }

    /** True if the edges of a flat map can be on the screen, where things have to be drawn on both sides. */
    private val hasEdges: Boolean get() = scene.view.projection.wrapsAround && scene.view.globeBend < 1

    private fun drawShapes(layer: ShapeLayer) {
        val buffers = shapeBuffers.getValue(layer)
        val view = scene.view
        val scale = 1.0 / (view.metresPerPixel * scene.grid.unitsPerMetre)
        floats[3] = layer.pixelScale
        floats[6] = 0f
        // Fill patterns are fixed to the map. The repeat length is a multiple of that of every pattern.
        val repeat = PATTERN_REPEAT * layer.pixelScale
        floats[8] = (scene.grid.toUnitsX(view.centerX) * scale).mod(repeat.toDouble()).toFloat()
        floats[9] = (scene.grid.toUnitsY(view.centerY) * scale).mod(repeat.toDouble()).toFloat()
        device.draw(pipelines.shape, buffers.records, layer.recordCount, ints, floats)
        // What crosses the edge of the world also shows at the other edge.
        if (hasEdges && 2 * layer.widest + view.width / scale > WorldGrid.RANGE) {
            floats[6] = -WorldGrid.RANGE.toFloat()
            device.draw(pipelines.shape, buffers.records, layer.recordCount, ints, floats)
        }
        if (layer.quadCount == 0) return
        device.bindTexture(iconTexture)
        device.draw(quadPipeline, buffers.texts, layer.quadCount, ints, floats)
    }

    private fun uploadShapes() {
        if (shapeBuffers.size > 0) {
            val gone = shapeBuffers.keys.filter { it !in scene.shapes }
            for (layer in gone) freeShapeBuffers += shapeBuffers.remove(layer)!!.also { it.recordRoom = -1 }
        }
        if (scene.shapes.isEmpty()) return
        val place = ScreenPlacement(scene, 0)
        for (layer in scene.shapes) {
            // A layer that is not shown keeps its changes for later.
            if (!layer.isShownAt(scene.view.metresPerPixel)) continue
            layer.update()
            layer.buildTexts(scene, place)
            val buffers = shapeBuffers.getOrPut(layer) {
                freeShapeBuffers.removeLastOrNull()
                    ?: ShapeBuffers(device.createBuffer(flat.shape), device.createBuffer(quadPipeline))
            }
            val size = ShapeTessellator.RECORD_SIZE
            if (buffers.recordRoom != layer.records.size) {
                buffers.recordRoom = layer.records.size
                device.resizeBuffer(buffers.records, layer.records.size)
                device.writeBuffer(buffers.records, layer.records, 0, layer.recordCount * size)
            } else if (layer.changedFrom < layer.changedTo) {
                device.writeBuffer(buffers.records, layer.records, layer.changedFrom * size, layer.changedTo * size)
            }
            layer.clearChanges()
            if (layer.quadCount == 0) continue
            if (buffers.textRoom < layer.quads.size) {
                buffers.textRoom = layer.quads.size
                device.resizeBuffer(buffers.texts, buffers.textRoom)
            }
            device.writeBuffer(buffers.texts, layer.quads, 0, layer.quadCount * ItemLabels.QUAD_SIZE)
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
            device.draw(pipelines.raster, shape.buffer, shape.cellCount, ints, floats)
            // On a screen as wide as the world, a cell at one edge also shows at the other edge.
            if (hasEdges && screenWidth + shape.cellWidth > WorldGrid.RANGE) {
                floats[3] = -WorldGrid.RANGE.toFloat()
                device.draw(pipelines.raster, shape.buffer, shape.cellCount, ints, floats)
            }
        }
    }

    private fun upload(layer: RasterLayer, shape: RasterTile) {
        if (shape.buffer >= 0 && shape.bufferVersion == shape.geometryVersion) return
        shape.buildCells(layer.source.grid, scene.view.projection, scene.grid)
        if (shape.buffer < 0) {
            shape.buffer = scene.tileSlots.freeBuffers.removeLastOrNull() ?: device.createBuffer(flat.raster)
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
            // Layers that are not shown can wait.
            if (!scene.lines[i].isShownAt(scene.view.metresPerPixel)) continue
            val visible = visibleLines[i]
            if (visible.refresh(scene.view, scene.grid)) replaceBuffer(lineBuffers[i], visible.segments, visible.count * 4)
        }
    }

    private fun uploadItems() {
        val visible = scene.visibleItems
        if (itemsVersion == visible.version) return
        itemsVersion = visible.version
        replaceBuffer(itemBuffer, visible.records, visible.count * MovingItems.RECORD_SIZE)
    }

    private fun uploadLabels() {
        val labels = scene.labels ?: return
        if (labels.quadCount > 0) replaceBuffer(quadBuffer, labels.quads, labels.quadCount * ItemLabels.QUAD_SIZE)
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

    /** New room for each upload, because the graphics card may still be reading the old one. */
    private fun replaceBuffer(buffer: Int, data: IntArray, size: Int) {
        device.resizeBuffer(buffer, size)
        device.writeBuffer(buffer, data, 0, size)
    }

    internal companion object {
        /**
         * Uniform layout, shared by both shaders:
         * `ints` = centre of the screen in grid units, time in milliseconds, unused.
         * `floats[0]` = fraction of the centre, pixels per grid unit, size in pixels.
         * `floats[1]` = pixels to screen coordinates, longest prediction in seconds, icon scale.
         * `floats[2]` = colour.
         *
         * For raster tiles, the size in pixels is a shift in grid units, the longest prediction is
         * the opacity, and the colour is the place and size of the tile in its picture.
         *
         * For heading lines, the colour is the length, the width and the size of the head.
         *
         * For shapes, the size is the pixel scale, the longest prediction is a shift in grid units,
         * and the colour is the place of the centre in the fill patterns.
         *
         * For the picture of a group, the size is the opacity.
         *
         * For the globe, [GlobeCamera.writeUniforms] adds more.
         */
        private const val UNIFORM_FLOATS = 12

        private const val UNIFORMS = """
uniform ivec4 ints;
#ifdef GLOBE
uniform vec4 floats[9];
#else
uniform vec4 floats[3];
#endif
"""

        /** Hides the far side of the globe, in a fragment shader. */
        private const val FACING = """
#ifdef GLOBE
in float facing;
#define HIDE_FAR_SIDE if (facing < 0.0) discard;
#else
#define HIDE_FAR_SIDE
#endif
"""

        /**
         * Turns grid units from the middle of the screen into pixels from there. On a flat map that is a
         * multiplication. For the globe, it is the same as [GlobeCamera.locate].
         *
         * `pixelsOf` also tells how far a place is on the near side, or below 0 on the far side.
         */
        private val PLACES = """
#ifdef GLOBE
const float RADIANS = ${GlobeCamera.RADIANS_PER_UNIT};
// The functions of the graphics card may have too few digits for small angles.
float sine(float x) {
    float s = x * x;
    return abs(x) < 0.5 ? x * (1.0 - s * (1.0 / 6.0 - s * (1.0 / 120.0 - s / 5040.0))) : sin(x);
}
float steep(float value) {
    float x = clamp(value, -0.99999, 0.99999);
    float s = x * x;
    return abs(x) < 0.1 ? x * (1.0 + s * (1.0 / 3.0 + s * (0.2 + s / 7.0))) : 0.5 * log((1.0 + x) / (1.0 - x));
}
bool isGnomonic() { return int(floats[4].x) == ${FlatForm.GNOMONIC.ordinal}; }
// How much longer an arc is than its shadow, and how fast that changes with the cosine.
float stretch(float cosine) {
    if (isGnomonic()) return 1.0 / max(cosine, ${GlobeCamera.GNOMONIC_END});
    float down = 1.0 - cosine;
    if (down < 0.05) return 1.0 + down * (1.0 / 3.0 + down * (2.0 / 15.0 + down * (2.0 / 35.0 + down * 8.0 / 315.0)));
    float s = sqrt(max(1.0 - cosine * cosine, 1e-4));
    return atan(s, cosine) / s;
}
float stretchSlope(float cosine) {
    if (isGnomonic()) return cosine < ${GlobeCamera.GNOMONIC_END} ? 0.0 : -1.0 / (cosine * cosine);
    float down = 1.0 - cosine;
    if (down < 0.05) return -(1.0 / 3.0 + down * (4.0 / 15.0 + down * (6.0 / 35.0 + down * 32.0 / 315.0)));
    return (cosine * stretch(cosine) - 1.0) / max(1.0 - cosine * cosine, 1e-4);
}
float steepness(float latitude) {
    float halfAngle = 0.78539816 - latitude * 0.5;
    return log(max(cos(halfAngle), 1e-6) / max(sin(halfAngle), 1e-6));
}
float conicTurns(float east) { return 6.2831853 * floor((east + floats[7].x) / 6.2831853 + 0.5); }
// For the ball, the third number is how far a place is below the middle of the screen.
vec2 flatten(vec2 way, vec3 ball) {
    int form = int(floats[4].x);
    float halfNorth = sine(way.y * 0.5);
    float sineDifference = 2.0 * cos(floats[3].x + way.y * 0.5) * halfNorth;
    if (form == ${FlatForm.MERCATOR.ordinal}) {
        return vec2(way.x, steep(sineDifference / max(1.0 - floats[3].y * (floats[3].y + sineDifference), 1e-6)));
    }
    if (form == ${FlatForm.GEOGRAPHIC.ordinal}) return way;
    if (form == ${FlatForm.EQUAL_AREA.ordinal}) return vec2(way.x * floats[4].z, sineDifference / floats[4].z);
    if (form == ${FlatForm.LOCAL.ordinal}) return vec2(steep(ball.x), atan(ball.y, 1.0 + ball.z));
    if (form == ${FlatForm.CONIC.ordinal}) {
        float halfWay = (way.y + floats[6].w) * 0.5;
        float difference = 2.0 * cos(floats[3].x - floats[6].w + halfWay) * sine(halfWay);
        float share = difference / max(1.0 - floats[6].z * (floats[6].z + difference), 1e-6);
        float start = floats[3].x - floats[6].w;
        float up = floats[6].x * (abs(share) < 0.9 ? steep(share) : steepness(floats[3].x + way.y) - steepness(start));
        float radius = exp(-up);
        float h = up * 0.5;
        float s = h * h;
        // The hyperbolic sine, which would lose the digits of small numbers.
        float rise = abs(h) < 0.5 ? h * (1.0 + s * (1.0 / 6.0 + s * (1.0 / 120.0 + s / 5040.0))) : 0.5 * (exp(h) - exp(-h));
        float turn = floats[6].x * (way.x - conicTurns(way.x));
        float halfTurn = sine(turn * 0.5);
        return floats[6].y * vec2(radius * sine(turn), 2.0 * exp(-h) * rise + 2.0 * radius * halfTurn * halfTurn);
    }
    if (form == ${FlatForm.AZIMUTHAL.ordinal} || isGnomonic()) {
        float change = dot(floats[8].xyz, ball);
        float there = stretch(floats[8].z + change);
        float more = abs(change) < 0.02 ? stretchSlope(floats[8].z + change * 0.5) * change : there - floats[6].w;
        return vec2(dot(floats[6].xyz, ball), dot(floats[7].xyz, ball)) * there + vec2(floats[6].z, floats[7].z) * more;
    }
    float side = form == ${FlatForm.NORTH_POLE.ordinal} ? 1.0 : -1.0;
    float halfAngle = 0.78539816 - side * (floats[3].x + way.y) * 0.5;
    float halfCosine = max(cos(halfAngle), 0.05);
    float centerCosine = max(cos(0.78539816 - side * floats[3].x * 0.5), 0.05);
    float distance = 2.0 * sin(halfAngle) / halfCosine;
    float halfEast = sine(way.x * 0.5);
    float up = 2.0 * side * halfNorth / (centerCosine * halfCosine) + 2.0 * distance * halfEast * halfEast;
    return vec2(distance * sin(way.x), side * up);
}
// Below 0 for what the flat map leaves out.
float onFlatMap(vec2 way, vec3 ball) {
    int form = int(floats[4].x);
    if (form == ${FlatForm.AZIMUTHAL.ordinal} || isGnomonic()) return floats[8].z + dot(floats[8].xyz, ball) - floats[7].w;
    if (form != ${FlatForm.CONIC.ordinal}) return floats[5].w - abs(way.x);
    float east = way.x - conicTurns(way.x) + floats[7].x;
    return min(floats[5].w - abs(east), floats[7].z * (floats[3].x + way.y) + floats[7].y);
}
vec2 pixelsOf(vec2 units, out float near) {
    vec2 way = units * RADIANS;
    float cosLatitude = cos(floats[3].x + way.y);
    float halfEast = sine(way.x * 0.5);
    float halfNorth = sine(way.y * 0.5);
    float back = 2.0 * cosLatitude * halfEast * halfEast;
    vec3 ball = vec3(
        cosLatitude * sine(way.x), sine(way.y) + floats[3].y * back, -2.0 * halfNorth * halfNorth - floats[3].z * back
    );
    near = min(1.0 + ball.z - floats[4].w, onFlatMap(way, ball));
    vec2 place = ball.xy;
    if (floats[3].w < 1.0) {
        place = mix(flatten(way, ball) * floats[4].y, place, floats[3].w);
        place = vec2(place.x * floats[5].x - place.y * floats[5].y, place.x * floats[5].y + place.y * floats[5].x);
    }
    return place * floats[5].z;
}
// The way in pixels from a place to another one, given in units from there.
vec2 pixelsAlong(vec2 units, vec2 way, vec2 pixels) {
    float near;
    return pixelsOf(units + way, near) - pixels;
}
vec2 directionOf(vec2 velocity, vec2 units, vec2 pixels) {
    return normalize(pixelsAlong(units, normalize(velocity) * 683565.0, pixels) + vec2(1e-9));
}
#else
vec2 pixelsOf(vec2 units, out float near) {
    near = 1.0;
    return units * floats[0].z;
}
vec2 pixelsAlong(vec2 units, vec2 way, vec2 pixels) { return way * floats[0].z; }
vec2 directionOf(vec2 velocity, vec2 units, vec2 pixels) { return velocity / length(velocity); }
#endif
"""

        /** For [PLACES], in the vertex shaders of lines and areas. */
        private const val FACES = """
#ifdef GLOBE
out float facing;
#define FACE(near) facing = near;
#else
#define FACE(near)
#endif
"""

        private const val GROUP_VERTEX = """
layout(location = 0) in int unused;
void main() {
    gl_Position = vec4(vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1)) * 2.0 - 1.0, 0.0, 1.0);
}
"""

        private const val GROUP_FRAGMENT = """
$UNIFORMS
uniform sampler2D image;
out vec4 color;
void main() { color = texelFetch(image, ivec2(gl_FragCoord.xy), 0) * floats[0].w; }
"""

        private const val SKY_VERTEX = """
layout(location = 0) in int unused;
void main() {
    gl_Position = vec4(vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1)) * 2.0 - 1.0, 0.0, 1.0);
}
"""

        /** Looks the same as the gradients that a drawing library would use, see [GlobeLook]. */
        private const val SKY_FRAGMENT = """
#define GLOBE
$UNIFORMS
out vec4 color;
void main() {
    float radius = floats[5].z;
    float bend = floats[3].w;
    float distance = length(gl_FragCoord.xy - 1.0 / floats[1].xy);
    if (floats[0].w == 0.0) {
        // Space begins to show only when the edge of the map has almost become a circle.
        float outside = clamp(distance - radius + 0.5, 0.0, 1.0);
        float glow = exp(-max(distance - radius, 0.0) / (radius * ${GlobeLook.GLOW_WIDTH}));
        vec3 space = floats[2].rgb * ${GlobeLook.SPACE} + vec3(${GlobeLook.GLOW}) * glow;
        color = vec4(mix(floats[2].rgb, mix(floats[2].rgb * ${GlobeLook.SEA}, space, outside), bend * bend), 1.0);
        return;
    }
    float share = min(distance / radius, 1.0);
    float slope = 1.0 - sqrt(1.0 - share * share);
    float late = clamp(bend * 20.0 - 19.0, 0.0, 1.0);
    float shade = ${GlobeLook.SHADE} * slope * slope * late * clamp(radius + 0.5 - distance, 0.0, 1.0);
    float edge = clamp(1.5 - abs(distance - radius), 0.0, 1.0) * late;
    color = vec4(vec3(${GlobeLook.EDGE}) * edge, edge + shade * (1.0 - edge));
}
"""

        private val RASTER_VERTEX = """
layout(location = 0) in ivec2 bottomLeft;
layout(location = 1) in ivec2 bottomRight;
layout(location = 2) in ivec2 topLeft;
layout(location = 3) in ivec2 topRight;
layout(location = 4) in vec2 picture;
layout(location = 5) in vec2 pictureSize;
$UNIFORMS
$PLACES
$FACES
out vec2 place;
out float fromCentre;
void main() {
    // The world repeats to the left and right, but not above the top and below the bottom.
    if (abs(float(bottomLeft.y) - float(ints.y)) > 2147483648.0) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }
    ivec2 corner = gl_VertexID == 0 ? ivec2(0) : gl_VertexID == 1 ? bottomRight : gl_VertexID == 2 ? topLeft : topRight;
    vec2 way = vec2(corner);
#ifdef GLOBE
    // What fills the hole at a pole grows out of the edge of the flat map.
    if (pictureSize.y == 0.0) way.y *= floats[3].w;
#endif
    vec2 units = vec2(bottomLeft - ints.xy) + way - floats[0].xy;
    units.x += floats[0].w;
    fromCentre = units.x;
    vec2 inTile = picture + pictureSize * vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1));
    place = floats[2].xy + inTile * floats[2].z;
    float near;
    gl_Position = vec4(pixelsOf(units, near) * floats[1].xy, 0.0, 1.0);
    FACE(near)
}
"""

        private const val RASTER_FRAGMENT = """
$UNIFORMS
$FACING
uniform sampler2D image;
in vec2 place;
in float fromCentre;
out vec4 color;
void main() {
    HIDE_FAR_SIDE
    // Half a world from the centre the other edge begins, which is drawn from its own copy. A finished
    // ball has no edges and no copies.
#ifdef GLOBE
    if (floats[3].w < 1.0)
#endif
    if (abs(fromCentre) > 2147483648.0) discard;
    color = texture(image, place) * floats[1].z;
}
"""

        private val LINE_VERTEX = """
layout(location = 0) in ivec2 start;
layout(location = 1) in ivec2 end;
$UNIFORMS
$PLACES
$FACES
void main() {
    vec2 units = vec2(start - ints.xy) - floats[0].xy;
    float near;
    vec2 a = pixelsOf(units, near);
    vec2 along = pixelsAlong(units, vec2(end - start), a);
    FACE(near)
    float size = length(along);
    vec2 direction = size > 0.0 ? along / size : vec2(1.0, 0.0);
    vec2 corner = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1) - 0.5);
    vec2 pixels = a + along * corner.x + vec2(-direction.y, direction.x) * corner.y * floats[0].w;
    gl_Position = vec4(pixels * floats[1].xy, 0.0, 1.0);
}
"""

        private const val LINE_FRAGMENT = """
$UNIFORMS
$FACING
out vec4 color;
void main() {
    HIDE_FAR_SIDE
    color = floats[2];
}
"""

        /** Distance between the lines of a fill pattern, times the pixel scale. */
        private const val PATTERN_SPACING = 9
        const val PATTERN_REPEAT = 3 * PATTERN_SPACING

        /** Draws a record of [ShapeTessellator]. All distances for the fragment shader are pixels from the centre. */
        private val SHAPE_VERTEX = """
layout(location = 0) in ivec2 a;
layout(location = 1) in ivec2 b;
layout(location = 2) in ivec2 c;
layout(location = 3) in ivec2 d;
layout(location = 4) in vec4 shapeColor;
layout(location = 5) in int shapeKind;
layout(location = 6) in ivec2 widthAndDistance;
$UNIFORMS
$PLACES
$FACES
flat out vec4 vertexColor;
flat out int kind;
flat out vec4 ends;
flat out vec4 neighbours;
// Half the width, where in a dash the line begins, and how long it is in dashes for each pixel. On the
// globe, a line gets shorter towards the edge, and its dashes too.
flat out vec3 widthAndStart;
const float WORLD = 4294967296.0;
vec2 unitsOf(ivec2 point) { return vec2(point - ints.xy) - floats[0].xy; }
// On the same copy of the world as another point. Near the screen this changes nothing, so
// triangles with a common corner fit together exactly.
vec2 beside(ivec2 point, ivec2 other, vec2 otherUnits) {
    vec2 units = unitsOf(point);
    vec2 expected = vec2(otherUnits.x + float(point.x - other.x), float(point.y) - float(ints.y));
    return units + round((expected - units) / WORLD) * WORLD;
}
// The fraction of distance * rate. A plain product has too few digits far along a line. Here both
// are split, so that every product is exact, whole or small.
float fractionOf(int distance, float rate) {
    float high = floor(rate * 4096.0) / 4096.0;
    float rest = (rate - high) * 4096.0;
    float restHigh = floor(rest * 4096.0) / 4096.0;
    float restLow = rest - restHigh;
    float top = float(distance >> 24 & 255);
    float middle = float(distance >> 12 & 4095);
    float bottom = float(distance & 4095);
    return fract(fract(bottom * high) + fract(middle * restHigh) + fract(top * restLow * 4096.0) +
        bottom * (rate - high) + middle * restLow);
}
void main() {
    vertexColor = shapeColor;
    kind = shapeKind;
    ends = vec4(0.0);
    neighbours = vec4(0.0);
    widthAndStart = vec3(0.0);
    float scale = floats[0].z;
    int type = shapeKind & ${ShapeTessellator.TYPE_MASK};
    if (type == ${ShapeTessellator.TRIANGLE}) {
        vec2 first = unitsOf(a) + vec2(floats[1].z, 0.0);
        vec2 units = beside(gl_VertexID == 0 ? a : gl_VertexID == 1 ? b : c, a, first);
        float near;
        gl_Position = vec4(pixelsOf(units, near) * floats[1].xy, 0.0, 1.0);
        FACE(near)
        return;
    }
    // As for triangles, the left end decides about the copy of the world.
    ivec2 leftEnd = b.x - a.x >= 0 ? a : b;
    vec2 first = unitsOf(leftEnd) + vec2(floats[1].z, 0.0);
    vec2 startUnits = beside(a, leftEnd, first);
    vec2 endUnits = beside(b, leftEnd, first);
    float startNear;
    float endNear;
    vec2 start = pixelsOf(startUnits, startNear);
    vec2 end = pixelsOf(endUnits, endNear);
    FACE(min(startNear, endNear))
    vec2 along = end - start;
    float size = length(along);
    float ground = size;
#ifdef GLOBE
    vec2 way = endUnits - startUnits;
    ground = length(vec2(way.x * cos(floats[3].x + startUnits.y * RADIANS), way.y)) * scale;
#endif
    float dashes = size > 0.0 ? ground / size : 1.0;
    vec2 direction = size > 0.0 ? along / size : vec2(0.0, 1.0);
    vec2 side = vec2(-direction.y, direction.x);
    float halfWidth = max(intBitsToFloat(widthAndDistance.x) * floats[0].w, 1.0) * 0.5;
    float arrow = max(8.0 * halfWidth, 11.0 * floats[0].w);
    if (type == ${ShapeTessellator.ARROW}) {
        vec2 corner = gl_VertexID == 0 ? vec2(0.42, -1.0) : gl_VertexID == 1 ? vec2(0.0) : gl_VertexID == 2 ? vec2(0.0, -0.8) : vec2(-0.42, -1.0);
        gl_Position = vec4((end + (side * corner.x + direction * corner.y) * arrow) * floats[1].xy, 0.0, 1.0);
        return;
    }
    // Only the part near the screen is drawn, which keeps long lines exact.
    vec2 reach = 1.0 / floats[1].xy + arrow + 2.0;
    vec2 perPixel = 1.0 / vec2(along.x == 0.0 ? 1e-9 : along.x, along.y == 0.0 ? 1e-9 : along.y);
    vec2 one = (-reach - start) * perPixel;
    vec2 other = (reach - start) * perPixel;
    vec2 enter = min(one, other);
    vec2 leave = max(one, other);
    float from = max(max(enter.x, enter.y), 0.0);
    float to = min(min(leave.x, leave.y), 1.0);
    if (from > to) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }
    vec2 seenStart = start + along * from;
    vec2 seenEnd = start + along * to;
    if (from == 0.0 && (shapeKind & ${ShapeTessellator.START_ARROW}) != 0) seenStart += direction * min(size, arrow * 0.8);
    if (to == 1.0 && (shapeKind & ${ShapeTessellator.END_ARROW}) != 0) seenEnd -= direction * min(size, arrow * 0.8);
    if (dot(seenEnd - seenStart, direction) < 0.0) seenEnd = seenStart;
    ends = vec4(seenStart, seenEnd);
    neighbours = ends;
    if (from == 0.0 && (shapeKind & ${ShapeTessellator.HAS_PREVIOUS}) != 0) {
        vec2 way = pixelsAlong(startUnits, beside(c, a, startUnits) - startUnits, start);
        neighbours.xy += way / max(length(way), 1e-6) * min(length(way), 4096.0);
    }
    if (to == 1.0 && (shapeKind & ${ShapeTessellator.HAS_NEXT}) != 0) {
        vec2 way = pixelsAlong(endUnits, beside(d, b, endUnits) - endUnits, end);
        neighbours.zw += way / max(length(way), 1e-6) * min(length(way), 4096.0);
    }
    int dash = shapeKind >> ${ShapeTessellator.STYLE_SHIFT} & ${ShapeTessellator.STYLE_MASK};
    float period = 2.0 * halfWidth * (dash == ${LineDash.DOTTED.ordinal} ? 2.5 : dash == ${LineDash.DASHED.ordinal} ? 6.0 : 9.0);
    widthAndStart = vec3(halfWidth, fractionOf(widthAndDistance.y, scale / period) * period + ground * from, dashes);
    // One pixel more on every side, for the soft edge.
    vec2 corner = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1)) * 2.0 - 1.0;
    vec2 pixels = (corner.x < 0.0 ? seenStart : seenEnd) + (direction * corner.x + side * corner.y) * (halfWidth + 1.0);
    gl_Position = vec4(pixels * floats[1].xy, 0.0, 1.0);
}
"""

        private val SHAPE_FRAGMENT = """
$UNIFORMS
$FACING
flat in vec4 vertexColor;
flat in int kind;
flat in vec4 ends;
flat in vec4 neighbours;
flat in vec3 widthAndStart;
out vec4 color;
// Distance to the nearest of many lines.
float lines(float at, float spacing) { return abs(mod(at, spacing) - spacing * 0.5); }
float distanceTo(vec2 place, vec2 start, vec2 end) {
    vec2 along = end - start;
    vec2 offset = place - start;
    return length(offset - along * clamp(dot(offset, along) / max(dot(along, along), 1e-6), 0.0, 1.0));
}
float fillCover(int pattern, vec2 place) {
    if (pattern == ${FillPattern.SOLID.ordinal}) return 1.0;
    float spacing = $PATTERN_SPACING.0 * floats[0].w;
    float distance;
    if (pattern == ${FillPattern.DOTS.ordinal}) {
        distance = length(vec2(lines(place.x, spacing), lines(place.y, spacing))) - 0.6 * floats[0].w;
    } else {
        float up = lines(place.y - place.x, 1.5 * spacing) * 0.7071;
        float down = lines(place.x + place.y, 1.5 * spacing) * 0.7071;
        distance = pattern == ${FillPattern.DIAGONAL.ordinal} ? up :
            pattern == ${FillPattern.BACK_DIAGONAL.ordinal} ? down :
            pattern == ${FillPattern.CROSS.ordinal} ? min(up, down) :
            pattern == ${FillPattern.HORIZONTAL.ordinal} ? lines(place.y, spacing) :
            pattern == ${FillPattern.VERTICAL.ordinal} ? lines(place.x, spacing) :
            min(lines(place.x, spacing), lines(place.y, spacing));
    }
    return clamp(0.75 * floats[0].w + 0.5 - distance, 0.0, 1.0);
}
float lineCover(int dash, vec2 place) {
    vec2 along = ends.zw - ends.xy;
    vec2 offset = place - ends.xy;
    float part = clamp(dot(offset, along) / max(dot(along, along), 1e-6), 0.0, 1.0);
    float distance = length(offset - along * part);
    // Where two pieces of a line that can be seen through meet, each pixel belongs to one of them.
    if (vertexColor.a < 0.999) {
        if (neighbours.xy != ends.xy && distanceTo(place, neighbours.xy, ends.xy) <= distance + 0.01) return 0.0;
        if (neighbours.zw != ends.zw && distanceTo(place, ends.zw, neighbours.zw) < distance - 0.01) return 0.0;
    }
    if (dash != ${LineDash.SOLID.ordinal}) {
        // The parts have round ends, so they look half a width longer on both sides.
        float width = 2.0 * widthAndStart.x;
        float at = widthAndStart.y + length(along) * part * widthAndStart.z;
        float gap;
        if (dash == ${LineDash.DASHED.ordinal}) {
            gap = max(abs(mod(at, 6.0 * width) - 3.0 * width) - 1.5 * width, 0.0);
        } else if (dash == ${LineDash.DOTTED.ordinal}) {
            gap = abs(mod(at, 2.5 * width) - 1.25 * width);
        } else {
            float inside = abs(mod(at, 9.0 * width) - 4.5 * width);
            gap = min(max(inside - 1.5 * width, 0.0), 4.5 * width - inside);
        }
        distance = length(vec2(distance, gap));
    }
    return clamp(widthAndStart.x + 0.5 - distance, 0.0, 1.0);
}
void main() {
    HIDE_FAR_SIDE
    vec2 place = gl_FragCoord.xy - 1.0 / floats[1].xy;
    // Half a world from the centre the other edge begins, which is drawn from its own copy.
    if (abs(place.x) > 2147483648.0 * floats[0].z) discard;
    int type = kind & ${ShapeTessellator.TYPE_MASK};
    int style = kind >> ${ShapeTessellator.STYLE_SHIFT} & ${ShapeTessellator.STYLE_MASK};
    float cover = type == ${ShapeTessellator.TRIANGLE} ? fillCover(style, place + floats[2].xy) :
        type == ${ShapeTessellator.LINE} ? lineCover(style, place) : 1.0;
    color = vec4(vertexColor.rgb, 1.0) * (vertexColor.a * cover);
}
"""

        /** Reads the directory at the top of [IconAtlas.pixels]. */
        private const val ICONS = """
uniform sampler2D image;
ivec2 iconPart(int icon, int part) {
    ivec2 place = ivec2(icon % ${IconAtlas.ICONS_PER_ROW} * 3 + part, icon / ${IconAtlas.ICONS_PER_ROW});
    ivec4 bytes = ivec4(texelFetch(image, place, 0) * 255.0 + 0.5);
    return ivec2(bytes.r | bytes.g << 8, bytes.b | bytes.a << 8);
}
vec2 iconPlace(vec2 pixel) { return pixel / vec2(textureSize(image, 0)); }
"""

        // Colours are not `flat` here, although all corners have the same: Apple's graphics are very slow with that.
        private val ITEM_VERTEX = """
layout(location = 0) in ivec2 position;
layout(location = 1) in vec2 velocity;
layout(location = 2) in int time;
layout(location = 3) in vec4 itemColor;
layout(location = 4) in int icon;
$UNIFORMS
$PLACES
$ICONS
out vec4 vertexColor;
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
    vec2 units = vec2(position - ints.xy) - floats[0].xy + velocity * seconds;
    float near;
    vec2 pixels = pixelsOf(units, near);
    if (near < 0.0) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }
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
    vec2 up = length(velocity) > 0.0 ? directionOf(velocity, units, pixels) : vec2(0.0, 1.0);
    vec2 corner = SHAPE[gl_VertexID] * floats[0].w;
    pixels += up * corner.y + vec2(up.y, -up.x) * corner.x;
    gl_Position = vec4(pixels * floats[1].xy, 0.0, 1.0);
}
"""

        /** One rectangle per item, from its centre to the tip. The fragment shader cuts out the arrow. */
        private val HEADING_VERTEX = """
layout(location = 0) in ivec2 position;
layout(location = 1) in vec2 velocity;
layout(location = 2) in int time;
layout(location = 3) in vec4 itemColor;
layout(location = 4) in int icon;
$UNIFORMS
$PLACES
$ICONS
out vec4 vertexColor;
// Pixels back from the tip, and to the side.
out vec2 place;
void main() {
    float speed = length(velocity);
    if (itemColor.a == 0.0 || speed == 0.0) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }
    vertexColor = itemColor;
    float seconds = clamp(float(ints.z - time) * 0.001, 0.0, floats[1].z);
    vec2 units = vec2(position - ints.xy) - floats[0].xy + velocity * seconds;
    float near;
    vec2 pixels = pixelsOf(units, near);
    if (near < 0.0) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }
    vec2 direction = directionOf(velocity, units, pixels);
    float edge = floats[0].w * 0.5;
    ivec2 size = icon == 0 ? ivec2(0) : iconPart(icon, 1);
    if (size.x > 0) {
        // Where the line leaves the rectangle of the icon.
        vec2 center = vec2(iconPart(icon, 2) - ${IconAtlas.CENTER_OFFSET}) / ${IconAtlas.CENTER_STEPS.toInt()}.0;
        vec2 room = vec2(
            direction.x > 0.0 ? float(size.x) - center.x : center.x,
            direction.y > 0.0 ? center.y : float(size.y) - center.y
        );
        vec2 distances = room / max(abs(direction), vec2(0.0001));
        edge = max(min(distances.x, distances.y), 0.0) * floats[1].w;
    }
    float end = edge + floats[2].x * floats[1].w;
    float halfWidth = max(floats[2].y * 0.5, floats[2].z * floats[1].w * ${HeadingLines.HEAD_SLOPE}) + 2.0;
    vec2 corner = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1) * 2.0 - 1.0);
    float along = corner.x * (end + 2.0);
    place = vec2(end - along, corner.y * halfWidth);
    pixels += direction * along + vec2(-direction.y, direction.x) * place.y;
    gl_Position = vec4(pixels * floats[1].xy, 0.0, 1.0);
}
"""

        /** A thin dark edge keeps the arrow visible on any background. */
        private const val HEADING_FRAGMENT = """
$UNIFORMS
in vec4 vertexColor;
in vec2 place;
out vec4 color;
void main() {
    float head = floats[2].z * floats[1].w;
    float side = abs(place.y);
    float line = max(side - floats[2].y * 0.5, head * 0.5 - place.x);
    float tip = max((side - place.x * ${HeadingLines.HEAD_SLOPE}) * 0.91, place.x - head);
    float distance = head > 0.0 ? min(line, tip) : line;
    float inside = clamp(0.5 - distance, 0.0, 1.0);
    float edge = clamp(1.5 - distance, 0.0, 1.0) * 0.7;
    color = vec4(vertexColor.rgb * inside, max(inside, edge));
}
"""

        /** Rectangles of [ItemLabels], in pixels. */
        private const val QUAD_VERTEX = """
layout(location = 0) in vec2 origin;
layout(location = 1) in vec2 along;
layout(location = 2) in vec2 up;
layout(location = 3) in int icon;
layout(location = 4) in vec4 quadColor;
$UNIFORMS
$ICONS
out vec4 vertexColor;
out vec2 place;
void main() {
    vec2 corner = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1));
    vertexColor = quadColor;
    vec2 inside = icon == 0 ? vec2(4.0) : vec2(corner.x, 1.0 - corner.y) * vec2(iconPart(icon, 1));
    place = iconPlace(vec2(iconPart(icon, 0)) + inside);
    gl_Position = vec4((origin + along * corner.x + up * corner.y) * floats[1].xy, 0.0, 1.0);
}
"""

        private const val ITEM_FRAGMENT = """
in vec4 vertexColor;
in vec2 place;
uniform sampler2D image;
out vec4 color;
void main() { color = texture(image, place) * vertexColor; }
"""

        // Draws a line with round ends, given in pixels from the middle of the marker.
        private val CLUSTER_VERTEX = """
layout(location = 0) in ivec2 position;
layout(location = 1) in vec2 velocity;
layout(location = 2) in int time;
layout(location = 3) in vec4 markerColor;
layout(location = 4) in vec2 start;
layout(location = 5) in vec2 end;
layout(location = 6) in vec2 radiusAndTurn;
$UNIFORMS
$PLACES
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
    float near;
    vec2 pixels = pixelsOf(vec2(position - ints.xy) - floats[0].xy + velocity * seconds, near) + place;
    gl_Position = near < 0.0 ? vec4(2.0, 2.0, 2.0, 1.0) : vec4(pixels * floats[1].xy, 0.0, 1.0);
}
"""

        private const val CLUSTER_FRAGMENT = """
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
