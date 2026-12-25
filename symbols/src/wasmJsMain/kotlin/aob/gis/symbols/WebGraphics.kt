@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package aob.gis.symbols

import aob.gis.map.SymbolDrawing
import aob.gis.map.SymbolPicture
import aob.gis.map.readPicture
import aob.gis.text.toNumber
import kotlin.math.roundToInt

// The part of mil-sym-ts that draws lines and areas.

internal fun readGraphicTypes(library: JsAny, standard: SymbolStandard): List<GraphicType> =
    describeTypes(library, standard.version).split('\n').filter { it.isNotEmpty() }.map { line ->
        val parts = line.split('\t')
        GraphicBuilder.type(
            standard, parts[0], parts[1], parts[2], parts[3], parts[4].toInt(), parts[5].toInt(),
            parts[6].toNumber().coerceAtMost(Int.MAX_VALUE.toDouble()).toInt(), parts[7].split(','),
        )
    }

internal fun drawGraphic(library: JsAny, request: GraphicRequest, type: GraphicType): SymbolDrawing? {
    val plane = request.plane
    val style = request.style
    val texts = newMap()
    for ((amplifier, text) in request.texts) put(texts, amplifier.key, text)
    val clip = request.clip
    val fill = if (type.isArea) (style.fillOpacity * 255).roundToInt() else 0
    val drawing = drawWithLibrary(
        library, request.code.digits, numbers(request.points), texts,
        numbers(request.distances), numbers(request.azimuths), numbers(request.altitudes),
        style.lineRgb and 0xFFFFFF, (style.fillRgb and 0xFFFFFF) or (fill shl 24), style.lineWidth.roundToInt().coerceAtLeast(1),
        (PICTURE_SIZE * request.pixelScale).roundToInt(),
        if (clip == null) null else numbers(doubleArrayOf(clip.minX, clip.minY, clip.width, clip.height)),
        { x, y -> plane.toPlaces(doubleArrayOf(x, y)).let { pair(it[0], it[1]) } },
        { x, y -> request.toPixels(x, y).let { pair(it[0], it[1]) } },
    )
    val builder = GraphicBuilder(request, type)
    val reader = Reader(drawing)
    repeat(reader.int()) {
        val line = reader.color()
        val inside = reader.color()
        val width = reader.next()
        val isDashed = reader.int() == 1
        val isHatched = reader.int() == 1
        val polylines = List(reader.int()) { DoubleArray(reader.int() * 2) { reader.next() } }
        builder.addShape(line, inside, width, isDashed, isHatched, polylines)
    }
    repeat(reader.int()) { i ->
        val x = reader.next()
        val y = reader.next()
        val offsetX = reader.next()
        val offsetY = reader.next()
        val angle = reader.next()
        val justify = reader.int()
        val color = reader.color()
        val image = imageAt(drawing, i)
        if (image == null) {
            builder.addText(textAt(drawing, i), x, y, offsetX, offsetY, angle, justify, color)
            return@repeat
        }
        val width = iconWidth(image)
        val height = iconHeight(image)
        builder.addPicture(
            SymbolPicture(
                builder.pictureKey(width, height), x + offsetX, y + offsetY,
                (width / request.pixelScale).toFloat(), (height / request.pixelScale).toFloat(), angle,
            ) { onReady ->
                drawPicture(iconSvg(image), width, height) { onReady(readPicture(it, (width / 2).toFloat(), (height / 2).toFloat())) }
            },
        )
    }
    return builder.build()
}

private class Reader(private val drawing: JsAny) {
    private var at = 0
    fun next(): Double = numberAt(drawing, at++)
    fun int(): Int = next().toInt()

    /** `0xAARRGGBB`, or null if there is none. */
    fun color(): Int? = next().let { if (it < 0) null else it.toLong().toInt() }
}

/** Size of the mines and warning signs in an area. */
private const val PICTURE_SIZE = 40

private fun numbers(values: DoubleArray): JsAny = newArray(values.size).also { for (i in values.indices) setNumber(it, i, values[i]) }
private fun newArray(size: Int): JsAny = js("new Array(size)")
private fun setNumber(array: JsAny, at: Int, value: Double): Unit = js("{ array[at] = value; }")
private fun pair(x: Double, y: Double): JsAny = js("({ x: x, y: y })")
private fun numberAt(drawing: JsAny, at: Int): Double = js("drawing.numbers[at]")
private fun textAt(drawing: JsAny, at: Int): String = js("drawing.texts[at]")
private fun imageAt(drawing: JsAny, at: Int): JsAny? = js("drawing.images[at]")

