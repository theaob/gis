package aob.gis.prototype

import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.LinearGradientPaint
import java.awt.RenderingHints
import javax.swing.JComponent

/** The colours of the terrain with their meaning below. */
internal class LegendBar(private val textColor: Color) : JComponent() {
    private var legend: TerrainLegend? = null

    init {
        font = Font(Font.SANS_SERIF, Font.PLAIN, 11)
        preferredSize = Dimension(260, 30)
        minimumSize = preferredSize
        maximumSize = preferredSize
        isVisible = false
    }

    fun show(next: TerrainLegend?) {
        if (next?.colors == legend?.colors && next?.marks == legend?.marks) return
        legend = next
        isVisible = next != null
        repaint()
    }

    override fun paintComponent(graphics: Graphics) {
        val legend = legend ?: return
        val drawing = graphics.create() as Graphics2D
        drawing.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        // Java wants every place to be higher than the one before, also where a colour ends at once.
        val places = FloatArray(legend.colors.size)
        legend.colors.forEachIndexed { index, (place, _) ->
            places[index] = if (index == 0) place.toFloat() else maxOf(place.toFloat(), Math.nextUp(places[index - 1]))
        }
        for (index in places.indices.reversed()) {
            val limit = if (index == places.lastIndex) 1f else Math.nextDown(places[index + 1])
            places[index] = minOf(places[index], limit)
        }
        drawing.paint = LinearGradientPaint(0f, 0f, width.toFloat(), 0f, places, Array(places.size) { Color(legend.colors[it].second) })
        drawing.fillRect(0, 2, width, 11)
        drawing.color = textColor
        for ((place, text) in legend.marks) {
            // The first one starts at its place, and the last one ends there.
            drawing.drawString(text, ((width - drawing.fontMetrics.stringWidth(text)) * place).toFloat(), 26f)
        }
        drawing.dispose()
    }
}
