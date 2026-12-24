package aob.gis.prototype

import org.w3c.dom.Element
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Component
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Arc2D
import java.awt.geom.Path2D
import java.awt.image.BufferedImage
import javax.swing.Icon
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** An icon from `icons.svg`, which the web page uses as well. It has the text colour of its component. */
internal class ToolIcon(name: String) : Icon {
    private val path = parsePath(checkNotNull(PATHS[name]) { "There is no icon $name" })
    private var image: BufferedImage? = null
    private var color = 0

    override fun getIconWidth() = SIZE
    override fun getIconHeight() = SIZE

    override fun paintIcon(component: Component, graphics: Graphics, x: Int, y: Int) {
        val rgb = component.foreground.rgb
        // Drawn with all pixels of the screen, which can have more than one for each unit.
        val pixels = (SIZE * (graphics as Graphics2D).transform.scaleX).roundToInt()
        val drawn = image?.takeIf { color == rgb && it.width == pixels } ?: draw(rgb, pixels).also {
            image = it
            color = rgb
        }
        graphics.drawImage(drawn, x, y, SIZE, SIZE, null)
    }

    private fun draw(rgb: Int, pixels: Int): BufferedImage {
        val image = BufferedImage(pixels, pixels, BufferedImage.TYPE_INT_ARGB_PRE)
        val graphics = image.createGraphics()
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        graphics.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        graphics.scale(pixels / SIZE.toDouble(), pixels / SIZE.toDouble())
        graphics.color = Color(rgb)
        graphics.stroke = BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        graphics.draw(path)
        graphics.dispose()
        return image
    }

    private companion object {
        const val SIZE = 22

        /** The path of each icon by its name. */
        val PATHS: Map<String, String> = loadResource("/icons.svg").inputStream().use { file ->
            val symbols = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("symbol")
            (0 until symbols.length).map { symbols.item(it) as Element }.associate { symbol ->
                symbol.getAttribute("id") to (symbol.getElementsByTagName("path").item(0) as Element).getAttribute("d")
            }
        }
    }
}

/** Reads the path of an icon: every SVG command except the ones for quadratic curves. Arcs are round. */
internal fun parsePath(text: String): Path2D {
    val path = Path2D.Double()
    val parts = Regex("[A-Za-z]|-?(\\d+\\.?\\d*|\\.\\d+)").findAll(text).map { it.value }.toList()
    var at = 0
    var command = ' '
    var x = 0.0
    var y = 0.0
    var startX = 0.0
    var startY = 0.0
    // The last control point of a curve, which a smooth curve goes on from.
    var controlX = 0.0
    var controlY = 0.0
    fun next() = parts[at++].toDouble()
    while (at < parts.size) {
        // Without a new letter, the last command goes on.
        if (parts[at][0].isLetter()) command = parts[at++][0]
        val isRelative = command.isLowerCase()
        fun nextX() = next() + if (isRelative) x else 0.0
        fun nextY() = next() + if (isRelative) y else 0.0
        if (command.uppercaseChar() !in "CS") {
            controlX = x
            controlY = y
        }
        when (command.uppercaseChar()) {
            'M' -> {
                x = nextX()
                y = nextY()
                startX = x
                startY = y
                path.moveTo(x, y)
                // More places after the first one are lines.
                command = if (isRelative) 'l' else 'L'
            }
            'L' -> {
                x = nextX()
                y = nextY()
                path.lineTo(x, y)
            }
            'H' -> {
                x = nextX()
                path.lineTo(x, y)
            }
            'V' -> {
                y = nextY()
                path.lineTo(x, y)
            }
            'C' -> {
                val places = DoubleArray(6) { if (it % 2 == 0) nextX() else nextY() }
                path.curveTo(places[0], places[1], places[2], places[3], places[4], places[5])
                controlX = places[2]
                controlY = places[3]
                x = places[4]
                y = places[5]
            }
            'S' -> {
                val places = DoubleArray(4) { if (it % 2 == 0) nextX() else nextY() }
                path.curveTo(2 * x - controlX, 2 * y - controlY, places[0], places[1], places[2], places[3])
                controlX = places[0]
                controlY = places[1]
                x = places[2]
                y = places[3]
            }
            'A' -> {
                val radius = next()
                check(next() == radius && next() == 0.0) { "Only round arcs: $text" }
                val isLong = next() == 1.0
                val isClockwise = next() == 1.0
                val endX = nextX()
                val endY = nextY()
                path.append(arc(x, y, endX, endY, radius, isLong, isClockwise), true)
                x = endX
                y = endY
            }
            'Z' -> {
                path.closePath()
                x = startX
                y = startY
            }
            else -> error("The path command $command is not supported: $text")
        }
    }
    return path
}

private fun arc(x0: Double, y0: Double, x1: Double, y1: Double, radius: Double, isLong: Boolean, isClockwise: Boolean): Arc2D {
    val length = hypot(x1 - x0, y1 - y0)
    val r = maxOf(radius, length / 2)
    val height = sqrt(r * r - length * length / 4) * if (isLong == isClockwise) -1 else 1
    val centerX = (x0 + x1) / 2 - (y1 - y0) / length * height
    val centerY = (y0 + y1) / 2 + (x1 - x0) / length * height
    // Java counts angles the other way round, because y goes down.
    val start = Math.toDegrees(atan2(centerY - y0, x0 - centerX))
    val end = Math.toDegrees(atan2(centerY - y1, x1 - centerX))
    val way = if (isClockwise) -(start - end).mod(360.0) else (end - start).mod(360.0)
    return Arc2D.Double(centerX - r, centerY - r, 2 * r, 2 * r, start, way, Arc2D.OPEN)
}
