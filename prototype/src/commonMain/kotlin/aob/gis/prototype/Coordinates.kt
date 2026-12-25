package aob.gis.prototype

import aob.gis.coordinates.AngleStyle
import aob.gis.coordinates.CoordinateException
import aob.gis.coordinates.CoordinateText
import aob.gis.coordinates.Mgrs
import aob.gis.epsg.CoordinateConverter
import aob.gis.epsg.CoordinateSystem
import aob.gis.epsg.EpsgRegister
import aob.gis.map.LabelFont
import aob.gis.map.PointForm
import aob.gis.map.Shape
import aob.gis.map.ShapeLayer
import aob.gis.map.ShapeStyle
import aob.gis.projection.Equirectangular
import aob.gis.projection.Projection
import aob.gis.raster.GeoTiffSystem
import aob.gis.raster.GeoTiffSystems
import aob.gis.text.toNumber
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.round

/** Shows positions as MGRS, UTM, degrees and in any system of the EPSG register, and finds places by them. */
class Coordinates(private val demo: Demo, font: LabelFont?, pixelRatio: Float) {
    /** The mark at the place that was found last. */
    private val layer = ShapeLayer(font, aboveItems = true).also {
        it.name = "Marked place"
        it.pixelScale = pixelRatio
    }

    /** Gives the register when it is needed first. On the web, the page loads it and sets [register]. */
    var loadRegister: () -> EpsgRegister? = { null }
    var register: EpsgRegister? = null
        get() = field ?: loadRegister().also { field = it }

    /** The chosen system, with the datum shift for the part of the world that was on the map then. */
    var converter: CoordinateConverter? = null
        private set
    var angles = AngleStyle.SECONDS

    /** What went wrong when a place was looked up, or an empty text. */
    var problem = ""
        private set

    /** How the last text was understood, for people. */
    var found = ""
        private set
    private var marked: DoubleArray? = null
    val hasMark: Boolean get() = marked != null

    private var pointerX = Double.NaN
    private var pointerY = Double.NaN

    /** The pixel that the pointer is on, or `NaN` if it is not on the map. */
    fun pointAt(x: Double, y: Double) {
        pointerX = x
        pointerY = y
    }

    /** What the coordinates belong to: the pointer, or else the marked place, or else the middle of the map. */
    val subject: String get() = when {
        !pointerX.isNaN() -> "Under the pointer"
        marked != null -> "Marked place"
        else -> "Middle of the map"
    }

    private fun place(): DoubleArray =
        if (!pointerX.isNaN()) demo.scene.view.toGeographic(pointerX, pointerY) else marked ?: demo.scene.view.middle()

    /** The names of the notations and the position in each of them. An empty text means that there is none here. */
    fun rows(): List<Pair<String, String>> {
        val (longitude, latitude) = place()
        val isPlace = !longitude.isNaN() && abs(latitude) <= 90.0
        fun text(write: () -> String) = if (isPlace) write() else ""
        return listOfNotNull(
            "MGRS" to text { Mgrs.format(longitude, latitude) },
            "UTM" to text { CoordinateText.formatUtm(longitude, latitude) },
            "WGS 84" to text { CoordinateText.format(longitude, latitude, angles) },
            converter?.let { converter -> "EPSG:${converter.system.code}" to text { inSystem(converter, longitude, latitude) } },
        )
    }

    private fun inSystem(converter: CoordinateConverter, longitude: Double, latitude: Double): String {
        val (x, y) = converter.fromWgs84(longitude, latitude)
        if (x.isNaN() || y.isNaN()) return ""
        val system = converter.system
        if (system.isGeographic) return "${fixed(y, 6)}${system.unitName} N, ${fixed(x, 6)}${system.unitName} E"
        return "${if (system.growsWest) "W" else "E"} ${fixed(x, 1)}, ${if (system.growsSouth) "S" else "N"} ${fixed(y, 1)} ${system.unitName}"
    }

    private fun fixed(value: Double, decimals: Int): String {
        val factor = 10.0.pow(decimals)
        val units = round(abs(value) * factor).toLong()
        val rest = (units % factor.toLong()).toString().padStart(decimals, '0')
        return "${if (value < 0 && units > 0) "-" else ""}${units / factor.toLong()}.$rest"
    }

    /** Moves the map to a position that someone typed, and marks it. Returns false and sets [problem] if it can't be read. */
    fun goTo(text: String): Boolean {
        problem = ""
        found = ""
        try {
            val inSystem = inSystem(text)
            if (inSystem != null) {
                show(inSystem[0], inSystem[1], 0.0, "EPSG:${converter?.system?.code}")
            } else {
                val place = CoordinateText.parse(text)
                show(place.longitude, place.latitude, place.size, place.kind)
            }
        } catch (error: CoordinateException) {
            problem = error.message.orEmpty()
        }
        return problem.isEmpty()
    }

    /** Two numbers that are too large for degrees belong to the chosen system. */
    private fun inSystem(text: String): DoubleArray? {
        val converter = converter?.takeIf { !it.system.isGeographic } ?: return null
        val (x, y) = twoNumbers(text.trim()) ?: return null
        if (abs(x) <= 180.0 && abs(y) <= 180.0) return null
        val place = converter.toWgs84(x, y)
        if (place[0].isNaN() || !(abs(place[1]) <= 90.0)) throw CoordinateException("${converter.system.name} has no such place")
        // Far outside, the formulas can end up anywhere on the earth.
        val back = converter.fromWgs84(place[0], place[1])
        if (!(abs(back[0] - x) < 1.0 && abs(back[1] - y) < 1.0)) throw CoordinateException("${converter.system.name} has no such place")
        return place
    }

