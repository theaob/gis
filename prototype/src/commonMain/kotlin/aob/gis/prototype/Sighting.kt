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
import aob.gis.projection.Geodesic
import aob.gis.raster.AntennaBeam
import aob.gis.raster.DtedSource
import aob.gis.raster.LineOfSight
import aob.gis.raster.Refraction
import aob.gis.raster.Sight
import aob.gis.raster.TerrainProfile
import aob.gis.raster.Viewshed
import kotlin.concurrent.Volatile
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.roundToInt

/** What [Sighting] finds out about the terrain. */
enum class SightMode { LINE, PROFILE, VIEWSHED, ANTENNA }

/** Shows on the terrain what can be seen from a place, and the heights along a line. */
class Sighting(private val scene: MapScene, private val terrain: Terrain, private val pixelRatio: Float) : MapTool {
    /** Everything the user has clicked. It never changes, so that undo only needs the ones before. */
    private data class State(
        /** `longitude, latitude` pairs of a line of sight or a profile. */
        val line: List<Double> = emptyList(),
        val isProfile: Boolean = false,
        /** False while the line still follows the pointer. */
        val isFinished: Boolean = true,
        val observer: List<Double>? = null,
        /** Whether an antenna stands there. */
        val isAntenna: Boolean = false,
        /** Where a fixed antenna looks, in degrees from north. */
        val bearing: Double = 0.0,
    )

    /** An antenna stands higher and sees farther than a person, so each has numbers of its own. */
    private class Reach(var height: Double, var targetHeight: Double, var radius: Double)

    private data class ViewQuestion(
        val terrain: DtedSource, val observer: List<Double>, val height: Double, val radius: Double, val isRadar: Boolean,
        val targetHeight: Double, val isAntenna: Boolean, val beam: AntennaBeam,
    )

    private class ViewAnswer(val question: ViewQuestion, val viewshed: Viewshed?, val seen: Double, val unknown: Double)

    /** Works on one question at a time, and then on the last one that came in the meantime. */
    private class Desk<Q : Any, A>(private val work: suspend (Q) -> A) {
        private var next: Q? = null

        @Volatile
        private var answer: Result<A>? = null
        var isBusy = false
            private set

        fun ask(question: Q) {
            next = question
            start()
        }

        /** Forgets what nobody has started with. */
        fun forget() {
            next = null
        }

        fun poll(): Result<A>? {
            val result = answer ?: return null
            answer = null
            isBusy = false
            start()
            return result
        }

        private fun start() {
            val question = next ?: return
            if (isBusy) return
            next = null
            isBusy = true
            val run: suspend () -> A = { work(question) }
            run.startCoroutine(Continuation(EmptyCoroutineContext) { answer = it })
        }
    }

    override var isActive = false
        private set

    var mode = SightMode.LINE
        set(value) {
            if (value == field) return
            cancelUnfinished()
            field = value
        }

    private val eye = Reach(2.0, 2.0, 10_000.0)
    private val antenna = Reach(10.0, 100.0, 30_000.0)

    /** The numbers for the [mode]. */
    private val reach get() = if (mode == SightMode.ANTENNA) antenna else eye

    /** Metres above the ground of the observer or the antenna. */
    var observerHeight: Double
        get() = reach.height
        set(value) {
            reach.height = value.coerceIn(0.0, MAX_HEIGHT)
            changed()
        }
    var targetHeight: Double
        get() = reach.targetHeight
        set(value) {
            reach.targetHeight = value.coerceIn(0.0, MAX_HEIGHT)
            changed()
        }

    /** Metres from the observer or the antenna to the edge of what is worked out. */
    var radius: Double
        get() = reach.radius
        set(value) {
            reach.radius = value.coerceIn(100.0, MAX_RADIUS)
            changed()
        }

    /** A fixed antenna covers a sector, and a rotating one the whole circle. */
    var isFixed = false
        set(value) {
            field = value
            changed()
        }

    /** Degrees from north to the middle of the beam of a fixed antenna. */
    var bearing: Double
        get() = state.bearing
        set(value) {
            state = state.copy(bearing = value.mod(360.0))
            changed()
        }

