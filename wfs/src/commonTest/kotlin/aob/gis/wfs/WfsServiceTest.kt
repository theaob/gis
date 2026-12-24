package aob.gis.wfs

import aob.gis.geometry.Bounds
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertFalse

class WfsServiceTest {
    private val area = Bounds(-100.0, 30.5, -80.0, 40.0)

    private fun service(xml: String) = WfsService("https://a/ows?map=x", emptyMap(), Capabilities.read(XmlReader(xml).read()))

    // The shapes of the lists that GeoServer, MapServer and QGIS Server send.
    private val version2 = service(
        """<wfs:WFS_Capabilities version="2.0.0" xmlns:wfs="w" xmlns:ows="o">
        <ows:ServiceIdentification><ows:Title>Sea &amp; air</ows:Title></ows:ServiceIdentification>
        <ows:OperationsMetadata><ows:Operation name="GetFeature">
          <ows:Parameter name="outputFormat"><ows:AllowedValues><ows:Value>GML2</ows:Value>
            <ows:Value>application/json</ows:Value><ows:Value>text/javascript</ows:Value></ows:AllowedValues></ows:Parameter>
          <ows:Constraint name="CountDefault"><ows:NoValues/><ows:DefaultValue>1000</ows:DefaultValue></ows:Constraint>
        </ows:Operation></ows:OperationsMetadata>
        <FeatureTypeList>
          <FeatureType><Name>topp:states</Name><Title>States</Title><Abstract>All of them</Abstract>
            <DefaultCRS>urn:ogc:def:crs:EPSG::4326</DefaultCRS>
            <ows:WGS84BoundingBox><ows:LowerCorner>-124.7 24.9</ows:LowerCorner><ows:UpperCorner>-66.9 49.3</ows:UpperCorner></ows:WGS84BoundingBox>
          </FeatureType>
          <FeatureType><Name>ms:land</Name><DefaultCRS>urn:ogc:def:crs:EPSG::3857</DefaultCRS>
            <OutputFormats><Format>application/gml+xml; version=3.2</Format><Format>application/json; subtype=geojson</Format></OutputFormats>
          </FeatureType>
        </FeatureTypeList></wfs:WFS_Capabilities>""",
    )

    @Test
    fun readsVersion2() {
        assertEquals("Sea & air", version2.title)
        val states = checkNotNull(version2.type("topp:states"))
        assertEquals("States", states.title)
        assertEquals("All of them", states.description)
        assertEquals(Bounds(-124.7, 24.9, -66.9, 49.3), states.area)
        assertEquals("application/json", states.geoJsonFormat)
        val land = checkNotNull(version2.type("ms:land"))
        assertEquals("ms:land", land.title)
        assertNull(land.area)
        assertEquals("application/json; subtype=geojson", land.geoJsonFormat)
    }

    @Test
    fun version2PutsLatitudeFirst() {
        assertEquals(
            "https://a/ows?map=x&SERVICE=WFS&VERSION=2.0.0&REQUEST=GetFeature&TYPENAMES=topp:states&COUNT=50" +
                "&OUTPUTFORMAT=application/json&SRSNAME=urn:ogc:def:crs:EPSG::4326" +
                "&BBOX=30.5,-100,40,-80,urn:ogc:def:crs:EPSG::4326",
            version2.address(version2.types[0], area, 50),
        )
        assertFalse("BBOX" in version2.address(version2.types[0], null, 50))
        assertContains(version2.address(version2.types[1], area, 50), "&OUTPUTFORMAT=application/json%3B%20subtype%3Dgeojson&SRSNAME=urn:ogc:def:crs:EPSG::4326&")
    }

    @Test
    fun followsAServerThatUsesShortNames() {
        val service = service(
            """<WFS_Capabilities version="1.1.0"><OperationsMetadata><Operation name="GetFeature"><Parameter name="outputFormat">
            <Value>text/xml; subtype=gml/3.1.1</Value><Value>application/vnd.geo+json</Value></Parameter></Operation></OperationsMetadata>
            <FeatureTypeList><FeatureType><Name>places</Name><DefaultSRS>EPSG:3857</DefaultSRS></FeatureType></FeatureTypeList></WFS_Capabilities>""",
        )
        assertEquals(
            "https://a/ows?map=x&SERVICE=WFS&VERSION=1.1.0&REQUEST=GetFeature&TYPENAME=places&MAXFEATURES=50" +
                "&OUTPUTFORMAT=application/vnd.geo%2Bjson&SRSNAME=EPSG:4326&BBOX=-100,30.5,-80,40,EPSG:4326",
            service.address(service.types[0], area, 50),
        )
    }

    @Test
    fun readsVersion1() {
        val service = service(
            """<WFS_Capabilities version="1.0.0"><Service><Name>WFS</Name><Title>Old</Title></Service>
            <Capability><Request><GetFeature><ResultFormat><GML2/><JSON/></ResultFormat></GetFeature></Request></Capability>
            <FeatureTypeList><Operations><Query/></Operations><FeatureType><Name>roads</Name><SRS>EPSG:2154</SRS>
            <LatLongBoundingBox minx="-5" miny="41" maxx="10" maxy="51"/></FeatureType></FeatureTypeList></WFS_Capabilities>""",
        )
        assertEquals("Old", service.title)
        assertEquals(Bounds(-5.0, 41.0, 10.0, 51.0), service.types[0].area)
        val address = service.address(service.types[0], area, 50)
        assertContains(address, "&OUTPUTFORMAT=JSON&SRSNAME=EPSG:4326&BBOX=-100,30.5,-80,40")
        assertFalse(address.endsWith("4326"))
    }

    @Test
    fun saysWhenThereIsNoGeoJson() {
        val service = service(
            """<WFS_Capabilities version="2.0.0"><FeatureTypeList><FeatureType><Name>a</Name><OutputFormats><Format>GML3</Format>
            <Format>application/topojson</Format></OutputFormats></FeatureType></FeatureTypeList></WFS_Capabilities>""",
        )
        assertFalse(service.types[0].isReadable)
        assertFailsWith<WfsException> { service.address(service.types[0], null, 1) }
        assertFailsWith<WfsException> { service("<html/>") }
    }

    @Test
    fun cleansPastedAddresses() {
        assertEquals("https://a/wfs", WfsService.withoutOwnParameters("https://a/wfs?service=WFS&Request=GetCapabilities&version=1.1.0#top"))
        assertEquals("https://a/cgi?map=/x.map&key=1", WfsService.withoutOwnParameters("https://a/cgi?map=/x.map&SERVICE=WFS&key=1&"))
    }
}
