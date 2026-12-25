package aob.gis.charts

import aob.gis.geometry.Bounds
import aob.gis.map.FillPattern
import aob.gis.map.LineDash
import aob.gis.map.LineForm
import aob.gis.map.LineMark
import aob.gis.map.Mark
import aob.gis.map.PictureMark
import aob.gis.map.PolygonForm
import aob.gis.map.Shape
import aob.gis.map.ShapeStyle
import aob.gis.map.TextMark
import aob.gis.text.toNumberOrNull
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/** An area or a line, ready for the map. It is shown when the map is at 1 : [smallestScale] or larger. */
internal class DrawnShape(val shape: Shape, val bounds: Bounds, val order: Int, val smallestScale: Double)

internal enum class MarkKind { SYMBOL, TEXT }

/** What lies at one place. Of symbols or texts that would cover each other, only the one with the lowest [rank] is shown. */
internal class DrawnMark(
    val marks: List<Mark>, val longitude: Double, val latitude: Double, val kind: MarkKind, val rank: Int, val smallestScale: Double,
    /** The size of the area that it names in degrees, or 0. A text that is wider is not shown. */
    val room: Double = 0.0,
)

/** The soundings of a feature. Their texts are only made when they are shown. */
internal class DrawnSoundings(val feature: ChartFeature, val smallestScale: Double)

/** A cell in the colours and symbols of some [ChartSettings]. */
internal class DrawnCell(
    val cell: ChartCell,
    val settings: ChartSettings,
    /** From bottom to top. */
    val shapes: List<DrawnShape>,
    val marks: List<DrawnMark>,
    val soundings: List<DrawnSoundings>,
)

/**
 * Decides how the things in a chart look. It follows the ideas of the S-52 standard for ship displays, in a simpler form:
 * the same colours of the water around the safety contour, and the same order of what covers what.
 */
internal class Portrayal(private val cell: ChartCell, private val settings: ChartSettings) {
    private val colors = ChartColors.of(settings.palette)
    private val shapes = ArrayList<DrawnShape>()
    private val marks = ArrayList<DrawnMark>()
    private val soundings = ArrayList<DrawnSoundings>()

    /** Heights of the buoys and beacons, by their place, for the marks on top of them. */
    private val heights = HashMap<Pair<Double, Double>, Float>()

    private fun shows(detail: ChartDetail) = settings.detail >= detail

    /** Does the work in small steps, so that the map can draw in between. */
    fun steps(): Sequence<Unit> = sequence {
        for (feature in cell.features) {
            val isBuoy = feature.type.startsWith("BOY") || feature.type in FLOATING
            if (feature.geometry != ChartGeometry.POINT || !(isBuoy || feature.type.startsWith("BCN"))) continue
            val shape = shapeOf(feature)
            heights[feature.points[0] to feature.points[1]] = ChartSymbols.height(isBuoy, shape)
        }
        for ((i, feature) in cell.features.withIndex()) {
            draw(feature)
            if (i % 50 == 49) yield(Unit)
        }
        addLights()
        yield(Unit)
        addSafetyContour()
        shapes.sortBy { it.order }
    }

    fun result() = DrawnCell(cell, settings, shapes, marks, soundings)

