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
 * Put it on a map with [aob.gis.map.RasterLayer], and ask for single places with [heightAt] and [slopeAt].
 * [contours] finds lines of equal height, and [ContourLayer] shows them.
 */
public class DtedSource(public val files: List<DtedFile>, style: TerrainStyle = HeightStyle.RELIEF) : TileSource {
    /**
     * Leaves flat places at height 0 clear, so that a map under the terrain shows its sea there. Call
     * [aob.gis.map.RasterLayer.reload] after a change.
     */
    @Volatile
    public var isSeaClear: Boolean = false

    /** Call [aob.gis.map.RasterLayer.reload] after a change, to draw the pictures again. */
    @Volatile
    public var style: TerrainStyle = style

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
        var maxZoom = 0
        while (180.0 / TILE_SIZE / (1 shl maxZoom) > finestSpacing) maxZoom++
        grid = TileGrid.geographic(maxZoom = maxZoom, tileSize = TILE_SIZE, area = area)
    }

    /**
     * The height at a place in metres above sea level, between the four nearest heights in the
     * file, or null where no file knows it. On the desktop it resumes on another thread.
     */
    public suspend fun heightAt(longitude: Double, latitude: Double): Double? =
        heightsAt(doubleArrayOf(longitude, latitude))[0].takeUnless { it.isNaN() }?.toDouble()

    /**
     * The heights at many places, as [heightAt], or `NaN` where no file knows it. It is much faster
     * than asking for each one, above all if the places are close together.
     *
     * @param places `longitude, latitude` pairs. The height of a place that is `NaN` is unknown.
     * @param spacing metres between the places. If the files are finer, averages are used. 0 uses
     *   every detail.
     */
    public suspend fun heightsAt(places: DoubleArray, spacing: Double = 0.0): FloatArray {
        require(places.size % 2 == 0) { "Places are pairs of longitude and latitude" }
        enterFileThread()
        val heights = FloatArray(places.size / 2) { Float.NaN }
        gate.pass { lookUp(places, heights, spacing / METRES_PER_DEGREE) }
        return heights
    }

    /** Metres between the heights of the finest file near any of these places, or null without files there. */
    internal fun finestSpacing(places: DoubleArray): Double? {
        var finest = Double.POSITIVE_INFINITY
        for (i in places.indices step 2) {
            val x = (floor(places[i]).toInt() + 180).mod(360) - 180
            val file = files[cells[cellKey(x, floor(places[i + 1]).toInt())]?.first() ?: continue]
            // Meridians come together towards the poles, so columns are often closer than rows.
            val east = file.spacingX * max(cos(places[i + 1] * PI / 180), 0.01)
            finest = minOf(finest, minOf(east, file.spacingY) * METRES_PER_DEGREE)
        }
        return finest.takeIf { it.isFinite() }
    }

    /**
     * How steep the land is at a place, and where it faces, or null where no file knows the height. It is
     * measured between the neighbouring heights of the finest file there, so with a spacing of 90 metres
     * a small cliff counts as a gentle slope.
     */
    public suspend fun slopeAt(longitude: Double, latitude: Double): Slope? {
        enterFileThread()
        val place = Window(longitude, latitude, 1e-9, 1, 1)
        gate.pass { fill(place) }
        if (place.heights[0].isNaN()) return null
        val pixel = files[place.lastFile].spacingY
        val window = Window(longitude - MARGIN * pixel, latitude + MARGIN * pixel, pixel, 2 * MARGIN + 1, 2 * MARGIN + 1)
        gate.pass { fill(window) }
        val at = MARGIN * window.width + MARGIN
        return Slope.of(window.slopeX(at, window.metresX(MARGIN)), window.slopeY(at))
    }

    /**
     * Lines of equal height.
     *
     * @param area longitudes and latitudes in degrees. It can reach past longitude 180, and so do the lines then.
     * @param interval metres of height from one line to the next. One of the lines is at sea level.
     * @param spacing how fine the lines are, in degrees. If it is more than the spacing of the files, the heights
     *   are averages. It must not divide the area into more than 4 million steps.
     */
    public suspend fun contours(area: Bounds, interval: Double, spacing: Double = finestSpacing): List<ContourLine> =
        contours(area, interval, spacing, null)

    internal suspend fun contours(area: Bounds, interval: Double, spacing: Double, slices: Slices?): List<ContourLine> {
        require(interval > 0) { "The interval must be above 0, but was $interval" }
        require(spacing > 0) { "The spacing must be above 0, but was $spacing" }
        enterFileThread()
        val part = partWithHeights(area)
        if (part.isEmpty) return emptyList()
        // Steps that don't depend on the area give the same lines for the next one.
        val left = floor(part.minX / spacing + EDGE)
        val bottom = maxOf(floor(part.minY / spacing + EDGE), ceil(-90 / spacing - EDGE))
        val columns = ceil(part.maxX / spacing - EDGE) - left + 1
        val rows = minOf(ceil(part.maxY / spacing - EDGE), floor(90 / spacing + EDGE)) - bottom + 1
        require(columns * rows <= MAX_CONTOUR_HEIGHTS) { "The area is too large for contour lines with a spacing of $spacing degrees" }
        if (columns < 2 || rows < 2) return emptyList()
        val window = Window(left * spacing, (bottom + rows - 1) * spacing, spacing, columns.toInt(), rows.toInt())
        for (first in 0 until window.width step COLUMNS_AT_ONCE) {
            gate.pass { fill(window, first, minOf(first + COLUMNS_AT_ONCE, window.width) - 1) }
            slices?.pause()
        }
        return ContourTracer(window.heights, window.width, window.height, slices).trace(interval) { x, y, target, at ->
            target[at] = window.west + x * spacing
            target[at + 1] = window.north - y * spacing
        }
    }

    /** Degrees between two heights of the finest file. */
    public val finestSpacing: Double get() = files.minOf { it.spacingY }

    /** Leaves out what lies beyond the files. */
    private fun partWithHeights(area: Bounds): Bounds {
        val degree = Equirectangular.METRES_PER_DEGREE
        val known = with(grid.area) { Bounds(minX / degree, minY / degree, maxX / degree, maxY / degree) }
        val south = maxOf(area.minY, known.minY)
        val north = minOf(area.maxY, known.maxY)
        val parts = listOf(-360, 0, 360).map { maxOf(area.minX, known.minX + it) to minOf(area.maxX, known.maxX + it) }
            .filter { it.first < it.second }
        if (south >= north || parts.isEmpty()) return Bounds.EMPTY
        return Bounds(parts.minOf { it.first }, south, parts.maxOf { it.second }, north)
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
        // Several tiles can wait for a server at the same time.
        prepare(window)
        // One tile at a time, because neighbours often need the same blocks.
        gate.pass { fill(window) }
        return draw(window, style)
    }

    private suspend fun prepare(window: Window) {
        val south = floor(window.north - (window.height - 1) * window.pixel).toInt()
        val east = floor(window.west + (window.width - 1) * window.pixel).toInt()
        val needed = LinkedHashSet<Int>()
        for (y in south..floor(window.north).toInt()) {
            for (x in floor(window.west).toInt()..east) {
                cells[cellKey((x + 180).mod(360) - 180, y)]?.let(needed::addAll)
            }
        }
        for (index in needed) files[index].prepare(factor(window.pixel / files[index].spacingY))
    }

    private fun draw(window: Window, style: TerrainStyle): PixelImage? {
        val pixels = IntArray(TILE_SIZE * TILE_SIZE)
        // Averaging flattens the land, so views from far away need more contrast.
        val contrast = max(1.0, window.pixel * METRES_PER_DEGREE / FULL_DETAIL_METRES).pow(0.4)
        var isEmpty = true
        for (y in 0 until TILE_SIZE) {
            val metresX = window.metresX(y + MARGIN)
            for (x in 0 until TILE_SIZE) {
                val at = (y + MARGIN) * window.width + x + MARGIN
                val height = window.heights[at]
                if (height.isNaN()) continue
                val slopeX = window.slopeX(at, metresX)
                val slopeY = window.slopeY(at)
                // On the coast, the sea is still flat in one direction.
                if (isSeaClear && height == 0f && (slopeX == 0.0 || slopeY == 0.0)) continue
                isEmpty = false
                pixels[y * TILE_SIZE + x] = style.pixel(height, slopeX, slopeY, contrast)
            }
        }
        return if (isEmpty) null else PixelImage(TILE_SIZE, TILE_SIZE, pixels)
    }

    /** Heights at equal steps in degrees, row by row from the north west. NaN where none is known. */
    private class Window(val west: Double, val north: Double, val pixel: Double, val width: Int, val height: Int) {
        /** The file that the last heights came from. */
        var lastFile = -1

        val heights = FloatArray(width * height) { Float.NaN }

        /** Pixels from one height of the file to the next. Slopes are measured over this distance. */
        val reachX = ByteArray(width * height)
        val reachY = ByteArray(width * height)

        /** Metres from one height to the next in a row. */
        fun metresX(row: Int): Double =
            pixel * METRES_PER_DEGREE * max(cos((north - row * pixel) * PI / 180), 0.01)

        /** Metres of climb for each metre to the east. The heights within reach must be in the window. */
        fun slopeX(at: Int, metresX: Double): Double {
            val reach = reachX[at].toInt()
            return slope(at - reach, at, at + reach, metresX * reach)
        }

        /** The same to the north. */
        fun slopeY(at: Int): Double {
            val reach = reachY[at].toInt()
            return slope(at + reach * width, at, at - reach * width, pixel * METRES_PER_DEGREE * reach)
        }

        private fun slope(before: Int, at: Int, after: Int, metres: Double): Double {
            val low = heights[before]
            val high = heights[after]
            return when {
                low.isNaN() && high.isNaN() -> 0.0
                low.isNaN() -> (high - heights[at]) / metres
                high.isNaN() -> (heights[at] - low) / metres
                else -> (high - low) / (2 * metres)
            }
        }
    }

    /** Finds the heights of all columns, or of some. */
    private suspend fun fill(window: Window, first: Int = 0, last: Int = window.width - 1) {
        val west = window.west + first * window.pixel
        val east = window.west + last * window.pixel
        val south = window.north - (window.height - 1) * window.pixel
        for (y in floor(south).toInt()..floor(window.north).toInt()) {
            for (x in floor(west).toInt()..floor(east).toInt()) {
                fillCell(window, x, y, first, last)
                // The last row and column of a file lie on the edge of the next square.
                if (window.width == 1 && window.heights[0].isNaN()) {
                    if (window.west == x.toDouble()) fillCell(window, x - 1, y)
                    if (window.north == y.toDouble()) fillCell(window, x, y - 1)
                    if (window.west == x.toDouble() && window.north == y.toDouble()) fillCell(window, x - 1, y - 1)
                }
            }
        }
    }

    private suspend fun lookUp(places: DoubleArray, heights: FloatArray, spacing: Double) {
        var area = Bounds(Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY)
        for (i in places.indices step 2) {
            val x = places[i]
            val y = places[i + 1]
            if (x.isNaN() || y.isNaN()) continue
            area = Bounds(minOf(area.minX, x), minOf(area.minY, y), maxOf(area.maxX, x), maxOf(area.maxY, y))
        }
        if (!(area.minX <= area.maxX)) return
        // The last row and column of a file lie on the edge of the next square.
        for (y in floor(area.minY - EDGE).toInt()..floor(area.maxY + EDGE).toInt()) {
            for (x in floor(area.minX - EDGE).toInt()..floor(area.maxX + EDGE).toInt()) {
                for (index in cells[cellKey((x + 180).mod(360) - 180, y)] ?: continue) lookUpIn(index, places, heights, spacing)
            }
        }
    }

    /** Fills in the heights that this file knows and no other one has given yet. */
    private suspend fun lookUpIn(index: Int, places: DoubleArray, heights: FloatArray, spacing: Double) {
        val area = files[index].area
        val reduction = reduction(index, factor(spacing / files[index].spacingY))
        val rows = reduction.rows
        val stepX = area.width / (reduction.columns - 1)
        val stepY = area.height / (rows - 1)

        /** The column of a place, or -1 if it is outside the file or known already. */
        fun column(i: Int): Double {
            val y = places[2 * i + 1]
            if (!heights[i].isNaN() || !(y >= area.minY - EDGE && y <= area.maxY + EDGE)) return -1.0
            var x = places[2 * i]
            if (x < area.minX - EDGE) x += 360 else if (x > area.maxX + EDGE) x -= 360
            if (!(x >= area.minX - EDGE && x <= area.maxX + EDGE)) return -1.0
            return ((x - area.minX) / stepX).coerceIn(0.0, reduction.columns - 1.0)
        }

        var first = Double.POSITIVE_INFINITY
        var last = -1.0
        for (i in heights.indices) {
            val column = column(i)
            if (column < 0) continue
            first = minOf(first, column)
            last = maxOf(last, column)
        }
        if (last < 0) return
        val firstBlock = minOf(first.toInt(), reduction.columns - 2) / BLOCK_COLUMNS
        val lastBlock = minOf(last.toInt() + 1, reduction.columns - 1) / BLOCK_COLUMNS
        val loaded = Array(lastBlock - firstBlock + 1) { block(index, reduction, firstBlock + it) }
        for (i in heights.indices) {
            val x = column(i)
            if (x < 0) continue
            val west = minOf(x.toInt(), reduction.columns - 2)
            val y = ((places[2 * i + 1] - area.minY) / stepY).coerceIn(0.0, rows - 1.0)
            val south = minOf(y.toInt(), rows - 2)
            val westBlock = loaded[west / BLOCK_COLUMNS - firstBlock]
            val eastBlock = loaded[(west + 1) / BLOCK_COLUMNS - firstBlock]
            val westAt = west % BLOCK_COLUMNS * rows + south
            val eastAt = (west + 1) % BLOCK_COLUMNS * rows + south
            heights[i] = between(
                westBlock[westAt], eastBlock[eastAt], westBlock[westAt + 1], eastBlock[eastAt + 1],
                (x - west).toFloat(), (y - south).toFloat(),
            )
        }
    }

    private suspend fun fillCell(window: Window, x: Int, y: Int, first: Int = 0, last: Int = window.width - 1) {
        val wrapped = (x + 180).mod(360) - 180
        val shift = (x - wrapped).toDouble()
        for (index in cells[cellKey(wrapped, y)] ?: return) {
            val area = files[index].area
            if (fillFrom(window, index, Bounds(area.minX + shift, area.minY, area.maxX + shift, area.maxY), first, last)) return
        }
    }

    /** Fills what is still unknown, and returns true if other files can add nothing to this square. */
    private suspend fun fillFrom(window: Window, index: Int, area: Bounds, first: Int, last: Int): Boolean {
        val pixel = window.pixel
        val left = ceil((area.minX - window.west) / pixel - EDGE).toInt().coerceAtLeast(first)
        val right = floor((area.maxX - window.west) / pixel + EDGE).toInt().coerceAtMost(last)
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
                    window.lastFile = index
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
        reductions.getOrPut((index.toLong() shl 32) or factor.toLong()) {
            DtedFile.Reduction(files[index].columns, files[index].rows, factor)
        }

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
        const val COLUMNS_AT_ONCE = 64
        const val MAX_CONTOUR_HEIGHTS = 4_000_000.0

        /** Allows for rounding at the edge of a file. */
        const val EDGE = 1e-6
        const val METRES_PER_DEGREE = 111_195.0
        const val FULL_DETAIL_METRES = 90.0

        fun cellKey(x: Int, y: Int): Int = (y + 90) * 360 + x + 180
    }
}
