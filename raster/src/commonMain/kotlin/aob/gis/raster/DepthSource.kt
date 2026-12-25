package aob.gis.raster

import aob.gis.geometry.Bounds
import aob.gis.map.PixelImage
import aob.gis.map.RasterImage
import aob.gis.map.TileGrid
import aob.gis.map.TileSource
import aob.gis.projection.Equirectangular
import aob.gis.projection.forward
import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow

/**
 * Shows depth grids as one layer. Where they overlap, the finest one is shown. If the map is zoomed out, each pixel shows
 * the least depth in it, so that no shoal gets lost.
 *
 * @param grids files with the same [DepthGrid.epsg]. Others need a layer of their own.
 * @param style depths are heights below 0 here.
 */
public class DepthSource(public val grids: List<DepthGrid>, style: TerrainStyle = DEPTHS) : TileSource {
    /** Call [aob.gis.map.RasterLayer.reload] after a change, to draw the pictures again. */
    @Volatile
    public var style: TerrainStyle = style

    override val grid: TileGrid

    /** The finest last, because it covers the others. */
    private val sorted = grids.sortedByDescending { it.spacingY }
    private val gate = Gate()

    init {
        require(grids.isNotEmpty()) { "A layer of depths needs at least one file" }
        require(grids.all { it.epsg == grids[0].epsg }) { "Depth grids in one layer must have the same coordinate system" }
        val area = Bounds(grids.minOf { it.area.minX }, grids.minOf { it.area.minY }, grids.maxOf { it.area.maxX }, grids.maxOf { it.area.maxY })
        // The finest level has a pixel for each depth.
        val pixel = grids.minOf { minOf(it.spacingX, it.spacingY) }
        var maxZoom = 0
        while (maxZoom < TileGrid.MAX_ZOOM && pixel * TILE_SIZE * (1 shl maxZoom) < maxOf(area.width, area.height) * 0.999) maxZoom++
        grid = TileGrid(grids[0].projection, area.minX, area.maxY, pixel * TILE_SIZE * (1 shl maxZoom), TILE_SIZE, 0, maxZoom, area)
    }

    /** The depth in metres at a place, or null where nothing was measured. On the desktop it resumes on another thread. */
    public suspend fun depthAt(longitude: Double, latitude: Double): Double? {
        enterFileThread()
        val place = grid.projection.forward(doubleArrayOf(longitude, latitude))
        for (file in sorted.asReversed()) {
            val column = floor((place[0] - file.area.minX) / file.spacingX)
            val row = floor((place[1] - file.area.minY) / file.spacingY)
            if (!(column >= 0 && row >= 0 && column < file.columns && row < file.rows)) continue
            val block = gate.pass { file.block(row.toInt() / file.blockRows, column.toInt() / file.blockColumns) }
            val height = block[row.toInt() % file.blockRows * file.blockColumns + column.toInt() % file.blockColumns]
            if (!height.isNaN()) return -height.toDouble()
        }
        return null
    }

    override suspend fun load(zoom: Int, column: Int, row: Int): RasterImage? {
        enterFileThread()
        val pixel = grid.tileMetres(zoom) / TILE_SIZE
        val tile = grid.bounds(zoom, column, row)
        // Slopes at the edge of the picture need the depths beyond it.
        val window = Bounds(tile.minX - pixel, tile.minY - pixel, tile.maxX + pixel, tile.maxY + pixel)
        val heights = FloatArray(WIDTH * WIDTH) { Float.NaN }
        // One tile at a time, because neighbours often need the same blocks.
        gate.pass { for (file in sorted) fill(file, window, pixel, heights) }
        return draw(heights, pixel, (window.minY + window.maxY) / 2)
    }

    /** Which cells of a file each pixel covers: the first one, then the last one. Empty if the first is after the last. */
    private fun cells(from: Double, pixel: Double, start: Double, spacing: Double, count: Int) = IntArray(2 * WIDTH) {
        val left = (from + it / 2 * pixel - start) / spacing
        val right = left + pixel / spacing
        // Without the small number, pixels that end where a cell starts would take part of it.
        if (it % 2 == 0) max(floor(left + EDGE), 0.0).toInt() else minOf(ceil(right - EDGE) - 1, count - 1.0).toInt()
    }

