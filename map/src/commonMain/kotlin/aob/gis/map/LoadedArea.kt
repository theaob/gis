package aob.gis.map

import aob.gis.geometry.Bounds

/**
 * Makes an area in degrees larger on each side, by [share] of its width and height. For a layer that loads
 * the [visible part][MapView.visibleArea] of the world, so that short ways load nothing. The result can
 * reach past longitude 180.
 */
public fun Bounds.withRoom(share: Double): Bounds {
    val acrossRoom = width * share
    val upRoom = height * share
    val south = maxOf(minY - upRoom, -90.0)
    val north = minOf(maxY + upRoom, 90.0)
    if (width + 2 * acrossRoom >= 360) return Bounds(-180.0, south, 180.0, north)
    val west = (minX - acrossRoom).let { if (it < -180) it + 360 else it }
    return Bounds(west, south, west + width + 2 * acrossRoom, north)
}

/** True if all of [other] is inside. Both are in degrees, and both can reach past longitude 180. */
public fun Bounds.coversPlaces(other: Bounds): Boolean {
    if (other.minY < minY || other.maxY > maxY) return false
    return width >= 360 || listOf(-360, 0, 360).any { other.minX + it >= minX && other.maxX + it <= maxX }
}
