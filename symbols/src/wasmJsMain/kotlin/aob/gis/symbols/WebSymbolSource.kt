@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package aob.gis.symbols

import aob.gis.map.IconImage
import aob.gis.map.readPicture

/**
 * Loads the symbols, about 1.5 MB compressed, and hands over the source that draws them. An app
 * that never calls this doesn't load them.
 *
 * The browser finds them under the name `@armyc2.c5isr.renderer/mil-sym-ts-web`, through a bundler
 * or an import map. They are mil-sym-ts, the renderer of the US Army's Mission Command software.
 */
public fun loadSymbolSource(onReady: (SymbolSource) -> Unit, onError: (String) -> Unit): Unit =
    loadLibrary({ onReady(WebSymbolSource(it)) }, onError)

private class WebSymbolSource(private val library: JsAny) : SymbolSource {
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
    library.MSLookup.getInstance().getMSLInfo(code).getMinPointCount() <= 1""",
)
private fun newMap(): JsAny = js("new Map()")
private fun put(map: JsAny, key: String, value: String): Unit = js("{ map.set(key, value); }")
private fun centerX(picture: JsAny): Double = js("picture.centerX")
private fun centerY(picture: JsAny): Double = js("picture.centerY")

private fun render(library: JsAny, code: String, modifiers: JsAny, size: String, onReady: (JsAny) -> Unit): Unit = js(
    """{
    const symbol = library.MilStdIconRenderer.getInstance().RenderSVG(code, modifiers, new Map([["PIXELSIZE", size]]));
    if (!symbol) return;
    const bounds = symbol.getImageBounds(), center = symbol.getSymbolCenterPoint();
    const width = Math.ceil(bounds.getWidth()), height = Math.ceil(bounds.getHeight());
    const image = new Image();
    image.onload = () => {
        const canvas = document.createElement("canvas");
        canvas.width = width;
        canvas.height = height;
        const context = canvas.getContext("2d", { willReadFrequently: true });
        context.drawImage(image, 0, 0, bounds.getWidth(), bounds.getHeight());
        const data = new Int32Array(context.getImageData(0, 0, width, height).data.buffer);
        onReady({ width, height, data, centerX: center.getX(), centerY: center.getY() });
    };
    image.onerror = () => console.error("Symbol " + code + " could not be drawn");
    image.src = "data:image/svg+xml;charset=utf-8," + encodeURIComponent(symbol.getSVG());
}""",
)
