package aob.gis.map

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Draws what [MeshBuilder.buildShapes] finds. Positions are `x, y` in pixels, from the top left. */
public interface ShapePainter {
    /**
     * Three corners for each triangle. [MeshBuilder.buildPattern] and [MeshBuilder.patternOffset] help
     * to draw a [pattern].
     */
    public fun fill(triangles: FloatArray, argb: Int, pattern: FillPattern)

    /** Points joined by a line with round ends and joins. */
    public fun line(points: FloatArray, argb: Int, width: Float, dash: LineDash)
}

/**
 * Does on the processor what the shaders of [MapRenderer] do on the graphics card, for drawing
 * libraries that only accept finished shapes, such as Skia. Shapes off the screen are left out.
 *
 * Call [MapScene.advanceGlobe] first in each frame. The globe itself, a disc of [MapView.globeRadius]
 * pixels, is not part of any mesh. [GlobeLook] has its colours.
 *
 * Draw the layers in the order of [MapScene.layers]. A layer that is not shown gives nothing to draw. Its
 * [MapLayer.opacity] is up to the caller.
 */
public class MeshBuilder(private val scene: MapScene) {
    /** `x, y` in pixels, from the top left. The use depends on the last call. */
    public var positions: FloatArray = FloatArray(0)
        private set

    /** One `0xAARRGGBB` colour per corner, after a call that uses the icons. */
    public var colors: IntArray = IntArray(0)
        private set

    /** Place of each corner in [iconPixels], `x, y`, after [buildItems] or [buildLabels]. */
    public var iconPlaces: FloatArray = FloatArray(0)
        private set

    /** Icons and letters, [iconWidth] pixels wide. Red is first in memory, colours are multiplied by alpha. */
    public val iconPixels: IntArray get() = scene.icons.pixels
    public val iconWidth: Int get() = IconAtlas.WIDTH

    /** True if [iconPixels] is not what it was at the last call. */
    public fun takeIconChange(): Boolean {
        val changed = scene.icons.changedFrom < scene.icons.changedTo
        scene.icons.clearChanges()
        return changed
    }

    /**
     * Fills [positions] with six corners (two triangles) per item, and returns the item count. An
     * item's colour is multiplied by its icon, which is white for arrows.
     *
     * With [MapScene.clustering], this leaves out the items in groups. Draw a marker for each group
     * on top, with the positions, sizes and colours that [ItemClustering] gives.
     */
    public fun buildItems(nowMillis: Int, sizePixels: Float, iconScale: Float = 1f): Int {
        if (!scene.showsItems) return 0
        val items = scene.items
        val records = items.records
        val icons = scene.icons
        scene.refreshItems(nowMillis, sizePixels, iconScale)
        val drawn = scene.drawnItems
        val drawnCount = scene.drawnCount
        reserve(drawnCount)
        val placement = ScreenPlacement(scene, nowMillis)
        var count = 0
        for (i in 0 until drawnCount) {
            val item = drawn[i]
            val record = item * MovingItems.RECORD_SIZE
            val icon = records[record + MovingItems.ICON]
            val isArrow = icon == 0 || !icons.isReady(icon)
            val margin = if (isArrow) sizePixels else (icons.width(icon) + icons.height(icon)) * iconScale
            if (!placement.locate(item, margin)) continue
            if (isArrow) addArrow(count++, records, record, placement, sizePixels) else addIcon(count++, icon, placement, iconScale)
        }
        clearFrom(count)
        return count
    }

