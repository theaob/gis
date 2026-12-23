package aob.gis.map

import kotlin.math.floor

/**
 * Works out on the processor where items are on the screen, exactly as the item shader does.
 * It is valid until the view, the projection or the time changes.
 */
internal class ScreenPlacement(scene: MapScene, private val nowMillis: Int) {
    private val records = scene.items.records
    private val clustering = scene.clustering
    private val unitsX = scene.grid.toUnitsX(scene.view.centerX)
    private val unitsY = scene.grid.toUnitsY(scene.view.centerY)
    val centerX: Int = floor(unitsX).toLong().toInt()
    val centerY: Int = floor(unitsY).toLong().toInt()
    val fractionX: Float = (unitsX - floor(unitsX)).toFloat()
    val fractionY: Float = (unitsY - floor(unitsY)).toFloat()

    /** Pixels per grid unit. */
    val scale: Float = (1.0 / (scene.view.metresPerPixel * scene.grid.unitsPerMetre)).toFloat()
    private val halfWidth = scene.view.width / 2f
    private val halfHeight = scene.view.height / 2f

    /** Pixels from the left of the screen to a place on the grid, on the nearest copy of the world. */
    fun pixelX(units: Int): Float = halfWidth + ((units - centerX).toFloat() - fractionX) * scale

    /** Pixels from the top. The world does not repeat in this direction. */
    fun pixelY(units: Int): Float {
        val near = units - centerY
        val difference = if ((near >= 0) == (units >= centerY)) near.toFloat() else units.toFloat() - centerY.toFloat()
        return halfHeight - (difference - fractionY) * scale
    }

    /** Position in pixels from the top left, after [locate]. */
    var x = 0f
        private set
    var y = 0f
        private set

    /**
     * Finds a drawn item. Returns false if it is hidden, part of a group, or off the
     * screen by more than [margin] pixels.
     */
    fun locate(item: Int, margin: Float): Boolean {
        if (clustering != null && clustering.groupOf(item) >= 0) return false
        return locateRecord(records, item * MovingItems.RECORD_SIZE, margin)
    }

    /** The same for a copy of an item's record, whether it is in a group or not. */
    fun locateRecord(records: IntArray, record: Int, margin: Float): Boolean {
        if (records[record + MovingItems.COLOR] == 0) return false
        val seconds = MovingItems.predictedSeconds(records[record + MovingItems.TIME], nowMillis)
        val velocityX = Float.fromBits(records[record + MovingItems.VELOCITY_X])
        val velocityY = Float.fromBits(records[record + MovingItems.VELOCITY_Y])
        val fromCenterX = ((records[record + MovingItems.X] - centerX).toFloat() - fractionX + velocityX * seconds) * scale
        val fromCenterY = ((records[record + MovingItems.Y] - centerY).toFloat() - fractionY + velocityY * seconds) * scale
        x = halfWidth + fromCenterX
        y = halfHeight - fromCenterY
        return x >= -margin && x <= 2 * halfWidth + margin && y >= -margin && y <= 2 * halfHeight + margin
    }
}