    private fun draw(feature: ChartFeature) {
        when (feature.type) {
            "DEPARE", "DRGARE" -> if (feature.geometry == ChartGeometry.AREA) {
                if (settings.measuredAreas.none { ChartLayer.meets(feature.bounds, it) }) fill(feature, 0, waterColor(feature))
                // Dredged areas have a dashed edge.
                if (feature.type == "DRGARE" && shows(ChartDetail.STANDARD)) line(feature, 32, ShapeStyle(colors.line, lineWidth = 1f, dash = LineDash.DASHED))
            }
            "DEPCNT" -> if (shows(ChartDetail.ALL)) drawContour(feature)
            "SOUNDG" -> if (shows(ChartDetail.ALL) && settings.showsSoundings) soundings += DrawnSoundings(feature, smallestScale(feature))
            "OBSTRN", "WRECKS", "UWTROC" -> drawDanger(feature)
            "TOPMAR" -> if (shows(ChartDetail.STANDARD) && feature.geometry == ChartGeometry.POINT) {
                val height = heights[feature.points[0] to feature.points[1]] ?: 0f
                picture(feature, "top $height ${feature.number("TOPSHP")?.toInt() ?: 3} ${feature["COLOUR"].orEmpty()}")
            }
            "TSSLPT", "TSSRON" -> {
                plain(feature)
                val angle = feature.number("ORIENT")
                if (angle != null) picture(feature, "arrow", angle)
            }
            "FAIRWY", "RECTRC", "DWRTPT", "RCTLPT", "TWRTPT" -> {
                plain(feature)
                val angle = feature.number("ORIENT")
                // Traffic in both directions has no arrow.
                if (angle != null && feature["TRAFIC"] != "4" && shows(ChartDetail.STANDARD)) picture(feature, "arrow-track", angle)
            }
            "CURENT", "TS_FEB" -> if (shows(ChartDetail.ALL)) picture(feature, "current", feature.number("ORIENT") ?: return)
            "SBDARE" -> if (shows(ChartDetail.ALL)) text(feature, groundText(feature), 8, colors.sounding)
            "LNDELV" -> {
                plain(feature)
                if (shows(ChartDetail.ALL)) feature["ELEVAT"]?.let { text(feature, it, 7, colors.brown) }
            }
            "LIGHTS" -> Unit
            "LNDMRK", "SILTNK" -> {
                plain(feature)
                val category = if (feature.type == "SILTNK") "tank" else LANDMARKS[feature.list("CATLMK").firstOrNull()] ?: "building"
                if (feature.geometry == ChartGeometry.POINT && shows(ChartDetail.STANDARD)) picture(feature, category)
                name(feature)
            }
            "MORFAC" -> {
                plain(feature)
                if (feature.geometry == ChartGeometry.POINT && shows(ChartDetail.STANDARD)) picture(
                    feature, when (feature["CATMOR"]) {
                        "7" -> "buoy ${feature.number("BOYSHP")?.toInt() ?: 6} ${feature["COLOUR"] ?: "7"} 1"
                        "5" -> "pile"
                        else -> "dolphin"
                    },
                )
            }
            "RESARE" -> {
                plain(feature)
                if (shows(ChartDetail.STANDARD)) {
                    val rules = feature.list("RESTRN")
                    picture(feature, if (rules.any { it in ENTRY }) "no-entry" else if (rules.any { it in ANCHORING }) "no-anchor" else "restricted")
                }
            }
            "BRIDGE", "CBLOHD", "PIPOHD", "CONVYR" -> {
                plain(feature)
                val height = feature["VERCLR"] ?: feature["VERCSA"] ?: feature["VERCCL"]
                if (height != null && shows(ChartDetail.STANDARD)) text(feature, "clr $height m", 2, colors.text)
            }
            else -> when {
                feature.type.startsWith("BOY") || feature.type in FLOATING -> drawBody(feature, "buoy")
                feature.type.startsWith("BCN") -> drawBody(feature, "beacon")
                else -> plain(feature)
            }
        }
    }

    // ---- Kinds of features

    /** Draws a feature with its line in [STYLES]. */
    private fun plain(feature: ChartFeature) {
        val style = STYLES[feature.type]
        if (style == null) {
            // Something is there, but nobody has said how it looks. A click tells what it is.
            if (feature.geometry == ChartGeometry.POINT && shows(ChartDetail.ALL) && !feature.type.startsWith("M_")) picture(feature, "unknown")
            return
        }
        if (!shows(style.detail)) return
        val fill = colors.letter(style.fill)
        if (feature.geometry == ChartGeometry.AREA && fill != null) fill(feature, style.order, fill, style.pattern, style.opacity)
        val line = colors.letter(style.line)
        if (line != null) line(feature, style.order + 20, ShapeStyle(line, lineWidth = style.width, dash = style.dash))
        if (style.symbol.isNotEmpty() && (feature.geometry == ChartGeometry.POINT || style.isSymbolInArea)) picture(feature, style.symbol)
        if (style.isNamed) name(feature)
    }

