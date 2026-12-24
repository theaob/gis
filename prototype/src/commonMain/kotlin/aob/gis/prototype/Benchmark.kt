package aob.gis.prototype

import aob.gis.projection.WebMercator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sin

/**
 * Drives the map through the same steps on every platform and reports the frame times.
 *
 * Call [frameStarted] at the start of each frame with the time since the frame before, and
 * [frameFinished] when the drawing calls are done.
 */
class Benchmark(private val demo: Demo, private val surface: String) {
    private enum class Phase(val millis: Double) {
        WARM_UP(3000.0),
        WHOLE_WORLD(8000.0),
        PANNING(8000.0),
        PROJECTIONS(12000.0),
        DONE(0.0),
    }

    private var phase = Phase.WARM_UP
    private var phaseStart = Double.NaN
    private var lastChange = 0.0
    private var changeStarted = Double.NaN
    private var frames = 0
    private val changes = Samples()
    private val lines = ArrayList<String>()

    /** The report, or null while the benchmark still runs. */
    var report: String? = null
        private set

    init {
        // Every item is drawn, so that results can be compared.
        demo.scene.clustering = null
        if (demo.scene.view.isGlobe) demo.scene.changeProjection(WebMercator)
        if (demo.projection != 0) demo.changeProjection(0)
        demo.scene.view.showAll()
    }

    fun frameStarted(nowMillis: Double, intervalMillis: Double) {
        if (phaseStart.isNaN()) startPhase(Phase.WARM_UP, nowMillis)
        // The first interval of a phase still belongs to the phase before.
        if (frames > 0) demo.stats.intervals.add(intervalMillis)
        if (!changeStarted.isNaN()) {
            // The next frame starts only once the changed one has been handed over for display.
            changes.add(nowMillis - changeStarted)
            changeStarted = Double.NaN
        }
        if (nowMillis - phaseStart >= phase.millis) finishPhase(nowMillis)
        when (phase) {
            Phase.PANNING -> pan((nowMillis - phaseStart) / phase.millis)
            Phase.PROJECTIONS -> if (nowMillis - lastChange >= CHANGE_EVERY_MILLIS) {
                lastChange = nowMillis
                changeStarted = nowMillis
                demo.changeProjection((demo.projection + 1) % Demo.PROJECTIONS.size)
            }
            else -> Unit
        }
        frames++
    }

    fun frameFinished(workMillis: Double) {
        if (phase != Phase.DONE) demo.stats.work.add(workMillis)
    }

    private fun startPhase(next: Phase, nowMillis: Double) {
        phase = next
        phaseStart = nowMillis
        frames = 0
        demo.stats.clear()
    }

    private fun finishPhase(nowMillis: Double) {
        when (phase) {
            Phase.WARM_UP -> Unit
            Phase.WHOLE_WORLD -> report("Whole world")
            Phase.PANNING -> report("Panning and zooming")
            Phase.PROJECTIONS -> {
                lines += "Projection change: ${changes.size} changes, median ${ms(changes.percentile(0.5))}, " +
                    "slowest ${ms(changes.max)}"
                val view = demo.scene.view
                report = (
                    listOf(
                        "$surface, ${demo.scene.items.capacity} moving items" +
                            "${if (demo.showsSymbols) " as symbols" else ""}${if (demo.showsHeadings) " with heading lines" else ""}, " +
                            "${demo.feed.updatesPerSecond} updates per second each, labels ${labelText()}, ${demo.staticPoints} static points, " +
                            "${view.width} x ${view.height} pixels, background ${demo.background.name}",
                    ) + lines
                    ).joinToString("\n")
                demo.changeProjection(0)
                demo.scene.view.showAll()
            }
            Phase.DONE -> return
        }
        startPhase(Phase.entries[phase.ordinal + 1], nowMillis)
    }

    private fun labelText() = when {
        demo.labels == null || demo.labelMode == LabelMode.NONE -> "off"
        demo.labelMode == LabelMode.ALL -> "of all items"
        else -> "where they fit"
    }

    private fun report(name: String) {
        val stats = demo.stats
        lines += "$name: ${stats.intervals.size} frames, 95% started within ${ms(stats.intervals.percentile(0.95))}, " +
            "median ${ms(stats.intervals.percentile(0.5))}, slowest ${ms(stats.intervals.max)}. " +
            "Processor time: median ${ms(stats.work.percentile(0.5))}, 95% within ${ms(stats.work.percentile(0.95))}"
    }

    /** Circles over Europe while zooming in and out, always in Web Mercator. */
    private fun pan(progress: Double) {
        check(demo.scene.view.projection === WebMercator)
        val angle = progress * 4 * PI
        demo.scene.view.lookAt(
            longitude = 20 + 25 * cos(angle),
            latitude = 40 + 15 * sin(angle),
            metresPerPixel = 6000 + 5000 * cos(angle * 1.5),
        )
    }

    private fun ms(value: Double) = "${round(value * 10) / 10} ms"

    private companion object {
        const val CHANGE_EVERY_MILLIS = 500.0
    }
}
