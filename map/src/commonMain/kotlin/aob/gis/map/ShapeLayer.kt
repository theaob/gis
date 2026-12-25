package aob.gis.map

import aob.gis.projection.Projection
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.round

/**
 * Drawn shapes, one above the other in the order they were added. Add it to a map with
 * [MapScene.addShapes].
 *
 * A change costs only the work for that shape, so a shape can follow the pointer among thousands of
 * others. All of a layer is drawn with one command.
 *
 * @param font draws the texts of the shapes. Without it they have none.
 * @param aboveItems puts the layer over the moving items at first, instead of under them.
 *   [MapScene.moveLayer] can change that.
 */
public class ShapeLayer(private val font: LabelFont? = null, public val aboveItems: Boolean = false) : MapLayer() {
    private class Entry(val id: Int, var shape: Shape) {
        var offset = 0
        var count = 0
        var isStale = true
        var isHidden = false

        var widest = 0.0

        // The box around the shape, seen from its first point.
        var baseX = 0
        var baseY = 0
        var minX = 0.0
        var minY = 0.0
        var maxX = 0.0
        var maxY = 0.0

        var hasText = false
        var textX = 0
        var textY = 0

        /** Only for a shape with a symbol. */
        var symbol: PlacedSymbol? = null
    }

    private val entries = ArrayList<Entry>()
    private val byId = HashMap<Int, Entry>()
    private var nextId = 1
    private var tessellator: ShapeTessellator? = null
    private var grid: WorldGrid? = null
    private var projection: Projection? = null

    /** The first entry whose records may be at the wrong place, or [Int.MAX_VALUE]. */
    private var movedFrom = Int.MAX_VALUE
    private var hasStale = false

    private var symbols: SymbolPlacer? = null

    /** The scene that shows the layer. */
    private var scene: MapScene? = null

    /** Multiplies the sizes of all styles. Give it the pixel ratio of the screen. */
    public var pixelScale: Float = 1f

    /** Colour and strength of the box behind texts. */
    public var textBackgroundRgb: Int = 0x0B1A24
    public var textBackgroundOpacity: Float = 0.7f

    /**
     * Pictures and texts of a fixed size, above the shapes of the layer. They are not shapes: they have no number, and
     * [MapScene.shapeAt] does not find them. Each frame works out where they are, so keep it to some thousands.
     */
    public var marks: List<Mark> = emptyList()
        set(value) {
            field = value
            areMarksPlaced = false
        }
    private var areMarksPlaced = false
    private var markPainter: MarkPainter? = null

    /** Goes up with each change, so that an app can tell when to update a list or save. */
    public var version: Int = 0
        private set

    internal var records = IntArray(0)
        private set
    internal var recordCount = 0
        private set

    /** Records `changedFrom until changedTo` are not on the graphics card yet. */
    internal var changedFrom = 0
        private set
    internal var changedTo = 0
        private set

    /** Longest way from left to right in one record, in grid units. */
    internal var widest = 0.0
        private set

    /** Number of shapes. */
    public val size: Int get() = entries.size

    /** The numbers of all shapes, from bottom to top. */
    public val ids: List<Int> get() = entries.map { it.id }

    /** Adds a shape on top of the others and returns its number. */
    public fun add(shape: Shape): Int = nextId.also { insert(it, shape) }

    /**
     * Adds a shape under a number that is not in use, for example to bring back one that was
     * removed, at a place among the others.
     */
    public fun insert(id: Int, shape: Shape, index: Int = size) {
        require(id !in byId) { "There is already a shape $id" }
        val entry = Entry(id, shape)
        entries.add(index, entry)
        byId[id] = entry
        nextId = maxOf(nextId, id + 1)
        hasStale = true
        moved(index)
    }

    public operator fun get(id: Int): Shape? = byId[id]?.shape

    /** Replaces a shape. */
    public operator fun set(id: Int, shape: Shape) {
        val entry = entry(id)
        if (entry.shape == shape) return
        entry.shape = shape
        entry.isStale = true
        hasStale = true
        version++
    }

    /** Takes a shape away. Returns false if there is none with this number. */
    public fun remove(id: Int): Boolean {
        val entry = byId.remove(id) ?: return false
        val index = entries.indexOf(entry)
        entries.removeAt(index)
        moved(index)
        return true
    }

