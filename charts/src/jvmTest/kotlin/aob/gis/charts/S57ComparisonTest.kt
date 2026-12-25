package aob.gis.charts

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Compares with what GDAL reads. The files come from `tools/s57_sample.py` and `tools/s57_expected.py`. */
class S57ComparisonTest {
    private fun file(name: String) = checkNotNull(javaClass.getResourceAsStream("/$name")) { "$name is missing" }.use { it.readBytes() }

    private class Line(text: String, val numbers: List<Double>) {
        // GDAL writes 10.0 as 10.
        val text = text.replace(Regex("\\.0(?=;|$)"), "")

        /** Without areas and lengths, which GDAL and this module don't round in the same way. */
        val order = this.text + numbers.drop(if (numbers.size > 4) 1 else 0).joinToString { "%012.7f".format(it) }
    }

    @Test
    fun readsAChartWithItsUpdateAsGdalDoes() {
        val cell = S57.read(file("XX5TEST1.000"), listOf(file("XX5TEST1.001")))
        assertEquals("XX5TEST1", cell.name)
        assertEquals("2", cell.edition)
        assertEquals(1, cell.update)
        assertEquals("20261224", cell.issued)
        assertEquals(20_000, cell.scale)
        assertEquals(0, cell.skipped)
        val expected = file("XX5TEST1.txt").decodeToString().trim().lines().map { line ->
            val parts = line.split('|')
            Line("${parts[0]} ${parts[1]} ${parts[2]}", parts[3].split(' ').filter { it.isNotEmpty() }.map { it.toDouble() })
        }
        assertSame(expected, cell.features.map(::describe))
    }

    private fun describe(feature: ChartFeature): Line {
        val attributes = feature.attributes.filterValues { it.isNotEmpty() }.map { (name, value) -> "$name=$value" }.sorted().joinToString(";")
        val bounds = feature.bounds.let { listOf(it.minX, it.minY, it.maxX, it.maxY) }
        val numbers = when (feature.geometry) {
            ChartGeometry.NONE -> emptyList()
            ChartGeometry.POINT -> feature.points.toList()
            ChartGeometry.SOUNDINGS -> {
                val (x, y) = feature.points.toList().withIndex().partition { it.index % 2 == 0 }
                listOf(feature.depths.size.toDouble(), x.sumOf { it.value }, y.sumOf { it.value }, feature.depths.sum())
            }
            ChartGeometry.LINE -> listOf(feature.lines.sumOf(::length)) + bounds
            ChartGeometry.AREA -> listOf(area(feature.rings.first()) - feature.rings.drop(1).sumOf(::area), feature.rings.size.toDouble()) + bounds
        }
        return Line("${feature.type} ${feature.geometry} $attributes", numbers)
    }

    private fun length(line: DoubleArray) = (0 until line.size - 2 step 2).sumOf { hypot(line[it + 2] - line[it], line[it + 3] - line[it + 1]) }

    private fun area(ring: DoubleArray): Double {
        // From the first point, because the numbers are large compared to the area.
        val sum = (0 until ring.size step 2).sumOf {
            val next = (it + 2) % ring.size
            (ring[it] - ring[0]) * (ring[next + 1] - ring[1]) - (ring[next] - ring[0]) * (ring[it + 1] - ring[1])
        }
        return abs(sum) / 2
    }

    private fun assertSame(expected: List<Line>, actual: List<Line>) {
        val order = compareBy<Line> { it.order }
        val pairs = expected.sortedWith(order) zip actual.sortedWith(order)
        assertEquals(expected.map { it.text }.sorted(), actual.map { it.text }.sorted())
        for ((a, b) in pairs) {
            assertEquals(a.numbers.size, b.numbers.size, a.text)
            for (i in a.numbers.indices) assertEquals(a.numbers[i], b.numbers[i], 2e-7, "${a.text}, number $i")
        }
    }

    @Test
    fun changesTheChartOnlyWithTheUpdate() {
        val before = S57.read(file("XX5TEST1.000"))
        assertEquals(0, before.update)
        assertEquals(3, before.features.count { it.type == "WRECKS" })
        assertTrue(before.features.any { it["OBJNAM"] == "Fairway" })
    }

    @Test
    fun refusesWhatDoesNotFit() {
        val base = file("XX5TEST1.000")
        val update = file("XX5TEST1.001")
        assertFailsWith<ChartException> { S57.read(byteArrayOf(1, 2, 3)) }
        assertFailsWith<ChartException> { S57.read("This is a text and not a nautical chart at all.".encodeToByteArray()) }
        assertFailsWith<ChartException> { S57.read(base.copyOf(base.size / 2)) }
        // An update that is there already is left out.
        assertEquals(1, S57.read(base, listOf(update, update)).update)
        val later = update.copyOf()
        val number = String(later, Charsets.ISO_8859_1).indexOf("XX5TEST1.001") + 15
        later[number] = '3'.code.toByte()
        assertEquals("Update 1 of XX5TEST1 is missing", assertFailsWith<ChartException> { S57.read(base, listOf(later)) }.message)
    }

    @Test
    fun neverFailsInAnotherWayForDamagedFiles() {
        val base = file("XX5TEST1.000")
        val random = java.util.Random(5)
        repeat(3_000) {
            val damaged = base.copyOf()
            repeat(1 + random.nextInt(4)) { damaged[random.nextInt(base.size)] = random.nextInt(256).toByte() }
            try {
                S57.read(damaged)
            } catch (_: ChartException) {
            }
        }
    }
}