    /**
     * Fills [positions] with twelve corners per arrow of [MapScene.headings], and returns their number.
     * Draw them before the items, which cover their ends.
     */
    public fun buildHeadings(nowMillis: Int, sizePixels: Float, iconScale: Float = 1f): Int {
        val headings = scene.headings ?: return 0
        if (!scene.showsItems) return 0
        val records = scene.items.records
        val icons = scene.icons
        scene.refreshItems(nowMillis, sizePixels, iconScale)
        val drawn = scene.drawnItems
        reserve(scene.drawnCount * 2)
        val placement = ScreenPlacement(scene, nowMillis)
        val length = headings.lengthPixels * iconScale
        val head = headings.headPixels * iconScale
        var count = 0
        for (i in 0 until scene.drawnCount) {
            val item = drawn[i]
            val record = item * MovingItems.RECORD_SIZE
            val velocityX = Float.fromBits(records[record + MovingItems.VELOCITY_X])
            val velocityY = Float.fromBits(records[record + MovingItems.VELOCITY_Y])
            val speed = hypot(velocityX, velocityY)
            if (speed == 0f) continue
            val icon = records[record + MovingItems.ICON]
            val hasPicture = icon != 0 && icons.isReady(icon)
            val margin = length + if (hasPicture) (icons.width(icon) + icons.height(icon)) * iconScale else sizePixels
            if (!placement.locate(item, margin)) continue
            placement.locateHeading(records, record)
            val x = placement.headingX
            val y = placement.headingY
            var end = length + sizePixels / 2
            if (hasPicture) {
                val roomX = if (x > 0) icons.width(icon) - icons.centerX(icon) else icons.centerX(icon)
                val roomY = if (y > 0) icons.height(icon) - icons.centerY(icon) else icons.centerY(icon)
                end = length + iconScale * maxOf(minOf(roomX / maxOf(abs(x), 0.0001f), roomY / maxOf(abs(y), 0.0001f)), 0f)
            }
            val color = toArgb(records[record + MovingItems.COLOR])
            val half = headings.widthPixels / 2
            addStrip(count++, placement.x, placement.y, x, y, end - head / 2, half, half, color)
            val headX = placement.x + x * (end - head)
            val headY = placement.y + y * (end - head)
            addStrip(count++, headX, headY, x, y, head, head * HeadingLines.HEAD_SLOPE, 0f, color)
        }
        clearFrom(count)
        return count / 2
    }

    /** A strip from a point in a direction, with half its width at the start and at the end. */
    private fun addStrip(
        index: Int, x: Float, y: Float, directionX: Float, directionY: Float,
        length: Float, startHalf: Float, endHalf: Float, color: Int,
    ) {
        val at = index * FLOATS
        for (i in 0 until CORNERS) {
            val corner = STRIP_CORNERS[i]
            val along = length * (corner and 1)
            val side = (if (corner and 1 == 0) startHalf else endHalf) * ((corner shr 1) * 2 - 1)
            positions[at + 2 * i] = x + directionX * along - directionY * side
            positions[at + 2 * i + 1] = y + directionY * along + directionX * side
            // Icon 0 is white all over.
            iconPlaces[at + 2 * i] = scene.icons.left(0) + 4f
            iconPlaces[at + 2 * i + 1] = scene.icons.top(0) + 4f
        }
        colors.fill(color, index * CORNERS, (index + 1) * CORNERS)
    }

    /**
     * Fills [positions] with six corners per frame of [MapScene.highlights], and returns their number.
     * Call it after [buildItems] and [buildLabels], and draw the frames on top.
     */
    public fun buildHighlights(nowMillis: Int, iconScale: Float = 1f): Int {
        val highlights = scene.highlights ?: return 0
        if (highlights.count == 0 || !scene.showsItems) return 0
        val scale = highlights.scale(iconScale)
        val icon = highlights.icon
        reserve(highlights.count)
        val placement = ScreenPlacement(scene, nowMillis)
        var count = 0
        for (i in 0 until highlights.count) {
            if (placement.locate(highlights.item(i), scene.icons.width(icon) * scale)) {
                addIcon(count++, icon, placement, scale)
            }
        }
        clearFrom(count)
        return count
    }

