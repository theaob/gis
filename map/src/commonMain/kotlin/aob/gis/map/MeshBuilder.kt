package aob.gis.map

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Does on the processor what the shaders of [MapRenderer] do on the graphics card, for drawing
 * libraries that only accept finished shapes, such as Skia. Shapes off the screen are left out.
 */
public class MeshBuilder(private val scene: MapScene) {
    /** `x, y` in pixels, from the top left. The use depends on the last call. */
    public var positions: FloatArray = FloatArray(0)
        private set

    /** One `0xAARRGGBB` colour per corner, after [buildItems] or [buildLabels]. */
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
        val items = scene.items
        val records = items.records
        val icons = scene.icons
        scene.refreshClustering(nowMillis)
        reserve(items.capacity)
        val placement = ScreenPlacement(scene, nowMillis)
        var count = 0
        for (item in 0 until items.capacity) {
            val record = item * MovingItems.RECORD_SIZE
            val icon = records[record + MovingItems.ICON]
            val isArrow = icon == 0 || !icons.isReady(icon)
            val margin = if (isArrow) sizePixels else (icons.width(icon) + icons.height(icon)) * iconScale
            if (!placement.locate(item, margin)) continue
            if (isArrow) addArrow(count++, record, placement, sizePixels) else addIcon(count++, icon, placement, iconScale)
        }
        clearFrom(count)
        return count
    }

    /**
     * Fills [positions] with six corners per frame of [MapScene.highlights], and returns their number.
     * Call it after [buildItems] and [buildLabels], and draw the frames on top.
     */
    public fun buildHighlights(nowMillis: Int, iconScale: Float = 1f): Int {
        val highlights = scene.highlights ?: return 0
        if (highlights.count == 0) return 0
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
     * drawing to half a world on each side of the centre.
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
            val repeats = view.projection.wrapsAround &&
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
        val levels = shape.zoom - picture.zoom
        val part = 1f / (1 shl levels)
        val partX = (shape.column - (picture.column shl levels)) * part
        val partY = (shape.row - (picture.row shl levels)) * part
        val cells = shape.cells
        var to = 0
        for (cell in 0 until shape.cellCount) {
            val at = cell * RasterTile.CELL_SIZE
            // The world repeats to the left and right, but not above the top and below the bottom.
            val hidden = abs(cells[at + 1].toDouble() - center.centerY) > WorldGrid.RANGE / 2
            val x = (cells[at] - center.centerX) - center.fractionX + shift
            val y = (cells[at + 1] - center.centerY) - center.fractionY.toDouble()
            for (corner in STRIP_CORNERS) {
                val way = at + 2 * corner
                val alongX = if (corner == 0) 0 else cells[way]
                val alongY = if (corner == 0) 0 else cells[way + 1]
                val u = Float.fromBits(cells[at + RasterTile.PICTURE]) +
                    (corner and 1) * Float.fromBits(cells[at + RasterTile.PICTURE_SIZE])
                val v = Float.fromBits(cells[at + RasterTile.PICTURE + 1]) +
                    (corner shr 1) * Float.fromBits(cells[at + RasterTile.PICTURE_SIZE + 1])
                corners[to] = if (hidden) 0f else (view.width / 2.0 + (x + alongX) * scale).toFloat()
                imageCorners[to++] = (partX + u * part) * image.width
                corners[to] = if (hidden) 0f else (view.height / 2.0 - (y + alongY) * scale).toFloat()
                imageCorners[to++] = (partY + v * part) * image.height
            }
        }
    }

    /**
     * Fills [positions] with six corners per rectangle of the labels, and returns their number. Call
     * it after [buildItems], and draw the labels on top.
     */
    public fun buildLabels(nowMillis: Int, sizePixels: Float, iconScale: Float = 1f): Int {
        val labels = scene.labels ?: return 0
        labels.build(scene, nowMillis, sizePixels, iconScale)
        val quads = labels.quads
        val icons = scene.icons
        reserve(quads.size / ItemLabels.QUAD_SIZE)
        for (quad in 0 until labels.quadCount) {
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
            colors.fill(toArgb(quads[at + 7]), quad * CORNERS, (quad + 1) * CORNERS)
        }
        clearFrom(labels.quadCount)
        return labels.quadCount
    }

    private fun addArrow(index: Int, record: Int, placement: ScreenPlacement, sizePixels: Float) {
        val records = scene.items.records
        val velocityX = Float.fromBits(records[record + MovingItems.VELOCITY_X])
        val velocityY = Float.fromBits(records[record + MovingItems.VELOCITY_Y])
        val speed = sqrt(velocityX * velocityX + velocityY * velocityY)
        val upX = if (speed > 0f) velocityX / speed * sizePixels else 0f
        val upY = if (speed > 0f) velocityY / speed * sizePixels else sizePixels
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
        if (positions.size != count * FLOATS) {
            positions = FloatArray(count * FLOATS)
            iconPlaces = FloatArray(count * FLOATS)
            colors = IntArray(count * CORNERS)
        }
    }

    private fun clearFrom(count: Int) = positions.fill(0f, count * FLOATS)

    /** Skia wants blue first in memory, and records keep red first. */
    private fun toArgb(color: Int): Int =
        (color and 0xFF00FF00.toInt()) or (color and 0xFF shl 16) or (color shr 16 and 0xFF)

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

    private companion object {
        const val CORNERS = 6

        /** The two triangles of a four-corner strip. */
        val STRIP_CORNERS = intArrayOf(0, 1, 2, 2, 1, 3)
        const val FLOATS = 12
    }
}
