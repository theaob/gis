package aob.gis.prototype

import aob.gis.symbols.Identity
import aob.gis.symbols.Size
import aob.gis.symbols.SymbolCode
import aob.gis.symbols.SymbolSet

/** Chooses a MIL-STD-2525D symbol that fits the side, the kind and the speed of a simulated item. */
object DemoSymbols {
    private val IDENTITIES = listOf(Identity.FRIEND, Identity.HOSTILE, Identity.NEUTRAL, Identity.UNKNOWN)
    private val SHIPS = listOf("120203", "120204", "130108", "140101")
    private val LAND_UNITS = listOf("121100", "120500", "130300", "140700")
    private val AIRCRAFT = listOf("110104", "110107", "110200", "120100")
    private val SIZES = listOf(Size.PLATOON, Size.COMPANY, Size.BATTALION, Size.BRIGADE)

    /** All codes, by kind and side. */
    val codes: List<List<SymbolCode>> = List(3) { kind ->
        IDENTITIES.flatMap { identity ->
            when (kind) {
                0 -> SHIPS.map { SymbolCode.of(identity, SymbolSet.SEA_SURFACE, it) }
                1 -> LAND_UNITS.mapIndexed { i, entity -> SymbolCode.of(identity, SymbolSet.LAND_UNIT, entity, size = SIZES[i]) }
                else -> AIRCRAFT.map { SymbolCode.of(identity, SymbolSet.AIR, it) }
            }
        }
    }

    fun code(feed: SimulatedFeed, item: Int): SymbolCode =
        codes[feed.kinds[item].toInt()][feed.sides[item] * SHIPS.size + item % SHIPS.size]
}
