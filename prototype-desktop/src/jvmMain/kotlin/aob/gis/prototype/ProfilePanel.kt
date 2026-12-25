package aob.gis.prototype

import aob.gis.raster.Sight
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.Path2D
import java.util.Locale
import javax.swing.BorderFactory
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.Timer
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/** The heights along a line of sight or an elevation profile, as a chart below the map. */
internal class ProfilePanel(private val sighting: Sighting) : JPanel() {
    private var shownRevision = -1

    /** Places of the profile that are drawn, one for each pixel. */
    private var places = IntArray(0)

    /** The one under the pointer, as a place of the profile, or -1. */
    private var pointed = -1

    init {
        background = PANEL
        border = BorderFactory.createMatteBorder(1, 0, 0, 0, LINE)
        preferredSize = Dimension(0, 190)
        isVisible = false
        font = JLabel().font.deriveFont(Font.PLAIN, 12f)
        val mouse = object : MouseAdapter() {
            override fun mouseMoved(event: MouseEvent) {
                val profile = sighting.profile ?: return
                val share = (event.x - LEFT).toDouble() / (width - LEFT - RIGHT)
                point(places.minByOrNull { abs(profile.distances[it] - share * profile.length) } ?: -1)
            }

            override fun mouseExited(event: MouseEvent) = point(-1)
        }
        addMouseListener(mouse)
        addMouseMotionListener(mouse)
        Timer(50) { refresh() }.start()
    }

    private fun point(place: Int) {
        pointed = place
        sighting.marked = place
        repaint()
    }

    private fun refresh() {
        val isUsed = sighting.isActive && sighting.mode in PROFILE_MODES && sighting.profile?.range != null
        if (isUsed != isVisible) {
            isVisible = isUsed
            parent.revalidate()
        }
        if (!isUsed || sighting.revision == shownRevision) return
        shownRevision = sighting.revision
        pointed = -1
        repaint()
    }

    override fun paintComponent(graphics: Graphics) {
        super.paintComponent(graphics)
        val profile = sighting.profile ?: return
        val range = profile.range ?: return
        val sight = sighting.sight
        val pen = graphics.create() as Graphics2D
        pen.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        pen.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        places = sighting.chartPlaces(max(2, width - LEFT - RIGHT))
        val last = profile.size - 1
        val top = if (sight == null) range.endInclusive else maxOf(range.endInclusive, sight.lineHeight(0), sight.lineHeight(last))
        val room = max(10.0, (top - range.start) * 0.08)
        val low = range.start - room
        val high = top + room
        val length = profile.length.coerceAtLeast(1.0)
        val bottom = height - BOTTOM
        fun x(distance: Double) = LEFT + distance / length * (width - LEFT - RIGHT)
        fun y(value: Double) = bottom - (value - low) / (high - low) * (bottom - TOP)

        val metrics = pen.fontMetrics
        for (tick in ticks(low, high, 4.0)) {
            pen.color = GRID
            pen.drawLine(LEFT, y(tick).roundToInt(), width - RIGHT, y(tick).roundToInt())
            pen.color = MUTED
            val text = "%,d m".format(Locale.ENGLISH, tick.roundToInt())
            pen.drawString(text, LEFT - 8 - metrics.stringWidth(text), y(tick).roundToInt() + metrics.ascent / 2 - 1)
        }
        val unit = if (length >= 2000) 1000.0 else 1.0
        for (tick in ticks(0.0, length / unit, (width / 110.0).coerceIn(2.0, 8.0))) {
            val number = if (tick == floor(tick)) "%,d".format(Locale.ENGLISH, tick.toLong()) else "%.1f".format(Locale.ENGLISH, tick)
            val text = if (unit == 1.0) "$number m" else "$number km"
            val left = (x(tick * unit) - metrics.stringWidth(text) / 2).toInt().coerceAtMost(width - 4 - metrics.stringWidth(text))
            pen.drawString(text, left, bottom + 6 + metrics.ascent)
        }

        // The ground, with a gap where it is not known.
        var from = 0
        while (from < places.size) {
            if (profile.heights[places[from]].isNaN()) {
                from++
                continue
            }
            var to = from
            while (to + 1 < places.size && !profile.heights[places[to + 1]].isNaN()) to++
            fun moveAlong(path: Path2D, i: Int) = path.lineTo(x(profile.distances[places[i]]), y(profile.heights[places[i]].toDouble()))
            val area = Path2D.Double()
            area.moveTo(x(profile.distances[places[from]]), bottom.toDouble())
            for (i in from..to) moveAlong(area, i)
            area.lineTo(x(profile.distances[places[to]]), bottom.toDouble())
            pen.color = GROUND
            pen.fill(area)
            var at = from
            while (at < to) {
                val kind = sight?.ground?.get(places[at + 1])
                val path = Path2D.Double()
                path.moveTo(x(profile.distances[places[at]]), y(profile.heights[places[at]].toDouble()))
                do moveAlong(path, ++at) while (at < to && sight?.ground?.get(places[at + 1]) == kind)
                pen.color = color(kind)
                pen.stroke = if (kind == Sight.HIDDEN) DASHED else SOLID
                pen.draw(path)
            }
            from = to + 1
        }
        pen.stroke = SOLID
        if (sight != null) {
            pen.color = SIGHT
            val path = Path2D.Double()
            places.forEachIndexed { i, place ->
                val lineX = x(profile.distances[place])
                val lineY = y(sight.lineHeight(place))
                if (i == 0) path.moveTo(lineX, lineY) else path.lineTo(lineX, lineY)
            }
            pen.draw(path)
        }
        drawLegend(pen, sight?.ground?.toSet().orEmpty())
        if (pointed in 0..last) {
            val pointedX = x(profile.distances[pointed]).roundToInt()
            pen.color = TEXT
            pen.stroke = BasicStroke(1f)
            pen.drawLine(pointedX, TOP, pointedX, bottom)
            val height = profile.heights[pointed]
            if (!height.isNaN()) pen.fillOval(pointedX - 4, y(height.toDouble()).roundToInt() - 4, 8, 8)
            val place = "%.2f km".format(Locale.ENGLISH, profile.distances[pointed] / 1000)
            val ground = if (height.isNaN()) "height not known" else "ground ${Sighting.metres(height.toDouble())}"
            val line = if (sight == null) "" else ", line ${Sighting.metres(sight.lineHeight(pointed))}"
            val text = "$place: $ground$line"
            pen.drawString(text, width - RIGHT - metrics.stringWidth(text), 6 + metrics.ascent)
        }
        pen.dispose()
    }