    private fun waterColor(feature: ChartFeature): Int {
        val from = feature.number("DRVAL1") ?: -1.0
        val to = feature.number("DRVAL2") ?: (from + 0.01)
        return when {
            from >= settings.deepDepth && to > settings.deepDepth -> colors.deep
            from >= settings.safetyDepth && to > settings.safetyDepth -> colors.medium
            from >= settings.shallowDepth && to > settings.shallowDepth -> colors.shallow
            from >= 0 && to > 0 -> colors.veryShallow
            else -> colors.drying
        }
    }

    private fun drawContour(feature: ChartFeature) {
        line(feature, 32, ShapeStyle(colors.contour, lineWidth = 1f))
        val depth = feature.number("VALDCO") ?: return
        val longest = feature.lines.maxByOrNull { it.size } ?: return
        if (!settings.showsTexts || longest.size < 6) return
        val middle = longest.size / 4 * 2
        val text = depthText(longest[middle], longest[middle + 1], depth, colors.sounding, haloRgb = colors.medium)
        add(feature, text, longest[middle], longest[middle + 1], MarkKind.TEXT, 9)
    }

    /** The edges between water that is deep enough and water that is not. */
    private fun addSafetyContour() {
        val safe = HashSet<Int>()
        val unsafe = HashSet<Int>()
        for (feature in cell.features) {
            if (feature.geometry != ChartGeometry.AREA || feature.type != "DEPARE" && feature.type != "DRGARE") continue
            val group = if ((feature.number("DRVAL1") ?: -1.0) >= settings.safetyDepth) safe else unsafe
            for (edge in feature.edges) group += edge
        }
        val style = ShapeStyle(colors.safety, lineWidth = 2.5f)
        for (edge in safe) if (edge in unsafe) {
            val points = cell.edges[edge]
            shapes += DrawnShape(Shape(LineForm(points), style), ChartFeature("", emptyMap(), ChartGeometry.LINE, lines = listOf(points)).bounds, 45, ANY_SCALE)
        }
    }

    private fun drawDanger(feature: ChartFeature) {
        val depth = feature.number("VALSOU")
        val waterLevel = feature["WATLEV"]
        val isWreck = feature.type == "WRECKS"
        val category = feature[if (isWreck) "CATWRK" else "CATOBS"]
        val isHarmless = depth?.let { it > settings.safetyDepth } ?: (isWreck && category == "1" || category == "7")
        if (feature.geometry != ChartGeometry.POINT) {
            if (!shows(if (isHarmless) ChartDetail.ALL else ChartDetail.BASE)) return
            if (feature.geometry == ChartGeometry.AREA) {
                val color = if (waterLevel == "1" || waterLevel == "2") colors.land else if (isHarmless) null else colors.veryShallow
                if (color != null) fill(feature, 12, color)
            }
            line(feature, 40, ShapeStyle(colors.black, lineWidth = 1.5f, dash = LineDash.DOTTED))
            val (x, y) = feature.middle
            if (depth != null) add(feature, depthText(x, y, depth, soundingColor(depth)), x, y, MarkKind.TEXT, 1)
            return
        }
        val x = feature.points[0]
        val y = feature.points[1]
        // Where the ship can go, a danger must stand out.
        val isAlone = !isHarmless && waterLevel != "1" && waterLevel != "2" && (depthAround(x, y) ?: -1.0) >= settings.safetyDepth
        if (!shows(if (isAlone) ChartDetail.BASE else if (isHarmless) ChartDetail.ALL else ChartDetail.STANDARD)) return
        if (isAlone) return picture(feature, "isolated")
        if (depth != null) return picture(feature, if (isHarmless) "danger-deep" else "danger", more = depthText(x, y, depth, soundingColor(depth)))
        picture(
            feature, when (feature.type) {
                "WRECKS" -> if (category == "1") "wreck-safe" else if (category == "4" || category == "5" || waterLevel == "2") "wreck-hull" else "wreck"
                "UWTROC" -> if (waterLevel == "4" || waterLevel == "5") "rock-awash" else "rock"
                else -> if (category == "6" || category == "7") "foul" else if (waterLevel == "1" || waterLevel == "2") "obstruction-dry" else "obstruction"
            },
        )
    }

