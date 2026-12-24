package aob.gis.prototype

import aob.gis.table.ChoiceColumn
import aob.gis.table.Column
import aob.gis.table.NumberColumn
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Dimension
import java.awt.Insets
import java.awt.event.InputEvent
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.util.prefs.Preferences
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.JScrollPane
import javax.swing.JTable
import javax.swing.JTextField
import javax.swing.SwingConstants
import javax.swing.SwingUtilities
import javax.swing.Timer
import javax.swing.event.ChangeEvent
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.event.ListSelectionEvent
import javax.swing.event.TableColumnModelEvent
import javax.swing.event.TableColumnModelListener
import javax.swing.table.AbstractTableModel
import javax.swing.table.DefaultTableCellRenderer
import javax.swing.table.TableColumn
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

/**
 * The item list as a Swing panel. [ItemList] decides what is in it, as on the web page. Click a row
 * to highlight its item on the map, and double-click it to centre the map there.
 */
internal class ItemListPanel(private val demo: Demo, private val nowMillis: () -> Int) : JPanel(BorderLayout()) {
    private val list = demo.list
    private val table = list.table
    private val settings: Preferences = Preferences.userNodeForPackage(ItemListPanel::class.java)

    private val model = object : AbstractTableModel() {
        override fun getRowCount() = table.rowCount
        override fun getColumnCount() = table.columns.size
        override fun getColumnName(column: Int) = table.columns[column].title
        override fun getValueAt(row: Int, column: Int): Any = table.columns[column].text(table.item(row))
    }
    private val filters = FilterDrawer()
    private val drawer = JScrollPane(filters).apply {
        preferredSize = Dimension(190, 0)
        border = BorderFactory.createMatteBorder(0, 1, 0, 0, LINE)
        isVisible = false
    }
    private val filterButton = button("Filters") {
        drawer.isVisible = !drawer.isVisible
        revalidate()
    }
    private val grid = object : JTable(model) {
        /** Scrolls sideways if there is no room for all columns, for example next to the open drawer. */
        override fun getScrollableTracksViewportWidth() = preferredSize.width < parent.width
    }
    private val status = JLabel()
    private val search = field("Search", "Search names, sides and types") { text ->
        table.search = text.trim()
        true
    }.apply {
        toolTipText = "Search names, sides and types"
        minimumSize = Dimension(80, preferredSize.height)
        preferredSize = minimumSize
        maximumSize = Dimension(Int.MAX_VALUE, preferredSize.height)
    }
    private val centerButton = button("Centre", "Centre the map on the highlighted items") { center(list.centerPicked(nowMillis())) }
    private val allButton = button("Highlight all", "Highlight all items in the list") { list.selection.pickAll() }
    private val noneButton = button("Clear", "Clear highlights") { list.selection.clear() }
    private val unfilterButton = button("✕", "Clear search and filters") {
        search.text = ""
        filters.clear { true }
        table.clearFilters()
    }

    private var isStale = true
    private var isRefreshing = false
    private var isRebuilding = false
    private var lastRefresh = 0L
    private var lastPointer = 0L
    private var messageUntil = 0L