private fun describeTypes(library: JsAny, version: Int): String = js(
    """{
    const lookup = library.MSLookup.getInstance(), lines = [];
    for (const id of [...new Set(lookup.getIDList(version))].filter(id => id.startsWith("25")).sort()) {
        const info = lookup.getMSLInfo(id, version), entity = id.substring(2), least = info.getMinPointCount();
        if (info.getDrawRule() === 0) continue;
        if (least <= 1 && !library.SymbolUtilities.isMultiPoint(version + "03250000" + entity + "0000")) continue;
        lines.push([entity, info.getName(), info.getPath() || "", info.getGeometry() || "", info.getDrawRule(), least,
            info.getMaxPointCount(), (info.getModifiers() || []).join(",")].join("\t"));
    }
    return lines.join("\n");
}""",
)

private fun drawWithLibrary(
    library: JsAny, code: String, points: JsAny, texts: JsAny, distances: JsAny, azimuths: JsAny, altitudes: JsAny,
    line: Int, fill: Int, lineWidth: Int, pictureSize: Int, clip: JsAny?,
    toPlace: (Double, Double) -> JsAny, toPixel: (Double, Double) -> JsAny,
): JsAny = js(
    """{
    const { Color, MilStdSymbol, Modifiers, Point2D, Rectangle2D } = library;
    const converter = {
        PixelsToGeo: pixel => { const place = toPlace(pixel.getX(), pixel.getY()); return new Point2D(place.x, place.y); },
        GeoToPixels: place => { const pixel = toPixel(place.getX(), place.getY()); return new Point2D(pixel.x, pixel.y); },
    };
    const places = [];
    for (let i = 0; i < points.length; i += 2) places.push(new Point2D(points[i], points[i + 1]));
    const symbol = new MilStdSymbol(code, null, places, new Map());
    texts.forEach((text, key) => symbol.setModifier(key, text));
    distances.forEach((value, i) => symbol.setModifier_AM_AN_X(Modifiers.AM_DISTANCE, value, i));
    azimuths.forEach((value, i) => symbol.setModifier_AM_AN_X(Modifiers.AN_AZIMUTH, value, i));
    altitudes.forEach((value, i) => symbol.setModifier_AM_AN_X(Modifiers.X_ALTITUDE_DEPTH, value, i));
    const color = (argb, alpha) => new Color(argb >> 16 & 255, argb >> 8 & 255, argb & 255, alpha);
    symbol.setLineColor(color(line, 255));
    symbol.setTextColor(color(line, 255));
    if (fill >>> 24 > 0) symbol.setFillColor(color(fill, fill >>> 24));
    symbol.setLineWidth(lineWidth);
    symbol.setUseDashArray(true);
    symbol.setUseFillPattern(true);
    symbol.setUseLinePattern(false);
    symbol.setUnitSize(pictureSize);
    library.clsRenderer.renderWithPolylines(symbol, converter, clip ? new Rectangle2D(...clip) : null);

    const numbers = [], names = [], images = [];
    const addColor = value => numbers.push(value ? value.toARGB() >>> 0 : -1);
    const shapes = symbol.getSymbolShapes() || [], modifiers = (symbol.getModifierShapes() || []).filter(it => it.getModifierPosition());
    numbers.push(shapes.length);
    for (const shape of shapes) {
        const stroke = shape.getStroke(), polylines = shape.getPolylines() || [], dash = stroke && stroke.getDashArray();
        addColor(shape.getLineColor());
        addColor(shape.getFillColor());
        numbers.push(stroke ? stroke.getLineWidth() : 0, dash && dash.length ? 1 : 0, shape.getPatternFillImageInfo() ? 1 : 0, polylines.length);
        for (const line of polylines) {
            numbers.push(line.length);
            for (const point of line) numbers.push(point.getX(), point.getY());
        }
    }
    numbers.push(modifiers.length);
    for (const modifier of modifiers) {
        const place = modifier.getModifierPosition(), anchor = modifier.getModifierAnchor() || place;
        const offset = modifier.getModifierAnchorOffset();
        numbers.push(
            anchor.getX(), anchor.getY(), offset ? offset.getX() : place.getX() - anchor.getX(),
            offset ? offset.getY() : place.getY() - anchor.getY(), modifier.getModifierAngle(), modifier.getTextJustify() || 0,
        );
        addColor(modifier.getFillColor() || modifier.getLineColor());
        names.push(modifier.getModifierString() || "");
        images.push(modifier.getModifierImageInfo() || null);
    }
    return { numbers, texts: names, images };
}""",
)
