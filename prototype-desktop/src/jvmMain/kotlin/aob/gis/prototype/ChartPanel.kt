package aob.gis.prototype

import aob.gis.prototype.FeaturePanel.Companion.FIELD
import aob.gis.prototype.FeaturePanel.Companion.LINE
import aob.gis.prototype.FeaturePanel.Companion.MUTED
import aob.gis.prototype.FeaturePanel.Companion.PANEL
import aob.gis.prototype.FeaturePanel.Companion.PROBLEM
import aob.gis.prototype.FeaturePanel.Companion.TEXT
import aob.gis.prototype.FeaturePanel.Companion.button
import aob.gis.prototype.FeaturePanel.Companion.field
import aob.gis.prototype.FeaturePanel.Companion.label
import aob.gis.prototype.FeaturePanel.Companion.stack
import aob.gis.raster.FileSource
import aob.gis.raster.MemorySource
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import javax.swing.BorderFactory
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JFileChooser
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTextArea
import javax.swing.Timer

/** Nautical charts, as on the web page: opening them, how they look, and what is at a clicked place. */
internal class ChartPanel(private val charts: Charts, private val focusMap: () -> Unit) : JPanel(BorderLayout(0, 10)) {
    /** What shows the current value of each setting again. */
    private val updates = ArrayList<() -> Unit>()
    private var shown = -1
    private var shownObjects: List<Charts.PickedObject>? = null

    private val state = textArea(MUTED)
    private val problem = textArea(PROBLEM)
    private val remove = button("Remove all") { charts.clear() }
    private val objects = textArea(TEXT).apply {
        background = FIELD
        isFocusable = true
        border = BorderFactory.createEmptyBorder(8, 8, 8, 8)
    }
    private val details = JPanel(BorderLayout(0, 6)).apply {
        background = PANEL
        isVisible = false
        add(label("On the chart here", TEXT).apply { font = font.deriveFont(Font.BOLD, 14f) }, BorderLayout.NORTH)
        add(JScrollPane(objects).apply { border = BorderFactory.createLineBorder(LINE) })
        add(button("Close") { charts.clearPicked() }, BorderLayout.SOUTH)
    }

    init {
        isVisible = false
        background = PANEL
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, 0, 0, 1, LINE), BorderFactory.createEmptyBorder(12, 14, 12, 14),
        )
        preferredSize = Dimension(340, 0)
        val buttons = JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
            background = PANEL
            add(button("Open charts") { choose() })
            add(button("Show example") { charts.open(listOf("example.zip" to MemorySource(loadResource("/charts/example.zip")))) })
            add(remove)
        }
        val heading = label("Nautical charts", TEXT).apply { font = font.deriveFont(Font.BOLD, 15f) }
        add(
            stack(
                heading, buttons, state, problem,
                choice("Colours", Charts.PALETTES, { charts.palette }) { charts.palette = it },
                choice("Detail", Charts.DETAILS, { charts.detail }) { charts.detail = it },
                safetyDepth(),
                toggle("Soundings", { charts.showsSoundings }) { charts.showsSoundings = it },
                toggle("Names and lights", { charts.showsTexts }) { charts.showsTexts = it },
                toggle("Depths in feet", { charts.inFeet }) { charts.inFeet = it },
                textArea(MUTED).apply { text = Charts.NOTICE },
            ),
            BorderLayout.NORTH,
        )
        add(details)
        Timer(100) { if (isVisible && shown != charts.version) refresh() }.start()
    }

    private fun refresh() {
        shown = charts.version
        state.text = charts.describe().ifEmpty { "Open S-57 or S-101 charts (.000 files and their updates), S-102 depth grids (.h5), folders with them, or ZIP files." }
        problem.text = charts.problem
        problem.parent.isVisible = charts.problem.isNotEmpty()
        remove.isVisible = charts.count > 0
        updates.forEach { it() }
        if (charts.picked !== shownObjects) {
            shownObjects = charts.picked
            details.isVisible = charts.picked.isNotEmpty()
            objects.text = charts.picked.joinToString("\n\n") { picked ->
                (listOf(picked.title) + picked.properties.map { (name, value) -> "    $name: $value" }).joinToString("\n")
            }
            objects.caretPosition = 0
        }
        revalidate()
        repaint()
    }

    private fun choose() {
        val chooser = JFileChooser().apply {
            dialogTitle = "Open nautical charts: .000 and .h5 files, ZIP files or folders"
            fileSelectionMode = JFileChooser.FILES_AND_DIRECTORIES
            isMultiSelectionEnabled = true
        }
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return
        val files = chooser.selectedFiles.flatMap { it.walk() }.filter { it.isFile && (Charts.isChart(it.name) || Charts.isZip(it.name)) }
        charts.open(files.map { it.name to FileSource(it) })
        focusMap()
    }

    private fun line(name: String, setting: JComponent) = JPanel(BorderLayout(8, 0)).apply {
        background = PANEL
        add(label(name, TEXT))
        setting.preferredSize = Dimension(140, 30)
        setting.getAccessibleContext().accessibleName = name
        add(setting, BorderLayout.EAST)
    }

    private fun choice(name: String, choices: List<String>, current: () -> Int, choose: (Int) -> Unit): JComponent {
        val box = JComboBox(choices.toTypedArray()).apply {
            background = FIELD
            foreground = TEXT
            isFocusable = false
            selectedIndex = current()
            addActionListener { if (selectedIndex != current()) choose(selectedIndex) }
        }
        updates += { box.selectedIndex = current() }
        return line(name, box)
    }

    private fun toggle(name: String, current: () -> Boolean, choose: (Boolean) -> Unit) = JCheckBox(name, current()).apply {
        background = PANEL
        foreground = TEXT
        isFocusable = false
        addActionListener { choose(isSelected) }
        updates += { isSelected = current() }
    }

    private fun safetyDepth(): JComponent {
        val field = field()
        fun show() {
            field.text = charts.safetyDepth.let { if (it % 1 == 0.0) it.toInt().toString() else it.toString() }
        }
        fun set() {
            field.text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it != charts.safetyDepth }?.let { charts.safetyDepth = it }
            show()
        }
        field.addActionListener {
            set()
            focusMap()
        }
        field.addFocusListener(object : FocusAdapter() {
            override fun focusLost(event: FocusEvent) = set()
        })
        show()
        updates += { if (!field.isFocusOwner) show() }
        return line("Safety depth, m", field)
    }

    private fun textArea(color: Color) = JTextArea().apply {
        background = PANEL
        foreground = color
        font = label("", color).font
        isEditable = false
        isFocusable = false
        lineWrap = true
        wrapStyleWord = true
    }
}
