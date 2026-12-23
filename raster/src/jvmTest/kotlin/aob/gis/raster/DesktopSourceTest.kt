package aob.gis.raster

import aob.gis.map.PixelImage
import com.sun.net.httpserver.HttpServer
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.sql.DriverManager
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Tests that need a real database, a web server or the picture decoders of Java. */
class DesktopSourceTest {
    private fun png(rgb: Int, size: Int = 256, noise: Int = 0): ByteArray {
        val image = BufferedImage(size, size, BufferedImage.TYPE_INT_RGB)
        val random = java.util.Random(rgb.toLong())
        for (y in 0 until size) for (x in 0 until size) image.setRGB(x, y, if (y * size + x < noise) random.nextInt() else rgb)
        return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
    }

    private fun database(vararg statements: String, fill: (java.sql.Connection) -> Unit): File {
        val file = File.createTempFile("tiles", ".mbtiles").apply { deleteOnExit() }
        DriverManager.getConnection("jdbc:sqlite:$file").use { connection ->
            connection.autoCommit = false
            connection.createStatement().use { all -> statements.forEach(all::execute) }
            fill(connection)
            connection.commit()
        }
        return file
    }

    /** Some pictures fit on a page of the database, and some need several more. */
    private val pictures = HashMap<Int, ByteArray>()
    private fun picture(zoom: Int, column: Int, row: Int) = color(zoom, column, row).let { color ->
        pictures.getOrPut(color) { png(color, noise = if (column % 7 == 0) 5000 else 0) }
    }

    private fun insertTiles(connection: java.sql.Connection) {
        connection.prepareStatement("insert into tiles values (?, ?, ?, ?)").use { insert ->
            for (zoom in 2..5) for (column in 0 until (1 shl zoom)) for (row in 0 until (1 shl zoom)) {
                insert.setInt(1, zoom)
                insert.setInt(2, column)
                insert.setInt(3, (1 shl zoom) - 1 - row)
                insert.setBytes(4, picture(zoom, column, row))
                insert.addBatch()
            }
            insert.executeBatch()
        }
        connection.createStatement().use { it.execute("insert into metadata values ('name', 'Test'), ('bounds', '-180,-85,180,85')") }
    }

    private fun color(zoom: Int, column: Int, row: Int) = (zoom * 40 shl 16) or (column * 3 shl 8) or row * 3

    private fun checkTiles(file: File) = FileSource(file).use { bytes ->
        val source = await { MbTilesSource.open(bytes) }
        assertEquals("Test", source.metadata["name"])
        assertEquals(2 to 5, source.grid.minZoom to source.grid.maxZoom)
        assertEquals(256, source.grid.tileSize)
        for (zoom in 2..5) for (column in 0 until (1 shl zoom)) for (row in 0 until (1 shl zoom) step 5) {
            val image = assertNotNull(await { source.load(zoom, column, row) }) as PixelImage
            val pixel = image.pixels.last()
            val rgb = (pixel and 0xFF shl 16) or (pixel and 0xFF00) or (pixel ushr 16 and 0xFF)
            assertEquals(color(zoom, column, row), rgb, "tile $zoom/$column/$row")
        }
        assertNull(await { source.load(6, 0, 0) })
    }

    @Test
    fun readsMbTiles() {
        val table = "create table tiles (zoom_level integer, tile_column integer, tile_row integer, tile_data blob)"
        val metadata = "create table metadata (name text, value text)"
        checkTiles(
            database(table, metadata, "create unique index tile_index on tiles (zoom_level, tile_column, tile_row)", fill = ::insertTiles),
        )
        // The order of the writer that Mapbox made for its own service.
        checkTiles(
            database("pragma page_size = 512", table, metadata, "create index i on tiles (zoom_level, tile_row, tile_column)", fill = ::insertTiles),
        )
        checkTiles(database(table, metadata, fill = ::insertTiles))
        checkTiles(
            database(
                "pragma page_size = 65536",
                "CREATE TABLE \"tiles\" (\"zoom_level\" INTEGER, tile_column INTEGER, tile_row INTEGER, tile_data BLOB, " +
                    "CONSTRAINT p PRIMARY KEY (zoom_level, tile_column, tile_row))",
                metadata, fill = ::insertTiles,
            ),
        )
    }

