package aob.gis.prototype

import aob.gis.map.MapLayer
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.Graphics
import java.awt.Insets
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.util.Locale
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JSlider
import javax.swing.SwingUtilities
import javax.swing.Timer
import kotlin.math.roundToInt

/** The layers of the map with their order, visibility, opacity and zoom range, as on the web page. */
internal class LayerPanel(private val list: LayerList, private val focusMap: () -> Unit) : JPanel(BorderLayout()) {
    private val rows = LinkedHashMap<MapLayer, Row>()
    private val column = JPanel().apply {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        background = PANEL
    }

    init {
        isVisible = false
        background = PANEL
        border = BorderFactory.createMatteBorder(0, 0, 0, 1, LINE)
        preferredSize = Dimension(420, 0)
        add(JPanel(BorderLayout()).apply {
            background = PANEL
            border = BorderFactory.createEmptyBorder(12, 14, 8, 14)
            add(label("Layers", TEXT).apply { font = font.deriveFont(Font.BOLD, 15f) })
            add(label("Opacity and zoom", MUTED), BorderLayout.EAST)
        }, BorderLayout.NORTH)
        add(JScrollPane(JPanel(BorderLayout()).apply {
            background = PANEL
            add(column, BorderLayout.NORTH)
        }).apply {
            border = null
            horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_NEVER
            verticalScrollBar.unitIncrement = ROW_HEIGHT / 2
        })
        // The toolbar, the keys and a zoom change the layers as well.
        Timer(200) { if (isVisible) refresh() }.start()
    }

    private fun refresh() {
        val layers = list.layers
        if (layers != rows.keys.toList()) {
            val before = HashMap(rows)
            rows.clear()
            column.removeAll()
            for (layer in layers) column.add(before[layer] ?: Row(layer)).also { rows[layer] = it as Row }
            column.revalidate()
            column.repaint()
        }
        rows.values.forEach(Row::refresh)
    }

