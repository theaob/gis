package aob.gis.map

import kotlin.math.floor

/**
 * Finds the items worth drawing, so that the graphics card gets thousands of them and not a million.
 *
 * Items far off the screen are left out. If more than [CROWDED] remain, most of them lie under
 * others. Then the area is divided into squares, a quarter of a symbol wide, and only the item on
 * top in each square is kept. Items with a label on the screen, and highlighted ones, always stay.
 *
 * With many items this happens ten times per second, and the work is spread over several frames. In
 * between, the graphics card keeps the items moving.
 */
internal class VisibleItems(private val scene: MapScene) {
    /** The items to draw, from bottom to top. */
    var items = IntArray(0)
        private set
    var count = 0
        private set

    /** Copies of the records of [items], in the layout of [MovingItems.records]. */
    var records = IntArray(0)
        private set

    /** Goes up with every new choice, so that a renderer knows when to upload. */
    var version = 0
        private set

    // The search that is running, if [next] is not negative. It goes from the top item down.
    private var next = -1
    private var found = IntArray(0)
    private var foundCount = 0
    private var taken = ByteArray(0)
    private var usesSquares = false

    /** The screen shows something new, so the search has to end in this frame. */
    private var isUrgent = false
    private var inArea = 0
    private var columns = 0
    private var rows = 0
    private var squaresPerUnit = 0f
    private var originX = 0
    private var originY = 0

    // What the last search was made for.
    private var hasStarted = false
    private var started = 0
    private var capacity = -1
    private var itemsVersion = 0
    private var grid: WorldGrid? = null
    private var centerX = 0.0
    private var centerY = 0.0
    private var metresPerPixel = 0.0
    private var width = 0
    private var height = 0
    private var symbolPixels = 0f

    /** The smallest icon among [items] in the atlas, or 0 if all are arrows. */
    private var smallestIcon = 0
    private var hasArrows = false

    /** Makes the next [refresh] start from nothing. */
    fun invalidate() {
        hasStarted = false
        next = -1
    }

    fun refresh(nowMillis: Int, itemSizePixels: Float, iconScale: Float) {
        symbolPixels = when {
            smallestIcon == 0 -> itemSizePixels
            hasArrows -> minOf(smallestIcon * iconScale, itemSizePixels)
            else -> smallestIcon * iconScale
        }
        val items = scene.items
        val isUsable = hasStarted && capacity == items.capacity && grid === scene.grid && coversScreen()
        isUrgent = !isUsable
        if (isUrgent) {
            start(nowMillis)
            search(items.capacity)
            return
        }
        if (next < 0) {
            val wait = when {
                itemsVersion == items.version -> STILL_MILLIS
                items.capacity <= CROWDED -> 0
                else -> REFRESH_MILLIS
            }
            // The clock may also have been set back.
            val elapsed = nowMillis - started
            if (elapsed in 0 until wait) return
            start(nowMillis)
        }
        search(ITEMS_PER_FRAME)
    }

    /** False if the view has moved so far that items would be missing, or zoomed in on few of them. */
    private fun coversScreen(): Boolean {
        val view = scene.view
        val scale = view.metresPerPixel
        if (scale < metresPerPixel / 2) return false
        val roomX = (width * AREA * metresPerPixel - view.width * scale) / 2
        val roomY = (height * AREA * metresPerPixel - view.height * scale) / 2
        return view.centerX - centerX in -roomX..roomX && view.centerY - centerY in -roomY..roomY
    }

    private fun start(nowMillis: Int) {
        val view = scene.view
        hasStarted = true
        started = nowMillis
        capacity = scene.items.capacity
        itemsVersion = scene.items.version
        grid = scene.grid
        centerX = view.centerX
        centerY = view.centerY
        metresPerPixel = view.metresPerPixel
        width = view.width
        height = view.height
        prepare()
    }

    private fun prepare() {
        val grid = scene.grid
        // Without squares, any size will do to find out what is in the area.
        val squarePixels = if (usesSquares) maxOf(symbolPixels / SQUARES_PER_SYMBOL, SMALLEST_SQUARE) else 16f
        val square = squarePixels * metresPerPixel * grid.unitsPerMetre
        squaresPerUnit = (1 / square).toFloat()
        columns = (width * AREA / squarePixels).toInt() + 3
        rows = (height * AREA / squarePixels).toInt() + 3
        if (usesSquares) {
            if (taken.size < columns * rows) taken = ByteArray(columns * rows) else taken.fill(0, 0, columns * rows)
        }
        // Squares keep their place on the map while it is dragged, or symbols would come and go.
        originX = (floor(grid.toUnitsX(centerX) / square) * square).toLong().toInt()
        originY = (floor(grid.toUnitsY(centerY) / square) * square).toLong().toInt()
        foundCount = 0
        inArea = 0
        next = capacity - 1
        if (next < 0) finish()
    }