    init {
        settings.get(COLUMNS, null)?.let { table.layout = it }
        preferredSize = Dimension(580, 0)
        // Lets the user make the list as narrow as they like.
        minimumSize = Dimension(0, 0)
        background = PANEL
        // Always one line, in which the search field gives way first.
        val tools = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.X_AXIS)
            border = BorderFactory.createEmptyBorder(8, 8, 8, 8)
            background = PANEL
            add(search)
            val columnsButton = button("Columns") { showChooser(it) }
            for (button in listOf(
                filterButton, unfilterButton, columnsButton, centerButton, allButton, noneButton,
            )) {
                add(Box.createHorizontalStrut(4))
                add(button)
            }
        }
        status.foreground = MUTED
        status.border = BorderFactory.createEmptyBorder(6, 8, 6, 8)
        setUpGrid()
        add(tools, BorderLayout.NORTH)
        add(JScrollPane(grid).apply {
            border = null
            viewport.background = PANEL
        })
        add(drawer, BorderLayout.EAST)
        add(status, BorderLayout.SOUTH)
        applyLayout()
        Timer(250) { tick() }.start()
    }

    private fun setUpGrid() {
        grid.autoCreateColumnsFromModel = false
        grid.setRowSelectionAllowed(false)
        grid.rowHeight = 26
        grid.background = PANEL
        grid.foreground = TEXT
        grid.gridColor = LINE
        grid.setShowVerticalLines(false)
        grid.tableHeader.background = HEAD
        grid.tableHeader.foreground = TEXT
        grid.tableHeader.toolTipText = "Click to sort by this column, drag to move it"
        grid.setDefaultRenderer(Any::class.java, CellRenderer())
        val pointer = object : MouseAdapter() {
            override fun mouseMoved(event: MouseEvent) = holdRows()

            override fun mousePressed(event: MouseEvent) {
                holdRows()
                val row = grid.rowAtPoint(event.point)
                if (row < 0 || !SwingUtilities.isLeftMouseButton(event)) return
                if (event.clickCount == 2) {
                    center(list.center(table.item(row), nowMillis()))
                } else {
                    list.selection.click(table.item(row), event.isMenuShortcut, event.isShiftDown)
                }
                updateView()
            }
        }
        grid.addMouseListener(pointer)
        grid.addMouseMotionListener(pointer)
        grid.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(event: KeyEvent) = pressKey(event)
        })
        grid.tableHeader.addMouseListener(object : MouseAdapter() {
            private var pressedAt = 0

            override fun mousePressed(event: MouseEvent) {
                pressedAt = event.x
            }

            // Not mouseClicked, which leaves out clicks during which the pointer moved a little.
            override fun mouseReleased(event: MouseEvent) {
                val at = grid.columnAtPoint(event.point)
                if (at < 0 || !SwingUtilities.isLeftMouseButton(event) || abs(event.x - pressedAt) > 4) return
                table.toggleSort(table.visibleColumns[at])
                changed()
                grid.scrollRectToVisible(grid.getCellRect(0, 0, true))
            }
        })
        grid.columnModel.addColumnModelListener(object : TableColumnModelListener {
            override fun columnMoved(event: TableColumnModelEvent) {
                if (isRebuilding || event.fromIndex == event.toIndex) return
                table.moveColumn(table.visibleColumns[event.fromIndex], event.toIndex)
                settings.put(COLUMNS, table.layout)
                filters.fill()
            }

            override fun columnMarginChanged(event: ChangeEvent) = Unit
            override fun columnAdded(event: TableColumnModelEvent) = Unit
            override fun columnRemoved(event: TableColumnModelEvent) = Unit
            override fun columnSelectionChanged(event: ListSelectionEvent) = Unit
        })
    }

    private fun pressKey(event: KeyEvent) {
        val page = maxOf(1, grid.visibleRect.height / grid.rowHeight - 1)
        val steps = when (event.keyCode) {
            KeyEvent.VK_UP -> -1
            KeyEvent.VK_DOWN -> 1
            KeyEvent.VK_PAGE_UP -> -page
            KeyEvent.VK_PAGE_DOWN -> page
            KeyEvent.VK_HOME -> -table.itemCount
            KeyEvent.VK_END -> table.itemCount
            else -> 0
        }
        when {
            steps != 0 -> {
                val row = list.selection.step(steps, event.isShiftDown)
                if (row >= 0) grid.scrollRectToVisible(grid.getCellRect(row, 0, true))
            }
            event.keyCode == KeyEvent.VK_ENTER ->
                if (list.selection.current >= 0) center(list.center(list.selection.current, nowMillis()))
            event.keyCode == KeyEvent.VK_ESCAPE -> list.selection.clear()
            event.keyCode == KeyEvent.VK_A && event.isMenuShortcut -> list.selection.pickAll()
            else -> return
        }
        event.consume()
        holdRows()
        updateView()
    }

    /** Highlights an item that was clicked on the map, and shows its row. */
    fun pick(item: Int, event: MouseEvent) {
        list.selection.click(item, toggle = event.isMenuShortcut || event.isShiftDown)
        val row = table.rowOf(item)
        if (row >= 0) grid.scrollRectToVisible(grid.getCellRect(row, 0, true))
        updateView()
    }

    /** Shows what was picked on the map. */
    fun showPicked() {
        if (!isVisible) return
        val row = list.selection.firstRow()
        if (row >= 0) grid.scrollRectToVisible(grid.getCellRect(row, 0, true))
        updateView()
    }

    /** Keeps the rows where they are for a moment, so that a click never lands on another item. */
    private fun holdRows() {
        lastPointer = System.currentTimeMillis()
    }

    private fun center(worked: Boolean) {
        if (!worked) say("This projection can't show that place.")
    }

    private fun say(message: String) {
        status.text = message
        messageUntil = System.currentTimeMillis() + 4000
    }

    /** While the map is measured, the list must not take time from it. */
    var isPaused = false

    private fun tick() {
        if (isPaused) return
        val now = System.currentTimeMillis()
        val isHeld = now - lastPointer < 1000 && table.rowCount > 0
        if (isStale) refresh() else if (now - lastRefresh >= 500 && !isHeld) isRefreshing = true
        updateView()
    }

    /** Brings live values up to date, a little after each frame of the map. */
    fun continueRefresh() {
        if (!isRefreshing || isPaused) return
        val before = grid.rowCount
        if (table.refreshPart(REFRESH_PART)) refreshed(before)
    }

    /** After a change by the user, which has to show at once. */
    private fun changed() {
        isStale = true
        refresh()
        updateView()
    }

    private fun refresh() {
        val before = grid.rowCount
        table.refresh()
        refreshed(before)
    }

    private fun refreshed(before: Int) {
        isStale = false
        isRefreshing = false
        lastRefresh = System.currentTimeMillis()
        if (table.rowCount != before) model.fireTableDataChanged()
    }

    private fun updateView() {
        // The number of items can change outside the list. Its rows are gone until the next refresh.
        val height = table.rowCount * grid.rowHeight
        if (grid.height != height && grid.preferredSize.height != grid.height) grid.revalidate()
        grid.repaint()
        grid.tableHeader.repaint()
        val picked = list.selection.size
        val rows = "%,d %s".format(table.rowCount, if (table.isFiltered) "matching items" else "items")
        if (System.currentTimeMillis() >= messageUntil) {
            status.text = if (picked > 0) "$rows, %,d highlighted".format(picked) else rows
        }
        centerButton.isEnabled = picked > 0
        noneButton.isEnabled = picked > 0
        allButton.isEnabled = table.rowCount > 0
        unfilterButton.isVisible = table.isFiltered
        // The filters can be out of sight, so the button and the titles tell which ones are on.
        val count = table.visibleColumns.count { table.filter(it) != null }
        filterButton.text = if (count > 0) "Filters ($count)" else "Filters"
    }

    private fun applyLayout() {
        isRebuilding = true
        val columns = grid.columnModel
        while (columns.columnCount > 0) columns.removeColumn(columns.getColumn(0))
        for (column in table.visibleColumns) {
            columns.addColumn(TableColumn(table.columns.indexOf(column), 104).apply {
                headerValue = column
                headerRenderer = HeadRenderer()
            })
        }
        isRebuilding = false
        filters.clear { !table.isVisible(it) }
        filters.fill()
        changed()
    }

    private fun showChooser(opener: JComponent) {
        val popup = JPopupMenu()
        for (column in table.columns) {
            val box = JCheckBox(column.title, table.isVisible(column))
            box.addActionListener {
                // A list without columns would be of no use.
                if (!box.isSelected && table.visibleColumns.size == 1) {
                    box.isSelected = true
                } else {
                    list.showColumn(column, box.isSelected)
                    settings.put(COLUMNS, table.layout)
                    applyLayout()
                }
            }
            popup.add(box)
        }
        popup.add(button("Reset columns") {
            list.resetColumns()
            settings.put(COLUMNS, table.layout)
            applyLayout()
            popup.isVisible = false
        })
        popup.show(opener, 0, opener.height)
    }

    /** A filter for each column. It is out of sight until someone wants to filter. */
    private inner class FilterDrawer : JPanel() {
        private val sections = HashMap<Column, JComponent>()
        private val resets = HashMap<Column, () -> Unit>()

        init {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            border = BorderFactory.createEmptyBorder(8, 10, 8, 10)
            background = HEAD
            for (column in table.columns) if (column is ChoiceColumn) addChoices(column) else addText(column)
        }

        private fun addSection(column: Column, parts: List<JComponent>) {
            sections[column] = JPanel().apply {
                layout = BoxLayout(this, BoxLayout.Y_AXIS)
                border = BorderFactory.createEmptyBorder(0, 0, 10, 0)
                background = HEAD
                alignmentX = LEFT_ALIGNMENT
                add(JLabel(column.title).apply { foreground = TEXT })
                for (part in parts) {
                    part.alignmentX = LEFT_ALIGNMENT
                    add(part)
                }
            }
        }

        private fun addText(column: Column) {
            val isNumber = column is NumberColumn
            val field = field(if (isNumber) "> 10" else "Contains", column.title) { text ->
                list.filter(column, text).also { understood ->
                    if (!understood) say("${column.title}: type > 500, <= 20, 100-250 or 12")
                }
            }
            field.toolTipText = if (isNumber) "Such as > 500, <= 20, 100-250 or 12" else null
            field.maximumSize = Dimension(Int.MAX_VALUE, field.preferredSize.height)
            addSection(column, listOf(field))
            resets[column] = { if (field.text.isNotEmpty()) field.text = "" }
        }

        private fun addChoices(column: ChoiceColumn) {
            val boxes = column.choices.map { choice ->
                JCheckBox(choice).apply {
                    background = HEAD
                    foreground = TEXT
                }
            }
            fun apply() = list.choose(column, boxes.indices.filter { boxes[it].isSelected }.toSet())
            for (box in boxes) box.addActionListener {
                apply()
                changed()
            }
            addSection(column, boxes)
            resets[column] = {
                boxes.forEach { it.isSelected = false }
                apply()
            }
        }

        /** Puts the filters in the order of the columns. */
        fun fill() {
            removeAll()
            for (column in table.visibleColumns) add(sections.getValue(column))
            revalidate()
            repaint()
        }

        fun clear(which: (Column) -> Boolean) {
            for (column in table.columns) if (which(column)) resets.getValue(column)()
        }
    }

    private inner class CellRenderer : DefaultTableCellRenderer() {
        override fun getTableCellRendererComponent(
            grid: JTable, value: Any?, isSelected: Boolean, hasFocus: Boolean, row: Int, column: Int,
        ): Component {
            super.getTableCellRendererComponent(grid, value, false, false, row, column)
            background = if (table.item(row) in list.selection) PICKED else PANEL
            horizontalAlignment = alignment(table.visibleColumns[column])
            border = BorderFactory.createEmptyBorder(0, 8, 0, 8)
            return this
        }
    }

    private inner class HeadRenderer : DefaultTableCellRenderer() {
        override fun getTableCellRendererComponent(
            grid: JTable, value: Any?, isSelected: Boolean, hasFocus: Boolean, row: Int, at: Int,
        ): Component {
            val column = value as Column
            val arrow = if (column !== table.sortColumn) " ↕" else if (table.isDescending) " ▼" else " ▲"
            super.getTableCellRendererComponent(grid, column.title + arrow, false, false, row, at)
            background = HEAD
            foreground = if (table.filter(column) != null) FILTERED else TEXT
            horizontalAlignment = alignment(column)
            border = BorderFactory.createEmptyBorder(6, 8, 6, 8)
            return this
        }
    }

    private fun alignment(column: Column) =
        if (column is NumberColumn) SwingConstants.RIGHT else SwingConstants.LEFT

    /** @param apply gets the text after each change, and returns false if it makes no sense. */
    private fun field(hint: String, name: String = hint, apply: (String) -> Boolean) = object : JTextField() {
        init {
            background = FIELD
            foreground = TEXT
            caretColor = TEXT
            border = fieldBorder(LINE)
            getAccessibleContext().accessibleName = name
            document.addDocumentListener(object : DocumentListener {
                override fun insertUpdate(event: DocumentEvent) = update()
                override fun removeUpdate(event: DocumentEvent) = update()
                override fun changedUpdate(event: DocumentEvent) = Unit
            })
        }

        private fun update() {
            messageUntil = 0
            border = fieldBorder(if (apply(text)) LINE else PROBLEM)
            changed()
        }

        override fun paintComponent(graphics: java.awt.Graphics) {
            super.paintComponent(graphics)
            if (text.isNotEmpty()) return
            graphics.color = MUTED
            graphics.drawString(hint, insets.left, getBaseline(width, height))
        }
    }

    private fun fieldBorder(color: Color) = BorderFactory.createCompoundBorder(
        BorderFactory.createLineBorder(color), BorderFactory.createEmptyBorder(2, 6, 2, 6),
    )

    private fun button(title: String, hint: String? = null, action: (JComponent) -> Unit) = JButton(title).apply {
        toolTipText = hint
        if (hint != null) getAccessibleContext().accessibleName = hint
        background = HEAD
        foreground = TEXT
        margin = Insets(3, 8, 3, 8)
        addActionListener {
            action(this)
            updateView()
        }
    }

    private companion object {
        const val COLUMNS = "columns"
        val REFRESH_PART = 3.milliseconds
        val PANEL = Color(0x0F212D)
        val HEAD = Color(0x17303F)
        val FIELD = Color(0x0B1A24)
        val LINE = Color(0x37596B)
        val TEXT = Color(0xE4EFF4)
        val MUTED = Color(0x8BA7B5)
        val PICKED = Color(0x4A3D17)
        val FILTERED = Color(0x80E0FF)
        val PROBLEM = Color(0xFF8080)

        /** True with the control key, or the command key on a Mac. */
        val InputEvent.isMenuShortcut: Boolean
            get() = modifiersEx and java.awt.Toolkit.getDefaultToolkit().menuShortcutKeyMaskEx != 0
    }
}
