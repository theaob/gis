package aob.gis.wfs

/** A feature service can't be reached, reported an error, or sent something that can't be used. */
public class WfsException(message: String, cause: Throwable? = null) : Exception(message, cause)

internal class Answer(val status: Int, val body: ByteArray)

/** Loads an address. Throws a [WfsException] if no server answers. */
internal expect suspend fun fetch(url: String, headers: Map<String, String>): Answer
