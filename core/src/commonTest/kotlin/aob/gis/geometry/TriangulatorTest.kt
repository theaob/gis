package aob.gis.geometry

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TriangulatorTest {
    private val triangulator = Triangulator()

    private fun star(random: Random, points: Int, x: Double, y: Double, from: Double, to: Double) =
        DoubleArray(points * 2).also {
            for (i in 0 until points) {
                val radius = random.nextDouble(from, to)
                it[2 * i] = x + radius * cos(2 * PI * i / points)
                it[2 * i + 1] = y + radius * sin(2 * PI * i / points)
            }
        }

    private fun reversed(ring: DoubleArray) = DoubleArray(ring.size) { ring[ring.size - 2 - it / 2 * 2 + it % 2] }

    private fun area(ring: DoubleArray): Double {
        var sum = 0.0
        for (i in ring.indices step 2) {
            val j = (i + 2) % ring.size
            sum += ring[i] * ring[j + 1] - ring[j] * ring[i + 1]
        }
        return abs(sum) / 2
    }

    /** Checks that the triangles have the right area together, which overlaps or gaps would change. */
    private fun check(expected: Double, vararg rings: DoubleArray) {
        val all = rings.fold(DoubleArray(0)) { a, b -> a + b }
        var end = 0
        val ends = IntArray(rings.size) { end += rings[it].size / 2; end }
        val count = triangulator.triangulate(all, ends)
        var sum = 0.0
        for (i in 0 until count) {
            val corners = DoubleArray(6) { all[2 * triangulator.triangles[3 * i + it / 2] + it % 2] }
            sum += area(corners)
        }
        assertTrue(abs(sum - expected) <= expected * 1e-9, "area $sum instead of $expected, $count triangles")
    }

    @Test
    fun simpleShapes() {
        check(1.0, doubleArrayOf(0.0, 0.0, 1.0, 0.0, 1.0, 1.0, 0.0, 1.0))
        assertEquals(2, triangulator.triangulate(doubleArrayOf(0.0, 0.0, 1.0, 0.0, 1.0, 1.0, 0.0, 1.0), intArrayOf(4)))
        check(1.0, doubleArrayOf(0.0, 0.0, 1.0, 0.0, 1.0, 1.0, 0.0, 1.0, 0.0, 0.0))
        check(3.0, doubleArrayOf(0.0, 0.0, 2.0, 0.0, 2.0, 1.0, 1.0, 1.0, 1.0, 2.0, 0.0, 2.0))
    }

    @Test
    fun emptyShapesHaveNoTriangles() {
        assertEquals(0, triangulator.triangulate(DoubleArray(0), IntArray(0)))
        assertEquals(0, triangulator.triangulate(doubleArrayOf(1.0, 1.0), intArrayOf(1)))
        assertEquals(0, triangulator.triangulate(doubleArrayOf(1.0, 1.0, 2.0, 2.0), intArrayOf(2)))
        assertEquals(0, triangulator.triangulate(DoubleArray(20) { 4.0 }, intArrayOf(10)))
    }

    @Test
    fun starsWithHolesInBothDirections() {
        val random = Random(7)
        for (points in listOf(5, 20, 79, 200, 1000, 5000)) {
            val outer = star(random, points, 0.0, 0.0, 5.0, 10.0)
            check(area(outer), outer)
            check(area(outer), reversed(outer))
            val holes = Array(4) { star(random, 3 + points / 10, 2.0 * cos(it * PI / 2), 2.0 * sin(it * PI / 2), 0.3, 1.2) }
            check(area(outer) - holes.sumOf(::area), outer, *holes)
            check(area(outer) - holes.sumOf(::area), outer, *Array(4) { reversed(holes[it]) })
        }
    }

    @Test
    fun ringsThatCrossThemselvesStillGiveTriangles() {
        val bow = doubleArrayOf(0.0, 0.0, 2.0, 2.0, 2.0, 0.0, 0.0, 2.0)
        assertTrue(triangulator.triangulate(bow, intArrayOf(4)) in 1..4)
        val random = Random(2)
        repeat(200) {
            val points = random.nextInt(3, 300)
            triangulator.triangulate(DoubleArray(points * 2) { random.nextDouble() }, intArrayOf(points))
        }
    }
}
