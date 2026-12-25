package aob.gis.symbols

import aob.gis.map.IconImage
import aob.gis.map.SymbolDrawing
import aob.gis.map.SymbolPicture
import armyc2.c5isr.RenderMultipoints.clsRenderer
import armyc2.c5isr.renderer.utilities.IPointConversion
import armyc2.c5isr.renderer.utilities.MSLookup
import armyc2.c5isr.renderer.utilities.MilStdSymbol
import armyc2.c5isr.renderer.utilities.Modifiers
import armyc2.c5isr.renderer.utilities.ShapeInfo
import armyc2.c5isr.renderer.utilities.SymbolUtilities
import java.awt.Color
import java.awt.geom.Point2D
import java.awt.geom.Rectangle2D
import kotlin.math.roundToInt

/** The part of mil-sym-java that draws lines and areas. */
internal class JavaGraphics {
    fun types(standard: SymbolStandard): List<GraphicType> {
        val lookup = MSLookup.getInstance()
        val version = standard.version
        return lookup.getIDList(version).filter { it.startsWith("25") }.distinct().sorted().mapNotNull { id ->
            val info = lookup.getMSLInfo(id, version)
            val entity = id.substring(2)
            val isGraphic = info.drawRule != 0 &&
                (info.minPointCount > 1 || SymbolUtilities.isMultiPoint("${version}03250000${entity}0000"))
            if (!isGraphic) return@mapNotNull null
            GraphicBuilder.type(
                standard, entity, info.name, info.path.orEmpty(), info.geometry.orEmpty(), info.drawRule,
                info.minPointCount, info.maxPointCount, info.modifiers.orEmpty(),
            )
        }
    }

    fun draw(request: GraphicRequest, type: GraphicType): SymbolDrawing? {
        val plane = request.plane
        val converter = object : IPointConversion {
            override fun PixelsToGeo(pixel: Point2D) = point(plane.toPlaces(doubleArrayOf(pixel.x, pixel.y)))
            override fun GeoToPixels(place: Point2D) = point(plane.toPixels(doubleArrayOf(place.x, place.y)))
        }
        val points = ArrayList<Point2D>()
        for (i in request.points.indices step 2) points += Point2D.Double(request.points[i], request.points[i + 1])
        val symbol = MilStdSymbol(request.code.digits, null, points, HashMap<String, String>())
        for ((amplifier, text) in request.texts) symbol.setModifier(amplifier.key, text)
        request.distances.forEachIndexed { i, value -> symbol.setModifier_AM_AN_X(Modifiers.AM_DISTANCE, value, i) }
        request.azimuths.forEachIndexed { i, value -> symbol.setModifier_AM_AN_X(Modifiers.AN_AZIMUTH, value, i) }
        request.altitudes.forEachIndexed { i, value -> symbol.setModifier_AM_AN_X(Modifiers.X_ALTITUDE_DEPTH, value, i) }
        val style = request.style
        symbol.lineColor = Color(style.lineRgb)
        symbol.textColor = Color(style.lineRgb)
        if (type.isArea && style.fillOpacity > 0f) {
            symbol.fillColor = Color((style.fillRgb and 0xFFFFFF) or ((style.fillOpacity * 255).roundToInt() shl 24), true)
        }
        symbol.lineWidth = style.lineWidth.roundToInt().coerceAtLeast(1)
        symbol.useDashArray = true
        symbol.useFillPattern = true
        symbol.setUseLinePattern(false)
        symbol.setUnitSize((PICTURE_SIZE * request.pixelScale).roundToInt())
        val clip = request.clip?.let { Rectangle2D.Double(it.minX, it.minY, it.width, it.height) }
        clsRenderer.renderWithPolylines(symbol, converter, clip as Any?)

        val builder = GraphicBuilder(request, type)
        for (shape in symbol.symbolShapes.orEmpty()) {
            val stroke = shape.stroke as? java.awt.BasicStroke
            builder.addShape(
                shape.lineColor?.rgb, shape.fillColor?.rgb, stroke?.lineWidth?.toDouble() ?: 0.0, stroke?.dashArray != null,
                shape.patternFillImage != null || shape.texturePaint != null,
                shape.polylines.orEmpty().map { line -> DoubleArray(line.size * 2) { if (it % 2 == 0) line[it / 2].x else line[it / 2].y } },
            )
        }
        for (shape in symbol.modifierShapes.orEmpty()) add(shape, request, builder)
        return builder.build()
    }

    private fun add(shape: ShapeInfo, request: GraphicRequest, builder: GraphicBuilder) {
        val place = shape.modifierPosition ?: return
        val anchor = shape.modifierAnchor ?: place
        val offset = shape.modifierAnchorOffset ?: Point2D.Double(place.x - anchor.x, place.y - anchor.y)
        val image = shape.modifierImage
        if (image == null) {
            builder.addText(
                shape.modifierString.orEmpty(), anchor.x, anchor.y, offset.x, offset.y, shape.modifierAngle, shape.textJustify,
                shape.fillColor?.rgb ?: shape.lineColor?.rgb,
            )
            return
        }
        val width = image.width / request.pixelScale
        val height = image.height / request.pixelScale
        builder.addPicture(
            SymbolPicture(
                builder.pictureKey(image.width.toDouble(), image.height.toDouble()),
                anchor.x + offset.x, anchor.y + offset.y, width, height, shape.modifierAngle,
            ) { onReady ->
                onReady(IconImage(image.width, image.height, image.getRGB(0, 0, image.width, image.height, null, 0, image.width)))
            },
        )
    }

    private fun point(pair: DoubleArray): Point2D = Point2D.Double(pair[0], pair[1])

    private companion object {
        /** Size of the mines and warning signs in an area. */
        const val PICTURE_SIZE = 40
    }
}
