package aob.gis.prototype

import aob.gis.drawing.MeasureUnits
import aob.gis.map.EllipseForm
import aob.gis.map.LineDash
import aob.gis.map.LineForm
import aob.gis.map.MapScene
import aob.gis.map.PointForm
import aob.gis.map.RasterLayer
import aob.gis.map.SectorForm
import aob.gis.map.Shape
import aob.gis.map.ShapeLayer
import aob.gis.map.ShapeStyle
import aob.gis.map.TileSource
import aob.gis.projection.Geodesic
import aob.gis.raster.AntennaBeam
import aob.gis.raster.DtedSource
import aob.gis.raster.HeightReference
import aob.gis.raster.JointViewshed
import aob.gis.raster.LineOfSight
import aob.gis.raster.Refraction
import aob.gis.raster.Sight
import aob.gis.raster.TerrainProfile
import aob.gis.raster.Viewshed
import aob.gis.raster.ViewshedStyle
import aob.gis.raster.ViewshedTarget
import kotlin.concurrent.Volatile
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/** What [Sighting] finds out about the terrain. */
enum class SightMode(val title: String) {
    LINE("Line of sight"), PROFILE("Profile"), VIEWSHED("Viewshed"), ANTENNA("Antenna");

    /** Whether it is about everything around one place, and not about a line. */
    val isArea: Boolean get() = this == VIEWSHED || this == ANTENNA
}

/**
 * Shows on the terrain what can be seen from a place, and the heights along a line. Any number of these
 * analyses can be on the map, each with its own places and settings. The numbers of this class belong to
 * the selected one, or to the next one if none is selected.
 */
class Sighting(private val scene: MapScene, private val terrain: Terrain, private val pixelRatio: Float) : MapTool {
    /** @param rgb null for the colour of the analysis. */
    private data class Target(val height: Double, val rgb: Int? = null)

    /** Metres above the ground, metres to the edge, and degrees. Not every kind of analysis needs all of them. */
    private data class Settings(
        val height: Double, val targets: List<Target>, val radius: Double, val isRadar: Boolean = false,
        val isFixed: Boolean = false, val bearing: Double = 0.0, val beamWidth: Double = 90.0,
        val lowest: Double = -90.0, val highest: Double = 90.0,
        val reference: HeightReference = HeightReference.GROUND,
        /** For merged antennas: stronger colours where several of them cover the land. */
        val showsOverlap: Boolean = false,
    )

    private data class Analysis(
        val id: Int,
        val mode: SightMode,
        /** Counts those of the same kind, for the name. */
        val number: Int,
        /** Its place in [AREA_COLORS]. */
        val color: Int,
        /** `longitude, latitude` pairs. An area has one, and merged antennas have none of their own. */
        val points: List<Double>,
        val settings: Settings,
        /** The ids of the antennas that this one merges. They stay in the list behind it. */
        val parts: List<Int> = emptyList(),
    ) {
        val isMerged get() = parts.isNotEmpty()
        val name get() = "${if (isMerged) "Merged" else mode.title} $number"
        val rgb get() = if (mode.isArea) AREA_COLORS[color] else LINE_RGB
        val isTurnable get() = mode == SightMode.ANTENNA && settings.isFixed
        val refraction get() = if (settings.isRadar) Refraction.RADAR else Refraction.LIGHT
        val beam get() = with(settings) {
            when {
                mode != SightMode.ANTENNA -> AntennaBeam()
                isFixed -> AntennaBeam.fixed(bearing, beamWidth, lowest, highest)
                else -> AntennaBeam.rotating(lowest, highest)
            }
        }
    }

    /** Everything the user has done. It never changes, so that undo only needs the ones before. */
    private data class State(
        val analyses: List<Analysis> = emptyList(),
        /** The id of an analysis, or -1. */
        val selected: Int = -1,
        /** False while the selected line still follows the pointer. */
        val isFinished: Boolean = true,
    ) {
        /** The merged antennas that this one belongs to. */
        fun mergeOf(id: Int) = analyses.find { id in it.parts }

        /** Parts come behind the one that merges them, and a single part needs no merging. */
        fun tidy(): State {
            val ids = analyses.map { it.id }
            val kept = analyses.map { it.copy(parts = it.parts.filter(ids::contains)) }
                .filterIndexed { i, analysis -> !analyses[i].isMerged || analysis.parts.size > 1 }
            val parts = kept.flatMap { it.parts }
            val sorted = kept.filter { it.id !in parts }.flatMap { analysis -> listOf(analysis) + kept.filter { it.id in analysis.parts } }
            return copy(analyses = sorted, selected = if (sorted.any { it.id == selected }) selected else -1)
        }
    }

    private sealed interface Question {
        val targets: List<ViewshedTarget>
        val reference: HeightReference

        /** For a place that still moves: a coarse answer that comes at once. */
        val isQuick: Boolean
    }

    private data class ViewQuestion(
        val terrain: DtedSource, val observer: List<Double>, val height: Double, val radius: Double, val isRadar: Boolean,
        override val targets: List<ViewshedTarget>, override val reference: HeightReference, val beam: AntennaBeam, override val isQuick: Boolean,
    ) : Question

    /** About merged antennas, once each of them has its answer. */
    private data class JointQuestion(
        val viewsheds: List<Viewshed>, val showsOverlap: Boolean,
        override val targets: List<ViewshedTarget>, override val reference: HeightReference, override val isQuick: Boolean,
    ) : Question

    /**
     * @param viewshed null for merged antennas, and if the height of the ground is not known.
     * @param all square metres that could be seen at best.
     * @param seen square metres for each target.
     * @param overlap the same for what at least two of the merged antennas see.
     * @param isCoarse false if a quick question got a full answer, because that was there already.
     * @param picture null if there is nothing to show.
     */
    private class ViewAnswer(
        val question: Question, val viewshed: Viewshed?, val all: Double, val seen: List<Double>, val unknown: Double, val isCoarse: Boolean,
        val overlap: List<Double> = emptyList(), val picture: ((ViewshedStyle) -> TileSource)?,
    )

    /** What is known about one analysis. */
    private class Outcome {
        var askedLine: Pair<DtedSource, List<Double>>? = null
        var profile: TerrainProfile? = null
        var sight: LineOfSight? = null
        var sightSettings: Settings? = null
        var askedView: Question? = null
        var view: ViewAnswer? = null
        var problem = ""

