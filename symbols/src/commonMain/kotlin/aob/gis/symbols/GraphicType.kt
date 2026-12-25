package aob.gis.symbols

import aob.gis.geometry.Bounds
import aob.gis.map.LocalPlane
import aob.gis.map.ShapeStyle
import aob.gis.map.SymbolDrawing
import aob.gis.map.SymbolSketch

/**
 * A line or an area of MIL-STD-2525D or APP-6D, such as a phase line or an engagement area. A [GraphicSource]
 * has the list of them.
 *
 * @param standard the standard that it is from.
 * @param entity the six digits that name it in a [SymbolCode].
 * @param name its name in the standard. Some only make sense with the [path], such as "Circular".
 * @param path the groups that it is in, from the widest to the nearest.
 * @param isArea false for a line. Names stay level in an area, and follow a line.
 * @param amplifiers the texts that it can have.
 */
public class GraphicType internal constructor(
    public val standard: SymbolStandard,
    public val entity: String,
    public val name: String,
    public val path: List<String>,
    public val isArea: Boolean,
    public val amplifiers: Set<Amplifier>,
    /** True if the standard shows the size of a unit on it. */
    public val hasSize: Boolean,
    internal val rule: Int,
    leastPoints: Int,
    mostPoints: Int,
) {
    /** What it is drawn from. */
    public val sketch: SymbolSketch = when (rule) {
        in OPEN_AREAS -> SymbolSketch.AREA
        CORRIDOR1 -> SymbolSketch.CORRIDOR
        RECTANGULAR1, RECTANGULAR2, RECTANGULAR3, POINT17 -> SymbolSketch.RECTANGLE
        CIRCULAR1, CIRCULAR2 -> SymbolSketch.CIRCLE
        ELLIPSE1 -> SymbolSketch.ELLIPSE
        ARC1, POINT18 -> SymbolSketch.SECTOR
        else -> SymbolSketch.LINE
    }
    public val minPoints: Int = maxOf(leastPoints, if (sketch == SymbolSketch.AREA) 3 else 2)
    public val maxPoints: Int = maxOf(mostPoints, minPoints)

    /** The name with as much of the path as it takes to understand it. */
    public val fullName: String get() = if (path.size > 1) "${path.drop(1).joinToString(", ")}: $name" else name

    /** Says which point goes where. */
    public val hint: String get() = OWN_HINTS[entity] ?: HINTS[rule] ?: when (sketch) {
        SymbolSketch.AREA -> "Click around the area. Right-click or click the first point to finish."
        SymbolSketch.CORRIDOR -> "Click along the middle of the corridor. Right-click or click the last point again to finish. Its width can be dragged afterwards."
        SymbolSketch.RECTANGLE -> "Drag from corner to corner. It can be turned afterwards."
        SymbolSketch.CIRCLE -> "Drag from the centre to the edge."
        SymbolSketch.ELLIPSE -> "Drag from the centre to a corner of the box around it."
        SymbolSketch.SECTOR -> "Drag from the centre in the direction of the search."
        SymbolSketch.LINE -> when (maxPoints) {
            2 -> "Click the two ends."
            in 3..8 -> "Click $maxPoints points."
            else -> "Click along the line. Right-click or click the last point again to finish."
        }
    }

    /** True if a long one is drawn only around the screen. The others look the same at any length. */
    internal val isRepeating: Boolean get() = sketch == SymbolSketch.CORRIDOR || sketch == SymbolSketch.AREA ||
        (sketch == SymbolSketch.LINE && mostRepeat)

    private val mostRepeat = mostPoints > 50

    /** The code of this graphic. [size] only matters if [hasSize] is true. */
    public fun code(
        identity: Identity = Identity.FRIEND, status: Status = Status.PRESENT, size: Size = Size.NONE,
    ): SymbolCode = SymbolCode.of(identity, SymbolSet.CONTROL_MEASURE, entity, status = status, size = size, standard = standard)

    override fun toString(): String = fullName

    internal companion object {
        // The draw rules of the standard, with the numbers that both libraries give them.
        val OPEN_AREAS = setOf(101, 102, 103, 104, 109, 110, 120, 123)
        const val POINT17 = 217
        const val POINT18 = 218
        const val CORRIDOR1 = 401
        const val ELLIPSE1 = 701
        const val RECTANGULAR1 = 801
        const val RECTANGULAR2 = 802
        const val RECTANGULAR3 = 803
        const val CIRCULAR1 = 901
        const val CIRCULAR2 = 902
        const val ARC1 = 1001

        private const val ARROW = "Click the tip of the arrow, then its rear."
        private const val OPENING = "Click the two ends of the opening, then the rear."
        private const val CIRCLE = "Click the centre, then the start of the circle."
        private const val THREE_ARROWS = "Click the two ends of the front, then the point that sets the length."
        private const val VERTEX = "Click the corner, then the tips of the two arrows."
        private const val SIDES = "Click the two ends, then the point that sets the width."
        private const val GAP = "Click the two ends of one side, then the two ends of the other side."
        private const val HOOK = "Click the tip of the arrow, the end of its straight part, then the other end of the bend."
        private const val BACK = "Click the tip of the arrow, then the two ends of the line behind it."

        /** By entity, for those that look unlike the others with their draw rule. */
        private val OWN_HINTS = mapOf(
            "230100" to "Click the corner, then the two ends.",
            "230200" to "Click the corner, then the two ends.",
            "343300" to "Click the tip of the arrow, the end of its straight part, the start of the other side, then its end.",
        )

        private val HINTS = mapOf(
            105 to "Click the two ends of the opening, then the end of the arrow.",
            106 to CIRCLE, 115 to CIRCLE, 116 to CIRCLE, 119 to CIRCLE,
            107 to BACK, 329 to BACK,
            108 to "Click the two ends of the line at the back, then the tips of the two arrows.",
            111 to "Click the two ends of the front, then the end of the stem.",
            124 to "Click the two ends of the front, then the end of the stem.",
            112 to THREE_ARROWS, 125 to THREE_ARROWS, 323 to THREE_ARROWS,
            113 to "Click the two ends of the straight side.",
            114 to "Click the centre, then the edge of each circle.",
            117 to "Click the two ends of the front, then the rear.",
            118 to "Click the tip and the end of the first arrow, then the tip and the end of the second.",
            121 to VERTEX, 303 to VERTEX,
            126 to "Click around the inner zone, then around the outer zone with as many points. " +
                "Right-click or click the last point again to finish.",
            212 to OPENING, 322 to OPENING,
            305 to "Click the origin, then the direction.",
            309 to ARROW, 320 to ARROW, 325 to ARROW, 328 to ARROW,
            310 to "Click the tip of the arrow, its rear, then the side of the bend.",
            311 to GAP, 316 to GAP,
            312 to SIDES, 317 to SIDES,
            314 to "Click the tips of the two arrows.", 318 to "Click the tips of the two arrows.",
            324 to HOOK,
            326 to "Click the corner, then the tips of the two arrows. Or click tip, end, end and tip of two arrows.",
            327 to "Click the centre of the circle, the tip of the arrow, then the side of the bend. Right-click to finish.",
            330 to "Click the tip of the arrow, its end, then the point that sets the size of the arrowhead.",
            331 to "Click the two ends of the straight part, the tip of the arrow further along it, then the side of the bend.",
            332 to "Click the end of the straight part, the middle of the bend, then the tip of the arrow.",
            333 to "Click the two ends of the straight part, then the tip of the arrow after the bend.",
            350 to "Click where the line goes, then its two ends.",
            501 to "Click the tip of the arrow, then back along the axis. The last point sets the width. Right-click or click it again to finish.",
            502 to "Click the tip of the arrow, then back along the axis. The last point sets the width. Right-click or click it again to finish.",
        )
    }
}

