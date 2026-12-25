package aob.gis.charts

import aob.gis.map.IconImage
import aob.gis.text.toNumber
import aob.gis.text.toNumberOrNull

/**
 * The small pictures of a chart. They are our own drawings, after the simplified symbols that people know from ship
 * displays (S-52). Buoys and beacons are put together from their shape and colours.
 */
internal object ChartSymbols {
    /**
     * Draws a picture by its name: one of [SIMPLE], or
     * `buoy shape colours pattern`, `beacon shape colours pattern`, `top height shape colours` and `light colour`.
     */
    fun draw(name: String, colors: ChartColors, scale: Float): IconImage {
        val painter = ChartPainter(scale)
        val parts = name.split(' ')
        when (parts[0]) {
            "buoy" -> body(painter, BUOYS[parts[1].toInt()] ?: BUOYS.getValue(4), parts[2], parts[3], colors, isBuoy = true)
            "beacon" -> body(painter, BEACONS[parts[1].toInt()] ?: BEACONS.getValue(1), parts[2], parts[3], colors, isBuoy = false)
            "top" -> topMark(painter, parts[1].toNumber().toFloat(), parts[2].toInt(), parts[3], colors)
            "light" -> painter.area(FLARE, colors.light(parts[1].toInt()), colors.black, 0.8f)
            else -> simple(painter, SIMPLE[name] ?: SIMPLE.getValue("unknown"), colors)
        }
        return painter.draw()
    }

    /** How high above the place a mark on top of a buoy or beacon starts. */
    fun height(isBuoy: Boolean, shape: Int): Float {
        val body = (if (isBuoy) BUOYS else BEACONS).let { it[shape] ?: it.getValue(if (isBuoy) 4 else 1) }
        return -(1 until body.size step 2).minOf { body[it] } + 1
    }

    private fun colorsOf(list: String, colors: ChartColors) =
        list.split(',').mapNotNull { it.toIntOrNull() }.ifEmpty { listOf(7) }.map(colors::named)

    private fun body(painter: ChartPainter, points: FloatArray, colorList: String, pattern: String, colors: ChartColors, isBuoy: Boolean) {
        val named = colorsOf(colorList, colors)
        if (pattern.startsWith("2") && named.size > 1) {
            // Upright stripes, each colour twice. The bands are cut from the figure on its side.
            val turned = turn(points)
            stripes(turned, named + named).forEach { (band, color) -> painter.area(turn(band), color) }
        } else {
            stripes(points, named).forEach { (band, color) -> painter.area(band, color) }
        }
        painter.area(points, null, colors.black, 1f)
        // Where exactly it is.
        painter.area(ChartPainter.ellipse(0f, 0f, 1.8f), if (isBuoy) colors.white else colors.black, colors.black, 0.9f)
    }

    private fun turn(points: FloatArray) = FloatArray(points.size) { points[it xor 1] }

    private fun stripes(points: FloatArray, named: List<Int>): List<Pair<FloatArray, Int>> {
        val top = (1 until points.size step 2).minOf { points[it] }
        val bottom = (1 until points.size step 2).maxOf { points[it] }
        val step = (bottom - top) / named.size
        return named.mapIndexed { i, color -> ChartPainter.band(points, top + i * step, top + (i + 1) * step) to color }.filter { it.first.size >= 6 }
    }

