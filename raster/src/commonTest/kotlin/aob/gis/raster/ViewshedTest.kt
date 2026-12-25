package aob.gis.raster

import aob.gis.map.PixelImage
import aob.gis.projection.Geodesic
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration

/** Profiles, lines of sight and viewsheds on made-up land, where the right answers are known. */
class ViewshedTest {
    /** At the equator, where the heights of a file with 121 rows are 928 m apart to the east. */
    private val step = Geodesic.between(10.0, 0.5, 10 + 1 / 120.0, 0.5).distance

    /** The sea from longitude 10 to 11, with a wall of 100 m from north to south at column 60. */
    private val wall = openDted(dted(10, 0) { column, _ -> if (column == 60) 100 else 0 })

    private fun profile(terrain: DtedSource, vararg points: Double) = await { TerrainProfile.of(terrain, points) }

    private fun viewshed(
        terrain: DtedSource, longitude: Double, latitude: Double, height: Double, radius: Double,
        refraction: Refraction = Refraction.LIGHT,
    ) = await { Viewshed.of(terrain, longitude, latitude, height, radius, refraction, Duration.INFINITE) }

    @Test
    fun aProfileFollowsTheGround() {
        val slope = openDted(dted(10, 0) { column, _ -> column * 10 })
        val there = profile(slope, 10.0, 0.5, 11.0, 0.5)
        assertEquals(120 * step, there.length, 1.0)
        assertEquals(0.0..1200.0, there.range)
        assertEquals(1200.0, there.climb, 0.1)
        assertEquals(0.0, there.descent, 0.1)
        for (i in 0 until there.size) assertEquals(there.distances[i] / step * 10, there.heights[i].toDouble(), 0.1)

        val back = profile(slope, 10.0, 0.5, 10.5, 0.5, 10.0, 0.6)
        assertEquals(600.0, back.climb, 0.1)
        assertEquals(600.0, back.descent, 0.1)
        assertEquals(listOf(10.0, 0.6), back.places.takeLast(2))
        assertFailsWith<IllegalArgumentException> { back.lineOfSight(2.0, 0.0) }
    }

    @Test
    fun manyHeightsAtOnceAreTheSameAsSingleOnes() {
        val terrain = openDted(
            dted(179, 10, columns = 61) { column, row -> column * 7 % 50 + row }, dted(-180, 10) { column, row -> 200 + column + row },
            dted(-180, 11) { _, _ -> 900 },
        )
        val places = doubleArrayOf(179.33, 10.7, 180.0, 10.5, -180.0, 10.25, -179.61, 10.999, -179.5, 11.0, -179.2, 11.4, 20.0, 5.0, Double.NaN, 1.0)
        val all = await { terrain.heightsAt(places) }
        for (i in all.indices) {
            val one = await { terrain.heightAt(places[2 * i], places[2 * i + 1]) }
            assertEquals(one ?: Double.NaN, all[i].toDouble())
        }
        assertEquals(listOf(false, false, false, false, false, false, true, true), all.map { it.isNaN() })
    }

    @Test
    fun aWallHidesWhatIsBehindIt() {
        // 10 columns to the wall, and 20 to the target.
        val line = assertNotNull(profile(wall, 10 + 50 / 120.0, 0.5, 10 + 70 / 120.0, 0.5).lineOfSight(20.0, 0.0))
        assertEquals(Sight.HIDDEN, line.sight)
        val drop = (10 * step) * (10 * step) / (2 * 6_371_008.8 * 7 / 6)
        // Twice as far, the line rises twice as much, and the ground has dropped four times as far.
        // The steps of the profile can miss the top of the wall by an eighth of a column.
        assertEquals(20 + 2 * (80 - drop) + 4 * drop, line.neededHeight, 25.0)
        assertTrue(line.clearance < -80)
        assertEquals(10 * step, profile(wall, 10 + 50 / 120.0, 0.5, 10 + 70 / 120.0, 0.5).distances[line.narrowest], step / 8)
        val higher = assertNotNull(profile(wall, 10 + 50 / 120.0, 0.5, 10 + 70 / 120.0, 0.5).lineOfSight(20.0, line.neededHeight + 0.01))
        assertEquals(Sight.VISIBLE, higher.sight)
        assertEquals(0.0, higher.clearance, 0.02)
        assertEquals(Sight.VISIBLE, higher.ground[1])
        assertEquals(Sight.HIDDEN, higher.ground.last())
    }

