package aob.gis.raster

import aob.gis.projection.AzimuthalEquidistant
import aob.gis.projection.inverse
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.File
import java.util.zip.InflaterInputStream
import kotlin.math.hypot
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Compares viewsheds in the Alps with GDAL, and with a line of sight to each place. */
class ViewshedReferenceTest {
    private val terrain = await {
        DtedSource(listOf(DtedFile.open(FileSource(File("../prototype/src/commonMain/resources/terrain/e007/n46.dt1")))))
    }

    /** What `tools/viewshed_reference.py` has worked out with GDAL. */
    private class Case(file: DataInputStream) {
        val longitude = file.readDouble()
        val latitude = file.readDouble()
        val observer = file.readDouble()
        val target = file.readDouble()
        val radius = file.readDouble()
        val refraction = Refraction(file.readDouble())
        val reach = file.readInt()
        private val bits = InflaterInputStream(ByteArrayInputStream(file.readNBytes(file.readInt()))).readBytes()
        private val projection = AzimuthalEquidistant(longitude, latitude)

        /** @param column cells to the east of the observer, and [row] to the north. */
        fun isVisible(column: Int, row: Int): Boolean {
            val bit = (reach - row) * (2 * reach + 1) + column + reach
            return bits[bit / 8].toInt() shr (7 - bit % 8) and 1 == 1
        }

        fun place(x: Double, y: Double) = projection.inverse(doubleArrayOf(x, y))
        fun viewshed(terrain: DtedSource) =
            assertNotNull(await { Viewshed.of(terrain, longitude, latitude, observer, radius, refraction) })
    }

    private val cases = DataInputStream(checkNotNull(javaClass.getResourceAsStream("/viewsheds.bin")))
        .use { file -> List(file.readInt()) { Case(file) } }

    @Test
    fun agreesWithGdal() {
        for (case in cases) {
            val viewshed = case.viewshed(terrain)
            val cell = case.radius / case.reach
            var same = 0
            var both = 0
            var either = 0
            var all = 0
            for (row in -case.reach..case.reach) for (column in -case.reach..case.reach) {
                if (hypot(column.toDouble(), row.toDouble()) > case.reach - 1) continue
                val place = case.place(column * cell, row * cell)
                val ours = viewshed.sight(place[0], place[1], case.target) == Sight.VISIBLE
                val theirs = case.isVisible(column, row)
                all++
                if (ours == theirs) same++
                if (ours && theirs) both++
                if (ours || theirs) either++
            }
            println("GDAL: ${same * 100.0 / all} % the same, ${both * 100.0 / either} % of what one of them sees")
            // GDAL works on cells of another size, and follows the edges of the cells and not straight lines.
            assertTrue(same > all * 0.98, "$same of $all")
            assertTrue(both > either * 0.88, "$both of $either")
        }
    }

    @Test
    fun agreesWithLinesOfSight() {
        val random = Random(4)
        for (case in cases) {
            val viewshed = case.viewshed(terrain)
            var same = 0
            repeat(SAMPLES) {
                var column: Int
                var row: Int
                do {
                    column = random.nextInt(-viewshed.reach, viewshed.reach + 1)
                    row = random.nextInt(-viewshed.reach, viewshed.reach + 1)
                } while (!viewshed.isInside(column, row) || column == 0 && row == 0)
                val place = case.place(column * viewshed.cellSize, row * viewshed.cellSize)
                val profile = await { TerrainProfile.of(terrain, doubleArrayOf(case.longitude, case.latitude, place[0], place[1])) }
                val line = assertNotNull(profile.lineOfSight(case.observer, case.target, case.refraction))
                if (line.sight == viewshed.sight(place[0], place[1], case.target)) same++
            }
            println("Lines of sight: ${same * 100.0 / SAMPLES} % the same")
            assertTrue(same > SAMPLES * 0.98, "$same of $SAMPLES")
        }
    }

    private companion object {
        const val SAMPLES = 5000
    }
}