    /** Degrees from side to side of a fixed antenna. */
    var beamWidth = 90.0
        set(value) {
            field = value.coerceIn(0.1, 360.0)
            changed()
        }

    /** Degrees above the horizontal where the beam begins and ends. */
    var lowestAngle = -90.0
        private set
    var highestAngle = 90.0
        private set

    fun limitAngles(lowest: Double, highest: Double) {
        lowestAngle = lowest.coerceIn(-90.0, 89.9)
        highestAngle = highest.coerceIn(lowestAngle + 0.1, 90.0)
        changed()
    }

    private val beam get() =
        if (isFixed) AntennaBeam.fixed(bearing, beamWidth, lowestAngle, highestAngle) else AntennaBeam.rotating(lowestAngle, highestAngle)

    /** Radar waves bend more than light. For an antenna, that is always so. */
    var isRadar = false
        set(value) {
            field = value
            changed()
        }
    private val refraction get() = if (isRadar) Refraction.RADAR else Refraction.LIGHT

    /** The lines and places. */
    val layer = ShapeLayer(aboveItems = true).also {
        it.name = "Line of sight"
        it.pixelScale = pixelRatio
        scene.addShapes(it)
    }
    private var picture: RasterLayer? = null

    /** The picture before, which stays until the new one is there. */
    private var oldPicture: RasterLayer? = null
    private var oldFrames = 0

    private var state = State()
    private val undo = ArrayList<State>()
    private val redo = ArrayList<State>()

    /** Where the pointer is while a line is not finished. */
    private var hover: List<Double>? = null

    /** The point that the pointer drags: its place in the line, [OBSERVER], [AIM], or -1. */
    private var dragged = -1
    private var pressX = Float.NaN
    private var pressY = Float.NaN
    private var touchRadius = 8f

    private var usedTerrain: DtedSource? = null
    private var isStale = false
    private var isDrawingStale = false

    private val profiles = Desk<Pair<DtedSource, DoubleArray>, TerrainProfile> { (source, line) -> TerrainProfile.of(source, line) }
    private val views = Desk<ViewQuestion, ViewAnswer>(::look)

    /** The ground along the line, and what can be seen of it if it is a line of sight. */
    var profile: TerrainProfile? = null
        private set
    var sight: LineOfSight? = null
        private set
    private var view: ViewAnswer? = null
    private var problem = ""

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

    val canUndo: Boolean get() = undo.isNotEmpty()
    val canRedo: Boolean get() = redo.isNotEmpty()
    val isEmpty: Boolean get() = state.line.isEmpty() && state.observer == null

    /** Results stay on the map after the tool ends. */
    override fun activate(on: Boolean) {
        isActive = on
        if (on) {
            layer.isVisible = true
            picture?.isVisible = true
        } else {
            cancelUnfinished()
        }
        dragged = -1
        marked = -1
        isDrawingStale = true
    }

    fun nextMode() {
        mode = SightMode.entries[(mode.ordinal + 1) % SightMode.entries.size]
    }

    override val status: String get() = when (mode) {
        SightMode.LINE -> "line of sight"
        SightMode.PROFILE -> "elevation profile"
        SightMode.VIEWSHED -> "viewshed"
        SightMode.ANTENNA -> "antenna"
    }

    // The pointer.

    override fun down(x: Float, y: Float, touchRadius: Float): Boolean {
        pressX = x
        pressY = y
        this.touchRadius = touchRadius
        dragged = pointAt(x, y)
        // Clicking the last point again finishes a profile.
        if (!state.isFinished) dragged = -1
        if (dragged != -1) remember()
        return dragged != -1
    }

    override fun move(x: Float, y: Float) {
        val place = place(x, y) ?: return
        if (dragged != -1) {
            state = when (dragged) {
                OBSERVER -> state.copy(observer = place)
                AIM -> state.copy(bearing = bearingTo(place))
                else -> state.copy(line = state.line.toMutableList().also { it[2 * dragged] = place[0]; it[2 * dragged + 1] = place[1] })
            }
            changed()
        } else if (!state.isFinished && pressX.isNaN()) {
            hover = place
            changed()
        }
    }