    /** Takes several shapes away, faster than one by one. */
    public fun removeAll(ids: Collection<Int>) {
        val gone = ids.mapNotNullTo(HashSet()) { byId.remove(it) }
        val first = entries.indexOfFirst { it in gone }
        if (first < 0) return
        entries.removeAll { it in gone }
        moved(first)
    }

    public fun clear() {
        entries.clear()
        byId.clear()
        moved(0)
    }

    /** Place of a shape from the bottom, or -1. */
    public fun indexOf(id: Int): Int = byId[id]?.let(entries::indexOf) ?: -1

    /** Puts a shape above or below others. The place at the bottom is 0. */
    public fun move(id: Int, index: Int) {
        val entry = entry(id)
        val before = entries.indexOf(entry)
        if (before == index) return
        entries.removeAt(before)
        entries.add(index, entry)
        moved(minOf(before, index))
    }

    public fun isHidden(id: Int): Boolean = entry(id).isHidden

    /** Hides one shape without removing it. */
    public fun setHidden(id: Int, hidden: Boolean) {
        val entry = entry(id)
        if (entry.isHidden == hidden) return
        entry.isHidden = hidden
        entry.isStale = true
        hasStale = true
        version++
    }

    private fun entry(id: Int) = requireNotNull(byId[id]) { "There is no shape $id" }

    private fun moved(index: Int) {
        movedFrom = minOf(movedFrom, index)
        version++
    }

    // ---- For the map

    internal fun changeProjection(scene: MapScene) {
        val projection = scene.view.projection
        val grid = scene.grid
        this.scene = scene
        this.projection = projection
        this.grid = grid
        symbols = SymbolPlacer(scene)
        tessellator = ShapeTessellator(projection, grid)
        for (entry in entries) entry.isStale = true
        hasStale = true
        areMarksPlaced = false
        markPainter = null
    }

    /** Works out where the marks are in the projection. */
    private fun placeMarks() {
        areMarksPlaced = true
        val projection = checkNotNull(projection) { "The layer is not on a map" }
        val grid = checkNotNull(grid)
        val places = DoubleArray(4 * marks.size)
        for (i in marks.indices) {
            val mark = marks[i]
            places[4 * i] = mark.longitude
            places[4 * i + 1] = mark.latitude
            places[4 * i + 2] = mark.longitude
            places[4 * i + 3] = mark.latitude + NORTH_STEP
        }
        projection.forward(places, 0, places, 0, 2 * marks.size)
        for (i in marks.indices) {
            val mark = marks[i]
            mark.isPlaced = (0..3).none { places[4 * i + it].isNaN() }
            if (!mark.isPlaced) continue
            mark.unitsX = WorldGrid.wrap(grid.toUnitsX(places[4 * i]))
            mark.unitsY = round(grid.toUnitsY(places[4 * i + 1])).toInt()
            mark.northX = WorldGrid.wrap(grid.toUnitsX(places[4 * i + 2]))
            mark.northY = round(grid.toUnitsY(places[4 * i + 3])).toInt()
        }
    }

    /** Brings [records] up to date with the shapes. */
    internal fun update() {
        findOldSymbols()
        if (!hasStale && movedFrom == Int.MAX_VALUE) return
        val tessellator = checkNotNull(tessellator) { "The layer is not on a map" }
        // Changed shapes that keep their size stay in place. The first that doesn't moves the rest.
        var index = 0
        while (index < minOf(entries.size, movedFrom)) {
            val entry = entries[index]
            if (entry.isStale) {
                build(entry, tessellator)
                if (tessellator.count != entry.count) break
                copyIn(entry, tessellator)
            }
            index++
        }
        if (index < entries.size) {
            rebuildFrom(index, tessellator)
        } else {
            recordCount = entries.lastOrNull()?.let { it.offset + it.count } ?: 0
        }
        changedFrom = minOf(changedFrom, recordCount)
        changedTo = minOf(changedTo, recordCount)
        widest = entries.maxOfOrNull { it.widest } ?: 0.0
        movedFrom = Int.MAX_VALUE
        hasStale = false
    }

    /**
     * True while symbols on the screen are still drawn for another zoom. The next frames redraw them,
     * a few at a time, so an app that only draws when something changes should draw another one.
     */
    public var hasOldSymbols: Boolean = false
        private set
        get() = field || symbols?.hasWaiting == true