    private val depthAreas = cell.features.filter { it.geometry == ChartGeometry.AREA && (it.type == "DEPARE" || it.type == "DRGARE") }

    /** The least depth of the water around a place, or null if there is none. */
    private fun depthAround(x: Double, y: Double): Double? =
        depthAreas.firstOrNull { it.contains(x, y) }?.let { it.number("DRVAL1") ?: -1.0 }

    private fun shapeOf(feature: ChartFeature) = when (feature.type) {
        "LITVES", "LITFLT" -> 7
        else -> feature.number(if (feature.type.startsWith("BCN")) "BCNSHP" else "BOYSHP")?.toInt() ?: if (feature.type.startsWith("BCN")) 1 else 4
    }

    private fun drawBody(feature: ChartFeature, kind: String) {
        if (!shows(ChartDetail.STANDARD) || feature.geometry != ChartGeometry.POINT) return
        picture(feature, "$kind ${shapeOf(feature)} ${feature["COLOUR"] ?: "7"} ${feature["COLPAT"] ?: "1"}")
        name(feature)
    }

    /** Short words for the ground of the sea, such as `S.M` for sand and mud. */
    private fun groundText(feature: ChartFeature): String =
        feature.list("NATSUR").mapNotNull { GROUNDS[it] }.joinToString(".")

    // ---- Lights

    /** Lights at the same place are drawn together, with one text. */
    private fun addLights() {
        if (!shows(ChartDetail.STANDARD)) return
        val lights = cell.features.filter { it.type == "LIGHTS" && it.geometry == ChartGeometry.POINT }.groupBy { it.points[0] to it.points[1] }
        for ((place, group) in lights) {
            val (x, y) = place
            val sectors = group.filter { it.number("SECTR1") != null && it.number("SECTR2") != null }
            var radius = SECTOR_RADIUS
            for (light in sectors) {
                val from = light.number("SECTR1")!!
                val to = light.number("SECTR2")!!
                val span = (to - from).mod(360.0).let { if (it == 0.0) 360.0 else it }
                // Sectors tell the direction towards the light.
                val start = from + 180
                val drawn = ArrayList<Mark>()
                if (span < 360) for (angle in listOf(start, start + span)) {
                    for (dash in 0 until 8) drawn += LineMark(x, y, ray(angle, SECTOR_LEG * dash / 8, SECTOR_LEG * (dash + 0.6f) / 8), colors.line, 1f, true)
                }
                val steps = maxOf((span / 6).toInt(), 1)
                val arc = FloatArray(2 * steps + 2)
                for (i in 0..steps) ray(start + span * i / steps, radius, radius).copyInto(arc, 2 * i, 0, 2)
                drawn += LineMark(x, y, arc, colors.black, 4.5f, true)
                drawn += LineMark(x, y, arc, colors.light(light.list("COLOUR").firstOrNull() ?: 0), 3f, true)
                // They only make sense where the light is used, and would hide a smaller map.
                val limit = minOf(smallestScale(light), cell.scale * SECTORS_UP_TO)
                add(light, drawn, x, y, MarkKind.SYMBOL, 0, limit)
                // Sectors that overlap don't cover each other.
                radius = if (radius == SECTOR_RADIUS && sectors.size > 1 && sectors.any { it !== light && overlaps(it, light) }) SECTOR_RADIUS - 7 else SECTOR_RADIUS
            }
            val main = group.firstOrNull { it !in sectors } ?: group.first()
            picture(main, "light ${group.flatMap { it.list("COLOUR") }.distinct().singleOrNull() ?: if (sectors.isEmpty()) main.list("COLOUR").firstOrNull() ?: 0 else 0}")
            if (settings.showsTexts) {
                val text = TextMark(x, y, lightText(main, group), colors.text, 14f, 18f, 0f, haloRgb = colors.land.takeIf { settings.palette == ChartPalette.DAY })
                add(main, listOf(text), x, y, MarkKind.TEXT, 3)
            }
        }
    }

