package aob.gis.coordinates

import aob.gis.projection.TransverseMercator
import aob.gis.projection.forward
import aob.gis.projection.inverse
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.round

/** How [CoordinateText] writes an angle: `41.01234°N`, `41°00.740'N` or `41°00'44.4"N`. */
public enum class AngleStyle { DEGREES, MINUTES, SECONDS }

/** A place that someone typed. */
public class CoordinatePlace internal constructor(
    public val longitude: Double,
    public val latitude: Double,
    /** How the text was understood, such as `MGRS` or `UTM 35N`, so that people can check it. */
    public val kind: String,
    /** The sides of the square in metres, if the text names a square and not a point. Otherwise 0. */
    public val size: Double = 0.0,
)

/** Writes and reads WGS 84 positions the way people write them. */
public object CoordinateText {
    /** Latitude and longitude, such as `41°00'44.4"N 029°00'00.0"E`. */
    public fun format(longitude: Double, latitude: Double, style: AngleStyle = AngleStyle.DEGREES): String {
        if (!longitude.isFinite() || !(abs(latitude) <= 90.0)) return ""
        val turned = longitude - 360.0 * floor((longitude + 180.0) / 360.0)
        return "${angle(latitude, 2, 'N', 'S', style)} ${angle(turned, 3, 'E', 'W', style)}"
    }

    /** Zone, side of the equator, and whole metres east and north, such as `35N 668208 4540683`. Beyond UTM it is an empty text. */
    public fun formatUtm(longitude: Double, latitude: Double): String {
        if (!longitude.isFinite() || !(latitude >= -80.0 && latitude <= 84.0)) return ""
        val (x, y) = TransverseMercator.utmFor(longitude, latitude).forward(doubleArrayOf(longitude, latitude))
        val zone = TransverseMercator.utmZone(longitude, latitude)
        return "$zone${if (latitude >= 0.0) "N" else "S"} ${round(x).toLong()} ${round(y).toLong()}"
    }

    /**
     * Reads a position in any of these ways:
     * - MGRS, such as `35TPF6820740683`.
     * - UTM, such as `35N 668208 4540683`. N and S are the sides of the equator. Any other letter is a band of MGRS.
     * - Degrees, with minutes and seconds or without, such as `41.0123 29`, `41 00 44.4 N, 29 00 E` or `N41°00.74' E29°`.
     *   Without letters the latitude comes first, and minus is south or west.
     *
     * @throws CoordinateException if it can't be read, with a text for people.
     */
    public fun parse(text: String): CoordinatePlace {
        val compact = text.filterNot { it.isWhitespace() }.uppercase()
        if (compact.isEmpty()) throw CoordinateException("There is no position in the text")
        if (MGRS_TEXT.matches(compact)) {
            val square = Mgrs.parse(compact)
            return CoordinatePlace(square.middleLongitude, square.middleLatitude, "MGRS", square.size.toDouble())
        }
        UTM_TEXT.matchEntire(text.trim().uppercase())?.let { return utm(it.groupValues) }
        return degrees(text)
    }

    private fun utm(parts: List<String>): CoordinatePlace {
        val zone = parts[1].toInt()
        if (zone !in 1..60) throw CoordinateException("The zone must be from 1 to 60, but is $zone")
        val letter = parts[2][0]
        val north = letter >= 'N' && letter != 'S'
        val projection = TransverseMercator.utm(zone, north)
        val x = parts[3].toDouble()
        val y = parts[4].toDouble()
        if (x !in 100_000.0..900_000.0 || y !in 0.0..10_000_000.0) {
            throw CoordinateException("UTM needs from 100,000 to 900,000 metres east, and up to 10,000,000 metres north")
        }
        val (longitude, latitude) = projection.inverse(doubleArrayOf(x, y))
        return CoordinatePlace(longitude, latitude, projection.name)
    }

