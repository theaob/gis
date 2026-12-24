package aob.gis.wfs

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.Executors
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine

private val client: HttpClient by lazy {
    val executor = Executors.newFixedThreadPool(2) { task -> Thread(task, "aob-gis-wfs").apply { isDaemon = true } }
    HttpClient.newBuilder()
        .executor(executor)
        .connectTimeout(Duration.ofSeconds(10))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build()
}

internal actual suspend fun fetch(url: String, headers: Map<String, String>): Answer = suspendCoroutine { continuation ->
    val request = try {
        HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(60)).also { headers.forEach(it::header) }.build()
    } catch (error: Exception) {
        continuation.resumeWithException(WfsException("This is not a valid address: $url", error))
        return@suspendCoroutine
    }
    client.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray()).handle { response, error ->
        continuation.resumeWith(
            runCatching {
                if (error != null) {
                    val cause = error.cause ?: error
                    throw WfsException("The server can't be reached: ${cause.message ?: cause::class.simpleName}", cause)
                }
                Answer(response.statusCode(), response.body())
            },
        )
    }
}
