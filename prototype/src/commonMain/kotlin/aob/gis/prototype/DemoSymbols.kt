package aob.gis.prototype

import aob.gis.symbols.Identity
import aob.gis.symbols.Size
import aob.gis.symbols.SymbolCode
import aob.gis.symbols.SymbolSet
import aob.gis.symbols.SymbolStandard

/** Chooses a military symbol that fits the side, the kind and the speed of a simulated item. */
object DemoSymbols {
    private val IDENTITIES = listOf(Identity.FRIEND, Identity.HOSTILE, Identity.NEUTRAL, Identity.UNKNOWN)
    private val SHIPS = listOf("120203", "120204", "130108", "140101")
    private val LAND_UNITS = listOf("121100", "120500", "130300", "140700")
    private val AIRCRAFT = listOf("110104", "110107", "110200", "120100")
    private val SIZES = listOf(Size.PLATOON, Size.COMPANY, Size.BATTALION, Size.BRIGADE)

    /** Infantry on foot, which MIL-STD-2525D has no symbol for. */
    private const val DISMOUNTED = "110101"

    /** All codes, by standard, kind and side. */
    val codes: List<List<List<SymbolCode>>> = SymbolStandard.entries.map { standard -> List(3) { kind -> codes(standard, kind) } }

    private fun codes(standard: SymbolStandard, kind: Int): List<SymbolCode> =
        IDENTITIES.flatMap { identity ->
            when (kind) {
                0 -> SHIPS.map { SymbolCode.of(identity, SymbolSet.SEA_SURFACE, it, standard = standard) }
                1 -> LAND_UNITS.mapIndexed { i, entity ->
                    if (standard == SymbolStandard.APP_6D && i == 0) {
                        SymbolCode.of(identity, SymbolSet.DISMOUNTED_INDIVIDUAL, DISMOUNTED, standard = standard)
                    } else {
                        SymbolCode.of(identity, SymbolSet.LAND_UNIT, entity, size = SIZES[i], standard = standard)
                    }
                }
                else -> AIRCRAFT.map { SymbolCode.of(identity, SymbolSet.AIR, it, standard = standard) }
            }
        }

    fun code(feed: SimulatedFeed, item: Int, standard: SymbolStandard): SymbolCode =
        codes[standard.ordinal][feed.kinds[item].toInt()][feed.sides[item] * SHIPS.size + item % SHIPS.size]
}
