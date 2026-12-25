@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package aob.gis.text

internal actual fun readNumber(text: String): Double? = parse(text).takeUnless { it.isNaN() }

private fun parse(text: String): Double = js("Number(text)")
