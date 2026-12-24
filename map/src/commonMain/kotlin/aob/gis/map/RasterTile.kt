package aob.gis.map

import aob.gis.geometry.Bounds
import aob.gis.projection.Equirectangular
import aob.gis.projection.Projection
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.sqrt

/** One square of a [TileGrid], as a node of a tree. The next zoom level holds its [children]. */
internal class RasterTile(val parent: RasterTile?, val zoom: Int, val column: Int, val row: Int) {
    enum class State { NEW, LOADING, READY, EMPTY, FAILED }

    var children: Array<RasterTile>? = null
    var lastUsed = 0

    var state = State.NEW
    var failures = 0
    var retryAt = 0

    /** The picture, until a renderer has copied it into [texture]. */
    var image: RasterImage? = null

    /** Numbers given by the graphics device, or -1. */
    var texture = -1
    var buffer = -1
    var bufferVersion = -1
    val hasImage: Boolean get() = image != null || texture >= 0

    /** The place on the map, in grid units that are not wrapped around. */
    var geometryVersion = -1
    var middleX = 0.0
        private set
    var middleY = 0.0
        private set
    var halfWidth = 0.0
        private set
    var halfHeight = 0.0
        private set

    /** Size of the largest pixel of the picture. */
    var texelUnits = 0.0
        private set

    /** True if the projection shows no part of the tile. */
    var isHidden = false
        private set

    /**
     * True if the globe needs this tile to go on to the pole. Web Mercator ends at 85 degrees, which would
     * leave a hole in the ball. The outermost pixels of the picture fill it.
     */
    var hasNorthCap = false
        private set
    var hasSouthCap = false
        private set

    /** The shape, as [cellCount] records of [CELL_SIZE] ints that the graphics card reads. */
    var cells = IntArray(0)
        private set
    var cellCount = 0
        private set
    private var cellsPerSide = 0

    /** The part of the picture that the cells show, from 0 to 1. */
    private var pictureLeft = 0.0
    private var pictureTop = 0.0
    private var pictureWidth = 1.0
    private var pictureHeight = 1.0

    /** Width of the widest cell. */
    val cellWidth: Double get() = 2 * halfWidth / maxOf(cellsPerSide, 1)

    fun split(): Array<RasterTile> = children ?: Array(4) {
        RasterTile(this, zoom + 1, column * 2 + (it and 1), row * 2 + (it shr 1))
    }.also { children = it }

    /** Finds out where the tile lies in [target] and how finely it must be divided there. */
    fun changeGeometry(grid: TileGrid, target: Projection, worldGrid: WorldGrid) {
        cellCount = 0
        hasNorthCap = false
        hasSouthCap = false
        val part = partInWorld(grid)
        if (part.width <= 0.0 || part.height <= 0.0) {
            isHidden = true
            return
        }
        if (grid.projection === target) {
            middleX = worldGrid.toUnitsX((part.minX + part.maxX) / 2)
            middleY = worldGrid.toUnitsY((part.minY + part.maxY) / 2)
            halfWidth = part.width / 2 * worldGrid.unitsPerMetre
            halfHeight = part.height / 2 * worldGrid.unitsPerMetre
            texelUnits = grid.tileMetres(zoom) * worldGrid.unitsPerMetre / grid.tileSize
            isHidden = false
            cellsPerSide = 1
        } else {
            measure(TilePoints(grid, target, worldGrid, part), grid, part)
        }
        if (worldGrid.isGlobe) {
            findCaps(grid, part)
            // The middle of a flat cell lies under the ball by an eighth of the square of its angle.
            val angle = 2 * maxOf(halfWidth, halfHeight) * GlobeCamera.RADIANS_PER_UNIT
            val needed = sqrt(angle * grid.tileSize * sqrt(2.0) / (8 * MAX_ERROR_TEXELS))
            while (cellsPerSide < needed && cellsPerSide < MAX_CELLS) cellsPerSide *= 2
        }
        // The shader takes the short way around the world, so no cell may reach halfway. Neither may its
        // height, which would not fit in 32 bits.
        if (target.wrapsAround) {
            while (2 * maxOf(halfWidth, halfHeight) / cellsPerSide > WorldGrid.RANGE / 4) cellsPerSide *= 2
        }
    }