    private fun drawLegend(pen: Graphics2D, kinds: Set<Sight>) {
        var x = LEFT
        fun entry(name: String, color: Color, stroke: BasicStroke) {
            val baseline = 6 + pen.fontMetrics.ascent
            pen.color = color
            pen.stroke = stroke
            pen.drawLine(x, baseline - 4, x + 16, baseline - 4)
            pen.color = MUTED
            pen.drawString(name, x + 22, baseline)
            x += 22 + pen.fontMetrics.stringWidth(name) + 18
        }
        if (kinds.isEmpty()) return
        if (Sight.VISIBLE in kinds) entry("Visible", color(Sight.VISIBLE), SOLID)
        if (Sight.HIDDEN in kinds) entry("Hidden", color(Sight.HIDDEN), DASHED)
        if (Sight.UNKNOWN in kinds) entry("Not known", color(Sight.UNKNOWN), SOLID)
        entry("Line of sight", SIGHT, SOLID)
    }

    private fun color(kind: Sight?) = when (kind) {
        Sight.VISIBLE -> VISIBLE
        Sight.HIDDEN -> HIDDEN
        Sight.UNKNOWN -> UNKNOWN
        null -> SIGHT
    }

    private companion object {
        val PROFILE_MODES = setOf(SightMode.LINE, SightMode.PROFILE)
        const val LEFT = 70
        const val RIGHT = 16
        const val TOP = 30
        const val BOTTOM = 26
        val PANEL = Color(0x122835)
        val LINE = Color(0x37596B)
        val GRID = Color(0x24, 0x40, 0x50)
        val TEXT = Color(0xE4EFF4)
        val MUTED = Color(0xB4CBD6)
        val GROUND = Color(0x7F, 0x9D, 0xAB, 0x59)
        val VISIBLE = Color(Sighting.VISIBLE_RGB)
        val HIDDEN = Color(Sighting.HIDDEN_RGB)
        val UNKNOWN = Color(Sighting.UNKNOWN_RGB)
        val SIGHT = Color(Sighting.LINE_RGB)
        val SOLID = BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        val DASHED = BasicStroke(2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND, 1f, floatArrayOf(5f, 3f), 0f)

        /** Round numbers from low to high. */
        fun ticks(low: Double, high: Double, count: Double): List<Double> {
            val rough = (high - low) / count
            val power = 10.0.pow(floor(log10(rough)))
            val step = listOf(1, 2, 5, 10).first { it * power >= rough * 0.999 } * power
            return (ceil(low / step - 1e-9).toInt()..floor(high / step + 1e-9).toInt()).map { it * step }
        }
    }
}