    private fun overlaps(a: ChartFeature, b: ChartFeature): Boolean {
        val startA = a.number("SECTR1")!!
        val startB = b.number("SECTR1")!!
        val spanA = (a.number("SECTR2")!! - startA).mod(360.0)
        val spanB = (b.number("SECTR2")!! - startB).mod(360.0)
        return (startB - startA).mod(360.0) < spanA || (startA - startB).mod(360.0) < spanB
    }

    private fun ray(angle: Double, from: Float, to: Float): FloatArray {
        val x = sin(angle * PI / 180).toFloat()
        val y = -cos(angle * PI / 180).toFloat()
        return floatArrayOf(x * from, y * from, x * to, y * to)
    }

    // ---- Texts

    private fun name(feature: ChartFeature) {
        val name = feature["OBJNAM"] ?: feature["NOBJNM"] ?: return
        text(feature, name, if (feature.geometry == ChartGeometry.POINT) 4 else 5, colors.text)
    }

    private fun text(feature: ChartFeature, text: String, rank: Int, rgb: Int) {
        if (!settings.showsTexts || text.isEmpty() || feature.geometry == ChartGeometry.NONE) return
        val (x, y) = feature.middle
        val isPoint = feature.geometry == ChartGeometry.POINT
        val hasPicture = isPoint && rank <= 5
        val mark = TextMark(x, y, text, rgb, if (hasPicture) 9f else 0f, if (hasPicture) -6f else 0f, if (hasPicture) 0f else 0.5f)
        add(feature, listOf(mark), x, y, MarkKind.TEXT, rank, room = if (isPoint) 0.0 else maxOf(feature.bounds.width, feature.bounds.height))
    }

    private fun soundingColor(depth: Double) = if (depth <= settings.safetyDepth) colors.shallowSounding else colors.sounding

    fun sounding(longitude: Double, latitude: Double, depth: Double): List<Mark> = depthText(longitude, latitude, depth, soundingColor(depth))

    private fun depthText(x: Double, y: Double, depth: Double, rgb: Int, haloRgb: Int? = null): List<Mark> {
        val (text, lowered) = depthParts(depth, settings.inFeet)
        val mark = TextMark(x, y, text, rgb, lowered = lowered, haloRgb = haloRgb)
        if (depth >= 0) return listOf(mark)
        // Heights of ground that falls dry have a line below.
        val half = 3.5f * (text.length + lowered.length)
        return listOf(mark, LineMark(x, y, floatArrayOf(-half, 8f, half, 8f), rgb))
    }

    // ---- Shapes and marks

    private fun smallestScale(feature: ChartFeature) = feature.number("SCAMIN") ?: ANY_SCALE

    private fun fill(feature: ChartFeature, order: Int, rgb: Int, pattern: FillPattern = FillPattern.SOLID, opacity: Float = 1f) {
        val style = ShapeStyle(rgb, lineWidth = 0f, fillOpacity = opacity, fillPattern = pattern)
        shapes += DrawnShape(Shape(PolygonForm(feature.rings), style), feature.bounds, order, smallestScale(feature))
    }

    private fun line(feature: ChartFeature, order: Int, style: ShapeStyle) {
        for (line in feature.lines) shapes += DrawnShape(Shape(LineForm(line), style), feature.bounds, order, smallestScale(feature))
    }

    private fun picture(feature: ChartFeature, name: String, angle: Double = 0.0, more: List<Mark> = emptyList()) {
        if (feature.geometry == ChartGeometry.NONE) return
        val palette = settings.palette
        val colors = colors
        val hasDirection = name.startsWith("arrow") || name == "current"
        val (x, y) = feature.middle
        val mark = PictureMark(x, y, "chart/$palette/$name", angle, hasDirection) { scale -> ChartSymbols.draw(name, colors, scale) }
        val room = if (feature.geometry == ChartGeometry.POINT) 0.0 else maxOf(feature.bounds.width, feature.bounds.height)
        add(feature, listOf(mark) + more, x, y, MarkKind.SYMBOL, if (name.substringBefore(' ') in FIRST) 0 else 1, room = room)
    }

