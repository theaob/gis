package aob.gis.map

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * Does on the processor what the shaders of [MapRenderer] do on the graphics card, for drawing
 * libraries that only accept finished shapes, such as Skia. Shapes off the screen are left out.
 */
public class MeshBuilder(private val scene: MapScene) {
    /** `x, y` in pixels, from the top left. The use depends on the last call. */
    public var positions: FloatArray = FloatArray(0)
        private set

    /** One `0xAARRGGBB` colour per corner, after [buildItems]. */
    public var colors: IntArray = IntArray(0)
        private set

    /** Fills [positions] with six corners (two triangles) per item, and returns the item count. */
    public fun buildItems(nowMillis: Int, sizePixels: Float): Int {
        val items = scene.items
        val records = items.records
        // Skia takes whole arrays, so unused room at the end is filled with empty triangles.
        if (positions.size != items.capacity * FLOATS_PER_ITEM) positions = FloatArray(items.capacity * FLOATS_PER_ITEM)
        if (colors.size != items.capacity * CORNERS_PER_ITEM) colors = IntArray(items.capacity * CORNERS_PER_ITEM)
        val view = scene.view
        val scale = (1.0 / (view.metresPerPixel * scene.grid.unitsPerMetre)).toFloat()
        val center = Center()
        val halfWidth = view.width / 2f
        val halfHeight = view.height / 2f
        val limitX = halfWidth + sizePixels
        val limitY = halfHeight + sizePixels
        var count = 0
        for (item in 0 until items.capacity) {
            val record = item * MovingItems.RECORD_SIZE
            val color = records[record + MovingItems.COLOR]
            if (color == 0) continue
            val velocityX = Float.fromBits(records[record + MovingItems.VELOCITY_X])
            val velocityY = Float.fromBits(records[record + MovingItems.VELOCITY_Y])
            val seconds = ((nowMillis - records[record + MovingItems.TIME]) * 0.001f)
                .coerceIn(0f, MovingItems.MAX_PREDICTION_SECONDS)
            val x = ((records[record + MovingItems.X] - center.x).toFloat() - center.fractionX + velocityX * seconds) * scale
            val y = ((records[record + MovingItems.Y] - center.y).toFloat() - center.fractionY + velocityY * seconds) * scale
            if (x < -limitX || x > limitX || y < -limitY || y > limitY) continue

            val speed = sqrt(velocityX * velocityX + velocityY * velocityY)
            val upX = if (speed > 0f) velocityX / speed * sizePixels else 0f
            val upY = if (speed > 0f) velocityY / speed * sizePixels else sizePixels
            val centerX = halfWidth + x
            val centerY = halfHeight - y
            val tipX = centerX + upX * 0.5f
            val tipY = centerY - upY * 0.5f
            val notchX = centerX - upX * 0.25f
            val notchY = centerY + upY * 0.25f
            val backX = centerX - upX * 0.5f
            val backY = centerY + upY * 0.5f
            var at = count * FLOATS_PER_ITEM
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
            // Skia wants blue first in memory, and records keep red first.
            val argb = (color and 0xFF00FF00.toInt()) or (color and 0xFF shl 16) or (color shr 16 and 0xFF)
            colors.fill(argb, count * CORNERS_PER_ITEM, (count + 1) * CORNERS_PER_ITEM)
            count++
        }
        positions.fill(0f, count * FLOATS_PER_ITEM)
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
            val corners = FloatArray(shape.cellCount * FLOATS_PER_ITEM)
            val imageCorners = FloatArray(shape.cellCount * FLOATS_PER_ITEM)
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
        val center = Center()
        val levels = shape.zoom - picture.zoom
        val part = 1f / (1 shl levels)
        val partX = (shape.column - (picture.column shl levels)) * part
        val partY = (shape.row - (picture.row shl levels)) * part
        val cells = shape.cells
        var to = 0
        for (cell in 0 until shape.cellCount) {
            val at = cell * RasterTile.CELL_SIZE
            // The world repeats to the left and right, but not above the top and below the bottom.
            val hidden = abs(cells[at + 1].toDouble() - center.y) > WorldGrid.RANGE / 2
            val x = (cells[at] - center.x) - center.fractionX + shift
            val y = (cells[at + 1] - center.y) - center.fractionY.toDouble()
            for (corner in TRIANGLES) {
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

    /** Returns `x, y` of both ends of each segment of [layer] that may touch the screen. */
    public fun buildLines(layer: LineLayer): FloatArray {
        val view = scene.view
        val scale = (1.0 / (view.metresPerPixel * scene.grid.unitsPerMetre)).toFloat()
        val center = Center()
        val halfWidth = view.width / 2f
        val halfHeight = view.height / 2f
        val segments = layer.segments
        val result = FloatArray(layer.segmentCount * 4)
        var size = 0
        for (segment in 0 until layer.segmentCount) {
            val at = segment * 4
            val x0 = ((segments[at] - center.x).toFloat() - center.fractionX) * scale
            val y0 = ((segments[at + 1] - center.y).toFloat() - center.fractionY) * scale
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

    private inner class Center {
        private val unitsX = scene.grid.toUnitsX(scene.view.centerX)
        private val unitsY = scene.grid.toUnitsY(scene.view.centerY)
        val x = floor(unitsX).toLong().toInt()
        val y = floor(unitsY).toLong().toInt()
        val fractionX = (unitsX - floor(unitsX)).toFloat()
        val fractionY = (unitsY - floor(unitsY)).toFloat()
    }

    private companion object {
        /** Two triangles out of corners numbered as in a strip. */
        val TRIANGLES = intArrayOf(0, 1, 2, 1, 2, 3)
        const val CORNERS_PER_ITEM = 6
        const val FLOATS_PER_ITEM = 12
    }
}
