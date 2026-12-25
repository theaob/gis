package aob.gis.raster

import aob.gis.map.PixelImage
import aob.gis.projection.forward
import aob.gis.projection.inverse
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration

class JointViewshedTest {
    private val sea = openDted(dted(10, 0) { _, _ -> 0 })
    private val hills = openDted(dted(10, 0) { column, row -> column * 37 % 101 * 2 + row * 53 % 97 * 2 })

    private fun viewshed(terrain: DtedSource, longitude: Double, latitude: Double, height: Double = 1000.0, radius: Double = 20_000.0, cells: Int = 1500) =
        assertNotNull(await { Viewshed.of(terrain, longitude, latitude, height, radius, Refraction.LIGHT, Duration.INFINITE, cells) })

    private fun area(joint: JointViewshed, height: Double) = await { joint.area(height, HeightReference.GROUND, 400, Duration.INFINITE) }

    @Test
    fun landThatSeveralSeeCountsOnce() {
        val radius = 20_000.0
        val west = viewshed(sea, 10.4, 0.5)
        val apart = 15_000.0
        val there = destination(10.4, 0.5, 90.0, apart)
        val joint = JointViewshed(listOf(west, viewshed(sea, there[0], there[1])))
        val area = area(joint, 100.0)
        // Two circles and the lens where they overlap.
        val lens = 2 * radius * radius * acos(apart / 2 / radius) - apart / 2 * sqrt(4 * radius * radius - apart * apart)
        val circle = PI * radius * radius
        assertEquals(lens, area.seenBy[2], circle * 0.02)
        assertEquals(2 * circle - 2 * lens, area.seenBy[1], circle * 0.03)
        assertEquals(0.0, area.seenBy[0])
        assertEquals(0.0, area.unknown)
        assertEquals(area.total, area.seenByAtLeast(1))
        assertEquals(lens, area.seenByAtLeast(2), circle * 0.02)

        // Twice the same one sees no more than one, and those far apart don't change each other.
        val same = area(JointViewshed(listOf(west, west)), 100.0)
        assertEquals(area(JointViewshed(listOf(west)), 100.0).total, same.seenBy[2], 1.0)
        assertEquals(0.0, same.seenBy[1])
        val far = area(JointViewshed(listOf(viewshed(sea, 10.2, 0.2, radius = 10_000.0), viewshed(sea, 10.8, 0.8, radius = 5_000.0))), 100.0)
        assertEquals(0.0, far.seenBy[2])
        assertEquals(PI * (1e8 + 0.25e8), far.total, PI * 0.05e8)
    }

    @Test
    fun placesAnswerAsEachOneDoes() {
        val parts = listOf(
            viewshed(hills, 10.4, 0.5, 200.0), viewshed(hills, 10.6, 0.55, 250.0, 25_000.0, cells = 40),
            viewshed(hills, 10.5, 0.35, 200.0).within(AntennaBeam.fixed(20.0, 100.0)),
        )
        val joint = JointViewshed(parts)
        val seen = HashMap<Sight, Int>()
        val overlap = IntArray(4)
        for (i in 0 until 2000) {
            val longitude = 10.1 + i % 50 * 0.016
            val latitude = 0.1 + i / 50 * 0.02
            val each = parts.map { it.sight(longitude, latitude, 100.0) }
            val sight = joint.sight(longitude, latitude, 100.0)
            assertEquals(Sight.VISIBLE in each, sight == Sight.VISIBLE)
            if (sight == Sight.HIDDEN) assertTrue(Sight.HIDDEN in each)
            if (each.all { it == Sight.UNKNOWN }) assertEquals(Sight.UNKNOWN, sight)
            assertEquals(each.count { it == Sight.VISIBLE }, joint.count(longitude, latitude, 100.0))
            seen[sight] = (seen[sight] ?: 0) + 1
            overlap[joint.count(longitude, latitude, 100.0)]++
        }
        assertTrue(seen.size == 3 && overlap.all { it > 0 }, "$seen ${overlap.toList()}")
    }