    private fun topMark(painter: ChartPainter, height: Float, shape: Int, colorList: String, colors: ChartColors) {
        val color = colorsOf(colorList, colors).first()
        var bottom = -height
        // Two marks above each other take their colours from the list, if there is more than one.
        for (part in (TOPS[shape] ?: "o").reversed()) {
            when (part) {
                '^' -> painter.area(floatArrayOf(-4f, bottom, 0f, bottom - 6, 4f, bottom), color, colors.black, 0.8f)
                'v' -> painter.area(floatArrayOf(0f, bottom, -4f, bottom - 6, 4f, bottom - 6), color, colors.black, 0.8f)
                'o' -> painter.area(ChartPainter.ellipse(0f, bottom - 3, 3f), color, colors.black, 0.8f)
                'd' -> painter.area(floatArrayOf(0f, bottom, -4f, bottom - 4, 0f, bottom - 8, 4f, bottom - 4), color, colors.black, 0.8f)
                'b' -> painter.area(floatArrayOf(-3f, bottom, -3f, bottom - 6, 3f, bottom - 6, 3f, bottom), color, colors.black, 0.8f)
                'x' -> {
                    painter.line(floatArrayOf(-3.5f, bottom, 3.5f, bottom - 7), color, 2.2f)
                    painter.line(floatArrayOf(3.5f, bottom, -3.5f, bottom - 7), color, 2.2f)
                }
                '+' -> {
                    painter.line(floatArrayOf(-3.5f, bottom - 3.5f, 3.5f, bottom - 3.5f), color, 2.2f)
                    painter.line(floatArrayOf(0f, bottom, 0f, bottom - 7), color, 2.2f)
                }
            }
            bottom -= 7
        }
    }

    /** Draws a symbol from its text: a letter for the kind, the colours, a width if it is not 1, and then points. */
    private fun simple(painter: ChartPainter, text: String, colors: ChartColors) {
        for (part in text.split(';')) {
            val words = part.split(' ')
            val head = words[0]
            val numbers = FloatArray(words.size - 1) { words[it + 1].toNumber().toFloat() }
            val points = if (head[0] == 'o') ChartPainter.ellipse(numbers[0], numbers[1], numbers[2], numbers.getOrElse(3) { numbers[2] }) else numbers
            if (head[0] == 'l') {
                painter.line(points, checkNotNull(colors.letter(head[1])), head.drop(2).toNumberOrNull()?.toFloat() ?: 1f)
            } else {
                painter.area(points, colors.letter(head[1]), colors.letter(head[2]), head.drop(3).toNumberOrNull()?.toFloat() ?: 1f)
            }
        }
    }

    private fun figure(text: String) = text.split(' ').map { it.toNumber().toFloat() }.toFloatArray()

    private val FLARE = figure("0 0 3.5 10 6 14 10 16 14 15 16 12 15 7 11 4")

    /** By the attribute BOYSHP. */
    private val BUOYS = mapOf(
        1 to figure("-6 -2 0 -15 6 -2"),
        2 to figure("-5 -2 -5 -12 5 -12 5 -2"),
        3 to ChartPainter.ellipse(0f, -7.5f, 5.5f),
        4 to figure("-5 -2 -1.9 -7 -1.4 -17 1.4 -17 1.9 -7 5 -2"),
        5 to figure("-1.6 -2 -1.6 -18 1.6 -18 1.6 -2"),
        6 to figure("-7 -2 -7 -9 7 -9 7 -2"),
        7 to figure("-9 -2 -7 -8 -2 -8 -2 -13 2 -13 2 -8 7 -8 9 -2"),
        8 to figure("-1.6 -2 -1.6 -18 1.6 -18 1.6 -2"),
    )

    /** By the attribute BCNSHP. */
    private val BEACONS = mapOf(
        1 to figure("-1.5 0 -1.5 -16 1.5 -16 1.5 0"),
        2 to figure("-1 0 -1 -16 1 -16 1 0"),
        3 to figure("-4 0 -3 -16 3 -16 4 0"),
        4 to figure("-5 0 -2 -16 2 -16 5 0"),
        5 to figure("-3 0 -3 -14 3 -14 3 0"),
        6 to figure("-6 0 -4 -6 -2 -11 2 -11 4 -6 6 0"),
        7 to figure("-3 0 -2 -16 2 -16 3 0"),
    )