        var picture: RasterLayer? = null
        var shownView: ViewAnswer? = null
        var showsHidden = false

        /** The picture before, which stays until the new one is there. */
        var oldPicture: RasterLayer? = null
        var oldFrames = 0
    }

    /** Works on one question at a time. Of each analysis, only the last question waits. */
    private class Desk<Q : Any, A>(private val work: suspend (Int, Q) -> A) {
        private val waiting = LinkedHashMap<Int, Q>()

        @Volatile
        private var answer: Pair<Int, Result<A>>? = null
        private var isBusy = false

        fun ask(id: Int, question: Q) {
            waiting[id] = question
            start()
        }

        /** Forgets what nobody has started with. */
        fun forget(id: Int) {
            waiting.remove(id)
        }

        /** The id of the analysis and its answer. */
        fun poll(): Pair<Int, Result<A>>? {
            val result = answer ?: return null
            answer = null
            isBusy = false
            return result
        }

        /** Goes on with the next question. */
        fun start() {
            if (isBusy) return
            val (id, question) = waiting.entries.firstOrNull() ?: return
            waiting.remove(id)
            isBusy = true
            val run: suspend () -> A = { work(id, question) }
            run.startCoroutine(Continuation(EmptyCoroutineContext) { answer = id to it })
        }
    }

    override var isActive = false
        private set

    private var state = State()
    private val undo = ArrayList<State>()
    private val redo = ArrayList<State>()
    private var lastId = 0

    /** What the next analysis of each kind gets: the numbers that were used last. */
    private val defaults = HashMap<SightMode, Settings>().also {
        for (mode in SightMode.entries) it[mode] = Settings(2.0, listOf(Target(2.0)), 10_000.0)
        // An antenna stands higher and sees farther than a person.
        it[SightMode.ANTENNA] = Settings(10.0, listOf(Target(100.0)), 30_000.0, isRadar = true)
    }

    private val selected: Analysis? get() = state.analyses.find { it.id == state.selected }

    /** What the next click begins. If an analysis is selected, it is of this kind. */
    var mode = SightMode.LINE
        set(value) {
            if (value == field) return
            cancelUnfinished()
            field = value
            preview = null
            if (selected?.mode != value) state = state.copy(selected = -1)
            changed()
        }

    private val settings get() = selected?.settings ?: defaults.getValue(mode)

    private fun set(next: Settings) {
        if (next == settings) return
        val selected = selected
        if (selected?.isMerged != true) defaults[mode] = next
        if (selected == null) return
        change(state.with(selected.copy(settings = next)))
    }

    private fun State.with(analysis: Analysis) = copy(analyses = analyses.map { if (it.id == analysis.id) analysis else it })

    /** Metres above the ground of the observer or the antenna. */
    var observerHeight: Double
        get() = settings.height
        set(value) = set(settings.copy(height = value.coerceIn(0.0, MAX_HEIGHT)))

    /** Metres of the target, or of the first one of an antenna. */
    var targetHeight: Double
        get() = settings.targets[0].height
        set(value) = changeTarget(0) { it.copy(height = value.coerceIn(0.0, MAX_HEIGHT)) }

    /** What an antenna looks for. Each place on the map gets the colour of the lowest one that it covers. */
    val targets: List<ViewshedTarget> get() = selected?.let(::targets) ?: targets(settings, AREA_COLORS[nextColor()])

    /** Merged antennas all look for the same. */
    private fun targets(analysis: Analysis) = owner(analysis).let { targets(it.settings, it.rgb) }

    /** The merged antennas that an antenna belongs to, or itself. */
    private fun owner(analysis: Analysis) = state.mergeOf(analysis.id) ?: analysis

    private fun targets(settings: Settings, rgb: Int) = settings.targets.map { ViewshedTarget(it.height, it.rgb ?: rgb) }

    private fun changeTarget(index: Int, change: (Target) -> Target) =
        set(settings.copy(targets = settings.targets.mapIndexed { i, target -> if (i == index) change(target) else target }))

    fun setTargetHeight(index: Int, height: Double) = changeTarget(index) { it.copy(height = height.coerceIn(0.0, MAX_HEIGHT)) }

    fun setTargetColor(index: Int, rgb: Int) = changeTarget(index) { it.copy(rgb = rgb and 0xFFFFFF) }

    val canAddTarget: Boolean get() = settings.targets.size < MAX_TARGETS

    /** Adds one that is higher than the others, in a colour that none of them has. */
    fun addTarget() {
        if (!canAddTarget) return
        val used = targets
        val rgb = freeColor(used)
        val height = (used.maxOf { it.height } * 2).coerceIn(100.0, MAX_HEIGHT)
        set(settings.copy(targets = settings.targets + Target(height, rgb)))
    }

    private fun freeColor(used: List<ViewshedTarget>) = TARGET_COLORS.first { color -> used.none { it.rgb == color } }

    /** The last one stays. */
    fun removeTarget(index: Int) {
        if (settings.targets.size > 1) set(settings.copy(targets = settings.targets.filterIndexed { i, _ -> i != index }))
    }

    /** Whether the heights of the targets are altitudes above the sea, and not above the ground. */
    var isAboveSea: Boolean
        get() = settings.reference == HeightReference.SEA
        set(value) = set(settings.copy(reference = if (value) HeightReference.SEA else HeightReference.GROUND))

    /** Metres from the observer or the antenna to the edge of what is worked out. */
    var radius: Double
        get() = settings.radius
        set(value) = set(settings.copy(radius = value.coerceIn(100.0, MAX_RADIUS)))

    /** Radar waves bend more than light. For an antenna, that is always so. */
    var isRadar: Boolean
        get() = settings.isRadar
        set(value) = set(settings.copy(isRadar = value || mode == SightMode.ANTENNA))

    /** A fixed antenna covers a sector, and a rotating one the whole circle. */
    var isFixed: Boolean
        get() = settings.isFixed
        set(value) = set(settings.copy(isFixed = value))

    /** Degrees from north to the middle of the beam of a fixed antenna. */
    var bearing: Double
        get() = settings.bearing
        set(value) = set(settings.copy(bearing = value.mod(360.0)))