    private fun findCaps(grid: TileGrid, part: Bounds) {
        val source = grid.projection
        if (!source.wrapsAround) return
        val rounding = part.height * 1e-6
        hasNorthCap = source.area.maxY < 90.0 && minOf(part.maxY, grid.area.maxY) >= source.bounds.maxY - rounding
        hasSouthCap = source.area.minY > -90.0 && maxOf(part.minY, grid.area.minY) <= source.bounds.minY + rounding
    }

    /**
     * The area of the tile without what lies beyond the world. Some grids have tiles that reach past
     * longitude 180 or a pole. There the picture is empty, and it would cover the other side of the map.
     */
    private fun partInWorld(grid: TileGrid): Bounds {
        val tile = grid.bounds(zoom, column, row)
        if (!grid.projection.wrapsAround) return tile
        val world = grid.projection.bounds
        // Pictures of the whole world may start at another longitude than -180.
        val isWhole = grid.area.width >= world.width * (1 - 1e-9)
        return Bounds(
            if (isWhole) maxOf(tile.minX, grid.area.minX) else tile.minX,
            maxOf(tile.minY, world.minY),
            if (isWhole) minOf(tile.maxX, grid.area.minX + world.width) else tile.maxX,
            minOf(tile.maxY, world.maxY),
        )
    }

    private fun measure(points: TilePoints, grid: TileGrid, part: Bounds) {
        val samples = points.project(SAMPLES)
        var minX = Double.POSITIVE_INFINITY
        var maxX = Double.NEGATIVE_INFINITY
        var minY = Double.POSITIVE_INFINITY
        var maxY = Double.NEGATIVE_INFINITY
        var valid = 0
        for (i in samples.indices step 2) {
            val x = samples[i]
            if (x.isNaN()) continue
            valid++
            minX = minOf(minX, x)
            maxX = maxOf(maxX, x)
            minY = minOf(minY, samples[i + 1])
            maxY = maxOf(maxY, samples[i + 1])
        }
        val total = samples.size / 2
        if (valid == 0) {
            // A large tile can still show something between the samples.
            isHidden = zoom >= SEARCH_LEVELS
            middleX = 0.0
            middleY = 0.0
            halfWidth = WorldGrid.RANGE / 2
            halfHeight = halfWidth
            texelUnits = Double.POSITIVE_INFINITY
            cellsPerSide = CLIPPED_CELLS
            return
        }
        isHidden = false
        middleX = (minX + maxX) / 2
        middleY = (minY + maxY) / 2
        // Curved edges reach a little further than the samples.
        halfWidth = (maxX - minX) * (0.5 + 1.0 / SAMPLES)
        halfHeight = (maxY - minY) * (0.5 + 1.0 / SAMPLES)

        var largest = 0.0
        val stride = 2 * (SAMPLES + 1)
        for (cellRow in 0 until SAMPLES) for (cell in 0 until SAMPLES) {
            val a = cellRow * stride + 2 * cell
            // Half the cross product of the diagonals is the area of a four-sided shape.
            val area = abs(
                (samples[a + stride + 2] - samples[a]) * (samples[a + stride + 1] - samples[a + 3]) -
                    (samples[a + stride + 3] - samples[a + 1]) * (samples[a + stride] - samples[a + 2]),
            ) / 2
            if (area > largest) largest = area
        }
        texelUnits = if (largest > 0.0) {
            sqrt(largest / (part.width * part.height)) * SAMPLES * grid.tileMetres(zoom) / grid.tileSize
        } else {
            Double.POSITIVE_INFINITY
        }
        cellsPerSide = if (valid < total) CLIPPED_CELLS else cellsFor(samples)
    }

