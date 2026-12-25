package aob.gis.charts

import aob.gis.map.IconImage
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Draws small pictures from areas and lines, with smooth edges. The place that the picture stands for is 0, 0, with y
 * down, and a length of 1 is a pixel times [scale].
 */
internal class ChartPainter(private val scale: Float) {
    private class Part(val points: FloatArray, val fill: Int?, val line: Int?, val width: Float)

    private val parts = ArrayList<Part>()

    /** @param line the colour of the outline, or null for none. */
    fun area(points: FloatArray, fill: Int?, line: Int? = null, width: Float = 1f) {
        parts += Part(points + points.copyOf(2), fill, line, width)
    }

    fun line(points: FloatArray, color: Int, width: Float = 1f) {
        parts += Part(points, null, color, width)
    }

    fun draw(): IconImage {
        var reachX = 1f
        var reachY = 1f
        for (part in parts) for (i in part.points.indices step 2) {
            reachX = maxOf(reachX, kotlin.math.abs(part.points[i]) + part.width)
            reachY = maxOf(reachY, kotlin.math.abs(part.points[i + 1]) + part.width)
        }
        val halfWidth = ceil(reachX * scale).toInt() + 1
        val halfHeight = ceil(reachY * scale).toInt() + 1
        val width = 2 * halfWidth
        val height = 2 * halfHeight
        // Red, green, blue and opacity, each multiplied by the opacity.
        val colors = FloatArray(4 * width * height)
        for (part in parts) for (y in 0 until height) for (x in 0 until width) {
            val placeX = (x + 0.5f - halfWidth) / scale
            val placeY = (y + 0.5f - halfHeight) / scale
            val at = 4 * (y * width + x)
            part.fill?.let { mix(colors, at, it, inside(part.points, placeX, placeY)) }
            part.line?.let {
                mix(colors, at, it, ((part.width / 2 - distance(part.points, placeX, placeY)) * scale + 0.5f).coerceIn(0f, 1f))
            }
        }
        val pixels = IntArray(width * height) { i ->
            val opacity = colors[4 * i + 3]
            if (opacity <= 0f) 0 else {
                fun channel(part: Int) = (colors[4 * i + part] / opacity * 255 + 0.5f).toInt().coerceIn(0, 255)
                ((opacity * 255 + 0.5f).toInt().coerceIn(0, 255) shl 24) or (channel(0) shl 16) or (channel(1) shl 8) or channel(2)
            }
        }
        return IconImage(width, height, pixels)
    }

    private fun mix(colors: FloatArray, at: Int, rgb: Int, opacity: Float) {
        if (opacity <= 0f) return
        for (channel in 0..2) {
            colors[at + channel] = colors[at + channel] * (1 - opacity) + (rgb shr (16 - 8 * channel) and 0xFF) / 255f * opacity
        }
        colors[at + 3] = colors[at + 3] * (1 - opacity) + opacity
    }

    /** How much of a pixel is inside, from 0 to 1. */
    private fun inside(points: FloatArray, x: Float, y: Float): Float {
        var count = 0
        for (sample in 0 until SAMPLES * SAMPLES) {
            val sampleX = x + ((sample % SAMPLES + 0.5f) / SAMPLES - 0.5f) / scale
            val sampleY = y + ((sample / SAMPLES + 0.5f) / SAMPLES - 0.5f) / scale
            var isInside = false
            for (i in 0 until points.size - 2 step 2) {
                val fromY = points[i + 1]
                val toY = points[i + 3]
                if ((fromY > sampleY) != (toY > sampleY) &&
                    sampleX < points[i] + (points[i + 2] - points[i]) * (sampleY - fromY) / (toY - fromY)
                ) isInside = !isInside
            }
            if (isInside) count++
        }
        return count / (SAMPLES * SAMPLES).toFloat()
    }

    private fun distance(points: FloatArray, x: Float, y: Float): Float {
        var least = Float.MAX_VALUE
        for (i in 0 until points.size - 2 step 2) {
            val stepX = points[i + 2] - points[i]
            val stepY = points[i + 3] - points[i + 1]
            val square = stepX * stepX + stepY * stepY
            val part = if (square == 0f) 0f else (((x - points[i]) * stepX + (y - points[i + 1]) * stepY) / square).coerceIn(0f, 1f)
            least = minOf(least, hypot(points[i] + part * stepX - x, points[i + 1] + part * stepY - y))
        }
        return least
    }

    companion object {
        private const val SAMPLES = 4

        fun ellipse(x: Float, y: Float, radiusX: Float, radiusY: Float = radiusX): FloatArray = FloatArray(2 * 24) {
            val angle = (it / 2) * 6.2831855f / 24
            if (it % 2 == 0) x + radiusX * cos(angle) else y + radiusY * sin(angle)
        }

        /** The part of an area between two heights. */
        fun band(points: FloatArray, top: Float, bottom: Float): FloatArray = cut(cut(points, top, true), bottom, false)

        private fun cut(points: FloatArray, y: Float, keepsBelow: Boolean): FloatArray {
            val result = ArrayList<Float>()
            fun isKept(i: Int) = if (keepsBelow) points[i + 1] >= y else points[i + 1] <= y
            for (i in points.indices step 2) {
                val before = if (i == 0) points.size - 2 else i - 2
                if (isKept(i) != isKept(before)) {
                    result += points[before] + (points[i] - points[before]) * (y - points[before + 1]) / (points[i + 1] - points[before + 1])
                    result += y
                }
                if (isKept(i)) {
                    result += points[i]
                    result += points[i + 1]
                }
            }
            return result.toFloatArray()
        }
    }
}