    /** Degrees from side to side of a fixed antenna. */
    var beamWidth: Double
        get() = settings.beamWidth
        set(value) = set(settings.copy(beamWidth = value.coerceIn(0.1, 360.0)))

    /** Degrees above the horizontal where the beam begins and ends. */
    val lowestAngle: Double get() = settings.lowest
    val highestAngle: Double get() = settings.highest

    fun limitAngles(lowest: Double, highest: Double) {
        val low = lowest.coerceIn(-90.0, 89.9)
        set(settings.copy(lowest = low, highest = highest.coerceIn(low + 0.1, 90.0)))
    }

    /** The lines and places. */
    val layer = ShapeLayer(aboveItems = true).also {
        it.name = "Line of sight"
        it.pixelScale = pixelRatio
        scene.addShapes(it)
    }

    /** Whether a viewshed or an antenna is shown below the pointer before the click. */
    var followsPointer = false
        set(value) {
            field = value
            preview = null
            changed()
        }

    /** The area below the pointer, which is not one of the analyses before the click. */
    private var preview: Analysis? = null

    /** When the pointer last moved an area. */
    private var lastMove = TimeSource.Monotonic.markNow()
    private var isMoving = false

    /** Where the pointer is while a line is not finished. */
    private var hover: List<Double>? = null

    /** The point of the selected analysis that the pointer drags: its place in the line, [AIM], or -1. */
    private var dragged = -1

    /** What was there before the drag. */
    private var beforeDrag = State()
    private var pressX = Float.NaN
    private var pressY = Float.NaN
    private var touchRadius = 8f

    private var usedTerrain: DtedSource? = null
    private var isStale = false
    private var isDrawingStale = false

    private val outcomes = HashMap<Int, Outcome>()
    private val profiles = Desk<Pair<DtedSource, List<Double>>, TerrainProfile> { _, (source, line) ->
        TerrainProfile.of(source, line.toDoubleArray())
    }

    /** The quick questions don't wait for a full answer. */
    private val quickViews = Desk<ViewQuestion, ViewAnswer>(::look)
    private val fullViews = Desk<ViewQuestion, ViewAnswer>(::look)
    private val jointViews = Desk<JointQuestion, ViewAnswer> { _, question -> lookTogether(question) }

    /** The ground along the selected line, and what can be seen of it if it is a line of sight. */
    var profile: TerrainProfile? = null
        private set
    var sight: LineOfSight? = null
        private set

    /** Goes up when [profile] or [sight] change, so that a chart knows when to draw again. */
    var revision = 0
        private set

    /** A place of the [profile] to show on the map, or -1. */
    var marked = -1
        set(value) {
            if (field == value) return
            field = value
            isDrawingStale = true
        }

    /** Why the last click did nothing. */
    private var refusal = ""

    val canUndo: Boolean get() = undo.isNotEmpty()
    val canRedo: Boolean get() = redo.isNotEmpty()
    val isEmpty: Boolean get() = state.analyses.isEmpty()

    /** Results stay on the map after the tool ends. */
    override fun activate(on: Boolean) {
        isActive = on
        if (on) layer.isVisible = true else cancelUnfinished()
        stopDrag()
        marked = -1
        preview = null
        changed()
    }

    fun nextMode() {
        mode = SightMode.entries[(mode.ordinal + 1) % SightMode.entries.size]
    }

    override val status: String get() = mode.title.lowercase()

    // The analyses.

    /** The names of all analyses, each with its result in a few words. */
    val names: List<String> get() = state.analyses.map { "${it.name}: ${summary(it)}" }

    /** The place of the selected one in [names], or -1. */
    val selectedIndex: Int get() = state.analyses.indexOfFirst { it.id == state.selected }

    fun select(index: Int) {
        cancelUnfinished()
        select(state.analyses.getOrNull(index) ?: return)
    }

    private fun select(analysis: Analysis) {
        state = state.copy(selected = analysis.id)
        // Not before, because another kind takes the selection away.
        mode = analysis.mode
        changed()
    }

    fun remove(index: Int) {
        cancelUnfinished()
        val analysis = state.analyses.getOrNull(index) ?: return
        change(state.copy(analyses = state.analyses - analysis).tidy())
    }

    // Merged antennas.

    /** Whether the selected analysis is one of merged antennas. */
    val isMerged: Boolean get() = selected?.isMerged == true

    /** Whether an analysis is an antenna that belongs to merged ones. */
    fun isPart(index: Int): Boolean = state.analyses.getOrNull(index)?.let { state.mergeOf(it.id) } != null

    /** The places in [names] of all that [merge] can take: antennas on their own, and merged ones. */
    val mergeable: List<Int> get() = state.analyses.indices.filter { state.analyses[it].mode == SightMode.ANTENNA && !isPart(it) }

    /**
     * Makes one analysis of several antennas. It shows what at least one of them covers, at every altitude that any of them
     * looked for. The antennas can still be moved and changed.
     */
    fun merge(indices: List<Int>) {
        cancelUnfinished()
        val chosen = mergeable.filter { it in indices }.map { state.analyses[it] }
        if (chosen.size < 2) return
        // Merged ones that take part become one with the others.
        val rest = state.analyses.filter { it !in chosen || !it.isMerged }
        val number = (1..rest.size + 1).first { number -> rest.none { it.isMerged && it.number == number } }
        val parts = chosen.flatMap { it.parts.ifEmpty { listOf(it.id) } }
        val color = nextColor(rest.filter { it.id !in parts })
        // Heights above the ground say nothing about those above the sea, so the first one decides.
        val reference = chosen[0].settings.reference
        val targets = ArrayList<ViewshedTarget>()
        for (target in chosen.filter { it.settings.reference == reference }.flatMap { it.settings.targets }.distinctBy { it.height }.sortedBy { it.height }) {
            if (targets.size == MAX_TARGETS) break
            val rgb = target.rgb ?: AREA_COLORS[color]
            targets += ViewshedTarget(target.height, if (targets.none { it.rgb == rgb }) rgb else freeColor(targets))
        }
        val settings = chosen[0].settings.copy(
            isFixed = false, reference = reference, targets = targets.map { target -> Target(target.height, target.rgb.takeIf { it != AREA_COLORS[color] }) },
        )
        val merged = Analysis(++lastId, SightMode.ANTENNA, number, color, emptyList(), settings, parts)
        val at = rest.indexOfFirst { it.id in parts }
        val next = State(rest.take(at) + merged + rest.drop(at), merged.id).tidy()
        change(next)
        mode = SightMode.ANTENNA
        changed()
    }

