package aob.gis.prototype

import org.lwjgl.system.APIUtil
import org.lwjgl.system.JNI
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
