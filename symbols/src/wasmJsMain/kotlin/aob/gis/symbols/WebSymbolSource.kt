@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package aob.gis.symbols

import aob.gis.map.IconImage
import aob.gis.map.SymbolDrawing
import aob.gis.map.readPicture

/**
 * Loads the symbols, about 1.5 MB compressed, and hands over the source that draws them. An app
 * that never calls this doesn't load them.
 *
 * The browser finds them under the name `@armyc2.c5isr.renderer/mil-sym-ts-web`, through a bundler
 * or an import map. They are mil-sym-ts, the renderer of the US Army's Mission Command software.
 */
public fun loadSymbolSource(onReady: (WebSymbolSource) -> Unit, onError: (String) -> Unit): Unit =
    loadLibrary({ onReady(WebSymbolSource(it)) }, onError)

/** Draws symbols, lines and areas with mil-sym-ts. [loadSymbolSource] hands it over. */
public class WebSymbolSource internal constructor(private val library: JsAny) : SymbolSource, GraphicSource {
    override val graphicTypes: List<GraphicType> by lazy { readGraphicTypes(library) }

    private val typesByEntity by lazy { graphicTypes.associateBy { it.entity } }

    override fun graphicType(code: SymbolCode): GraphicType? =
        if (code.symbolSet == SymbolSet.CONTROL_MEASURE) typesByEntity[code.entity] else null

    override fun draw(request: GraphicRequest): SymbolDrawing? =
        graphicType(request.code)?.let { drawGraphic(library, request, it) }

    override fun canDraw(code: SymbolCode): Boolean = canRender(library, code.digits)

    override fun draw(
        code: SymbolCode,
        amplifiers: Map<Amplifier, String>,
        sizePixels: Int,
        onReady: (IconImage) -> Unit,
    ) {
        val modifiers = newMap()
        for ((amplifier, text) in amplifiers) put(modifiers, amplifier.key, text)
        render(library, code.digits, modifiers, sizePixels.toString()) { picture ->
            onReady(readPicture(picture, centerX(picture).toFloat(), centerY(picture).toFloat()))
        }
    }
}

private fun loadLibrary(onReady: (JsAny) -> Unit, onError: (String) -> Unit): Unit = js(
    """{
    import("@armyc2.c5isr.renderer/mil-sym-ts-web")
        .then(onReady)
        .catch(error => onError(String(error)));
}""",
)

// The library also has a small picture for lines and areas, but on a map it would mislead.
private fun canRender(library: JsAny, code: String): Boolean = js(
    """library.MilStdIconRenderer.getInstance().CanRender(code, new Map()) &&
    library.MSLookup.getInstance().getMSLInfo(code).getMinPointCount() <= 1 &&
    !library.SymbolUtilities.isMultiPoint(code)""",
)
internal fun newMap(): JsAny = js("new Map()")
internal fun put(map: JsAny, key: String, value: String): Unit = js("{ map.set(key, value); }")
internal fun centerX(picture: JsAny): Double = js("picture.centerX")
internal fun centerY(picture: JsAny): Double = js("picture.centerY")

private fun render(library: JsAny, code: String, modifiers: JsAny, size: String, onReady: (JsAny) -> Unit) {
    val symbol = renderIcon(library, code, modifiers, size) ?: return
    drawPicture(iconSvg(symbol), iconWidth(symbol), iconHeight(symbol)) { picture ->
        setCenter(picture, symbol)
        onReady(picture)
    }
}

private fun renderIcon(library: JsAny, code: String, modifiers: JsAny, size: String): JsAny? = js(
    "library.MilStdIconRenderer.getInstance().RenderSVG(code, modifiers, new Map([['PIXELSIZE', size]]))",
)
internal fun iconSvg(symbol: JsAny): String = js("symbol.getSVG()")
internal fun iconWidth(symbol: JsAny): Double = js("symbol.getImageBounds().getWidth()")
internal fun iconHeight(symbol: JsAny): Double = js("symbol.getImageBounds().getHeight()")
private fun setCenter(picture: JsAny, symbol: JsAny): Unit = js(
    """{
    const center = symbol.getSymbolCenterPoint();
    picture.centerX = center.getX();
    picture.centerY = center.getY();
}""",
)

/** Lets the browser draw an SVG picture, and hands over its pixels a little later. */
internal fun drawPicture(svg: String, width: Double, height: Double, onReady: (JsAny) -> Unit): Unit = js(
    """{
    const image = new Image();
    image.onload = () => {
        const canvas = document.createElement("canvas");
        canvas.width = Math.ceil(width);
        canvas.height = Math.ceil(height);
        const context = canvas.getContext("2d", { willReadFrequently: true });
        context.drawImage(image, 0, 0, width, height);
        const data = new Int32Array(context.getImageData(0, 0, canvas.width, canvas.height).data.buffer);
        onReady({ width: canvas.width, height: canvas.height, data });
    };
    image.onerror = () => console.error("A symbol could not be drawn");
    image.src = "data:image/svg+xml;charset=utf-8," + encodeURIComponent(svg);
}""",
)
