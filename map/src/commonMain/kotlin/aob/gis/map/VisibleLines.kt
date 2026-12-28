package aob.gis.map

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The segments of a [LineLayer] that are worth drawing. Zoomed out, most segments of a coastline are
 * shorter than a pixel, and zoomed in, most are off the screen. Phones need long for so many.
 *
 * Neighbours are joined as long as the line stays within [TOLERANCE] of its place. The choice covers
 * more than the screen, so it is made again only after the map has moved or zoomed for a while.
 */
internal class VisibleLines(private val layer: LineLayer) {
    /** In the layout of [LineLayer.segments]. */
    var segments = IntArray(0)
        private set
    var count = 0
        private set

    /** Keeps its memory between two choices. */
    private var room = IntArray(0)

    // What the last choice was made for.
    private var version = 0
    private var bend = 0.0
    private var metresPerPixel = 0.0
    private var centerX = 0.0
    private var centerY = 0.0

    /** Half the width and height of the area, in grid units. */
    private var reachX = 0.0
    private var reachY = 0.0

    // The same centre in whole units.
    private var originX = 0
    private var originY = 0

    /** Returns true if there is a new choice to upload. */
    fun refresh(view: MapView, grid: WorldGrid): Boolean {
        val units = view.metresPerPixel * grid.unitsPerMetre
        var needX = (view.width / 2.0 + layer.widthPixels) * units
        var needY = (view.height / 2.0 + layer.widthPixels) * units
        if (view.isGlobe) {
            needX = 0.0
            needY = view.globeReach / GlobeCamera.RADIANS_PER_UNIT
        }
        val x = grid.toUnitsX(view.centerX)
        val y = grid.toUnitsY(view.centerY)
        val isBending = view.isGlobe && view.globeBend < 1
        val isUsable = version == layer.version && bend == (if (isBending) 0.5 else view.globeBend) &&
            (isBending || view.metresPerPixel in metresPerPixel / 2..metresPerPixel * 2 &&
                abs(x - centerX) + needX <= reachX && abs(y - centerY) + needY <= reachY)
        if (isUsable) return false
        version = layer.version
        bend = if (isBending) 0.5 else view.globeBend
        if (isBending) {
            // Unfolding takes a second, and flat maps stretch some places a lot.
            segments = layer.segments
            count = layer.segmentCount
            return true
        }
        metresPerPixel = view.metresPerPixel
        centerX = x
        centerY = y
        originX = WorldGrid.wrap(x)
        originY = WorldGrid.wrap(y)
        // All longitudes come close to each other at a pole, so the globe only leaves out latitudes.
        reachX = if (view.isGlobe) Double.POSITIVE_INFINITY else needX * AREA
        reachY = needY * AREA
        // A straight piece on the ball leaves its place by a square of its length.
        val longest = if (view.isGlobe) {
            sqrt(8 * TOLERANCE / view.globeRadius) / GlobeCamera.RADIANS_PER_UNIT
        } else {
            minOf(LONGEST_PIXELS * units, WorldGrid.RANGE / 8)
        }
        choose(TOLERANCE * units, longest)
        return true
    }

    private fun choose(tolerance: Double, longest: Double) {
        val all = layer.segments
        val end = layer.segmentCount * 4
        count = 0
        var at = 0
        while (at < end) {
            // One piece begins here. Places are measured from its start.
            val startX = all[at]
            val startY = all[at + 1]
            var x = 0.0
            var y = 0.0
            var farthest = 0.0
            // The directions in which a straight piece passes all points so far closely enough.
            var hasLimits = false
            var leftX = 0.0
            var leftY = 0.0
            var rightX = 0.0
            var rightY = 0.0
            var next = at
            while (next < end) {
                if (next > at && (all[next] != all[next - 2] || all[next + 1] != all[next - 1])) break
                val newX = x + (all[next + 2] - all[next])
                val newY = y + (all[next + 3] - all[next + 1])
                val distance = sqrt(newX * newX + newY * newY)
                if (next > at) {
                    if (distance > longest || distance < farthest - tolerance) break
                    if (hasLimits && (leftX * newY - leftY * newX > 0 || rightX * newY - rightY * newX < 0)) break
                }
                if (distance > tolerance) {
                    val aside = tolerance / distance
                    val newLeftX = newX - newY * aside
                    val newLeftY = newY + newX * aside
                    val newRightX = newX + newY * aside
                    val newRightY = newY - newX * aside
                    if (!hasLimits || leftX * newLeftY - leftY * newLeftX < 0) {
                        leftX = newLeftX
                        leftY = newLeftY
                    }
                    if (!hasLimits || rightX * newRightY - rightY * newRightX > 0) {
                        rightX = newRightX
                        rightY = newRightY
                    }
                    hasLimits = true
                }
                x = newX
                y = newY
                farthest = maxOf(farthest, distance)
                next += 4
            }
            add(startX, startY, x, y)
            at = next
        }
        segments = room
    }

    private fun add(startX: Int, startY: Int, wayX: Double, wayY: Double) {
        // The differences may overflow, which picks the nearest copy of the world.
        val x = (startX - originX).toDouble()
        val y = (startY - originY).toDouble()
        if (minOf(x, x + wayX) > reachX || maxOf(x, x + wayX) < -reachX) return
        if (minOf(y, y + wayY) > reachY || maxOf(y, y + wayY) < -reachY) return
        val at = count++ * 4
        if (at == room.size) room = room.copyOf(maxOf(1024, at * 2))
        room[at] = startX
        room[at + 1] = startY
        room[at + 2] = startX + wayX.toInt()
        room[at + 3] = startY + wayY.toInt()
    }

    private companion object {
        /** Pixels. It can double until the next choice. */
        const val TOLERANCE = 0.25

        /** Longer pieces would have too few digits on the graphics card. */
        const val LONGEST_PIXELS = 2048.0

        /** Width and height of the area, in screens. */
        const val AREA = 1.5
    }
}