    /**
     * Calls [draw] for each tile of [layer] on the screen, with its picture, the corners of its
     * triangles as `x, y` in pixels, and the same corners as `x, y` in pixels of the picture.
     *
     * On a screen wider than the world, tiles at the seam reach over the edge of the world. Clip the
     * drawing to half a world on each side of the centre, unless the view shows the globe.
     *
     * The layer keeps its pictures, so the caller can keep what it makes of them by picture.
     */
    public fun buildRaster(
        layer: RasterLayer,
        nowMillis: Int,
        draw: (image: RasterImage, positions: FloatArray, imagePositions: FloatArray) -> Unit,
    ) {
        val view = scene.view
        layer.update(view, nowMillis)
        for (i in layer.shapes.indices) {
            val shape = layer.shapes[i]
            shape.buildCells(layer.source.grid, view.projection, scene.grid)
            val picture = layer.pictures[i]
            val image = checkNotNull(picture.image) { "The layer is also drawn by a MapRenderer" }
            val repeats = view.projection.wrapsAround && view.globeBend < 1 &&
                view.width * view.metresPerPixel * scene.grid.unitsPerMetre + shape.cellWidth > WorldGrid.RANGE
            val corners = FloatArray(shape.cellCount * FLOATS)
            val imageCorners = FloatArray(shape.cellCount * FLOATS)
            for (shift in if (repeats) doubleArrayOf(0.0, -WorldGrid.RANGE) else doubleArrayOf(0.0)) {
                buildTile(shape, picture, image, shift, corners, imageCorners)
                draw(image, corners, imageCorners)
            }
        }
    }

    private fun buildTile(
        shape: RasterTile, picture: RasterTile, image: RasterImage, shift: Double,
        corners: FloatArray, imageCorners: FloatArray,
    ) {
        val view = scene.view
        val scale = 1.0 / (view.metresPerPixel * scene.grid.unitsPerMetre)
        val center = ScreenPlacement(scene, 0)
        val globe = center.globe
        val cellX = DoubleArray(4)
        val cellY = DoubleArray(4)
        val levels = shape.zoom - picture.zoom
        val part = 1f / (1 shl levels)
        val partX = (shape.column - (picture.column shl levels)) * part
        val partY = (shape.row - (picture.row shl levels)) * part
        val cells = shape.cells
        var to = 0
        for (cell in 0 until shape.cellCount) {
            val at = cell * RasterTile.CELL_SIZE
            // The world repeats to the left and right, but not above the top and below the bottom.
            var hidden = abs(cells[at + 1].toDouble() - center.centerY) > WorldGrid.RANGE / 2
            val x = (cells[at] - center.centerX) - center.fractionX + shift
            val y = (cells[at + 1] - center.centerY) - center.fractionY.toDouble()
            for (corner in 0 until 4) {
                val way = at + 2 * corner
                cellX[corner] = x + if (corner == 0) 0 else cells[way]
                cellY[corner] = y + if (corner == 0) 0 else cells[way + 1]
            }
            // What fills the hole at a pole grows out of the edge of the flat map.
            if (globe != null && Float.fromBits(cells[at + RasterTile.PICTURE_SIZE + 1]) == 0f) {
                for (corner in 0 until 4) cellY[corner] = y + (cellY[corner] - y) * view.globeBend
            }
            if (globe == null) {
                for (corner in 0 until 4) {
                    cellX[corner] *= scale
                    cellY[corner] *= scale
                }
            } else {
                // The copy at the other edge of the map draws what is beyond half a world.
                hidden = abs(x) > WorldGrid.RANGE / 2 || !bendCorners(globe, view.globeBend, cellX, cellY, 4)
            }
            for (corner in STRIP_CORNERS) {
                val u = Float.fromBits(cells[at + RasterTile.PICTURE]) +
                    (corner and 1) * Float.fromBits(cells[at + RasterTile.PICTURE_SIZE])
                val v = Float.fromBits(cells[at + RasterTile.PICTURE + 1]) +
                    (corner shr 1) * Float.fromBits(cells[at + RasterTile.PICTURE_SIZE + 1])
                corners[to] = if (hidden) 0f else (view.width / 2.0 + cellX[corner]).toFloat()
                imageCorners[to++] = (partX + u * part) * image.width
                corners[to] = if (hidden) 0f else (view.height / 2.0 - cellY[corner]).toFloat()
                imageCorners[to++] = (partY + v * part) * image.height
            }
        }
    }