    override fun up(x: Float, y: Float) {
        val isClick = hypot(x - pressX, y - pressY) < CLICK_PIXELS * pixelRatio
        pressX = Float.NaN
        if (dragged != -1) {
            // A click on a point changes nothing.
            if (undo.last() == state) undo.removeLast()
            dragged = -1
            return
        }
        if (!isClick) return
        click(place(x, y) ?: return, isOnLast = !state.isFinished && pointAt(x, y) == state.line.size / 2 - 1)
    }

    override fun cancelPointer() {
        dragged = -1
        pressX = Float.NaN
    }

    private fun click(place: List<Double>, isOnLast: Boolean) {
        if (isView) return change(state.copy(observer = place, isAntenna = mode == SightMode.ANTENNA))
        val isProfile = mode == SightMode.PROFILE
        when {
            state.isFinished -> change(state.copy(line = place, isProfile = isProfile, isFinished = false))
            isOnLast -> if (isProfile) finish()
            else -> change(state.copy(line = state.line + place, isFinished = !isProfile))
        }
        hover = null
    }

    /** Shows what can be seen from a place. */
    fun lookFrom(longitude: Double, latitude: Double) {
        mode = SightMode.VIEWSHED
        change(state.copy(observer = listOf(longitude, latitude), isAntenna = false))
    }

    /** Whether the [mode] is about everything around one place. */
    private val isView get() = mode == SightMode.VIEWSHED || mode == SightMode.ANTENNA

    /** Whether the place on the map belongs to the [mode]. */
    private val isOwnView get() = state.observer != null && isView && state.isAntenna == (mode == SightMode.ANTENNA)

    /** Tenths of a degree are finer than anyone can point. */
    private fun bearingTo(place: List<Double>): Double {
        val observer = state.observer ?: return state.bearing
        return ((Geodesic.between(observer[0], observer[1], place[0], place[1]).bearing * 10).roundToInt() / 10.0).mod(360.0)
    }

    /** The end of the beam's middle line, where the pointer can turn a fixed antenna. */
    private fun aim(): DoubleArray? {
        val observer = state.observer
        if (observer == null || !state.isAntenna || !isFixed) return null
        return DoubleArray(2).also { Geodesic.destination(observer[0], observer[1], state.bearing, antenna.radius, it) }
    }

    private fun place(x: Float, y: Float): List<Double>? =
        scene.view.toGeographic(x.toDouble(), y.toDouble()).takeUnless { it[0].isNaN() || it[1].isNaN() }?.asList()

    /** The point under the pointer that belongs to this mode, or -1. */
    private fun pointAt(x: Float, y: Float): Int {
        fun isAt(longitude: Double, latitude: Double): Boolean {
            val pixel = scene.view.toPixel(longitude, latitude)
            return hypot(pixel[0] - x, pixel[1] - y) <= touchRadius * pixelRatio
        }
        if (isView) return when {
            !isOwnView -> -1
            state.observer?.let { isAt(it[0], it[1]) } == true -> OBSERVER
            aim()?.let { isAt(it[0], it[1]) } == true -> AIM
            else -> -1
        }
        if (state.isProfile != (mode == SightMode.PROFILE)) return -1
        return (state.line.size / 2 - 1 downTo 0).firstOrNull { isAt(state.line[2 * it], state.line[2 * it + 1]) } ?: -1
    }

    override fun secondClick(x: Float, y: Float): Boolean = finish()

