package aob.gis.coordinates

import java.util.zip.GZIPInputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.round
import kotlin.test.Test
import kotlin.test.assertTrue

/** Compares MGRS with GEOTRANS, the NGA's program. tools/mgrs_reference.py makes the values. */
class MgrsComparisonTest {
    @Test
    fun matchesGeotrans() {
        val problems = ArrayList<String>()
        val lines = GZIPInputStream(javaClass.getResourceAsStream("/mgrs.txt.gz")).bufferedReader().readLines()
        for (line in lines) {
            val fields = line.split(' ')
            val text = Mgrs.format(fields[0].toDouble(), fields[1].toDouble(), fields[2].toInt(), spaced = false)
            if (text != fields[3]) problems += "$line: $text"
            val square = try {
                Mgrs.parse(fields[3])
            } catch (problem: CoordinateException) {
                problems += "$line: ${problem.message}"
                continue
            }
            // GEOTRANS gives the middle of the square.
            val west = fields[4].toDouble()
            val east = square.middleLongitude - west
            val error = hypot(
                (east - 360 * round(east / 360)) * cos(square.middleLatitude * PI / 180), square.middleLatitude - fields[5].toDouble(),
            ) * 111_320
            if (!(error < 1e-3)) problems += "$line: ${square.middleLongitude} ${square.middleLatitude}, $error m away"
        }
        assertTrue(lines.size > 4000)
        assertTrue(problems.isEmpty(), "${problems.size} of ${lines.size} differ:\n" + problems.take(30).joinToString("\n"))
    }
}
