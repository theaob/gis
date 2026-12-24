package aob.gis.prototype

import aob.gis.coordinates.AngleStyle
import aob.gis.epsg.CoordinateSystem
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Dimension
import java.awt.Font
import java.awt.GridLayout
import java.awt.Insets
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import javax.swing.BorderFactory
import javax.swing.BoxLayout
import javax.swing.DefaultListCellRenderer
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTextArea
import javax.swing.JTextField
import javax.swing.ListSelectionModel
import javax.swing.Timer
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

/** Positions as MGRS, UTM and in other coordinate systems, as on the web page. */
internal class CoordinatesPanel(private val coordinates: Coordinates, private val focusMap: () -> Unit) : JPanel(BorderLayout(0, 8)) {
    private val position = field("Position to go to, such as 35T PF 68207 40683 or 41.0123, 29.0").apply { addActionListener { go() } }
    private val answer = note()
    private val subject = heading("", 13f)
    private val rows = List(ROWS) { Row() }
    private val angles = button("Seconds") { nextAngles() }.apply { toolTipText = "How angles are written" }
    private val clear = button("Remove mark") {
        coordinates.clearMark()
        answer.text = ""
        showSystems()
    }
    private val search = field("Number or name of a coordinate system, such as 23035 or ED50 zone 35")
    private val about = note()
    private val systems = DefaultListModel<CoordinateSystem>()
    private val list = JList(systems).apply {
        background = FIELD
        foreground = TEXT
        selectionBackground = LINE
        selectionForeground = TEXT
        selectionMode = ListSelectionModel.SINGLE_SELECTION
        cellRenderer = object : DefaultListCellRenderer() {
            override fun getListCellRendererComponent(list: JList<*>, value: Any?, index: Int, isSelected: Boolean, hasFocus: Boolean): Component =
                super.getListCellRendererComponent(list, value, index, isSelected, hasFocus).also {
                    val system = value as CoordinateSystem
                    text = "${system.code}  ${system.name}"
                    border = BorderFactory.createEmptyBorder(4, 6, 4, 6)
                }
        }
        addListSelectionListener { if (!it.valueIsAdjusting) selectedValue?.let { system -> choose(system.code) } }
    }
    private val datum = note()
    private val show = button("Show the map in it") {
        coordinates.showOnMap()
        focusMap()
    }
    private val notice = note()

