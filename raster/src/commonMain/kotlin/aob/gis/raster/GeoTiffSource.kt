package aob.gis.raster

import aob.gis.geometry.Bounds
import aob.gis.map.PixelImage
import aob.gis.map.RasterImage
import aob.gis.map.TileGrid
import aob.gis.map.TileSource
import aob.gis.projection.Epsg
import aob.gis.projection.Equirectangular
import aob.gis.projection.Projection
import aob.gis.text.toNumberOrNull
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max

/**
 * A picture with a place on the map, such as a satellite image or a scanned map. Open a GeoTIFF or
 * BigTIFF file with [open].
 *
 * It reads gray, colour and palette pictures with up to 8 bits per colour, uncompressed or with
 * Deflate, LZW, PackBits or JPEG. Large files should contain overviews (`gdaladdo` adds them).
 * Without them, a view of the whole picture must read all of the file.
 */
public class GeoTiffSource private constructor(
    private val file: TiffFile,
    private val levels: List<TiffFile.Directory>,
    private val noData: Int?,
    override val grid: TileGrid,
) : TileSource {
    /** Size of the picture in pixels. */
    public val width: Int get() = levels[0].width
    public val height: Int get() = levels[0].height

    /** Decoded blocks, the one used last at the end. */
    private val blocks = LinkedHashMap<Long, IntArray>()
    private var blockPixels = 0L
    private val gate = Gate()

    override suspend fun load(zoom: Int, column: Int, row: Int): RasterImage? {
        enterFileThread()
        // One tile at a time, because neighbours often need the same blocks.
        return gate.pass { readTile(zoom, column, row) }
    }

    private suspend fun readTile(zoom: Int, column: Int, row: Int): RasterImage? {
        val tile = grid.bounds(zoom, column, row)
        val area = grid.area
        val pixelMetres = tile.width / TILE_SIZE
        // The smallest copy that still has enough pixels, with some room for uneven sizes.
        val index = levels.indexOfLast { area.width / it.width <= pixelMetres * 1.01 }.coerceAtLeast(0)
        val level = levels[index]
        val scaleX = level.width / area.width
        val scaleY = level.height / area.height
        // Several samples for each pixel, if it covers several pixels of the file.
        val samples = kotlin.math.ceil(pixelMetres * max(scaleX, scaleY) - 0.02).toInt().coerceIn(1, MAX_SAMPLES)
        val step = pixelMetres / samples
        val columns = IntArray(TILE_SIZE * samples) { floor((tile.minX + (it + 0.5) * step - area.minX) * scaleX).toInt() }
        val rows = IntArray(TILE_SIZE * samples) { floor((area.maxY - tile.maxY + (it + 0.5) * step) * scaleY).toInt() }
        val firstColumn = maxOf(columns.first(), 0) / level.blockWidth
        val lastColumn = minOf(columns.last(), level.width - 1)
        val firstRow = maxOf(rows.first(), 0) / level.blockHeight
        val lastRow = minOf(rows.last(), level.height - 1)
        if (lastColumn < 0 || lastRow < 0) return null

        val sums = IntArray(TILE_SIZE * TILE_SIZE * 4)
        for (blockRow in firstRow..lastRow / level.blockHeight) {
            for (blockColumn in firstColumn..lastColumn / level.blockWidth) {
                addBlock(block(index, blockColumn, blockRow), level, blockColumn, blockRow, columns, rows, samples, sums)
            }
        }
        val count = samples * samples
        var isEmpty = true
        val pixels = IntArray(TILE_SIZE * TILE_SIZE) {
            val at = it * 4
            val alpha = (sums[at + 3] + count / 2) / count
            if (alpha > 0) isEmpty = false
            ((sums[at] + count / 2) / count) or ((sums[at + 1] + count / 2) / count shl 8) or
                ((sums[at + 2] + count / 2) / count shl 16) or (alpha shl 24)
        }
        return if (isEmpty) null else PixelImage(TILE_SIZE, TILE_SIZE, pixels)
    }

    private fun addBlock(
        block: IntArray, level: TiffFile.Directory, blockColumn: Int, blockRow: Int,
        columns: IntArray, rows: IntArray, samples: Int, sums: IntArray,
    ) {
        val left = blockColumn * level.blockWidth
        val top = blockRow * level.blockHeight
        val right = minOf(left + level.blockWidth, level.width)
        val bottom = minOf(top + level.blockHeight, level.height)
        val from = columns.indexOfFirst { it >= left }
        val to = columns.indexOfLast { it < right }
        if (from < 0) return
        for (y in rows.indices) {
            val row = rows[y]
            if (row < top || row >= bottom) continue
            val line = (row - top) * level.blockWidth - left
            val target = y / samples * TILE_SIZE
            for (x in from..to) {
                val pixel = block[line + columns[x]]
                val at = (target + x / samples) * 4
                sums[at] += pixel and 0xFF
                sums[at + 1] += pixel ushr 8 and 0xFF
                sums[at + 2] += pixel ushr 16 and 0xFF
                sums[at + 3] += pixel ushr 24
            }
        }
    }

    private suspend fun block(level: Int, column: Int, row: Int): IntArray {
        val key = (level.toLong() shl 56) or (row.toLong() shl 28) or column.toLong()
        val known = blocks.remove(key)
        if (known != null) {
            blocks[key] = known
            return known
        }
        val block = file.readBlock(levels[level], column, row, noData)
        blocks[key] = block
        blockPixels += block.size
        while (blockPixels > CACHED_PIXELS && blocks.size > 1) {
            val oldest = blocks.keys.first()
            blockPixels -= checkNotNull(blocks.remove(oldest)).size
        }
        return block
    }

    public companion object {
        private const val TILE_SIZE = 256
        private const val MAX_SAMPLES = 4

        /** Old files keep each row of pixels on its own, and a tile needs hundreds of rows. */
        private const val CHUNK_BYTES = 1 shl 18

        /** 32 MB. */
        private const val CACHED_PIXELS = 8_000_000L

        /** How much finer than the smallest overview may be read for one tile. */
        private const val MAX_REDUCTION = 16

        /**
         * Reads the description of the file. The pixels are read when the map needs them.
         *
         * @param projection what the file's coordinates mean, for a file that does not say it in a
         *   way that [systems] knows. With [Equirectangular] they are degrees.
         * @param systems finds the coordinate system that the file names. [Epsg] knows a few. The epsg module has
         *   thousands, also on other datums.
         */
        public suspend fun open(
            file: ByteSource, projection: Projection? = null, systems: GeoTiffSystems = GeoTiffSystems.BASIC,
        ): GeoTiffSource {
            enterFileThread()
            val tiff = TiffFile.open(BufferedSource(file, CHUNK_BYTES))
            val main = tiff.directories[0]
            main.problem()?.let { throw RasterException("The GeoTIFF can't be shown, because its picture $it") }
            val keys = geoKeys(main)
            val fileArea = area(main, isPoint = keys[1025] == 2)
            val system = projection?.let(GeoTiffSystem::of) ?: systemOf(keys, systems, fileArea)
            val used = system.projection
            val area = Bounds(
                fileArea.minX * system.metres, fileArea.minY * system.metres, fileArea.maxX * system.metres, fileArea.maxY * system.metres,
            )
            val levels = listOf(main) + tiff.directories.drop(1)
                .filter { it.isReduced && !it.isMask && it.problem() == null && it.width < main.width }
                .sortedByDescending { it.width }

            // Squares over the picture, from the top left, down to its own pixel size.
            val pixelMetres = minOf(area.width / main.width, area.height / main.height)
            var maxZoom = 0
            while (maxZoom < TileGrid.MAX_ZOOM && pixelMetres * TILE_SIZE * (1 shl maxZoom) < maxOf(area.width, area.height) * 0.999) {
                maxZoom++
            }
            val smallest = area.width / levels.last().width
            var minZoom = 0
            while (minZoom < maxZoom && pixelMetres * (1 shl (maxZoom - minZoom)) > smallest * MAX_REDUCTION) minZoom++
            val grid = TileGrid(
                used, area.minX, area.maxY, pixelMetres * TILE_SIZE * (1 shl maxZoom), TILE_SIZE, minZoom, maxZoom, area,
            )
            val noData = main.text(42113)?.toNumberOrNull()?.takeIf { it in 0.0..255.0 }?.toInt()
            return GeoTiffSource(tiff, levels, noData, grid)
        }

        /** The numbers that describe the coordinate system. */
        private fun geoKeys(main: TiffFile.Directory): Map<Int, Int> {
            val directory = main.numbers(34735) ?: return emptyMap()
            val keys = HashMap<Int, Int>()
            for (at in 4..directory.size - 4 step 4) {
                // Other values are text or decimal numbers in another tag.
                if (directory[at + 1] == 0.0) keys[directory[at].toInt()] = directory[at + 3].toInt()
            }
            return keys
        }

        private fun systemOf(keys: Map<Int, Int>, systems: GeoTiffSystems, area: Bounds): GeoTiffSystem {
            val code = (if (keys[1024] == 2) keys[2048] else keys[3072])
                ?: throw RasterException("The TIFF file does not say where on the map it belongs")
            return systems.find(code, (area.minX + area.maxX) / 2, (area.minY + area.maxY) / 2) ?: throw RasterException("The GeoTIFF uses EPSG:$code, which is not supported")
        }

        private fun area(main: TiffFile.Directory, isPoint: Boolean): Bounds {
            val scale = main.numbers(33550)
            val tie = main.numbers(33922)
            val matrix = main.numbers(34264)
            val pixelX: Double
            val pixelY: Double
            var left: Double
            var top: Double
            if (scale != null && scale.size >= 2 && tie != null && tie.size >= 6) {
                pixelX = scale[0]
                pixelY = scale[1]
                left = tie[3] - tie[0] * pixelX
                top = tie[4] + tie[1] * pixelY
            } else if (matrix != null && matrix.size >= 8) {
                if (abs(matrix[1]) + abs(matrix[4]) > 1e-9 * abs(matrix[0])) {
                    throw RasterException("The GeoTIFF is rotated, which is not supported")
                }
                pixelX = matrix[0]
                pixelY = -matrix[5]
                left = matrix[3]
                top = matrix[7]
            } else {
                throw RasterException("The TIFF file does not say where on the map it belongs")
            }
            if (!(pixelX > 0 && pixelY > 0)) throw RasterException("The GeoTIFF is mirrored, which is not supported")
            if (isPoint) {
                // The coordinates are those of the middle of a pixel, not of its corner.
                left -= pixelX / 2
                top += pixelY / 2
            }
            return Bounds(left, top - main.height * pixelY, left + main.width * pixelX, top)
        }
    }
}

/** What the coordinates in a GeoTIFF mean. */
public class GeoTiffSystem(
    public val projection: Projection,
    /** Projected metres for one unit of the file, which is a degree, a metre or a foot. */
    public val metres: Double = 1.0,
) {
    internal companion object {
        fun of(projection: Projection) =
            GeoTiffSystem(projection, if (projection === Equirectangular) Equirectangular.METRES_PER_DEGREE else 1.0)
    }
}

/** Finds the coordinate system that a GeoTIFF names. */
public fun interface GeoTiffSystems {
    /**
     * @param epsg number in the EPSG register.
     * @param x the middle of the picture in the units of the file, for systems that differ from place to place.
     * @return null if the system is not known.
     */
    public fun find(epsg: Int, x: Double, y: Double): GeoTiffSystem?

    public companion object {
        /** The systems of [Epsg]. */
        public val BASIC: GeoTiffSystems = GeoTiffSystems { epsg, _, _ -> Epsg.projection(epsg)?.let(GeoTiffSystem::of) }
    }
}
