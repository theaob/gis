package aob.gis.raster

import aob.gis.map.PixelImage
import aob.gis.map.RasterImage
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.Executors
import javax.imageio.ImageIO
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

private fun daemon(name: String) = { task: Runnable -> Thread(task, name).apply { isDaemon = true } }

private val fileThread = Executors.newSingleThreadExecutor(daemon("aob-gis-files"))

private val workThread = Executors.newSingleThreadExecutor(daemon("aob-gis-analysis"))

private val client: HttpClient by lazy {
    HttpClient.newBuilder()
        .executor(Executors.newFixedThreadPool(4, daemon("aob-gis-network")))
        .connectTimeout(Duration.ofSeconds(10))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build()
}

internal actual suspend fun enterFileThread(): Unit =
    suspendCoroutine { continuation -> fileThread.execute { continuation.resume(Unit) } }

internal actual suspend fun enterWorkThread(): Unit =
    suspendCoroutine { continuation -> workThread.execute { continuation.resume(Unit) } }

internal actual suspend fun pause() {}

internal actual suspend fun fetchImage(url: String, headers: Map<String, String>): RasterImage? =
    suspendCoroutine { continuation ->
        val request = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(30))
        headers.forEach(request::header)
        client.sendAsync(request.build(), HttpResponse.BodyHandlers.ofByteArray()).handle { response, error ->
            continuation.resumeWith(
                runCatching {
                    if (error != null) throw RasterException("The map server can't be reached: ${error.message}", error)
                    when (response.statusCode()) {
                        200 -> decode(response.body())
                        204, 404, 410 -> null
                        else -> throw RasterException("The map server answered with error ${response.statusCode()}")
                    }
                },
            )
        }
    }

internal actual suspend fun decodeImage(bytes: ByteArray): RasterImage = decode(bytes)

internal actual suspend fun decodePixels(bytes: ByteArray): PixelImage = decode(bytes)

private fun decode(bytes: ByteArray): PixelImage {
    val image = try {
        // The default would write each picture to a temporary file first.
        ImageIO.createImageInputStream(ByteArrayInputStream(bytes)).let { ImageIO.read(it) }
    } catch (error: Exception) {
        throw RasterException("A map picture is damaged", error)
    } ?: throw RasterException(notAPicture(bytes))
    val target = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_ARGB_PRE)
    val graphics = target.createGraphics()
    graphics.drawImage(image, 0, 0, null)
    graphics.dispose()
    val pixels = IntArray(image.width * image.height)
    target.raster.getDataElements(0, 0, image.width, image.height, pixels)
    // Java keeps blue in the lowest byte, and the graphics card wants red there.
    for (i in pixels.indices) {
        val pixel = pixels[i]
        pixels[i] = (pixel and 0xFF00FF00.toInt()) or (pixel and 0xFF shl 16) or (pixel ushr 16 and 0xFF)
    }
    return PixelImage(image.width, image.height, pixels)
}

/** Services report errors as text in place of the picture. */
private fun notAPicture(bytes: ByteArray): String {
    val start = bytes.decodeToString(0, minOf(bytes.size, 2000))
    return if (start.trimStart().startsWith("<") || start.trimStart().startsWith("{")) {
        "The map server sent a message instead of a picture: ${start.replace(Regex("<[^>]*>|\\s+"), " ").trim().take(300)}"
    } else {
        "A map picture has a format that is not supported on the desktop"
    }
}

internal actual val hasFileThread: Boolean get() = true
