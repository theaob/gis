package aob.gis.map

/**
 * Something on a map that lies above or below the rest: a [RasterLayer], a [LineLayer], a [ShapeLayer],
 * or the [ItemLayer] with the moving items. [MapScene.layers] has them all in their order.
 *
 * Every setting can change at any time, from the thread that draws. It takes effect with the next frame.
 */
public sealed class MapLayer {
    /** For people, in a list of layers. The map does not use it. */
    public var name: String = ""

    /** False hides the layer. */
    public var isVisible: Boolean = true

    /**
     * From 0, invisible, to 1. It counts for the layer as a whole, so what overlaps inside the layer does
     * not shine through. Between 0 and 1, all layers except raster layers cost one more step on the
     * graphics card, which needs memory for a second picture of the screen.
     */
    public var opacity: Float = 1f
        set(value) {
            field = value.coerceIn(0f, 1f)
        }

    /** Zoomed in further than this, the layer is not shown. The value itself still is. */
    public var minMetresPerPixel: Double = 0.0

    /** Zoomed out further than this, the layer is not shown. The value itself still is. */
    public var maxMetresPerPixel: Double = Double.POSITIVE_INFINITY

    /** Hides this layer whenever that one is not shown, for example the texts that belong to its lines. */
    public var shownWith: MapLayer? = null
        set(value) {
            require(generateSequence(value) { it.shownWith }.none { it === this }) { "The layers depend on each other" }
            field = value
        }

    /** True if the layer is visible and [metresPerPixel] is in its zoom range. */
    public fun isShownAt(metresPerPixel: Double): Boolean =
        isVisible && opacity > 0f && metresPerPixel in minMetresPerPixel..maxMetresPerPixel &&
            shownWith?.isShownAt(metresPerPixel) != false
}

/**
 * The moving items of a map, with their heading lines, groups and labels. Each map has one, as
 * [MapScene.itemLayer]. While it is not shown, [MapScene.itemAt] finds nothing.
 */
public class ItemLayer internal constructor() : MapLayer()