    init {
        isVisible = false
        background = PANEL
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, 0, 0, 1, LINE), BorderFactory.createEmptyBorder(12, 14, 12, 14),
        )
        preferredSize = Dimension(380, 0)
        val positionLine = JPanel(BorderLayout(8, 0)).apply {
            background = PANEL
            add(position)
            add(button("Go") { go() }, BorderLayout.EAST)
        }
        add(
            stack(
                heading("Coordinates", 15f), positionLine, answer, subject, *rows.toTypedArray(), pair(angles, clear),
                heading("Coordinate system", 13f), search, about,
            ),
            BorderLayout.NORTH,
        )
        add(JScrollPane(list).apply {
            border = BorderFactory.createLineBorder(LINE)
            horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_NEVER
        })
        add(stack(datum, show, notice), BorderLayout.SOUTH)
        search.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(event: DocumentEvent) = showSystems()
            override fun removeUpdate(event: DocumentEvent) = showSystems()
            override fun changedUpdate(event: DocumentEvent) = showSystems()
        })
        showChosen()
        Timer(50) { if (isVisible) refresh() }.start()
    }

    /** The register is read when the panel opens for the first time. */
    override fun setVisible(isShown: Boolean) {
        super.setVisible(isShown)
        if (!isShown) return
        if (search.text.isBlank()) showSystems()
        if (notice.text.isEmpty()) {
            val text = coordinates.register?.notice.orEmpty()
            val version = Regex("version (\\S+)").find(text)?.groupValues?.get(1).orEmpty()
            notice.text = "EPSG Dataset $version, owned by the International Association of Oil & Gas Producers (IOGP), in extracts. " +
                "Terms of use: epsg.org/terms-of-use.html"
            notice.toolTipText = "<html>${text.replace("&", "&amp;").replace("<", "&lt;").replace("\n", "<br>")}</html>"
        }
    }

    private fun go() {
        val isFound = coordinates.goTo(position.text)
        answer.text = if (isFound) "Read as: ${coordinates.found}" else coordinates.problem
        answer.foreground = if (isFound) MUTED else PROBLEM
        revalidate()
        if (!isFound) return
        showSystems()
        focusMap()
    }

    private fun nextAngles() {
        coordinates.angles = AngleStyle.entries[(coordinates.angles.ordinal + 1) % AngleStyle.entries.size]
        angles.text = coordinates.angles.name.lowercase().replaceFirstChar(Char::uppercase)
    }

    private fun showSystems() {
        val found = coordinates.search(search.text)
        systems.clear()
        systems.addAll(found)
        about.text = when {
            search.text.isBlank() -> if (found.isEmpty()) "There is no local system for this place." else "For the ${if (coordinates.hasMark) "marked place" else "middle of the map"}:"
            found.isEmpty() -> "Nothing found. Some projections and deprecated systems are not included."
            else -> "${found.size} found"
        }
    }

    private fun choose(code: Int) {
        coordinates.choose(code)
        showChosen()
    }

    private fun showChosen() {
        val system = coordinates.converter?.system
        show.isVisible = system != null
        datum.isVisible = system != null
        if (system != null) datum.text = "EPSG:${system.code} ${system.name}. ${coordinates.datumText}"
        datum.foreground = if (coordinates.isShiftKnown) MUTED else PROBLEM
        revalidate()
    }

    private fun refresh() {
        subject.text = coordinates.subject
        clear.isEnabled = coordinates.hasMark
        val positions = coordinates.rows()
        rows.forEachIndexed { index, row -> row.show(positions.getOrNull(index)) }
    }

    /** One notation, with a button that copies the position. */
    private class Row : JPanel(BorderLayout(8, 0)) {
        private val name = JLabel().apply {
            foreground = MUTED
            font = font.deriveFont(Font.PLAIN)
            preferredSize = Dimension(80, 24)
        }
        private val value = JLabel().apply {
            foreground = TEXT
            font = font.deriveFont(Font.PLAIN)
            minimumSize = Dimension(0, 0)
        }
        private val copy = button("Copy") {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(value.text), null)
        }

        init {
            background = PANEL
            add(name, BorderLayout.WEST)
            add(value)
            add(copy, BorderLayout.EAST)
        }

        fun show(position: Pair<String, String>?) {
            name.text = position?.first ?: " "
            value.text = position?.second?.ifEmpty { "None here" }.orEmpty()
            value.toolTipText = value.text.ifEmpty { null }
            copy.isVisible = position != null
            copy.isEnabled = !position?.second.isNullOrEmpty()
        }
    }

    private companion object {
        const val ROWS = 4
        val PANEL = Color(0x122835)
        val FIELD = Color(0x0B1A24)
        val LINE = Color(0x37596B)
        val TEXT = Color(0xE4EFF4)
        val MUTED = Color(0xB4CBD6)
        val PROBLEM = Color(0xFFB59E)

        fun heading(text: String, size: Float) = JLabel(text).apply {
            foreground = TEXT
            font = font.deriveFont(Font.BOLD, size)
        }

        /** A text of several lines. */
        fun note() = JTextArea().apply {
            background = PANEL
            foreground = MUTED
            font = JLabel().font.deriveFont(Font.PLAIN)
            isEditable = false
            isFocusable = false
            lineWrap = true
            wrapStyleWord = true
        }

        fun field(help: String) = JTextField().apply {
            toolTipText = help
            getAccessibleContext().accessibleName = help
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

        fun pair(left: JComponent, right: JComponent) = JPanel(GridLayout(1, 2, 8, 0)).apply {
            background = PANEL
            add(left)
            add(right)
        }

        /** One below the other, each as wide as the panel. */
        fun stack(vararg parts: JComponent) = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            background = PANEL
            for (part in parts) {
                add(JPanel(BorderLayout()).apply {
                    background = PANEL
                    border = BorderFactory.createEmptyBorder(0, 0, 6, 0)
                    alignmentX = Component.LEFT_ALIGNMENT
                    add(part)
                })
            }
        }
    }
}
