package aob.gis.map

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.round

/** Colours and sizes of labels. Colours are `0xRRGGBB`, sizes are pixels. */
public class LabelStyle(
    public val textRgb: Int = 0xFFFFFF,
    public val backgroundRgb: Int = 0x12283F,
    public val borderRgb: Int = 0x7FA3B5,
    public val padding: Float = 5f,
    public val lineWidth: Float = 1f,
    /** Where a label starts: its top left corner, seen from the symbol, right and down. */
    public val offsetX: Float = 28f,
    public val offsetY: Float = -48f,
    /** Border and line of a label while a user drags it. */
    public val dragRgb: Int = 0xFFFFFF,
)

/** The text of one label, filled in by a [LabelFormatter]. */
public class LabelText internal constructor(style: LabelStyle) {
    internal val lines = ArrayList<String>()
    internal val colors = ArrayList<Int>()

    /** Colours of this label only. They start with the values of the [LabelStyle]. */
    public var textRgb: Int = style.textRgb
    public var backgroundRgb: Int = style.backgroundRgb
    public var borderRgb: Int = style.borderRgb

    /** Adds a line of text. */
    public fun line(text: String, rgb: Int = textRgb) {
        lines += text
        colors += rgb
    }
}

/**
 * Decides what a label shows. Replace it to change the layout, or to show values that are not
 * fields, such as [MovingItems.speed].
 *
 * It is called for a label on the screen when one of its fields changes and when its item moves
 * to a new position. A label without lines is not drawn.
 */
public fun interface LabelFormatter {
    public fun format(item: Int, fields: Map<String, String>, label: LabelText)
}

/**
 * A label for every item, joined to it by a line. A label follows its item, and a user can drag it
 * away to any other place: pass the pointer on to [startDrag], [dragTo] and [endDrag].
 *
 * What a label says comes from fields, any number of names with values, which can change at any
 * time through [set]. A [formatter] turns them into text.
 *
 * Only items that are drawn have a label: on a crowded map, not the ones that lie under others.
 * Labels that would cover another label are left out, unless [avoidOverlap] is off. The ones a
 * user has moved are always drawn. The labels follow [MovingItems.resize]. All calls must come from
 * the thread that draws the map.
 */