    /**
     * Turns corners from grid units into pixels from the middle of the globe. Corners just behind the edge
     * of the ball move onto it, which gives it a clean outline. Returns false if there is nothing to see.
     */
    private fun bendCorners(globe: GlobeCamera, bend: Double, xs: DoubleArray, ys: DoubleArray, count: Int): Boolean {
        var hidden = 0
        for (i in 0 until count) {
            val isSeen = globe.locateUnits(xs[i], ys[i])
            xs[i] = globe.x
            ys[i] = globe.y
            if (isSeen) continue
            hidden++
            if (bend < 1) return false
            val part = globe.radius / maxOf(hypot(globe.x, globe.y), 1e-6)
            xs[i] *= part
            ys[i] *= part
        }
        return hidden < count
    }

    /**
     * Fills [positions] with six corners per rectangle of the labels, and returns their number. Call
     * it after [buildItems], and draw the labels on top.
     */
    public fun buildLabels(nowMillis: Int, sizePixels: Float, iconScale: Float = 1f): Int {
        val labels = scene.labels ?: return 0
        if (scene.showsItems) scene.refreshItems(nowMillis, sizePixels, iconScale)
        labels.build(scene, nowMillis, sizePixels, iconScale)
        return buildQuads(labels.quads, labels.quadCount)
    }

    private fun buildQuads(quads: IntArray, count: Int): Int {
        val icons = scene.icons
        reserve(quads.size / ItemLabels.QUAD_SIZE)
        for (quad in 0 until count) {
            val at = quad * ItemLabels.QUAD_SIZE
            val icon = quads[at + 6]
            val x = scene.view.width / 2f + Float.fromBits(quads[at])
            val y = scene.view.height / 2f - Float.fromBits(quads[at + 1])
            // Icon 0 is white all over. Its middle is used, away from its soft edge.
            val inset = if (icon == 0) 4f else 0f
            val left = icons.left(icon) + inset
            val top = icons.top(icon) + inset
            val right = icons.left(icon) + icons.width(icon) - inset
            val bottom = icons.top(icon) + icons.height(icon) - inset
            addRectangle(
                quad, x, y, Float.fromBits(quads[at + 2]), -Float.fromBits(quads[at + 3]),
                Float.fromBits(quads[at + 4]), -Float.fromBits(quads[at + 5]),
                left, bottom, right, top,
            )
            colors.fill(withoutAlpha(toArgb(quads[at + 7])), quad * CORNERS, (quad + 1) * CORNERS)
        }
        clearFrom(count)
        return count
    }

    /**
     * Hands the shapes of [layer] that may be on the screen to [painter], from bottom to top.
     * [buildShapeTexts] has their texts.
     *
     * On a screen wider than the world, shapes can reach over its edge. Clip the drawing to half a
     * world on each side of the centre, unless the view shows the globe.
     */
    public fun buildShapes(layer: ShapeLayer, painter: ShapePainter) {
        layer.update()
        if (!layer.isShownAt(scene.view.metresPerPixel)) return
        val view = scene.view
        val place = ScreenPlacement(scene, 0)
        val world = (WorldGrid.RANGE * place.scale).toFloat()
        val shapes = ShapeBatches(layer, place, painter)
        layer.forEachInSight(place, view) { from, to ->
            if (place.globe != null) return@forEachInSight shapes.drawOnGlobe(from, to, place.globe, view)
            shapes.draw(from, to, 0f)
            if (view.projection.wrapsAround && 2 * layer.widest * place.scale + view.width > world) shapes.draw(from, to, -world)
        }
    }

    /** One tile of a fill pattern, white where it covers the map. It repeats in both directions. */
    public fun buildPattern(pattern: FillPattern, pixelScale: Float): PixelImage {
        val size = maxOf((MapRenderer.PATTERN_REPEAT * pixelScale).roundToInt(), 3)
        val spacing = size / 3f
        fun lines(at: Float, spacing: Float) = abs(at.mod(spacing) - spacing / 2)
        val pixels = IntArray(size * size) {
            val x = it % size + 0.5f
            val y = size - it / size - 0.5f
            val up = lines(y - x, 1.5f * spacing) * 0.7071f
            val down = lines(x + y, 1.5f * spacing) * 0.7071f
            val across = lines(x, spacing)
            val along = lines(y, spacing)
            val distance = when (pattern) {
                FillPattern.SOLID -> 0f
                FillPattern.DIAGONAL -> up
                FillPattern.BACK_DIAGONAL -> down
                FillPattern.CROSS -> minOf(up, down)
                FillPattern.HORIZONTAL -> along
                FillPattern.VERTICAL -> across
                FillPattern.GRID -> minOf(across, along)
                FillPattern.DOTS -> hypot(across, along) - 0.6f * pixelScale
            }
            val cover = if (pattern == FillPattern.SOLID) 255 else {
                ((0.75f * pixelScale + 0.5f - distance).coerceIn(0f, 1f) * 255).roundToInt()
            }
            cover * 0x01010101
        }
        return PixelImage(size, size, pixels)
    }