    /** Marks the symbols that no longer fit the zoom, as many as there is time for in a frame. */
    private fun findOldSymbols() {
        hasOldSymbols = false
        val symbols = symbols ?: return
        if (!symbols.startFrame(pixelScale) || entries.none { it.symbol != null }) return
        var room = symbols.roomInFrame()
        for (entry in entries) {
            val symbol = entry.symbol ?: continue
            if (entry.isStale || entry.isHidden || !symbols.isOld(symbol)) continue
            if (!symbols.isInSight(symbol) { isNear(entry, it) }) continue
            if (room-- <= 0) {
                hasOldSymbols = true
                symbols.checkAgain()
                return
            }
            entry.isStale = true
            hasStale = true
        }
        hasOldSymbols = symbols.isMoving
    }

    private fun isNear(entry: Entry, place: ScreenPlacement): Boolean {
        val view = checkNotNull(scene).view
        return isNear(entry, place, view.width / 2f, view.height / 2f, view.width / 2f, view.height / 2f)
    }

    private fun rebuildFrom(first: Int, tessellator: ShapeTessellator) {
        val old = records
        val start = if (first == 0) 0 else entries[first - 1].let { it.offset + it.count }
        // The end of the array is written while it is read, so what is still needed moves away.
        val kept = (first until entries.size).filter { !entries[it].isStale }
        val from = kept.minOfOrNull { entries[it].offset } ?: 0
        val to = kept.maxOfOrNull { entries[it].offset + entries[it].count } ?: 0
        val saved = old.copyOfRange(from * SIZE, to * SIZE)
        recordCount = start
        for (i in first until entries.size) {
            val entry = entries[i]
            val before = entry.offset
            if (entry.isStale) {
                build(entry, tessellator)
                entry.count = tessellator.count
            }
            entry.offset = recordCount
            recordCount += entry.count
            if (recordCount * SIZE > records.size) records = records.copyOf(maxOf(recordCount * SIZE, records.size * 2))
            if (entry.isStale) {
                copyIn(entry, tessellator)
            } else {
                saved.copyInto(records, entry.offset * SIZE, (before - from) * SIZE, (before - from + entry.count) * SIZE)
            }
        }
        markChanged(start, recordCount)
    }

    private fun build(entry: Entry, tessellator: ShapeTessellator) {
        tessellator.start()
        entry.symbol = null
        if (!entry.isHidden) {
            if (entry.shape.symbol == null) tessellator.add(entry.shape)
            else entry.symbol = checkNotNull(symbols).draw(entry.shape, tessellator, pixelScale)
        }
        entry.widest = tessellator.widest
        findBox(entry, tessellator)
        entry.hasText = false
        if (font == null || entry.isHidden || entry.shape.text.isEmpty() || entry.shape.symbol != null) return
        val place = entry.shape.form.center
        checkNotNull(projection).forward(place, 0, place, 0, 1)
        if (place[0].isNaN()) return
        val grid = checkNotNull(grid)
        entry.hasText = true
        entry.textX = WorldGrid.wrap(grid.toUnitsX(place[0]))
        entry.textY = round(grid.toUnitsY(place[1])).toInt()
    }

    private fun findBox(entry: Entry, tessellator: ShapeTessellator) {
        val data = tessellator.records
        entry.baseX = data[0]
        entry.baseY = data[1]
        entry.minX = 0.0
        entry.minY = 0.0
        entry.maxX = 0.0
        entry.maxY = 0.0
        for (record in 0 until tessellator.count) {
            val at = record * SIZE
            val points = if (data[at + ShapeTessellator.KIND] and ShapeTessellator.TYPE_MASK == ShapeTessellator.TRIANGLE) 3 else 2
            // Far from the first point the short way may be the wrong one, so each record starts
            // from its own first point.
            val x = (data[at] - entry.baseX).toDouble()
            for (point in 0 until points) {
                val pointX = x + (data[at + 2 * point] - data[at])
                val pointY = data[at + 2 * point + 1].toDouble() - entry.baseY
                entry.minX = minOf(entry.minX, pointX)
                entry.maxX = maxOf(entry.maxX, pointX)
                entry.minY = minOf(entry.minY, pointY)
                entry.maxY = maxOf(entry.maxY, pointY)
            }
        }
        if (entry.maxX - entry.minX > WorldGrid.RANGE / 3) {
            entry.minX = Double.NEGATIVE_INFINITY
            entry.maxX = Double.POSITIVE_INFINITY
        }
    }