    @Test
    fun theHorizonIsWhereTheEarthBendsAway() {
        val sea = openDted(dted(10, 0) { _, _ -> 0 })
        for (refraction in listOf(Refraction.LIGHT, Refraction.RADAR)) {
            val horizon = sqrt(2 * 6_371_008.8 * refraction.earthFactor * 30)
            val view = assertNotNull(viewshed(sea, 10.5, 0.5, 30.0, 40_000.0, refraction))
            for (bearing in 0 until 360 step 15) {
                val near = destination(10.5, 0.5, bearing.toDouble(), horizon - 1500)
                val far = destination(10.5, 0.5, bearing.toDouble(), horizon + 2000)
                assertEquals(Sight.VISIBLE, view.sight(near[0], near[1]), "$bearing")
                assertEquals(Sight.HIDDEN, view.sight(far[0], far[1]), "$bearing")
                // From twice the distance, a ship as high as the observer is seen just above the horizon.
                val ship = destination(10.5, 0.5, bearing.toDouble(), 2 * horizon - 2000)
                if (2 * horizon < 40_000) assertEquals(Sight.VISIBLE, view.sight(ship[0], ship[1], 31.0), "$bearing")
            }
        }
    }

    @Test
    fun aViewshedAgreesWithTheLineOfSight() {
        val view = assertNotNull(viewshed(wall, 10 + 50 / 120.0, 0.5, 20.0, 30_000.0))
        assertEquals(20.0, view.observerHeight)
        val far = destination(view.longitude, view.latitude, 90.0, 20 * view.cellSize)
        val line = assertNotNull(profile(wall, view.longitude, view.latitude, far[0], far[1]).lineOfSight(20.0, 0.0))
        assertEquals(line.neededHeight, assertNotNull(view.neededHeight(far[0], far[1])), 25.0)
        assertEquals(Sight.HIDDEN, view.sight(far[0], far[1], line.neededHeight - 25))
        assertEquals(Sight.VISIBLE, view.sight(far[0], far[1], line.neededHeight + 25))
        val west = destination(view.longitude, view.latitude, 270.0, 10_000.0)
        assertEquals(0.0, view.neededHeight(west[0], west[1]))
        val outside = destination(view.longitude, view.latitude, 270.0, 31_000.0)
        assertNull(view.neededHeight(outside[0], outside[1]))
        assertEquals(Sight.UNKNOWN, view.sight(outside[0], outside[1]))
        val all = Sight.entries.sumOf { view.area(it) }
        assertEquals(kotlin.math.PI * 9e8, all, 3e7)
    }

    @Test
    fun missingHeightsMakeTheAnswerUnknown() {
        val gap = openDted(dted(10, 0) { column, _ -> if (column in 60..62) null else if (column == 70) 500 else 0 })
        val start = 10 + 55 / 120.0
        val beyond = assertNotNull(profile(gap, start, 0.5, 10 + 66 / 120.0, 0.5).lineOfSight(50.0, 0.0))
        assertEquals(Sight.UNKNOWN, beyond.sight)
        val hidden = assertNotNull(profile(gap, start, 0.5, 10 + 75 / 120.0, 0.5).lineOfSight(50.0, 0.0))
        assertEquals(Sight.HIDDEN, hidden.sight)
        assertNull(profile(gap, start, 0.5, 10 + 61 / 120.0, 0.5).lineOfSight(50.0, 0.0))

        val view = assertNotNull(viewshed(gap, start, 0.5, 50.0, 30_000.0))
        assertEquals(Sight.VISIBLE, view.sight(10 + 57 / 120.0, 0.5))
        assertEquals(Sight.UNKNOWN, view.sight(10 + 61 / 120.0, 0.5))
        assertNull(view.neededHeight(10 + 61 / 120.0, 0.5))
        assertEquals(Sight.UNKNOWN, view.sight(10 + 66 / 120.0, 0.5))
        assertEquals(Sight.HIDDEN, view.sight(10 + 75 / 120.0, 0.5))
        assertNull(viewshed(gap, 10 + 61 / 120.0, 0.5, 50.0, 30_000.0))
        assertNull(viewshed(gap, 40.0, 0.5, 50.0, 30_000.0))
    }

