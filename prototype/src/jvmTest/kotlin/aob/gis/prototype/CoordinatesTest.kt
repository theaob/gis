package aob.gis.prototype

import aob.gis.coordinates.AngleStyle
import aob.gis.epsg.EpsgRegister
import aob.gis.epsg.load
import aob.gis.projection.Equirectangular
import aob.gis.projection.PolarStereographic
import aob.gis.projection.WebMercator
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CoordinatesTest {
    private val land = """{"type":"LineString","coordinates":[[0,0],[1,1]]}""".encodeToByteArray()
    private val demo = Demo(land, itemCount = 1, width = 800, height = 600)
    private val coordinates = demo.coordinates.also { it.loadRegister = { EpsgRegister.load() } }
    private val view = demo.scene.view

    private fun assertMiddle(longitude: Double, latitude: Double, near: Double = 1e-5) {
        val (x, y) = view.middle()
        assertTrue(abs(x - longitude) < near && abs(y - latitude) < near, "$x $y")
    }

    private fun row(name: String) = coordinates.rows().first { it.first == name }.second

    @Test
    fun twoNumbersAreReadAsByARegularExpression() {
        val pattern = Regex("(-?[0-9]+(?:[.,][0-9]+)?)(?:[;,]?\\s+|[;,])(-?[0-9]+(?:[.,][0-9]+)?)")
        val random = Random(1)
        repeat(200_000) {
            val text = List(random.nextInt(1, 9)) { listOf("1", "23", ".", ",", ",", ";", " ", " ", "-").random(random) }.joinToString("").trim()
            val expected = pattern.matchEntire(text)?.groupValues?.drop(1)?.map { it.replace(',', '.').toDouble() }
            assertEquals(expected, Coordinates.twoNumbers(text), text)
        }
    }

    @Test
    fun goesToPositionsInEveryNotation() {
        assertTrue(coordinates.goTo("41.0123, 29.0"))
        assertMiddle(29.0, 41.0123)
        assertEquals("Marked place", coordinates.subject)
        val mgrs = row("MGRS")
        val utm = row("UTM")

        view.showAll()
        assertTrue(coordinates.goTo(mgrs))
        assertMiddle(29.0, 41.0123, 2e-5)
        view.showAll()
        assertTrue(coordinates.goTo(utm))
        assertMiddle(29.0, 41.0123, 2e-5)

        assertTrue(coordinates.goTo("35T PF"))
        assertContains(coordinates.found, "100 km")
        assertFalse(coordinates.goTo("somewhere"))
        assertTrue(coordinates.problem.isNotEmpty())
    }

    @Test
    fun choosesAMapThatHasThePlace() {
        assertTrue(coordinates.goTo("88.5, 20"))
        assertIs<PolarStereographic>(view.projection)
        assertMiddle(20.0, 88.5, 1e-4)
        assertTrue(coordinates.goTo("-10, 20"))
        assertEquals(WebMercator, view.projection)
        assertMiddle(20.0, -10.0)
    }

    @Test
    fun thePointerComesFirst() {
        coordinates.goTo("41, 29")
        coordinates.pointAt(400.0, 300.0)
        assertEquals("Under the pointer", coordinates.subject)
        assertContains(row("WGS 84"), "29°")
        coordinates.pointAt(Double.NaN, Double.NaN)
        coordinates.clearMark()
        assertEquals("Middle of the map", coordinates.subject)
        coordinates.angles = AngleStyle.DEGREES
        assertContains(row("WGS 84"), "41.0")
    }

    @Test
    fun convertsToAnOldGridAndBack() {
        coordinates.goTo("41, 29")
        coordinates.choose(23035)
        assertTrue(coordinates.isShiftKnown)
        assertContains(coordinates.datumText, "European Datum 1950")
        val text = row("EPSG:23035")
        // The same place in UTM on WGS 84 is 668208, 4540684: about 80 m further west and 180 m further south.
        val (east, north) = Regex("[0-9.]+").findAll(text).map { it.value.toDouble() }.toList()
        assertTrue(east - 668208 in 30.0..150.0 && north - 4540684 in 100.0..250.0, text)

        view.showAll()
        assertTrue(coordinates.goTo("$east $north"), coordinates.problem)
        assertEquals("EPSG:23035", coordinates.found)
        assertMiddle(29.0, 41.0)
        // Small numbers are still degrees.
        assertTrue(coordinates.goTo("40, 30"))
        assertMiddle(30.0, 40.0)
        assertFalse(coordinates.goTo("99000000 99000000"))
    }

    @Test
    fun showsTheMapInTheChosenSystem() {
        coordinates.goTo("47, 8")
        coordinates.choose(2056)
        coordinates.showOnMap()
        assertEquals(Demo.OWN_PROJECTION, demo.projection)
        assertEquals("CH1903+ / LV95", view.projection.name)
        assertMiddle(8.0, 47.0)
        demo.feed.advance(16.0, 100.0)
        demo.changeProjection(0)
        assertEquals(WebMercator, view.projection)
        assertMiddle(8.0, 47.0)
        coordinates.choose(0)
        assertNull(coordinates.converter)
    }

    @Test
    fun findsSystems() {
        coordinates.goTo("41, 29")
        assertEquals(23035, coordinates.search("23035").first().code)
        assertTrue(coordinates.search("").isNotEmpty())
        assertTrue(coordinates.search("no such system").isEmpty())
    }

    @Test
    fun knowsTheSystemsOfMapFiles() {
        coordinates.register
        val feet = assertNotNull(coordinates.fileSystem(2263, 987000.0, 210000.0))
        assertEquals(0.3048, feet.metres, 1e-5)
        val old = assertNotNull(coordinates.fileSystem(4230, 29.0, 41.0))
        assertEquals(Equirectangular.METRES_PER_DEGREE, old.metres)
        // The corner of the file is given on its own datum, and the map needs it on WGS 84.
        val place = doubleArrayOf(29.0 * old.metres, 41.0 * old.metres)
        old.projection.inverse(place, 0, place, 0, 1)
        assertTrue(abs(place[0] - 29.0) in 1e-4..2e-3 && abs(place[1] - 41.0) in 1e-4..3e-3, place.joinToString())
        assertNull(coordinates.fileSystem(1, 0.0, 0.0))
    }

    @Test
    fun aNationalGridBendsIntoTheGlobeAndBack() {
        demo.globeMillis = 0
        for ((code, place) in listOf(2056 to "47, 8", 5254 to "41, 29", 2193 to "-41, 174", 3035 to "50, 12", 31982 to "-15, -50")) {
            coordinates.goTo(place)
            coordinates.choose(code)
            coordinates.showOnMap()
            val (longitude, latitude) = view.middle()
            demo.showsGlobe = true
            demo.scene.view.middle().let { assertTrue(abs(it[0] - longitude) < 0.1 && abs(it[1] - latitude) < 0.1, "$code ${it.joinToString()}") }
            coordinates.showOnMap()
            assertFalse(demo.showsGlobe, "$code")
            assertMiddle(longitude, latitude, 0.1)
            assertEquals(Demo.OWN_PROJECTION, demo.projection)
        }
    }

    @Test
    fun aGridFarAwayMovesTheMapThere() {
        coordinates.goTo("-15, -50")
        coordinates.choose(2056)
        coordinates.showOnMap()
        val (longitude, latitude) = view.middle()
        assertTrue(longitude in 5.0..11.0 && latitude in 45.0..48.0, "$longitude $latitude")
    }
}
