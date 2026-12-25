package aob.gis.symbols

import aob.gis.map.CorridorForm
import aob.gis.map.EllipseForm
import aob.gis.map.IconAtlas
import aob.gis.map.IconImage
import aob.gis.map.LineForm
import aob.gis.map.LocalPlane
import aob.gis.map.PolygonForm
import aob.gis.map.RectangleForm
import aob.gis.map.SectorForm
import aob.gis.map.ShapeForm
import aob.gis.map.ShapeStyle
import aob.gis.map.SymbolSketch
import kotlin.math.hypot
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
    fun eachStandardHasSymbolsThatTheOtherLacks() {
        fun code(set: SymbolSet, entity: String, standard: SymbolStandard) =
            SymbolCode.of(Identity.FRIEND, set, entity, standard = standard)
        for ((set, entity) in listOf(SymbolSet.DISMOUNTED_INDIVIDUAL to "110101", SymbolSet.LAND_UNIT to "120300")) {
            val code = code(set, entity, SymbolStandard.APP_6D)
            assertTrue(source.canDraw(code), "$code")
            assertTrue(draw(code).pixels.count { it ushr 24 != 0 } > 200, "$code")
            assertFalse(source.canDraw(code(set, entity, SymbolStandard.MIL_STD_2525D)), "$code")
        }
        assertFalse(source.canDraw(code(SymbolSet.CYBERSPACE, "110100", SymbolStandard.APP_6D)))
    }

    @Test
    fun everyLineAndAreaOfBothStandardsIsDrawn() {
        val plane = LocalPlane(0.25, 0.25, 110.0)
        for ((standard, count) in listOf(SymbolStandard.MIL_STD_2525D to 265, SymbolStandard.APP_6D to 294)) {
            val types = source.graphicTypes(standard)
            assertEquals(count, types.size)
            for (type in types) {
                val code = type.code()
                assertEquals(standard, code.standard)
                assertEquals(type, source.graphicType(code))
                assertNotNull(TacticalGraphic(code, source = source).draw(form(type), ShapeStyle(0x80E0FF), plane, null, 1f), "$standard $type")
            }
        }
    }

    @Test
    fun anArrowReachesItsLastPointInTheMiddleOfThePlane() {
        val infiltrate = source.graphicTypes(SymbolStandard.APP_6D).first { it.name == "Infiltrate" }
        val plane = LocalPlane(0.4, 0.4, 200.0)
        val form = LineForm(doubleArrayOf(0.1, 0.1, 0.2, 0.3, 0.4, 0.4))
        val drawing = assertNotNull(TacticalGraphic(infiltrate.code(), source = source).draw(form, ShapeStyle(0x80E0FF), plane, null, 1f))
        // Without its bend at the second point, the line starts where the renderer has lost the last one.
        val line = drawing.paths.flatMap { it.points.asList().chunked(2) }
        val far = line.maxOf { (x, y) -> hypot(x, y) }
        val start = plane.toPixels(form.points)
        assertEquals(hypot(start[0], start[1]), far, 1.0)
        assertTrue(line.minOf { (x, y) -> hypot(x, y) } < 1)
        assertTrue(line.count { (x, y) -> x < -1 && y > 1 } > 8)
    }

    /** Some points or measures that suit the [type], on a map of a few hundred pixels. */
    private fun form(type: GraphicType): ShapeForm = when (type.sketch) {
        SymbolSketch.LINE -> LineForm(POINTS.copyOf(type.minPoints * 2))
        SymbolSketch.AREA -> PolygonForm(0.1, 0.1, 0.4, 0.1, 0.4, 0.4, 0.1, 0.4)
        SymbolSketch.CORRIDOR -> CorridorForm(doubleArrayOf(0.1, 0.1, 0.4, 0.2), 4_000.0)
        SymbolSketch.RECTANGLE -> RectangleForm(0.2, 0.2, 20_000.0, 10_000.0, 20.0)
        SymbolSketch.CIRCLE -> EllipseForm(0.2, 0.2, 15_000.0)
        SymbolSketch.ELLIPSE -> EllipseForm(0.2, 0.2, 15_000.0, 8_000.0)
        SymbolSketch.SECTOR -> SectorForm(0.2, 0.2, 4_000.0, 20_000.0, 20.0, 60.0)
    }

    private companion object {
        val POINTS = doubleArrayOf(0.1, 0.1, 0.4, 0.15, 0.25, 0.35, 0.1, 0.3, 0.3, 0.45, 0.45, 0.3, 0.2, 0.05, 0.05, 0.2)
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
