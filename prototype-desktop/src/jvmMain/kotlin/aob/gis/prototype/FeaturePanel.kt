package aob.gis.prototype

import aob.gis.wfs.WfsType
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Dimension
import java.awt.Font
import java.awt.Insets
import java.awt.Rectangle
import javax.swing.BorderFactory
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTable
import javax.swing.JTextArea
import javax.swing.JTextField
import javax.swing.Scrollable
import javax.swing.Timer
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.table.DefaultTableModel

/** Data from a server (WFS), as on the web page: what it offers, and the properties of a clicked feature. */
internal class FeaturePanel(private val services: FeatureServices, private val focusMap: () -> Unit) : JPanel(BorderLayout()) {
    private val address = field().apply { toolTipText = "Address of a WFS server, such as https://example.com/geoserver/wfs" }
    private val connect = button("Connect") { services.connect(address.text) }
    private val state = JTextArea().apply {
        background = PANEL
        font = label("", MUTED).font
        isEditable = false
        isFocusable = false
        lineWrap = true
        wrapStyleWord = true
    }
    private val search = field().apply { toolTipText = "Search the data of this server" }
    private val searchLine = JPanel(BorderLayout(8, 0)).apply {
        background = PANEL
        add(label("Search", MUTED), BorderLayout.WEST)
        add(search)
    }
    private val column = JPanel().apply {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        background = PANEL
    }
    private val rows = LinkedHashMap<WfsType, Row>()
    private var shown = -1

