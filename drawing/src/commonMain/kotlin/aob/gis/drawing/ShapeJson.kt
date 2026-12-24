package aob.gis.drawing

import aob.gis.formats.FormatException
import aob.gis.formats.GeoJson
import aob.gis.geometry.PartType
import aob.gis.map.CorridorForm
import aob.gis.map.EllipseForm
import aob.gis.map.FillPattern
import aob.gis.map.LineDash
import aob.gis.map.LineForm
import aob.gis.map.PointForm
import aob.gis.map.PolygonForm
import aob.gis.map.RectangleForm
import aob.gis.map.SectorForm
import aob.gis.map.Shape
import aob.gis.map.ShapeForm
import aob.gis.map.ShapeStyle
import aob.gis.map.ShapeSymbol

/**
 * Saves shapes as GeoJSON and reads them back.
 *
 * Other programs see ordinary points, lines and polygons, with colours in the names of the
 * simplestyle specification (`stroke`, `fill` and so on). What GeoJSON has no words for, such as the
 * radius of a circle, is in extra properties, so a circle comes back as a circle.
 */
public object ShapeJson {
    public fun write(shapes: Iterable<Shape>): String = buildString {
        append("""{"type":"FeatureCollection","features":[""")
        for ((i, shape) in shapes.withIndex()) {
            if (i > 0) append(",\n")
            append("""{"type":"Feature","geometry":""")
            appendGeometry(shape.form)
            append(""","properties":{""")
            appendProperties(shape)
            append("}}")
        }
        append("]}")
    }

    /**
     * Reads any GeoJSON. A geometry with several parts becomes several shapes.
     *
     * @param defaults the look of shapes whose colours the file doesn't tell.
     * @param readSymbol makes the symbol of a shape from its properties, or returns null if it has none.
     * [write] has put the [ShapeSymbol.properties] there.
     * @throws FormatException if the text is not valid GeoJSON.
     */
    public fun read(
        text: String, defaults: ShapeStyle = ShapeStyle(), readSymbol: (Map<String, String>) -> ShapeSymbol? = { null },
    ): List<Shape> {
        val data = GeoJson.read(text)
        val shapes = ArrayList<Shape>()
        for (feature in 0 until data.geometries.size) {
            val properties = data.properties(feature)
            val style = readStyle(properties, defaults)
            val title = properties["title"] as? String ?: properties["name"] as? String ?: ""
            val symbol = readSymbol(properties.entries.mapNotNull { (key, value) -> (value as? String)?.let { key to it } }.toMap())
            val greatCircle = properties["greatCircle"] == true
            val special = try {
                readForm(properties)
            } catch (problem: IllegalArgumentException) {
                throw FormatException("Feature $feature: ${problem.message}")
            }
            if (special != null) {
                shapes += Shape(special, style, title, greatCircle, symbol)
                continue
            }
            val batch = data.geometries
            for (part in batch.partStart(feature) until batch.partEnd(feature)) {
                val rings = (batch.ringStart(part) until batch.ringEnd(part)).map { ring ->
                    batch.coordinates.copyOfRange(2 * batch.pointStart(ring), 2 * batch.pointEnd(ring))
                }
                val form = when (batch.partType(part)) {
                    PartType.POINT -> PointForm(rings[0][0], rings[0][1])
                    PartType.LINE_STRING -> if (rings[0].size >= 4) LineForm(rings[0]) else null
                    PartType.POLYGON -> rings.filter { it.size >= 6 }
                        .takeIf { it.isNotEmpty() && rings[0].size >= 6 }?.let(::PolygonForm)
                } ?: continue
                shapes += Shape(form, if (form is PointForm && "stroke-width" !in properties) style.copy(lineWidth = 10f) else style, title, greatCircle, symbol)
            }
        }
        return shapes
    }

    private fun StringBuilder.appendGeometry(form: ShapeForm) {
        when (form) {
            is PointForm -> append("""{"type":"Point","coordinates":[${form.longitude},${form.latitude}]}""")
            is LineForm -> {
                append("""{"type":"LineString","coordinates":""")
                appendPoints(form.points)
                append('}')
            }
            else -> {
                append("""{"type":"Polygon","coordinates":[""")
                for ((i, ring) in form.rings().withIndex()) {
                    if (i > 0) append(',')
                    // The outline runs against the clock and holes with it, as RFC 7946 asks.
                    val ordered = if (isClockwise(ring) == (i > 0)) ring else reversed(ring)
                    appendPoints(ordered + ordered.copyOf(2))
                }
                append("]}")
            }
        }
    }

    private fun StringBuilder.appendPoints(points: DoubleArray) {
        append('[')
        for (i in points.indices step 2) {
            if (i > 0) append(',')
            append('[').append(points[i]).append(',').append(points[i + 1]).append(']')
        }
        append(']')
    }

