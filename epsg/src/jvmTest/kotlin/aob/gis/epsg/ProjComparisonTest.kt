package aob.gis.epsg

import aob.gis.geometry.Bounds
import aob.gis.projection.forward
import aob.gis.projection.inverse
import java.util.zip.GZIPInputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.round
import kotlin.test.Test
import kotlin.test.assertTrue

/** Compares every system and every datum shift of the register with PROJ. tools/epsg_register.py makes the values. */
class ProjComparisonTest {
    private val register = EpsgRegister.load()
    private val lines = GZIPInputStream(javaClass.getResourceAsStream("/proj.txt.gz")).bufferedReader().readLines().map { it.split(' ') }

    /** Metres on the ground between two places. */
    private fun distance(lon0: Double, lat0: Double, lon1: Double, lat1: Double): Double {
        val difference = lon1 - lon0
        return hypot((difference - 360 * round(difference / 360)) * cos(lat0 * PI / 180), lat1 - lat0) * 111_320
    }

    @Test
    fun everyProjectedSystemMatchesProj() {
        val problems = ArrayList<String>()
        var worst = 0.0
        val seen = HashSet<Int>()
        for (line in lines.filter { it[0][0] != 'S' }) {
            val system = register.system(line[0].toInt())!!
            seen += system.code
            val (longitude, latitude, x, y) = line.drop(1).map(String::toDouble)
            // On the datum of the system, as in the reference.
            val converter = system.converter(null)
            val point = converter.fromWgs84(longitude, latitude)
            val error = hypot(point[0] * system.unit - x, point[1] * system.unit - y)
            val back = converter.toWgs84(point[0], point[1])
            val backError = distance(longitude, latitude, back[0], back[1])
            if (!(error <= 1e-3) || !(backError <= 1e-3)) problems += "$system at $longitude $latitude: $error m, back $backError m"
            else worst = maxOf(worst, error, backError)
        }
        println("${seen.size} systems match PROJ within ${worst * 1000} mm")
        assertTrue(problems.isEmpty(), "${problems.size} differ:\n" + problems.take(60).joinToString("\n"))
        val projected = (1..40000).mapNotNull { register.system(it) }.filter { !it.isGeographic }.map { it.code }.toSet()
        assertTrue(seen == projected, "Not compared: ${projected - seen}")
    }

    @Test
    fun everyDatumShiftMatchesProj() {
        val changes = register.shiftsFrom.values.flatten().associate { it.code to register.change(it, true) }
        val problems = ArrayList<String>()
        var compared = 0
        var worst = 0.0
        for (line in lines.filter { it[0][0] == 'S' }) {
            val change = changes.getValue(line[0].drop(1).toInt())
            val (longitude, latitude, thereX, thereY, backX, backY) = line.drop(1).map(String::toDouble).let { Six(it) }
            val there = doubleArrayOf(longitude, latitude).also { change.toWgs84(it) }
            val back = doubleArrayOf(longitude, latitude).also { change.fromWgs84(it) }
            val error = maxOf(distance(there[0], there[1], thereX, thereY), distance(back[0], back[1], backX, backY))
            compared++
            if (error > 1e-3) problems += "Shift ${line[0]} at $longitude $latitude: $error m" else worst = maxOf(worst, error)
        }
        println("$compared datum shifts match PROJ within ${worst * 1000} mm")
        assertTrue(problems.isEmpty(), "${problems.size} differ:\n" + problems.take(40).joinToString("\n"))
        assertTrue(compared == changes.size, "Only $compared of ${changes.size} shifts were compared")
    }

    private class Six(private val v: List<Double>) {
        operator fun component1() = v[0]
        operator fun component2() = v[1]
        operator fun component3() = v[2]
        operator fun component4() = v[3]
        operator fun component5() = v[4]
        operator fun component6() = v[5]
    }

    /** A map must be able to show every system without holes, and find its way back. */
    @Test
    fun everySystemWorksAsAMap() {
        val problems = ArrayList<String>()
        for (system in (1..40000).mapNotNull { register.system(it) }) {
            val projection = system.converter().projection
            val use: Bounds = system.area
            val places = DoubleArray(2 * 25) {
                val step = (if (it % 2 == 0) it / 2 % 5 else it / 2 / 5) * 0.24 + 0.02
                if (it % 2 == 0) use.minX + use.width * step else (use.minY + use.height * step).coerceIn(-89.0, 89.0)
            }
            val points = projection.forward(places)
            val back = projection.inverse(points)
            for (i in places.indices step 2) {
                val isInside = projection.bounds.contains(points[i], points[i + 1])
                val error = distance(places[i], places[i + 1], back[i], back[i + 1])
                // Large rotations of a datum are not undone exactly, in PROJ neither.
                if (!isInside || !(error < 0.3)) {
                    problems += "$system at ${places[i]} ${places[i + 1]}: ${points[i]} ${points[i + 1]}, back $error m"
                    break
                }
            }
        }
        assertTrue(problems.isEmpty(), "${problems.size} have holes:\n" + problems.take(60).joinToString("\n"))
    }
}
