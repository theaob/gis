package aob.gis.formats

import aob.gis.geometry.GeometryType
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WellKnownTest {
    private val examples = listOf(
        "POINT (1.5 2.5)",
        "POINT EMPTY",
        "POINT Z (1.5 2.5 3.5)",
        "LINESTRING (1.5 2.5,3.5 4.5)",
        "LINESTRING EMPTY",
        "POLYGON ((0.5 0.5,4.5 0.5,4.5 4.5,0.5 0.5),(1.5 1.5,2.5 1.5,2.5 2.5,1.5 1.5))",
        "MULTIPOINT ((1.5 2.5),(3.5 4.5))",
        "MULTILINESTRING ((1.5 2.5,3.5 4.5),(5.5 6.5,7.5 8.5))",
        "MULTIPOLYGON (((0.5 0.5,4.5 0.5,4.5 4.5,0.5 0.5)),((9.5 9.5,8.5 9.5,8.5 8.5,9.5 9.5)))",
        "MULTIPOLYGON EMPTY",
        "GEOMETRYCOLLECTION (POINT (1.5 2.5),LINESTRING (1.5 2.5,3.5 4.5))",
    )

    @Test
    fun textAndBinaryKeepEveryGeometry() {
        for (text in examples) {
            val batch = Wkt.read(text)
            assertEquals(text, Wkt.write(batch, 0))
            assertEquals(text, Wkt.write(Wkb.read(Wkb.write(batch, 0)), 0))
        }
    }

    @Test
    fun readsTheTextVariantsInUse() {
        val same = listOf("POINT Z (1.5 2.5 3.5)", "PointZ(1.5 2.5 3.5)", " point  zm ( 1.5 2.5 3.5 9 ) ", "SRID=4326;POINT(1.5 2.5 3.5)")
        for (text in same) assertEquals("POINT Z (1.5 2.5 3.5)", Wkt.write(Wkt.read(text), 0), text)
        assertNull(Wkt.read("POINT M (1 2 3)").heights)
        assertEquals(2, Wkt.read("MULTIPOINT (1 2, 3 4)").pointCount)
        assertEquals(-1.5e-7, Wkt.read("POINT (-1.5E-7 2)").x(0))
    }

    @Test
    fun readsBinaryFromPostgis() {
        // SELECT ST_AsEWKB(ST_SetSRID(ST_MakePoint(1, 2, 3), 4326))
        val ewkb = "01010000A0E6100000000000000000F03F00000000000000400000000000000840".hexToByteArray()
        assertEquals(3.0, assertNotNull(Wkb.read(ewkb).heights)[0])
        // The same point without the extras, in big-endian order.
        val bigEndian = "00000000013FF00000000000004000000000000000".hexToByteArray()
        assertContentEquals(doubleArrayOf(1.0, 2.0), Wkb.read(bigEndian).coordinates)
    }

    @Test
    fun aMissingHeightStaysMissing() {
        val batch = GeoJson.read("""{"type":"LineString","coordinates":[[1,2,3],[4,5]]}""").geometries
        for (copy in listOf(Wkt.read(Wkt.write(batch, 0)), Wkb.read(Wkb.write(batch, 0)))) {
            val heights = assertNotNull(copy.heights)
            assertEquals(3.0, heights[0])
            assertTrue(heights[1].isNaN())
        }
    }

    @Test
    fun everyCutOffInputFailsCleanly() {
        for (text in examples) {
            val wkb = Wkb.write(Wkt.read(text), 0)
            for (length in wkb.indices) {
                assertFailsWith<FormatException>("$text cut at $length") { Wkb.read(wkb.copyOf(length)) }
            }
            for (length in text.indices) {
                assertFailsWith<FormatException>("$text cut at $length") { Wkt.read(text.substring(0, length)) }
            }
        }
    }

    @Test
    fun rejectsBrokenBinary() {
        // Announces two billion points, which must not be allocated.
        assertFailsWith<FormatException> { Wkb.read("0102000000FFFFFF7F".hexToByteArray()) }
        assertFailsWith<FormatException> { Wkb.read("0163000000".hexToByteArray()) }
        assertFailsWith<FormatException> { Wkb.read("0501000000".hexToByteArray()) }
        // A MultiPoint that contains a line string.
        assertFailsWith<FormatException> { Wkb.read("010400000001000000010200000000000000".hexToByteArray()) }
    }

    @Test
    fun aFeatureWithoutAGeometryCannotBeWritten() {
        val batch = GeoJson.read("""{"type":"Feature","properties":null,"geometry":null}""").geometries
        assertEquals(GeometryType.NONE, batch.type(0))
        assertFailsWith<IllegalArgumentException> { Wkb.write(batch, 0) }
        assertFailsWith<IllegalArgumentException> { Wkt.write(batch, 0) }
    }
}