    /** Takes merged antennas apart, or takes a single one out of them. */
    fun split(index: Int) {
        val analysis = state.analyses.getOrNull(index) ?: return
        val merged = state.mergeOf(analysis.id) ?: return if (analysis.isMerged) remove(index) else Unit
        change(state.with(merged.copy(parts = merged.parts - analysis.id)).tidy())
    }

    /** Whether the colours are stronger where several of the merged antennas cover the land. */
    var showsOverlap: Boolean
        get() = settings.showsOverlap
        set(value) = set(settings.copy(showsOverlap = value))

    /** Takes everything off the map. */
    fun clear() {
        cancelUnfinished()
        if (!isEmpty) change(State())
    }

    /** Adds an analysis to the map, and selects it. */
    private fun add(place: List<Double>) {
        val all = state.analyses
        if (!hasRoom) {
            preview = null
            changed()
            refusal = "There is room for $MAX_ANALYSES analyses. Remove one first."
            return
        }
        val analysis = next(++lastId, place)
        // What is known already stays on the map until the full answer is there.
        if (preview != null) outcomes.remove(PREVIEW)?.let { outcomes[analysis.id] = it }
        preview = null
        change(State(all + analysis, analysis.id, isFinished = mode.isArea))
    }

    private val hasRoom get() = state.analyses.count { !it.isMerged } < MAX_ANALYSES

    private fun next(id: Int, place: List<Double>): Analysis {
        val all = state.analyses
        val numbers = all.filter { it.mode == mode && !it.isMerged }.map { it.number }
        return Analysis(id, mode, (1..all.size + 1).first { it !in numbers }, nextColor(), place, if (isMerged) defaults.getValue(mode) else settings)
    }

    /** @param analyses all but the parts of merged antennas, which have the same colour. */
    private fun nextColor(analyses: List<Analysis> = state.analyses.filter { state.mergeOf(it.id) == null }): Int {
        val areas = analyses.filter { it.mode.isArea }
        return AREA_COLORS.indices.minBy { color -> areas.count { it.color == color } }
    }

    /** Shows what can be seen from a place. */
    fun lookFrom(longitude: Double, latitude: Double) {
        mode = SightMode.VIEWSHED
        add(listOf(longitude, latitude))
    }

    // The pointer.

    override fun down(x: Float, y: Float, touchRadius: Float): Boolean {
        pressX = x
        pressY = y
        this.touchRadius = touchRadius
        // Clicking the last point again finishes a profile.
        if (!state.isFinished) return false
        val (analysis, point) = pointAt(x, y) ?: return false
        select(analysis)
        dragged = point
        beforeDrag = state
        return true
    }

    override fun move(x: Float, y: Float) {
        val place = place(x, y) ?: return
        val selected = selected
        if (dragged != -1 && selected != null) {
            state = state.with(
                if (dragged == AIM) {
                    selected.copy(settings = selected.settings.copy(bearing = bearing(selected.points, place)))
                } else {
                    selected.copy(points = selected.points.toMutableList().also { it[2 * dragged] = place[0]; it[2 * dragged + 1] = place[1] })
                }
            )
            moved()
        } else if (!state.isFinished && pressX.isNaN()) {
            hover = place
            changed()
        } else if (followsPointer && mode.isArea && pressX.isNaN() && hasRoom) {
            // Over a point that can be dragged, it would be in the way.
            preview = if (pointAt(x, y) == null) next(PREVIEW, place) else null
            moved()
        }
    }

    /** The pointer is no longer over the map. */
    override fun leave() {
        if (preview == null) return
        preview = null
        changed()
    }

    private fun moved() {
        lastMove = TimeSource.Monotonic.markNow()
        isMoving = true
        changed()
    }

    override fun up(x: Float, y: Float) {
        val isClick = hypot(x - pressX, y - pressY) < CLICK_PIXELS * pixelRatio
        pressX = Float.NaN
        if (dragged != -1) return stopDrag()
        if (!isClick) return
        val place = place(x, y) ?: return
        val line = selected
        when {
            state.isFinished || line == null -> add(place)
            pointAt(x, y).let { it?.first == line && it.second == line.points.size / 2 - 1 } -> if (mode == SightMode.PROFILE) finish()
            else -> change(state.with(line.copy(points = line.points + place)).copy(isFinished = mode == SightMode.LINE))
        }
        hover = null
    }

    override fun cancelPointer() {
        stopDrag()
        pressX = Float.NaN
    }

    private fun stopDrag() {
        if (dragged == -1) return
        dragged = -1
        // A click on a point only selects.
        isMoving = false
        isStale = true
        if (beforeDrag == state) return
        selected?.let { defaults[it.mode] = it.settings }
        val after = state
        state = beforeDrag
        change(after)
    }

    private fun place(x: Float, y: Float): List<Double>? =
        scene.view.toGeographic(x.toDouble(), y.toDouble()).takeUnless { it[0].isNaN() || it[1].isNaN() }?.asList()

    /** Tenths of a degree are finer than anyone can point. */
    private fun bearing(from: List<Double>, to: List<Double>) =
        ((Geodesic.between(from[0], from[1], to[0], to[1]).bearing * 10).roundToInt() / 10.0).mod(360.0)

    /** The end of the beam's middle line, where the pointer can turn a fixed antenna. */
    private fun aim(antenna: Analysis) = DoubleArray(2).also {
        Geodesic.destination(antenna.points[0], antenna.points[1], antenna.settings.bearing, antenna.settings.radius, it)
    }

    /** The analysis and its point under the pointer. The selected one is on top of the others. */
    private fun pointAt(x: Float, y: Float): Pair<Analysis, Int>? {
        fun isAt(longitude: Double, latitude: Double): Boolean {
            val pixel = scene.view.toPixel(longitude, latitude)
            return hypot(pixel[0] - x, pixel[1] - y) <= touchRadius * pixelRatio
        }
        for (analysis in listOfNotNull(selected) + state.analyses.asReversed()) {
            val points = analysis.points
            val point = (points.size / 2 - 1 downTo 0).firstOrNull { isAt(points[2 * it], points[2 * it + 1]) }
            if (point != null) return analysis to point
            // Only the selected one shows it.
            if (analysis.id == state.selected && analysis.isTurnable && aim(analysis).let { isAt(it[0], it[1]) }) return analysis to AIM
        }
        return null
    }

