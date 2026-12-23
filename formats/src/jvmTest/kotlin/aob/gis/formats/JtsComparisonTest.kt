package aob.gis.formats

import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.Geometry
import org.locationtech.jts.geom.GeometryFactory
import org.locationtech.jts.io.ByteOrderValues
import org.locationtech.jts.io.WKBReader
import org.locationtech.jts.io.WKBWriter
import org.locationtech.jts.io.WKTReader
import org.locationtech.jts.io.WKTWriter
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue

/** Exchanges random geometries with JTS in both directions. */
class JtsComparisonTest {
    private val random = Random(7)
    private val factory = GeometryFactory()

    private fun coordinate() = Coordinate(random.nextDouble(-180.0, 180.0), random.nextDouble(-90.0, 90.0))
    private fun point() = factory.createPoint(coordinate())
    private fun line() = factory.createLineString(Array(random.nextInt(2, 40)) { coordinate() })
    private fun ring() = Array(random.nextInt(3, 40)) { coordinate() }.let { factory.createLinearRing(it + it[0]) }
    private fun polygon() = factory.createPolygon(ring(), Array(random.nextInt(0, 3)) { ring() })

    private fun geometry(): Geometry = when (random.nextInt(7)) {
        0 -> point()
        1 -> line()
        2 -> polygon()
        3 -> factory.createMultiPoint(Array(random.nextInt(0, 5)) { point() })
        4 -> factory.createMultiLineString(Array(random.nextInt(0, 5)) { line() })
        5 -> factory.createMultiPolygon(Array(random.nextInt(0, 5)) { polygon() })
        else -> factory.createGeometryCollection(arrayOf(point(), line(), polygon()))
    }

    @Test
    fun exchangesGeometriesWithJts() {
        repeat(500) {
            val expected = geometry()
            val little = Wkb.read(WKBWriter(2, ByteOrderValues.LITTLE_ENDIAN).write(expected))
            val big = Wkb.read(WKBWriter(2, ByteOrderValues.BIG_ENDIAN).write(expected))
            for (batch in listOf(little, big)) {
                assertTrue(expected.equalsExact(WKBReader().read(Wkb.write(batch, 0))), "WKB of $expected")
                assertTrue(expected.equalsExact(WKTReader().read(Wkt.write(batch, 0))), "WKT of $expected")
            }
            // JTS sometimes drops the last digit of a number when it writes text.
            val text = Wkt.read(WKTWriter().write(expected))
            assertTrue(expected.equalsExact(WKBReader().read(Wkb.write(text, 0)), 1e-13), "WKT of $expected")
        }
    }
}