    @Test
    fun readsMbTilesThatStoreEqualPicturesOnce() {
        val file = database(
            "create table map (zoom_level integer, tile_column integer, tile_row integer, tile_id text)",
            "create table images (tile_data blob, tile_id text)",
            "create table metadata (name text, value text)",
            "create unique index map_index on map (zoom_level, tile_column, tile_row)",
            "create unique index images_id on images (tile_id)",
            "create view tiles as select zoom_level, tile_column, tile_row, tile_data from map join images using (tile_id)",
        ) { connection ->
            connection.createStatement().use { statement ->
                for (column in 0 until 32) for (row in 0 until 32) {
                    statement.execute("insert into map values (5, $column, $row, 'picture ${(column + row) % 40}')")
                }
            }
            connection.prepareStatement("insert into images values (?, ?)").use { insert ->
                for (i in 0 until 40) {
                    insert.setBytes(1, png(i, size = 512))
                    insert.setString(2, "picture $i")
                    insert.execute()
                }
            }
        }
        FileSource(file).use { bytes ->
            val source = await { MbTilesSource.open(bytes) }
            assertEquals(512, source.grid.tileSize)
            // Row 4 from the top is row 27 from the bottom.
            val image = await { source.load(5, 3, 4) } as PixelImage
            assertEquals(30, image.pixels[0] ushr 16 and 0xFF)
        }
    }

    @Test
    fun rejectsVectorTiles() {
        val file = database(
            "create table metadata (name text, value text)", "insert into metadata values ('format', 'pbf')",
        ) {}
        FileSource(file).use { bytes ->
            assertContains(assertFailsWith<RasterException> { await { MbTilesSource.open(bytes) } }.message!!, "vector")
        }
    }

    @Test
    fun readsJpegInsideGeoTiff() {
        for (file in listOf(GeoTiffSamples.JPEG_YCBCR, GeoTiffSamples.JPEG_RGB)) {
            val source = await { GeoTiffSource.open(MemorySource(file)) }
            val image = await { source.load(source.grid.maxZoom, 0, 0) } as PixelImage
            for (y in 0 until 40) for (x in 0 until 48) {
                val pixel = image.pixels[y * 256 + x]
                val error = maxOf(
                    abs((pixel and 0xFF) - x * 5), abs((pixel ushr 8 and 0xFF) - y * 6), abs((pixel ushr 16 and 0xFF) - (255 - x * 5)),
                )
                assertTrue(error < 16, "pixel $x, $y is off by $error")
            }
        }
    }

    @Test
    fun readsTilesFromAServer() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var agent = ""
        server.createContext("/") { exchange ->
            agent = exchange.requestHeaders.getFirst("User-Agent")
            val (status, body) = when (exchange.requestURI.path) {
                "/1/0/1" -> 200 to png(0x112233)
                "/1/1/1" -> 500 to ByteArray(0)
                "/1/1/0" -> 200 to "<Exception>Layer <b>x</b> is unknown</Exception>".toByteArray()
                else -> 404 to ByteArray(0)
            }
            exchange.sendResponseHeaders(status, if (body.isEmpty()) -1 else body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val source = XyzSource("http://127.0.0.1:${server.address.port}/{z}/{x}/{y}", headers = mapOf("User-Agent" to "Test"))
            assertEquals(0xFF332211.toInt(), (await { source.load(1, 0, 1) } as PixelImage).pixels[9])
            assertEquals("Test", agent)
            assertNull(await { source.load(1, 0, 0) })
            assertContains(assertFailsWith<RasterException> { await { source.load(1, 1, 1) } }.message!!, "500")
            assertContains(assertFailsWith<RasterException> { await { source.load(1, 1, 0) } }.message!!, "is unknown")
        } finally {
            server.stop(0)
        }
    }
}
