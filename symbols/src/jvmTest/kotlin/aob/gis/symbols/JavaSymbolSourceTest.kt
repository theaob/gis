package aob.gis.symbols

import aob.gis.map.IconAtlas
import aob.gis.map.IconImage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class JavaSymbolSourceTest {
    private val source = JavaSymbolSource()

    private fun draw(code: SymbolCode, amplifiers: Map<Amplifier, String> = emptyMap()): IconImage {
        var image: IconImage? = null
        source.draw(code, amplifiers, 40) { image = it }
        return assertNotNull(image, "$code was not drawn")
    }

    @Test
    fun theFrameHasTheColourOfItsSide() {
        val colors = mapOf(
            Identity.FRIEND to 0xFF80E0FF, Identity.HOSTILE to 0xFFFF8080,
            Identity.NEUTRAL to 0xFFAAFFAA, Identity.UNKNOWN to 0xFFFFFF80,
        )
        for ((identity, color) in colors) {
            val image = draw(SymbolCode.of(identity, SymbolSet.LAND_UNIT, "121100", size = Size.COMPANY))
            val most = image.pixels.filter { it ushr 24 == 255 }.groupingBy { it }.eachCount().maxBy { it.value }.key
            assertEquals(color.toInt().toUInt().toString(16), most.toUInt().toString(16), "$identity")
        }
    }

    @Test
    fun everySymbolSetIsDrawn() {
        val entities = mapOf(
            SymbolSet.AIR to "110104", SymbolSet.SPACE to "110000", SymbolSet.LAND_UNIT to "121100",
            SymbolSet.LAND_EQUIPMENT to "120200", SymbolSet.LAND_INSTALLATION to "110100", SymbolSet.SEA_SURFACE to "120203",
            SymbolSet.SEA_SUBSURFACE to "110100", SymbolSet.ACTIVITY to "110100", SymbolSet.CYBERSPACE to "110100",
        )
        for ((set, entity) in entities) {
            val code = SymbolCode.of(Identity.FRIEND, set, entity)
            assertTrue(source.canDraw(code), "$set")
            assertTrue(draw(code).pixels.count { it ushr 24 != 0 } > 200, "$set")
        }
    }

    @Test
    fun amplifiersMakeThePictureLarger() {
        val code = SymbolCode.of(Identity.FRIEND, SymbolSet.LAND_UNIT, "121100")
        val withText = draw(code, mapOf(Amplifier.UNIQUE_DESIGNATION to "2-7 CAV"))
        assertTrue(withText.width > draw(code).width)
    }

    @Test
    fun equalSymbolsShareOneIcon() {
        val atlas = IconAtlas()
        val symbols = SymbolIcons(source, atlas)
        val friend = SymbolCode.of(Identity.FRIEND, SymbolSet.AIR, "110104")
        val icon = symbols.icon(friend)
        assertTrue(atlas.isReady(icon))
        assertEquals(icon, symbols.icon(SymbolCode.parse(friend.digits)))
        assertNotEquals(icon, symbols.icon(friend.with(Identity.HOSTILE)))
        assertNotEquals(icon, symbols.icon(friend, mapOf(Amplifier.SPEED to "400")))
    }

    @Test
    fun whatIsNoIconIsRefused() {
        val symbols = SymbolIcons(source, IconAtlas())
        val unknown = SymbolCode.parse("99999999999999999999")
        val phaseLine = SymbolCode.of(Identity.FRIEND, SymbolSet.CONTROL_MEASURE, "140300")
        for (code in listOf(unknown, phaseLine)) {
            assertFalse(symbols.canDraw(code), "$code")
            assertFailsWith<IllegalArgumentException> { symbols.icon(code) }
        }
        assertTrue(symbols.canDraw(SymbolCode.of(Identity.FRIEND, SymbolSet.CONTROL_MEASURE, "130100")), "an action point")
    }
}