    private fun fill(file: DepthGrid, window: Bounds, pixel: Double, heights: FloatArray) {
        val area = file.area
        if (window.maxX <= area.minX || window.minX >= area.maxX || window.maxY <= area.minY || window.minY >= area.maxY) return
        val isFar = pixel / file.spacingX >= DepthGrid.REDUCTION && pixel / file.spacingY >= DepthGrid.REDUCTION
        val reduction = if (isFar) DepthGrid.REDUCTION else 1
        val width = if (isFar) file.overviewColumns else file.columns
        val height = if (isFar) (file.rows - 1) / reduction + 1 else file.rows
        // From the west and from the south.
        val columns = cells(window.minX, pixel, area.minX, file.spacingX * reduction, width)
        val rows = cells(window.minY, pixel, area.minY, file.spacingY * reduction, height)
        val blockColumns = if (isFar) width else file.blockColumns
        val blockRows = if (isFar) height else file.blockRows
        val found = FloatArray(WIDTH * WIDTH) { Float.NaN }
        for (blockRow in rows.first() / blockRows..maxOf(rows.last(), -1) / blockRows) {
            for (blockColumn in columns.first() / blockColumns..maxOf(columns.last(), -1) / blockColumns) {
                val block = if (isFar) file.overview else file.block(blockRow, blockColumn)
                val left = blockColumn * blockColumns
                val bottom = blockRow * blockRows
                for (y in 0 until WIDTH) for (r in maxOf(rows[2 * y], bottom)..minOf(rows[2 * y + 1], bottom + blockRows - 1)) {
                    val line = (r - bottom) * blockColumns - left
                    for (x in 0 until WIDTH) for (c in maxOf(columns[2 * x], left)..minOf(columns[2 * x + 1], left + blockColumns - 1)) {
                        val value = block[line + c]
                        val at = (WIDTH - 1 - y) * WIDTH + x
                        if (!value.isNaN() && !(found[at] >= value)) found[at] = value
                    }
                }
            }
        }
        for (i in found.indices) if (!found[i].isNaN()) heights[i] = found[i]
    }

    private fun draw(heights: FloatArray, pixel: Double, middle: Double): PixelImage? {
        val style = style
        // Averaging flattens the ground, so views from far away need more contrast.
        val contrast = max(1.0, pixel / grids[0].spacingY).pow(0.4)
        val isInDegrees = grid.projection === Equirectangular
        val metresX = if (isInDegrees) pixel * max(cos(middle / Equirectangular.METRES_PER_DEGREE * PI / 180), 0.01) else pixel
        var isEmpty = true
        val pixels = IntArray(TILE_SIZE * TILE_SIZE) {
            val at = (it / TILE_SIZE + 1) * WIDTH + it % TILE_SIZE + 1
            if (heights[at].isNaN()) return@IntArray 0
            isEmpty = false
            style.pixel(heights[at], slope(heights, at - 1, at, at + 1, metresX), slope(heights, at + WIDTH, at, at - WIDTH, pixel), contrast)
        }
        return if (isEmpty) null else PixelImage(TILE_SIZE, TILE_SIZE, pixels)
    }

    private fun slope(heights: FloatArray, before: Int, at: Int, after: Int, metres: Double): Double {
        val low = if (heights[before].isNaN()) at else before
        val high = if (heights[after].isNaN()) at else after
        return if (low == high) 0.0 else (heights[high] - heights[low]) / (metres * if (low == at || high == at) 1 else 2)
    }

    public companion object {
        private const val TILE_SIZE = 256

        /** A tile with one more pixel on each side. */
        private const val WIDTH = TILE_SIZE + 2
        private const val EDGE = 1e-6

        /** From dark blue for the deep sea to a light one, and green for ground that falls dry. */
        public val DEPTHS: HeightStyle = HeightStyle(
            listOf(
                -5000.0 to 0x0B1D3F, -1000.0 to 0x123A6B, -200.0 to 0x1E5F9A, -50.0 to 0x3C8DC5, -20.0 to 0x6DB5DD, -10.0 to 0x9AD0E8,
                -2.0 to 0xC9E8EF, 0.0 to 0xE4F3EC, 0.1 to 0x9CC0A0, 10.0 to 0x7FA886,
            ),
            shading = 0.5f, exaggeration = 2.0,
        )

        /**
         * One colour for each range of depths, as on nautical charts.
         *
         * @param colors depths in metres, from shallow to deep, with the colour that counts from there on. The first colour also
         *   counts for everything above.
         */
        public fun bands(colors: List<Pair<Double, Int>>, shading: Float = 0.5f): HeightStyle {
            require(colors.isNotEmpty() && colors.zipWithNext().all { (a, b) -> a.first <= b.first }) { "Depths must go from shallow to deep" }
            val limits = colors.indices.drop(1).filter { it == colors.lastIndex || colors[it].first < colors[it + 1].first }
            if (limits.isEmpty()) return HeightStyle(listOf(0.0 to colors[0].second), shading, exaggeration = 2.0)
            // Heights are rounded down to steps, so the limits are a step deeper. Water never looks deeper than it is.
            val step = max((colors[limits.last()].first - colors[limits.first()].first) / 2000, 0.001)
            val heights = ArrayList<Pair<Double, Int>>()
            for (at in limits.indices.reversed()) {
                val height = -colors[limits[at]].first - step
                heights += height - step / 4 to colors[limits[at]].second
                heights += height to colors[if (at == 0) 0 else limits[at - 1]].second
            }
            return HeightStyle(heights, shading, exaggeration = 2.0)
        }
    }
}
