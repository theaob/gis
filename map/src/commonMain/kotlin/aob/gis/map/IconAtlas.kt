package aob.gis.map

/**
 * A small picture.
 *
 * @param pixels `0xAARRGGBB` colours, row by row from the top.
 * @param centerX the point of the picture that lies on the position of its item, from the left.
 * @param centerY the same from the top.
 */
public class IconImage(
    public val width: Int,
    public val height: Int,
    public val pixels: IntArray,
    public val centerX: Float = width / 2f,
    public val centerY: Float = height / 2f,
) {
    init {
        require(width > 0 && height > 0 && pixels.size == width * height) {
            "${pixels.size} pixels do not make a picture of $width x $height"
        }
    }
}

/**
 * All icons of a map, packed into one large picture, so that the graphics card draws every item
 * in one go. Items that look the same share one icon.
 *
 * The picture grows up to [WIDTH] x [MAX_HEIGHT] pixels, which is room for about 4,000 icons of
 * 40 x 40 pixels. All calls must come from the thread that draws the map.
 */
public class IconAtlas {
    /** Red, green, blue and alpha bytes, red first, multiplied by alpha. The top rows are the directory. */
    internal var pixels = IntArray(WIDTH * FIRST_HEIGHT)
        private set
    internal val height: Int get() = pixels.size / WIDTH

    /** Rows changed since the last [clearChanges]. The range is empty if `from >= to`. */
    internal var changedFrom = 0
        private set
    internal var changedTo = FIRST_HEIGHT
        private set

    internal fun clearChanges() {
        changedFrom = height
        changedTo = 0
    }

    // Icons are packed in rows ("shelves") that are as high as their first icon.
    private val shelfTops = ArrayList<Int>()
    private val shelfHeights = ArrayList<Int>()
    private val shelfWidths = ArrayList<Int>()
    private var usedHeight = DIRECTORY_ROWS

    /** Number of icons, including the ones that are only reserved. */
    public var size: Int = 0
        private set

    init {
        // Icon 0 is a white area, for everything that has a colour but no picture.
        add(IconImage(8, 8, IntArray(64) { -1 }))
    }

    /** Adds an icon and returns its number, for [MovingItems.setIcon]. */
    public fun add(image: IconImage): Int = reserve().also { set(it, image) }

    /** Returns a number for an icon whose picture comes later. Until then its items are arrows. */
    public fun reserve(): Int {
        check(size < MAX_ICONS) { "A map can have $MAX_ICONS icons" }
        return size++
    }

    /** Gives a [reserve]d icon its picture. A picture cannot be replaced. */
    public fun set(icon: Int, image: IconImage) {
        require(icon in 0 until size) { "Icon $icon does not exist" }
        require(!isReady(icon)) { "Icon $icon already has a picture" }
        val paddedWidth = image.width + PADDING
        val paddedHeight = image.height + PADDING
        require(paddedWidth <= WIDTH) { "An icon can be ${WIDTH - PADDING} pixels wide, not ${image.width}" }
        val shelf = findShelf(paddedWidth, paddedHeight)
        val x = shelfWidths[shelf]
        val y = shelfTops[shelf]
        shelfWidths[shelf] = x + paddedWidth
        for (row in 0 until image.height) {
            val to = (y + row) * WIDTH + x
            for (column in 0 until image.width) pixels[to + column] = premultiply(image.pixels[row * image.width + column])
        }
        describe(icon, 0, x, y)
        describe(icon, 1, image.width, image.height)
        describe(icon, 2, toFixed(image.centerX), toFixed(image.centerY))
        // The directory at the top always changes as well, but it is small. One range would span
        // everything in between, so the renderer uploads it by itself.
        changedFrom = minOf(changedFrom, y)
        changedTo = maxOf(changedTo, y + image.height)
    }

    /** True once the icon has its picture. */
    public fun isReady(icon: Int): Boolean = pixels[directoryIndex(icon) + 1] != 0

    internal fun left(icon: Int): Int = pixels[directoryIndex(icon)] and 0xFFFF
    internal fun top(icon: Int): Int = pixels[directoryIndex(icon)] ushr 16
    internal fun width(icon: Int): Int = pixels[directoryIndex(icon) + 1] and 0xFFFF
    internal fun height(icon: Int): Int = pixels[directoryIndex(icon) + 1] ushr 16
    internal fun centerX(icon: Int): Float = fromFixed(pixels[directoryIndex(icon) + 2] and 0xFFFF)
    internal fun centerY(icon: Int): Float = fromFixed(pixels[directoryIndex(icon) + 2] ushr 16)

    private fun findShelf(width: Int, height: Int): Int {
        var best = -1
        for (shelf in shelfTops.indices) {
            val room = shelfHeights[shelf]
            if (room < height || room > height * 3 / 2 + 8 || shelfWidths[shelf] + width > WIDTH) continue
            if (best < 0 || room < shelfHeights[best]) best = shelf
        }
        if (best >= 0) return best
        check(usedHeight + height <= MAX_HEIGHT) { "The map has no room for more icons" }
        while (usedHeight + height > this.height) pixels = pixels.copyOf(minOf(pixels.size * 2, WIDTH * MAX_HEIGHT))
        shelfTops += usedHeight
        shelfHeights += height
        shelfWidths += 0
        usedHeight += height
        return shelfTops.size - 1
    }

    private fun describe(icon: Int, part: Int, low: Int, high: Int) {
        pixels[directoryIndex(icon) + part] = low or (high shl 16)
    }

    private fun directoryIndex(icon: Int) = icon / ICONS_PER_ROW * WIDTH + icon % ICONS_PER_ROW * 3

    internal companion object {
        const val WIDTH = 2048
        const val MAX_HEIGHT = 4096
        private const val FIRST_HEIGHT = 256

        /** Each icon has three pixels in the top rows that say where it is, for the shader. */
        const val ICONS_PER_ROW = WIDTH / 3
        const val DIRECTORY_ROWS = 16
        private const val MAX_ICONS = ICONS_PER_ROW * DIRECTORY_ROWS

        /** Empty pixels between icons, so that a shrunk icon doesn't show its neighbours. */
        private const val PADDING = 8

        /** The centre is kept in eighths of a pixel and may lie outside the picture. */
        const val CENTER_STEPS = 8f
        const val CENTER_OFFSET = 32768

        private fun toFixed(value: Float) =
            (kotlin.math.round(value * CENTER_STEPS).toInt() + CENTER_OFFSET).coerceIn(0, 0xFFFF)

        private fun fromFixed(value: Int) = (value - CENTER_OFFSET) / CENTER_STEPS

        private fun premultiply(argb: Int): Int {
            val alpha = argb ushr 24
            val red = ((argb shr 16 and 0xFF) * alpha + 127) / 255
            val green = ((argb shr 8 and 0xFF) * alpha + 127) / 255
            val blue = ((argb and 0xFF) * alpha + 127) / 255
            return (alpha shl 24) or (blue shl 16) or (green shl 8) or red
        }
    }
}