    private fun copyIn(entry: Entry, tessellator: ShapeTessellator) {
        tessellator.records.copyInto(records, entry.offset * SIZE, 0, entry.count * SIZE)
        entry.isStale = false
        markChanged(entry.offset, entry.offset + entry.count)
    }

    private fun markChanged(from: Int, to: Int) {
        if (from >= to) return
        if (changedFrom >= changedTo) {
            changedFrom = from
            changedTo = to
        } else {
            changedFrom = minOf(changedFrom, from)
            changedTo = maxOf(changedTo, to)
        }
    }

    internal fun clearChanges() {
        changedFrom = 0
        changedTo = 0
    }

    /** Calls [action] with the range of records of each shape that may be on the screen, from bottom to top. */
    internal fun forEachInSight(place: ScreenPlacement, action: (from: Int, to: Int) -> Unit) {
        for (entry in entries) {
            if (place.globe != null) {
                // Too few shapes are hidden behind the globe to look for them.
                if (entry.count > 0) action(entry.offset, entry.offset + entry.count)
            } else if (isNear(entry, place)) {
                action(entry.offset, entry.offset + entry.count)
            }
        }
    }

    /** True if the box of a shape comes within some pixels of a pixel. */
    private fun isNear(
        entry: Entry, place: ScreenPlacement, pixelX: Float, pixelY: Float, reachX: Float, reachY: Float,
    ): Boolean {
        if (entry.count == 0) return false
        val margin = entry.shape.style.lineWidth * pixelScale * ARROW_REACH + 10
        val x = place.pixelX(entry.baseX)
        val y = place.pixelY(entry.baseY)
        val world = WorldGrid.RANGE * place.scale
        val minY = y - entry.maxY * place.scale
        val maxY = y - entry.minY * place.scale
        if (pixelY + reachY + margin < minY || pixelY - reachY - margin > maxY) return false
        // The base may be drawn at its place or at the next copy of the world.
        for (copy in -1..1) {
            val minX = x + copy * world + entry.minX * place.scale
            val maxX = x + copy * world + entry.maxX * place.scale
            if (pixelX + reachX + margin >= minX && pixelX - reachX - margin <= maxX) return true
        }
        return false
    }

    /** The topmost shape whose line is within [radius] of a pixel, or whose filled inside contains it. */
    internal fun shapeAt(place: ScreenPlacement, pixelX: Float, pixelY: Float, radius: Float): Int {
        if (place.globe != null) return shapeOnGlobe(place, pixelX, pixelY, radius)
        for (i in entries.indices.reversed()) {
            val entry = entries[i]
            if (isOnText(entry, place, pixelX, pixelY, radius)) return entry.id
            if (!isNear(entry, place, pixelX, pixelY, radius, radius)) continue
            for (record in entry.offset until entry.offset + entry.count) {
                if (isHit(record * SIZE, place, pixelX, pixelY, radius)) return entry.id
            }
        }
        return -1
    }

    /** The name in the middle of a symbol without a filled inside is where people click it. */
    private fun isOnText(entry: Entry, place: ScreenPlacement, pixelX: Float, pixelY: Float, radius: Float): Boolean {
        val symbol = entry.symbol ?: return false
        if (font == null || !isRoomFor(entry, TEXT_REACH * 2 * pixelScale, place)) return false
        return symbol.texts.any {
            if (!it.locate(place, it.text.angle, it.text.isUpright)) return@any false
            val offsetX = (it.text.offsetX * pixelScale).toFloat()
            val offsetY = (it.text.offsetY * pixelScale).toFloat()
            val x = it.x + offsetX * it.rightX - offsetY * it.rightY - pixelX
            val y = it.y + offsetX * it.rightY + offsetY * it.rightX - pixelY
            hypot(x, y) <= radius + TEXT_REACH * pixelScale
        }
    }

    private fun shapeOnGlobe(place: ScreenPlacement, pixelX: Float, pixelY: Float, radius: Float): Int {
        for (i in entries.indices.reversed()) {
            val entry = entries[i]
            if (isOnText(entry, place, pixelX, pixelY, radius)) return entry.id
            for (record in entry.offset until entry.offset + entry.count) {
                if (isHitOnGlobe(record * SIZE, place, pixelX, pixelY, radius)) return entry.id
            }
        }
        return -1
    }

