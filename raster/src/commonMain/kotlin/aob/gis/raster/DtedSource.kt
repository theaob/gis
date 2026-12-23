package aob.gis.raster

import aob.gis.geometry.Bounds
import aob.gis.map.PixelImage
import aob.gis.map.RasterImage
import aob.gis.map.TileGrid
import aob.gis.map.TileSource
import aob.gis.projection.Equirectangular
import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * A height map from any number of DTED files, which can have different levels. Where files overlap,
 * the finest one that knows the height is used.
 *
 * Put it on a map with [aob.gis.map.RasterLayer], and ask for single heights with [heightAt].
 */
public class DtedSource(public val files: List<DtedFile>, style: HeightStyle = HeightStyle.RELIEF) : TileSource {
    /** Call [aob.gis.map.RasterLayer.reload] after a change, to draw the pictures again. */
    @Volatile
    public var style: HeightStyle = style

    override val grid: TileGrid

    /** The files in each square of one degree, the finest first. */
    private val cells = HashMap<Int, MutableList<Int>>()
    private val reductions = HashMap<Long, DtedFile.Reduction>()

    /** Pieces of files, the one used last at the end. */
    private val blocks = LinkedHashMap<Long, ShortArray>()
    private var cachedHeights = 0
    private val gate = Gate()

    init {
        require(files.isNotEmpty()) { "A height map needs at least one file" }
        for (index in files.indices.sortedBy { files[it].spacingY }) {
            val area = files[index].area
            for (y in floor(area.minY + EDGE).toInt()..<ceil(area.maxY - EDGE).toInt()) {
                for (x in floor(area.minX + EDGE).toInt()..<ceil(area.maxX - EDGE).toInt()) {
                    cells.getOrPut(cellKey(x, y)) { ArrayList(1) } += index
                }
            }
        }
        val degree = Equirectangular.METRES_PER_DEGREE
        val area = Bounds(
            files.minOf { it.area.minX } * degree, files.minOf { it.area.minY } * degree,
            files.maxOf { it.area.maxX } * degree, files.maxOf { it.area.maxY } * degree,
        )
        val finest = files.minOf { it.spacingY }
        var maxZoom = 0
        while (180.0 / TILE_SIZE / (1 shl maxZoom) > finest) maxZoom++
        grid = TileGrid.geographic(maxZoom = maxZoom, tileSize = TILE_SIZE, area = area)
    }

    /**
     * The height at a place in metres above sea level, between the four nearest heights in the
     * file, or null where no file knows it. On the desktop it resumes on another thread.
     */
    public suspend fun heightAt(longitude: Double, latitude: Double): Double? {
        enterFileThread()
        val window = Window(longitude, latitude, 1e-9, 1, 1)
        gate.pass { fill(window) }
        return window.heights[0].takeUnless { it.isNaN() }?.toDouble()
    }

    /**
     * About the lowest and the highest height of all files, for the colours of a [HeightStyle]. It
     * looks at averages, so single peaks can be higher.
     */
    public suspend fun heightRange(): ClosedFloatingPointRange<Double>? {
        enterFileThread()
        var lowest = Int.MAX_VALUE
        var highest = Int.MIN_VALUE
        for (index in files.indices) gate.pass {
            val file = files[index]
            val reduction = reduction(index, factor(max(file.columns, file.rows) / RANGE_SAMPLES.toDouble()))
            for (number in 0..(reduction.columns - 1) / BLOCK_COLUMNS) {
                for (height in block(index, reduction, number)) {
                    if (height == DtedFile.UNKNOWN) continue
                    lowest = minOf(lowest, height.toInt())
                    highest = maxOf(highest, height.toInt())
                }
            }
        }
        return if (lowest > highest) null else lowest.toDouble()..highest.toDouble()
    }

    override suspend fun load(zoom: Int, column: Int, row: Int): RasterImage? {
        enterFileThread()
        val pixel = 180.0 / TILE_SIZE / (1 shl zoom)
        // Slopes at the edge of the picture need the heights beyond it.
        val window = Window(
            west = -180 + (column * TILE_SIZE - MARGIN + 0.5) * pixel,
            north = 90 - (row * TILE_SIZE - MARGIN + 0.5) * pixel,
            pixel, TILE_SIZE + 2 * MARGIN, TILE_SIZE + 2 * MARGIN,
        )
        // One tile at a time, because neighbours often need the same blocks.
        gate.pass { fill(window) }
        return draw(window, style)
    }

