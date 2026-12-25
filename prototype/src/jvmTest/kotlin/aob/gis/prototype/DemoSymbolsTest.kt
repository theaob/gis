package aob.gis.prototype

import aob.gis.symbols.JavaSymbolSource
import aob.gis.symbols.SymbolStandard
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DemoSymbolsTest {
    @Test
    fun eachStandardHasItsDemoSymbols() {
        val source = JavaSymbolSource()
        for (code in DemoSymbols.codes.flatten().flatten()) assertTrue(source.canDraw(code), "$code")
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
    fun theStandardCanChangeWhileTheMapIsShown() {
        val land = """{"type":"LineString","coordinates":[[0,0],[10,10]]}""".encodeToByteArray()
        val demo = Demo(land, itemCount = 50, width = 800, height = 600)
        demo.showSymbols(JavaSymbolSource())
        val before = List(50) { demo.scene.items.icon(it) }
        demo.standard = SymbolStandard.APP_6D
        assertTrue((0 until 50).none { demo.scene.items.icon(it) == before[it] })
        assertEquals(1, demo.symbolChoice)
        demo.showArrows()
        demo.standard = SymbolStandard.MIL_STD_2525D
        assertEquals(0, demo.scene.items.icon(0))
        demo.showSymbols(JavaSymbolSource())
        assertEquals(before, List(50) { demo.scene.items.icon(it) })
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