    override fun secondClick(x: Float, y: Float): Boolean = finish()

    /** Keeps the points of an unfinished profile. Returns false if there is nothing to finish. */
    private fun finish(): Boolean {
        if (state.isFinished) return false
        val line = selected
        if (line == null || line.mode != SightMode.PROFILE || line.points.size < 4) return cancelUnfinished()
        hover = null
        state = state.copy(isFinished = true)
        changed()
        return true
    }

    /** Goes back to what was there before an unfinished line. */
    private fun cancelUnfinished(): Boolean {
        if (state.isFinished) return false
        while (!state.isFinished) state = undo.removeLast()
        hover = null
        changed()
        return true
    }

    /** [ToolKey.REMOVE] takes away the selected analysis, and [clear] all of them. */
    override fun key(key: ToolKey): Boolean {
        when (key) {
            ToolKey.FINISH -> finish()
            ToolKey.CANCEL -> return cancelUnfinished()
            ToolKey.REMOVE -> if (!cancelUnfinished()) remove(selectedIndex)
            ToolKey.UNDO -> step(undo, redo)
            ToolKey.REDO -> step(redo, undo)
        }
        return true
    }

    private fun change(next: State) {
        undo += state
        redo.clear()
        if (undo.size > MAX_UNDO && undo[1].isFinished) undo.removeFirst()
        state = next
        changed()
    }

    private fun step(from: ArrayList<State>, to: ArrayList<State>) {
        if (dragged != -1 || from.isEmpty()) return
        to += state
        val next = from.removeLast()
        // An unfinished line must not be cancelled by the change of the mode.
        state = State()
        next.analyses.find { it.id == next.selected }?.let { mode = it.mode }
        state = next
        hover = null
        changed()
    }

    private fun changed() {
        refusal = ""
        isStale = true
        isDrawingStale = true
    }

    // The results.

    override fun update() {
        val source = terrain.source
        if (source !== usedTerrain) {
            usedTerrain = source
            changed()
        }
        // It may have been removed in the meantime, or belong to a terrain that is gone.
        profiles.poll()?.let { (id, result) ->
            outcomes[id]?.takeIf { it.askedLine != null }?.let {
                it.profile = result.getOrNull()
                it.sightSettings = null
                it.problem = result.exceptionOrNull()?.message.orEmpty()
                isStale = true
            }
        }
        quickViews.poll()?.let { (id, result) -> answered(id, result, isQuick = true) }
        fullViews.poll()?.let { (id, result) -> answered(id, result, isQuick = false) }
        // They come one after the other, so a late one is worth showing too.
        jointViews.poll()?.let { (id, result) -> answered(id, result, isQuick = true) }
        if (isMoving && lastMove.elapsedNow() > REST) {
            isMoving = false
            isStale = true
        }
        // Before the next ones come, so that a new picture can take each second frame.
        outcomes.values.forEach(::dropOldPicture)
        if (isStale) {
            isStale = false
            isDrawingStale = true
            refresh(source)
        }
        profiles.start()
        quickViews.start()
        fullViews.start()
        jointViews.start()
        if (isDrawingStale) draw()
    }

    private fun answered(id: Int, result: Result<ViewAnswer>, isQuick: Boolean) {
        val outcome = outcomes[id] ?: return
        val asked = outcome.askedView ?: return
        val view = result.getOrNull()
        // A late quick answer is worth showing while the place moves, but a late full one is not, and
        // nothing replaces the answer to the last question.
        if (if (isQuick) outcome.view?.question == asked else view != null && view.question != asked) return
        outcome.view = view
        outcome.problem = result.exceptionOrNull()?.message.orEmpty()
        isStale = true
    }

    /** All analyses, and the one below the pointer. */
    private val shown: List<Analysis> get() = state.analyses + listOfNotNull(preview)

    private fun line(analysis: Analysis): List<Double> =
        if (analysis.id == state.selected) analysis.points + hover.orEmpty() else analysis.points

    /** Asks for what is not known yet, and shows what is. */
    private fun refresh(source: DtedSource?) {
        // The settings can change while the pointer rests.
        preview = preview?.let { next(PREVIEW, it.points) }
        val shown = shown
        val ids = shown.map { it.id }
        for (id in outcomes.keys - ids.toSet()) {
            val outcome = outcomes.remove(id)!!
            profiles.forget(id)
            quickViews.forget(id)
            fullViews.forget(id)
            jointViews.forget(id)
            outcome.picture?.let(scene::removeRaster)
            outcome.oldPicture?.let(scene::removeRaster)
        }
        // Many dark areas on top of each other would hide what others see, so only a single one shows them.
        val showsHidden = shown.count { it.mode.isArea && state.mergeOf(it.id) == null } == 1
        // Merged antennas need the answers of their parts.
        for (analysis in shown.sortedBy { it.isMerged }) {
            val outcome = outcomes.getOrPut(analysis.id) { Outcome() }
            if (analysis.mode.isArea) {
                if (analysis.isMerged) askTogether(analysis, outcome) else askView(analysis, outcome, source)
                showPicture(analysis, outcome, showsHidden)
            } else {
                askLine(analysis, outcome, source)
            }
        }
        val chosen = outcomes[state.selected]
        if (profile !== chosen?.profile || sight !== chosen?.sight) {
            profile = chosen?.profile
            sight = chosen?.sight
            marked = -1
            revision++
        }
    }

    private fun askLine(analysis: Analysis, outcome: Outcome, source: DtedSource?) {
        val line = line(analysis)
        val question = if (source == null || line.size < 4) null else source to line
        if (question != outcome.askedLine) {
            outcome.askedLine = question
            outcome.problem = ""
            if (question != null) profiles.ask(analysis.id, question) else profiles.forget(analysis.id)
        }
        if (question == null) outcome.profile = null
        val profile = outcome.profile
        // The heights above the ground can be changed without reading it again.
        if (profile == null || !profile.isStraight || analysis.mode == SightMode.PROFILE) {
            outcome.sight = null
        } else if (outcome.sightSettings != analysis.settings) {
            outcome.sight = profile.lineOfSight(analysis.settings.height, analysis.settings.targets[0].height, analysis.refraction)
        }
        outcome.sightSettings = if (profile == null) null else analysis.settings
    }

