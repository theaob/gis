package aob.gis.prototype

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.Executors

/**
 * The long test of the web version. This program brings the page along, shows it in a browser window of its own,
 * and measures the memory of that browser, which a page can't do.
 *
 * @param save gets each report of the page, on another thread.
 * @param fail gets the reason why the page can't go on.
 */
internal class BrowserMap(
    private val minutes: Double,
    private val items: Int,
    private val save: (String) -> Unit,
    private val fail: (String) -> Unit,
) {
    private var browser: Process? = null

    /** A browser with an own profile doesn't join the windows that are open already. */
    private val profile: File = Files.createTempDirectory("aob-gis-browser").toFile()

    /** Other pages and programs on this computer can't guess it. */
    private val secret = UUID.randomUUID().toString()

    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        executor = Executors.newFixedThreadPool(4) { task -> Thread(task, "Web page").apply { isDaemon = true } }
        createContext("/$secret/") { exchange -> exchange.use(::answer) }
    }

    /** Opens the page. Throws an exception with a message for people if there is no browser. */
    fun open(args: Array<String>) {
        checkNotNull(BrowserMap::class.java.getResource("/web/index.html")) { "This program was made without the web version." }
        val program = findBrowser(args)
        server.start()
        val address = "http://127.0.0.1:${server.address.port}/$secret/index.html?longtest=$minutes&items=$items"
        val command = listOf(
            program, "--app=$address", "--user-data-dir=$profile", "--no-first-run", "--no-default-browser-check",
            "--window-size=$WINDOW_WIDTH,$WINDOW_HEIGHT",
            // The page cleans up before each reading, and gets exact numbers.
            "--js-flags=--expose-gc", "--enable-precise-memory-info",
            // Goes on drawing while another window covers this one.
            "--disable-backgrounding-occluded-windows", "--disable-renderer-backgrounding",
            "--disable-features=CalculateNativeWinOcclusion",
            // The browser itself has nothing else to do, such as looking for updates.
            "--disable-background-networking", "--disable-component-update", "--disable-sync", "--disable-extensions",
        ) + args.filter { it.startsWith(OPTION) }.map { it.removePrefix(OPTION) }
        val log = ProcessBuilder.Redirect.DISCARD
        browser = ProcessBuilder(command).redirectOutput(log).redirectError(log).start()
        Runtime.getRuntime().addShutdownHook(Thread(::close))
    }

    val isOpen: Boolean get() = browser?.isAlive == true

    private fun close() {
        browser?.run {
            descendants().forEach { it.destroy() }
            destroy()
            waitFor()
        }
        profile.deleteRecursively()
    }

    private fun answer(exchange: HttpExchange) {
        val path = exchange.requestURI.path.removePrefix("/$secret/")
        when {
            path == "memory" -> exchange.send("${browser?.let { ProgramMemory.ofFamily(it.toHandle()) } ?: 0}".encodeToByteArray(), "text/plain")
            exchange.requestMethod == "POST" -> {
                val text = exchange.requestBody.readBytes().decodeToString()
                if (path == "problem") fail(text) else save(text)
                exchange.send(ByteArray(0), "text/plain")
            }
            else -> {
                // The desktop version has the same terrain, so the program holds it only once.
                val name = if (path.startsWith("$WORLD_TERRAIN/")) "/$path" else "/web/$path"
                val file = if (".." in path) null else BrowserMap::class.java.getResourceAsStream(name)
                if (file == null) return exchange.sendResponseHeaders(404, -1)
                exchange.send(file.use { it.readBytes() }, TYPES[path.substringAfterLast('.')] ?: "application/octet-stream")
            }
        }
    }

    private fun HttpExchange.send(body: ByteArray, type: String) {
        responseHeaders.add("Content-Type", type)
        if (body.isEmpty()) return sendResponseHeaders(204, -1)
        sendResponseHeaders(200, body.size.toLong())
        responseBody.write(body)
    }

    private companion object {
        /** Passes an option on to the browser. */
        const val OPTION = "--browser-option="
        const val BROWSER = "--browser="

        val TYPES = mapOf(
            "html" to "text/html", "mjs" to "text/javascript", "css" to "text/css", "wasm" to "application/wasm",
            "svg" to "image/svg+xml", "geojson" to "application/json", "jpeg" to "image/jpeg",
        )

        fun findBrowser(args: Array<String>): String {
            args.firstOrNull { it.startsWith(BROWSER) }?.let { return it.removePrefix(BROWSER) }
            val places = when {
                isWindows -> listOf("ProgramFiles(x86)", "ProgramFiles", "LocalAppData").mapNotNull(System::getenv).flatMap {
                    listOf("$it\\Microsoft\\Edge\\Application\\msedge.exe", "$it\\Google\\Chrome\\Application\\chrome.exe")
                }.sortedByDescending { "msedge" in it }
                isMac -> listOf(
                    "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
                    "/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge",
                )
                else -> System.getenv("PATH").orEmpty().split(':').flatMap { folder ->
                    listOf("google-chrome", "chromium", "chromium-browser", "microsoft-edge").map { "$folder/$it" }
                }
            }
            return places.firstOrNull { File(it).canExecute() } ?: error("Neither Microsoft Edge nor Google Chrome was found.")
        }
    }
}