    private fun isHitOnGlobe(at: Int, place: ScreenPlacement, pixelX: Float, pixelY: Float, radius: Float): Boolean {
        if (!place.locatePoint(records[at], records[at + 1])) return false
        val x0 = place.x - pixelX
        val y0 = place.y - pixelY
        if (!place.locatePoint(records[at + 2], records[at + 3])) return false
        val x1 = place.x - pixelX
        val y1 = place.y - pixelY
        if (records[at + ShapeTessellator.KIND] and ShapeTessellator.TYPE_MASK == ShapeTessellator.TRIANGLE) {
            if (!place.locatePoint(records[at + 4], records[at + 5])) return false
            return isInside(x0, y0, x1, y1, place.x - pixelX, place.y - pixelY)
        }
        return isOnLine(at, x0, y0, x1, y1, radius)
    }

    /** True if a triangle contains the point 0, 0. */
    private fun isInside(x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float): Boolean {
        val a = x0 * y1 - x1 * y0
        val b = x1 * y2 - x2 * y1
        val c = x2 * y0 - x0 * y2
        return ((a >= 0 && b >= 0 && c >= 0) || (a <= 0 && b <= 0 && c <= 0)) && (a != 0f || b != 0f || c != 0f)
    }

    /** True if the line of a record comes within [radius] of the point 0, 0. */
    private fun isOnLine(at: Int, x0: Float, y0: Float, x1: Float, y1: Float, radius: Float): Boolean {
        val alongX = x1 - x0
        val alongY = y1 - y0
        val square = alongX * alongX + alongY * alongY
        val part = if (square == 0f) 0f else (-(x0 * alongX + y0 * alongY) / square).coerceIn(0f, 1f)
        val half = Float.fromBits(records[at + ShapeTessellator.WIDTH]) * pixelScale / 2
        return hypot(x0 + alongX * part, y0 + alongY * part) <= radius + half
    }

    private fun isHit(at: Int, place: ScreenPlacement, pixelX: Float, pixelY: Float, radius: Float): Boolean {
        val scale = place.scale
        val y0 = place.pixelY(records[at + 1]) - pixelY
        val y1 = place.pixelY(records[at + 3]) - pixelY
        val base = place.pixelX(records[at]) - pixelX
        val world = (WorldGrid.RANGE * scale).toFloat()
        val type = records[at + ShapeTessellator.KIND] and ShapeTessellator.TYPE_MASK
        // The first point is on the nearest copy of the world. The record may also cross its edge.
        for (copy in -1..1) {
            val x0 = base + copy * world
            val x1 = x0 + (records[at + 2] - records[at]).toFloat() * scale
            if (type == ShapeTessellator.TRIANGLE) {
                val x2 = x0 + (records[at + 4] - records[at]).toFloat() * scale
                val y2 = place.pixelY(records[at + 5]) - pixelY
                if (isInside(x0, y0, x1, y1, x2, y2)) return true
            } else if (isOnLine(at, x0, y0, x1, y1, radius)) {
                return true
            }
        }
        return false
    }

    // ---- Texts

    private var glyphs: GlyphCache? = null

    /** Rectangles laid out like [ItemLabels.quads]. */
    internal var quads = IntArray(0)
        private set
    internal var quadCount = 0
        private set

    /** The icons of the pictures in symbols. */
    private val pictures = HashMap<String, Int>()