    private fun StringBuilder.appendProperties(shape: Shape) {
        val style = shape.style
        append(""""stroke":"${color(style.lineRgb)}","stroke-opacity":${style.lineOpacity},"stroke-width":${style.lineWidth}""")
        append(""","fill":"${color(style.fillRgb)}","fill-opacity":${style.fillOpacity},"textColor":"${color(style.textRgb)}"""")
        if (style.dash != LineDash.SOLID) append(""","dash":"${style.dash.name}"""")
        if (style.fillPattern != FillPattern.SOLID) append(""","fillPattern":"${style.fillPattern.name}"""")
        if (style.startArrow) append(""","startArrow":true""")
        if (style.endArrow) append(""","endArrow":true""")
        if (shape.greatCircle) append(""","greatCircle":true""")
        if (shape.text.isNotEmpty()) append(""","title":${quoted(shape.text)}""")
        shape.symbol?.properties?.forEach { (key, value) -> append(",${quoted(key)}:${quoted(value)}") }
        when (val form = shape.form) {
            is RectangleForm -> append(
                ""","shape":"rectangle","center":[${form.longitude},${form.latitude}],"width":${form.width},"height":${form.height},"rotation":${form.rotation}""",
            )
            is EllipseForm -> append(
                ""","shape":"ellipse","center":[${form.longitude},${form.latitude}],"radiusX":${form.radiusX},"radiusY":${form.radiusY},"rotation":${form.rotation}""",
            )
            is SectorForm -> append(
                ""","shape":"sector","center":[${form.longitude},${form.latitude}],"innerRadius":${form.innerRadius},"outerRadius":${form.outerRadius},"startBearing":${form.startBearing},"sweep":${form.sweep}""",
            )
            is CorridorForm -> {
                append(""","shape":"corridor","width":${form.width},"line":""")
                appendPoints(form.points)
            }
            is PointForm, is LineForm, is PolygonForm -> Unit
        }
    }

    private fun readForm(properties: Map<String, Any?>): ShapeForm? {
        fun number(name: String) = requireNotNull(properties[name] as? Double) { "\"$name\" is missing or not a number" }
        fun pair(value: Any?): List<Double> {
            val numbers = (value as? List<*>)?.map { it as? Double }
            require(numbers != null && numbers.size >= 2 && null !in numbers) { "A position is missing or not two numbers" }
            return numbers.filterNotNull()
        }
        return when (properties["shape"]) {
            "rectangle" -> pair(properties["center"]).let { (x, y) ->
                RectangleForm(x, y, number("width"), number("height"), number("rotation"))
            }
            "ellipse" -> pair(properties["center"]).let { (x, y) ->
                EllipseForm(x, y, number("radiusX"), number("radiusY"), number("rotation"))
            }
            "sector" -> pair(properties["center"]).let { (x, y) ->
                SectorForm(x, y, number("innerRadius"), number("outerRadius"), number("startBearing"), number("sweep"))
            }
            "corridor" -> {
                val line = requireNotNull(properties["line"] as? List<*>) { "\"line\" is missing" }.map(::pair)
                CorridorForm(DoubleArray(line.size * 2) { line[it / 2][it % 2] }, number("width"))
            }
            // Anything else is somebody else's property.
            else -> null
        }
    }

    private fun readStyle(properties: Map<String, Any?>, defaults: ShapeStyle): ShapeStyle {
        fun float(name: String, default: Float) =
            (properties[name] as? Double)?.takeIf { it.isFinite() && it >= 0 }?.toFloat() ?: default
        val line = readColor(properties["stroke"]) ?: defaults.lineRgb
        return ShapeStyle(
            lineRgb = line,
            lineOpacity = float("stroke-opacity", defaults.lineOpacity).coerceAtMost(1f),
            lineWidth = float("stroke-width", defaults.lineWidth).coerceAtMost(100f),
            dash = LineDash.entries.firstOrNull { it.name == properties["dash"] } ?: defaults.dash,
            startArrow = properties["startArrow"] as? Boolean ?: defaults.startArrow,
            endArrow = properties["endArrow"] as? Boolean ?: defaults.endArrow,
            fillRgb = readColor(properties["fill"]) ?: if ("stroke" in properties) line else defaults.fillRgb,
            fillOpacity = float("fill-opacity", defaults.fillOpacity).coerceAtMost(1f),
            fillPattern = FillPattern.entries.firstOrNull { it.name == properties["fillPattern"] } ?: defaults.fillPattern,
            textRgb = readColor(properties["textColor"]) ?: defaults.textRgb,
        )
    }

    private fun color(rgb: Int) = "#" + (rgb and 0xFFFFFF).toString(16).padStart(6, '0')

    /** Reads `#rrggbb` or `#rgb`, with or without the `#`. */
    private fun readColor(value: Any?): Int? {
        val digits = (value as? String)?.removePrefix("#") ?: return null
        if (digits.any { it.digitToIntOrNull(16) == null }) return null
        return when (digits.length) {
            6 -> digits.toInt(16)
            3 -> digits.map { "$it$it" }.joinToString("").toInt(16)
            else -> null
        }
    }

    private fun quoted(text: String) = buildString {
        append('"')
        for (char in text) when {
            char == '"' || char == '\\' -> append('\\').append(char)
            char == '\n' -> append("\\n")
            char < ' ' -> append("\\u").append(char.code.toString(16).padStart(4, '0'))
            else -> append(char)
        }
        append('"')
    }

    private fun isClockwise(ring: DoubleArray): Boolean {
        var sum = 0.0
        var x = 0.0
        for (i in ring.indices step 2) {
            val j = (i + 2) % ring.size
            var step = ring[j] - ring[i]
            step -= 360.0 * kotlin.math.round(step / 360.0)
            sum += (2 * x + step) * (ring[j + 1] - ring[i + 1])
            x += step
        }
        return sum < 0
    }

    private fun reversed(ring: DoubleArray) = DoubleArray(ring.size) { ring[ring.size - 2 - it / 2 * 2 + it % 2] }
}
