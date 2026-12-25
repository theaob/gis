package aob.gis.charts

/**
 * Turns the names of S-101 into those of S-57.
 *
 * Most have the same words, such as `LateralBuoy` and "Buoy, lateral", so only the others are listed.
 */
internal object S101Names {
    /** Where texts are best written, and what an update was about. Neither is a thing on the chart. */
    val UNUSED = setOf("TextPlacement", "UpdateInformation")

    // These come first, because the tables below need them.
    private val SMALL_WORDS = setOf("of", "and", "the", "or", "in")
    private val PLAIN = setOf("sectorBearing", "speedMaximum", "uncertaintyFixed")

    private val types = HashMap<String, String>()
    private val attributes = HashMap<String, String>()

    /** Values that a type of S-57 needs to mean the same. */
    private val added = HashMap<String, Map<String, String>>()

    init {
        for ((short, name) in ChartNames.types) types[key(name)] = short
        for ((short, name) in ChartNames.attributes) attributes[key(name)] = short
        for (line in TYPES.split('\n')) {
            val parts = line.split(' ')
            types[key(parts[0])] = parts[1]
            if (parts.size > 2) added[parts[0]] = mapOf(parts[2].substringBefore('=') to parts[2].substringAfter('='))
        }
        for (line in ATTRIBUTES.split('\n')) attributes[key(line.substringBefore(' '))] = line.substringAfter(' ')
    }

    /** The same for all orders of the words, and for British and American spelling. */
    private fun key(name: String) =
        ChartNames.words(name).filter { it !in SMALL_WORDS }.map { if (it == "centreline") "centerline" else it }.sorted().joinToString("")

    /** One feature of S-101 can be several of S-57: a mark on top of a buoy and the sectors of a light are their own there. */
    fun translate(type: String, all: List<ChartAttribute>, geometry: ChartGeometry): List<Pair<String, Map<String, String>>> {
        val short = when {
            type == "SeparationZoneOrLine" -> if (geometry == ChartGeometry.AREA) "TSEZNE" else "TSELNE"
            else -> types[key(type)] ?: type
        }
        val own = LinkedHashMap(added[type].orEmpty())
        for (attribute in all) if (attribute.name != TOP_MARK && attribute.name != SECTORS) add(attribute, "", own)
        val result = ArrayList<Pair<String, Map<String, String>>>()
        for (sectors in all) if (sectors.name == SECTORS) {
            val rhythm = LinkedHashMap(own)
            for (part in sectors.parts) if (part.name != SECTOR) add(part, "", rhythm)
            for (sector in sectors.parts) if (sector.name == SECTOR) {
                result += short to LinkedHashMap(rhythm).also { for (part in sector.parts) add(part, "", it) }
            }
        }
        if (result.isEmpty()) result += short to own
        if (geometry == ChartGeometry.POINT) for (mark in all) if (mark.name == TOP_MARK) {
            val top = LinkedHashMap<String, String>()
            own["SCAMIN"]?.let { top["SCAMIN"] = it }
            for (part in mark.parts) add(part, "", top)
            result += "TOPMAR" to top
        }
        if (own["NATQUA"]?.all { it == ',' } == true) own -= "NATQUA"
        return result
    }

