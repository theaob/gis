package aob.gis.map

import aob.gis.projection.WebMercator
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IconAtlasTest {
    private fun solid(width: Int, height: Int, argb: Int) = IconImage(width, height, IntArray(width * height) { argb })

    @Test
    fun iconsKeepTheirPixelsWhileTheAtlasGrows() {
        val atlas = IconAtlas()
        val firstHeight = atlas.height
        val random = Random(1)
        val sizes = List(1500) { random.nextInt(1, 70) to random.nextInt(1, 70) }
        val icons = sizes.mapIndexed { i, (width, height) -> atlas.add(solid(width, height, (0xFF shl 24) or i)) }
        assertTrue(atlas.height > firstHeight)
        for ((i, icon) in icons.withIndex()) {
            val (width, height) = sizes[i]
            assertEquals(width to height, atlas.width(icon) to atlas.height(icon))
            assertEquals(width / 2f, atlas.centerX(icon))
            // Red and blue trade places.
            val expected = (0xFF shl 24) or (i and 0xFF shl 16) or (i and 0xFF00) or (i shr 16)
            for (y in 0 until height) for (x in 0 until width) {
                val pixel = atlas.pixels[(atlas.top(icon) + y) * IconAtlas.WIDTH + atlas.left(icon) + x]
                assertEquals(expected, pixel, "icon $i at $x, $y")
            }
        }
    }

    @Test
    fun coloursAreMultipliedByAlpha() {
        val atlas = IconAtlas()
        val icon = atlas.add(solid(1, 1, 0x80FF6400.toInt()))
        val pixel = atlas.pixels[atlas.top(icon) * IconAtlas.WIDTH + atlas.left(icon)]
        assertEquals(listOf(0x80, 0x00, 50, 0x80), listOf(pixel ushr 24, pixel shr 16 and 0xFF, pixel shr 8 and 0xFF, pixel and 0xFF))
    }

    @Test
    fun aReservedIconTakesOnePicture() {
        val atlas = IconAtlas()
        val icon = atlas.reserve()
        assertFalse(atlas.isReady(icon))
        atlas.set(icon, solid(4, 4, -1))
        assertTrue(atlas.isReady(icon))
        assertFailsWith<IllegalArgumentException> { atlas.set(icon, solid(4, 4, -1)) }
        assertFailsWith<IllegalArgumentException> { atlas.add(solid(3000, 1, -1)) }
    }

    @Test
    fun aFullAtlasSaysSo() {
        val atlas = IconAtlas()
        val big = solid(1000, 1000, -1)
        repeat(6) { atlas.add(big) }
        assertFailsWith<IllegalStateException> { repeat(3) { atlas.add(big) } }
    }

    @Test
    fun anItemIsAnArrowUntilItsIconIsReady() {
        val view = MapView(WebMercator, 1000, 800)
        view.lookAt(0.0, 0.0, 100.0)
        val items = MovingItems(1)
        val scene = MapScene(view, emptyList(), items)
        items.update(0, 0.0, 0.0, 90f, 0f, 0)
        val icon = scene.icons.reserve()
        items.setIcon(0, icon)
        val mesh = MeshBuilder(scene)
        assertEquals(1, mesh.buildItems(0, 10f))
        assertEquals(395f, mesh.positions[3], 0.01f, "the tip of an arrow")
        scene.icons.set(icon, IconImage(20, 30, IntArray(600) { -1 }, centerX = 5f, centerY = 30f))
        mesh.buildItems(0, 10f)
        assertEquals(listOf(495f, 370f, 515f, 370f, 495f, 400f, 495f, 400f, 515f, 370f, 515f, 400f), mesh.positions.take(12))
        val left = scene.icons.left(icon).toFloat()
        val top = scene.icons.top(icon).toFloat()
        assertEquals(listOf(left, top, left + 20, top, left, top + 30), mesh.iconPlaces.toList().take(6))
        // Half the size, around the same centre.
        mesh.buildItems(0, 10f, 0.5f)
        assertEquals(listOf(497.5f, 385f), mesh.positions.toList().take(2))
    }

    @Test
    fun theIconStaysWhenTheItemMovesAndTheProjectionChanges() {
        val items = MovingItems(1)
        val scene = MapScene(MapView(WebMercator, 100, 100), emptyList(), items)
        items.setIcon(0, 3)
        items.update(0, 10.0, 70.0, 0f, 0f, 0)
        scene.changeProjection(aob.gis.projection.PolarStereographic.ARCTIC)
        assertEquals(3, items.icon(0))
        items.hide(0)
        assertEquals(0, items.records[MovingItems.COLOR])
        items.setIcon(0, 4)
        assertTrue(items.records[MovingItems.COLOR] != 0)
    }
}