    private fun askView(analysis: Analysis, outcome: Outcome, source: DtedSource?) {
        val isQuick = isMoving && (analysis.id == PREVIEW || dragged != -1 && analysis.id == state.selected)
        val question = if (source == null) null else with(analysis.settings) {
            ViewQuestion(source, analysis.points, height, radius, isRadar, targets(analysis), owner(analysis).settings.reference, analysis.beam, isQuick)
        }
        if (question == outcome.askedView) return
        outcome.askedView = question
        outcome.problem = ""
        quickViews.forget(analysis.id)
        fullViews.forget(analysis.id)
        when {
            question == null -> outcome.view = null
            isQuick -> quickViews.ask(analysis.id, question)
            else -> fullViews.ask(analysis.id, question)
        }
    }

    private fun askTogether(analysis: Analysis, outcome: Outcome) {
        val views = analysis.parts.map { outcomes[it]?.view ?: return }
        val question = with(analysis.settings) {
            JointQuestion(views.mapNotNull { it.viewshed }, showsOverlap, targets(analysis), reference, views.any { it.isCoarse })
        }
        if (question == outcome.askedView) return
        outcome.askedView = question
        jointViews.ask(analysis.id, question)
    }

    private suspend fun lookTogether(question: JointQuestion): ViewAnswer = with(question) {
        if (viewsheds.isEmpty()) return ViewAnswer(this, null, 1.0, targets.map { 0.0 }, 0.0, isQuick, picture = null)
        val joint = JointViewshed(viewsheds)
        val areas = targets.map { joint.area(it.height, reference, if (isQuick) QUICK_SAMPLES else SAMPLES) }
        ViewAnswer(
            this, null, areas[0].total, areas.map { it.seenByAtLeast(1) }, areas[0].unknown, isQuick, areas.map { it.seenByAtLeast(2) },
        ) { joint.picture(targets, reference, it, showsOverlap) }
    }

    private suspend fun look(id: Int, question: ViewQuestion): ViewAnswer = with(question) {
        val refraction = if (isRadar) Refraction.RADAR else Refraction.LIGHT
        // The answer before is good for every height of the target, and for every beam.
        val last = outcomes[id]?.view
        val isKnown = (last?.question as? ViewQuestion)?.copy(targets = targets, reference = reference, beam = beam, isQuick = isQuick) == question &&
            (isQuick || !last.isCoarse)
        val maxCells = if (isQuick) QUICK_CELLS else Viewshed.MAX_CELLS
        val before = if (isKnown) last?.viewshed else null
        val viewshed = (before ?: Viewshed.of(terrain, observer[0], observer[1], height, radius, refraction, maxCells))?.within(beam)
        val all = PI * radius * radius * beam.width / 360
        val hidden = viewshed?.area(Sight.HIDDEN, targets[0].height, reference) ?: 0.0
        val seen = targets.map { viewshed?.area(Sight.VISIBLE, it.height, reference) ?: 0.0 }
        ViewAnswer(
            this, viewshed, all, seen, (all - seen[0] - hidden).coerceAtLeast(0.0), isCoarse = if (isKnown) last.isCoarse else isQuick,
            picture = viewshed?.let { { style -> it.picture(targets, reference, style) } },
        )
    }

    private fun showPicture(analysis: Analysis, outcome: Outcome, showsHidden: Boolean) {
        // One picture shows all merged antennas.
        val answer = if (state.mergeOf(analysis.id) == null) outcome.view else null
        val name = if (analysis.id == PREVIEW) "" else analysis.name
        outcome.picture?.name = name
        if (answer === outcome.shownView && showsHidden == outcome.showsHidden) return
        // One after the other, or the map would never get to draw one of them.
        if (outcome.oldPicture != null && answer?.picture != null) return
        outcome.shownView = answer
        outcome.showsHidden = showsHidden
        val next = answer?.picture?.let { RasterLayer(it(if (showsHidden) ViewshedStyle() else ViewshedStyle(hiddenOpacity = 0f))) }
        val last = outcome.picture
        // The new one gets the place and the settings of the last one, which goes once the new one is drawn.
        outcome.oldPicture?.let(scene::removeRaster)
        outcome.oldPicture = last
        outcome.oldFrames = 0
        outcome.picture = next
        if (next == null) {
            last?.let(scene::removeRaster)
            outcome.oldPicture = null
            return
        }
        next.name = name
        scene.addRaster(next)
        if (last == null) return
        last.name = ""
        scene.moveLayer(next, scene.layers.indexOf(last) + 1)
        LayerSettings(last).applyTo(next)
    }

    private fun dropOldPicture(outcome: Outcome) {
        val old = outcome.oldPicture ?: return
        if (++outcome.oldFrames < 2 || outcome.picture?.loadingTiles != 0) return
        scene.removeRaster(old)
        outcome.oldPicture = null
        // Another one can be waiting.
        isStale = true
    }

    // The drawing.

    private fun draw() {
        isDrawingStale = false
        layer.clear()
        // The selected one comes last, on top of the others.
        for (analysis in shown.sortedBy { it.id == state.selected }) {
            if (analysis.isMerged) continue
            if (analysis.mode.isArea) drawArea(analysis) else drawLine(analysis)
        }
        val profile = profile ?: return
        if (marked in 0 until profile.size) addDot(profile.places[2 * marked], profile.places[2 * marked + 1], 0xFFFFFF)
    }

    private fun drawArea(analysis: Analysis) {
        val (longitude, latitude) = analysis.points
        val isSelected = analysis.id == state.selected
        val owner = owner(analysis)
        val rgb = owner.rgb
        val edge = with(analysis.settings) {
            if (analysis.isTurnable) {
                SectorForm(longitude, latitude, 0.0, radius, bearing - beamWidth / 2, beamWidth)
            } else {
                EllipseForm(longitude, latitude, radius)
            }
        }
        layer.add(Shape(edge, ShapeStyle(rgb, lineWidth = if (isSelected || owner.id == state.selected) 3f else 1.5f, fillOpacity = 0f)))
        if (isSelected && analysis.isTurnable) {
            val aim = aim(analysis)
            val middle = LineForm(doubleArrayOf(longitude, latitude, aim[0], aim[1]))
            layer.add(Shape(middle, ShapeStyle(rgb, lineWidth = 1.5f, dash = LineDash.DASHED), greatCircle = true))
            addDot(aim[0], aim[1], rgb)
        }
        addDot(longitude, latitude, rgb, isSelected)
    }

