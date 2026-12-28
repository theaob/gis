package aob.gis.math

import kotlin.math.floor

/*
 * Sine and cosine for positions that arrive a million times per second. They are as exact as those
 * of the standard library, but only up to a few thousand turns. The browser version of the standard
 * library has to be ready for any number, which takes it several times as long.
 *
 * The polynomials and constants are those of FreeBSD's msun library (k_sin.c, k_cos.c, e_rem_pio2.c).
 * Copyright (C) 1993 by Sun Microsystems, Inc. All rights reserved. Developed at SunPro, a Sun
 * Microsystems, Inc. business. Permission to use, copy, modify, and distribute this software is
 * freely granted, provided that this notice is preserved.
 */

private const val QUARTERS_PER_RADIAN = 6.36619772367581382433e-01

/** A quarter turn, in a part of 33 bits, whose products are exact, and the rest. */
private const val QUARTER = 1.57079632673412561417e+00
private const val QUARTER_REST = 6.07710050650619224932e-11

/** The sine, for angles up to a few thousand turns. In the browser it is several times as fast as `kotlin.math.sin`. */
public fun fastSin(radians: Double): Double = sinOfQuarters(radians, 0)

/** The cosine, like [fastSin]. */
public fun fastCos(radians: Double): Double = sinOfQuarters(radians, 1)

/** The tangent, like [fastSin]. */
public fun fastTan(radians: Double): Double = fastSin(radians) / fastCos(radians)

/** The sine of an angle and a number of quarter turns. */
private fun sinOfQuarters(radians: Double, more: Int): Double {
    val quarters = floor(radians * QUARTERS_PER_RADIAN + 0.5)
    val rest = (radians - quarters * QUARTER) - quarters * QUARTER_REST
    val quarter = quarters.toInt() + more
    val value = if (quarter and 1 == 0) sinNearZero(rest) else cosNearZero(rest)
    return if (quarter and 2 == 0) value else -value
}

private fun sinNearZero(x: Double): Double {
    val z = x * x
    return x + x * z * (-1.66666666666666324348e-01 + z * (8.33333333332248946124e-03 +
        z * (-1.98412698298579493134e-04 + z * (2.75573137070700676789e-06 +
        z * (-2.50507602534068634195e-08 + z * 1.58969099521155010221e-10)))))
}

private fun cosNearZero(x: Double): Double {
    val z = x * x
    val end = z * z * (4.16666666666666019037e-02 + z * (-1.38888888888741095749e-03 +
        z * (2.48015872894767294178e-05 + z * (-2.75573143513906633035e-07 +
        z * (2.08757232129817482790e-09 + z * -1.13596475577881948265e-11)))))
    val half = 0.5 * z
    val start = 1.0 - half
    return start + ((1.0 - start - half) + end)
}