    private fun add(
        feature: ChartFeature, drawn: List<Mark>, x: Double, y: Double, kind: MarkKind, rank: Int,
        limit: Double = smallestScale(feature), room: Double = 0.0,
    ) {
        marks += DrawnMark(drawn, x, y, kind, rank, limit, room)
    }

    private class Style(
        val detail: ChartDetail, val order: Int, val line: Char, val width: Float, val dash: LineDash, val fill: Char, val opacity: Float,
        val pattern: FillPattern, val symbol: String, val isSymbolInArea: Boolean, val isNamed: Boolean,
    )

    companion object {
        /** For what the file doesn't limit. */
        const val ANY_SCALE = Double.POSITIVE_INFINITY

        /** Up to this order, the shapes are the ground of the map, which is also shown from further away. */
        const val GROUND = 31
        private const val SECTOR_RADIUS = 65f
        private const val SECTOR_LEG = 82f
        private const val SECTORS_UP_TO = 2.5
        private val FLOATING = setOf("LITVES", "LITFLT")

        /** Symbols that stay where others crowd them. */
        private val FIRST = setOf("buoy", "beacon", "top", "light", "isolated")

        /** Values of RESTRN: anchoring, and entry. */
        private val ANCHORING = 1..2
        private val ENTRY = setOf(7, 8, 14)

        /** The words for a depth: the whole number, and tenths of metres where they matter. */
        fun depthParts(depth: Double, inFeet: Boolean): Pair<String, String> {
            // Depths are cut off and never rounded up, because more water than there is would be dangerous.
            val value = abs(if (inFeet) depth / 0.3048 else depth) + 1e-6
            val whole = floor(value).toInt()
            val tenths = ((value - whole) * 10).toInt()
            return whole.toString() to if (inFeet || tenths == 0 || value >= 31) "" else tenths.toString()
        }

        /** Such as `Fl(2)WR.10s15m12M`. */
        fun lightText(main: ChartFeature, group: List<ChartFeature>): String {
            val rhythm = LIGHTS[main.number("LITCHR")?.toInt()].orEmpty()
            val count = main["SIGGRP"]?.takeIf { it.any { c -> c in '2'..'9' } || it.contains(")(") }
                ?.split('(', ')')?.filter { it.isNotEmpty() && it != "1" }?.joinToString("+").orEmpty()
            val letters = group.flatMap { it.list("COLOUR") }.distinct().mapNotNull { COLOR_LETTERS[it] }.joinToString("")
            val text = StringBuilder(rhythm)
            if (count.isNotEmpty()) text.append("($count)")
            // White alone goes without saying.
            if (letters.isNotEmpty() && letters != "W") text.append(letters)
            main["SIGPER"]?.let { text.append(if (text.isEmpty()) "" else ".").append(short(it)).append('s') }
            main["HEIGHT"]?.let { text.append(' ').append(short(it)).append('m') }
            group.mapNotNull { it.number("VALNMR") }.maxOrNull()?.let { text.append(' ').append(short(it.toString())).append('M') }
            return text.toString()
        }

        private fun short(number: String): String {
            val trimmed = number.trim().trimStart('0').ifEmpty { "0" }
            val whole = if ('.' in trimmed) trimmed.trimEnd('0').trimEnd('.') else trimmed
            return if (whole.startsWith(".") || whole.isEmpty()) "0$whole" else whole
        }

        /** By LITCHR. */
        private val LIGHTS = mapOf(
            1 to "F", 2 to "Fl", 3 to "LFl", 4 to "Q", 5 to "VQ", 6 to "UQ", 7 to "Iso", 8 to "Oc", 9 to "IQ", 10 to "IVQ", 11 to "IUQ", 12 to "Mo",
            13 to "FFl", 14 to "Fl+LFl", 15 to "OcFl", 16 to "FLFl", 17 to "Al.Oc", 18 to "Al.LFl", 19 to "Al.Fl", 20 to "Al", 25 to "Q+LFl",
            26 to "VQ+LFl", 27 to "UQ+LFl", 28 to "Al", 29 to "Al.FFl",
        )
        private val COLOR_LETTERS = mapOf(1 to "W", 3 to "R", 4 to "G", 5 to "Bu", 6 to "Y", 9 to "Am", 10 to "Vi", 11 to "Or")

        /** By NATSUR. */
        private val GROUNDS = mapOf(
            1 to "M", 2 to "Cy", 3 to "Si", 4 to "S", 5 to "St", 6 to "G", 7 to "P", 8 to "Cb", 9 to "R", 11 to "Lava", 14 to "Co", 17 to "Sh", 18 to "Bo",
        )

        /** By CATLMK. */
        private val LANDMARKS = mapOf(
            1 to "monument", 3 to "chimney", 4 to "tower", 5 to "flag", 6 to "chimney", 7 to "mast", 8 to "flag", 9 to "monument", 10 to "monument",
            12 to "monument", 13 to "monument", 15 to "dome", 16 to "tower", 17 to "tower", 18 to "windmill", 19 to "windmill", 20 to "church",
        )

        /**
         * How the other types look: name, detail (Base, Standard or All), order from 0 at the bottom, colour and width of the
         * line and how it is dashed, colour of the inside with its opacity in percent and its pattern, a symbol, and `n` if its
         * name is shown. A star after the symbol puts it into areas too. The colours are those of [letter].
         */
        private val STYLES: Map<String, Style> = """
            LNDARE B 1 c1 L100 - n
            UNSARE B 1 - N100
            RIVERS B 3 c1 W100 - n
            LAKARE B 3 c1 W100 - n
            CANALS B 3 c1 W100 - n
            DOCARE B 3 c1 W100
            LOKBSN B 3 c1 W100
            FLODOC B 4 c1.5 B100
            DRYDOC B 4 c1.5 B100
            PONTON B 4 c1.5 B100
            HULKES B 4 c1.5 B100
            BUAARE S 5 - B70 - n
            BUISGL A 6 c1 B100 building n
            AIRARE A 5 - B70 - n
            RUNWAY A 6 b2 b60
            COALNE B 10 c1.5
            LAKSHR B 10 c1
            RIVBNK B 10 c1
            SLCONS B 11 c2 B100
            DAMCON B 11 c2 B100
            DYKCON B 11 c2 B100
            GATCON B 11 c2 B100
            CAUSWY B 11 c2 B100
            BRIDGE B 14 k3 B100 - n
            CONVYR B 14 k2 -
            CBLOHD S 14 k1.5-
            PIPOHD S 14 k1.5-
            OFSPLF B 14 c1.5 b100 platform n
            PYLONS B 14 c1.5 b100 pile
            PILPNT S 14 k1 - pile
            FNCLNE A 6 b1
            RAILWY A 6 k1
            ROADWY A 6 b2 b50
            TUNNEL A 6 b1-
            SQUARE A 6 b1 B60
            FORSTC S 6 c1 B100 building n
            LNDELV A 6 b0.7 -
            LNDRGN A 2 - - - n
            SEAARE S 2 - - - n
            TSEZNE B 7 - t60
            TSELNE B 13 t5
            TSSBND B 13 m1.5-
            TSSRON B 13 m1.5- 
            TSSCRS B 13 m1.5-
            TSSLPT B 13 -
            ISTZNE B 13 m1.5-
            PRCARE B 13 m1.5- - caution*
            DWRTPT B 13 m1.5-
            DWRTCL B 13 m1.5
            RCRTCL B 13 m1.5
            RCTLPT B 13 m1.5
            TWRTPT S 13 m1.5-
            FAIRWY S 13 g1.2- - - n
            RECTRC S 13 g1.5-
            NAVLNE S 13 g1.5-
            RDOCAL S 13 m1.2- - radio
            RADLNE S 13 m1.2-
            RADRNG S 13 m1-
            FERYRT S 13 m1.2-
            ACHARE S 13 m1.5- - anchor* n
            MooringArea S 13 m1.5- - anchor* n
            InformationArea A 13 m1-
            VirtualAISAidToNavigation S 13 - - ais n
            PhysicalAISAidToNavigation S 13 - - ais n
            ACHBRT S 13 m1.5- - anchor* n
            BERTHS S 13 m1 - - n
            RESARE S 13 m1.5-
            CTNARE S 13 m1.5- - caution*
            MIPARE S 13 m1.5- - restricted*
            CBLARE S 13 m1.2-
            PIPARE S 13 m1.2-
            DMPGRD S 13 g1.2- - - n
            OSPARE S 13 m1.5-
            SPLARE S 13 m1.2-
            SUBTLN S 13 m1.2-
            FSHFAC S 13 g1.2- - fishing
            MARCUL S 13 g1.2- - fishing*
            FSHGRD A 13 g1-
            CBLSUB A 13 m1;
            PIPSOL A 13 m1.2.
            OILBAR S 13 k1.5
            LOGPON S 13 g1.2-
            SWPARE A 13 g1-
            ICEARE S 13 g1- w60
            ADMARE A 13 g1;
            CTSARE A 13 m1-
            COSARE A 13 g1;
            EXEZNE A 13 g1;
            CONZNE A 13 g1;
            CUSZNE A 13 g1;
            FRPARE A 13 m1-
            FSHZNE A 13 g1;
            HRBARE A 13 g1;
            STSLNE A 13 g1;
            TESARE A 13 g1;
            ICNARE A 13 m1-
            DISMAR A 13 - - dot
            CTRPNT A 13 - - dot
            CHKPNT A 13 - - building
            CRANES A 6 c1 B100 crane
            HRBFAC S 13 - - harbour* n
            SMCFAC A 13 - - marina* n
            PILBOP S 13 m1.5- - pilot* n
            CGUSTA A 13 - - station
            RSCSTA A 13 - - station
            RADSTA A 13 - - radio
            RDOSTA A 13 - - radio
            RADRFL A 13 - - dot
            RTPBCN S 13 - - racon
            FOGSIG S 13 - - fog
            SISTAT A 13 - - station
            SISTAW A 13 - - station
            RETRFL A 13 - - dot
            DAYMAR S 13 - - daymark
            GRIDRN A 13 g1 - dot
            MORFAC S 13 c1.5 b100
            LNDMRK S 6 c1 B100
            SILTNK S 6 c1 B100
            SLOTOP A 6 b1
            SLOGRD A 6 b1 
            VEGATN A 5 - G25
            WEDKLP A 8 - - kelp
            SNDWAV A 8 g1. - waves*
            SPRING A 13 - - spring
            RAPIDS A 13 g1 w50
            WATFAL A 13 g1
            WATTUR A 13 - - waves
            LOCMAG A 13 m1- - caution
            NEWOBJ S 13 m1.5- - caution* n
            M_NPUB A 13 -
        """.trimIndent().lines().associate { line ->
            val words = line.trim().split(' ')
            val lineWord = words.getOrElse(3) { "-" }
            val fillWord = words.getOrElse(4) { "-" }
            val symbol = words.getOrElse(5) { "" }.takeIf { it != "-" && it != "n" }.orEmpty()
            val dash = when (lineWord.last()) {
                '-' -> LineDash.DASHED
                '.' -> LineDash.DOTTED
                ';' -> LineDash.DASH_DOT
                else -> LineDash.SOLID
            }
            words[0] to Style(
                detail = ChartDetail.entries.first { it.name[0] == words[1][0] }, order = words[2].toInt(), line = lineWord[0],
                width = lineWord.drop(1).trimEnd('-', '.', ';').toNumberOrNull()?.toFloat() ?: 1f, dash = dash, fill = fillWord[0],
                opacity = (fillWord.drop(1).toNumberOrNull()?.toFloat() ?: 100f) / 100, pattern = FillPattern.SOLID, symbol = symbol.removeSuffix("*"),
                isSymbolInArea = symbol.endsWith("*"), isNamed = words.last() == "n",
            )
        }
    }
}
