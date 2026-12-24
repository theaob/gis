package aob.gis.wfs

import aob.gis.formats.GeoJsonData
import aob.gis.geometry.GeometryBatch
import aob.gis.geometry.GeometryType
import aob.gis.geometry.PartType
import aob.gis.map.LineForm
import aob.gis.map.PointForm
import aob.gis.map.PolygonForm
import aob.gis.map.ShapeForm

/** One feature of a [WfsLayer]: a thing on the map with its properties. */
public class WfsFeature internal constructor(private val data: GeoJsonData, private val index: Int) {
    /** The server's id for it, or null. */
    public val id: String? get() = data.id(index)

    public val type: GeometryType get() = data.geometries.type(index)

    /** Read from the original text on each call, so keep the result if you need it again. */
    public val properties: Map<String, Any?> get() = data.properties(index)

    /** One form for each part. Parts that are too small to draw, such as a line with one point, are left out. */
    internal fun forms(): List<ShapeForm> {
        val batch = data.geometries
        return (batch.partStart(index) until batch.partEnd(index)).mapNotNull { part ->
            val rings = batch.ringStart(part) until batch.ringEnd(part)
            when (batch.partType(part)) {
                PartType.POINT -> batch.pointStart(rings.first).let { PointForm(batch.x(it), batch.y(it)) }
                PartType.LINE_STRING -> ring(batch, rings.first).takeIf { it.size >= 4 }?.let(::LineForm)
                PartType.POLYGON -> {
                    val outer = rings.firstOrNull()?.let { ring(batch, it) }
                    // A closed ring repeats its first point.
                    if (outer == null || outer.size < 8) null else {
                        PolygonForm(listOf(outer) + rings.drop(1).map { ring(batch, it) }.filter { it.size >= 8 })
                    }
                }
            }
        }
    }

    private fun ring(batch: GeometryBatch, ring: Int): DoubleArray =
        batch.coordinates.copyOfRange(2 * batch.pointStart(ring), 2 * batch.pointEnd(ring))
}