    /**
     * Where a tile of [buildPattern] starts, as `x, y` in pixels from the top left, so that patterns
     * stay in place on the map.
     */
    public fun patternOffset(pixelScale: Float): FloatArray {
        val size = maxOf((MapRenderer.PATTERN_REPEAT * pixelScale).roundToInt(), 3).toDouble()
        val view = scene.view
        val scale = 1.0 / (view.metresPerPixel * scene.grid.unitsPerMetre)
        return floatArrayOf(
            (view.width / 2.0 - scene.grid.toUnitsX(view.centerX) * scale).mod(size).toFloat(),
            (view.height / 2.0 + scene.grid.toUnitsY(view.centerY) * scale).mod(size).toFloat(),
        )
    }

    /** Collects triangles and lines that belong together. */
    private inner class ShapeBatches(
        private val layer: ShapeLayer, private val place: ScreenPlacement, private val painter: ShapePainter,
    ) {
        private val records = layer.records
        private var points = FloatArray(256)
        private var size = 0

        fun draw(from: Int, to: Int, shift: Float) {
            val step = ShapeTessellator.RECORD_SIZE
            var record = from
            while (record < to) {
                val at = record * step
                val kind = records[at + ShapeTessellator.KIND]
                val argb = toArgb(records[at + ShapeTessellator.COLOR])
                val style = kind shr ShapeTessellator.STYLE_SHIFT and ShapeTessellator.STYLE_MASK
                size = 0
                record++
                when (kind and ShapeTessellator.TYPE_MASK) {
                    ShapeTessellator.TRIANGLE -> {
                        addTriangle(at, shift)
                        while (record < to && records[record * step + ShapeTessellator.KIND] == kind) addTriangle(record++ * step, shift)
                        painter.fill(points.copyOf(size), argb, FillPattern.entries[style])
                    }
                    ShapeTessellator.LINE -> {
                        addLine(at, shift)
                        var last = kind
                        // A piece without a next one ends the line. So does the last piece of a ring.
                        while (last and ShapeTessellator.HAS_NEXT != 0 && record < to && continues(record * step)) {
                            last = records[record * step + ShapeTessellator.KIND]
                            addLine(record++ * step, shift)
                        }
                        if (kind and ShapeTessellator.START_ARROW != 0) shorten(0, 2, at)
                        if (last and ShapeTessellator.END_ARROW != 0) shorten(size - 2, size - 4, at)
                        painter.line(points.copyOf(size), argb, width(at), LineDash.entries[style])
                    }
                    else -> {
                        addLine(at, shift)
                        addArrowhead(arrowLength(at))
                        painter.fill(points.copyOf(size), argb, FillPattern.SOLID)
                    }
                }
            }
        }

        /** The same for the globe, where lines can end at its edge. */
        fun drawOnGlobe(from: Int, to: Int, globe: GlobeCamera, view: MapView) {
            val step = ShapeTessellator.RECORD_SIZE
            val xs = DoubleArray(3)
            val ys = DoubleArray(3)
            var record = from
            size = 0
            while (record < to) {
                val at = record * step
                val kind = records[at + ShapeTessellator.KIND]
                val type = kind and ShapeTessellator.TYPE_MASK
                val style = kind shr ShapeTessellator.STYLE_SHIFT and ShapeTessellator.STYLE_MASK
                val argb = toArgb(records[at + ShapeTessellator.COLOR])
                val corners = if (type == ShapeTessellator.TRIANGLE) 3 else 2
                for (corner in 0 until corners) {
                    xs[corner] = (records[at + 2 * corner] - place.centerX).toDouble() - place.fractionX
                    ys[corner] = (records[at + 2 * corner + 1] - place.centerY).toDouble() - place.fractionY
                }
                val isSeen = if (type == ShapeTessellator.TRIANGLE) {
                    bendCorners(globe, view.globeBend, xs, ys, corners)
                } else {
                    (0 until corners).all { corner ->
                        globe.locateUnits(xs[corner], ys[corner]).also {
                            xs[corner] = globe.x
                            ys[corner] = globe.y
                        }
                    }
                }
                record++
                fun add(corner: Int) = add(view.width / 2f + xs[corner].toFloat(), view.height / 2f - ys[corner].toFloat())
                when (type) {
                    ShapeTessellator.TRIANGLE -> {
                        if (isSeen) for (corner in 0 until 3) add(corner)
                        if (record < to && records[record * step + ShapeTessellator.KIND] == kind) continue
                        if (size > 0) painter.fill(points.copyOf(size), argb, FillPattern.entries[style])
                        size = 0
                    }
                    ShapeTessellator.LINE -> {
                        if (isSeen) {
                            if (size == 0) {
                                add(0)
                                if (kind and ShapeTessellator.START_ARROW != 0) {
                                    add(1)
                                    shorten(0, 2, at)
                                    size -= 2
                                }
                            }
                            add(1)
                        }
                        val goesOn = isSeen && kind and ShapeTessellator.HAS_NEXT != 0 && record < to && continues(record * step)
                        if (goesOn) continue
                        if (isSeen && kind and ShapeTessellator.END_ARROW != 0) shorten(size - 2, size - 4, at)
                        // A piece on the far side ends the line before it.
                        if (size > 0) painter.line(points.copyOf(size), argb, width(at), LineDash.entries[style])
                        size = 0
                    }
                    else -> if (isSeen) {
                        add(0)
                        add(1)
                        addArrowhead(arrowLength(at))
                        painter.fill(points.copyOf(size), argb, FillPattern.SOLID)
                        size = 0
                    }
                }
            }
        }

        private fun continues(at: Int) =
            records[at + ShapeTessellator.KIND] and ShapeTessellator.TYPE_MASK == ShapeTessellator.LINE &&
                records[at] == records[at - ShapeTessellator.RECORD_SIZE + 2] &&
                records[at + 1] == records[at - ShapeTessellator.RECORD_SIZE + 3]

        private fun width(at: Int) = maxOf(Float.fromBits(records[at + ShapeTessellator.WIDTH]) * layer.pixelScale, 1f)
        private fun arrowLength(at: Int) = maxOf(4 * width(at), 11 * layer.pixelScale)

        /** The leftmost point decides about the copy of the world, as in the shader. */
        private fun x(from: Int, to: Int, shift: Float) =
            place.pixelX(from) + shift + (to - from).toFloat() * place.scale

        private fun addTriangle(at: Int, shift: Float) {
            for (corner in 0 until 3) add(x(records[at], records[at + 2 * corner], shift), place.pixelY(records[at + 2 * corner + 1]))
        }

        private fun addLine(at: Int, shift: Float) {
            val left = if (records[at + 2] - records[at] >= 0) records[at] else records[at + 2]
            if (size == 0) add(x(left, records[at], shift), place.pixelY(records[at + 1]))
            // Follows the line, even where its pieces are on different copies of the world.
            add(points[size - 2] + (records[at + 2] - records[at]).toFloat() * place.scale, place.pixelY(records[at + 3]))
        }

        private fun shorten(end: Int, beside: Int, at: Int) {
            val x = points[beside] - points[end]
            val y = points[beside + 1] - points[end + 1]
            val length = sqrt(x * x + y * y)
            if (length == 0f) return
            val part = minOf(1f, arrowLength(at) * 0.8f / length)
            points[end] += x * part
            points[end + 1] += y * part
        }

        private fun addArrowhead(length: Float) {
            val tipX = points[2]
            val tipY = points[3]
            val size = sqrt((tipX - points[0]) * (tipX - points[0]) + (tipY - points[1]) * (tipY - points[1]))
            val x = if (size > 0f) (tipX - points[0]) / size * length else 0f
            val y = if (size > 0f) (tipY - points[1]) / size * length else -length
            this.size = 0
            for (side in floatArrayOf(0.42f, -0.42f)) {
                add(tipX, tipY)
                add(tipX - 0.8f * x, tipY - 0.8f * y)
                add(tipX - x - y * side, tipY - y + x * side)
            }
        }

        private fun add(x: Float, y: Float) {
            if (size + 2 > points.size) points = points.copyOf(points.size * 2)
            points[size++] = x
            points[size++] = y
        }
    }

