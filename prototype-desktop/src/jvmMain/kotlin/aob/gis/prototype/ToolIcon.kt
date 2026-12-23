package aob.gis.prototype

import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Color
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.PaintStrokeCap
import org.jetbrains.skia.PaintStrokeJoin
import org.jetbrains.skia.Path
import org.w3c.dom.Element
import java.awt.Component
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.image.BufferedImage
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.swing.Icon
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.roundToInt

/** An icon from `icons.svg`, which the web page uses as well. It has the text colour of its component. */
internal class ToolIcon(name: String) : Icon {
    private val path = Path.makeFromSVGString(checkNotNull(PATHS[name]) { "There is no icon $name" })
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
        val bitmap = Bitmap()
        bitmap.allocPixels(ImageInfo(pixels, pixels, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
        bitmap.erase(Color.TRANSPARENT)
        val paint = Paint().apply {
            color = rgb
            isAntiAlias = true
            mode = PaintMode.STROKE
            strokeWidth = 1.6f
            strokeCap = PaintStrokeCap.ROUND
            strokeJoin = PaintStrokeJoin.ROUND
        }
        val canvas = Canvas(bitmap)
        canvas.scale(pixels / SIZE.toFloat(), pixels / SIZE.toFloat())
        canvas.drawPath(path, paint)
        // Copied, because the memory of the bitmap goes when Skia lets go of it.
        val argb = IntArray(pixels * pixels)
        ByteBuffer.wrap(checkNotNull(bitmap.readPixels())).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(argb)
        return BufferedImage(pixels, pixels, BufferedImage.TYPE_INT_ARGB_PRE).apply {
            raster.setDataElements(0, 0, pixels, pixels, argb)
        }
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