    private fun drawLine(analysis: Analysis) {
        val line = line(analysis)
        if (line.size >= 4) drawGround(line, outcomes[analysis.id])
        for (i in line.indices step 2) addDot(line[i], line[i + 1], LINE_RGB, analysis.id == state.selected)
    }

    private fun drawGround(line: List<Double>, outcome: Outcome?) {
        val profile = outcome?.profile
        val sight = outcome?.sight
        // While the pointer moves, the profile can still belong to the place before.
        val isCurrent = profile != null && profile.places.take(2) == line.take(2) && profile.places.takeLast(2) == line.takeLast(2)
        if (profile == null || sight == null || !isCurrent) {
            layer.add(Shape(LineForm(line.toDoubleArray()), ShapeStyle(LINE_RGB), greatCircle = true))
            return
        }
        val spacing = profile.length / MAX_LINE_POINTS
        var from = 0
        while (from < profile.size - 1) {
            // The part up to a place looks like the ground at that place.
            val kind = sight.ground[from + 1]
            val points = arrayListOf(profile.places[2 * from], profile.places[2 * from + 1])
            var last = profile.distances[from]
            var to = from + 1
            while (true) {
                val isEnd = to == profile.size - 1 || sight.ground[to + 1] != kind
                if (isEnd || profile.distances[to] - last >= spacing) {
                    points += profile.places[2 * to]
                    points += profile.places[2 * to + 1]
                    last = profile.distances[to]
                }
                if (isEnd) break
                to++
            }
            val style = when (kind) {
                Sight.VISIBLE -> ShapeStyle(VISIBLE_RGB, lineWidth = 3.5f)
                Sight.HIDDEN -> ShapeStyle(HIDDEN_RGB, dash = LineDash.DASHED)
                Sight.UNKNOWN -> ShapeStyle(UNKNOWN_RGB, dash = LineDash.DOTTED)
            }
            layer.add(Shape(LineForm(points.toDoubleArray()), style))
            from = to
        }
        if (sight.sight == Sight.HIDDEN && sight.narrowest >= 0) {
            val at = 2 * sight.narrowest
            layer.add(Shape(PointForm(profile.places[at], profile.places[at + 1]), ShapeStyle(HIDDEN_RGB, lineWidth = 9f)))
        }
    }

    private fun addDot(longitude: Double, latitude: Double, rgb: Int, isLarge: Boolean = true) {
        layer.add(Shape(PointForm(longitude, latitude), ShapeStyle(rgb, lineWidth = if (isLarge) 10f else 7f)))
    }

    // The texts.

    /** What came out for the selected analysis, or what is missing for it, in short lines. */
    val result: String get() {
        if (refusal.isNotEmpty()) return refusal
        if (terrain.source == null) return terrain.problem.ifEmpty { "Waiting for the terrain" }
        val analysis = preview ?: selected ?: return ""
        val outcome = outcomes[analysis.id] ?: return ""
        if (outcome.problem.isNotEmpty()) return outcome.problem
        return when (analysis.mode) {
            SightMode.LINE -> describeSight(outcome)
            SightMode.PROFILE -> describeProfile(outcome)
            SightMode.VIEWSHED, SightMode.ANTENNA -> describeView(analysis, outcome)
        }
    }

    private fun describeSight(outcome: Outcome): String {
        val profile = outcome.profile ?: return ""
        val sight = outcome.sight ?: return "The height of the ground is not known at one of the ends"
        val way = Geodesic.between(profile.places[0], profile.places[1], profile.places[profile.places.size - 2], profile.places.last())
        val answer = when (sight.sight) {
            Sight.VISIBLE -> "Visible"
            Sight.HIDDEN -> "Hidden"
            Sight.UNKNOWN -> "Not known, because heights are missing on the way"
        }
        val lines = arrayListOf(answer, "Distance ${length(way.distance)}, bearing ${MeasureUnits.bearing(way.bearing)}")
        if (sight.sight == Sight.HIDDEN) {
            lines += "The target needs ${metres(sight.neededHeight)} above the ground to be seen"
            lines += "The line runs deepest below the ground after ${length(profile.distances[sight.narrowest])}"
        } else if (sight.narrowest >= 0) {
            lines += "Closest to the ground after ${length(profile.distances[sight.narrowest])}: ${metres(sight.clearance)}"
        }
        return lines.joinToString("\n")
    }

    private fun describeProfile(outcome: Outcome): String {
        val profile = outcome.profile ?: return ""
        val range = profile.range ?: return "No heights are known here"
        return "Length ${length(profile.length)}\nUp ${metres(profile.climb)}, down ${metres(profile.descent)}\n" +
            "Lowest ${metres(range.start)}, highest ${metres(range.endInclusive)}"
    }

    private fun describeView(analysis: Analysis, outcome: Outcome): String {
        val view = outcome.view ?: return "Working"
        val name = if (analysis.isMerged) "antennas" else if (analysis.mode == SightMode.ANTENNA) "antenna" else "observer"
        if (view.picture == null) return "The height of the ground is not known at the $name"
        // The edge of the circle cuts through cells, which is not worth a line.
        val unknown = view.unknown / view.all
        val word = if (analysis.mode == SightMode.ANTENNA) "covered" else "visible"
        val lines = view.question.targets.indices.sortedBy { view.question.targets[it].height }.joinToString("\n") {
            val height = if (view.seen.size > 1) "${metres(view.question.targets[it].height)}: " else ""
            val area = if (view.seen[it] > 0) ", ${MeasureUnits.METRIC.area(view.seen[it])}" else ""
            val overlap = if (analysis.isMerged) ", ${(view.overlap.getOrElse(it) { 0.0 } / view.all * 100).roundToInt()} % by two or more" else ""
            "$height${percent(view, it)} % $word$area$overlap"
        }
        val place = view.viewshed?.let { "The $name stands at ${metres(it.groundHeight)}" } ?: "${analysis.parts.size} antennas together"
        val merged = state.mergeOf(analysis.id)?.let { "\nPart of ${it.name}, which has the altitudes" }.orEmpty()
        return "$lines\n$place$merged" +
            if (unknown > 0.02) "\nNot known for ${(unknown * 100).roundToInt()} %, because heights are missing" else ""
    }

