package aob.gis.prototype

import java.awt.BorderLayout
import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import java.util.Locale
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JSlider
import javax.swing.JTextArea
import javax.swing.JTextField
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Changes the number of symbols and how often each one is updated while the map runs, as on the web
 * page. It sits beside the map, because Swing can't draw above OpenGL on every system.
 */
internal class DebugPanel(private val demo: Demo, private val focusMap: () -> Unit) : JPanel(BorderLayout()) {
    private val count = Setting(
        "Number of symbols", ITEM_COUNTS.map(Int::toDouble), 1.0, { demo.itemCount.toDouble() },
    ) { demo.itemCount = it.roundToInt() }
    private val rate = Setting(
        "Updates per second, each symbol", UPDATE_RATES, 0.0, { demo.feed.updatesPerSecond },
    ) { demo.feed.updatesPerSecond = it }
    private val numbers = JTextArea(5, 1).apply {
        isEditable = false
        isFocusable = false
        lineWrap = true
        wrapStyleWord = true
        background = PANEL
        foreground = MUTED
        font = JLabel().font.deriveFont(Font.PLAIN)
    }

    private var countedUpdates = 0L
    private var countedSince = 0L
    private var countedItems = -1
    private var countedRate = -1.0

    init {
        isVisible = false
        background = PANEL
        border = BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, 0, 0, 1, LINE), BorderFactory.createEmptyBorder(12, 14, 12, 14),
        )
        preferredSize = Dimension(270, 0)
        val rows = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            background = PANEL
        }
        val title = JLabel("Debug").apply {
            foreground = TEXT
            font = font.deriveFont(Font.BOLD, 15f)
        }
        for (row in listOf(title, count, rate, numbers)) {
            row.alignmentX = LEFT_ALIGNMENT
            rows.add(row)
            rows.add(Box.createVerticalStrut(14))
        }
        add(rows, BorderLayout.NORTH)
    }

    /** Call it about once per second, with the frame rate and the processor time of a frame. */
    fun update(framesPerSecond: Int, workMillis: Double) {
        if (!isVisible) return
        // The keys can change both as well.
        count.refresh()
        rate.refresh()
        val now = System.nanoTime()
        val updates = demo.feed.updates.toLong()
        val seconds = (now - countedSince) / 1e9
        val lines = ArrayList<String>()
        // After a change, or a while without this panel, the count starts again.
        if (countedItems == demo.itemCount && countedRate == demo.feed.updatesPerSecond && seconds < 5) {
            val done = ((updates - countedUpdates) / seconds).roundToLong()
            val wanted = demo.itemCount * demo.feed.updatesPerSecond
            val missing = if (done < wanted * 0.8) ", of ${wanted.roundToLong().grouped()} wanted" else ""
            lines += "${done.grouped()} updates per second in total$missing"
        }
        lines += "${(demo.labels?.drawnCount ?: 0).toLong().grouped()} labels in sight"
        lines += "$framesPerSecond frames per second, ${"%.1f".format(Locale.ENGLISH, workMillis)} ms of processor time each"
        numbers.text = lines.joinToString("\n")
        countedUpdates = updates
        countedSince = now
        countedItems = demo.itemCount
        countedRate = demo.feed.updatesPerSecond
    }

    /** Joins a slider that has useful steps with a field for any other value. */
    private inner class Setting(
        name: String,
        private val steps: List<Double>,
        private val lowest: Double,
        private val current: () -> Double,
        private val apply: (Double) -> Unit,
    ) : JPanel(BorderLayout(10, 6)) {
        private val slider = JSlider(0, steps.lastIndex).apply {
            background = PANEL
            majorTickSpacing = 1
            // The keys belong to the map, also after a drag here.
            isFocusable = false
            getAccessibleContext().accessibleName = name
        }
        private val field = JTextField(7).apply {
            background = FIELD
            foreground = TEXT
            caretColor = TEXT
            border = BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(LINE), BorderFactory.createEmptyBorder(5, 7, 5, 7),
            )
            getAccessibleContext().accessibleName = name
        }
        private var shown = Double.NaN
        private var isShowing = false

        init {
            background = PANEL
            add(JLabel(name).apply { foreground = TEXT }, BorderLayout.NORTH)
            add(slider)
            add(field, BorderLayout.EAST)
            slider.addChangeListener {
                if (isShowing) return@addChangeListener
                field.text = text(steps[slider.value])
                // A new number of symbols takes a moment, so only the last one of a drag counts.
                if (!slider.valueIsAdjusting) set(steps[slider.value])
            }
            field.addActionListener {
                setTyped()
                focusMap()
            }
            field.addFocusListener(object : FocusAdapter() {
                override fun focusLost(event: FocusEvent) = setTyped()
            })
            refresh()
        }

        private fun setTyped() {
            val typed = field.text.trim().toDoubleOrNull()?.takeIf(Double::isFinite)
            if (typed == null) refresh(isForced = true) else if (text(current()) != field.text) set(typed)
        }

        private fun set(value: Double) {
            apply(value.coerceIn(lowest, steps.last()))
            refresh(isForced = true)
        }

        /** Shows the current value, unless someone is about to change it. */
        fun refresh(isForced: Boolean = false) {
            val value = current()
            if (!isForced && (value == shown || field.isFocusOwner || slider.valueIsAdjusting)) return
            shown = value
            isShowing = true
            field.text = text(value)
            slider.value = steps.indices.minBy { abs(ln((steps[it] + 0.01) / (value + 0.01))) }
            isShowing = false
        }

        private fun text(value: Double) = if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
    }

    private companion object {
        val PANEL = Color(0x122835)
        val FIELD = Color(0x0B1A24)
        val LINE = Color(0x37596B)
        val TEXT = Color(0xE4EFF4)
        val MUTED = Color(0xB4CBD6)

        fun Long.grouped() = "%,d".format(Locale.ENGLISH, this)
    }
}
