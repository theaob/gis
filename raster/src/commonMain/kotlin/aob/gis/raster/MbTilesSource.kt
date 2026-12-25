package aob.gis.raster

import aob.gis.geometry.Bounds
import aob.gis.map.RasterImage
import aob.gis.map.TileGrid
import aob.gis.map.TileSource
import aob.gis.projection.WebMercator
import aob.gis.projection.forward
import aob.gis.text.toNumberOrNull

/**
 * Map pictures from an MBTiles file, for maps without a network. Open one with [open].
 *
 * Only files with pictures work, not those with vector tiles. WebP pictures work in browsers, but
 * not on the desktop.
 */
public class MbTilesSource private constructor(
    /** What the file says about itself, such as `name` and `description`. */
    public val metadata: Map<String, String>,
    override val grid: TileGrid,
    private val tiles: TileTable,
) : TileSource {
    override val attribution: String get() = metadata["attribution"].orEmpty()

    override suspend fun load(zoom: Int, column: Int, row: Int): RasterImage? {
        enterFileThread()
        return tiles.read(zoom, column, row)?.let { decodeImage(it) }
    }

    public companion object {
        private const val CHUNK_BYTES = 1 shl 16

        /** Reads the description of the file. The pictures are read when the map needs them. */
        public suspend fun open(file: ByteSource): MbTilesSource {
            enterFileThread()
            val database = SqliteReader.open(BufferedSource(file, CHUNK_BYTES))
            val metadata = LinkedHashMap<String, String>()
            database.table("metadata")?.let { table ->
                database.scan(table.root) { _, row ->
                    metadata[row.getOrNull(0).toString()] = row.getOrNull(1)?.toString().orEmpty()
                }
            }
            if (metadata["format"] == "pbf") throw RasterException("This MBTiles file holds vector tiles, not pictures")
            val tiles = TileTable.open(database)
            val present = tiles.zooms() ?: throw RasterException("The MBTiles file holds no tiles")
            val first = tiles.first()
            return MbTilesSource(
                metadata,
                TileGrid.webMercator(
                    minZoom = present.first,
                    maxZoom = present.last,
                    tileSize = first?.let(::imageWidth) ?: 256,
                    area = area(metadata["bounds"]),
                ),
                tiles,
            )
        }

        /** From `west,south,east,north` in degrees. */
        private fun area(text: String?): Bounds {
            val all = WebMercator.bounds
            val degrees = text?.split(',')?.map { it.toNumberOrNull() ?: return all }
            if (degrees?.size != 4) return all
            val limit = WebMercator.MAX_LATITUDE
            val corners = WebMercator.forward(
                doubleArrayOf(
                    degrees[0], degrees[1].coerceIn(-limit, limit), degrees[2], degrees[3].coerceIn(-limit, limit),
                ),
            )
            val area = Bounds(
                maxOf(corners[0], all.minX), corners[1], minOf(corners[2], all.maxX), corners[3],
            )
            return if (area.width > 0 && area.height > 0) area else all
        }
    }
}

/** Finds tiles in the database. */
internal class TileTable private constructor(
    private val database: SqliteReader,
    private val table: SqliteReader.Entry,
    private val index: Pair<SqliteReader.Entry, List<String>>?,
    /** Instead of an index: the row of each tile. */
    private val rows: Map<Place, Long>,
    /** Where the pictures are, if each one is stored only once and [table] holds their names. */
    private val images: SqliteReader.Entry?,
    private val imageIndex: SqliteReader.Entry?,
) {
    private data class Place(val zoom: Int, val column: Int, val row: Int)

    private val valueColumn = database.columnNames(table.sql).indexOf(if (images == null) "tile_data" else "tile_id")
    private val imageColumn = images?.let { database.columnNames(it.sql).indexOf("tile_data") } ?: -1

    suspend fun read(zoom: Int, column: Int, row: Int): ByteArray? {
        // MBTiles counts rows from the south.
        val place = Place(zoom, column, (1 shl zoom) - 1 - row)
        val rowId = if (index == null) {
            rows[place]
        } else {
            database.find(index.first.root, index.second.map { place.value(it) })
        }
        return rowId?.let { read(it) }
    }

    private fun Place.value(name: String): Long =
        (if (name == "zoom_level") zoom else if (name == "tile_column") column else row).toLong()

    private suspend fun read(rowId: Long): ByteArray? {
        val value = database.row(table.root, rowId)?.getOrNull(valueColumn) ?: return null
        if (images == null || imageIndex == null) return value as? ByteArray
        val image = database.find(imageIndex.root, listOf(value)) ?: return null
        return database.row(images.root, image)?.getOrNull(imageColumn) as? ByteArray
    }

    suspend fun first(): ByteArray? {
        val rowId = if (index == null) rows.values.firstOrNull() else database.edge(index.first.root, false)?.last() as Long?
        return rowId?.let { read(it) }
    }

    /** The zoom levels that are in the file, or null if it is empty. */
    suspend fun zooms(): IntRange? {
        if (index == null) return if (rows.isEmpty()) null else rows.keys.minOf { it.zoom }..rows.keys.maxOf { it.zoom }
        val first = database.edge(index.first.root, false)?.first() as? Long ?: return null
        val last = database.edge(index.first.root, true)?.first() as? Long ?: return null
        return first.toInt()..last.toInt()
    }

    companion object {
        private val PLACE = setOf("zoom_level", "tile_column", "tile_row")

        suspend fun open(database: SqliteReader): TileTable {
            // Some programs store equal pictures once and make "tiles" a view of two tables.
            val direct = database.table("tiles")
            val table = direct ?: database.table("map") ?: throw unknown()
            val images = if (direct == null) database.table("images") ?: throw unknown() else null
            if ("without rowid" in table.sql.lowercase()) throw unknown()
            val names = database.columnNames(table.sql)
            if (!names.containsAll(PLACE) || (if (images == null) "tile_data" else "tile_id") !in names) throw unknown()
            val imageIndex = images?.let { database.index(it, setOf("tile_id"))?.first ?: throw unknown() }
            // The first column must be the zoom level, so that its range is easy to see.
            val index = database.index(table, PLACE)?.takeIf { it.second[0] == "zoom_level" }
            val rows = HashMap<Place, Long>()
            if (index == null) {
                val columns = listOf("zoom_level", "tile_column", "tile_row").map(names::indexOf)
                database.scan(table.root) { rowId, row ->
                    val (zoom, column, tileRow) = columns.map { (row[it] as Long).toInt() }
                    rows[Place(zoom, column, tileRow)] = rowId
                }
            }
            return TileTable(database, table, index, rows, images, imageIndex)
        }

        private fun unknown() = RasterException("The MBTiles file stores its tiles in a way that is not supported")
    }
}

/** Width of a PNG or JPEG picture, from its first bytes. */
internal fun imageWidth(bytes: ByteArray): Int? {
    fun short(at: Int) = if (at + 1 < bytes.size) (bytes[at].toInt() and 0xFF shl 8) or (bytes[at + 1].toInt() and 0xFF) else 0
    if (short(0) == 0x8950) return short(18).takeIf { it > 0 }
    if (short(0) != 0xFFD8) return null
    var at = 2
    while (at + 8 < bytes.size) {
        val marker = short(at)
        // Start of frame, in all its variants. The others in this range are tables.
        if (marker in 0xFFC0..0xFFCF && marker != 0xFFC4 && marker != 0xFFC8 && marker != 0xFFCC) return short(at + 7)
        at += 2 + short(at + 2)
    }
    return null
}
