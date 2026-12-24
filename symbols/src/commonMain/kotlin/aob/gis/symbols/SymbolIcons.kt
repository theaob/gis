package aob.gis.symbols

import aob.gis.map.IconAtlas
import aob.gis.map.IconImage

/** Text around a symbol, with the letter that MIL-STD-2525D gives it. */
public enum class Amplifier(internal val key: String) {
    QUANTITY("C_QUANTITY"),
    REINFORCED_OR_REDUCED("F_REINFORCED_REDUCED"),
    STAFF_COMMENTS("G_STAFF_COMMENTS"),
    ADDITIONAL_INFORMATION("H_ADDITIONAL_INFO_1"),
    ADDITIONAL_INFORMATION_2("H1_ADDITIONAL_INFO_2"),
    EVALUATION_RATING("J_EVALUATION_RATING"),
    COMBAT_EFFECTIVENESS("K_COMBAT_EFFECTIVENESS"),
    HIGHER_FORMATION("M_HIGHER_FORMATION"),

    /** `ENY` for something of the enemy. */
    HOSTILE("N_HOSTILE"),
    IFF("P_IFF_SIF_AIS"),

    /** Degrees clockwise from north. It is an arrow, not text. */
    DIRECTION_OF_MOVEMENT("Q_DIRECTION_OF_MOVEMENT"),
    UNIQUE_DESIGNATION("T_UNIQUE_DESIGNATION_1"),
    UNIQUE_DESIGNATION_2("T1_UNIQUE_DESIGNATION_2"),
    EQUIPMENT_TYPE("V_EQUIP_TYPE"),
    DATE_TIME_GROUP("W_DTG_1"),

    /** The end, if [DATE_TIME_GROUP] is the beginning. */
    DATE_TIME_GROUP_2("W1_DTG_2"),
    ALTITUDE_OR_DEPTH("X_ALTITUDE_DEPTH"),
    LOCATION("Y_LOCATION"),
    SPEED("Z_SPEED"),
    HEADQUARTERS_NAME("AA_SPECIAL_C2_HQ"),
    TARGET_NUMBER("AP_TARGET_NUMBER"),
    TARGET_NUMBER_EXTENSION("AP1_TARGET_NUMBER_EXTENSION"),
    COUNTRY("AS_COUNTRY"),
}

/** Draws the picture of a symbol. The desktop has `JavaSymbolSource` and the browser `loadSymbolSource`. */
public interface SymbolSource {
    /** False if the standard doesn't have this symbol, or if it is a line or an area. [TacticalGraphic] draws those. */
    public fun canDraw(code: SymbolCode): Boolean

    /**
     * Draws a symbol and hands over its picture, at once or a little later on the same thread.
     * It hands over nothing if the symbol cannot be drawn.
     */
    public fun draw(code: SymbolCode, amplifiers: Map<Amplifier, String>, sizePixels: Int, onReady: (IconImage) -> Unit)
}

/**
 * Turns symbol codes into icons for [aob.gis.map.MovingItems.setIcon]. Each different symbol is
 * drawn once, however many items use it.
 *
 * Each different amplifier text makes another icon, and the atlas has room for a few thousand.
 * Text that differs for each item, or that changes often, belongs in [aob.gis.map.ItemLabels].
 *
 * @param icons the atlas of the scene.
 * @param sizePixels about the size of a symbol on the screen.
 */
public class SymbolIcons(
    private val source: SymbolSource,
    private val icons: IconAtlas,
    private val sizePixels: Int = 40,
) {
    private data class Key(val code: SymbolCode, val amplifiers: Map<Amplifier, String>)

    private val known = HashMap<Key, Int>()

    /**
     * Returns the icon of a symbol. In the browser its picture may come a moment later, and until
     * then the item stays an arrow.
     *
     * @throws IllegalArgumentException if [canDraw] is false.
     */
    public fun icon(code: SymbolCode, amplifiers: Map<Amplifier, String> = emptyMap()): Int {
        val key = Key(code, amplifiers)
        known[key]?.let { return it }
        require(canDraw(code)) { "Symbol $code cannot be drawn as an icon" }
        val icon = icons.reserve()
        // The caller may change its map later.
        known[key.copy(amplifiers = amplifiers.toMap())] = icon
        source.draw(code, amplifiers, sizePixels) { icons.set(icon, it) }
        return icon
    }

    /** False if the standard doesn't have this symbol, or if it is a line or an area. [TacticalGraphic] draws those. */
    public fun canDraw(code: SymbolCode): Boolean = source.canDraw(code)
}
