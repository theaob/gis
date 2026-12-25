package aob.gis.raster

import aob.gis.geometry.Bounds
import aob.gis.projection.Epsg
import aob.gis.projection.Equirectangular
import aob.gis.projection.Projection
import aob.gis.projection.inverse

/**
 * Measured depths of the sea at equal steps, from a file in the format S-102 of the IHO (HDF5, `.h5`). It is one of the formats
 * of S-100, next to the charts of S-101. Show it on a map with a [DepthSource].
 *
 * @property epsg number of the coordinate system in the EPSG register.
 * @property area what it covers, in the metres of [projection].
 * @property spacingX metres of [projection] from one depth to the next, and [spacingY] from one row to the next.
 * @property verticalDatum what the depths are measured from, by its number in S-100, or null if the file doesn't tell. 12 is the
 *   mean lower low water, for example, and 23 the lowest astronomical tide.
 */
public class DepthGrid private constructor(
    private val table: Hdf5File.Table,
    public val epsg: Int,
    internal val projection: Projection,
    public val area: Bounds,
    public val spacingX: Double,
    public val spacingY: Double,
    public val verticalDatum: Int?,
) {
    public val columns: Int get() = table.columns
    public val rows: Int get() = table.rows
    internal val blockColumns get() = table.blockColumns
    internal val blockRows get() = table.blockRows

    /** What it covers in degrees. */
    public val bounds: Bounds = DoubleArray(4 * EDGE_STEPS * 2) {
        // Along the edges, which are not straight in degrees.
        val part = (it / 2 % EDGE_STEPS) / (EDGE_STEPS - 1.0)
        val side = it / 2 / EDGE_STEPS
        if (it % 2 == 0) area.minX + area.width * (if (side < 2) part else side - 2.0) else area.minY + area.height * (if (side < 2) side.toDouble() else part)
    }.let { edge ->
        val places = projection.inverse(edge)
        val longitudes = places.filterIndexed { at, _ -> at % 2 == 0 }
        val latitudes = places.filterIndexed { at, _ -> at % 2 == 1 }
        Bounds(longitudes.min(), latitudes.min(), longitudes.max(), latitudes.max())
    }

    /** Decoded blocks, the one used last at the end. */
    private val blocks = LinkedHashMap<Int, FloatArray>()

    /** Heights of a block, which are depths below 0, or NaN where nothing was measured. Row 0 is in the south. */
    internal fun block(row: Int, column: Int): FloatArray {
        val key = row * (columns / blockColumns + 1) + column
        val block = blocks.remove(key) ?: (table.block(row, column) ?: FloatArray(blockRows * blockColumns) { NOTHING }).also {
            for (i in it.indices) it[i] = if (it[i] < NOTHING) -it[i] else Float.NaN
        }
        blocks[key] = block
        while (blocks.size > 1 && blocks.size.toLong() * blockRows * blockColumns > CACHED_DEPTHS) blocks.remove(blocks.keys.first())
        return block
    }

    /** The highest of each [REDUCTION] × [REDUCTION] heights, for views from far away. */
    internal val overview: FloatArray by lazy(LazyThreadSafetyMode.NONE) {
        val width = overviewColumns
        val result = FloatArray(width * ((rows - 1) / REDUCTION + 1)) { Float.NaN }
        for (blockRow in 0..(rows - 1) / blockRows) for (blockColumn in 0..(columns - 1) / blockColumns) {
            val block = block(blockRow, blockColumn)
            val top = blockRow * blockRows
            val left = blockColumn * blockColumns
            for (y in 0 until minOf(blockRows, rows - top)) for (x in 0 until minOf(blockColumns, columns - left)) {
                val height = block[y * blockColumns + x]
                val at = (top + y) / REDUCTION * width + (left + x) / REDUCTION
                if (!height.isNaN() && !(result[at] >= height)) result[at] = height
            }
        }
        result
    }
    internal val overviewColumns: Int get() = (columns - 1) / REDUCTION + 1

    public companion object {
        internal const val REDUCTION: Int = 16

        private const val EDGE_STEPS = 9

        /** S-102 writes this depth where nothing was measured. */
        private const val NOTHING = 1_000_000f

        /** 16 MB for each file. */
        private const val CACHED_DEPTHS = 4_000_000L

        /**
         * Opens a file. All of it is loaded, but the depths are only unpacked when they are needed.
         *
         * @throws RasterException if it is not a depth grid that can be read.
         */
        public suspend fun open(file: ByteSource): DepthGrid {
            enterFileThread()
            if (file.size > MOST_BYTES) throw RasterException("The depth grid is too large")
            val root = Hdf5File(file.read(0, file.size.toInt())).root
            val coverage = root.child("BathymetryCoverage") ?: throw RasterException("This HDF5 file is not a depth grid (S-102)")
            val grid = coverage.children.keys.firstOrNull { it.startsWith("BathymetryCoverage.") }?.let(coverage::child)
            val table = grid?.child("Group_001")?.child("values")?.table("depth") ?: throw RasterException("The depth grid has no depths")
            val epsg = (root.numbers["horizontalCRS"] ?: root.numbers["horizontalDatumValue"])?.toInt()
                ?: throw RasterException("The depth grid does not say which coordinates it uses")
            val projection = Epsg.projection(epsg) ?: throw RasterException("The depth grid uses EPSG:$epsg, which is not supported")
            val metres = if (projection === Equirectangular) Equirectangular.METRES_PER_DEGREE else 1.0
            fun number(name: String) = (grid.numbers[name] ?: throw RasterException("The depth grid has no $name")) * metres
            val spacingX = number("gridSpacingLongitudinal")
            val spacingY = number("gridSpacingLatitudinal")
            // The origin is the middle of the cell in the south west.
            val left = number("gridOriginLongitude") - spacingX / 2
            val bottom = number("gridOriginLatitude") - spacingY / 2
            val area = Bounds(left, bottom, left + table.columns * spacingX, bottom + table.rows * spacingY)
            if (!(spacingX > 0 && spacingY > 0) || !area.width.isFinite() || !area.height.isFinite()) throw RasterException("The depth grid has no size")
            return DepthGrid(table, epsg, projection, area, spacingX, spacingY, root.numbers["verticalDatum"]?.toInt())
        }

        private const val MOST_BYTES = 1_000_000_000L
    }
}
