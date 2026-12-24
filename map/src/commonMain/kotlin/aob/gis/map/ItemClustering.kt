package aob.gis.map

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin

/**
 * Groups items that are close together on the screen, and shows each group as one round marker with
 * the number of items in it. Set it as [MapScene.clustering] to turn grouping on.
 *
 * The ring of a marker shows how much of the group has each item colour, so if colour stands for
 * friend or foe, a mixed group is easy to see.
 *
 * Groups are made again a few times per second and when the view changes enough. In between, a
 * marker moves with the average speed of its items. An object belongs to one scene, and all calls
 * must come from the thread that draws the map.
 *
 * @param spacingPixels smallest distance between the middles of two markers. It also sets their
 * size. On a dense screen, multiply it by the pixel ratio.
 * @param minimumItems smallest number of items that becomes a group.
 * @param minimumMetresPerPixel zoomed in closer than this, every item is shown by itself. Without
 * such a limit, vehicles parked side by side could never be told apart.
 * @param refreshMillis time between two groupings while the view stands still.
 * @param keepSingle returns true for an item that must always be shown by itself, such as the
 * selected one. It is called for every item at each grouping, so it has to be fast.
 */
public class ItemClustering(
    public val spacingPixels: Float = 56f,
    public val minimumItems: Int = 2,
    public val minimumMetresPerPixel: Double = 1.0,
    public val refreshMillis: Int = 250,
    private val keepSingle: ((item: Int) -> Boolean)? = null,
) {
    init {
        require(spacingPixels >= 8f) { "spacingPixels must be at least 8" }
        require(minimumItems >= 2) { "minimumItems must be at least 2" }
    }

    /*
     * The method: a grid of square cells, fixed to the map, covers the screen and a margin around
     * it. Every item adds itself to its cell. Then the fullest cell becomes a group and takes in
     * those of its eight neighbours whose middle is too close, then the next fullest that is left,
     * and so on. A cell is a power of two in grid units, so finding the cell of an item is a shift,
     * and the groups stay the same while the map is panned.
     */
    private var shift = -1
    private var firstColumn = 0
    private var firstRow = 0
    private var columns = 0
    private var rows = 0

    /** Keeps the bits of a column difference that wrap it around the world, or all if it does not wrap. */
    private var columnMask = -1

    /** Per item: its cell, or [NOT_ON_SCREEN], or [ALWAYS_SINGLE]. */
    private var itemCells = IntArray(0)

    // Per cell. Positions are measured from the corner of the cell.
    private var cellCounts = IntArray(0)
    private var cellSums = DoubleArray(0)
    private var cellColors = IntArray(0)

    /** The group that a cell went to, or [UNDECIDED] or [TOO_FEW]. */
    private var cellGroups = IntArray(0)
    private var cellLeads = BooleanArray(0)
    private var previousLeads = BooleanArray(0)
    private var order = LongArray(0)

    private val palette = IntArray(COLORS)
    private var paletteSize = 0

    private var grid: WorldGrid? = null
    private var view: MapView? = null
    private var lastRefresh = 0
    private var areaMinX = 0.0
    private var areaMaxX = 0.0
    private var areaMinY = 0.0
    private var areaMaxY = 0.0

    /** Items on or near the screen that are not in a group. */
    internal var singles = IntArray(0)
        private set
    internal var singleCount = 0
        private set

    /** Copies of the records of [singles], in the layout of [MovingItems.records]. */
    internal var singleRecords = IntArray(0)
        private set

    /** Position, speed and time of each group, laid out like the start of an item's record. */
    internal var groupRecords = IntArray(0)
        private set
    private var groupCounts = IntArray(0)
    private var groupColors = IntArray(0)

    /** Goes up with every grouping, so that a renderer knows when to upload. */
    internal var version = 0
        private set

    /** Number of groups on or near the screen. Groups are numbered from 0 until the next frame. */
    public var groupCount: Int = 0
        private set

    /** How many items a group has. */
    public fun itemCount(group: Int): Int = groupCounts[group]

    /** The number to show on a marker: exact up to 9,999, then in thousands, rounded down. */
    public fun label(group: Int): String {
        val items = groupCounts[group]
        return if (items < 10_000) items.toString() else "${items / 1000}k"
    }

    /** Radius of the marker in pixels. It grows slowly with the number of items. */
    public fun radiusPixels(group: Int): Float =
        spacingPixels * (0.25f + 0.0625f * log10(groupCounts[group].toFloat())).coerceAtMost(0.5f)

    /**
     * Calls [action] with each item colour in a group (`0xRRGGBB`) and the number of items that
     * have it, always in the same order. From the ninth colour on, items count as grey.
     */
    public fun forEachColor(group: Int, action: (rgb: Int, items: Int) -> Unit) {
        for (color in 0 until COLORS) {
            val items = groupColors[group * COLORS + color]
            if (items > 0) action(if (color == OTHER) OTHER_RGB else palette[color], items)
        }
    }

    /** The items in a group. This looks through all items, so use it for a click, not a frame. */
    public fun items(group: Int): IntArray {
        val result = IntArray(groupCounts[group])
        var size = 0
        for (item in itemCells.indices) if (groupOf(item) == group) result[size++] = item
        return result
    }

    /** The group that shows an item, or -1 if the item is shown by itself, hidden or far away. */
    public fun groupOf(item: Int): Int {
        if (item >= itemCells.size || itemCells[item] < 0) return -1
        return maxOf(cellGroups[itemCells[item]], -1)
    }

    /** The group whose marker covers a pixel, or -1. */
    public fun groupAt(pixelX: Double, pixelY: Double, nowMillis: Int): Int {
        // Later markers are drawn over earlier ones.
        for (group in groupCount - 1 downTo 0) {
            val distance = hypot(screenX(group, nowMillis) - pixelX, screenY(group, nowMillis) - pixelY)
            if (distance <= radiusPixels(group)) return group
        }
        return -1
    }

    /**
     * Where the middle of a marker is on the screen, in pixels from the left, or `NaN` if it is on the
     * far side of the globe.
     */
    public fun screenX(group: Int, nowMillis: Int): Double {
        val view = view ?: return Double.NaN
        val grid = grid ?: return Double.NaN
        if (view.isGlobe) return onGlobe(view, grid, group, nowMillis)?.let { view.width / 2.0 + it.x } ?: Double.NaN
        val center = grid.toUnitsX(view.centerX)
        val whole = floor(center)
        val units = (groupRecords[group * MovingItems.RECORD_SIZE + MovingItems.X] - whole.toLong().toInt()) -
            (center - whole) + travelled(group, MovingItems.VELOCITY_X, nowMillis)
        return view.width / 2.0 + units / (view.metresPerPixel * grid.unitsPerMetre)
    }

    /** Where the middle of a marker is on the screen, in pixels from the top, or `NaN`. */
    public fun screenY(group: Int, nowMillis: Int): Double {
        val view = view ?: return Double.NaN
        val grid = grid ?: return Double.NaN
        if (view.isGlobe) return onGlobe(view, grid, group, nowMillis)?.let { view.height / 2.0 - it.y } ?: Double.NaN
        val units = groupRecords[group * MovingItems.RECORD_SIZE + MovingItems.Y] - grid.toUnitsY(view.centerY) +
            travelled(group, MovingItems.VELOCITY_Y, nowMillis)
        return view.height / 2.0 - units / (view.metresPerPixel * grid.unitsPerMetre)
    }

    private fun onGlobe(view: MapView, grid: WorldGrid, group: Int, nowMillis: Int): GlobeCamera? {
        val record = group * MovingItems.RECORD_SIZE
        val center = grid.toUnitsX(view.centerX)
        val whole = floor(center)
        val camera = GlobeCamera(view)
        val isSeen = camera.locateUnits(
            (groupRecords[record + MovingItems.X] - whole.toLong().toInt()) - (center - whole) +
                travelled(group, MovingItems.VELOCITY_X, nowMillis),
            groupRecords[record + MovingItems.Y] - grid.toUnitsY(view.centerY) +
                travelled(group, MovingItems.VELOCITY_Y, nowMillis),
        )
        return if (isSeen) camera else null
    }

    private fun travelled(group: Int, velocity: Int, nowMillis: Int): Double {
        val seconds = ((nowMillis - lastRefresh) * 0.001f).coerceIn(0f, MovingItems.MAX_PREDICTION_SECONDS)
        return Float.fromBits(groupRecords[group * MovingItems.RECORD_SIZE + velocity]).toDouble() * seconds
    }

    /** Groups the items again if it is time to, or if the view shows something new. */
    internal fun refresh(items: MovingItems, view: MapView, grid: WorldGrid, nowMillis: Int) {
        val scale = view.metresPerPixel * grid.unitsPerMetre
        val nextShift = if (view.metresPerPixel < minimumMetresPerPixel) NO_GROUPS else shiftFor(spacingPixels * scale)
        val centerX = grid.toUnitsX(view.centerX)
        val centerY = grid.toUnitsY(view.centerY)
        var halfWidth = view.width / 2.0 * scale
        var halfHeight = view.height / 2.0 * scale
        if (view.isGlobe) {
            val reach = view.globeReach
            val latitude = centerY * GlobeCamera.RADIANS_PER_UNIT
            val reachesPole = abs(latitude) + reach >= PI / 2
            halfHeight = reach / GlobeCamera.RADIANS_PER_UNIT
            halfWidth = (if (reachesPole) PI else asin(sin(reach) / cos(latitude))) / GlobeCamera.RADIANS_PER_UNIT
        }
        val elapsed = nowMillis - lastRefresh
        val sameMap = grid === this.grid && view === this.view && itemCells.size == items.capacity
        val upToDate = sameMap && nextShift == shift && elapsed in 0 until refreshMillis &&
            centerX - halfWidth >= areaMinX && centerX + halfWidth <= areaMaxX &&
            centerY - halfHeight >= areaMinY && centerY + halfHeight <= areaMaxY
        if (upToDate) return

        if (itemCells.size != items.capacity) itemCells = IntArray(items.capacity)
        val keepLeads = sameMap && nextShift == shift
        this.grid = grid
        this.view = view
        lastRefresh = nowMillis
        shift = nextShift
        // Without groups, the cells still find the items that are on the screen.
        var cellShift = if (nextShift == NO_GROUPS) shiftFor(spacingPixels * scale) else nextShift
        // Close to a pole, the screen can reach around the whole world and need very many cells.
        while (view.isGlobe && halfWidth * halfHeight / (1L shl cellShift) / (1L shl cellShift) > MOST_CELLS) cellShift++
        val cell = (1L shl cellShift).toDouble()
        val marginX = max(halfWidth * MARGIN, 2 * cell)
        val marginY = max(halfHeight * MARGIN, 2 * cell)
        areaMinX = centerX - halfWidth - marginX
        areaMaxX = centerX + halfWidth + marginX
        areaMinY = centerY - halfHeight - marginY
        areaMaxY = centerY + halfHeight + marginY

        val oldColumn = firstColumn
        val oldRow = firstRow
        val oldColumns = columns
        val oldRows = rows
        val worldColumns = 1 shl (Int.SIZE_BITS - cellShift)
        val wraps = view.projection.wrapsAround
        columnMask = if (wraps) worldColumns - 1 else -1
        firstColumn = floor(areaMinX / cell).toInt()
        columns = floor(areaMaxX / cell).toInt() - firstColumn + 1
        if (wraps) columns = minOf(columns, worldColumns)
        firstRow = floor(areaMinY / cell).toInt()
        rows = floor(areaMaxY / cell).toInt() - firstRow + 1

        clearCells()
        fillCells(items, nowMillis, cellShift)
        groupCount = 0
        if (nextShift == NO_GROUPS) {
            cellGroups.fill(TOO_FEW, 0, columns * rows)
        } else {
            sortPalette()
            orderCells { column, row ->
                if (!keepLeads) return@orderCells false
                val inOldColumn = (firstColumn + column - oldColumn) and columnMask
                val inOldRow = firstRow + row - oldRow
                inOldColumn in 0 until oldColumns && inOldRow in 0 until oldRows &&
                    previousLeads[inOldRow * oldColumns + inOldColumn]
            }
            makeGroups((1L shl cellShift).toDouble(), wraps && columns == worldColumns, view.isGlobe, nowMillis)
        }
        collectSingles(items)
        version++
    }

    private fun clearCells() {
        val cells = columns * rows
        val leads = previousLeads
        previousLeads = cellLeads
        cellLeads = if (leads.size < cells) BooleanArray(cells) else leads.also { it.fill(false) }
        if (cellCounts.size < cells) {
            cellCounts = IntArray(cells)
            cellSums = DoubleArray(cells * SUMS)
            cellColors = IntArray(cells * COLORS)
            cellGroups = IntArray(cells)
            order = LongArray(cells)
        } else {
            cellCounts.fill(0, 0, cells)
            cellSums.fill(0.0, 0, cells * SUMS)
            cellColors.fill(0, 0, cells * COLORS)
        }
        cellGroups.fill(UNDECIDED, 0, cells)
    }

    /** Puts every item that is on or near the screen in its cell, where it is right now. */
    private fun fillCells(items: MovingItems, nowMillis: Int, cellShift: Int) {
        val records = items.records
        val insideCell = (1 shl cellShift) - 1
        val keepSingle = keepSingle
        paletteSize = 0
        for (item in 0 until items.capacity) {
            itemCells[item] = NOT_ON_SCREEN
            val record = item * MovingItems.RECORD_SIZE
            val color = records[record + MovingItems.COLOR]
            if (color == 0) continue
            val velocityX = Float.fromBits(records[record + MovingItems.VELOCITY_X])
            val velocityY = Float.fromBits(records[record + MovingItems.VELOCITY_Y])
            val seconds = ((nowMillis - records[record + MovingItems.TIME]) * 0.001f)
                .coerceIn(0f, MovingItems.MAX_PREDICTION_SECONDS)
            // The sum may overflow across, which is how the world wraps around, but not up or down.
            val x = records[record + MovingItems.X] + (velocityX * seconds).toInt()
            val y = (records[record + MovingItems.Y] + (velocityY * seconds).toLong())
                .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
            val column = ((x shr cellShift) - firstColumn) and columnMask
            if (column < 0 || column >= columns) continue
            val row = (y shr cellShift) - firstRow
            if (row < 0 || row >= rows) continue
            if (keepSingle != null && keepSingle(item)) {
                itemCells[item] = ALWAYS_SINGLE
                continue
            }
            val cell = row * columns + column
            itemCells[item] = cell
            cellCounts[cell]++
            val sums = cell * SUMS
            cellSums[sums] += (x and insideCell).toDouble()
            cellSums[sums + 1] += (y and insideCell).toDouble()
            cellSums[sums + 2] += velocityX.toDouble()
            cellSums[sums + 3] += velocityY.toDouble()
            cellColors[cell * COLORS + paletteIndex(color)]++
        }
    }

    private fun paletteIndex(color: Int): Int {
        for (i in 0 until paletteSize) if (palette[i] == color) return i
        if (paletteSize == OTHER) return OTHER
        palette[paletteSize] = color
        return paletteSize++
    }

    /** Turns record colours into `0xRRGGBB` and sorts them, so that rings keep their order. */
    private fun sortPalette() {
        val cells = columns * rows
        for (i in 0 until paletteSize) {
            val color = palette[i]
            palette[i] = (color and 0xFF shl 16) or (color and 0xFF00) or (color shr 16 and 0xFF)
        }
        for (end in paletteSize - 1 downTo 1) {
            for (i in 0 until end) {
                if (palette[i] <= palette[i + 1]) continue
                palette[i] = palette[i + 1].also { palette[i + 1] = palette[i] }
                for (cell in 0 until cells) {
                    val at = cell * COLORS + i
                    cellColors[at] = cellColors[at + 1].also { cellColors[at + 1] = cellColors[at] }
                }
            }
        }
    }

    private var used = 0

    /**
     * Sorts the cells that have items, fullest last. A cell that led a group before counts for
     * more, or two almost equal cells would take turns and the marker would jump back and forth.
     */
    private inline fun orderCells(ledBefore: (column: Int, row: Int) -> Boolean) {
        used = 0
        for (row in 0 until rows) {
            for (column in 0 until columns) {
                val cell = row * columns + column
                val count = cellCounts[cell]
                if (count == 0) continue
                val rank = if (ledBefore(column, row)) count * 3L else count * 2L
                order[used++] = (rank shl Int.SIZE_BITS) or cell.toLong()
            }
        }
        order.sort(0, used)
    }

    private fun makeGroups(cellSize: Double, joinEdges: Boolean, isGlobe: Boolean, nowMillis: Int) {
        if (groupCounts.size < used) {
            groupRecords = IntArray(used * MovingItems.RECORD_SIZE)
            groupCounts = IntArray(used)
            groupColors = IntArray(used * COLORS)
        }
        for (i in used - 1 downTo 0) {
            val lead = order[i].toInt()
            if (cellGroups[lead] != UNDECIDED) continue
            val leadCount = cellCounts[lead]
            val leadX = cellSums[lead * SUMS] / leadCount
            val leadY = cellSums[lead * SUMS + 1] / leadCount
            val leadColumn = lead % columns
            val leadRow = lead / columns
            val group = groupCount
            var count = leadCount
            // On the globe, cells are narrower than high away from the equator, so more of them are near.
            val share = if (isGlobe) {
                maxOf(cos(((firstRow + leadRow) * cellSize + leadY) * GlobeCamera.RADIANS_PER_UNIT), 1.0 / MOST_COLUMNS)
            } else {
                1.0
            }
            val reach = ceil(1 / share).toInt()
            for (color in 0 until COLORS) groupColors[group * COLORS + color] = cellColors[lead * COLORS + color]
            cellGroups[lead] = group
            cellLeads[lead] = true

            forEachNeighbour(leadColumn, leadRow, reach, joinEdges) { cell, stepX, stepY ->
                if (cellCounts[cell] == 0 || cellGroups[cell] != UNDECIDED) return@forEachNeighbour
                val x = (stepX * cellSize + cellSums[cell * SUMS] / cellCounts[cell] - leadX) * share
                val y = stepY * cellSize + cellSums[cell * SUMS + 1] / cellCounts[cell] - leadY
                if (x * x + y * y >= cellSize * cellSize) return@forEachNeighbour
                cellGroups[cell] = group
                count += cellCounts[cell]
                for (color in 0 until COLORS) groupColors[group * COLORS + color] += cellColors[cell * COLORS + color]
            }

            if (count < minimumItems) {
                cellGroups[lead] = TOO_FEW
                forEachNeighbour(leadColumn, leadRow, reach, joinEdges) { cell, _, _ ->
                    if (cellGroups[cell] == group) cellGroups[cell] = TOO_FEW
                }
                continue
            }
            groupCounts[group] = count
            val record = group * MovingItems.RECORD_SIZE
            groupRecords[record + MovingItems.X] = WorldGrid.wrap((firstColumn + leadColumn) * cellSize + leadX)
            groupRecords[record + MovingItems.Y] = WorldGrid.wrap((firstRow + leadRow) * cellSize + leadY)
            groupRecords[record + MovingItems.VELOCITY_X] = (cellSums[lead * SUMS + 2] / leadCount).toFloat().toRawBits()
            groupRecords[record + MovingItems.VELOCITY_Y] = (cellSums[lead * SUMS + 3] / leadCount).toFloat().toRawBits()
            groupRecords[record + MovingItems.TIME] = nowMillis
            groupCount++
        }
    }

    /**
     * @param reach how many cells to the left and right count as neighbours.
     * @param joinEdges true if the cells go all the way around the world.
     */
    private inline fun forEachNeighbour(
        column: Int,
        row: Int,
        reach: Int,
        joinEdges: Boolean,
        action: (cell: Int, stepX: Int, stepY: Int) -> Unit,
    ) {
        for (stepY in -1..1) {
            val nextRow = row + stepY
            if (nextRow < 0 || nextRow >= rows) continue
            for (stepX in -reach..reach) {
                if (stepX == 0 && stepY == 0) continue
                var nextColumn = column + stepX
                if (joinEdges) nextColumn = nextColumn and columnMask
                if (nextColumn < 0 || nextColumn >= columns) continue
                action(nextRow * columns + nextColumn, stepX, stepY)
            }
        }
    }

    private fun collectSingles(items: MovingItems) {
        var count = 0
        for (item in itemCells.indices) {
            val cell = itemCells[item]
            if (cell == NOT_ON_SCREEN || (cell >= 0 && cellGroups[cell] >= 0)) continue
            if (count == singles.size) singles = singles.copyOf(maxOf(256, count * 2))
            singles[count++] = item
        }
        singleCount = count
        if (singleRecords.size < singles.size * MovingItems.RECORD_SIZE) {
            singleRecords = IntArray(singles.size * MovingItems.RECORD_SIZE)
        }
        for (i in 0 until count) {
            val from = singles[i] * MovingItems.RECORD_SIZE
            items.records.copyInto(singleRecords, i * MovingItems.RECORD_SIZE, from, from + MovingItems.RECORD_SIZE)
        }
    }

    private companion object {
        /** Colours per group. The last one collects every colour after the eighth. */
        const val COLORS = 9
        const val OTHER = COLORS - 1
        const val OTHER_RGB = 0x909090

        /** Sums per cell: position across and up, speed across and up. */
        const val SUMS = 4

        /** Room around the screen that is grouped too, as a share of the screen. */
        const val MARGIN = 0.25

        /** Limits for the globe near a pole: a quarter of all cells, and columns that count as neighbours. */
        const val MOST_CELLS = 50_000.0
        const val MOST_COLUMNS = 32

        const val NOT_ON_SCREEN = -1
        const val ALWAYS_SINGLE = -2
        const val UNDECIDED = -1
        const val TOO_FEW = -2
        const val NO_GROUPS = -2

        /** The smallest cell, as a power of two, that is at least this many units wide. */
        fun shiftFor(units: Double): Int {
            // Two or more, so that the number of cells around the world fits in an Int.
            var shift = 2
            // At least four cells around the world, so that all neighbours are different cells.
            while (shift < Int.SIZE_BITS - 2 && (1L shl shift) < units) shift++
            return shift
        }
    }
}
