package aob.gis.geometry

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GeometryBatchTest {
    @Test
    fun storesEveryLevelInFlatArrays() {
        val batch = GeometryBuilder(expectedPoints = 1).apply {
            beginGeometry(GeometryType.POINT)
            beginPart(PartType.POINT)
            beginRing()
            point(1.0, 2.0)
            beginGeometry(GeometryType.NONE)
            beginGeometry(GeometryType.MULTI_POLYGON)
            beginPart(PartType.POLYGON)
            beginRing()
            for (i in 0..3) point(i.toDouble(), 10.0)
            beginRing()
            for (i in 0..3) point(i.toDouble(), 20.0)
            beginPart(PartType.POLYGON)
            beginRing()
            for (i in 0..3) point(-i.toDouble(), 30.0)
        }.build()

        assertEquals(3, batch.size)
        assertEquals(13, batch.pointCount)
        assertEquals(GeometryType.NONE, batch.type(1))
        assertEquals(batch.partStart(1), batch.partEnd(1))
        assertEquals(1, batch.partStart(2))
        assertEquals(3, batch.partEnd(2))
        assertContentEquals(intArrayOf(1, 5, 9, 13), batch.ringEnds)
        assertContentEquals(intArrayOf(1, 3, 4), batch.partEnds)
        assertEquals(Bounds(1.0, 2.0, 1.0, 2.0), batch.bounds(0))
        assertTrue(batch.bounds(1).isEmpty)
        assertEquals(Bounds(-3.0, 10.0, 3.0, 30.0), batch.bounds(2))
        assertNull(batch.heights)
    }

    @Test
    fun keepsHeightsOnlyWhenSomePointHasOne() {
        val batch = GeometryBuilder(expectedPoints = 1).apply {
            beginGeometry(GeometryType.LINE_STRING)
            beginPart(PartType.LINE_STRING)
            beginRing()
            point(0.0, 0.0)
            point(1.0, 1.0, 500.0)
            point(2.0, 2.0, Double.NaN)
            point(3.0, 3.0)
            point(4.0, 4.0)
        }.build()
        val heights = assertNotNull(batch.heights)
        assertEquals(5, heights.size)
        assertEquals(500.0, heights[1])
        assertTrue(listOf(0, 2, 3, 4).all { heights[it].isNaN() })
    }

    @Test
    fun rejectsCallsInTheWrongOrder() {
        assertFailsWith<IllegalStateException> { GeometryBuilder().beginPart(PartType.POINT) }
        assertFailsWith<IllegalStateException> { GeometryBuilder().point(0.0, 0.0) }
        val builder = GeometryBuilder()
        builder.beginGeometry(GeometryType.LINE_STRING)
        builder.beginPart(PartType.LINE_STRING)
        builder.beginRing()
        builder.beginGeometry(GeometryType.LINE_STRING)
        assertFailsWith<IllegalStateException> { builder.beginRing() }
        assertFailsWith<IllegalStateException> { builder.point(0.0, 0.0) }
    }

    @Test
    fun builderCanBeUsedAgainWithoutTouchingTheFirstBatch() {
        val builder = GeometryBuilder(expectedPoints = 1)
        fun add(x: Double): GeometryBatch {
            builder.beginGeometry(GeometryType.POINT)
            builder.beginPart(PartType.POINT)
            builder.beginRing()
            builder.point(x, 0.0)
            return builder.build()
        }
        val first = add(1.0)
        val second = add(2.0)
        assertEquals(1.0, first.x(0))
        assertEquals(2.0, second.x(0))
        assertEquals(1, second.size)
    }
}
