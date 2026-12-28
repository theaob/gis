package aob.gis.map

import kotlin.math.ceil

/**
 * Tells which symbols lie completely under others, so that they need not be drawn. Without it, a crowded
 * map draws each pixel dozens of times, which is too much for a phone.
 *
 * Give it the items from the top one down. It divides the screen and some room around it into small
 * squares, and remembers which of them are full.
 *
 * @param area width and height of the room, in screens.
 */
internal class CoveredScreen(private val scene: MapScene, private val area: Float) {
    private var full = ByteArray(0)
    private var columns = 0
    private var rows = 0
    private var squarePixels = 1f
    private var left = 0f
    private var top = 0f
    private var place: ScreenPlacement? = null

    /**
     * For each row of an icon's picture, and the rows below it that can touch the same squares: from where to
     * where anything can be seen, and from where to where all of them are solid. In squares, for this [step].
     */
    private val outlines = ArrayList<FloatArray?>()

    /** Pixels of a picture in a square. */
    private var step = 0f

    /** Forgets everything. @param symbolPixels size of the smallest symbol. */
    fun clear(nowMillis: Int, symbolPixels: Float, iconScale: Float) {
        val view = scene.view
        squarePixels = maxOf(symbolPixels / SQUARES_PER_SYMBOL, SMALLEST_SQUARE)
        left = -view.width * (area - 1) / 2
        top = -view.height * (area - 1) / 2
        columns = ceil(view.width * area / squarePixels).toInt()
        rows = ceil(view.height * area / squarePixels).toInt()
        if (full.size < columns * rows) full = ByteArray(columns * rows) else full.fill(0, 0, columns * rows)
        if (step != squarePixels / iconScale) {
            step = squarePixels / iconScale
            outlines.clear()
        }
        place = ScreenPlacement(scene, nowMillis)
    }

    /** Returns true if nothing of an item's symbol can be seen. If not, the symbol covers what is below it from now on. */
    fun hides(records: IntArray, record: Int): Boolean {
        val place = place ?: return false
        val icon = records[record + MovingItems.ICON]
        val icons = scene.icons
        // Arrows are too small and pointed to cover anything.
        if (icon == 0 || !icons.isReady(icon)) return false
        if (!place.locateRecord(records, record, Float.POSITIVE_INFINITY)) return false
        val pictureLeft = (place.x - left) / squarePixels - icons.centerX(icon) / step
        val pictureTop = (place.y - top) / squarePixels - icons.centerY(icon) / step
        val height = icons.height(icon)
        // Nothing is known about what lies outside.
        if (!(pictureLeft >= 0 && pictureTop >= 0)) return false
        if (!(pictureLeft + icons.width(icon) / step < columns && pictureTop + height / step < rows)) return false
        val outline = outlineOf(icon)
        val firstRow = pictureTop.toInt()
        val lastRow = (pictureTop + height / step).toInt()
        var isHidden = true
        for (row in firstRow..lastRow) {
            val at = 4 * minOf(maxOf(((row - pictureTop) * step).toInt(), 0), height - 1)
            val seenFrom = outline[at]
            val seenTo = outline[at + 1]
            if (seenFrom >= seenTo) continue
            val start = row * columns
            for (square in start + (pictureLeft + seenFrom).toInt()..start + (pictureLeft + seenTo).toInt()) {
                if (full[square].toInt() == 0) {
                    isHidden = false
                    break
                }
            }
            if (!isHidden) break
        }
        if (isHidden) return true
        // Only squares that are covered as a whole.
        for (row in ceil(pictureTop).toInt() until lastRow) {
            val at = 4 * ((row - pictureTop) * step).toInt()
            val solidFrom = outline[at + 2]
            val solidTo = outline[at + 3]
            if (solidFrom >= solidTo) continue
            val first = row * columns + ceil(pictureLeft + solidFrom).toInt()
            val end = row * columns + (pictureLeft + solidTo).toInt()
            if (first < end) full.fill(1, first, end)
        }
        return false
    }

    private fun outlineOf(icon: Int): FloatArray {
        while (outlines.size <= icon) outlines += null
        return outlines[icon] ?: findOutline(scene.icons, icon).also { outlines[icon] = it }
    }

    private fun findOutline(icons: IconAtlas, icon: Int): FloatArray {
        val width = icons.width(icon)
        val height = icons.height(icon)
        val rows = IntArray(height * 4)
        for (row in 0 until height) {
            val start = (icons.top(icon) + row) * IconAtlas.WIDTH + icons.left(icon)
            fun alpha(column: Int) = icons.pixels[start + column] ushr 24
            var from = 0
            while (from < width && alpha(from) == 0) from++
            var to = width
            while (to > from && alpha(to - 1) == 0) to--
            var solidFrom = width / 2
            while (solidFrom > 0 && alpha(solidFrom - 1) >= SOLID) solidFrom--
            var solidTo = width / 2
            while (solidTo < width && alpha(solidTo) >= SOLID) solidTo++
            rows[4 * row] = from
            rows[4 * row + 1] = to
            rows[4 * row + 2] = solidFrom
            rows[4 * row + 3] = solidTo
        }
        val result = FloatArray(height * 4)
        for (row in 0 until height) {
            var seenFrom = width
            var seenTo = 0
            var solidFrom = 0
            var solidTo = width
            for (at in row..minOf(row + step.toInt() + 1, height - 1)) {
                // Rows without anything have no place.
                if (rows[4 * at] < rows[4 * at + 1]) {
                    seenFrom = minOf(seenFrom, rows[4 * at])
                    seenTo = maxOf(seenTo, rows[4 * at + 1])
                }
                solidFrom = maxOf(solidFrom, rows[4 * at + 2])
                solidTo = minOf(solidTo, rows[4 * at + 3])
            }
            result[4 * row] = seenFrom / step
            result[4 * row + 1] = seenTo / step
            result[4 * row + 2] = solidFrom / step
            result[4 * row + 3] = solidTo / step
        }
        return result
    }

    private companion object {
        const val SQUARES_PER_SYMBOL = 10
        const val SOLID = 250

        /** Pixels. */
        const val SMALLEST_SQUARE = 2f
    }
}
