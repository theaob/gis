package aob.gis.map

import aob.gis.text.toNumber

/**
 * Turns the groups of an [ItemClustering] into shapes for the graphics card. Every shape is a line
 * with round ends: a disc is a line without length, and digits are drawn stroke by stroke, so
 * markers need no font and no pictures.
 */
internal class ClusterMarkers {
    var records = IntArray(0)
        private set
    var count = 0
        private set

    // The marker being drawn.
    private var groupRecords = IntArray(0)
    private var group = 0

    fun build(clustering: ItemClustering) {
        count = 0
        groupRecords = clustering.groupRecords
        for (group in 0 until clustering.groupCount) {
            this.group = group
            val radius = clustering.radiusPixels(group)
            val total = clustering.itemCount(group)
            // Each colour is painted from its start to the end of the circle, over the one before.
            var before = 0
            clustering.forEachColor(group) { rgb, items ->
                add(0f, 0f, 0f, 0f, radius, before / total.toFloat(), rgb)
                before += items
            }
            add(0f, 0f, 0f, 0f, radius * INNER_RADIUS, 0f, INNER_RGB)
            addNumber(clustering.label(group), radius)
        }
    }

    private fun addNumber(label: String, radius: Float) {
        // As high as looks good, but never wider than the disc.
        val width = label.length * ADVANCE - (ADVANCE - GLYPH_WIDTH)
        val unit = radius * minOf(0.62f / GLYPH_HEIGHT, 1.4f / width)
        var left = -width / 2
        for (character in label) {
            val strokes = GLYPHS[if (character == 'k') 10 else character - '0']
            for (line in strokes) {
                for (i in 0 until line.size - 2 step 2) {
                    add(
                        (left + line[i]) * unit, (line[i + 1] - GLYPH_HEIGHT / 2) * unit,
                        (left + line[i + 2]) * unit, (line[i + 3] - GLYPH_HEIGHT / 2) * unit,
                        STROKE * unit, 0f, TEXT_RGB,
                    )
                }
            }
            left += ADVANCE
        }
    }

    private fun add(x0: Float, y0: Float, x1: Float, y1: Float, radius: Float, start: Float, rgb: Int) {
        if ((count + 1) * RECORD_SIZE > records.size) records = records.copyOf(maxOf(1024 * RECORD_SIZE, records.size * 2))
        val at = count++ * RECORD_SIZE
        val group = group * MovingItems.RECORD_SIZE
        records[at] = groupRecords[group + MovingItems.X]
        records[at + 1] = groupRecords[group + MovingItems.Y]
        records[at + 2] = groupRecords[group + MovingItems.VELOCITY_X]
        records[at + 3] = groupRecords[group + MovingItems.VELOCITY_Y]
        records[at + 4] = groupRecords[group + MovingItems.TIME]
        records[at + 5] = (0xFF shl 24) or (rgb and 0xFF shl 16) or (rgb and 0xFF00) or (rgb shr 16 and 0xFF)
        records[at + 6] = x0.toRawBits()
        records[at + 7] = y0.toRawBits()
        records[at + 8] = x1.toRawBits()
        records[at + 9] = y1.toRawBits()
        records[at + 10] = radius.toRawBits()
        records[at + 11] = start.toRawBits()
    }

    companion object {
        const val RECORD_SIZE = 12
        const val INNER_RADIUS = 0.8f
        const val INNER_RGB = 0x10222D
        const val TEXT_RGB = 0xFFFFFF

        private const val GLYPH_WIDTH = 4f
        private const val GLYPH_HEIGHT = 6f
        private const val ADVANCE = 5.6f
        private const val STROKE = 0.5f

        /** Lines of `x, y` points for 0 to 9 and k, on a grid of 4 by 6 with y up. */
        private val GLYPHS = listOf(
            "1.3 6 2.7 6 3.6 5.2 4 3.8 4 2.2 3.6 0.8 2.7 0 1.3 0 0.4 0.8 0 2.2 0 3.8 0.4 5.2 1.3 6",
            "0.7 4.9 2.2 6 2.2 0",
            "0.1 4.6 0.5 5.5 1.4 6 2.6 6 3.5 5.5 3.8 4.6 3.5 3.5 0 0 4 0",
            "0.2 5.2 1.2 6 2.7 6 3.6 5.4 3.7 4.4 3.2 3.5 2.2 3.2 1.4 3.2;2.2 3.2 3.4 2.8 4 1.8 3.8 0.8 2.8 0 1.2 0 0 0.8",
            "3 0 3 6 0 1.7 4 1.7",
            "3.7 6 0.7 6 0.4 3.2 1.4 3.7 2.6 3.7 3.6 3.1 4 2 3.7 0.8 2.7 0 1.2 0 0.1 0.7",
            "3.6 5.4 2.7 6 1.7 6 0.6 5.1 0 3.4 0 1.9 0.4 0.7 1.4 0 2.6 0 3.6 0.7 4 1.9 3.6 3 2.6 3.7 1.4 3.7 0.4 3 0 1.9",
            "0 6 4 6 1.4 0",
            "1.3 3.2 0.4 3.8 0.2 4.7 0.6 5.6 1.4 6 2.6 6 3.4 5.6 3.8 4.7 3.6 3.8 2.7 3.2 1.3 3.2 0.3 2.6 0 1.6 0.4 0.5 1.4 0 2.6 0 3.6 0.5 4 1.6 3.7 2.6 2.7 3.2",
            "0.4 0.6 1.3 0 2.3 0 3.4 0.9 4 2.6 4 4.1 3.6 5.3 2.6 6 1.4 6 0.4 5.3 0 4.1 0.4 3 1.4 2.3 2.6 2.3 3.6 3 4 4.1",
            "0.3 0 0.3 6;3.4 4.1 0.3 1.6;1.4 2.5 3.7 0",
        ).map { glyph -> glyph.split(';').map { line -> line.split(' ').map { it.toNumber().toFloat() }.toFloatArray() } }
    }
}
