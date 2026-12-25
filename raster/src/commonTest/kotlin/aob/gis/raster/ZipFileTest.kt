package aob.gis.raster

import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ZipFileTest {
    /** Made with Python: a folder, a packed file in it, a file that is not packed, and a comment at the end. */
    private val bytes = Base64.decode(
        "UEsDBBQAAAAAAAAAIQAAAAAAAAAAAAAAAAAJAAAARU5DX1JPT1QvUEsDBBQAAAAIAAAAIQAbkPsbDAAAACwBAAAOAAAARU5DX1JPT1QvYS50eHRLzkgsKlFIHiWJIAFQSwMEFAAAAAAAAAAhAM9iIBkFAAAABQAAAAUAAABiLnR4dHBsYWluUEsBAhQDFAAAAAAAAAAhAAAAAAAAAAAAAAAAAAkAAAAAAAAAAAAAAIABAAAAAEVOQ19ST09UL1BLAQIUAxQAAAAIAAAAIQAbkPsbDAAAACwBAAAOAAAAAAAAAAAAAACAAScAAABFTkNfUk9PVC9hLnR4dFBLAQIUAxQAAAAAAAAAIQDPYiAZBQAAAAUAAAAFAAAAAAAAAAAAAACAAV8AAABiLnR4dFBLBQYAAAAAAwADAKYAAACHAAAACQBhIGNvbW1lbnQ=",
    )

    @Test
    fun readsPackedAndPlainFiles() = await {
        val zip = ZipFile.open(MemorySource(bytes))
        assertEquals(setOf("ENC_ROOT/a.txt", "b.txt"), zip.names)
        assertEquals("chart ".repeat(50), zip.read("ENC_ROOT/a.txt").decodeToString())
        assertEquals("plain", zip.read("b.txt").decodeToString())
    }

    @Test
    fun refusesOtherFiles() = await {
        assertFailsWith<RasterException> { ZipFile.open(MemorySource(ByteArray(100))) }
        assertFailsWith<RasterException> { ZipFile.open(MemorySource(bytes)).read("c.txt") }
        Unit
    }
}