    internal fun buildTexts(scene: MapScene, place: ScreenPlacement) {
        quadCount = 0
        for (entry in entries) entry.symbol?.let { addPictures(entry, it, scene, place) }
        val glyphs = glyphs ?: font?.let { GlyphCache(it, scene.icons) }.also { glyphs = it }
        if (marks.isNotEmpty()) {
            if (!areMarksPlaced) placeMarks()
            val painter = markPainter ?: MarkPainter(scene, font, glyphs).also { markPainter = it }
            painter.paint(marks, place, pixelScale, pictures, ::addTurnedQuad)
        }
        if (font == null || glyphs == null) return
        for (entry in entries) entry.symbol?.let { addSymbolTexts(entry, it, scene, place, font, glyphs) }
        val halfWidth = scene.view.width / 2f
        val halfHeight = scene.view.height / 2f
        for (entry in entries) {
            if (!entry.hasText) continue
            if (!place.locatePoint(entry.textX, entry.textY)) continue
            val x = place.x
            val y = place.y
            if (abs(x - halfWidth) > 2 * halfWidth || abs(y - halfHeight) > 2 * halfHeight) continue
            val lines = entry.shape.text.split('\n')
            val widths = FloatArray(lines.size) { line ->
                var sum = 0f
                forEachCodePoint(lines[line]) { sum += glyphs.get(it).advance }
                sum
            }
            val width = widths.max()
            val height = lines.size * font.lineHeight
            val form = entry.shape.form
            // A text that is larger than its shape would hide it.
            val extent = maxOf(entry.maxX - entry.minX, entry.maxY - entry.minY) * place.scale
            if (form !is PointForm && extent < width) continue
            val middleY = if (form.isArea) y else y - height / 2 - entry.shape.style.lineWidth * pixelScale / 2 - 6 * pixelScale
            val top = round(middleY - height / 2)
            val padding = 4 * pixelScale
            if (textBackgroundOpacity > 0f) {
                addQuad(
                    round(x - width / 2) - padding - halfWidth, halfHeight - top - height - padding / 2,
                    width + 2 * padding, height + padding, 0, premultiplied(textBackgroundRgb, textBackgroundOpacity),
                )
            }
            val color = ShapeTessellator.toColor(entry.shape.style.textRgb, 1f)
            for (line in lines.indices) {
                var at = round(x - widths[line] / 2)
                val baseline = top + line * font.lineHeight + font.ascent
                forEachCodePoint(lines[line]) {
                    val glyph = glyphs.get(it)
                    if (glyph.icon != 0) {
                        val glyphHeight = scene.icons.height(glyph.icon).toFloat()
                        val left = round(at) - scene.icons.centerX(glyph.icon)
                        val bottom = round(baseline) - scene.icons.centerY(glyph.icon) + glyphHeight
                        addQuad(
                            left - halfWidth, halfHeight - bottom, scene.icons.width(glyph.icon).toFloat(), glyphHeight,
                            glyph.icon, color,
                        )
                    }
                    at += glyph.advance
                }
            }
        }
    }

    private fun addPictures(entry: Entry, symbol: PlacedSymbol, scene: MapScene, place: ScreenPlacement) {
        for (picture in symbol.pictures) {
            val image = picture.image
            val icon = pictures.getOrPut(image.key) {
                scene.icons.reserve().also { icon -> image.load { scene.icons.set(icon, it) } }
            }
            if (!scene.icons.isReady(icon)) continue
            if (!isRoomFor(entry, image.width * pixelScale, place)) continue
            if (!picture.locate(place, image.angle, isUpright = false)) continue
            val halfWidth = image.width * pixelScale / 2
            val halfHeight = image.height * pixelScale / 2
            addTurnedQuad(
                picture.x - scene.view.width / 2f, scene.view.height / 2f - picture.y, picture.alongX, picture.alongY,
                -halfWidth, -halfHeight, 2 * halfWidth, 2 * halfHeight, icon, -1,
            )
        }
    }

    /** Texts and pictures would hide a shape that is smaller than they are. */
    private fun isRoomFor(entry: Entry, width: Float, place: ScreenPlacement): Boolean =
        maxOf(entry.maxX - entry.minX, entry.maxY - entry.minY) * place.scale >= width

