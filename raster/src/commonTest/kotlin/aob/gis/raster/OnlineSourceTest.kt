package aob.gis.raster

import aob.gis.map.TileGrid
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class OnlineSourceTest {
    @Test
    fun fillsInTileAddresses() {
        assertEquals("https://a/5/10/12.png", XyzSource("https://a/{z}/{x}/{y}.png").address(5, 10, 12))
        assertEquals("https://a/5/10/19", XyzSource("https://a/{z}/{x}/{-y}").address(5, 10, 12))
        assertEquals("https://q/1", XyzSource("https://{s}/{z}", servers = listOf("p", "q")).address(1, 0, 1))
        assertFailsWith<IllegalArgumentException> { XyzSource("https://{s}/{z}/{x}/{y}") }
    }

    @Test
    fun asksForMercatorMaps() {
        val address = WmsSource("https://a/wms", listOf("land", "sea lanes")).address(1, 1, 0)
        assertEquals(
            "https://a/wms?SERVICE=WMS&VERSION=1.3.0&REQUEST=GetMap&LAYERS=land,sea%20lanes&STYLES=&CRS=EPSG:3857" +
                "&BBOX=0,0,20037508.342789244,20037508.342789244&WIDTH=512&HEIGHT=512&FORMAT=image/png&TRANSPARENT=TRUE",
            address,
        )
    }

    @Test
    fun putsLatitudeFirstOnlyInVersion130() {
        fun address(version: String) =
            WmsSource("https://a/?map=x", listOf("l"), epsg = 4326, version = version).address(1, 0, 0)
        assertContains(address("1.3.0"), "https://a/?map=x&SERVICE")
        assertContains(address("1.3.0"), "&CRS=EPSG:4326&BBOX=0,-180,90,-90&")
        assertContains(address("1.1.1"), "&SRS=EPSG:4326&BBOX=-180,0,-90,90&")
    }

    @Test
    fun rejectsAGridInAnotherProjection() {
        assertFailsWith<IllegalArgumentException> {
            WmsSource("https://a", listOf("l"), epsg = 4326, grid = TileGrid.webMercator())
        }
    }
}