    private val title = label("", TEXT).apply { font = font.deriveFont(Font.BOLD, 15f) }
    private val layerName = label("", MUTED)
    private val properties = object : DefaultTableModel(arrayOf("Property", "Value"), 0) {
        override fun isCellEditable(row: Int, column: Int) = false
    }
    private val details = JPanel(BorderLayout(0, 6)).apply {
        background = PANEL
        isVisible = false
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(1, 0, 0, 0, LINE), BorderFactory.createEmptyBorder(10, 0, 0, 0),
        )
        preferredSize = Dimension(0, 300)
        add(stack(title, layerName), BorderLayout.NORTH)
        val table = JTable(properties).apply {
            background = FIELD
            foreground = TEXT
            gridColor = LINE
            rowHeight = 22
            tableHeader = null
        }
        add(JScrollPane(table).apply {
            viewport.background = FIELD
            border = BorderFactory.createLineBorder(LINE)
        })
        add(button("Close") { services.clearPicked() }, BorderLayout.SOUTH)
    }

    init {
        isVisible = false
        background = PANEL
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, 0, 0, 1, LINE), BorderFactory.createEmptyBorder(12, 14, 12, 14),
        )
        preferredSize = Dimension(360, 0)
        val heading = label("Data from a server", TEXT).apply { font = font.deriveFont(Font.BOLD, 15f) }
        val addressLine = JPanel(BorderLayout(8, 0)).apply {
            background = PANEL
            add(address)
            add(connect, BorderLayout.EAST)
        }
        add(stack(heading, addressLine, state, searchLine), BorderLayout.NORTH)
        add(JScrollPane(Rows(column)).apply {
            border = null
            viewport.background = PANEL
            horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_NEVER
        })
        add(details, BorderLayout.SOUTH)
        address.addActionListener { services.connect(address.text) }
        search.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(event: DocumentEvent) = filter()
            override fun removeUpdate(event: DocumentEvent) = filter()
            override fun changedUpdate(event: DocumentEvent) = filter()
        })
        Timer(100) { if (isVisible && shown != services.version) refresh() }.start()
    }

    private fun refresh() {
        shown = services.version
        val service = services.service
        connect.isEnabled = !services.isConnecting
        val text = when {
            services.isConnecting -> "Connecting"
            services.problem.isNotEmpty() -> services.problem
            service != null -> "${service.title.ifBlank { "Connected" }}, WFS ${service.version}"
            else -> "Enter the address of a WFS server to see what it offers."
        }
        state.text = text
        state.foreground = if (services.problem.isNotEmpty()) PROBLEM else MUTED

        val types = service?.types.orEmpty()
        if (types != rows.keys.toList()) {
            rows.clear()
            column.removeAll()
            for (type in types) rows[type] = Row(type).also(column::add)
            search.text = ""
            column.revalidate()
            column.repaint()
        }
        searchLine.isVisible = types.size >= SEARCH_FROM
        rows.values.forEach(Row::refresh)

        val picked = services.picked
        details.isVisible = picked != null
        if (picked != null) {
            title.text = plain(picked.title)
            layerName.text = plain(picked.layer.shapes.name)
            properties.rowCount = 0
            for ((name, value) in picked.properties) properties.addRow(arrayOf(plain(name), plain(value)))
        }
        revalidate()
    }

    private fun filter() {
        val wanted = search.text.trim()
        for ((type, row) in rows) {
            row.isVisible = listOf(type.title, type.name, type.description).any { it.contains(wanted, ignoreCase = true) }
        }
        column.revalidate()
    }

    /** As wide as the panel, so that long texts are cut and the buttons stay in sight. */
    private class Rows(column: JComponent) : JPanel(BorderLayout()), Scrollable {
        init {
            background = PANEL
            add(column, BorderLayout.NORTH)
        }

        override fun getPreferredScrollableViewportSize(): Dimension = preferredSize
        override fun getScrollableUnitIncrement(visible: Rectangle, orientation: Int, direction: Int) = 22
        override fun getScrollableBlockIncrement(visible: Rectangle, orientation: Int, direction: Int) = visible.height
        override fun getScrollableTracksViewportWidth() = true
        override fun getScrollableTracksViewportHeight() = false
    }

    private inner class Row(private val type: WfsType) : JPanel(BorderLayout(8, 0)) {
        private val toggle = button("Add") {
            val layer = services.layer(type)
            if (layer == null) services.add(type) else services.remove(layer)
            focusMap()
        }.apply { preferredSize = Dimension(84, 28) }

        init {
            background = PANEL
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(1, 0, 0, 0, LINE), BorderFactory.createEmptyBorder(6, 0, 6, 4),
            )
            val about = if (type.isReadable) type.description.ifBlank { type.name } else "Only in formats that can't be read yet"
            add(stack(label(plain(type.title), TEXT), label(plain(about), MUTED), gap = 0).apply { minimumSize = Dimension(0, 0) })
            add(JPanel(BorderLayout()).apply {
                background = PANEL
                add(toggle, BorderLayout.NORTH)
            }, BorderLayout.EAST)
            toolTipText = plain(type.description.ifBlank { type.name })
            refresh()
        }

        fun refresh() {
            toggle.text = if (services.layer(type) == null) "Add" else "Remove"
            toggle.isEnabled = type.isReadable
        }
    }

    /** The look of a panel, for others beside the map as well. */
    companion object {
        const val SEARCH_FROM = 8
        val PANEL = Color(0x122835)
        val FIELD = Color(0x0B1A24)
        val LINE = Color(0x37596B)
        val TEXT = Color(0xE4EFF4)
        val MUTED = Color(0xB4CBD6)
        val PROBLEM = Color(0xFFB59E)

        /** Swing reads a text that starts like this as HTML, which could load pictures from anywhere. */
        fun plain(text: String): String = if (text.trimStart().startsWith("<html", ignoreCase = true)) " " + text.replace('<', '‹') else text

        fun label(text: String, color: Color) = JLabel(text).apply {
            foreground = color
            font = font.deriveFont(Font.PLAIN)
            minimumSize = Dimension(0, 0)
        }

        fun field() = JTextField().apply {
            background = FIELD
            foreground = TEXT
            caretColor = TEXT
            border = BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(LINE), BorderFactory.createEmptyBorder(6, 8, 6, 8))
        }

        fun button(text: String, action: () -> Unit) = JButton(text).apply {
            background = PANEL
            foreground = TEXT
            isFocusable = false
            margin = Insets(2, 8, 2, 8)
            addActionListener { action() }
        }

        /** One below the other, each as wide as the panel. */
        fun stack(vararg parts: JComponent, gap: Int = 8) = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            background = PANEL
            for (part in parts) {
                part.alignmentX = Component.LEFT_ALIGNMENT
                add(JPanel(BorderLayout()).apply {
                    background = PANEL
                    border = BorderFactory.createEmptyBorder(0, 0, gap, 0)
                    alignmentX = Component.LEFT_ALIGNMENT
                    add(part)
                })
            }
        }
    }
}
