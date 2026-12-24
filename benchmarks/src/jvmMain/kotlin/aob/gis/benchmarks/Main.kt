package aob.gis.benchmarks

import aob.gis.geometry.GeometryBatch
import aob.gis.geometry.GeometryBuilder
import aob.gis.geometry.GeometryType
import aob.gis.geometry.PartType
import aob.gis.prototype.Demo
import org.locationtech.jts.geom.Coordinate
import org.locationtech.jts.geom.GeometryFactory
import kotlin.math.round

fun main(args: Array<String>) {
    val land = Demo::class.java.getResourceAsStream("/land.geojson")!!.use { it.readBytes() }
    if ("--worldwind" in args) return compareWithWorldWind(land)
    runBenchmarks("JVM ${System.getProperty("java.version")}", land)
    memory()
    compareWithWorldWind(land)
}

/** Heap per point of 1,000 line strings with 1,000 points each. */
private fun memory() {
    val lines = 1000
    val points = 1000
    val ours = heapOf<GeometryBatch> {
        GeometryBuilder().apply {
            repeat(lines) {
                beginGeometry(GeometryType.LINE_STRING)
                beginPart(PartType.LINE_STRING)
                beginRing()
                repeat(points) { point(it * 0.1, it * 0.2) }
            }
        }.build()
    } / (lines * points)
    val factory = GeometryFactory()
    val jts = heapOf {
        List(lines) { factory.createLineString(Array(points) { Coordinate(it * 0.1, it * 0.2) }) }
    } / (lines * points)
    println("  Memory per 2D point: ${round(ours * 100) / 100} bytes, JTS ${round(jts * 100) / 100} bytes")
}

private fun <T : Any> heapOf(create: () -> T): Double {
    val before = usedHeap()
    val value = create()
    val after = usedHeap()
    // Uses the value after the measurement, so that it cannot be collected before.
    check(value.hashCode() != 0 || after > 0)
    return (after - before).toDouble()
}

private fun usedHeap(): Long {
    repeat(5) {
        System.gc()
        Thread.sleep(50)
    }
    return Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }
}