    private fun draw(window: Window, style: HeightStyle): PixelImage? {
        val heights = window.heights
        val pixels = IntArray(TILE_SIZE * TILE_SIZE)
        val metres = window.pixel * METRES_PER_DEGREE
        // Averaging flattens the land, so views from far away need more contrast.
        val contrast = max(1.0, metres / FULL_DETAIL_METRES).pow(0.4)
        var isEmpty = true
        for (y in 0 until TILE_SIZE) {
            val latitude = window.north - (y + MARGIN) * window.pixel
            val metresX = metres * max(cos(latitude * PI / 180), 0.01)
            for (x in 0 until TILE_SIZE) {
                val at = (y + MARGIN) * window.width + x + MARGIN
                val height = heights[at]
                if (height.isNaN()) continue
                isEmpty = false
                val reachX = window.reachX[at].toInt()
                val reachY = window.reachY[at].toInt() * window.width
                val slopeX = slope(heights, at - reachX, at, at + reachX, metresX * window.reachX[at])
                val slopeY = slope(heights, at + reachY, at, at - reachY, metres * window.reachY[at])
                pixels[y * TILE_SIZE + x] = style.pixel(height, slopeX * contrast, slopeY * contrast)
            }
        }
        return if (isEmpty) null else PixelImage(TILE_SIZE, TILE_SIZE, pixels)
    }

    private fun slope(heights: FloatArray, before: Int, at: Int, after: Int, metres: Double): Double {
        val low = heights[before]
        val high = heights[after]
        return when {
            low.isNaN() && high.isNaN() -> 0.0
            low.isNaN() -> (high - heights[at]) / metres
            high.isNaN() -> (heights[at] - low) / metres
            else -> (high - low) / (2 * metres)
        }
    }

    /** Heights at equal steps in degrees, row by row from the north west. NaN where none is known. */
    private class Window(val west: Double, val north: Double, val pixel: Double, val width: Int, val height: Int) {
        val heights = FloatArray(width * height) { Float.NaN }

        /** Pixels from one height of the file to the next. Slopes are measured over this distance. */
        val reachX = ByteArray(width * height)
        val reachY = ByteArray(width * height)
    }

    private suspend fun fill(window: Window) {
        val east = window.west + (window.width - 1) * window.pixel
        val south = window.north - (window.height - 1) * window.pixel
        for (y in floor(south).toInt()..floor(window.north).toInt()) {
            for (x in floor(window.west).toInt()..floor(east).toInt()) {
                fillCell(window, x, y)
                // The last row and column of a file lie on the edge of the next square.
                if (window.width == 1 && window.heights[0].isNaN()) {
                    if (window.west == x.toDouble()) fillCell(window, x - 1, y)
                    if (window.north == y.toDouble()) fillCell(window, x, y - 1)
                    if (window.west == x.toDouble() && window.north == y.toDouble()) fillCell(window, x - 1, y - 1)
                }
            }
        }
    }

    private suspend fun fillCell(window: Window, x: Int, y: Int) {
        val wrapped = (x + 180).mod(360) - 180
        val shift = (x - wrapped).toDouble()
        for (index in cells[cellKey(wrapped, y)] ?: return) {
            val area = files[index].area
            if (fillFrom(window, index, Bounds(area.minX + shift, area.minY, area.maxX + shift, area.maxY))) return
        }
    }