    /** The same as [buildLabels], for the texts of [layer]. Call it after [buildShapes]. */
    public fun buildShapeTexts(layer: ShapeLayer): Int {
        layer.buildTexts(scene, ScreenPlacement(scene, 0))
        return buildQuads(layer.quads, layer.quadCount)
    }

    private fun addArrow(index: Int, records: IntArray, record: Int, placement: ScreenPlacement, sizePixels: Float) {
        // Zero and minus zero differ in the first bit only.
        val moves = (records[record + MovingItems.VELOCITY_X] or records[record + MovingItems.VELOCITY_Y]) shl 1 != 0
        if (moves) placement.locateHeading(records, record)
        val upX = if (moves) placement.headingX * sizePixels else 0f
        val upY = if (moves) -placement.headingY * sizePixels else sizePixels
        val tipX = placement.x + upX * 0.5f
        val tipY = placement.y - upY * 0.5f
        val notchX = placement.x - upX * 0.25f
        val notchY = placement.y + upY * 0.25f
        val backX = placement.x - upX * 0.5f
        val backY = placement.y + upY * 0.5f
        var at = index * FLOATS
        // Icon 0 is white all over.
        for (i in 0 until CORNERS) {
            iconPlaces[at + 2 * i] = scene.icons.left(0) + 4f
            iconPlaces[at + 2 * i + 1] = scene.icons.top(0) + 4f
        }
        positions[at++] = backX - upY * 0.4f
        positions[at++] = backY - upX * 0.4f
        positions[at++] = tipX
        positions[at++] = tipY
        positions[at++] = notchX
        positions[at++] = notchY
        positions[at++] = tipX
        positions[at++] = tipY
        positions[at++] = notchX
        positions[at++] = notchY
        positions[at++] = backX + upY * 0.4f
        positions[at] = backY + upX * 0.4f
        colors.fill(toArgb(records[record + MovingItems.COLOR]), index * CORNERS, (index + 1) * CORNERS)
    }

