package aob.gis.prototype

import aob.gis.symbols.JavaSymbolSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DemoSymbolsTest {
    @Test
    fun theStandardHasEveryDemoSymbol() {
        val source = JavaSymbolSource()
        for (code in DemoSymbols.codes.flatten()) assertTrue(source.canDraw(code), "$code")
    }

    @Test
    fun everyItemGetsASymbol() {
        val land = """{"type":"LineString","coordinates":[[0,0],[10,10]]}""".encodeToByteArray()
        val demo = Demo(land, itemCount = 500, width = 800, height = 600)
        demo.showSymbols(JavaSymbolSource())
        assertTrue((0 until 500).all { demo.scene.icons.isReady(demo.scene.items.icon(it)) && demo.scene.items.icon(it) > 0 })
        demo.showArrows()
        assertEquals(0, demo.scene.items.icon(0))
    }

    @Test
    fun switchingToSymbolsAgainTakesNoMoreMemory() {
        val land = """{"type":"LineString","coordinates":[[0,0],[10,10]]}""".encodeToByteArray()
        val demo = Demo(land, itemCount = 500, width = 800, height = 600)
        demo.showSymbols(JavaSymbolSource())
        val pictures = demo.scene.icons.size
        repeat(200) {
            demo.showArrows()
            demo.showSymbols(JavaSymbolSource())
        }
        assertEquals(pictures, demo.scene.icons.size)
    }
}