    @Test
    fun worksAtTheDateLineAndNearAPole() {
        val flat = openDted(dted(179, 0) { _, _ -> 10 }, dted(-180, 0) { _, _ -> 10 })
        val view = assertNotNull(viewshed(flat, 180.0, 0.5, 2000.0, 30_000.0))
        assertEquals(0.0, view.area(Sight.UNKNOWN) + view.area(Sight.HIDDEN))
        val north = openDted(*Array(12) { dted(it, 89, columns = 21) { _, _ -> 10 } })
        val cold = assertNotNull(viewshed(north, 6.0, 89.5, 2000.0, 3_000.0))
        assertEquals(0.0, cold.area(Sight.UNKNOWN) + cold.area(Sight.HIDDEN))
    }

    @Test
    fun aFixedAntennaCoversASector() {
        val flat = openDted(dted(10, 0) { _, _ -> 0 })
        val view = assertNotNull(viewshed(flat, 10.5, 0.5, 5000.0, 30_000.0))
        for ((bearing, width) in listOf(0.0 to 90.0, 350.0 to 40.0, -90.0 to 180.0, 200.0 to 300.0)) {
            val sector = view.within(AntennaBeam.fixed(bearing, width))
            for (turn in 5..355 step 10) {
                val place = destination(10.5, 0.5, turn.toDouble(), 25_000.0)
                val aside = abs((turn - bearing).mod(360.0).let { if (it > 180) it - 360 else it })
                // At this distance, a cell is 2 degrees wide.
                if (abs(aside - width / 2) < 2) continue
                val isCovered = aside < width / 2
                assertEquals(if (isCovered) Sight.VISIBLE else Sight.UNKNOWN, sector.sight(place[0], place[1]), "$bearing $width $turn")
                assertEquals(isCovered, sector.neededHeight(place[0], place[1]) != null)
                assertEquals(isCovered, sector.beamTop(place[0], place[1]) != null)
            }
            assertEquals(kotlin.math.PI * 9e8 * width / 360, sector.area(Sight.VISIBLE), 6e7)
            assertEquals(0.0, sector.area(Sight.HIDDEN) + sector.area(Sight.UNKNOWN))
        }
        // The beam before is forgotten, so an antenna can be turned as often as needed.
        val turned = view.within(AntennaBeam.fixed(0.0, 10.0)).within(AntennaBeam.rotating())
        assertEquals(view.area(Sight.VISIBLE), turned.area(Sight.VISIBLE))
    }

    @Test
    fun aBeamHasALowerAndAnUpperEdge() {
        val flat = openDted(dted(10, 0) { _, _ -> 50 })
        val refraction = Refraction.RADAR
        val view = assertNotNull(viewshed(flat, 10.5, 0.5, 20.0, 30_000.0, refraction)).within(AntennaBeam.rotating(0.0, 30.0))
        for (cells in listOf(1, 5, 25)) {
            val distance = cells * view.cellSize
            val place = destination(10.5, 0.5, 90.0, distance)
            // The ground curves away below a level beam.
            val low = 20 + distance * distance / (2 * 6_371_008.8 * 4 / 3)
            val high = low + distance / sqrt(3.0)
            assertEquals(low, assertNotNull(view.neededHeight(place[0], place[1])), 0.01)
            assertEquals(high, assertNotNull(view.beamTop(place[0], place[1])), 0.01)
            assertEquals(Sight.HIDDEN, view.sight(place[0], place[1], low - 0.1))
            assertEquals(Sight.VISIBLE, view.sight(place[0], place[1], low + 0.1))
            assertEquals(Sight.VISIBLE, view.sight(place[0], place[1], high - 0.1))
            assertEquals(Sight.HIDDEN, view.sight(place[0], place[1], high + 0.1))
        }
        assertEquals(Sight.HIDDEN, view.sight(10.5, 0.5, 1000.0), "right above the antenna")
        val hole = view.area(Sight.HIDDEN, 5000.0)
        assertEquals(kotlin.math.PI * 3 * 4980.0 * 4980, hole, hole * 0.1)
    }