    private fun addIcon(index: Int, icon: Int, placement: ScreenPlacement, scale: Float) {
        val icons = scene.icons
        val width = icons.width(icon)
        val height = icons.height(icon)
        val left = icons.left(icon).toFloat()
        val top = icons.top(icon).toFloat()
        addRectangle(
            index, placement.x - icons.centerX(icon) * scale, placement.y - icons.centerY(icon) * scale,
            width * scale, 0f, 0f, height * scale, left, top, left + width, top + height,
        )
        colors.fill(-1, index * CORNERS, (index + 1) * CORNERS)
    }

    /** A corner, two edges and the matching corners in the atlas. */
    private fun addRectangle(
        index: Int, x: Float, y: Float, alongX: Float, alongY: Float, upX: Float, upY: Float,
        fromX: Float, fromY: Float, toX: Float, toY: Float,
    ) {
        val at = index * FLOATS
        for (i in 0 until CORNERS) {
            val corner = STRIP_CORNERS[i]
            val along = corner and 1
            val up = corner shr 1
            positions[at + 2 * i] = x + alongX * along + upX * up
            positions[at + 2 * i + 1] = y + alongY * along + upY * up
            iconPlaces[at + 2 * i] = if (along == 0) fromX else toX
            iconPlaces[at + 2 * i + 1] = if (up == 0) fromY else toY
        }
    }

    // Skia takes whole arrays, so unused room at the end is filled with empty triangles.
    private fun reserve(count: Int) {
        // In steps, because the number of items in sight changes all the time.
        val room = (count + ROOM_STEP - 1) / ROOM_STEP * ROOM_STEP
        if (positions.size != room * FLOATS) {
            positions = FloatArray(room * FLOATS)
            iconPlaces = FloatArray(room * FLOATS)
            colors = IntArray(room * CORNERS)
        }
    }

