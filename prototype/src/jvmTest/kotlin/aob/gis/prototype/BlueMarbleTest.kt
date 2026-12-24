package aob.gis.prototype

import aob.gis.map.PixelImage
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.math.ceil
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BlueMarbleTest {
    private val source = includedBlueMarble()

    private fun load(zoom: Int, column: Int, row: Int): PixelImage? {
        val answer = java.util.concurrent.CompletableFuture<PixelImage?>()
        val request: suspend () -> PixelImage? = { source.load(zoom, column, row) as PixelImage? }
        request.startCoroutine(Continuation(EmptyCoroutineContext) { result ->
            result.fold(answer::complete, answer::completeExceptionally)
        })
        return answer.get(30, java.util.concurrent.TimeUnit.SECONDS)
    }

    @Test
    fun everyTileOfTheWorldIsIncluded() {
        val grid = source.grid
        for (zoom in grid.minZoom..grid.maxZoom) {
            val columns = ceil(grid.area.width / grid.tileMetres(zoom) - 1e-6).toInt()
            val rows = ceil(grid.area.height / grid.tileMetres(zoom) - 1e-6).toInt()
            for (row in 0 until rows) for (column in 0 until columns) {
                val image = assertNotNull(load(zoom, column, row), "tile $zoom/$column/$row")
                assertEquals(grid.tileSize to grid.tileSize, image.width to image.height)
            }
        }
    }

    @Test
    fun placesAreWhereTheyBelong() {
        fun rgb(longitude: Double, latitude: Double): Triple<Int, Int, Int> {
            val pixels = (512 * 16 / 288.0)
            val x = ((longitude + 180) * pixels).toInt()
            val y = ((90 - latitude) * pixels).toInt()
            val pixel = assertNotNull(load(4, x / 512, y / 512)).pixels[y % 512 * 512 + x % 512]
            return Triple(pixel and 0xFF, pixel ushr 8 and 0xFF, pixel ushr 16 and 0xFF)
        }
        val (desertRed, _, desertBlue) = rgb(25.0, 24.0)
        assertTrue(desertRed > desertBlue + 40, "the Sahara is sand")
        val (seaRed, _, seaBlue) = rgb(-150.0, 0.0)
        assertTrue(seaBlue > seaRed + 20, "the Pacific is blue")
        assertTrue(rgb(-40.0, 75.0).toList().min() > 200, "Greenland is white")
    }
}