    private fun add(attribute: ChartAttribute, parent: String, to: MutableMap<String, String>) {
        val name = attribute.name
        when {
            name == "featureName" -> addText(attribute, "name", "OBJNAM", "NOBJNM", to)
            name == "information" -> {
                addText(attribute, "text", "INFORM", "NINFOM", to)
                addText(attribute, "fileReference", "TXTDSC", "NTXTDS", to)
            }
            name == "surfaceCharacteristics" -> {
                // Both are lists where the same place means the same ground.
                put("NATSUR", attribute.part("natureOfSurface"), ",", to)
                put("NATQUA", attribute.part("natureOfSurfaceQualifyingTerms"), ",", to)
            }
            attribute.parts.isNotEmpty() -> for (part in attribute.parts) add(part, name, to)
            attribute.value.isNotEmpty() -> {
                // Some only say with the one around them what they are, such as the bearing of the first limit of a sector.
                val telling = if (parent.isNotEmpty() && (name.endsWith("Value") || name in PLAIN)) parent else name
                val short = when {
                    parent == "periodicDateRange" -> if (name == "dateStart") "PERSTA" else "PEREND"
                    parent == "surveyDateRange" -> if (name == "dateStart") "SURSTA" else "SUREND"
                    else -> attributes[key(telling)] ?: telling
                }
                val value = if (attribute.value == "0" && short in YES_OR_NO) "2" else attribute.value
                put(short, value, if (short == "SIGGRP") "" else ",", to)
            }
        }
    }

    private fun ChartAttribute.part(name: String) = parts.firstOrNull { it.name == name }?.value.orEmpty()

    private fun put(short: String, value: String, separator: String, to: MutableMap<String, String>) {
        to[short] = to[short]?.let { it + separator + value } ?: value
    }

    /** Texts come in several languages. English is the main one, or else the first. */
    private fun addText(attribute: ChartAttribute, part: String, main: String, other: String, to: MutableMap<String, String>) {
        val text = attribute.part(part)
        val before = to[main]
        if (text.isEmpty() || text == before) return
        if (before == null) {
            to[main] = text
        } else if (attribute.part("language") == "eng" && other !in to) {
            to[main] = text
            to[other] = before
        } else {
            put(other, text, ", ", to)
        }
    }

    private const val TOP_MARK = "topmark"
    private const val SECTORS = "sectorCharacteristics"
    private const val SECTOR = "lightSector"

    /** In S-57, no is 2 here. In S-101, it is 0. */
    private val YES_OR_NO = setOf("CONRAD", "CATTRK")

    private const val TYPES = """AdministrationArea ADMARE
ArchipelagicSeaLaneArea ARCSLN
ArchipelagicSeaLaneAxis ASLXIS
Bollard MORFAC CATMOR=3
Building BUISGL
CargoTranshipmentArea CTSARE
CoastGuardStation CGUSTA
DataCoverage M_COVR CATCOV=1
DiscolouredWater CTNARE
Dolphin MORFAC CATMOR=1
EmergencyWreckMarkingBuoy BOYSPP
FoulGround OBSTRN CATOBS=7
LightAirObstruction LIGHTS CATLIT=6
LightAllAround LIGHTS
LightFogDetector LIGHTS CATLIT=7
LightSectored LIGHTS
LocalDirectionOfBuoyage M_NSYS
MooringBuoy MORFAC CATMOR=7
QualityOfBathymetricData M_QUAL
QualityOfNonBathymetricData M_ACCY
QualityOfSurvey M_SREL
Retroreflector RETRFL
Sandwave SNDWAV
Seagrass WEDKLP
SeaplaneLandingArea SPLARE
SpanFixed BRIDGE
SpanOpening BRIDGE
SubmarinePipelineArea PIPARE
UnderwaterAwashRock UWTROC
WindTurbine LNDMRK CATLMK=19"""

    private const val ATTRIBUTES = """basedOnFixedMarks CATTRK
categoryOfOffshoreProductionArea CATPRA
categoryOfOpeningBridge CATBRG
depthRangeMaximumValue DRVAL2
depthRangeMinimumValue DRVAL1
horizontalClearanceFixed HORCLR
horizontalClearanceOpen HORCLR
horizontalPositionUncertainty HORACC
multiplicityOfFeatures MLTYLT
orientationValue ORIENT
qualityOfHorizontalMeasurement QUAPOS
qualityOfVerticalMeasurement QUASOU
radarConspicuous CONRAD
reportedDate SORDAT
speed CURVEL
techniqueOfVerticalMeasurement TECSOU
verticalClearanceFixed VERCLR
verticalUncertainty VERACC
visualProminence CONVIS"""
}