public class ItemLabels(
    private val items: MovingItems,
    private val icons: IconAtlas,
    private val font: LabelFont,
    public val style: LabelStyle = LabelStyle(),
) {
    private val glyphs = GlyphCache(font, icons)
    private var fields = arrayOfNulls<LinkedHashMap<String, String>>(items.capacity)
    private var layouts = arrayOfNulls<Layout>(items.capacity)
    private var offsets = FloatArray(items.capacity * 2) { if (it % 2 == 0) style.offsetX else style.offsetY }
    private var flags = ByteArray(items.capacity)

    /** Width and height of labels that are covered by others, so that their text need not be kept. */
    private var hiddenSizes = FloatArray(0)

    /** Shows or hides all labels, without changing [isEnabled]. */
    public var visible: Boolean = true

    /**
     * Leaves out labels that would cover another one. Switch it off to show the labels of all items
     * on the screen, one above the other where they are close together. Only those that can't be
     * seen at all, because others cover them, are then left out.
     */
    public var avoidOverlap: Boolean = true

    /** Zoomed out further than this, only labels that were moved by hand are drawn. */
    public var maxMetresPerPixel: Double = Double.POSITIVE_INFINITY

    /** Shows each field on its own line, unless it is replaced. */
    public var formatter: LabelFormatter = FIELD_LINES
        set(value) {
            field = value
            layouts.fill(null)
            hiddenSizes.fill(0f)
        }

    /** What to draw, laid out as the graphics card reads it. */
    internal var quads = IntArray(0)
        private set
    internal var quadCount = 0
        private set

    /** The item whose label is being dragged, or -1. */
    public var draggedItem: Int = -1
        private set

    /** The label that was dragged last stays above the others. */
    private var topItem = -1

    // Where the pointer is, and where it holds the label, from the top left corner of the label.
    private var pointerX = 0f
    private var pointerY = 0f
    private var gripX = 0f
    private var gripY = 0f
    private var follows = false

    // The last label that was clicked, for a double click.
    private var clickedItem = -1
    private var clickedAt = 0

    // The labels of the last frame, from bottom to top: item, left, top, right, bottom.
    private var drawnItems = IntArray(64)
    private var drawnBoxes = FloatArray(64 * 4)

    /** Number of labels in the last frame. */
    public var drawnCount: Int = 0
        private set

    private var candidates = IntArray(256)
    private var candidatePositions = FloatArray(512)
    private var candidateCount = 0

    /** Places in [candidates] of the labels that were in the last frame. */
    private var staying = IntArray(64)
    private var stayingCount = 0

    /**
     * For each square of the screen, how many squares from there to the right are taken without a
     * gap. 0 is a free square. This way, a look at one square per row tells if a label is hidden.
     */
    private var covered = IntArray(0)

    /** Items with the [MOVED] flag, and some that had it before. */
    private var movedItems = IntArray(8)
    private var movedCount = 0

    /** Items with the [LAID_OUT] flag, whose layouts take memory. */
    private var laidOut = IntArray(64)
    private var laidOutCount = 0

    init {
        items.onResize += ::resize
    }

    private fun resize(capacity: Int) {
        val before = flags.size
        fields = fields.copyOf(capacity)
        layouts = layouts.copyOf(capacity)
        flags = flags.copyOf(capacity)
        offsets = offsets.copyOf(capacity * 2)
        for (item in before until capacity) {
            offsets[2 * item] = style.offsetX
            offsets[2 * item + 1] = style.offsetY
        }
        if (hiddenSizes.isNotEmpty()) hiddenSizes = hiddenSizes.copyOf(capacity * 2)
        // The last frame can have labels of items that are gone.
        drawnCount = 0
        movedCount = keepBelow(capacity, movedItems, movedCount)
        laidOutCount = keepBelow(capacity, laidOut, laidOutCount)
        if (draggedItem >= capacity) endDrag()
        if (topItem >= capacity) topItem = -1
    }

    private fun keepBelow(capacity: Int, items: IntArray, count: Int): Int {
        var kept = 0
        for (i in 0 until count) if (items[i] < capacity) items[kept++] = items[i]
        return kept
    }

    /** Sets a field, or adds it after the existing ones. */
    public fun set(item: Int, name: String, value: String) {
        val values = fields[item] ?: LinkedHashMap<String, String>(4).also { fields[item] = it }
        if (values.put(name, value) != value) refresh(item)
    }

    public fun get(item: Int, name: String): String? = fields[item]?.get(name)

    public fun remove(item: Int, name: String) {
        if (fields[item]?.remove(name) != null) refresh(item)
    }

    /** Removes all fields. */
    public fun clear(item: Int) {
        fields[item] = null
        refresh(item)
    }

    /** Calls the [formatter] again, when it uses something that the map doesn't know about. */
    public fun refresh(item: Int) {
        layouts[item] = null
        if (hiddenSizes.isNotEmpty()) hiddenSizes[2 * item] = 0f
    }

    /** Switches the label of one item on or off. All are on at first. */
    public fun setEnabled(item: Int, enabled: Boolean): Unit = setFlag(item, DISABLED, !enabled)
    public fun isEnabled(item: Int): Boolean = !hasFlag(item, DISABLED)

    /** Moves a label by this many pixels, right and down. From then on it is always drawn. */
    public fun move(item: Int, deltaX: Float, deltaY: Float) {
        offsets[2 * item] += deltaX
        offsets[2 * item + 1] += deltaY
        markMoved(item)
    }

    private fun markMoved(item: Int) {
        if (hasFlag(item, MOVED)) return
        setFlag(item, MOVED, true)
        for (i in 0 until movedCount) if (movedItems[i] == item) return
        if (movedCount == movedItems.size) movedItems = movedItems.copyOf(movedCount * 2)
        movedItems[movedCount++] = item
    }

    /**
     * Takes hold of the label at a pixel and returns its item, or -1 if there is none. The label
     * stays where it is until [dragTo], so a click does not move it.
     *
     * @param radius how far from the label the pointer may be. A finger needs about 12 pixels, times
     * the pixel ratio of the screen.
     */
    public fun startDrag(pixelX: Float, pixelY: Float, radius: Float = 0f): Int {
        endDrag()
        val index = drawnAt(pixelX, pixelY, radius)
        if (index < 0) return -1
        draggedItem = drawnItems[index]
        topItem = draggedItem
        gripX = pixelX - drawnBoxes[4 * index]
        gripY = pixelY - drawnBoxes[4 * index + 1]
        return draggedItem
    }

    /**
     * Moves the label that [startDrag] took hold of. It stays under the pointer until [endDrag],
     * even while its item moves on. From then on it is always drawn, as after [move].
     */
    public fun dragTo(pixelX: Float, pixelY: Float) {
        if (draggedItem < 0) return
        pointerX = pixelX
        pointerY = pixelY
        follows = true
        markMoved(draggedItem)
    }

    /** Lets go of the label. It follows its item again, at its new distance. */
    public fun endDrag() {
        draggedItem = -1
        follows = false
    }

    /**
     * Ends a drag, and puts the label back in its first place if this was the second click on it in
     * a short time. Returns true if it did. A click is a [startDrag] without a [dragTo].
     *
     * @param nowMillis the time, on any clock that keeps counting.
     */
    public fun endDrag(nowMillis: Int): Boolean {
        val item = if (follows) -1 else draggedItem
        endDrag()
        val isSecond = item >= 0 && item == clickedItem && nowMillis - clickedAt in 0..DOUBLE_CLICK_MILLIS
        clickedItem = if (isSecond) -1 else item
        clickedAt = nowMillis
        if (!isSecond || !isMoved(item)) return false
        resetPosition(item)
        return true
    }

    /** Puts a moved label back in its first place. */
    public fun resetPosition(item: Int) {
        offsets[2 * item] = style.offsetX
        offsets[2 * item + 1] = style.offsetY
        setFlag(item, MOVED, false)
    }

    public fun isMoved(item: Int): Boolean = hasFlag(item, MOVED)

    /**
     * Returns the item whose label is at this pixel in the last frame, or -1. With a [radius], it is
     * the nearest label within that many pixels.
     */
    public fun itemAt(pixelX: Float, pixelY: Float, radius: Float = 0f): Int {
        val index = drawnAt(pixelX, pixelY, radius)
        return if (index < 0) -1 else drawnItems[index]
    }

    private fun drawnAt(pixelX: Float, pixelY: Float, radius: Float): Int {
        var nearest = -1
        var limit = radius
        for (i in drawnCount - 1 downTo 0) {
            val left = drawnBoxes[4 * i]
            val top = drawnBoxes[4 * i + 1]
            val right = drawnBoxes[4 * i + 2]
            val bottom = drawnBoxes[4 * i + 3]
            if (pixelX >= left && pixelY >= top && pixelX < right && pixelY < bottom) return i
            val distance = hypot(pixelX - pixelX.coerceIn(left, right), pixelY - pixelY.coerceIn(top, bottom))
            if (distance < limit) {
                limit = distance
                nearest = i
            }
        }
        return nearest
    }

    /** True if the label of an item was in the last frame. */
    internal fun isDrawn(item: Int): Boolean = hasFlag(item, DRAWN)

    /** Lays out the labels of one frame, after [MapScene.refreshItems]. */
    internal fun build(scene: MapScene, nowMillis: Int, itemSizePixels: Float, iconScale: Float) {
        quadCount = 0
        candidateCount = 0
        stayingCount = 0
        val placement = ScreenPlacement(scene, nowMillis)
        val moved = if (visible) findMoved(placement) else 0
        if (visible && scene.view.metresPerPixel <= maxMetresPerPixel) findOthers(scene, placement)
        forgetOthers()
        drawnCount = 0
        if (!visible) return
        val view = scene.view
        val columns = view.width / CELL + 1
        val rows = view.height / CELL + 1
        if (covered.size != columns * rows) covered = IntArray(columns * rows) else covered.fill(0)
        if (!avoidOverlap && hiddenSizes.isEmpty()) hiddenSizes = FloatArray(items.capacity * 2)

        // The label that was dragged last comes first, then the other moved ones. Then the ones that
        // were drawn before, so that labels don't take turns while their items move. If all are
        // shown, they keep the order of the items.
        for (i in 0 until moved) if (candidates[i] == topItem) placeCandidate(i, true, view)
        for (i in 0 until moved) placeCandidate(i, true, view)
        for (i in 0 until stayingCount) placeCandidate(staying[i], false, view)
        for (i in moved until candidateCount) placeCandidate(i, false, view)
        // Drawn from bottom to top, so that the most important labels end up above the others.
        for (i in 0 until drawnCount / 2) swapDrawn(i, drawnCount - 1 - i)
        for (i in 0 until drawnCount) addQuads(i, view, itemSizePixels, iconScale)
    }

    /** Places a label, unless it already had its turn. */
    private fun placeCandidate(index: Int, moved: Boolean, view: MapView) {
        val item = candidates[index]
        if (item < 0) return
        candidates[index] = -1
        val isPlaced = place(item, candidatePositions[2 * index], candidatePositions[2 * index + 1], moved, view)
        if (isPlaced != hasFlag(item, DRAWN)) setFlag(item, DRAWN, isPlaced)
    }

    /** Adds the labels that a user has moved to the candidates, and returns their number. */
    private fun findMoved(placement: ScreenPlacement): Int {
        var kept = 0
        for (i in 0 until movedCount) {
            val item = movedItems[i]
            if (!hasFlag(item, MOVED)) continue
            movedItems[kept++] = item
            // A label that was dragged far away can be on the screen without its item.
            if (canHaveLabel(item) && placement.locate(item, Float.POSITIVE_INFINITY)) addCandidate(item, placement)
        }
        movedCount = kept
        return candidateCount
    }

    /** Adds the labels of all other items that are drawn. */
    private fun findOthers(scene: MapScene, placement: ScreenPlacement) {
        val clustering = scene.clustering
        val drawn = clustering?.singles ?: scene.visibleItems.items
        val count = clustering?.singleCount ?: scene.visibleItems.count
        // The copies are next to each other, which matters for a hundred thousand of them.
        val records = clustering?.singleRecords ?: scene.visibleItems.records
        for (i in 0 until count) {
            val item = drawn[i]
            if (!placement.locateRecord(records, i * MovingItems.RECORD_SIZE, 0f)) continue
            if (hasFlag(item, MOVED) || !canHaveLabel(item)) continue
            if (avoidOverlap && hasFlag(item, DRAWN)) {
                if (stayingCount == staying.size) staying = staying.copyOf(stayingCount * 2)
                staying[stayingCount++] = candidateCount
            }
            addCandidate(item, placement)
        }
    }

    private fun canHaveLabel(item: Int) =
        !hasFlag(item, DISABLED) && (formatter !== FIELD_LINES || fields[item] != null)

    private fun addCandidate(item: Int, placement: ScreenPlacement) {
        if (candidateCount == candidates.size) {
            candidates = candidates.copyOf(candidateCount * 2)
            candidatePositions = candidatePositions.copyOf(candidateCount * 4)
        }
        if (hasFlag(item, DRAWN or LAID_OUT)) setFlag(item, CANDIDATE, true)
        candidates[candidateCount] = item
        candidatePositions[2 * candidateCount] = placement.x
        candidatePositions[2 * candidateCount + 1] = placement.y
        candidateCount++
    }

    /** Lets go of the last frame's labels that are not candidates for this one. */
    private fun forgetOthers() {
        for (i in 0 until drawnCount) {
            if (!hasFlag(drawnItems[i], CANDIDATE)) setFlag(drawnItems[i], DRAWN, false)
        }
        var kept = 0
        for (i in 0 until laidOutCount) {
            val item = laidOut[i]
            if (hasFlag(item, CANDIDATE)) {
                laidOut[kept++] = item
            } else {
                layouts[item] = null
                setFlag(item, LAID_OUT, false)
            }
        }
        laidOutCount = kept
        for (i in 0 until drawnCount) setFlag(drawnItems[i], CANDIDATE, false)
        for (i in 0 until laidOutCount) setFlag(laidOut[i], CANDIDATE, false)
    }

    /** Finds room for a label. Returns false if it is empty, has no room or can't be seen. */
    private fun place(item: Int, x: Float, y: Float, moved: Boolean, view: MapView): Boolean {
        val columns = view.width / CELL + 1
        val rows = view.height / CELL + 1
        if (follows && item == draggedItem) {
            offsets[2 * item] = pointerX - gripX - x
            offsets[2 * item + 1] = pointerY - gripY - y
        }
        // In the browser, floor is one instruction and round is not.
        val left = floor(x + (if (moved) offsets[2 * item] else style.offsetX) + 0.5f)
        val top = floor(y + (if (moved) offsets[2 * item + 1] else style.offsetY) + 0.5f)
        val checks = avoidOverlap && !moved
        // Most labels of a crowded map stop here, before any text is made: even one line is this large.
        val leastRight = left + 2 * style.padding
        val leastBottom = top + font.lineHeight + 2 * style.padding
        if (checks && isCovered(left, top, leastRight, leastBottom, columns, rows)) return false
        val showsAll = !avoidOverlap && !moved
        if (showsAll && hiddenSizes[2 * item] > 0) {
            // It was covered before. A new position hardly changes its size, so the old one will do.
            if (isHidden(left, top, left + hiddenSizes[2 * item], top + hiddenSizes[2 * item + 1], view)) return false
            hiddenSizes[2 * item] = 0f
        }
        val layout = layout(item)
        if (layout.lineCount == 0) return false
        val right = left + layout.width
        val bottom = top + layout.height
        if (checks && isCovered(left, top, right, bottom, columns, rows)) return false
        if (right <= 0 || bottom <= 0 || left >= view.width || top >= view.height) return false
        if (showsAll && isHidden(left, top, right, bottom, view)) {
            hiddenSizes[2 * item] = layout.width
            hiddenSizes[2 * item + 1] = layout.height
            layouts[item] = null
            return false
        }
        if (avoidOverlap) cover(left, top, right, bottom, columns, rows) else hideBelow(left, top, right, bottom, view)
        if (drawnCount == drawnItems.size) {
            drawnItems = drawnItems.copyOf(drawnCount * 2)
            drawnBoxes = drawnBoxes.copyOf(drawnCount * 8)
        }
        drawnItems[drawnCount] = item
        drawnBoxes[4 * drawnCount] = left
        drawnBoxes[4 * drawnCount + 1] = top
        drawnBoxes[4 * drawnCount + 2] = right
        drawnBoxes[4 * drawnCount + 3] = bottom
        drawnCount++
        return true
    }

    private fun layout(item: Int): Layout {
        val time = items.records[item * MovingItems.RECORD_SIZE + MovingItems.TIME]
        layouts[item]?.let { if (it.time == time) return it }
        val text = LabelText(style)
        formatter.format(item, fields[item] ?: emptyMap(), text)
        if (!hasFlag(item, LAID_OUT)) {
            setFlag(item, LAID_OUT, true)
            if (laidOutCount == laidOut.size) laidOut = laidOut.copyOf(laidOutCount * 2)
            laidOut[laidOutCount++] = item
        }
        return Layout(text, time).also { layouts[item] = it }
    }

    /** The size of a label and its characters, ready to draw at any place. */
    private inner class Layout(text: LabelText, val time: Int) {
        val lineCount = text.lines.size
        val backgroundColor = toColor(text.backgroundRgb)
        val borderColor = toColor(text.borderRgb)
        val width: Float
        val height: Float = lineCount * font.lineHeight + 2 * style.padding

        // Of each character: icon, left and baseline from the top left corner, colour.
        var characterCount = 0
        var characterIcons = IntArray(32)
        var characterColors = IntArray(32)
        var characterPositions = FloatArray(64)

        init {
            var widest = 0f
            for (i in 0 until lineCount) {
                val baseline = round(style.padding + i * font.lineHeight + font.ascent)
                val color = toColor(text.colors[i])
                var pen = 0f
                forEachCodePoint(text.lines[i]) { codePoint ->
                    val glyph = glyphs.get(codePoint)
                    if (glyph.icon != 0) add(glyph.icon, round(style.padding + pen), baseline, color)
                    pen += glyph.advance
                }
                widest = maxOf(widest, pen)
            }
            width = round(widest + 2 * style.padding)
        }

        private fun add(icon: Int, x: Float, baseline: Float, color: Int) {
            if (characterCount == characterIcons.size) {
                characterIcons = characterIcons.copyOf(characterCount * 2)
                characterColors = characterColors.copyOf(characterCount * 2)
                characterPositions = characterPositions.copyOf(characterCount * 4)
            }
            characterIcons[characterCount] = icon
            characterColors[characterCount] = color
            characterPositions[2 * characterCount] = x
            characterPositions[2 * characterCount + 1] = baseline
            characterCount++
        }
    }

    private fun addQuads(index: Int, view: MapView, itemSize: Float, iconScale: Float) {
        val item = drawnItems[index]
        val layout = layouts[item] ?: return
        val left = drawnBoxes[4 * index]
        val top = drawnBoxes[4 * index + 1]
        val right = drawnBoxes[4 * index + 2]
        val bottom = drawnBoxes[4 * index + 3]
        val halfWidth = view.width / 2f
        val halfHeight = view.height / 2f

        fun rectangle(left: Float, top: Float, right: Float, bottom: Float, icon: Int, color: Int) = addQuad(
            left - halfWidth, halfHeight - bottom, right - left, 0f, 0f, bottom - top, icon, color,
        )

        // The line runs from the edge of the symbol to the nearest point of the label.
        val x = drawnAnchors(index, 0)
        val y = drawnAnchors(index, 1)
        val nearX = x.coerceIn(left, right)
        val nearY = y.coerceIn(top, bottom)
        val length = hypot(nearX - x, nearY - y)
        val isDragged = item == draggedItem
        val borderColor = if (isDragged) toColor(style.dragRgb) else layout.borderColor
        val lineWidth = if (isDragged) 2 * style.lineWidth else style.lineWidth
        val icon = items.records[item * MovingItems.RECORD_SIZE + MovingItems.ICON]
        val gap = if (icon != 0 && icons.isReady(icon)) {
            maxOf(icons.width(icon), icons.height(icon)) / 2f * iconScale
        } else {
            itemSize / 2
        }
        if (length > gap) {
            val directionX = (nearX - x) / length
            val directionY = (nearY - y) / length
            val startX = x + directionX * gap
            val startY = y + directionY * gap
            val sideX = -directionY * lineWidth
            val sideY = directionX * lineWidth
            addQuad(
                startX - sideX / 2 - halfWidth, halfHeight - (startY - sideY / 2),
                nearX - startX, startY - nearY, sideX, -sideY, 0, borderColor,
            )
        }
        rectangle(left, top, right, bottom, 0, borderColor)
        val inset = lineWidth
        rectangle(left + inset, top + inset, right - inset, bottom - inset, 0, layout.backgroundColor)
        for (i in 0 until layout.characterCount) {
            val glyph = layout.characterIcons[i]
            val glyphLeft = left + layout.characterPositions[2 * i] - icons.centerX(glyph)
            val glyphTop = top + layout.characterPositions[2 * i + 1] - icons.centerY(glyph)
            rectangle(
                glyphLeft, glyphTop, glyphLeft + icons.width(glyph), glyphTop + icons.height(glyph),
                glyph, layout.characterColors[i],
            )
        }
    }

    /** Position of the item that belongs to a drawn label. The label is always at its offset. */
    private fun drawnAnchors(index: Int, axis: Int): Float =
        drawnBoxes[4 * index + axis] - offsets[2 * drawnItems[index] + axis]

    private fun addQuad(
        x: Float, y: Float, alongX: Float, alongY: Float, upX: Float, upY: Float, icon: Int, color: Int,
    ) {
        if ((quadCount + 1) * QUAD_SIZE > quads.size) quads = quads.copyOf(maxOf(quads.size * 2, 256 * QUAD_SIZE))
        val at = quadCount++ * QUAD_SIZE
        quads[at] = x.toRawBits()
        quads[at + 1] = y.toRawBits()
        quads[at + 2] = alongX.toRawBits()
        quads[at + 3] = alongY.toRawBits()
        quads[at + 4] = upX.toRawBits()
        quads[at + 5] = upY.toRawBits()
        quads[at + 6] = icon
        quads[at + 7] = color
    }

    private fun swapDrawn(a: Int, b: Int) {
        drawnItems[a] = drawnItems[b].also { drawnItems[b] = drawnItems[a] }
        for (i in 0 until 4) {
            drawnBoxes[4 * a + i] = drawnBoxes[4 * b + i].also { drawnBoxes[4 * b + i] = drawnBoxes[4 * a + i] }
        }
    }

    private fun isCovered(left: Float, top: Float, right: Float, bottom: Float, columns: Int, rows: Int): Boolean {
        for (row in cell(top, rows)..cell(bottom, rows)) {
            for (column in cell(left, columns)..cell(right, columns)) {
                if (covered[row * columns + column] > 0) return true
            }
        }
        return false
    }

    private fun cover(left: Float, top: Float, right: Float, bottom: Float, columns: Int, rows: Int) {
        for (row in cell(top, rows)..cell(bottom, rows)) {
            coverRow(row, cell(left, columns), cell(right, columns) + 1, columns)
        }
    }

    /** True if nothing of a label can be seen, because every square it touches is full. */
    private fun isHidden(left: Float, top: Float, right: Float, bottom: Float, view: MapView): Boolean {
        val columns = view.width / CELL + 1
        val rows = view.height / CELL + 1
        val firstColumn = cell(left, columns)
        val lastColumn = cell(minOf(right, view.width.toFloat()) - 1, columns)
        for (row in cell(top, rows)..cell(minOf(bottom, view.height.toFloat()) - 1, rows)) {
            if (covered[row * columns + firstColumn] <= lastColumn - firstColumn) return false
        }
        return true
    }

    /** Marks only the squares that a label fills completely, as far as they are on the screen. */
    private fun hideBelow(left: Float, top: Float, right: Float, bottom: Float, view: MapView) {
        val columns = view.width / CELL + 1
        val firstColumn = ceil(maxOf(left, 0f) / CELL).toInt()
        val endColumn = if (right >= view.width) columns else (right / CELL).toInt()
        val firstRow = ceil(maxOf(top, 0f) / CELL).toInt()
        val endRow = if (bottom >= view.height) view.height / CELL + 1 else (bottom / CELL).toInt()
        if (firstColumn >= endColumn) return
        for (row in firstRow until endRow) coverRow(row, firstColumn, endColumn, columns)
    }

    private fun coverRow(row: Int, from: Int, to: Int, columns: Int) {
        val start = row * columns
        var run = if (to < columns) covered[start + to] else 0
        var column = to - 1
        // The squares further left that lead up to this place have a longer way now.
        while (column >= 0 && (column >= from || covered[start + column] > 0)) covered[start + column--] = ++run
    }

    private fun cell(pixel: Float, count: Int) = (pixel / CELL).toInt().coerceIn(0, count - 1)

    private fun hasFlag(item: Int, flag: Int) = flags[item].toInt() and flag != 0

    private fun setFlag(item: Int, flag: Int, on: Boolean) {
        val old = flags[item].toInt()
        flags[item] = (if (on) old or flag else old and flag.inv()).toByte()
    }

    internal companion object {
        /** Origin, two edges (all `x, y` in pixels from the centre, up is positive), icon, colour. */
        const val QUAD_SIZE = 8

        /** Overlaps are found on a grid of squares of this many pixels. */
        private const val CELL = 8
        private const val DOUBLE_CLICK_MILLIS = 400
        private const val DISABLED = 1
        private const val MOVED = 2
        private const val DRAWN = 4

        /** Has a layout in [layouts], or had one that has to be made again. */
        private const val LAID_OUT = 8

        /** Set only while a frame begins, and only for items with one of the last two flags. */
        private const val CANDIDATE = 16

        private val FIELD_LINES = LabelFormatter { _, fields, label ->
            for ((name, value) in fields) label.line("$name $value")
        }

        /** Red first in memory, and opaque. */
        private fun toColor(rgb: Int): Int =
            (0xFF shl 24) or ((rgb and 0xFF) shl 16) or (rgb and 0xFF00) or ((rgb shr 16) and 0xFF)

    }
}
