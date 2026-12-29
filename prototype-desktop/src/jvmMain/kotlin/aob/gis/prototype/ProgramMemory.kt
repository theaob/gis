package aob.gis.prototype

import org.lwjgl.system.APIUtil
import org.lwjgl.system.JNI
import org.lwjgl.system.MemoryUtil
import java.io.File
import java.lang.management.ManagementFactory
import java.util.concurrent.TimeUnit
import javax.management.ObjectName

/** How much memory programs use, as the system counts it. */
internal object ProgramMemory {
    private val java = ManagementFactory.getMemoryMXBean()

    /** Bytes of all objects that this program still uses. It cleans up first, which can take a tenth of a second. */
    fun cleanedHeap(): Long {
        System.gc()
        return java.heapMemoryUsage.used
    }

    /** Bytes of this program outside of the Java heap, such as those of the graphics driver. */
    fun outsideHeap(): Long =
        ofPrograms(listOf(ProcessHandle.current().pid())) - java.heapMemoryUsage.committed

    /**
     * Bytes that Java itself uses outside of its heap. The rest belongs to the graphics driver and the system.
     * It needs `-XX:NativeMemoryTracking=summary`, which the packed program has. Without it, this is only a part.
     */
    fun ofJava(): Long {
        val summary = runCatching {
            ManagementFactory.getPlatformMBeanServer().invoke(
                ObjectName("com.sun.management:type=DiagnosticCommand"), "vmNativeMemory",
                arrayOf(arrayOf("summary", "scale=KB")), arrayOf(Array<String>::class.java.name),
            ) as String
        }.getOrDefault("")
        val total = Regex("Total:.*committed=(\\d+)KB").find(summary)
        return if (total == null) java.nonHeapMemoryUsage.committed
        else total.groupValues[1].toLong() * 1024 - java.heapMemoryUsage.committed
    }

    /**
     * Megabytes that all parts of the program which are not Java have taken from the heaps of Windows, and what
     * the heaps keep for later. A graphics driver can also have memory without a heap. Empty on other systems.
     */
    fun heaps(): List<Pair<String, Double>> {
        if (!isWindows) return emptyList()
        var used = 0L
        var kept = 0L
        if (getProcessHeaps != 0L && heapSummary != 0L) {
            val handles = MemoryUtil.memCallocPointer(MOST_HEAPS)
            // HEAP_SUMMARY: its own size, then the bytes used, committed, reserved and the most allowed.
            val summary = MemoryUtil.memCalloc(SUMMARY_BYTES)
            val count = JNI.invokePI(MOST_HEAPS, MemoryUtil.memAddress(handles), getProcessHeaps)
            for (i in 0 until minOf(count, MOST_HEAPS)) {
                summary.putInt(0, SUMMARY_BYTES)
                if (JNI.invokePPI(handles[i], 0, MemoryUtil.memAddress(summary), heapSummary) == 0) continue
                used += summary.getLong(8)
                kept += summary.getLong(16) - summary.getLong(8)
            }
            MemoryUtil.memFree(handles)
            MemoryUtil.memFree(summary)
        }
        return listOf("Heaps, MB" to used / 1e6, "Kept, MB" to kept / 1e6)
    }

