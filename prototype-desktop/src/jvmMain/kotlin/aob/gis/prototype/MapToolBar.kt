package aob.gis.prototype

import aob.gis.drawing.DrawingTool
import aob.gis.map.AreaTool
import aob.gis.table.PickMode
import java.awt.Color
import java.awt.Dimension
import java.awt.Graphics
import java.awt.event.ActionListener
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import javax.swing.AbstractButton
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.ButtonGroup
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JColorChooser
import javax.swing.JComponent
import javax.swing.JFileChooser
import javax.swing.JLabel
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.JRadioButtonMenuItem
import javax.swing.JTextField
import javax.swing.JToggleButton
import javax.swing.SwingUtilities
import javax.swing.Timer

/**
 * The toolbar above the map, with the same icons as the web page. The keys keep working, and each
 * tooltip names its key. A second line has what belongs to the active tool.
 */
internal class MapToolBar(
    private val demo: Demo,
    private val pixelRatio: () -> Float,
    private val list: JComponent,
    private val debug: JComponent,
    private val layers: JComponent,
    private val features: JComponent,
    private val charts: JComponent,
    private val coordinates: JComponent,
    private val startMeasuring: () -> Unit,
    private val focusMap: () -> Unit,
) : JPanel() {
    /** What makes each button show the state of the demo, which keys can change as well. */
    private val updates = ArrayList<() -> Unit>()
    private val status = JLabel().apply {
        foreground = MUTED
        border = BorderFactory.createEmptyBorder(0, 10, 0, 10)
        // Gives way first when the window is narrow.
        minimumSize = Dimension(0, 0)
    }

    /** The line below the toolbar that each tool shows while it is active. */
    private val toolLines = ArrayList<Pair<MapTool, JComponent>>()

    init {
        layout = BoxLayout(this, BoxLayout.Y_AXIS)
        val main = line()
        main.add(setUp(JButton(LogoIcon(30)), "About The AoB's GIS") {
            showAbout(SwingUtilities.getWindowAncestor(this))
            focusMap()
        })
        main.addGap()
        main.add(menu("projection", "Projection (1 to 9)", { Demo.PROJECTIONS.map { it.first } }, { demo.projection }) { demo.changeProjection(it) })
        main.add(toggle("globe", "3D globe (W)", { demo.showsGlobe }) { demo.showsGlobe = !demo.showsGlobe })
        main.add(menu("background", "Background (B)", { Background.NAMES }, { Background.NAMES.indexOf(demo.background.name) }) {
            demo.background.choose(it, pixelRatio())
        })
        main.add(menu("terrain", "Terrain (T)", { TerrainLook.entries.map { it.title } }, { demo.terrain.look.ordinal }) {
            demo.chooseTerrain(TerrainLook.entries[it])
        })
        main.add(menu("contours", "Contour lines (O)", { Terrain.CONTOURS }, { demo.terrain.contourChoice }) { demo.chooseContours(it) })
        main.add(button("open", "Open map file: MBTiles, GeoTIFF, DTED, S-57 or S-100 charts") { openFile() })
        main.add(toggle("features", "Data from a server: WFS (F)", { features.isVisible }) { features.isVisible = !features.isVisible })
        main.add(toggle("charts", "Nautical charts: S-57 and S-100 (N)", { charts.isVisible }) { charts.isVisible = !charts.isVisible })
        main.add(toggle("coordinates", "Coordinates: MGRS, UTM and national grids (P)", { coordinates.isVisible }) {
            coordinates.isVisible = !coordinates.isVisible
        })
        main.addGap()
        main.add(menu("symbols", "Military symbols (S)", { Demo.SYMBOL_CHOICES }, { demo.symbolChoice }) { demo.chooseSymbols(it) })
        main.add(toggle("headings", "Heading lines (H)", { demo.showsHeadings }) { demo.showsHeadings = !demo.showsHeadings })
        main.add(menu("labels", "Labels (L)", { LABEL_MODES }, { demo.labelMode.ordinal }) { demo.labelMode = LabelMode.entries[it] })
        main.add(toggle("group", "Group nearby items (G)", { demo.scene.clustering != null }) {
            demo.groupItems(demo.scene.clustering == null, pixelRatio())
        })
        main.addGap()
        main.add(toggle("draw", "Draw shapes (D)", { demo.drawing.isActive }) { demo.use(if (demo.drawing.isActive) null else demo.drawing) })
        main.add(toggle("tactical", "Tactical graphics (C)", { demo.tactical.isActive }) {
            demo.use(if (demo.tactical.isActive) null else demo.tactical)
        })
        main.add(toggle("measure", "Measure distances and areas (R)", { demo.measuring.isActive }) {
            demo.use(if (demo.measuring.isActive) null else demo.measuring)
        })
        main.add(toggle("select-area", "Select items in an area (A)", { demo.selecting.isActive }) {
            demo.use(if (demo.selecting.isActive) null else demo.selecting)
        })
        main.add(toggle("sight", "Line of sight, elevation profile, viewshed and antenna coverage (V)", { demo.sighting.isActive }) {
            if (demo.sighting.isActive) demo.use(null) else demo.startSighting()
        })
        main.add(status)
        main.add(Box.createHorizontalGlue())
        main.add(toggle("debug", "Debug: number of symbols (+ and -) and updates (. and ,)", { debug.isVisible }) {
            debug.isVisible = !debug.isVisible
        })
        main.add(button("benchmark", "Measure the speed (M)") { startMeasuring() })
        main.add(toggle("layers", "Layers", { layers.isVisible }) { layers.isVisible = !layers.isVisible })
        main.add(toggle("list", "Item list", { list.isVisible }) { list.isVisible = !list.isVisible })

        add(main)
        addDrawingLine()
        addMeasuringLine()
        addSelectingLine()
        addSightingLine()
        addTerrainLine()
        update()
        Timer(100) { update() }.start()
    }

    private fun addDrawingLine() {
        val drawingLine = toolLine(demo.drawing)
        val editor = demo.drawing.editor
        for (tool in DrawingTool.entries) {
            val name = tool.name.lowercase()
            drawingLine.add(toggle(name.replace('_', '-'), name.replace('_', ' ').replaceFirstChar(Char::uppercase), { editor.tool == tool }) {
                editor.tool = tool
            })
        }
        drawingLine.addGap()
        drawingLine.add(button("undo", "Undo (Z)", { editor.canUndo }) { demo.drawing.key(ToolKey.UNDO) })
        drawingLine.add(button("redo", "Redo (Y)", { editor.canRedo }) { demo.drawing.key(ToolKey.REDO) })
        drawingLine.add(button("delete", "Delete the selected shape (Delete)", { editor.selected >= 0 }) { demo.drawing.key(ToolKey.REMOVE) })
        drawingLine.add(button("examples", "Add examples (X)") { demo.drawing.addExamples() })
    }

    private fun addMeasuringLine() {
        val measuring = demo.measuring
        val editor = measuring.editor
        val line = toolLine(measuring)
        for ((mode, icon, name) in MEASURING_MODES) {
            line.add(toggle(icon, name, { editor.tool == mode }) { measuring.choose(mode) })
        }
        line.addGap()
        line.add(menu("units", "Units", { Measuring.UNITS.map { it.second } }, { Measuring.UNITS.indexOfFirst { it.first == measuring.tool.units } }) {
            measuring.tool.units = Measuring.UNITS[it].first
        })
        line.addGap()
        line.add(button("undo", "Undo (Z)", { editor.canUndo }) { measuring.key(ToolKey.UNDO) })
        line.add(button("redo", "Redo (Y)", { editor.canRedo }) { measuring.key(ToolKey.REDO) })
        line.add(button("delete", "Delete the selected measurement (Delete)", { editor.selected >= 0 }) { measuring.key(ToolKey.REMOVE) })
        line.add(button("clear", "Clear all measurements", { measuring.tool.layer.size > 0 }) { measuring.tool.clear() })
        // The status line of the main toolbar can be too narrow for it.
        val result = JLabel().apply {
            foreground = TEXT
            border = BorderFactory.createEmptyBorder(0, 10, 0, 10)
            minimumSize = Dimension(0, 0)
        }
        line.add(result)
        updates += { result.text = measuring.result.replace("\n", ", ") }
        line.add(Box.createHorizontalGlue())
    }

    private fun addSelectingLine() {
        val line = toolLine(demo.selecting)
        val selecting = demo.selecting
        val selector = selecting.selector
        fun tool(icon: String, name: String, tool: AreaTool) =
            line.add(toggle(icon, name, { selector.tool == tool }) { selector.tool = tool })
        tool("rectangle", "Box: drag from corner to corner", AreaTool.BOX)
        tool("circle", "Circle: drag from the centre outwards", AreaTool.CIRCLE)
        tool("polygon", "Polygon: click for each corner, Enter finishes", AreaTool.POLYGON)
        line.addGap()
        fun mode(icon: String, name: String, mode: PickMode) =
            line.add(toggle(icon, name, { selecting.mode == mode }) { selecting.mode = mode })
        mode("select-new", "Highlight only the next area", PickMode.REPLACE)
        mode("select-add", "Add the next area (Shift)", PickMode.ADD)
        mode("select-remove", "Take the next area out (Alt)", PickMode.REMOVE)
        line.addGap()
        line.add(button("undo", "Take back the last corner (Z)", { selector.cornerCount > 0 }) { selector.removeLastCorner() })
        line.add(button("delete", "Clear highlights", { demo.list.selection.size > 0 }) { demo.list.selection.clear() })
        line.add(JLabel().apply {
            foreground = MUTED
            border = BorderFactory.createEmptyBorder(0, 10, 0, 10)
            updates += { text = "%,d highlighted".format(demo.list.selection.size) }
        })
    }

    private fun addSightingLine() {
        val sighting = demo.sighting
        val line = toolLine(sighting)
        fun mode(icon: String, name: String, mode: SightMode) =
            line.add(toggle(icon, name, { sighting.mode == mode }) { sighting.mode = mode })
        mode("sight-line", "Line of sight: click the observer, then the target", SightMode.LINE)
        mode("profile", "Elevation profile: click for each point, right-click finishes", SightMode.PROFILE)
        mode("viewshed", "Viewshed: click where the observer is", SightMode.VIEWSHED)
        mode("antenna", "Antenna coverage: click where the antenna stands", SightMode.ANTENNA)
        line.addGap()
        val heights = { sighting.mode != SightMode.PROFILE }
        // Merged antennas have only altitudes in common.
        val isAntenna = { sighting.mode == SightMode.ANTENNA }
        val isOwn = { !sighting.isMerged }
        line.addNumber("Observer above ground, m", { sighting.observerHeight }, { heights() && !isAntenna() }) { sighting.observerHeight = it }
        line.addNumber("Antenna above ground, m", { sighting.observerHeight }, { isAntenna() && isOwn() }) { sighting.observerHeight = it }
        line.addNumber("Target above ground, m", { sighting.targetHeight }, { heights() && !isAntenna() }) { sighting.targetHeight = it }
        line.addNumber("Radius, km", { sighting.radius / 1000 }, { sighting.mode.isArea && isOwn() }) { sighting.radius = it * 1000 }
        val isArea = { sighting.mode.isArea }
        line.add(toggle("follow", "Show the result below the mouse while it moves", { sighting.followsPointer }) {
            sighting.followsPointer = !sighting.followsPointer
        }.also { updates += { it.isVisible = isArea() } })
        line.add(menu("radar", "Seen by", { listOf("Eye or camera", "Radar") }, { if (sighting.isRadar) 1 else 0 }) { sighting.isRadar = it == 1 }.also {
            updates += { it.isVisible = !isAntenna() }
        })
        line.addGap()
        line.add(button("undo", "Undo (Z)", { sighting.canUndo }) { sighting.key(ToolKey.UNDO) })
        line.add(button("redo", "Redo (Y)", { sighting.canRedo }) { sighting.key(ToolKey.REDO) })
        line.add(menu("analyses", "Choose one of the analyses on the map", { sighting.names.mapIndexed { i, name -> if (sighting.isPart(i)) "      $name" else name } }, { sighting.selectedIndex }, sighting::select).also {
            updates += { it.isEnabled = !sighting.isEmpty }
        })
        line.add(button("merge", "Merge antennas into one analysis", { sighting.mergeable.size > 1 }, ::chooseMerge))
        line.add(button("split", "Split merged antennas, or take the selected one out", { sighting.isMerged || sighting.isPart(sighting.selectedIndex) }) {
            sighting.split(sighting.selectedIndex)
        })
        line.add(toggle("overlap", "Stronger colours where several of the merged antennas cover the land", { sighting.showsOverlap && sighting.isMerged }) {
            sighting.showsOverlap = !sighting.showsOverlap
        }.also { updates += { it.isVisible = sighting.isMerged } })
        line.add(button("delete", "Remove the selected analysis (Delete)", { sighting.selectedIndex >= 0 }) { sighting.key(ToolKey.REMOVE) })
        line.add(button("clear", "Remove all analyses", { !sighting.isEmpty }) { sighting.clear() })
        line.add(JLabel().apply {
            foreground = TEXT
            border = BorderFactory.createEmptyBorder(0, 10, 0, 10)
            minimumSize = Dimension(0, 0)
            updates += {
                val name = sighting.names.getOrNull(sighting.selectedIndex)?.substringBefore(':')
                text = listOfNotNull(name, sighting.result.replace("\n", ". ").ifEmpty { null }).joinToString(": ")
                toolTipText = text.ifEmpty { null }
            }
        })
        line.add(Box.createHorizontalGlue())
        addAntennaLine()
    }

    /** Asks which antennas to merge. */
    private fun chooseMerge() {
        val sighting = demo.sighting
        val boxes = sighting.mergeable.associateWith { JCheckBox(sighting.names[it], true) }
        val answer = JOptionPane.showConfirmDialog(
            this, arrayOf("Merge these into one analysis:", *boxes.values.toTypedArray()), "Merge antennas", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE,
        )
        if (answer == JOptionPane.OK_OPTION) sighting.merge(boxes.filterValues { it.isSelected }.keys.toList())
        focusMap()
    }

    /** One more line for the beam of an antenna, because it needs many numbers. */
    private fun addAntennaLine() {
        val sighting = demo.sighting
        val line = line().apply { isVisible = false }
        add(line)
        line.add(menu("rotating", "Rotating or fixed antenna", { listOf("Rotating, full circle", "Fixed, one sector") }, { if (sighting.isFixed) 1 else 0 }) {
            sighting.isFixed = it == 1
        })
        line.add(JLabel().apply {
            foreground = TEXT
            border = BorderFactory.createEmptyBorder(0, 6, 0, 10)
            updates += { text = if (sighting.isFixed) "Fixed antenna" else "Rotating antenna" }
        })
        val always = { true }
        line.addNumber("Direction, ° from north", { sighting.bearing }, { sighting.isFixed }) { sighting.bearing = it }
        line.addNumber("Beam width, °", { sighting.beamWidth }, { sighting.isFixed }) { sighting.beamWidth = it }
        line.addNumber("Lowest beam angle, °", { sighting.lowestAngle }, always) { sighting.limitAngles(it, sighting.highestAngle) }
        line.addNumber("Highest beam angle, °", { sighting.highestAngle }, always) { sighting.limitAngles(sighting.lowestAngle, it) }
        line.add(Box.createHorizontalGlue())
        val targets = targetLine().also(::add)
        updates += {
            val isUsed = sighting.isActive && sighting.mode == SightMode.ANTENNA
            val hasBeam = isUsed && !sighting.isMerged
            val hasTargets = isUsed && !sighting.isPart(sighting.selectedIndex)
            if (line.isVisible != hasBeam || targets.isVisible != hasTargets) {
                line.isVisible = hasBeam
                targets.isVisible = hasTargets
                revalidate()
            }
        }
    }

    /** The altitudes that an antenna looks for, each with its colour. */
    private fun targetLine(): JPanel {
        val sighting = demo.sighting
        val line = line().apply { isVisible = false }
        line.add(menu("altitude", "Altitudes above the ground or above sea level", { listOf("Above ground", "Above sea level") }, { if (sighting.isAboveSea) 1 else 0 }) {
            sighting.isAboveSea = it == 1
        })
        line.add(JLabel().apply {
            foreground = TEXT
            border = BorderFactory.createEmptyBorder(0, 6, 0, 10)
            updates += { text = "Target altitudes ${if (sighting.isAboveSea) "above sea level" else "above ground"}, m" }
        })
        for (index in 0 until Sighting.MAX_TARGETS) {
            val isUsed = { index < sighting.targets.size }
            val swatch = Swatch()
            line.add(setUp(swatch, "Colour of altitude ${index + 1}") {
                JColorChooser.showDialog(this, "Colour of altitude ${index + 1}", swatch.color)?.let { sighting.setTargetColor(index, it.rgb) }
                update()
                focusMap()
            })
            line.addNumber("Altitude ${index + 1}, m", { sighting.targets.getOrNull(index)?.height ?: 0.0 }, isUsed, hasLabel = false) {
                sighting.setTargetHeight(index, it)
            }
            val remove = button("clear", "Remove altitude ${index + 1}") { sighting.removeTarget(index) }
            line.add(remove)
            updates += {
                swatch.isVisible = isUsed()
                sighting.targets.getOrNull(index)?.let { swatch.color = Color(it.rgb) }
                remove.isVisible = isUsed() && sighting.targets.size > 1
            }
        }
        line.add(button("add", "Add an altitude", { sighting.canAddTarget }) { sighting.addTarget() })
        line.add(Box.createHorizontalGlue())
        return line
    }

    /** A button that shows a colour. */
    private class Swatch : JButton() {
        init {
            isOpaque = false
        }

        var color: Color = Color.WHITE
            set(value) {
                if (field == value) return
                field = value
                repaint()
            }

        override fun paintComponent(graphics: Graphics) {
            graphics.color = color
            graphics.fillRect(8, 8, width - 16, height - 16)
        }
    }

    /** A field for a number, with its name before it. */
    private fun JPanel.addNumber(
        name: String, current: () -> Double, isUsed: () -> Boolean, hasLabel: Boolean = true, apply: (Double) -> Unit,
    ) {
        val label = JLabel(name).apply {
            foreground = MUTED
            border = BorderFactory.createEmptyBorder(0, 6, 0, 6)
        }
        val field = JTextField(5).apply {
            background = FIELD
            foreground = TEXT
            caretColor = TEXT
            border = BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(LINE), BorderFactory.createEmptyBorder(4, 6, 4, 6))
            maximumSize = Dimension(preferredSize.width, 32)
            minimumSize = maximumSize
            getAccessibleContext().accessibleName = name
        }
        fun show() {
            val value = current()
            val text = if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
            if (field.text != text) field.text = text
        }
        fun set() {
            field.text.trim().toDoubleOrNull()?.takeIf { it.isFinite() && it != current() }?.let(apply)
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
        add(label)
        add(field)
        updates += {
            label.isVisible = hasLabel && isUsed()
            field.isVisible = isUsed()
            // The map and the keys can change it too.
            if (!field.isFocusOwner) show()
        }
    }

    /** What is under the pointer and what the colours mean, while there is terrain on the map. */
    private fun addTerrainLine() {
        val line = line().apply { isVisible = false }
        val text = JLabel().apply {
            foreground = TEXT
            border = BorderFactory.createEmptyBorder(0, 14, 0, 10)
            minimumSize = Dimension(0, 0)
        }
        val legend = LegendBar(MUTED)
        line.add(legend)
        line.add(text)
        line.add(Box.createHorizontalGlue())
        add(line)
        updates += {
            val terrain = demo.terrain
            legend.show(terrain.legend)
            text.text = listOf(
                if (terrain.heightText.isEmpty()) "Point at the terrain to see its height" else "Height ${terrain.heightText}",
                if (terrain.slopeText.isEmpty()) "" else "Slope ${terrain.slopeText}", terrain.contourText,
            ).filter { it.isNotEmpty() }.joinToString("    ")
            val isShown = terrain.look != TerrainLook.HIDDEN || terrain.contourChoice != 0
            if (line.isVisible != isShown) {
                line.isVisible = isShown
                revalidate()
            }
        }
    }

    /** Adds an empty line for the settings of a tool. */
    private fun toolLine(tool: MapTool): JPanel = line().also {
        it.isVisible = false
        toolLines += tool to it
        add(it)
    }

    fun showStatus(text: String) {
        status.text = text
        status.toolTipText = text
    }

    private fun update() {
        updates.forEach { it() }
        for ((tool, line) in toolLines) {
            if (line.isVisible == tool.isActive) continue
            line.isVisible = tool.isActive
            revalidate()
        }
    }

    private fun openFile() {
        val chooser = JFileChooser().apply {
            dialogTitle = "Open a map file, or DTED files, nautical charts and folders"
            fileSelectionMode = JFileChooser.FILES_AND_DIRECTORIES
            isMultiSelectionEnabled = true
        }
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return
        val problem = demo.openFiles(chooser.selectedFiles.toList())
        if (problem.isNotEmpty()) JOptionPane.showMessageDialog(this, problem)
    }

    private fun line() = object : JPanel() {
        /** As wide as the window. */
        override fun getMaximumSize() = Dimension(Int.MAX_VALUE, preferredSize.height)
    }.apply {
        layout = BoxLayout(this, BoxLayout.X_AXIS)
        background = BACKGROUND
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, 0, 1, 0, LINE), BorderFactory.createEmptyBorder(4, 8, 4, 8),
        )
    }

    /** A thin line between two groups of tools. */
    private fun JPanel.addGap() {
        add(Box.createHorizontalStrut(7))
        add(JPanel().apply {
            background = LINE
            maximumSize = Dimension(1, 28)
            preferredSize = maximumSize
            minimumSize = maximumSize
        })
        add(Box.createHorizontalStrut(7))
    }

    private fun button(icon: String, name: String, isUsable: () -> Boolean = { true }, action: () -> Unit) =
        setUp(JButton(ToolIcon(icon)), name) { action() }.also { updates += { it.isEnabled = isUsable() } }

    private fun toggle(icon: String, name: String, isOn: () -> Boolean, action: () -> Unit) =
        setUp(Toggle(icon), name) { action() }.also {
            updates += {
                it.isSelected = isOn()
                it.foreground = if (it.isSelected) BACKGROUND else TEXT
            }
        }

    private fun menu(icon: String, name: String, choices: () -> List<String>, current: () -> Int, choose: (Int) -> Unit): JButton {
        val button = MenuButton(icon)
        setUp(button, name) {
            val popup = JPopupMenu()
            val group = ButtonGroup()
            choices().forEachIndexed { index, choice ->
                val item = JRadioButtonMenuItem(choice, index == current())
                item.addActionListener {
                    choose(index)
                    update()
                    focusMap()
                }
                group.add(item)
                popup.add(item)
            }
            popup.show(button, 0, button.height)
        }
        return button
    }

    private fun <T : AbstractButton> setUp(button: T, name: String, action: ActionListener): T = button.apply {
        toolTipText = name
        getAccessibleContext().accessibleName = name
        preferredSize = Dimension(36, 36)
        minimumSize = preferredSize
        maximumSize = preferredSize
        foreground = TEXT
        isContentAreaFilled = false
        isBorderPainted = false
        isRolloverEnabled = true
        // The keys belong to the map, also after a click here.
        isFocusable = false
        addActionListener(action)
        addActionListener { update() }
    }

    private class Toggle(icon: String) : JToggleButton(ToolIcon(icon)) {
        override fun paintComponent(graphics: Graphics) {
            if (isSelected) {
                graphics.color = ON
                graphics.fillRect(0, 0, width, height)
            }
            super.paintComponent(graphics)
        }
    }

    /** A button with a small corner, which tells that it opens a menu. */
    private class MenuButton(icon: String) : JButton(ToolIcon(icon)) {
        override fun paintComponent(graphics: Graphics) {
            super.paintComponent(graphics)
            graphics.color = foreground
            val right = width - 3
            val bottom = height - 3
            graphics.fillPolygon(intArrayOf(right, right, right - 5), intArrayOf(bottom - 5, bottom, bottom), 3)
        }
    }

    private companion object {
        val MEASURING_MODES = listOf(
            Triple(DrawingTool.LINE, "line", "Distance: right-click finishes, Escape cancels"),
            Triple(DrawingTool.POLYGON, "polygon", "Area: right-click finishes, Escape cancels"),
            Triple(DrawingTool.SELECT, "select", "Change a measurement"),
        )

        /** In the order of [LabelMode]. */
        val LABEL_MODES = listOf("Hidden", "Where they fit", "All")
        val BACKGROUND = Color(0x122835)
        val FIELD = Color(0x0B1A24)
        val LINE = Color(0x37596B)
        val TEXT = Color(0xE4EFF4)
        val MUTED = Color(0xB4CBD6)
        val ON = Color(0xCFE9F5)
    }
}
