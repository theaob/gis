package aob.gis.symbols

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class SymbolCodeTest {
    @Test
    fun aCodeIsPutTogetherAsInTheStandard() {
        val code = SymbolCode.of(
            Identity.HOSTILE, SymbolSet.LAND_UNIT, "121100", modifier1 = "01", modifier2 = "02",
            size = Size.BATTALION, role = Role.HEADQUARTERS, status = Status.PLANNED, context = Context.EXERCISE,
        )
        assertEquals("11" + "16" + "10" + "1" + "2" + "16" + "121100" + "01" + "02", code.digits)
        assertEquals(Identity.HOSTILE, code.identity)
        assertEquals(Context.EXERCISE, code.context)
        assertEquals(SymbolSet.LAND_UNIT, code.symbolSet)
        assertEquals("121100", code.entity)
    }

    @Test
    fun partsCanBeChanged() {
        val code = SymbolCode.parse("1101 0100 0011 0104 0000")
        assertEquals("11060100001101040000", code.with(Identity.HOSTILE).digits)
        assertEquals("11010140001101040000", code.with(Status.DESTROYED).digits)
        assertEquals("11010104001101040000", code.with(Role.TASK_FORCE).digits)
        assertEquals("11010100111101040000", code.with(Size.TEAM).digits)
    }

    @Test
    fun theFirstDigitsTellTheStandard() {
        val friend = SymbolCode.of(Identity.FRIEND, SymbolSet.LAND_UNIT, "121100", standard = SymbolStandard.APP_6D)
        assertEquals("10031000001211000000", friend.digits)
        assertEquals(SymbolStandard.APP_6D, friend.standard)
        assertEquals(SymbolStandard.APP_6D, friend.with(Identity.HOSTILE).standard)
        assertEquals(SymbolStandard.MIL_STD_2525D, SymbolCode.of(Identity.FRIEND, SymbolSet.LAND_UNIT, "121100").standard)
        assertNull(SymbolCode.parse("15031000001211000000").standard)
    }

    @Test
    fun onlyTwentyOrThirtyDigitsAreACode() {
        assertEquals(30, SymbolCode.parse("1".repeat(30)).digits.length)
        for (text in listOf("", "SFGPUCI----D---", "1".repeat(19), "1".repeat(25), "١".repeat(20))) {
            assertNull(SymbolCode.parseOrNull(text), text)
        }
        assertFailsWith<IllegalArgumentException> { SymbolCode.parse("abc") }
        assertFailsWith<IllegalArgumentException> { SymbolCode.of(Identity.FRIEND, SymbolSet.AIR, "1101") }
    }
}
