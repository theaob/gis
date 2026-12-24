package aob.gis.epsg

import aob.gis.geometry.Bounds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Checks what [ProjComparisonTest] doesn't look at: names, areas, units and flags. */
class EpsgRegisterTest {
    private val register = EpsgRegister.load()

    @Test
    fun systemsHaveTheirNamesAndAreas() {
        assertEquals(5833, register.size)
        for ((code, name, area) in listOf(
            Triple(4326, "WGS 84", Bounds(-180.0, -90.0, 180.0, 90.0)),
            Triple(2680, "Pulkovo 1995 / 3-degree Gauss-Kruger zone 46", Bounds(136.5, 44.76, 139.5, 76.27)),
            Triple(10727, "UZGD2024 / UzREF24 zone 41", Bounds(60.0, 38.22, 66.0, 44.82)),
            Triple(32760, "WGS 84 / UTM zone 60S", Bounds(174.0, -80.0, 180.0, 0.0)),
            Triple(32766, "WGS 84 / TM 36 SE", Bounds(32.64, -27.71, 43.03, -10.09)),
        )) {
            val system = register.system(code)!!
            assertEquals(name, system.name)
            assertEquals(area, system.area, name)
        }
    }

    @Test
    fun axesAndUnitsAreKept() {
        val southAfrica = register.system(2053)!!
        assertTrue(southAfrica.growsWest && southAfrica.growsSouth)
        assertTrue(register.system(4326)!!.isNorthFirst)
        assertEquals(listOf("m", "ft", "gon"), listOf(32635, 2263, 4807).map { register.system(it)!!.unitName })
    }

    @Test
    fun otherFilesAreRefused() {
        for (text in listOf("", "# EPSG", "<html>", "# EPSG\nD|1024|Hungarian Datum 1909|6377397.155|299.1528128|0|")) {
            assertFailsWith<IllegalArgumentException> { EpsgRegister.read(text) }
        }
    }
}
