package aob.gis.prototype

import aob.gis.symbols.Amplifier
import aob.gis.symbols.GraphicType
import aob.gis.symbols.Size
import aob.gis.symbols.SymbolStandard
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.GridLayout
import java.awt.Insets
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.DefaultListCellRenderer
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JFileChooser
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTextArea
import javax.swing.JTextField
import javax.swing.ListSelectionModel
import javax.swing.Timer
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

/** Chooses a line or an area of MIL-STD-2525D or APP-6D to draw, and changes the selected one, as on the web page. */
internal class TacticalPanel(private val demo: Demo, private val focusMap: () -> Unit) : JPanel(BorderLayout(0, 10)) {
    private val tactical = demo.tactical
    private val model = DefaultListModel<Any>()

    /** Graphics, and the name of each group above them. */
    private val list = JList(model).apply {
        background = FIELD
        foreground = TEXT
        selectionMode = ListSelectionModel.SINGLE_SELECTION
        // The keys belong to the map.
        isFocusable = false
        cellRenderer = Renderer()
        addMouseListener(object : MouseAdapter() {
            override fun mousePressed(event: MouseEvent) {
                val index = locationToIndex(event.point)
                if (index >= 0 && getCellBounds(index, index).contains(event.point)) choose(this@TacticalPanel.model[index])
            }
        })
        getAccessibleContext().accessibleName = "Lines and areas"
    }
    private val search = field("Search lines and areas", "Search") { showTypes() }.apply {
        addActionListener { model.elements().asSequence().firstOrNull { it is GraphicType }?.let(::choose) }
    }
    private val hint = JTextArea(4, 1).apply {
        isEditable = false
        isFocusable = false
        lineWrap = true
        wrapStyleWord = true
        background = PANEL
        foreground = MUTED
        font = JLabel().font.deriveFont(Font.PLAIN)
    }
    private val standard = choices(SymbolStandard.entries, { it.title }) { demo.standard = it }.apply {
        toolTipText = "Standard of new graphics and of the symbols on the map"
        getAccessibleContext().accessibleName = "Standard"
    }
    private val side = choices(Tactical.Side.entries, { it.title }) { tactical.changeSide(it) }
    private val size = choices(Tactical.SIZES, ::nameOf) { tactical.changeSize(it) }
    private val planned = JCheckBox().apply {
        background = PANEL
        isFocusable = false
        addActionListener {
            tactical.changePlanned(isSelected)
            focusMap()
        }
    }
    private val settings = JPanel(GridBagLayout()).apply { background = PANEL }
    private val texts = LinkedHashMap<Amplifier, JTextField>()
    private val undo = button("Undo", "Undo (Z)") { tactical.key(ToolKey.UNDO) }
    private val redo = button("Redo", "Redo (Y)") { tactical.key(ToolKey.REDO) }
    private val remove = button("Delete", "Delete the selected graphic (Delete)") { tactical.key(ToolKey.REMOVE) }
    private val save = button("Save", "Save as GeoJSON") { save() }

    private var shownVersion = -1
    private var shownFields: List<Any?>? = null
    private var shownStandard: SymbolStandard? = null

    // Not called isShowing: inside a component that would mean its own property of that name.
    private var isRefreshing = false