    @Test
    fun missingHeightsAreNotHidden() {
        val gap = openDted(dted(10, 0) { column, _ -> if (column > 60) null else 0 })
        val joint = JointViewshed(listOf(viewshed(gap, 10.4, 0.5, 100.0), viewshed(gap, 10.45, 0.5, 100.0)))
        val area = area(joint, 1000.0)
        assertTrue(area.unknown > 0.1 * area.total && area.seenBy[2] > 0)
        assertEquals(Sight.UNKNOWN, joint.sight(10.55, 0.5, 1000.0))
    }

    @Test
    fun thePictureShowsWhatThePlacesSay() {
        val parts = listOf(viewshed(hills, 10.4, 0.5, 200.0), viewshed(hills, 10.6, 0.55, 250.0, 25_000.0), viewshed(hills, 10.5, 0.6, 200.0, 9_000.0))
        val joint = JointViewshed(parts)
        val low = ViewshedTarget(20.0, 0xFF0000, 0.5f)
        val high = ViewshedTarget(60.0, 0x0000FF, 0.5f)
        val style = ViewshedStyle(hiddenRgb = 0x00FF00, hiddenOpacity = 1f)
        for (showsOverlap in listOf(false, true)) {
            val picture = joint.picture(listOf(high, low), style = style, showsOverlap = showsOverlap)
            val grid = picture.grid
            val colors = HashMap<Int, Int>()
            var different = 0
            var total = 0
            for (column in 0 until (1 shl grid.maxZoom)) for (row in 0 until (1 shl grid.maxZoom)) {
                val image = await { picture.load(grid.maxZoom, column, row) } as PixelImage
                val bounds = grid.bounds(grid.maxZoom, column, row)
                for (y in 0 until image.height step 3) for (x in 0 until image.width step 3) {
                    val metres = doubleArrayOf(bounds.minX + (x + 0.5) * bounds.width / image.width, bounds.maxY - (y + 0.5) * bounds.height / image.height)
                    val place = grid.projection.inverse(metres)
                    val counts = listOf(20.0, 60.0).map { joint.count(place[0], place[1], it) }
                    val strength = { count: Int -> if (!showsOverlap || count == 1) 128 else if (count == 2) 191 else 223 }
                    // The lowest byte is red, and the highest is the opacity.
                    val expected = when {
                        counts[0] > 0 -> strength(counts[0]).let { (it shl 24) or it }
                        counts[1] > 0 -> strength(counts[1]).let { (it shl 24) or (it shl 16) }
                        joint.sight(place[0], place[1], 60.0) == Sight.HIDDEN -> 0xFF00FF00.toInt()
                        else -> 0
                    }
                    total++
                    if (image.pixels[y * image.width + x] != expected) different++
                    colors[expected] = (colors[expected] ?: 0) + 1
                }
            }
            // On the edge of a cell, rounding decides.
            assertTrue(different <= total / 500, "$different of $total")
            assertTrue(colors.size >= if (showsOverlap) 6 else 4, "$colors")
        }
        assertFailsWith<IllegalArgumentException> { joint.picture(emptyList()) }
        assertFailsWith<IllegalArgumentException> { JointViewshed(emptyList()) }
    }

    @Test
    fun theWholePictureFitsFarFromTheFirstOne() {
        val far = openDted(dted(10, 0) { _, _ -> 0 }, dted(50, 40) { _, _ -> 0 })
        val parts = listOf(viewshed(far, 10.5, 0.5), viewshed(far, 50.5, 40.5))
        val grid = JointViewshed(parts).picture(listOf(ViewshedTarget(100.0, 0xFF0000))).grid
        for (bearing in 0 until 360 step 15) {
            val (x, y) = grid.projection.forward(destination(50.5, 40.5, bearing.toDouble(), 20_000.0))
            assertTrue(x in grid.area.minX..grid.area.maxX && y in grid.area.minY..grid.area.maxY)
        }
    }
}
