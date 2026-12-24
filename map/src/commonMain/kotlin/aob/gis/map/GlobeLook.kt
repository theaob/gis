package aob.gis.map

/**
 * Colours of the globe and the space around it. [MapRenderer] uses them. They are here for apps that draw
 * the map with a library such as Skia, so that both look the same.
 */
public object GlobeLook {
    /** Brightness of the empty globe and of space, as a share of the background colour of the map. */
    public const val SEA: Float = 1.35f
    public const val SPACE: Float = 0.4f

    /** Red, green and blue of the glow next to the globe, which fades over this share of the radius. */
    internal const val GLOW: String = "0.16, 0.36, 0.5"
    public const val GLOW_RGB: Int = 0x295C80
    public const val GLOW_WIDTH: Float = 0.05f

    /** The thin line at the edge of the globe. */
    internal const val EDGE: String = "0.5, 0.75, 0.88"
    public const val EDGE_RGB: Int = 0x80BFE0

    /** How dark the globe gets towards its edge, from 0 to 1. */
    public const val SHADE: Float = 0.45f
}
