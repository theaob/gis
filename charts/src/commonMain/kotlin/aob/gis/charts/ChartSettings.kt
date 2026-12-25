package aob.gis.charts

import aob.gis.geometry.Bounds

/** The colours of a chart. The bright one is for daylight, and the others don't dazzle in the dark. */
public enum class ChartPalette { DAY, DUSK, NIGHT }

/** How much a chart shows, as on the display of a ship. Each step contains the ones before. */
public enum class ChartDetail {
    /** Coast, safety contour, dangers and traffic separation. Never enough to navigate. */
    BASE,

    /** Also buoys, lights, fairways, and restricted and other areas. */
    STANDARD,

    /** Everything, with soundings, all contours, cables and the ground of the sea. */
    ALL,
}

/**
 * How a [ChartLayer] draws its charts. Depths are in metres below the zero of the chart.
 *
 * @param safetyDepth how deep the water must be for the ship. The next deeper contour is the safety contour, drawn bold.
 *   Soundings that are not deeper are dark, and dangers above it stand out.
 * @param shallowDepth and [deepDepth] divide the colours of the water further. They lie on both sides of [safetyDepth].
 * @param inFeet writes depths in feet.
 * @param measuredAreas places where a layer below the charts shows the measured depths, for example of an S-102 file, in
 *   degrees. Water that touches one of them gets no colour of its own.
 */
public data class ChartSettings(
    public val palette: ChartPalette = ChartPalette.DAY,
    public val detail: ChartDetail = ChartDetail.ALL,
    public val safetyDepth: Double = 10.0,
    public val shallowDepth: Double = 5.0,
    public val deepDepth: Double = 30.0,
    public val showsSoundings: Boolean = true,
    public val showsTexts: Boolean = true,
    public val inFeet: Boolean = false,
    public val measuredAreas: List<Bounds> = emptyList(),
) {
    init {
        require(shallowDepth <= safetyDepth && safetyDepth <= deepDepth) { "The depths must be in order: shallow, safety, deep" }
    }

    /**
     * The colours of the water, `0xRRGGBB`, each with the depth from which it counts. The first one is for all ground that
     * falls dry.
     */
    public val waterColors: List<Pair<Double, Int>>
        get() = with(ChartColors.of(palette)) {
            listOf(Double.NEGATIVE_INFINITY to drying, 0.0 to veryShallow, shallowDepth to shallow, safetyDepth to medium, deepDepth to deep)
        }
}

/** Colours by what they mean, `0xRRGGBB`. */
internal class ChartColors(
    val drying: Int, val veryShallow: Int, val shallow: Int, val medium: Int, val deep: Int, val land: Int, val built: Int, val noData: Int,
    val coast: Int, val contour: Int, val safety: Int, val line: Int, val black: Int, val gray: Int, val white: Int,
    val magenta: Int, val traffic: Int, val red: Int, val green: Int, val yellow: Int, val orange: Int, val brown: Int, val blue: Int,
    val sounding: Int, val shallowSounding: Int, val text: Int,
) {
    /** The colour of a buoy, a light and so on, by its number in the attribute COLOUR. */
    fun named(number: Int): Int = when (number) {
        1 -> white
        2 -> black
        3 -> red
        4 -> green
        5 -> blue
        6 -> yellow
        7 -> gray
        8 -> brown
        9 -> orange
        10, 12 -> magenta
        11 -> orange
        13 -> red
        else -> gray
    }

    /** The colour of the light itself. White ones are yellow on charts. */
    fun light(number: Int): Int = when (number) {
        3 -> red
        4 -> green
        5 -> blue
        1, 6, 9, 11 -> yellow
        else -> magenta
    }

    companion object {
        private val DAY = ChartColors(
            drying = 0x8FB79B, veryShallow = 0x73B6EF, shallow = 0x98C5F2, medium = 0xBAD5E1, deep = 0xD4EAEE,
            land = 0xE3D3A0, built = 0xD2B877, noData = 0x93AEBB,
            coast = 0x525A5C, contour = 0x7D898C, safety = 0x3A4245, line = 0x7D898C, black = 0x070707, gray = 0x7D898C, white = 0xFFFFFF,
            magenta = 0xC545C3, traffic = 0xD3A6E9, red = 0xE8384F, green = 0x2DB84C, yellow = 0xF4DA48, orange = 0xEB7D36, brown = 0xA9803A, blue = 0x3A78F0,
            sounding = 0x6A7679, shallowSounding = 0x070707, text = 0x101010,
        )
        private val DUSK = ChartColors(
            drying = 0x37504A, veryShallow = 0x1F4F77, shallow = 0x1C4263, medium = 0x17344D, deep = 0x10222F,
            land = 0x4B432C, built = 0x5C4F30, noData = 0x2C373C,
            coast = 0x9AA5A8, contour = 0x54666F, safety = 0xA9BCC4, line = 0x74858C, black = 0xC6D0D3, gray = 0x7D8A8F, white = 0xD5DCDE,
            magenta = 0xB04FAE, traffic = 0x6C4A7E, red = 0xC9374A, green = 0x2E9E48, yellow = 0xC7B13C, orange = 0xC26A30, brown = 0x8C6C34, blue = 0x3C6CC8,
            sounding = 0x7F9098, shallowSounding = 0xD5DCDE, text = 0xC9D3D6,
        )
        private val NIGHT = ChartColors(
            drying = 0x142320, veryShallow = 0x0B2338, shallow = 0x0A1C2D, medium = 0x071521, deep = 0x030A10,
            land = 0x211D12, built = 0x2A2415, noData = 0x12181B,
            coast = 0x4B5356, contour = 0x26323A, safety = 0x59666C, line = 0x39444A, black = 0x5E686C, gray = 0x394246, white = 0x6B7376,
            magenta = 0x592859, traffic = 0x35253E, red = 0x6E1E29, green = 0x175226, yellow = 0x655A1F, orange = 0x613518, brown = 0x46361A, blue = 0x1E3664,
            sounding = 0x3E494E, shallowSounding = 0x6B7376, text = 0x5E686C,
        )

        fun of(palette: ChartPalette): ChartColors = when (palette) {
            ChartPalette.DAY -> DAY
            ChartPalette.DUSK -> DUSK
            ChartPalette.NIGHT -> NIGHT
        }
    }
}
