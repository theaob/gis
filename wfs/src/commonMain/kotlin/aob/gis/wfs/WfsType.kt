package aob.gis.wfs

import aob.gis.geometry.Bounds
import aob.gis.text.toNumberOrNull

/** One kind of data that a [WfsService] offers, such as roads or airfields. */
public class WfsType internal constructor(
    /** What the server calls it, often with a prefix, such as `topp:states`. */
    public val name: String,
    /** For people. */
    public val title: String,
    /** A longer text for people, or an empty one. */
    public val description: String,
    /** The longitudes and latitudes where the server says it has data, or null if it doesn't say. */
    public val area: Bounds?,
    /** The coordinate systems that the server lists for it, first its own. */
    internal val crsNames: List<String>,
    /** What to ask for to get GeoJSON, or null if the server doesn't offer it. */
    internal val geoJsonFormat: String?,
) {
    /** False if the server only offers other formats, such as GML, which can't be read yet. */
    public val isReadable: Boolean get() = geoJsonFormat != null

    override fun toString(): String = name
}

/** What a service tells about itself. */
internal class Capabilities(
    val version: String,
    val title: String,
    val types: List<WfsType>,
    /** The server never sends more features than this at once, unless asked to. Null if it doesn't say. */
    val usualLimit: Int?,
) {
    companion object {
        fun read(root: XmlElement): Capabilities {
            if (root.name != "WFS_Capabilities") {
                throw WfsException("There is no feature service (WFS) at this address. The answer was <${root.name}>.")
            }
            val service = root.child("ServiceIdentification") ?: root.child("Service")
            val operation = root.child("OperationsMetadata")?.all("Operation")?.firstOrNull { it.attributes["name"] == "GetFeature" }
            // Version 1.0.0 names each format by an empty element.
            val formats = operation?.parameter("outputFormat")
                ?: root.child("Capability")?.all("GetFeature")?.firstOrNull()?.child("ResultFormat")?.children?.map { it.name }
                ?: emptyList()
            val limits = root.child("OperationsMetadata")?.all("Constraint").orEmpty()
            return Capabilities(
                version = root.attributes["version"] ?: "1.0.0",
                title = service?.child("Title")?.text.orEmpty(),
                types = root.child("FeatureTypeList")?.children.orEmpty().filter { it.name == "FeatureType" }.map { type(it, formats) },
                usualLimit = limits.firstOrNull { it.attributes["name"] in LIMITS }
                    ?.let { it.child("DefaultValue") ?: it.all("Value").firstOrNull() }?.text?.toIntOrNull()?.takeIf { it > 0 },
            )
        }

        private val LIMITS = setOf("CountDefault", "DefaultMaxFeatures")
        private val CRS_NAMES = setOf("DefaultCRS", "OtherCRS", "DefaultSRS", "OtherSRS", "SRS")

        private fun XmlElement.parameter(name: String): List<String>? =
            all("Parameter").firstOrNull { it.attributes["name"].equals(name, ignoreCase = true) }?.all("Value")?.map { it.text }

        private fun type(element: XmlElement, formats: List<String>): WfsType {
            val name = element.child("Name")?.text.orEmpty()
            val own = element.child("OutputFormats")?.all("Format")?.map { it.text }.orEmpty()
            return WfsType(
                name = name,
                title = element.child("Title")?.text.orEmpty().ifEmpty { name },
                description = element.child("Abstract")?.text.orEmpty(),
                area = area(element),
                crsNames = element.children.filter { it.name in CRS_NAMES }.map { it.text },
                geoJsonFormat = geoJson(own) ?: geoJson(formats),
            )
        }

        private fun area(element: XmlElement): Bounds? {
            val old = element.child("LatLongBoundingBox")?.attributes
            val box = element.child("WGS84BoundingBox")
            val numbers = when {
                old != null -> listOf("minx", "miny", "maxx", "maxy").map { old[it]?.toNumberOrNull() }
                box != null -> listOf("LowerCorner", "UpperCorner").flatMap { corner ->
                    box.child(corner)?.text.orEmpty().split(' ', '\n', '\t').filter { it.isNotEmpty() }.take(2).map { it.toNumberOrNull() }
                }
                else -> return null
            }
            val values = numbers.filterNotNull().filter { it.isFinite() }
            if (values.size != 4) return null
            val area = Bounds(values[0], values[1].coerceIn(-90.0, 90.0), values[2], values[3].coerceIn(-90.0, 90.0))
            return area.takeIf { !it.isEmpty && it.minX >= -360 && it.maxX <= 360 }
        }

        /** Every server has its own name for GeoJSON. TopoJSON and JSON with a function around it are something else. */
        private fun geoJson(formats: List<String>): String? {
            val usable = formats.filter { format -> OTHER_JSON.none { it in format.lowercase() } }
            return usable.firstOrNull { "geojson" in it.lowercase() || "geo+json" in it.lowercase() }
                ?: usable.firstOrNull { it.equals("application/json", ignoreCase = true) }
                ?: usable.firstOrNull { "json" in it.lowercase() }
        }

        private val OTHER_JSON = listOf("topojson", "jsonp", "javascript", "geojsonp", "zip", "seq")
    }
}