    /** The marks of TOPSHP from top to bottom: cones, balls, a diamond, a board and crosses. */
    private val TOPS = mapOf(
        1 to "^", 2 to "v", 3 to "o", 4 to "oo", 5 to "b", 6 to "b", 7 to "x", 8 to "+", 9 to "d", 10 to "v^", 11 to "^v", 12 to "d",
        13 to "^^", 14 to "vv", 15 to "x", 16 to "x", 17 to "+", 18 to "^o", 19 to "b", 20 to "b", 21 to "b", 22 to "b", 23 to "x", 24 to "^",
        25 to "v", 26 to "o", 27 to "+", 28 to "b", 29 to "o", 30 to "b", 31 to "b", 32 to "b", 33 to "b",
    )

    /** See [simple]. The letters are those of [letter]. */
    val SIMPLE: Map<String, String> = mapOf(
        "unknown" to "om- 0 0 1.5;o-m 0 0 5",
        "dot" to "ok- 0 0 2",
        "danger" to "oWk1.2 0 0 13 9",
        "danger-deep" to "o-g1 0 0 13 9",
        "isolated" to "omw 0 0 9;lw2.5 -5 -5 5 5;lw2.5 -5 5 5 -5",
        "wreck" to "oWk1 0 0 12 7;lk1.5 -8 0 8 0;lk1.5 -4 -3.5 -4 3.5;lk1.5 0 -5 0 5;lk1.5 4 -3.5 4 3.5",
        "wreck-safe" to "lk1.5 -8 0 8 0;lk1.5 -4 -3.5 -4 3.5;lk1.5 0 -5 0 5;lk1.5 4 -3.5 4 3.5",
        "wreck-hull" to "aLk1.2 -10 0 -7 5 7 5 9 0 2 0 -1 -9 -3 -8 -1 0;lk1 -13 5 13 5",
        "rock" to "oWk1 0 0 8;lk1.5 -5 0 5 0;lk1.5 0 -5 0 5",
        "rock-awash" to "oWk1 0 0 8;lk1.5 -5 0 5 0;lk1.5 -2.5 -4.5 2.5 4.5;lk1.5 2.5 -4.5 -2.5 4.5",
        "obstruction" to "oWk1 0 0 7",
        "obstruction-dry" to "oLk1.2 0 0 6",
        "foul" to "lk1.2 -5 -2 5 -2;lk1.2 -5 2 5 2;lk1.2 -2 -6 -3 6;lk1.2 3 -6 2 6",
        "anchor" to "om- 0 -9 2.2;lm1.8 0 -8 0 8;lm1.8 -5 -4 5 -4;lm1.8 -7 2 -5 6 0 8 5 6 7 2",
        "no-anchor" to "om- 0 -9 2.2;lm1.8 0 -8 0 8;lm1.8 -5 -4 5 -4;lm1.8 -7 2 -5 6 0 8 5 6 7 2;lm2 -9 9 9 -9",
        "no-entry" to "o-m2 0 0 9;lm3 -5 0 5 0",
        "ais" to "o-m1.5 0 0 9;lm1.5 0 -4 0 4;lm1.5 -4 0 4 0",
        "restricted" to "o-m1.5 0 0 8;lm1.5 0 -4 0 1;om- 0 4 1",
        "caution" to "a-m1.6 0 -10 -9 6 9 6;lm1.8 0 -5 0 1;om- 0 3.5 1",
        "pilot" to "o-m1.4 0 0 9;am- 0 -6 -4 0 0 6 4 0",
        "arrow" to "atm1 0 -22 -9 -8 -4 -8 -4 18 4 18 4 -8 9 -8",
        "arrow-track" to "lg1.5 0 16 0 -16;lg1.5 -4 -9 0 -16 4 -9",
        "current" to "lk1.2 0 16 0 -16;lk1.2 -4 -9 0 -16 4 -9;lk1.2 -4 -4 0 -11 4 -4",
        "radio" to "o-m1.4 0 0 9;om- 0 0 1.5",
        "racon" to "o-m1.4 0 0 11;om- 0 0 1.5",
        "fog" to "lm1.4 -5 -10 -9 -12;lm1.4 -5 -7 -9 -7;lm1.4 -5 -4 -9 -2",
        "station" to "oLm1.4 0 0 5;om- 0 0 1.5",
        "platform" to "abk1.4 -6 -6 6 -6 6 6 -6 6;ok- 0 0 1.5",
        "dolphin" to "abk1.2 -4 -4 4 -4 4 4 -4 4",
        "pile" to "obk1 0 0 2.5",
        "marina" to "o-m1.4 0 0 9;lm1.5 0 -6 0 3;am- 1 -6 1 1 6 1;lm1.5 -5 4 5 4",
        "harbour" to "o-m1.4 0 0 9;lm1.5 0 -5 0 5;lm1.5 -4 2 0 5 4 2;lm1.5 -3 -3 3 -3",
        "building" to "aBc1.2 -4 -4 4 -4 4 4 -4 4",
        "tank" to "oBc1.2 0 0 5;ok- 0 0 1",
        "crane" to "lk1.5 -4 6 -4 -6 6 -6;lk1 6 -6 6 0;lk1.5 -7 6 -1 6",
        "tower" to "aBk1.2 -4 0 -2 -16 2 -16 4 0;ok- 0 0 1.4",
        "chimney" to "aBk1.2 -3 0 -1.5 -16 1.5 -16 3 0;ok- 0 0 1.4;lk1 1 -18 4 -20 7 -19",
        "mast" to "lk1.4 -4 0 0 -18 4 0;ok- 0 0 1.4;lk1 -2.4 -7 2.4 -7",
        "monument" to "aBk1.2 -4 0 -4 -3 -2 -3 -1.5 -14 0 -17 1.5 -14 2 -3 4 -3 4 0;ok- 0 0 1.4",
        "church" to "aBk1.2 -5 0 -5 -8 5 -8 5 0;lk1.5 0 -8 0 -18;lk1.5 -3 -15 3 -15;ok- 0 0 1.4",
        "dome" to "aBk1.2 -5 0 -5 -7 -3 -11 0 -13 3 -11 5 -7 5 0;ok- 0 0 1.4",
        "windmill" to "lk1.5 0 0 0 -14;lk1.4 0 -14 0 -21;lk1.4 0 -14 6 -10;lk1.4 0 -14 -6 -10;ok- 0 0 1.4",
        "flag" to "lk1.4 0 0 0 -16;aBk1 0 -16 8 -13 0 -10;ok- 0 0 1.4",
        "daymark" to "awk1.2 -5 -4 0 -14 5 -4;ok- 0 0 1.4;lk1.2 0 0 0 -4",
        "kelp" to "lG1.4 -6 5 -3 0 -6 -5;lG1.4 0 5 3 0 0 -5;lG1.4 6 5 9 0 6 -5",
        "spring" to "o-k1 0 0 3;lk1 0 -3 0 -9;lk1 -4 -8 0 -3 4 -8",
        "fishing" to "lg1.4 -6 5 6 5;lg1.4 -5 5 -5 -4;lg1.4 0 5 0 -4;lg1.4 5 5 5 -4",
        "waves" to "lg1.2 -9 2 -6 -2 -3 2 0 -2 3 2 6 -2 9 2",
    )
}

/** The colours in the texts of symbols and styles. A minus stands for none. */
internal fun ChartColors.letter(letter: Char): Int? = when (letter) {
    'L' -> land
    'B' -> built
    'N' -> noData
    'W' -> veryShallow
    'D' -> drying
    'c' -> coast
    'g' -> line
    'k' -> black
    'w' -> white
    'm' -> magenta
    't' -> traffic
    'G' -> green
    'y' -> yellow
    'b' -> brown
    'l' -> blue
    else -> null
}