    @Test
    fun theLandStillHidesWhatIsInTheBeam() {
        val view = assertNotNull(viewshed(wall, 10 + 50 / 120.0, 0.5, 20.0, 30_000.0))
        val beam = view.within(AntennaBeam.fixed(90.0, 60.0, lowest = 0.0, highest = 45.0))
        val behind = destination(view.longitude, view.latitude, 90.0, 20 * view.cellSize)
        val needed = assertNotNull(view.neededHeight(behind[0], behind[1]))
        assertTrue(needed > 100)
        assertEquals(needed, beam.neededHeight(behind[0], behind[1]), "the wall is higher than the lower edge")
        assertEquals(Sight.HIDDEN, beam.sight(behind[0], behind[1], needed - 1))
        assertEquals(Sight.VISIBLE, beam.sight(behind[0], behind[1], needed + 1))

        val gap = openDted(dted(10, 0) { column, _ -> if (column in 60..62) null else 0 })
        val unsure = assertNotNull(viewshed(gap, 10 + 55 / 120.0, 0.5, 50.0, 30_000.0)).within(AntennaBeam.rotating(lowest = 0.0))
        assertEquals(Sight.UNKNOWN, unsure.sight(10 + 61 / 120.0, 0.5, 200.0))
        assertEquals(Sight.UNKNOWN, unsure.sight(10 + 66 / 120.0, 0.5, 200.0))
        assertEquals(Sight.HIDDEN, unsure.sight(10 + 66 / 120.0, 0.5, 1.0), "below the beam, whatever the land is like")
    }

    @Test
    fun altitudesCanBeAboveTheSea() {
        // The land is 300 m high to the west of column 60, and 0 m to the east.
        val step = openDted(dted(10, 0) { column, _ -> if (column < 60) 300 else 0 })
        val view = assertNotNull(viewshed(step, 10.5, 0.5, 1000.0, 30_000.0))
        val west = destination(10.5, 0.5, 270.0, 15_000.0)
        val east = destination(10.5, 0.5, 90.0, 15_000.0)
        assertEquals(Sight.HIDDEN, view.sight(west[0], west[1], 200.0, HeightReference.SEA), "inside the land")
        assertEquals(Sight.VISIBLE, view.sight(west[0], west[1], 400.0, HeightReference.SEA))
        assertEquals(Sight.VISIBLE, view.sight(west[0], west[1], 200.0))
        assertEquals(Sight.VISIBLE, view.sight(east[0], east[1], 200.0, HeightReference.SEA))
        // The beam ends at the same height for both, whatever they are measured from.
        val beam = view.within(AntennaBeam.rotating(highest = 0.0))
        val top = assertNotNull(beam.beamTop(west[0], west[1]))
        assertEquals(Sight.VISIBLE, beam.sight(west[0], west[1], top + 299, HeightReference.SEA))
        assertEquals(Sight.HIDDEN, beam.sight(west[0], west[1], top + 301, HeightReference.SEA))
        val sector = view.within(AntennaBeam.fixed(90.0, 60.0))
        assertEquals(Sight.UNKNOWN, sector.sight(west[0], west[1], 200.0, HeightReference.SEA), "beside the beam")
        val half = kotlin.math.PI * 4.5e8
        assertEquals(half, view.area(Sight.HIDDEN, 200.0, HeightReference.SEA), half * 0.1)
        val gap = openDted(dted(10, 0) { column, _ -> if (column in 60..62) null else 0 })
        val unsure = assertNotNull(viewshed(gap, 10 + 55 / 120.0, 0.5, 50.0, 30_000.0))
        assertEquals(Sight.UNKNOWN, unsure.sight(10 + 61 / 120.0, 0.5, 200.0, HeightReference.SEA))
    }

    @Test
    fun aPictureShowsTheLowestTargetOfSeveral() {
        val view = assertNotNull(viewshed(wall, 10 + 50 / 120.0, 0.5, 20.0, 30_000.0))
        val behind = destination(view.longitude, view.latitude, 90.0, 20 * view.cellSize)
        val needed = assertNotNull(view.neededHeight(behind[0], behind[1]))
        val low = ViewshedTarget(0.0, 0xFF0000, 1f)
        val high = ViewshedTarget(needed + 1, 0x0000FF, 1f)
        val style = ViewshedStyle(hiddenRgb = 0x00FF00, hiddenOpacity = 1f)
        fun color(targets: List<ViewshedTarget>, east: Int): Int {
            val image = await { view.picture(targets, style = style).load(0, 0, 0) } as PixelImage
            return image.pixels[view.reach * image.width + view.reach + east]
        }
        // The lowest byte is red.
        for (targets in listOf(listOf(low, high), listOf(high, low))) {
            assertEquals(0xFF0000FF.toInt(), color(targets, -5))
            assertEquals(0xFFFF0000.toInt(), color(targets, 20))
        }
        assertEquals(0xFF00FF00.toInt(), color(listOf(low), 20))
        assertFailsWith<IllegalArgumentException> { view.picture(emptyList()) }
    }