    private fun addSymbolTexts(
        entry: Entry, symbol: PlacedSymbol, scene: MapScene, place: ScreenPlacement, font: LabelFont, glyphs: GlyphCache,
    ) {
        val halfWidth = scene.view.width / 2f
        val halfHeight = scene.view.height / 2f
        for (placed in symbol.texts) {
            val text = placed.text
            var width = 0f
            forEachCodePoint(text.text) { width += glyphs.get(it).advance }
            if (!isRoomFor(entry, width, place) || !placed.locate(place, text.angle, text.isUpright)) continue
            // The way from the place to the start of the text turns with the map, but not with the text.
            val offsetX = (text.offsetX * pixelScale).toFloat()
            val offsetY = (text.offsetY * pixelScale).toFloat()
            var x = placed.x + offsetX * placed.rightX - offsetY * placed.rightY
            var y = placed.y + offsetX * placed.rightY + offsetY * placed.rightX
            // From the start to the middle of the letters, which stays in place if the text turns round.
            val along = width * (0.5f - text.align)
            val middle = font.ascent * CAPITAL_HEIGHT / 2
            x += along * placed.alongX + middle * placed.alongY
            y += along * placed.alongY - middle * placed.alongX
            if (abs(x - halfWidth) > halfWidth + width || abs(y - halfHeight) > halfHeight + width) continue
            if (placed.alongX < -0.02f) placed.turnRound()
            val isLevel = placed.alongY == 0f
            if (isLevel) {
                // Letters are sharp only on whole pixels.
                x = round(x - width / 2) + width / 2
                y = round(y + middle) - middle
            }
            val color = ShapeTessellator.toColor(text.rgb, 1f)
            val halo = premultiplied(textBackgroundRgb, 0.85f)
            for (pass in 0..HALO.size / 2) {
                val isHalo = pass < HALO.size / 2
                if (isHalo && textBackgroundOpacity <= 0f) continue
                val shiftX = if (isHalo) HALO[2 * pass] * pixelScale else 0f
                val shiftY = if (isHalo) HALO[2 * pass + 1] * pixelScale else 0f
                var at = -width / 2
                forEachCodePoint(text.text) {
                    val glyph = glyphs.get(it)
                    if (glyph.icon != 0) {
                        val height = scene.icons.height(glyph.icon).toFloat()
                        val left = (if (isLevel) round(at + width / 2) - width / 2 else at) - scene.icons.centerX(glyph.icon)
                        addTurnedQuad(
                            x + shiftX - halfWidth, halfHeight - y - shiftY, placed.alongX, placed.alongY,
                            left, scene.icons.centerY(glyph.icon) - height - middle,
                            scene.icons.width(glyph.icon).toFloat(), height, glyph.icon, if (isHalo) halo else color,
                        )
                    }
                    at += glyph.advance
                }
            }
        }
    }

    /**
     * Adds a rectangle whose sides are turned. [left] and [bottom] count from the point [x], [y], which
     * is right and up from the middle of the screen. [alongX] and [alongY] are the direction to its
     * right side, with y down.
     */
    private fun addTurnedQuad(
        x: Float, y: Float, alongX: Float, alongY: Float,
        left: Float, bottom: Float, width: Float, height: Float, icon: Int, color: Int,
    ) {
        addQuad(x + left * alongX + bottom * alongY, y - left * alongY + bottom * alongX, width, height, icon, color)
        val at = (quadCount - 1) * ItemLabels.QUAD_SIZE
        quads[at + 2] = (width * alongX).toRawBits()
        quads[at + 3] = (-width * alongY).toRawBits()
        quads[at + 4] = (height * alongY).toRawBits()
        quads[at + 5] = (height * alongX).toRawBits()
    }

    private fun addQuad(left: Float, bottom: Float, width: Float, height: Float, icon: Int, color: Int) {
        val size = ItemLabels.QUAD_SIZE
        if ((quadCount + 1) * size > quads.size) quads = quads.copyOf(maxOf(quads.size * 2, 64 * size))
        val at = quadCount++ * size
        quads[at] = left.toRawBits()
        quads[at + 1] = bottom.toRawBits()
        quads[at + 2] = width.toRawBits()
        quads[at + 3] = 0
        quads[at + 4] = 0
        quads[at + 5] = height.toRawBits()
        quads[at + 6] = icon
        quads[at + 7] = color
    }

    private fun premultiplied(rgb: Int, opacity: Float): Int {
        val part = opacity.coerceIn(0f, 1f)
        fun channel(shift: Int) = ((rgb shr shift and 0xFF) * part + 0.5f).toInt() shl shift
        return ShapeTessellator.toColor(channel(16) or channel(8) or channel(0), part)
    }

    internal companion object {
        private const val SIZE = ShapeTessellator.RECORD_SIZE

        /** Half the size of an arrowhead is at most this many line widths. */
        private const val ARROW_REACH = 4f

        /** Degrees from a mark to the place that tells where north is. */
        private const val NORTH_STEP = 0.003

        /** Pixels around the place of a text that belong to it. */
        private const val TEXT_REACH = 12f

        /** Height of a capital letter, as a part of the way from the baseline to the top of the line. */
        private const val CAPITAL_HEIGHT = 0.75f

        /** Where the dark edge of a letter is drawn, right and down of it. */
        private val HALO = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
    }
}
