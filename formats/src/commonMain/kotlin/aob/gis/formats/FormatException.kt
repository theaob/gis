package aob.gis.formats

/** Input that is not valid in its format, or uses something this library cannot represent. */
public class FormatException(message: String) : IllegalArgumentException(message)

internal fun formatError(message: String): Nothing = throw FormatException(message)
