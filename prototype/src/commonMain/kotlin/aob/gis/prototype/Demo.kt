package aob.gis.prototype

import aob.gis.formats.GeoJson
import aob.gis.geometry.GeometryBatch
import aob.gis.geometry.GeometryBuilder
import aob.gis.geometry.GeometryType
import aob.gis.geometry.PartType
import aob.gis.map.LineLayer
import aob.gis.map.MapScene
import aob.gis.map.MapView
import aob.gis.map.MovingItems
import aob.gis.projection.PolarStereographic
import aob.gis.projection.TransverseMercator
import aob.gis.projection.WebMercator
import kotlin.math.ln

/** The map that every prototype window shows: coastlines, a grid and simulated moving items. */
class Demo(landGeoJson: ByteArray, itemCount: Int = ITEM_COUNT, width: Int, height: Int) {
    private val land = GeoJson.read(landGeoJson).geometries
    private val grid = coordinateGrid()

    val scene = MapScene(
        view = MapView(WebMercator, width, height),
        lines = listOf(LineLayer(grid, 0x1D3645, 1f), LineLayer(land, 0x5B8296, 1.25f)),
        items = MovingItems(itemCount),
    )
    val feed = SimulatedFeed(scene.items)
    val stats = FrameStats()
    val staticPoints: Int get() = land.pointCount + grid.pointCount

    /** Position of the current projection in [PROJECTIONS]. */
    var projection = 0
        private set

    val background = Background(scene) { if (projection != 0) changeProjection(0) }

    fun changeProjection(index: Int) {
        val view = scene.view
        val wasZoomedOut = view.isZoomedOut
        projection = index
        scene.changeProjection(PROJECTIONS[index].second(view))
        // Someone who looks at the whole map wants to see the whole of the next one too.
        if (wasZoomedOut) view.showAll()
    }

    /** Length of an item in pixels: small enough to see the map behind it, larger when close. */
    fun itemSize(pixelRatio: Float): Float {
        val zoom = ln(WORLD_METRES_PER_PIXEL / (scene.view.metresPerPixel * pixelRatio)) / ln(2.0)
        return (4 + zoom.toFloat()).coerceIn(4f, 12f) * pixelRatio
    }

    companion object {
        const val ITEM_COUNT = 100_000
        const val BACKGROUND = 0x0B1A24

        private const val WORLD_METRES_PER_PIXEL = 40_000.0

        val PROJECTIONS = listOf(
            "Web Mercator" to { _: MapView -> WebMercator },
            "UTM" to { view: MapView ->
                val center = view.toGeographic(view.width / 2.0, view.height / 2.0)
                TransverseMercator.utmFor(center[0], center[1])
            },
            "Arctic" to { _: MapView -> PolarStereographic.ARCTIC },
            "Antarctic" to { _: MapView -> PolarStereographic.ANTARCTIC },
        )

        /** Lines every 10 degrees with a point every quarter degree. */
        private fun coordinateGrid(): GeometryBatch = GeometryBuilder().apply {
            fun line(from: Int, to: Int, point: (Double) -> Unit) {
                beginGeometry(GeometryType.LINE_STRING)
                beginPart(PartType.LINE_STRING)
                beginRing()
                for (quarter in from * 4..to * 4) point(quarter / 4.0)
            }
            for (longitude in -180 until 180 step 10) line(-80, 80) { point(longitude.toDouble(), it) }
            for (latitude in -80..80 step 10) line(-180, 180) { point(it, latitude.toDouble()) }
        }.build()
    }
}
