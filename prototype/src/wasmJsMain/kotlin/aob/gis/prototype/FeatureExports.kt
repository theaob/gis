@file:OptIn(kotlin.js.ExperimentalJsExport::class)

package aob.gis.prototype

/* The functions that features.mjs calls. Lines are separated by \n and their parts by \t. */

private val services get() = demo.services

internal fun inOneLine(text: String) = text.split(' ', '\n', '\r', '\t').filter { it.isNotEmpty() }.joinToString(" ")

@JsExport
fun connectService(address: String): Unit = services.connect(address)

/** Goes up when one of the functions below has something new. */
@JsExport
fun featuresVersion(): Int = services.version

/** `connecting`, `connected` with the name of the server, `problem` with its text, or an empty text. */
@JsExport
fun serviceState(): String {
    val service = services.service
    return when {
        services.isConnecting -> "connecting"
        services.problem.isNotEmpty() -> "problem\t${inOneLine(services.problem)}"
        service != null -> "connected\t${inOneLine(service.title)}\t${service.version}"
        else -> ""
    }
}

/** One line per type of the server: title, name, description, 1 if it can be read, and 1 if it is on the map. */
@JsExport
fun serviceTypes(): String = services.service?.types.orEmpty().joinToString("\n") {
    listOf(
        inOneLine(it.title), inOneLine(it.name), inOneLine(it.description), if (it.isReadable) 1 else 0, if (services.layer(it) != null) 1 else 0,
    ).joinToString("\t")
}

/** @param index the line in [serviceTypes]. */
@JsExport
fun addFeatures(index: Int) {
    services.service?.types?.getOrNull(index)?.let(services::add)
}

@JsExport
fun removeFeatures(index: Int) {
    services.service?.types?.getOrNull(index)?.let(services::layer)?.let(services::remove)
}

/** Finds the feature at a pixel for [pickedFeature]. */
@JsExport
fun pickFeature(x: Double, y: Double): Boolean = services.pickAt(x.toFloat(), y.toFloat())

@JsExport
fun clearFeature(): Unit = services.clearPicked()

/** The title and the name of the layer, then one line per property with name and value. Empty if nothing is picked. */
@JsExport
fun pickedFeature(): String = services.picked?.let { picked ->
    (listOf(picked.title to picked.layer.shapes.name) + picked.properties)
        .joinToString("\n") { (name, value) -> "${inOneLine(name)}\t${inOneLine(value)}" }
}.orEmpty()