    private inner class Row(private val layer: MapLayer) : JPanel(BorderLayout()) {
        private val visible = JCheckBox().apply {
            background = PANEL
            isFocusable = false
            preferredSize = Dimension(NAME_WIDTH, ROW_HEIGHT)
            addActionListener { change { layer.isVisible = isSelected } }
        }
        private val opacity = JSlider(0, 100).apply {
            background = PANEL
            isFocusable = false
            preferredSize = Dimension(84, ROW_HEIGHT)
        }
        private val percent = label("", TEXT).apply {
            preferredSize = Dimension(40, ROW_HEIGHT)
            horizontalAlignment = JLabel.RIGHT
        }
        private val zoom = JButton().apply {
            background = PANEL
            foreground = TEXT
            isFocusable = false
            margin = Insets(2, 2, 2, 2)
            preferredSize = Dimension(56, 26)
            maximumSize = preferredSize
            toolTipText = "Zoom levels at which the layer is shown"
            addActionListener {
                range.isVisible = !range.isVisible
                column.revalidate()
                focusMap()
            }
        }
        private val first = levels { list.setFirstZoom(layer, it) }
        private val last = levels { list.setLastZoom(layer, it) }
        private val now = label("", MUTED)
        private val note = label("", MUTED).apply { border = BorderFactory.createEmptyBorder(0, 24, 6, 0) }
        private val remove = JButton("Remove layer").apply {
            background = PANEL
            foreground = TEXT
            isFocusable = false
            margin = Insets(2, 6, 2, 6)
            addActionListener { change { list.added[layer]?.remove?.invoke() } }
        }
        private val range = JPanel(FlowLayout(FlowLayout.LEFT, 8, 6)).apply {
            background = PANEL
            isVisible = false
            border = BorderFactory.createEmptyBorder(0, 24, 4, 0)
            for (part in listOf(label("From zoom", TEXT), first, label("to", TEXT), last, now, remove)) add(part)
        }
        private var isRefreshing = false

        init {
            background = PANEL
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, LINE), BorderFactory.createEmptyBorder(2, 8, 2, 14),
            )
            add(JPanel().apply {
                layout = BoxLayout(this, BoxLayout.X_AXIS)
                background = PANEL
                for (part in listOf(Handle(layer), visible, Box.createHorizontalGlue(), opacity, percent, Box.createHorizontalStrut(6), zoom)) add(part)
            })
            add(JPanel(BorderLayout()).apply {
                background = PANEL
                add(note, BorderLayout.NORTH)
                add(range)
            }, BorderLayout.SOUTH)
            opacity.addChangeListener { if (!isRefreshing) change { layer.opacity = opacity.value / 100f } }
        }

        private fun levels(choose: (Int?) -> Unit) = JComboBox(arrayOf<Any>("any", *LayerList.LEVELS.toList().toTypedArray())).apply {
            isFocusable = false
            addActionListener { if (!isRefreshing) change { choose(selectedItem as? Int) } }
        }

        private fun change(action: () -> Unit) {
            action()
            this@LayerPanel.refresh()
            focusMap()
        }

        fun refresh() {
            isRefreshing = true
            visible.text = layer.name
            visible.toolTipText = layer.name
            visible.isSelected = layer.isVisible
            visible.foreground = if (list.isShown(layer)) TEXT else OFF
            percent.foreground = visible.foreground
            val share = (layer.opacity * 100).roundToInt()
            if (opacity.value != share) opacity.value = share
            opacity.getAccessibleContext().accessibleName = "Opacity of ${layer.name}"
            percent.text = "$share%"
            val from = list.firstZoom(layer)
            val to = list.lastZoom(layer)
            if (!first.isPopupVisible) first.selectedItem = from ?: "any"
            if (!last.isPopupVisible) last.selectedItem = to ?: "any"
            zoom.text = when {
                from == null && to == null -> "All"
                from == null -> "≤ $to"
                to == null -> "≥ $from"
                else -> "$from–$to"
            }
            now.text = "now ${"%.1f".format(Locale.ENGLISH, list.zoom)}"
            val added = list.added[layer]
            remove.isVisible = added != null
            val text = added?.note?.invoke().orEmpty()
            if (note.text != text) note.text = text
            note.toolTipText = text.ifEmpty { null }
            note.isVisible = text.isNotEmpty()
            isRefreshing = false
        }
    }

    /** Six dots to drag a row by. It changes places with its neighbours on the way. */
    private inner class Handle(private val layer: MapLayer) : JComponent() {
        init {
            preferredSize = Dimension(20, ROW_HEIGHT)
            minimumSize = preferredSize
            maximumSize = preferredSize
            cursor = Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR)
            toolTipText = "Drag to change the order"
            val mouse = object : MouseAdapter() {
                override fun mouseDragged(event: MouseEvent) = drag(SwingUtilities.convertPoint(this@Handle, event.point, column).y)
                override fun mouseReleased(event: MouseEvent) = focusMap()
            }
            addMouseListener(mouse)
            addMouseMotionListener(mouse)
        }

        private fun drag(y: Int) {
            val shown = rows.values.toList()
            val from = rows.keys.indexOf(layer)
            if (from < 0) return
            var to = from
            while (to > 0 && y < shown[to - 1].let { it.y + it.height / 2 }) to--
            while (to < shown.lastIndex && y > shown[to + 1].let { it.y + it.height / 2 }) to++
            if (to == from) return
            list.move(layer, to)
            refresh()
            // The next drag needs the new places.
            column.validate()
        }

        override fun paintComponent(graphics: Graphics) {
            graphics.color = MUTED
            for (row in -1..1) for (side in 0..1) graphics.fillRect(6 + side * 5, height / 2 - 1 + row * 5, 3, 3)
        }
    }

    private companion object {
        const val ROW_HEIGHT = 32
        const val NAME_WIDTH = 195
        val PANEL = Color(0x122835)
        val LINE = Color(0x37596B)
        val TEXT = Color(0xE4EFF4)
        val MUTED = Color(0xB4CBD6)

        /** For a layer that is hidden or outside of its zoom range. */
        val OFF = Color(0x8BA7B5)

        fun label(text: String, color: Color) = JLabel(text).apply {
            foreground = color
            font = font.deriveFont(Font.PLAIN)
        }
    }
}
