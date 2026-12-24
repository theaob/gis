package aob.gis.raster

import aob.gis.map.PixelImage
import aob.gis.map.RasterImage

/** A map picture could not be loaded, or a map file could not be read. */
public class RasterException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Loads and decodes a picture from the web. Returns null if the server has none at this address. */
internal expect suspend fun fetchImage(url: String, headers: Map<String, String>): RasterImage?

/** Decodes a PNG or JPEG file, or another format that the platform knows. */
internal expect suspend fun decodeImage(bytes: ByteArray): RasterImage

/** Like [decodeImage], for a caller that needs the pixels. */
internal expect suspend fun decodePixels(bytes: ByteArray): PixelImage

/**
 * Moves the coroutine to the one thread that reads map files, so that readers need no locks. Does
 * nothing in a browser, which has only one thread.
 */
internal expect suspend fun enterFileThread()

/** Moves the coroutine to a thread for long calculations. Does nothing in a browser. */
internal expect suspend fun enterWorkThread()

/** Lets a browser draw and handle clicks, because it has only one thread. Does nothing on the desktop. */
internal expect suspend fun pause()

/** False if map files are read on the thread that draws. */
internal expect val hasFileThread: Boolean