/** What a [GraphicSource] has to draw. */
public class GraphicRequest internal constructor(
    public val code: SymbolCode,
    /** Longitude and latitude of each anchor point. */
    public val points: DoubleArray,
    public val texts: Map<Amplifier, String>,
    /** Metres, such as a radius or a width. */
    public val distances: DoubleArray,
    /** Degrees, or mils for a rectangular target, clockwise from north. */
    public val azimuths: DoubleArray,
    /** Metres. */
    public val altitudes: DoubleArray,
    public val style: ShapeStyle,
    public val plane: LocalPlane,
    public val clip: Bounds?,
    public val pixelScale: Float,
) {
    /**
     * The pixels of a place. Both libraries take a point at exactly 0, 0 for a missing one, and one of
     * the anchor points often is in the middle of the plane, so that one moves a little.
     */
    internal fun toPixels(longitude: Double, latitude: Double): DoubleArray {
        val pixels = plane.toPixels(doubleArrayOf(longitude, latitude))
        if (pixels[0] == 0.0 && pixels[1] == 0.0) pixels[0] = 0.01
        return pixels
    }
}

/** Draws lines and areas. The desktop has `JavaSymbolSource` and the browser `loadSymbolSource`. */
public interface GraphicSource {
    /** All lines and areas of the [standard], in its order. */
    public fun graphicTypes(standard: SymbolStandard = SymbolStandard.MIL_STD_2525D): List<GraphicType>

    /** The one with this code, or null if it is something else, such as a unit. */
    public fun graphicType(code: SymbolCode): GraphicType? {
        if (code.symbolSet != SymbolSet.CONTROL_MEASURE) return null
        return graphicTypes(code.standard ?: SymbolStandard.MIL_STD_2525D).find { it.entity == code.entity }
    }

    /** Returns null if it cannot be drawn. */
    public fun draw(request: GraphicRequest): SymbolDrawing?
}