    private fun percent(view: ViewAnswer, target: Int) = (view.seen[target] / view.all * 100).roundToInt()

    /** The result in a few words, for a list. */
    private fun summary(analysis: Analysis): String {
        val outcome = outcomes[analysis.id] ?: return "working"
        if (outcome.problem.isNotEmpty()) return "failed"
        if (analysis.mode.isArea) {
            val view = outcome.view ?: return "working"
            if (view.picture == null) return "not known"
            val percents = view.seen.indices.map { percent(view, it) }
            if (percents.size > 1) return "${percents.min()} to ${percents.max()} %"
            return "${percents[0]} % ${if (analysis.mode == SightMode.ANTENNA) "covered" else "visible"}"
        }
        val profile = outcome.profile ?: return "working"
        if (analysis.mode == SightMode.PROFILE) return length(profile.length)
        return when (outcome.sight?.sight) {
            Sight.VISIBLE -> "visible"
            Sight.HIDDEN -> "hidden"
            else -> "not known"
        }
    }

    private fun length(metres: Double) = MeasureUnits.METRIC.length(metres)

    /**
     * Places of the [profile] for a chart that is [width] pixels wide: the highest one in each pixel, so
     * that no peak is lost.
     */
    fun chartPlaces(width: Int): IntArray {
        val profile = profile ?: return IntArray(0)
        if (profile.size <= width) return IntArray(profile.size) { it }
        val places = ArrayList<Int>()
        for (pixel in 0 until width) {
            val first = (pixel.toLong() * profile.size / width).toInt()
            val next = ((pixel + 1L) * profile.size / width).toInt()
            places += (first until next).maxBy { profile.heights[it].let { height -> if (height.isNaN()) Float.NEGATIVE_INFINITY else height } }
        }
        places[0] = 0
        places[width - 1] = profile.size - 1
        return places.toIntArray()
    }

    private fun color(rgb: Int) = "#${rgb.toString(16).padStart(6, '0')}"

    /** Everything the page shows about the tool, as JSON. */
    fun describe(): String {
        val targets = targets.joinToString(",", "[", "]") { """{"height":${it.height},"color":"${color(it.rgb)}"}""" }
        val analyses = state.analyses.joinToString(",", "[", "]") {
            val kind = if (it.isMerged) "merged" else if (state.mergeOf(it.id) != null) "part" else if (it.mode == SightMode.ANTENNA) "antenna" else ""
            """{"name":"${it.name}","summary":"${summary(it)}","color":"${color(owner(it).rgb)}","kind":"$kind"}"""
        }
        return """{"mode":"${mode.name}","observer":$observerHeight,"target":$targetHeight,"radius":${radius / 1000},"radar":$isRadar,""" +
            """"fixed":$isFixed,"bearing":$bearing,"width":$beamWidth,"lowest":$lowestAngle,"highest":$highestAngle,""" +
            """"targets":$targets,"canAddTarget":$canAddTarget,"sea":$isAboveSea,"overlap":$showsOverlap,""" +
            """"canUndo":$canUndo,"canRedo":$canRedo,"analyses":$analyses,"selected":$selectedIndex,"follows":$followsPointer,"isDrawing":${!state.isFinished},""" +
            """"revision":$revision,"result":"${result.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")}"}"""
    }

    /** The chart of the [profile] as JSON, or an empty text. Unknown heights are null. */
    fun describeChart(width: Int): String {
        val profile = profile ?: return ""
        val places = chartPlaces(width)
        val sight = sight
        fun list(value: (Int) -> Any?) = places.joinToString(",", "[", "]") { value(it).toString() }
        fun tenths(value: Double) = (value * 10).roundToInt() / 10.0
        val seen = if (sight == null) "null" else list { sight.ground[it].ordinal }
        val line = if (sight == null) "null" else list { tenths(sight.lineHeight(it)) }
        return """{"places":${list { it }},"distances":${list { tenths(profile.distances[it]) }},""" +
            """"heights":${list { i -> profile.heights[i].let { if (it.isNaN()) null else tenths(it.toDouble()) } }},""" +
            """"line":$line,"seen":$seen}"""
    }

    companion object {
        const val MAX_RADIUS = Viewshed.MAX_RADIUS
        const val MAX_HEIGHT = 50_000.0
        const val VISIBLE_RGB = 0x3DDC97
        const val HIDDEN_RGB = 0xFF7A6B
        const val UNKNOWN_RGB = 0xB4CBD6
        const val LINE_RGB = 0xFFD166

        /** Each area gets the first colour that the fewest others have. */
        private val AREA_COLORS = intArrayOf(0x3DDC97, 0x5CB3FF, 0xFF8AE2, 0xFFA64D, 0xB79CFF, 0x4FE0E8)

        /** From yellow for low to blue for high targets. */
        private val TARGET_COLORS = intArrayOf(0xFFE14D, 0xFF9F40, 0xFF6B6B, 0xE07BFF, 0x5C8DFF, 0x3DDC97, 0x4FE0E8)

        /** How many targets one antenna can have. */
        const val MAX_TARGETS = 6

        /** A large viewshed takes up to 72 MB. */
        private const val MAX_ANALYSES = 20
        private const val AIM = -2

        /** The id of the area below the pointer. */
        private const val PREVIEW = 0

        /** Places from each merged antenna to its edge, to work out how much land they cover together. */
        private const val SAMPLES = 250
        private const val QUICK_SAMPLES = 60

        /** About 10 ms of work on the desktop. */
        private const val QUICK_CELLS = 150

        /** After this time without a movement, the full answer is worth the work. */
        private val REST = 150.milliseconds
        private const val CLICK_PIXELS = 5
        private const val MAX_UNDO = 100
        private const val MAX_LINE_POINTS = 500

        fun metres(value: Double): String = "${value.roundToInt()} m"
    }
}