    /**
     * How many cells keep a flat mesh close to the true curve. The limit is far below a pixel,
     * because a gap of that size opens where a finely and a coarsely divided tile meet.
     */
    private fun cellsFor(samples: DoubleArray): Int {
        val last = 2 * SAMPLES
        val stride = 2 * (SAMPLES + 1)
        var error = 0.0
        for (row in 0..SAMPLES) for (column in 0..SAMPLES) {
            val u = column.toDouble() / SAMPLES
            val v = row.toDouble() / SAMPLES
            fun flat(axis: Int) = (1 - v) * ((1 - u) * samples[axis] + u * samples[last + axis]) +
                v * ((1 - u) * samples[SAMPLES * stride + axis] + u * samples[SAMPLES * stride + last + axis])
            val at = row * stride + 2 * column
            error = maxOf(error, hypot(samples[at] - flat(0), samples[at + 1] - flat(1)))
        }
        // Twice as many cells make the error four times smaller.
        val needed = ceil(sqrt(error / (texelUnits * MAX_ERROR_TEXELS)))
        var cells = 1
        while (cells < needed && cells < MAX_CELLS) cells *= 2
        return cells
    }

    /** Fills [cells] for the geometry of the last [changeGeometry]. */
    fun buildCells(grid: TileGrid, target: Projection, worldGrid: WorldGrid) {
        if (cellCount > 0) return
        val size = grid.tileMetres(zoom)
        val part = partInWorld(grid)
        pictureLeft = (part.minX - grid.left) / size - column
        pictureTop = (grid.top - part.maxY) / size - row
        pictureWidth = part.width / size
        pictureHeight = part.height / size
        val points = TilePoints(grid, target, worldGrid, part)
        val n = cellsPerSide
        val corners = points.project(n)
        cells = IntArray(n * n * CELL_SIZE)
        val stride = 2 * (n + 1)
        for (cellRow in 0 until n) for (cell in 0 until n) {
            val a = cellRow * stride + 2 * cell
            val u = cell.toDouble() / n
            val v = cellRow.toDouble() / n
            val missing = corners[a].isNaN().toInt() + corners[a + 2].isNaN().toInt() +
                corners[a + stride].isNaN().toInt() + corners[a + stride + 2].isNaN().toInt()
            if (missing == 0) {
                addCell(corners, a, a + 2, a + stride, a + stride + 2, u, v, 1.0 / n)
            } else if (missing < 4) {
                addClippedCell(points, u, v, 1.0 / n, CLIP_LEVELS)
            }
        }
        if (hasNorthCap) addCap(corners, 0, n, 90.0, worldGrid)
        if (hasSouthCap) addCap(corners, n * stride, n, -90.0, worldGrid)
    }

    /**
     * Adds cells from an edge of the tile, whose corners begin at [edge], to the pole. One row is enough,
     * because all of a meridian has the same colour. A picture height of 0 tells the renderers that it is a cap.
     */
    private fun addCap(corners: DoubleArray, edge: Int, n: Int, pole: Double, worldGrid: WorldGrid) {
        val poleY = worldGrid.toUnitsY(pole * Equirectangular.METRES_PER_DEGREE)
        val v = if (edge == 0) 0.0 else 1.0
        for (cell in 0 until n) {
            val left = edge + 2 * cell
            val ends = doubleArrayOf(
                corners[left], poleY, corners[left + 2], poleY,
                corners[left], corners[left + 1], corners[left + 2], corners[left + 3],
            )
            addCell(ends, 0, 2, 4, 6, cell.toDouble() / n, v, 1.0 / n, height = 0.0)
        }
    }

    /** Divides a cell at the edge of the projection until the edge looks smooth. */
    private fun addClippedCell(points: TilePoints, u: Double, v: Double, size: Double, levels: Int) {
        val corners = points.project(u, v, size)
        val missing = (0 until 4).count { corners[2 * it].isNaN() }
        if (missing == 0) return addCell(corners, 0, 2, 4, 6, u, v, size)
        if (missing == 4 && levels < CLIP_LEVELS || levels == 0) return
        val half = size / 2
        for (i in 0 until 4) addClippedCell(points, u + (i and 1) * half, v + (i shr 1) * half, half, levels - 1)
    }

