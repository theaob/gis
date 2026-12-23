package aob.gis.map

import kotlin.math.ceil

/**
 * Items that stand out on the map, such as the ones a user picked in a list. Each gets the four
 * corners of a frame around it, which moves with the item. Set it as [MapScene.highlights].
 *
 * With clustering, items in a group have no frame of their own. Use `highlights::contains` in
 * [ItemClustering]'s `keepSingle` to keep highlighted items out of groups.
 *
 * @param icons the atlas of the scene, which gets a picture of the frame.
 * @param sizePixels width of the frame, for icons that are drawn at their full size.
 * @param minimumScale how small the frame may get if icons are drawn smaller than their pictures.
 */
public class ItemHighlights(
    internal val items: MovingItems,
    internal val icons: IconAtlas,
    sizePixels: Float = 56f,
    lineWidth: Float = 3f,
    rgb: Int = 0xFFD166,
    private val minimumScale: Float = 0.6f,
) {
    internal val icon = icons.add(frame(ceil(sizePixels).toInt(), lineWidth, rgb))
    private var chosen = IntArray(0)
    private var isChosen = BooleanArray(items.capacity)

    /** Number of highlighted items. */
    public var count: Int = 0
        private set

    internal var records = IntArray(0)
        private set
    internal var drawnCount = 0
        private set

    init {
        items.onResize += { capacity ->
            isChosen = isChosen.copyOf(capacity)
            var kept = 0
            for (i in 0 until count) if (chosen[i] < capacity) chosen[kept++] = chosen[i]
            count = kept
        }
    }

    /** Highlights these items and no others. */
    public fun set(items: IntArray) {
        for (i in 0 until count) isChosen[chosen[i]] = false
        count = 0
        if (chosen.size < items.size) chosen = IntArray(items.size)
        for (item in items) {
            if (isChosen[item]) continue
            isChosen[item] = true
            chosen[count++] = item
        }
    }

    public fun clear(): Unit = set(IntArray(0))

    public operator fun contains(item: Int): Boolean = isChosen[item]

    internal fun item(index: Int): Int = chosen[index]

    internal fun scale(iconScale: Float): Float = maxOf(iconScale, minimumScale)

    /** Copies the records of the items, so that the graphics card moves the frames like the items. */
    internal fun build(clustering: ItemClustering?) {
        val size = MovingItems.RECORD_SIZE
        if (records.size < count * size) records = IntArray(chosen.size * size)
        drawnCount = 0
        for (i in 0 until count) {
            val item = chosen[i]
            if (clustering != null && clustering.groupOf(item) >= 0) continue
            val to = drawnCount++ * size
            items.records.copyInto(records, to, item * size, (item + 1) * size)
            records[to + MovingItems.ICON] = icon
        }
    }

    private companion object {
        const val OUTLINE = 0xC0 shl 24

        /** Four corners with a dark edge, so that they can be seen on any map. */
        fun frame(size: Int, lineWidth: Float, rgb: Int): IconImage {
            val arm = size * 0.3f
            val pixels = IntArray(size * size)
            for (y in 0 until size) for (x in 0 until size) {
                // Distance to the nearest edges, so that all corners are the same.
                val across = minOf(x, size - 1 - x)
                val down = minOf(y, size - 1 - y)
                val near = minOf(across, down)
                val far = maxOf(across, down)
                pixels[y * size + x] = when {
                    near >= 1 && near < lineWidth + 1 && far < arm - 1 -> (0xFF shl 24) or rgb
                    near < lineWidth + 2 && far < arm -> OUTLINE
                    else -> 0
                }
            }
            return IconImage(size, size, pixels)
        }
    }
}
