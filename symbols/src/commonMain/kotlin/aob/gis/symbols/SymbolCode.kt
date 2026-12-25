package aob.gis.symbols

import kotlin.jvm.JvmInline

/**
 * The standard that a [SymbolCode] belongs to. The two share most of their codes, but not all, and each
 * has symbols that the other lacks.
 *
 * @param title its name for people.
 */
public enum class SymbolStandard(internal val version: Int, public val title: String) {
    /** The standard of the United States, with change 1. */
    MIL_STD_2525D(11, "MIL-STD-2525D"),

    /** The standard of NATO. The first edition of MIL-STD-2525D has the same version number, so its codes count as APP-6D. */
    APP_6D(10, "APP-6D"),
}

/** Whose side something is on. It decides the shape and the colour of the frame. */
public enum class Identity(internal val digit: Int) {
    PENDING(0), UNKNOWN(1), ASSUMED_FRIEND(2), FRIEND(3), NEUTRAL(4), SUSPECT(5), HOSTILE(6)
}

/** Whether something is real. */
public enum class Context(internal val digit: Int) { REALITY(0), EXERCISE(1), SIMULATION(2) }

/** The kind of thing, which decides what the entity and modifier numbers mean. */
public enum class SymbolSet(internal val number: Int) {
    AIR(1), AIR_MISSILE(2), SPACE(5), SPACE_MISSILE(6), LAND_UNIT(10), LAND_CIVILIAN(11), LAND_EQUIPMENT(15),
    LAND_INSTALLATION(20), CONTROL_MEASURE(25), DISMOUNTED_INDIVIDUAL(27), SEA_SURFACE(30), SEA_SUBSURFACE(35),
    MINE_WARFARE(36), ACTIVITY(40), ATMOSPHERIC(45), OCEANOGRAPHIC(46), METEOROLOGICAL_SPACE(47),
    SIGNALS_SPACE(50), SIGNALS_AIR(51), SIGNALS_LAND(52), SIGNALS_SEA_SURFACE(53), SIGNALS_SEA_SUBSURFACE(54),
    CYBERSPACE(60),
}

/** Present or planned, and the operational condition. */
public enum class Status(internal val digit: Int) {
    PRESENT(0), PLANNED(1), FULLY_CAPABLE(2), DAMAGED(3), DESTROYED(4), FULL_TO_CAPACITY(5)
}

/** Headquarters staff, task force bar and dummy sign. */
public enum class Role(internal val digit: Int) {
    NONE(0), DUMMY(1), HEADQUARTERS(2), DUMMY_HEADQUARTERS(3), TASK_FORCE(4), DUMMY_TASK_FORCE(5),
    TASK_FORCE_HEADQUARTERS(6), DUMMY_TASK_FORCE_HEADQUARTERS(7),
}

/** Size of a unit, or how equipment moves. */
public enum class Size(internal val number: Int) {
    NONE(0), TEAM(11), SQUAD(12), SECTION(13), PLATOON(14), COMPANY(15), BATTALION(16), REGIMENT(17), BRIGADE(18),
    DIVISION(21), CORPS(22), ARMY(23), ARMY_GROUP(24), REGION(25), COMMAND(26),
    WHEELED(31), WHEELED_CROSS_COUNTRY(32), TRACKED(33), WHEELED_AND_TRACKED(34), TOWED(35), RAIL(36), PACK_ANIMALS(37),
    OVER_SNOW(41), SLED(42), BARGE(51), AMPHIBIOUS(52), SHORT_TOWED_ARRAY(61), LONG_TOWED_ARRAY(62),
}

/**
 * The code of a symbol in MIL-STD-2525D or APP-6D: 20 digits, or 30 with extra ones. The first two tell the standard.
 *
 * Use [parse] for a code from a message, or [of] to put one together.
 */
@JvmInline
public value class SymbolCode private constructor(public val digits: String) {
    /** Null for another version, such as MIL-STD-2525E. */
    public val standard: SymbolStandard? get() = SymbolStandard.entries.find { it.version == digits.substring(0, 2).toInt() }
    public val identity: Identity? get() = Identity.entries.find { it.digit == digits[3].digitToInt() }
    public val context: Context? get() = Context.entries.find { it.digit == digits[2].digitToInt() }
    public val symbolSet: SymbolSet? get() = SymbolSet.entries.find { it.number == digits.substring(4, 6).toInt() }

    /** Six digits: entity, entity type and entity subtype. */
    public val entity: String get() = digits.substring(10, 16)

    /** The same symbol for another side, for example when a track is identified. */
    public fun with(identity: Identity): SymbolCode = replace(3, identity.digit.toString())
    public fun with(status: Status): SymbolCode = replace(6, status.digit.toString())
    public fun with(role: Role): SymbolCode = replace(7, role.digit.toString())
    public fun with(size: Size): SymbolCode = replace(8, twoDigits(size.number))

    private fun replace(at: Int, text: String) = SymbolCode(digits.replaceRange(at, at + text.length, text))

    override fun toString(): String = digits

    public companion object {
        /** Returns null unless the text is 20 or 30 digits. Spaces and dashes are ignored. */
        public fun parseOrNull(text: String): SymbolCode? {
            val digits = text.filter { it != ' ' && it != '-' }
            val isCode = (digits.length == 20 || digits.length == 30) && digits.all { it in '0'..'9' }
            return if (isCode) SymbolCode(digits) else null
        }

        /** @throws IllegalArgumentException unless the text is 20 or 30 digits. */
        public fun parse(text: String): SymbolCode =
            requireNotNull(parseOrNull(text)) { "A symbol code has 20 or 30 digits, unlike \"$text\"" }

        /**
         * Puts a code together.
         *
         * @param entity six digits from the table of the [symbolSet], such as `110104` for a fighter in [SymbolSet.AIR].
         * @param modifier1 two digits from the table for the upper modifier.
         * @param modifier2 two digits from the table for the lower modifier.
         */
        public fun of(
            identity: Identity,
            symbolSet: SymbolSet,
            entity: String,
            modifier1: String = "00",
            modifier2: String = "00",
            size: Size = Size.NONE,
            role: Role = Role.NONE,
            status: Status = Status.PRESENT,
            context: Context = Context.REALITY,
            standard: SymbolStandard = SymbolStandard.MIL_STD_2525D,
        ): SymbolCode {
            require(entity.length == 6 && modifier1.length == 2 && modifier2.length == 2) {
                "An entity has 6 digits and a modifier 2, unlike \"$entity\", \"$modifier1\" and \"$modifier2\""
            }
            return parse(
                "${standard.version}${context.digit}${identity.digit}${twoDigits(symbolSet.number)}${status.digit}${role.digit}" +
                    twoDigits(size.number) + entity + modifier1 + modifier2,
            )
        }

        private fun twoDigits(number: Int) = number.toString().padStart(2, '0')
    }
}