    /** Adds a cell, given the places of its corners in [corners]. The first ones are the upper two. */
    private fun addCell(
        corners: DoubleArray, topLeft: Int, topRight: Int, bottomLeft: Int, bottomRight: Int,
        u: Double, v: Double, size: Double, height: Double = size,
    ) {
        val at = cellCount * CELL_SIZE
        if (at == cells.size) cells = cells.copyOf(maxOf(cells.size * 2, 16 * CELL_SIZE))
        cellCount++
        val x = WorldGrid.wrap(corners[bottomLeft])
        val y = WorldGrid.wrap(corners[bottomLeft + 1])
        cells[at + ORIGIN] = x
        cells[at + ORIGIN + 1] = y
        var next = at + BOTTOM_RIGHT
        for (corner in intArrayOf(bottomRight, topLeft, topRight)) {
            cells[next++] = WorldGrid.wrap(corners[corner]) - x
            cells[next++] = WorldGrid.wrap(corners[corner + 1]) - y
        }
        cells[at + PICTURE] = (pictureLeft + u * pictureWidth).toFloat().toRawBits()
        cells[at + PICTURE + 1] = (pictureTop + (v + height) * pictureHeight).toFloat().toRawBits()
        cells[at + PICTURE_SIZE] = (size * pictureWidth).toFloat().toRawBits()
        cells[at + PICTURE_SIZE + 1] = (-height * pictureHeight).toFloat().toRawBits()
    }

    companion object {
        /** Lower left corner in grid units, then the way from there to the other corners. */
        const val ORIGIN = 0
        const val BOTTOM_RIGHT = 2
        const val TOP_LEFT = 4
        const val TOP_RIGHT = 6

        /** Place of the lower left corner in the picture, from 0 to 1, as the bits of two floats. */
        const val PICTURE = 8

        /** The way from there to the upper right corner. It has no height for a cell between the picture and a pole. */
        const val PICTURE_SIZE = 10
        const val CELL_SIZE = 12

        private const val SAMPLES = 8
        private const val MAX_CELLS = 32
        private const val CLIPPED_CELLS = 16
        private const val CLIP_LEVELS = 4
        private const val SEARCH_LEVELS = 3
        private const val MAX_ERROR_TEXELS = 0.05

        private fun Boolean.toInt() = if (this) 1 else 0
    }
}

/** Converts places in one tile, or in [part] of it, to grid units of the map, without wrapping them around. */
private class TilePoints(
    private val grid: TileGrid,
    private val target: Projection,
    private val worldGrid: WorldGrid,
    private val part: Bounds,
) {
    private val middleLongitude: Double =
        if (target.wrapsAround && grid.projection !== target) {
            val middle = doubleArrayOf((part.minX + part.maxX) / 2, (part.minY + part.maxY) / 2)
            grid.projection.inverse(middle, 0, middle, 0, 1)
            middle[0]
        } else {
            Double.NaN
        }

    /** All corners of [cells] by [cells] cells, row by row from the top left. */
    fun project(cells: Int): DoubleArray {
        val points = DoubleArray((cells + 1) * (cells + 1) * 2)
        var at = 0
        for (row in 0..cells) for (column in 0..cells) {
            points[at++] = part.minX + part.width * column / cells
            points[at++] = part.maxY - part.height * row / cells
        }
        return project(points)
    }

    /** The corners of one cell: top left, top right, bottom left, bottom right. */
    fun project(u: Double, v: Double, cellSize: Double): DoubleArray = project(
        DoubleArray(8) {
            val corner = it shr 1
            if (it and 1 == 0) {
                part.minX + part.width * (u + (corner and 1) * cellSize)
            } else {
                part.maxY - part.height * (v + (corner shr 1) * cellSize)
            }
        },
    )

    private fun project(points: DoubleArray): DoubleArray {
        val count = points.size / 2
        if (grid.projection !== target) {
            grid.projection.inverse(points, 0, points, 0, count)
            for (i in points.indices step 2) {
                // Rounding must not push the pole off the map.
                points[i + 1] = points[i + 1].coerceIn(-90.0, 90.0)
                // Next to longitude 180, all points stay on the same side as the middle.
                if (points[i] - middleLongitude > 180.0) points[i] -= 360.0
                if (points[i] - middleLongitude < -180.0) points[i] += 360.0
            }
            target.forward(points, 0, points, 0, count)
        }
        for (i in points.indices step 2) {
            points[i] = worldGrid.toUnitsX(points[i])
            points[i + 1] = worldGrid.toUnitsY(points[i + 1])
        }
        return points
    }
}