    private fun degrees(text: String): CoordinatePlace {
        fun fail(): Nothing = throw CoordinateException("“${text.trim()}” is not a position such as 41.0123 29.0 or 35T PF 68207 40683")
        var clean = text.trim().uppercase().replace('−', '-')
        // In many countries the decimal sign is a comma. Two of them inside numbers can't be anything else.
        if ('.' !in clean && DECIMAL_COMMA.findAll(clean).count() == 2) clean = DECIMAL_COMMA.replace(clean, "$1.$2")
        clean = clean.map { if (it in MARKS) ' ' else it }.joinToString("")
        val tokens = TOKEN.findAll(clean).map { it.value }.toList()
        if (tokens.joinToString("") != clean.filterNot { it.isWhitespace() }) fail()
        val letters = tokens.filter { it[0].isLetter() }
        val groups: List<List<String>>
        if (letters.isEmpty()) {
            if (tokens.size % 2 != 0 || tokens.size > 6) fail()
            groups = tokens.chunked(maxOf(tokens.size / 2, 1))
        } else {
            if (letters.size != 2) fail()
            val isBefore = tokens[0][0].isLetter()
            val split = if (isBefore) tokens.lastIndexOf(letters[1]) else tokens.indexOf(letters[0]) + 1
            groups = listOf(tokens.take(split), tokens.drop(split)).map { group ->
                if (group.isEmpty() || (if (isBefore) group.first() else group.last())[0].isLetter().not()) fail()
                if (isBefore) group.drop(1) else group.dropLast(1)
            }
        }
        if (groups.size != 2) fail()
        val values = groups.map { angle(it) ?: fail() }
        var latitude = values[0]
        var longitude = values[1]
        if (letters.isNotEmpty()) {
            val isNorthFirst = letters[0] in "NS" && letters[1] in "EW"
            if (!isNorthFirst && !(letters[0] in "EW" && letters[1] in "NS")) fail()
            // Both a letter and a sign would leave open what is meant.
            if (groups.any { it[0].startsWith('-') }) fail()
            if (!isNorthFirst) latitude = values[1].also { longitude = values[0] }
            if ("S" in letters) latitude = -latitude
            if ("W" in letters) longitude = -longitude
        }
        if (abs(latitude) > 90.0) {
            val hint = if (letters.isEmpty() && abs(longitude) <= 90.0) ". The latitude comes first" else ""
            throw CoordinateException("The latitude can't be more than 90 degrees$hint")
        }
        if (abs(longitude) > 180.0) throw CoordinateException("The longitude can't be more than 180 degrees")
        return CoordinatePlace(longitude, latitude, "Latitude and longitude")
    }

    /** Degrees from one to three numbers, or null if they make no sense together. */
    private fun angle(parts: List<String>): Double? {
        if (parts.size !in 1..3) return null
        var sum = 0.0
        var unit = 1.0
        for ((i, part) in parts.withIndex()) {
            if (i > 0 && part[0] in "+-") return null
            val value = abs(part.toDoubleOrNull() ?: return null)
            if (i < parts.size - 1 && value != floor(value) || i > 0 && value >= 60.0) return null
            sum += value / unit
            unit *= 60.0
        }
        return if (parts[0].startsWith('-')) -sum else sum
    }

    private fun angle(degrees: Double, width: Int, positive: Char, negative: Char, style: AngleStyle): String {
        // Whole numbers of the smallest unit, so that 59.99 seconds can't become 60.
        val perDegree = when (style) {
            AngleStyle.DEGREES -> 100_000L
            AngleStyle.MINUTES -> 60_000L
            AngleStyle.SECONDS -> 36_000L
        }
        val units = round(abs(degrees) * perDegree).toLong()
        val whole = (units / perDegree).toString().padStart(width, '0')
        val rest = units % perDegree
        val end = if (degrees < 0 && units > 0) negative else positive
        fun fixed(value: Long, unit: Long, digits: Int) =
            "${(value / unit).toString().padStart(2, '0')}.${(value % unit).toString().padStart(digits, '0')}"
        return when (style) {
            AngleStyle.DEGREES -> "$whole.${rest.toString().padStart(5, '0')}°$end"
            AngleStyle.MINUTES -> "$whole°${fixed(rest, 1000, 3)}'$end"
            AngleStyle.SECONDS -> "$whole°${(rest / 600).toString().padStart(2, '0')}'${fixed(rest % 600, 10, 1)}\"$end"
        }
    }

    private val MGRS_TEXT = Regex("[0-9]{0,2}[A-Z]{3}[0-9]*")
    private val UTM_TEXT =
        Regex("(?:UTM\\s*)?([0-9]{1,2})\\s*([C-HJ-NP-X])\\s+([0-9]+(?:\\.[0-9]+)?)\\s*M?E?[\\s,;]+([0-9]+(?:\\.[0-9]+)?)\\s*M?N?")
    private val DECIMAL_COMMA = Regex("([0-9]),([0-9])")
    private val TOKEN = Regex("[+-]?[0-9]+(?:\\.[0-9]*)?|[NSEW]")
    private const val MARKS = "°º˚'′’‘\"″”“,;:/"
}