    private fun show(longitude: Double, latitude: Double, size: Double, kind: String) {
        found = kind + if (size >= 10) ", middle of a square of ${if (size >= 1000) "${(size / 1000).toInt()} km" else "${size.toInt()} m"}" else ""
        mark(longitude, latitude)
        val view = demo.scene.view
        if (view.projection.forwardIsNothing(longitude, latitude)) {
            // Web Mercator has no poles.
            demo.changeProjection(if (latitude > 80) 2 else if (latitude < -80) 3 else 0)
        }
        val wanted = if (size > 0) maxOf(size * 3 / minOf(view.width, view.height), CLOSE) else CLOSE
        view.lookAt(longitude, latitude, if (size >= 1000) wanted else minOf(view.metresPerPixel, wanted))
    }

    private fun Projection.forwardIsNothing(longitude: Double, latitude: Double): Boolean =
        doubleArrayOf(longitude, latitude).also { forward(it, 0, it, 0, 1) }[0].isNaN()

    private fun mark(longitude: Double, latitude: Double) {
        // Without a mark, it is not in the layer list.
        if (marked == null) demo.scene.addShapes(layer)
        marked = doubleArrayOf(longitude, latitude)
        layer.clear()
        layer.isVisible = true
        layer.add(Shape(PointForm(longitude, latitude), STYLE, Mgrs.format(longitude, latitude)))
    }

    /** Marks the place at a pixel. */
    fun markAt(x: Double, y: Double) {
        val (longitude, latitude) = demo.scene.view.toGeographic(x, y)
        if (!longitude.isNaN() && abs(latitude) <= 90.0) mark(longitude, latitude)
        found = ""
        problem = ""
    }

    fun clearMark() {
        if (marked == null) return
        marked = null
        found = ""
        layer.clear()
        demo.scene.removeShapes(layer)
    }

    /** Systems with these words or this number, or those for the marked place or the middle of the map if there is no text. */
    fun search(text: String): List<CoordinateSystem> {
        val register = register ?: return emptyList()
        val (longitude, latitude) = marked ?: demo.scene.view.middle()
        return if (text.isBlank()) register.systemsAt(longitude, latitude, LIMIT) else register.search(text, longitude, latitude, LIMIT)
    }

    /** Chooses a system by its number, or none with 0. */
    fun choose(code: Int) {
        val system = register?.system(code)
        val place = marked ?: demo.scene.view.middle()
        converter = system?.converter(system.shiftAt(place[0], place[1]))
    }

    /** Shows the map in the projection of the chosen system. */
    fun showOnMap() {
        val converter = converter ?: return
        demo.showProjection(converter.projection)
    }

    /** What people should know about the datum of the chosen system. */
    val datumText: String get() {
        val converter = converter ?: return ""
        val shift = converter.shift
        return when {
            !converter.isShiftKnown -> "The register has no shift from ${converter.system.datumName} to WGS 84 that can be used here. " +
                "Positions can be off, by about a metre in modern systems and by hundreds of metres in old ones."
            shift == null -> "Datum: WGS 84, no shift needed"
            else -> "Datum: ${converter.system.datumName}. Shift to WGS 84: ${shift.codes.joinToString(" and ") { "EPSG:$it" }}, " +
                (converter.accuracy?.let { "accurate to ${plain(it)} m" } ?: "of unknown accuracy")
        }
    }
    val isShiftKnown: Boolean get() = converter?.isShiftKnown ?: true

    private fun plain(value: Double) = value.toString().removeSuffix(".0")

    /** The system of a map file. */
    fun fileSystem(epsg: Int, x: Double, y: Double): GeoTiffSystem? {
        val system = register?.system(epsg) ?: return GeoTiffSystems.BASIC.find(epsg, x, y)
        // Such files are rare, and their numbers mean something else.
        if (system.growsWest || system.growsSouth || system.isGeographic && !system.countsDegreesFromGreenwich) return null
        val projection = system.converterNear(x, y).projection
        return GeoTiffSystem(projection, if (system.isGeographic) Equirectangular.METRES_PER_DEGREE else system.unit)
    }

    internal companion object {
        /** Two numbers with spaces, a comma or a semicolon between them. Their decimal sign can be a comma too. */
        fun twoNumbers(text: String): List<Double>? {
            // From the right, so that the first number gets its decimals: 1,2,3 is 1.2 and 3.
            for (at in text.length - 1 downTo 1) {
                if (text[at] !in ",;" && !text[at].isWhitespace()) continue
                val before = text.substring(0, at)
                val first = number(if (text[at].isWhitespace()) before.trimEnd().let { if (it.last() in ",;") it.dropLast(1) else it } else before)
                val second = number(text.substring(at + 1))
                if (first != null && second != null) return listOf(first, second)
            }
            return null
        }

        private fun number(text: String): Double? {
            val parts = text.removePrefix("-").replace(',', '.').split('.')
            val isNumber = parts.size <= 2 && parts.all { part -> part.isNotEmpty() && part.all { it in '0'..'9' } }
            return if (isNumber) text.replace(',', '.').toNumber() else null
        }

        val STYLE = ShapeStyle(lineRgb = 0xFFD166, lineWidth = 14f)
        const val LIMIT = 60

        /** Metres per pixel for a single place. */
        const val CLOSE = 20.0
    }
}