    init {
        isVisible = false
        background = PANEL
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, 0, 0, 1, LINE), BorderFactory.createEmptyBorder(12, 14, 12, 14),
        )
        preferredSize = Dimension(320, 0)
        add(JPanel(BorderLayout(0, 10)).apply {
            background = PANEL
            add(JLabel("Tactical graphics").apply {
                foreground = TEXT
                font = font.deriveFont(Font.BOLD, 15f)
            }, BorderLayout.NORTH)
            add(standard)
            add(search, BorderLayout.SOUTH)
        }, BorderLayout.NORTH)
        add(JScrollPane(list).apply {
            border = BorderFactory.createLineBorder(LINE)
            horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_NEVER
            minimumSize = Dimension(0, 80)
        })
        add(JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            background = PANEL
            val rows = listOf(
                hint, settings, row(undo, redo, remove),
                row(save, button("Open", "Open a GeoJSON file") { open() }, button("Examples", "Add examples") { tactical.addExamples() }),
            )
            for (row in rows) {
                row.alignmentX = LEFT_ALIGNMENT
                add(row)
                if (row !== rows.last()) add(Box.createVerticalStrut(10))
            }
        }, BorderLayout.SOUTH)
        Timer(100) { refresh() }.start()
    }

    private fun refresh() {
        if (isVisible != tactical.isActive) {
            isVisible = tactical.isActive
            revalidate()
        }
        if (!isVisible || shownVersion == tactical.version) return
        shownVersion = tactical.version
        if (shownStandard != tactical.standard || (model.isEmpty && search.text.isEmpty())) showTypes()
        isRefreshing = true
        val graphic = tactical.current
        if (graphic == null) list.clearSelection() else {
            list.setSelectedValue(graphic.type, false)
        }
        hint.text = listOfNotNull(graphic?.type?.fullName, tactical.hint).joinToString(". ")
        standard.selectedItem = tactical.standard
        side.selectedItem = tactical.currentSide
        size.selectedItem = tactical.currentSize
        planned.isSelected = tactical.currentIsPlanned
        val fields = tactical.fields
        val wanted = listOf(tactical.editor.selected, graphic?.type, fields)
        if (wanted != shownFields) {
            shownFields = wanted
            showSettings(fields, graphic?.type?.hasSize == true)
        }
        for ((amplifier, field) in texts) {
            val text = graphic?.amplifiers?.get(amplifier).orEmpty()
            if (!field.isFocusOwner && field.text != text) field.text = text
        }
        undo.isEnabled = tactical.editor.canUndo
        redo.isEnabled = tactical.editor.canRedo
        remove.isEnabled = tactical.editor.selected >= 0
        save.isEnabled = tactical.layer.size > 0
        isRefreshing = false
    }

    /** The texts depend on the graphic, so their fields change with it. */
    private fun showSettings(fields: List<Pair<Amplifier, String>>, hasSize: Boolean) {
        settings.removeAll()
        texts.clear()
        val rows = ArrayList<Pair<String, JComponent>>()
        rows += "Side" to side
        rows += "Planned" to planned
        if (hasSize) rows += "Unit size" to size
        for ((amplifier, name) in fields) {
            val field = field(name) { tactical.changeText(amplifier, texts.getValue(amplifier).text) }
            field.addActionListener { focusMap() }
            texts[amplifier] = field
            rows += name to field
        }
        val place = GridBagConstraints().apply {
            anchor = GridBagConstraints.WEST
            fill = GridBagConstraints.HORIZONTAL
        }
        rows.forEachIndexed { row, (name, part) ->
            place.gridy = row
            place.gridx = 0
            place.weightx = 0.0
            place.insets = Insets(0, 0, 5, 12)
            settings.add(JLabel(name).apply { foreground = TEXT }, place)
            place.gridx = 1
            place.weightx = 1.0
            place.insets = Insets(0, 0, 5, 0)
            settings.add(part, place)
        }
        revalidate()
        repaint()
    }

    private fun showTypes() {
        val words = search.text.lowercase().split(' ').filter { it.isNotEmpty() }
        model.clear()
        shownStandard = tactical.standard
        var group = ""
        for (type in tactical.types) {
            val name = Tactical.groupOf(type)
            val text = "$name ${type.fullName} ${type.entity}".lowercase()
            if (!words.all { it in text }) continue
            if (name != group) model.addElement(name)
            group = name
            model.addElement(type)
        }
    }

    private fun choose(row: Any) {
        if (row !is GraphicType) return
        tactical.choose(row)
        refresh()
        focusMap()
    }

    private fun save() {
        val chooser = JFileChooser().apply { selectedFile = java.io.File("tactical-graphics.geojson") }
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return
        val file = chooser.selectedFile
        if (file.exists()) {
            val answer = JOptionPane.showConfirmDialog(this, "Replace ${file.name}?", "Save", JOptionPane.OK_CANCEL_OPTION)
            if (answer != JOptionPane.OK_OPTION) return
        }
        tryFile { file.writeText(tactical.save()) }
    }

    private fun open() {
        val chooser = JFileChooser()
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return
        tryFile {
            val problem = tactical.open(chooser.selectedFile.readText())
            if (problem.isNotEmpty()) JOptionPane.showMessageDialog(this, problem)
        }
    }

    private fun tryFile(action: () -> Unit) {
        try {
            action()
        } catch (problem: java.io.IOException) {
            JOptionPane.showMessageDialog(this, problem.message)
        }
    }

    /** @param inside stands in the empty field. */
    private fun field(name: String, inside: String = "", onChange: () -> Unit) = object : JTextField() {
        override fun paintComponent(graphics: Graphics) {
            super.paintComponent(graphics)
            if (text.isNotEmpty()) return
            graphics.color = MUTED
            graphics.drawString(inside, insets.left, getBaseline(width, height))
        }
    }.apply {
        background = FIELD
        foreground = TEXT
        caretColor = TEXT
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createLineBorder(LINE), BorderFactory.createEmptyBorder(5, 7, 5, 7),
        )
        toolTipText = name
        getAccessibleContext().accessibleName = name
        document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(event: DocumentEvent) = changed()
            override fun removeUpdate(event: DocumentEvent) = changed()
            override fun changedUpdate(event: DocumentEvent) = changed()
            private fun changed() {
                if (!isRefreshing) onChange()
            }
        })
    }

    private fun <T : Any> choices(values: List<T>, name: (T) -> String, choose: (T) -> Unit) = JComboBox<Any>(values.toTypedArray<Any>()).apply {
        isFocusable = false
        renderer = object : DefaultListCellRenderer() {
            @Suppress("UNCHECKED_CAST")
            override fun getListCellRendererComponent(list: JList<*>?, value: Any?, index: Int, isSelected: Boolean, hasFocus: Boolean): Component =
                super.getListCellRendererComponent(list, (value as? T)?.let(name), index, isSelected, hasFocus)
        }
        addActionListener {
            if (isRefreshing) return@addActionListener
            @Suppress("UNCHECKED_CAST")
            choose(selectedItem as T)
            focusMap()
        }
    }

    private fun button(text: String, tip: String, action: () -> Unit) = JButton(text).apply {
        toolTipText = tip
        isFocusable = false
        margin = Insets(4, 4, 4, 4)
        addActionListener {
            action()
            focusMap()
        }
    }

    private fun row(vararg parts: JComponent) = JPanel(GridLayout(1, 0, 8, 0)).apply {
        background = PANEL
        parts.forEach(::add)
    }

    private inner class Renderer : DefaultListCellRenderer() {
        override fun getListCellRendererComponent(list: JList<*>?, value: Any?, index: Int, isSelected: Boolean, hasFocus: Boolean): Component {
            val isGroup = value !is GraphicType
            super.getListCellRendererComponent(list, if (value is GraphicType) Tactical.titleOf(value) else value, index, isSelected && !isGroup, false)
            background = if (isGroup) PANEL else if (isSelected) ON else FIELD
            foreground = if (isGroup) MUTED else if (isSelected) FIELD else TEXT
            font = font.deriveFont(if (isGroup) Font.BOLD else Font.PLAIN)
            border = BorderFactory.createEmptyBorder(4, 8, 4, 8)
            toolTipText = text
            return this
        }
    }

    private companion object {
        val PANEL = Color(0x122835)
        val FIELD = Color(0x0B1A24)
        val LINE = Color(0x37596B)
        val TEXT = Color(0xE4EFF4)
        val MUTED = Color(0xB4CBD6)
        val ON = Color(0xCFE9F5)

        /** `ARMY_GROUP` becomes `Army group`. */
        fun nameOf(size: Size) = size.name.lowercase().replace('_', ' ').replaceFirstChar(Char::uppercase)
    }
}
