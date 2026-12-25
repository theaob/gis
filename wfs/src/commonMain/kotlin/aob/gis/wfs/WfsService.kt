package aob.gis.wfs

import aob.gis.formats.FormatException
import aob.gis.formats.GeoJson
import aob.gis.formats.GeoJsonData
import aob.gis.geometry.Bounds
import aob.gis.geometry.GeometryBatch
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.round

/** The answer to one request for features. */
public class WfsFeatures internal constructor(
    /** The features, with longitude and latitude in this order, and their properties. */
    public val data: GeoJsonData,
    /** How many features the server has there in all, or null if it doesn't say. */
    public val matched: Int?,
    /** False if there are more, because of the limit or because the server sends no more at once. */
    public val isComplete: Boolean,
) {
    public val size: Int get() = data.geometries.size
}

/**
 * A Web Feature Service (WFS), version 1.0.0, 1.1.0 or 2.0. Unlike a WMS, it sends positions and
 * properties, not pictures. Create it with [open].
 *
 * It reads features as GeoJSON, which GeoServer, MapServer, QGIS Server and others offer. GML can't be
 * read yet, and nothing is ever changed on the server.
 *
 * In a browser, the server must allow other websites to use it (CORS).
 */
public class WfsService internal constructor(
    private val url: String,
    private val headers: Map<String, String>,
    private val capabilities: Capabilities,
) {
    public val version: String get() = capabilities.version

    /** The name that the server gives itself, for people. */
    public val title: String get() = capabilities.title

    /** All that the server offers. */
    public val types: List<WfsType> get() = capabilities.types

    /** True once an answer has shown that this server sends latitude first, against the standard for GeoJSON. */
    @Volatile
    private var sendsLatitudeFirst = false

    public fun type(name: String): WfsType? = types.firstOrNull { it.name == name }

    /**
     * Loads features. On the desktop, it continues on another thread.
     *
     * @param area only features that touch these longitudes and latitudes, or null for all. It can't reach
     *   past longitude 180.
     * @param limit the most features to load.
     */
    public suspend fun features(type: WfsType, area: Bounds? = null, limit: Int = 5_000): WfsFeatures {
        require(limit > 0) { "The limit must be above 0" }
        require(area == null || !area.isEmpty) { "The area is empty" }
        val answer = fetch(address(type, area, limit), headers)
        val body = answer.body
        checkAnswer(answer)
        val data = try {
            GeoJson.read(body)
        } catch (error: FormatException) {
            throw WfsException("The server sent GeoJSON that can't be read: ${error.message}", error)
        }
        putLongitudeFirst(data.geometries, area ?: type.area)
        val count = data.geometries.size
        val matched = listOf("numberMatched", "totalFeatures").firstNotNullOfOrNull { (data.member(it) as? Double)?.toInt() }
        val isComplete = when {
            matched != null && matched >= count -> matched == count
            else -> count < minOf(limit, capabilities.usualLimit ?: limit)
        }
        return WfsFeatures(data, matched?.takeIf { it >= count } ?: count.takeIf { isComplete }, isComplete)
    }

    internal fun address(type: WfsType, area: Bounds?, limit: Int): String {
        val format = type.geoJsonFormat ?: throw WfsException(
            "The server doesn't offer \"${type.title}\" as GeoJSON, the only format that can be read so far",
        )
        val isVersion2 = version.startsWith("2")
        val crs = Crs.of(type, version)
        val parameters = linkedMapOf(
            "SERVICE" to "WFS",
            "VERSION" to version,
            "REQUEST" to "GetFeature",
            (if (isVersion2) "TYPENAMES" else "TYPENAME") to type.name,
            (if (isVersion2) "COUNT" else "MAXFEATURES") to limit.toString(),
            "OUTPUTFORMAT" to format,
            "SRSNAME" to crs.name,
        )
        if (area != null) {
            val x0 = area.minX.plain()
            val y0 = area.minY.plain()
            val x1 = area.maxX.plain()
            val y1 = area.maxY.plain()
            val box = if (crs.isLatitudeFirst) "$y0,$x0,$y1,$x1" else "$x0,$y0,$x1,$y1"
            // Version 1.0.0 has no place for the coordinate system here.
            parameters["BBOX"] = if (version == "1.0.0") box else "$box,${crs.name}"
        }
        return address(url, parameters)
    }

    /**
     * GeoJSON has longitude first, but some servers follow the coordinate system instead. The features
     * must touch the area that was asked for, which tells the two apart.
     */
    private fun putLongitudeFirst(batch: GeometryBatch, area: Bounds?) {
        val points = batch.coordinates
        var fits = 0
        var fitsSwapped = 0
        var count = 0
        for (geometry in 0 until batch.size) {
            val bounds = batch.bounds(geometry)
            if (bounds.isEmpty) continue
            count++
            if (bounds.touches(area ?: WORLD)) fits++
            if (Bounds(bounds.minY, bounds.minX, bounds.maxY, bounds.maxX).touches(area ?: WORLD)) fitsSwapped++
        }
        if (fits != fitsSwapped) sendsLatitudeFirst = fitsSwapped > fits
        if (sendsLatitudeFirst) {
            for (i in points.indices step 2) {
                val latitude = points[i]
                points[i] = points[i + 1]
                points[i + 1] = latitude
            }
        }
        for (i in points.indices step 2) {
            if (abs(points[i]) > 360.001 || abs(points[i + 1]) > 90.001) {
                throw WfsException("The server sent positions that are not longitude and latitude")
            }
        }
    }

    private fun Bounds.touches(other: Bounds) =
        minX <= other.maxX + EDGE && maxX >= other.minX - EDGE && minY <= other.maxY + EDGE && maxY >= other.minY - EDGE &&
            minY >= -90 - EDGE && maxY <= 90 + EDGE

    /** The name of WGS 84 in a request, and the order that it stands for. */
    internal class Crs(val name: String, val isLatitudeFirst: Boolean) {
        companion object {
            /**
             * The short name means longitude first to GeoServer and QGIS Server, but latitude first to
             * MapServer from version 1.1.0 on. The long one means latitude first to all, but QGIS Server
             * doesn't know it. So this follows what the server uses in its own list.
             */
            fun of(type: WfsType, version: String): Crs {
                if (version == "1.0.0") return Crs("EPSG:4326", false)
                val names = type.crsNames
                names.firstOrNull { it.endsWith(":4326") && it.startsWith("urn:", ignoreCase = true) }?.let { return Crs(it, true) }
                names.firstOrNull { it.endsWith("/4326") }?.let { return Crs(it, true) }
                val usesShortNames = names.isNotEmpty() && names.all { it.startsWith("EPSG:", ignoreCase = true) }
                if (usesShortNames) return Crs("EPSG:4326", false)
                names.firstOrNull { it.endsWith("CRS84") || it.endsWith("CRS:84") }?.let { return Crs(it, false) }
                return Crs("urn:ogc:def:crs:EPSG::4326", true)
            }
        }
    }

    public companion object {
        private val WORLD = Bounds(-180.0, -90.0, 180.0, 90.0)

        /** Servers round, and the box of a feature is not its exact outline. */
        private const val EDGE = 1e-3

        /** What a pasted address may have, and what a request sets itself. */
        private val OWN_PARAMETERS = setOf(
            "service", "version", "acceptversions", "request", "typename", "typenames", "count", "maxfeatures",
            "outputformat", "srsname", "bbox", "resulttype", "sections",
        )

        /**
         * Asks a server what it offers.
         *
         * @param url address of the service, also with the parameters of a request, which many websites
         *   give. Others, such as `map`, are kept.
         * @param headers sent with each request, for example to sign in.
         * @param version one that the server supports. Without it, the server chooses the newest.
         */
        public suspend fun open(url: String, headers: Map<String, String> = emptyMap(), version: String? = null): WfsService {
            val parameters = linkedMapOf("SERVICE" to "WFS", "REQUEST" to "GetCapabilities")
            val wanted = version ?: parameter(url, "version")
            if (wanted != null) parameters["VERSION"] = wanted
            val base = withoutOwnParameters(url.trim())
            val answer = fetch(address(base, parameters), headers)
            val root = checkAnswer(answer)
                ?: throw WfsException("There is no feature service (WFS) at this address")
            val capabilities = Capabilities.read(root)
            if (!(capabilities.version == "1.0.0" || capabilities.version == "1.1.0" || capabilities.version.startsWith("2."))) {
                throw WfsException("WFS version ${capabilities.version} is not supported")
            }
            return WfsService(base, headers, capabilities)
        }

        /** Throws if the server reports an error. Returns the XML if there is some, which data never is. */
        private fun checkAnswer(answer: Answer): XmlElement? {
            val body = answer.body
            val start = body.indexOfFirst { it > ' '.code }
            val isXml = start >= 0 && body[start].toInt() == '<'.code
            val isOk = answer.status in 200..299
            if (isXml) {
                val text = decode(body)
                val head = text.take(1000).lowercase()
                val root = if ("<html" in head) null else runCatching { XmlReader(text).read() }.getOrElse { if (isOk) throw it else null }
                if (root != null && (root.name.endsWith("Report") || root.name.endsWith("Exception"))) {
                    val reason = (listOf(root) + root.all("Exception") + root.all("ExceptionText") + root.all("ServiceException"))
                        .flatMap { error -> error.text.split(' ', '\n', '\r', '\t') }.filter { it.isNotEmpty() }.joinToString(" ")
                    throw WfsException("The server reports: ${reason.ifEmpty { "an error without a reason" }.take(300)}")
                }
                if (isOk) return root ?: throw WfsException("The server sent a web page instead of data")
            }
            if (!isOk) throw WfsException("The server answered with error ${answer.status}")
            if (body.isEmpty()) throw WfsException("The server sent an empty answer")
            return null
        }

        private fun decode(body: ByteArray): String {
            val head = body.decodeToString(0, minOf(body.size, 100)).lowercase().replace('\'', '"')
            val isLatin = "encoding=\"iso-8859-1" in head || "encoding=\"windows-1252" in head
            return if (isLatin) CharArray(body.size) { (body[it].toInt() and 0xFF).toChar() }.concatToString() else body.decodeToString()
        }

        private fun parameter(url: String, name: String): String? =
            url.substringAfter('?', "").split('&').firstOrNull { it.substringBefore('=').equals(name, ignoreCase = true) }
                ?.substringAfter('=', "")?.takeIf { it.isNotEmpty() }

        internal fun withoutOwnParameters(url: String): String {
            val address = url.substringBefore('#')
            val kept = address.substringAfter('?', "").split('&')
                .filter { it.isNotEmpty() && it.substringBefore('=').lowercase() !in OWN_PARAMETERS }
            return address.substringBefore('?') + if (kept.isEmpty()) "" else "?" + kept.joinToString("&")
        }

        private fun address(base: String, parameters: Map<String, String>): String =
            base + (if ('?' in base) "&" else "?") + parameters.entries.joinToString("&") { "${it.key}=${encode(it.value)}" }

        private fun encode(text: String): String = buildString {
            for (byte in text.encodeToByteArray()) {
                val char = (byte.toInt() and 0xFF).toChar()
                if (char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9' || char in "-._~,:/") {
                    append(char)
                } else {
                    append('%').append(char.code.toString(16).uppercase().padStart(2, '0'))
                }
            }
        }

        /** Seven decimals, about a centimetre, and never an exponent, which some servers can't read. */
        private fun Double.plain(): String {
            val parts = round(abs(this) * 1e7).toLong()
            val fraction = (parts % 10_000_000).toString().padStart(7, '0').trimEnd('0')
            return (if (this < 0 && parts != 0L) "-" else "") + parts / 10_000_000 + if (fraction.isEmpty()) "" else ".$fraction"
        }
    }
}