    /** Keeps the points of an unfinished profile. Returns false if there is nothing to finish. */
    private fun finish(): Boolean {
        if (state.isFinished) return false
        if (!state.isProfile || state.line.size < 4) return cancelUnfinished()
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

    override fun key(key: ToolKey): Boolean {
        when (key) {
            ToolKey.FINISH -> finish()
            ToolKey.CANCEL -> return cancelUnfinished()
            ToolKey.REMOVE -> clear()
            ToolKey.UNDO -> step(undo, redo)
            ToolKey.REDO -> step(redo, undo)
        }
        return true
    }

    /** Takes everything off the map. */
    fun clear() {
        cancelUnfinished()
        if (!isEmpty) change(State(bearing = state.bearing))
    }

    private fun change(next: State) {
        remember()
        state = next
        changed()
    }

    private fun remember() {
        undo += state
        redo.clear()
        if (undo.size > MAX_UNDO && undo[1].isFinished) undo.removeFirst()
    }

    private fun step(from: ArrayList<State>, to: ArrayList<State>) {
        if (dragged != -1 || from.isEmpty()) return
        to += state
        state = from.removeLast()
        hover = null
        changed()
    }

    private fun changed() {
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
        if (isStale) {
            isStale = false
            ask(source)
        }
        profiles.poll()?.let { result ->
            // It may have been cleared in the meantime.
            if (line().size >= 4 && usedTerrain != null) {
                profile = result.getOrNull()
                problem = result.exceptionOrNull()?.message.orEmpty()
                profileChanged()
            }
        }
        views.poll()?.let { result ->
            if (state.observer != null && usedTerrain != null) {
                view = result.getOrNull()
                problem = result.exceptionOrNull()?.message.orEmpty()
                showPicture()
            }
        }
        dropOldPicture()
        if (isDrawingStale) draw()
    }

    private fun line(): List<Double> = state.line + hover.orEmpty()

    private fun ask(source: DtedSource?) {
        problem = ""
        val line = line()
        if (source == null || line.size < 4) {
            profiles.forget()
            if (profile != null) {
                profile = null
                profileChanged()
            }
        } else {
            profiles.ask(source to line.toDoubleArray())
            // The heights above the ground can be changed without reading it again.
            if (profile != null) profileChanged()
        }
        val observer = state.observer
        if (source == null || observer == null) {
            views.forget()
            view = null
            showPicture()
        } else {
            val isAntenna = state.isAntenna
            val question = with(if (isAntenna) antenna else eye) {
                ViewQuestion(source, observer, height, radius, isAntenna || isRadar, targetHeight, isAntenna, if (isAntenna) beam else AntennaBeam())
            }
            if (view?.question != question || views.isBusy) views.ask(question)
        }
    }

    private suspend fun look(question: ViewQuestion): ViewAnswer = with(question) {
        val refraction = if (isRadar) Refraction.RADAR else Refraction.LIGHT
        // The answer before is good for every height of the target, and for every beam.
        val last = view
        val isKnown = last?.question?.copy(targetHeight = targetHeight, beam = beam) == question
        val before = if (isKnown) last?.viewshed else null
        val viewshed = (before ?: Viewshed.of(terrain, observer[0], observer[1], height, radius, refraction))?.within(beam)
        val all = PI * radius * radius * beam.width / 360
        val hidden = viewshed?.area(Sight.HIDDEN, targetHeight) ?: 0.0
        val seen = viewshed?.area(Sight.VISIBLE, targetHeight) ?: 0.0
        ViewAnswer(this, viewshed, seen, (all - seen - hidden).coerceAtLeast(0.0))
    }

    private fun profileChanged() {
        val profile = profile
        sight = if (profile != null && profile.isStraight && !state.isProfile) {
            profile.lineOfSight(eye.height, eye.targetHeight, refraction)
        } else {
            null
        }
        marked = -1
        revision++
        isDrawingStale = true
    }

    private fun showPicture() {
        val answer = view
        val next = answer?.viewshed?.let { RasterLayer(it.picture(answer.question.targetHeight)) }
        val last = picture
        // The new one gets the place and the settings of the last one, which goes once the new one is drawn.
        oldPicture?.let(scene::removeRaster)
        oldPicture = last
        oldFrames = 0
        picture = next
        if (next == null) {
            last?.let(scene::removeRaster)
            oldPicture = null
            return
        }
        next.name = if (state.isAntenna) "Antenna coverage" else "Viewshed"
        scene.addRaster(next)
        if (last == null) return
        last.name = ""
        scene.moveLayer(next, scene.layers.indexOf(last) + 1)
        LayerSettings(last).applyTo(next)
    }

    private fun dropOldPicture() {
        val old = oldPicture ?: return
        if (++oldFrames < 3 || picture?.loadingTiles != 0) return
        scene.removeRaster(old)
        oldPicture = null
    }

    // The drawing.

    private fun draw() {
        isDrawingStale = false
        layer.clear()
        val observer = state.observer
        if (observer != null) {
            val aim = aim()
            val far = if (state.isAntenna) antenna.radius else eye.radius
            val edge = if (aim == null) {
                EllipseForm(observer[0], observer[1], far)
            } else {
                SectorForm(observer[0], observer[1], 0.0, far, state.bearing - beamWidth / 2, beamWidth)
            }
            layer.add(Shape(edge, ShapeStyle(LINE_RGB, lineWidth = 1.5f, fillOpacity = 0f)))
            if (aim != null) {
                val middle = LineForm(doubleArrayOf(observer[0], observer[1], aim[0], aim[1]))
                layer.add(Shape(middle, ShapeStyle(LINE_RGB, lineWidth = 1.5f, dash = LineDash.DASHED), greatCircle = true))
                addDot(aim[0], aim[1], LINE_RGB)
            }
            addDot(observer[0], observer[1], LINE_RGB)
        }
        val line = line()
        if (line.size >= 4) drawLine(line)
        for (i in line.indices step 2) addDot(line[i], line[i + 1], LINE_RGB)
        val profile = profile ?: return
        if (marked in 0 until profile.size) addDot(profile.places[2 * marked], profile.places[2 * marked + 1], 0xFFFFFF)
    }

    private fun drawLine(line: List<Double>) {
        val profile = profile
        val sight = sight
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

    private fun addDot(longitude: Double, latitude: Double, rgb: Int) {
        layer.add(Shape(PointForm(longitude, latitude), ShapeStyle(rgb, lineWidth = 9f)))
    }

    // The texts.

    /** What came out, or what is missing for it, in short lines. */
    val result: String get() {
        if (problem.isNotEmpty()) return problem
        if (terrain.source == null) return terrain.problem.ifEmpty { "Waiting for the terrain" }
        return when (mode) {
            SightMode.LINE -> if (state.isProfile) "" else describeSight()
            SightMode.PROFILE -> if (state.isProfile) describeProfile() else ""
            SightMode.VIEWSHED, SightMode.ANTENNA -> if (isOwnView) describeView() else ""
        }
    }

    private fun describeSight(): String {
        val profile = profile ?: return ""
        val sight = sight ?: return "The height of the ground is not known at one of the ends"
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

    private fun describeProfile(): String {
        val profile = profile ?: return ""
        val range = profile.range ?: return "No heights are known here"
        return "Length ${length(profile.length)}\nUp ${metres(profile.climb)}, down ${metres(profile.descent)}\n" +
            "Lowest ${metres(range.start)}, highest ${metres(range.endInclusive)}"
    }

    private fun describeView(): String {
        val name = if (state.isAntenna) "antenna" else "observer"
        // The answer before can still be about the other kind.
        val view = view?.takeIf { it.question.isAntenna == state.isAntenna } ?: return "Working"
        val viewshed = view.viewshed ?: return "The height of the ground is not known at the $name"
        val all = PI * viewshed.radius * viewshed.radius * viewshed.beam.width / 360
        fun percent(area: Double) = "${(area / all * 100).roundToInt()} %"
        return "${percent(view.seen)} ${if (state.isAntenna) "covered" else "visible"}, ${MeasureUnits.METRIC.area(view.seen)}\nThe $name stands at ${metres(viewshed.groundHeight)}" +
            // The edge of the circle cuts through cells, which is not worth a line.
            if (view.unknown > all * 0.02) "\nNot known for ${percent(view.unknown)}, because heights are missing" else ""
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

    /** Everything the page shows about the tool, as JSON. */
    fun describe(): String =
        """{"mode":"${mode.name}","observer":$observerHeight,"target":$targetHeight,"radius":${radius / 1000},"radar":$isRadar,""" +
            """"fixed":$isFixed,"bearing":$bearing,"width":$beamWidth,"lowest":$lowestAngle,"highest":$highestAngle,""" +
            """"canUndo":$canUndo,"canRedo":$canRedo,"isEmpty":$isEmpty,"isDrawing":${!state.isFinished},""" +
            """"revision":$revision,"result":"${result.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")}"}"""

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

        private const val OBSERVER = -2
        private const val AIM = -3
        private const val CLICK_PIXELS = 5
        private const val MAX_UNDO = 100
        private const val MAX_LINE_POINTS = 500

        fun metres(value: Double): String = "${value.roundToInt()} m"
    }
}
