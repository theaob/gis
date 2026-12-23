package aob.gis.map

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

    /**
     * Fills [positions] with six corners (two triangles) per item, and returns the item count.
     *
     * With [MapScene.clustering], this leaves out the items in groups. Draw a marker for each group
     * on top, with the positions, sizes and colours that [ItemClustering] gives.
     */
    public fun buildItems(nowMillis: Int, sizePixels: Float): Int {
        val items = scene.items
        val clustering = scene.refreshClustering(nowMillis)
        val records = clustering?.singleRecords ?: items.records
        val recordCount = clustering?.singleCount ?: items.capacity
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
        for (item in 0 until recordCount) {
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
        const val CORNERS_PER_ITEM = 6
        const val FLOATS_PER_ITEM = 12
    }
}
