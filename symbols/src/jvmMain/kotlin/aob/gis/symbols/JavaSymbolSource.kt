package aob.gis.symbols

import aob.gis.map.IconImage
import aob.gis.map.SymbolDrawing
import armyc2.c5isr.renderer.MilStdIconRenderer
import armyc2.c5isr.renderer.utilities.MSLookup
import armyc2.c5isr.renderer.utilities.MilStdAttributes
import armyc2.c5isr.renderer.utilities.SymbolUtilities

/** Draws symbols with mil-sym-java, the renderer of the US Army's Mission Command software. */
public class JavaSymbolSource : SymbolSource, GraphicSource {
    private val renderer = MilStdIconRenderer.getInstance()
    private val graphics = JavaGraphics()

    override val graphicTypes: List<GraphicType> get() = graphics.types

    private val typesByEntity by lazy { graphicTypes.associateBy { it.entity } }

    override fun graphicType(code: SymbolCode): GraphicType? =
        if (code.symbolSet == SymbolSet.CONTROL_MEASURE) typesByEntity[code.entity] else null

    override fun draw(request: GraphicRequest): SymbolDrawing? =
        graphicType(request.code)?.let { graphics.draw(request, it) }

    override fun canDraw(code: SymbolCode): Boolean {
        if (!renderer.CanRender(code.digits, HashMap())) return false
        // The renderer also has a small picture for lines and areas, but on a map it would mislead.
        return MSLookup.getInstance().getMSLInfo(code.digits).minPointCount <= 1 &&
            !SymbolUtilities.isMultiPoint(code.digits)
    }

    override fun draw(
        code: SymbolCode,
        amplifiers: Map<Amplifier, String>,
        sizePixels: Int,
        onReady: (IconImage) -> Unit,
    ) {
        val modifiers = amplifiers.entries.associate { it.key.key to it.value }
        val result = renderer.RenderIcon(code.digits, modifiers, mapOf(MilStdAttributes.PixelSize to "$sizePixels")) ?: return
        val image = result.image
        val pixels = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
        onReady(
            IconImage(
                image.width, image.height, pixels,
                result.symbolCenterX.toFloat(), result.symbolCenterY.toFloat(),
            ),
        )
    }
}