    @Test
    fun fewerCellsAreCoarser() {
        val start = 10 + 50 / 120.0
        val exact = assertNotNull(viewshed(wall, start, 0.5, 20.0, 30_000.0))
        val coarse = assertNotNull(await { Viewshed.of(wall, start, 0.5, 20.0, 30_000.0, maxCells = 15) })
        assertEquals(2000.0, coarse.cellSize)
        assertTrue(exact.cellSize < 1000)
        // An average makes the narrow wall lower, but it still hides what is behind it.
        for (view in listOf(exact, coarse)) for ((bearing, sight) in listOf(90.0 to Sight.HIDDEN, 270.0 to Sight.VISIBLE)) {
            val place = destination(start, 0.5, bearing, 14_000.0)
            assertEquals(sight, view.sight(place[0], place[1]), "$bearing")
        }
        assertFailsWith<IllegalArgumentException> { await { Viewshed.of(wall, start, 0.5, 20.0, 30_000.0, maxCells = 0) } }
    }

    @Test
    fun aBeamMustMakeSense() {
        assertFailsWith<IllegalArgumentException> { AntennaBeam.fixed(0.0, 0.0) }
        assertFailsWith<IllegalArgumentException> { AntennaBeam.fixed(0.0, 361.0) }
        assertFailsWith<IllegalArgumentException> { AntennaBeam.fixed(Double.NaN, 10.0) }
        assertFailsWith<IllegalArgumentException> { AntennaBeam.rotating(30.0, 10.0) }
        assertFailsWith<IllegalArgumentException> { AntennaBeam.rotating(-91.0, 10.0) }
    }

    @Test
    fun aPictureShowsEachCell() {
        val view = assertNotNull(viewshed(wall, 10 + 50 / 120.0, 0.5, 20.0, 30_000.0))
        val style = ViewshedStyle(visibleRgb = 0x00FF00, visibleOpacity = 1f, hiddenRgb = 0xFF0000, hiddenOpacity = 0.5f)
        val picture = view.picture(style = style)
        assertEquals(0, picture.grid.maxZoom)
        val image = await { picture.load(0, 0, 0) } as PixelImage
        fun pixel(east: Int, north: Int) = image.pixels[(view.reach - north) * image.width + view.reach + east]
        assertEquals(0xFF00FF00.toInt(), pixel(0, 0))
        assertEquals(0xFF00FF00.toInt(), pixel(-5, 0))
        assertEquals(0x80000080.toInt(), pixel(20, 0))
        assertEquals(0, pixel(view.reach, view.reach))

        val west = await { view.within(AntennaBeam.fixed(270.0, 90.0)).picture(style = style).load(0, 0, 0) } as PixelImage
        assertEquals(0xFF00FF00.toInt(), west.pixels[view.reach * west.width + view.reach - 5])
        assertEquals(0, west.pixels[view.reach * west.width + view.reach + 20])
    }

    @Test
    fun aLargePictureIsMadeSmaller() {
        // 300 cells to each side need three levels.
        val fine = openDted(dted(10, 0, columns = 1201, rows = 1201) { _, _ -> 0 })
        val view = assertNotNull(viewshed(fine, 10.5, 0.5, 5000.0, 28_000.0))
        val picture = view.picture(style = ViewshedStyle(visibleOpacity = 1f))
        assertEquals(2, picture.grid.maxZoom)
        for (zoom in 0..2) {
            val image = await { picture.load(zoom, 0, 0) } as PixelImage
            val middle = view.reach shr (2 - zoom)
            if (middle < 256) assertEquals(0xFF, image.pixels[middle * 256 + middle] ushr 24, "zoom $zoom")
            assertTrue(abs(image.pixels[0]) == 0)
        }
    }
}