    /**
     * Megabytes that the program has taken from Windows for itself, by kind of block: those that graphics drivers
     * use to send data to the card, which are written past the processor's caches, other ones below 1 MB, and
     * larger ones without the Java heap. The heaps of [heaps] and Java's own memory are in them. Empty on other systems.
     */
    fun blocks(): List<Pair<String, Double>> {
        if (!isWindows) return emptyList()
        var toCard = 0L
        val sizes = HashMap<Long, Long>()
        if (virtualQuery != 0L) {
            // MEMORY_BASIC_INFORMATION: start, start of the whole block, its protection, size, state, protection, type.
            val region = MemoryUtil.memCalloc(REGION_BYTES)
            val place = MemoryUtil.memAddress(region)
            var address = 0L
            while (JNI.invokePPPP(address, place, REGION_BYTES.toLong(), virtualQuery) != 0L) {
                val size = region.getLong(24)
                if (region.getInt(32) == COMMITTED && region.getInt(40) == PRIVATE) {
                    if (region.getInt(36) and WRITE_COMBINED != 0) toCard += size else sizes.merge(region.getLong(8), size, Long::plus)
                }
                address = region.getLong(0) + size
            }
            MemoryUtil.memFree(region)
        }
        val (small, large) = sizes.values.partition { it < 1 shl 20 }
        return listOf(
            "To card, MB" to toCard / 1e6, "Small, MB" to small.sum() / 1e6,
            "Large, MB" to (large.sum() - java.heapMemoryUsage.committed) / 1e6,
        )
    }

    /** Every reading once, to see whether a system answers them. */
    fun describe(): String =
        (listOf("Program, MB" to outsideHeap() / 1e6, "Java, MB" to ofJava() / 1e6) + heaps() + blocks()).joinToString("\n") { (name, value) -> "$name: $value" }

    private val kernel by lazy { APIUtil.apiCreateLibrary("kernel32") }
    private val getProcessHeaps by lazy { kernel.getFunctionAddress("GetProcessHeaps") }
    private val heapSummary by lazy { kernel.getFunctionAddress("HeapSummary") }
    private val virtualQuery by lazy { kernel.getFunctionAddress("VirtualQuery") }
    private const val REGION_BYTES = 48
    private const val COMMITTED = 0x1000
    private const val PRIVATE = 0x20000
    private const val WRITE_COMBINED = 0x400
    private const val MOST_HEAPS = 1000
    private const val SUMMARY_BYTES = 40

    /** Bytes of a program and all programs that it has started. */
    fun ofFamily(program: ProcessHandle): Long =
        ofPrograms(listOf(program.pid()) + program.descendants().map { it.pid() }.toList())

    /** Memory that belongs to these programs alone. 0 if the system doesn't tell. */
    private fun ofPrograms(ids: List<Long>): Long = when {
        isWindows -> output(
            "powershell.exe", "-NoProfile", "-Command",
            "(Get-Process -Id ${ids.joinToString(",")} -ErrorAction SilentlyContinue | Measure-Object PrivateMemorySize64 -Sum).Sum",
        ).trim().toLongOrNull() ?: 0
        isMac -> output("ps", "-o", "rss=", "-p", ids.joinToString(",")).lines().sumOf { it.trim().toLongOrNull() ?: 0 } * 1024
        else -> ids.sumOf(::ofLinuxProgram)
    }

    private fun ofLinuxProgram(id: Long): Long {
        // A program can end while we look.
        val lines = runCatching { File("/proc/$id/status").readLines() }.getOrDefault(emptyList())
        return lines.filter { it.startsWith("RssAnon:") || it.startsWith("RssShmem:") }
            .sumOf { line -> line.filter(Char::isDigit).toLong() * 1024 }
    }

    private fun output(vararg command: String): String {
        val process = ProcessBuilder(*command).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        process.outputStream.close()
        val text = process.inputStream.bufferedReader().readText()
        process.waitFor(10, TimeUnit.SECONDS)
        return text
    }
}

/** Keeps Windows from switching off the screen or going to sleep. Every call lasts until the usual time without input is over. */
internal object StayAwake {
    private val setState: Long by lazy {
        if (isWindows) APIUtil.apiCreateLibrary("kernel32").getFunctionAddress("SetThreadExecutionState") else 0L
    }

    fun forNow() {
        if (setState == 0L) return
        val before = JNI.invokeI(SYSTEM_REQUIRED or DISPLAY_REQUIRED, setState)
        if (before == 0) System.err.println("The computer could not be kept awake")
    }

    private const val SYSTEM_REQUIRED = 1
    private const val DISPLAY_REQUIRED = 2
}
