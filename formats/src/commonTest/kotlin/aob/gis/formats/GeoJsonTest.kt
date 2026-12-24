package aob.gis.formats

import aob.gis.geometry.Bounds
import aob.gis.geometry.GeometryType
import aob.gis.geometry.PartType
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class GeoJsonTest {
    @Test
    fun readsIdsAndMembersOfTheCollection() {
        val data = GeoJson.read(
            """{"numberMatched": 120, "type": "FeatureCollection", "features": [
              {"type": "Feature", "id": "roads.7", "properties": null, "geometry": null},
              {"type": "Feature", "id": 42, "properties": null, "geometry": null},
              {"type": "Feature", "properties": null, "geometry": null}
            ], "crs": {"type": "name"}, "timeStamp": null}""",
        )
        assertEquals(listOf("roads.7", "42", null), List(3, data::id))
        assertEquals(120.0, data.member("numberMatched"))
        assertEquals(mapOf("type" to "name"), data.member("crs"))
        assertNull(data.member("timeStamp"))
        assertNull(data.member("features"))
    }

    @Test
    fun readsAFeatureCollection() {
        val data = GeoJson.read(
            """
            {"type": "FeatureCollection", "name": "demo", "features": [
              {"type": "Feature", "id": 7, "properties": {"name": "Ankara \u00e7 \"x\"", "n": -1.5e2, "ok": true,
                "none": null, "tags": ["a", {"b": 1}]}, "geometry": {"type": "Point", "coordinates": [32.85, 39.93, 938]}},
              {"type": "Feature", "properties": null, "geometry": null},
              {"type": "Feature", "properties": {}, "geometry": {"coordinates":
                [[[0,0],[4,0],[4,4],[0,0]],[[1,1],[2,1],[2,2],[1,1]]], "type": "Polygon"}}
            ]}
            """,
        )
        val batch = data.geometries
        assertEquals(3, batch.size)
        assertEquals(32.85, batch.x(0))
        assertEquals(938.0, assertNotNull(batch.heights)[0])
        assertEquals(GeometryType.NONE, batch.type(1))
        assertEquals(GeometryType.POLYGON, batch.type(2))
        assertEquals(2, batch.ringEnd(batch.partStart(2)) - batch.ringStart(batch.partStart(2)))
        assertEquals(Bounds(0.0, 0.0, 4.0, 4.0), batch.bounds(2))
        assertEquals(
            mapOf(
                "name" to "Ankara ç \"x\"", "n" to -150.0, "ok" to true, "none" to null,
                "tags" to listOf("a", mapOf("b" to 1.0)),
            ),
            data.properties(0),
        )
        assertEquals(emptyMap(), data.properties(1))
        assertEquals(emptyMap(), data.properties(2))
    }

    @Test
    fun readsEveryGeometryTypeAndWritesItBack() {
        val geometries = listOf(
            """{"type":"Point","coordinates":[1.5,2.5]}""",
            """{"type":"Point","coordinates":[]}""",
            """{"type":"LineString","coordinates":[[1.5,2.5],[3.5,4.5,10.5]]}""",
            """{"type":"MultiPoint","coordinates":[[1.5,2.5],[3.5,4.5]]}""",
            """{"type":"MultiLineString","coordinates":[[[1.5,2.5],[3.5,4.5]],[[5.5,6.5],[7.5,8.5]]]}""",
            """{"type":"MultiPolygon","coordinates":[[[[0.5,0.5],[1.5,0.5],[1.5,1.5],[0.5,0.5]]]]}""",
            """{"type":"MultiPolygon","coordinates":[]}""",
            """{"type":"GeometryCollection","geometries":[{"type":"Point","coordinates":[1.5,2.5]},""" +
                """{"type":"LineString","coordinates":[[1.5,2.5],[3.5,4.5]]}]}""",
        )
        for (json in geometries) {
            val batch = GeoJson.read(json).geometries
            assertEquals(1, batch.size)
            // Kotlin/Wasm and the JVM both print these numbers the same way.
            assertEquals(json, GeoJson.writeGeometry(batch, 0))
            val again = GeoJson.read(GeoJson.write(batch)).geometries
            assertContentEquals(batch.coordinates, again.coordinates)
            assertContentEquals(batch.partEnds, again.partEnds)
        }
    }

    @Test
    fun flattensNestedCollections() {
        val batch = GeoJson.read(
            """{"type":"GeometryCollection","geometries":[{"type":"GeometryCollection","geometries":[
               {"type":"MultiPoint","coordinates":[[1,2],[3,4]]}]},{"type":"LineString","coordinates":[[1,2],[3,4]]}]}""",
        ).geometries
        assertEquals(1, batch.size)
        assertEquals(listOf(PartType.POINT, PartType.POINT, PartType.LINE_STRING), (0 until 3).map(batch::partType))
    }

    @Test
    fun readsNumbersExactlyLikeTheStandardLibrary() {
        val random = Random(1)
        val texts = listOf("0", "-0", "0.1", "1e5", "1E-5", "1e+22", "1e23", "123456789012345678901234567890",
            "9007199254740993", "0.000000000000000000000000001", "1.7976931348623157e308", "5e-324", "1e400") +
            List(20_000) { (random.nextDouble(-180.0, 180.0)).toString() } +
            List(20_000) { "0.${random.nextLong(1_000_000_000, 1_000_000_000_000_000_000)}" } +
            List(20_000) { "${random.nextLong(1, 1_000_000_000_000_000_000)}e-${random.nextInt(1, 23)}" } +
            // Exactly halfway between two doubles, and one step to either side.
            List(2000) { (random.nextLong(1L shl 52, 1L shl 53) * 2 + 1) * 5 }
                .flatMap { half -> listOf(half - 1, half, half + 1).map { "${it}e-1" } } +
            List(5000) { "${random.nextInt(-180, 180)}.${random.nextInt(0, 1_000_000_000)}" }
        for (text in texts) {
            assertEquals(text.toDouble(), JsonReader(text.encodeToByteArray()).readNumber(), text)
        }
    }

    @Test
    fun rejectsBrokenInput() {
        val broken = listOf(
            "", "{}", "[]", "null", """{"type":"Nope"}""", """{"type":"FeatureCollection"}""",
            """{"type":"FeatureCollection","features":[{"type":"Point","coordinates":[1,2]}]}""",
            """{"type":"Point"}""", """{"type":"Point","coordinates":[1]}""", """{"type":"Point","coordinates":[1,"2"]}""",
            """{"type":"Point","coordinates":[01,2]}""", """{"type":"Point","coordinates":[1.,2]}""",
            """{"type":"Point","coordinates":[1,2]} x""", """{"type":"Point","coordinates":[1,2],}""",
            """{"type":"LineString","coordinates":[1,2]}""", """{"type":"Feature","properties":[],"geometry":null}""",
        )
        for (json in broken) assertFailsWith<FormatException>(json) { GeoJson.read(json) }
    }

    @Test
    fun everyCutOffFileFailsCleanly() {
        val json = """{"type":"FeatureCollection","features":[{"type":"Feature","properties":{"a":"\u00e7\n"},""" +
            """"geometry":{"type":"LineString","coordinates":[[1.5e1,2],[3,4,5]]}}]}"""
        GeoJson.read(json)
        for (length in 0 until json.length) {
            assertFailsWith<FormatException>("cut at $length") { GeoJson.read(json.substring(0, length)) }
        }
        val deep = "[".repeat(100_000)
        assertFailsWith<FormatException> { GeoJson.read("""{"type":"Point","x":$deep""") }
    }

    @Test
    fun pointsWithoutHeightsUseNoHeightArray() {
        assertNull(GeoJson.read("""{"type":"Point","coordinates":[1,2]}""").geometries.heights)
    }
}
