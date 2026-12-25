package aob.gis.charts

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.assertEquals

/** Compares charts with what GDAL reads. */
internal object Comparison {
    fun file(name: String) = checkNotNull(javaClass.getResourceAsStream("/$name")) { "$name is missing" }.use { it.readBytes() }

    private class Line(text: String, val numbers: List<Double>) {
        // GDAL writes 10.0 as 10.
        val text = text.replace(Regex("\\.0(?=;|$)"), "")

        /** Without areas and lengths, which GDAL and this module don't round in the same way. */
        val order = this.text + numbers.drop(if (numbers.size > 4) 1 else 0).joinToString { "%012.7f".format(it) }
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

    /** What is in a file of `tools/s57_expected.py`. */
    fun assertSame(expectedFile: String, features: List<ChartFeature>) {
        val expected = file(expectedFile).decodeToString().trim().lines().map { line ->
            val parts = line.split('|')
            Line("${parts[0]} ${parts[1]} ${parts[2]}", parts[3].split(' ').filter { it.isNotEmpty() }.map { it.toDouble() })
        }
        val actual = features.map(::describe)
        val order = compareBy<Line> { it.order }
        val pairs = expected.sortedWith(order) zip actual.sortedWith(order)
        assertEquals(expected.map { it.text }.sorted(), actual.map { it.text }.sorted())
        for ((a, b) in pairs) {
            assertEquals(a.numbers.size, b.numbers.size, a.text)
            for (i in a.numbers.indices) assertEquals(a.numbers[i], b.numbers[i], 2e-7, "${a.text}, number $i")
        }
    }

    /** Changes some bytes, again and again. Whatever they do, only a [ChartException] may come out. */
    fun readDamaged(base: ByteArray, read: (ByteArray) -> Unit) {
        val random = java.util.Random(5)
        repeat(3_000) {
            val damaged = base.copyOf()
            repeat(1 + random.nextInt(4)) { damaged[random.nextInt(base.size)] = random.nextInt(256).toByte() }
            try {
                read(damaged)
            } catch (_: ChartException) {
            }
        }
    }
}