    /** Looks at up to [limit] items. */
    private fun search(limit: Int) {
        if (next < 0) return
        val data = scene.items.records
        val labels = scene.labels
        val highlights = scene.highlights?.takeIf { it.count <= MOST_KEPT_HIGHLIGHTS }
        val end = maxOf(next - limit + 1, 0)
        val halfColumns = columns / 2
        val halfRows = rows / 2
        var item = next
        while (item >= end) {
            val record = item * MovingItems.RECORD_SIZE
            if (data[record + MovingItems.COLOR] != 0) {
                val seconds = MovingItems.predictedSeconds(data[record + MovingItems.TIME], started)
                val velocityX = Float.fromBits(data[record + MovingItems.VELOCITY_X])
                val velocityY = Float.fromBits(data[record + MovingItems.VELOCITY_Y])
                // The difference may overflow, which picks the nearest copy of the world.
                val x = ((data[record + MovingItems.X] - originX).toFloat() + velocityX * seconds) * squaresPerUnit + halfColumns
                val y = ((data[record + MovingItems.Y] - originY).toFloat() + velocityY * seconds) * squaresPerUnit + halfRows
                if (x >= 0f && y >= 0f && x < columns && y < rows) {
                    inArea++
                    if (!usesSquares) {
                        if (inArea > CROWDED) {
                            // Only now it turns out to be crowded, so begin again. This is rare.
                            usesSquares = true
                            prepare()
                            search(capacity)
                            return
                        }
                        add(item)
                    } else {
                        val square = y.toInt() * columns + x.toInt()
                        if (taken[square].toInt() == 0) {
                            taken[square] = 1
                            add(item)
                        } else if (labels?.isDrawn(item) == true || highlights?.contains(item) == true) {
                            add(item)
                        }
                    }
                }
            }
            item--
        }
        next = item
        if (next < 0) finish()
    }

    private fun add(item: Int) {
        if (foundCount == found.size) found = found.copyOf(maxOf(256, foundCount * 2))
        found[foundCount++] = item
    }

    private fun finish() {
        // A little less than before, so that the choice does not go back and forth.
        if (usesSquares && inArea < CROWDED * 3 / 4) {
            usesSquares = false
            if (isUrgent) {
                prepare()
                search(capacity)
                return
            }
        }
        measure()
        val old = items
        found.reverse(0, foundCount)
        items = found
        found = old
        count = foundCount
        val size = MovingItems.RECORD_SIZE
        if (records.size < count * size) records = IntArray(items.size * size)
        val data = scene.items.records
        for (i in 0 until count) {
            val from = items[i] * size
            val to = i * size
            for (part in 0 until size) records[to + part] = data[from + part]
        }
        version++
    }

    /** Finds the sizes for the next search. Symbols of a map hardly ever change theirs. */
    private fun measure() {
        val icons = scene.icons
        smallestIcon = 0
        hasArrows = false
        for (i in 0 until foundCount) {
            val icon = scene.items.icon(found[i])
            if (icon == 0 || !icons.isReady(icon)) {
                hasArrows = true
            } else {
                val size = minOf(icons.width(icon), icons.height(icon))
                if (smallestIcon == 0 || size < smallestIcon) smallestIcon = size
            }
        }
    }

    companion object {
        /** Up to this many items near the screen, all of them are drawn. */
        const val CROWDED = 50_000

        private const val ITEMS_PER_FRAME = 200_000
        private const val REFRESH_MILLIS = 100

        /** Items without news still move, and may come on the screen or out from under another one. */
        private const val STILL_MILLIS = 500

        /** Width and height of the area that is searched, in screens. */
        private const val AREA = 1.5f
        private const val SQUARES_PER_SYMBOL = 4

        /** Pixels. Smaller ones would hardly leave anything out. */
        private const val SMALLEST_SQUARE = 2f
        private const val MOST_KEPT_HIGHLIGHTS = 1000
    }
}