    private fun clearFrom(count: Int) = positions.fill(0f, count * FLOATS)

    /** Returns `x, y` of both ends of each segment of [layer] that may touch the screen. */
    public fun buildLines(layer: LineLayer): FloatArray {
        val view = scene.view
        val center = ScreenPlacement(scene, 0)
        val scale = center.scale
        val halfWidth = view.width / 2f
        val halfHeight = view.height / 2f
        val segments = layer.segments
        val result = FloatArray(layer.segmentCount * 4)
        var size = 0
        if (center.globe != null) return buildLinesOnGlobe(layer, center, result)
        for (segment in 0 until layer.segmentCount) {
            val at = segment * 4
            val x0 = ((segments[at] - center.centerX).toFloat() - center.fractionX) * scale
            val y0 = ((segments[at + 1] - center.centerY).toFloat() - center.fractionY) * scale
            val x1 = x0 + (segments[at + 2] - segments[at]).toFloat() * scale
            val y1 = y0 + (segments[at + 3] - segments[at + 1]).toFloat() * scale
            val outside = (x0 < -halfWidth && x1 < -halfWidth) || (x0 > halfWidth && x1 > halfWidth) ||
                (y0 < -halfHeight && y1 < -halfHeight) || (y0 > halfHeight && y1 > halfHeight)
            if (outside) continue
            result[size++] = halfWidth + x0
            result[size++] = halfHeight - y0
            result[size++] = halfWidth + x1
            result[size++] = halfHeight - y1
        }
        return result.copyOf(size)
    }

    private fun buildLinesOnGlobe(layer: LineLayer, place: ScreenPlacement, result: FloatArray): FloatArray {
        val segments = layer.segments
        val width = scene.view.width
        val height = scene.view.height
        val half = WorldGrid.RANGE / 2
        var size = 0
        var x1 = 0f
        var y1 = 0f
        var isSeen = false
        for (segment in 0 until layer.segmentCount) {
            val at = segment * 4
            // Most pieces go on where the last one ended.
            if (at == 0 || segments[at] != segments[at - 2] || segments[at + 1] != segments[at - 1]) {
                isSeen = place.locatePoint(segments[at], segments[at + 1])
                x1 = place.x
                y1 = place.y
            }
            val x0 = x1
            val y0 = y1
            val wasSeen = isSeen
            isSeen = place.locatePoint(segments[at + 2], segments[at + 3])
            x1 = place.x
            y1 = place.y
            if (!wasSeen || !isSeen) continue
            val outside = (x0 < 0 && x1 < 0) || (x0 > width && x1 > width) || (y0 < 0 && y1 < 0) || (y0 > height && y1 > height)
            if (outside) continue
            // While the map unfolds, a piece can cross its edge.
            val crosses = scene.view.globeBend < 1 && abs((segments[at] - place.centerX).toDouble() - (segments[at + 2] - place.centerX)) > half
            if (crosses) continue
            result[size++] = x0
            result[size++] = y0
            result[size++] = x1
            result[size++] = y1
        }
        return result.copyOf(size)
    }

    private companion object {
        const val CORNERS = 6
        const val ROOM_STEP = 4096

        /** The two triangles of a four-corner strip. */
        val STRIP_CORNERS = intArrayOf(0, 1, 2, 2, 1, 3)
        const val FLOATS = 12

        /** Skia wants blue first in memory, and records keep red first. */
        fun toArgb(color: Int): Int =
            (color and 0xFF00FF00.toInt()) or (color and 0xFF shl 16) or (color shr 16 and 0xFF)

        /** Skia wants colours that are not multiplied by their alpha. */
        fun withoutAlpha(argb: Int): Int {
            val alpha = argb ushr 24
            if (alpha == 0 || alpha == 255) return argb
            fun channel(shift: Int) = minOf((argb shr shift and 0xFF) * 255 / alpha, 255) shl shift
            return (alpha shl 24) or channel(16) or channel(8) or channel(0)
        }
    }
}