    /** Fills what is still unknown, and returns true if other files can add nothing to this square. */
    private suspend fun fillFrom(window: Window, index: Int, area: Bounds): Boolean {
        val pixel = window.pixel
        val left = ceil((area.minX - window.west) / pixel - EDGE).toInt().coerceAtLeast(0)
        val right = floor((area.maxX - window.west) / pixel + EDGE).toInt().coerceAtMost(window.width - 1)
        val top = ceil((window.north - area.maxY) / pixel - EDGE).toInt().coerceAtLeast(0)
        val bottom = floor((window.north - area.minY) / pixel + EDGE).toInt().coerceAtMost(window.height - 1)
        if (left > right || top > bottom) return false

        val reduction = reduction(index, factor(pixel / files[index].spacingY))
        val rows = reduction.rows
        val stepX = area.width / (reduction.columns - 1)
        val stepY = area.height / (rows - 1)
        val reachX = (stepX / pixel).coerceIn(1.0, MARGIN.toDouble()).roundToInt().toByte()
        val reachY = (stepY / pixel).coerceIn(1.0, MARGIN.toDouble()).roundToInt().toByte()

        fun placeX(column: Int) = ((window.west + column * pixel - area.minX) / stepX).coerceIn(0.0, reduction.columns - 1.0)
        val firstBlock = placeX(left).toInt() / BLOCK_COLUMNS
        val lastBlock = minOf(placeX(right).toInt() + 1, reduction.columns - 1) / BLOCK_COLUMNS
        val loaded = Array(lastBlock - firstBlock + 1) { block(index, reduction, firstBlock + it) }

        var isComplete = area.width > 1 - EDGE && area.height > 1 - EDGE
        for (column in left..right) {
            val x = placeX(column)
            val west = minOf(x.toInt(), reduction.columns - 2)
            val shareX = (x - west).toFloat()
            val westBlock = loaded[west / BLOCK_COLUMNS - firstBlock]
            val eastBlock = loaded.getOrElse((west + 1) / BLOCK_COLUMNS - firstBlock) { westBlock }
            val westAt = west % BLOCK_COLUMNS * rows
            val eastAt = (west + 1) % BLOCK_COLUMNS * rows
            for (row in top..bottom) {
                val at = row * window.width + column
                if (!window.heights[at].isNaN()) continue
                val y = ((window.north - row * pixel - area.minY) / stepY).coerceIn(0.0, rows - 1.0)
                val south = minOf(y.toInt(), rows - 2)
                val height = between(
                    westBlock[westAt + south], eastBlock[eastAt + south],
                    westBlock[westAt + south + 1], eastBlock[eastAt + south + 1],
                    shareX, (y - south).toFloat(),
                )
                if (height.isNaN()) {
                    isComplete = false
                } else {
                    window.heights[at] = height
                    window.reachX[at] = reachX
                    window.reachY[at] = reachY
                }
            }
        }
        return isComplete
    }

    /** Mixes four heights. Unknown ones are left out, unless the place is nearest to one of them. */
    private fun between(
        southWest: Short, southEast: Short, northWest: Short, northEast: Short, x: Float, y: Float,
    ): Float {
        val unknown = DtedFile.UNKNOWN
        if (southWest != unknown && southEast != unknown && northWest != unknown && northEast != unknown) {
            val south = southWest + (southEast - southWest) * x
            val north = northWest + (northEast - northWest) * x
            return south + (north - south) * y
        }
        val nearest = if (y < 0.5f) (if (x < 0.5f) southWest else southEast) else (if (x < 0.5f) northWest else northEast)
        if (nearest == unknown) return Float.NaN
        var sum = 0f
        var weights = 0f
        fun add(height: Short, weight: Float) {
            if (height == unknown) return
            sum += height * weight
            weights += weight
        }
        add(southWest, (1 - x) * (1 - y))
        add(southEast, x * (1 - y))
        add(northWest, (1 - x) * y)
        add(northEast, x * y)
        return sum / weights
    }

    /** The largest power of two that skips no detail at this many heights per pixel. */
    private fun factor(heightsPerPixel: Double): Int {
        var factor = 1
        while (factor * 2 <= heightsPerPixel * 1.01 && factor < MAX_FACTOR) factor *= 2
        return factor
    }

    private fun reduction(index: Int, factor: Int): DtedFile.Reduction =
        reductions.getOrPut((index.toLong() shl 32) or factor.toLong()) { files[index].Reduction(factor) }

    private suspend fun block(index: Int, reduction: DtedFile.Reduction, number: Int): ShortArray {
        val key = (index.toLong() shl 32) or (reduction.factor.toLong() shl 12) or number.toLong()
        val known = blocks.remove(key)
        if (known != null) {
            blocks[key] = known
            return known
        }
        val first = number * BLOCK_COLUMNS
        val block = files[index].read(reduction, first, minOf(BLOCK_COLUMNS, reduction.columns - first))
        blocks[key] = block
        cachedHeights += block.size
        while (cachedHeights > MAX_CACHED_HEIGHTS && blocks.size > 1) {
            cachedHeights -= checkNotNull(blocks.remove(blocks.keys.first())).size
        }
        return block
    }

    private companion object {
        const val TILE_SIZE = 256

        /** Pixels around a tile. A coarse file next to a fine one is enlarged up to 10 times. */
        const val MARGIN = 12
        const val BLOCK_COLUMNS = 64
        const val MAX_FACTOR = 1 shl 14

        /** 32 MB. */
        const val MAX_CACHED_HEIGHTS = 1 shl 24
        const val RANGE_SAMPLES = 16

        /** Allows for rounding at the edge of a file. */
        const val EDGE = 1e-6
        const val METRES_PER_DEGREE = 111_195.0
        const val FULL_DETAIL_METRES = 90.0

        fun cellKey(x: Int, y: Int): Int = (y + 90) * 360 + x + 180
    }
}
