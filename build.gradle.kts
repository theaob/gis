import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.objectweb.asm.AnnotationVisitor
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Label
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes

buildscript {
    repositories { mavenCentral() }
    dependencies { classpath("org.ow2.asm:asm:9.8") }
}

plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
}

allprojects {
    group = "io.github.theaob.gis"
    version = "0.1.0-SNAPSHOT"
}

/**
 * Takes the names of local variables out of the JARs of the library, which makes them an eighth smaller. Only a debugger needs
 * them. Line numbers stay, so error reports are as before. Programs in this project run with the classes themselves.
 */
class StripLocalNames : Action<Task> {
    override fun execute(task: Task) {
        val jar = task.outputs.files.singleFile
        val smaller = File(task.temporaryDir, jar.name)
        ZipFile(jar).use { from ->
            ZipOutputStream(smaller.outputStream()).use { to ->
                for (entry in from.entries()) {
                    val bytes = from.getInputStream(entry).use { it.readBytes() }
                    // The same time in every build keeps the file the same.
                    to.putNextEntry(ZipEntry(entry.name).also { it.timeLocal = entry.timeLocal })
                    to.write(if (entry.name.endsWith(".class")) strip(bytes) else bytes)
                    to.closeEntry()
                }
            }
        }
        smaller.copyTo(jar, overwrite = true)
    }

    private fun strip(bytes: ByteArray): ByteArray {
        val writer = ClassWriter(0)
        ClassReader(bytes).accept(object : ClassVisitor(Opcodes.ASM9, writer) {
            // Where inlined code comes from, which is also only for debuggers.
            override fun visitSource(source: String?, debug: String?) = super.visitSource(source, null)
            override fun visitAnnotation(type: String, isVisible: Boolean): AnnotationVisitor? =
                if (type == "Lkotlin/jvm/internal/SourceDebugExtension;") null else super.visitAnnotation(type, isVisible)

            override fun visitMethod(access: Int, name: String, type: String, signature: String?, exceptions: Array<String>?): MethodVisitor =
                object : MethodVisitor(Opcodes.ASM9, super.visitMethod(access, name, type, signature, exceptions)) {
                    override fun visitLocalVariable(name: String, type: String, signature: String?, start: Label, end: Label, index: Int) = Unit
                }
        }, 0)
        return writer.toByteArray()
    }
}

subprojects {
    if (name.startsWith("prototype") || name == "benchmarks") return@subprojects
    tasks.withType<Jar>().configureEach { if (name == "jvmJar") doLast(StripLocalNames()) }
}

/** The size limits of the product plan. The build fails when the library grows past one of them. */
val checkSizes by tasks.registering {
    group = "verification"
    description = "Checks the size of the library on the desktop and of the whole demo in the browser."
    // The map has no limit of its own on the desktop. The symbol library and the map data don't count.
    val modules = listOf("core", "charts", "epsg", "index", "formats", "drawing", "raster", "symbols", "table", "wfs")
    val jars = modules.map { project(":$it").layout.buildDirectory.dir("libs") }
    val web = project(":prototype").layout.buildDirectory.dir("dist/wasmJs/productionExecutable")
    dependsOn(modules.map { ":$it:jvmJar" }, ":prototype:wasmJsBrowserDistribution")
    val version = version.toString()
    doLast {
        fun check(name: String, bytes: Long, limit: Long) {
            println("$name: ${bytes / 1000} KB of at most ${limit / 1000} KB")
            if (bytes > limit) throw GradleException("$name is ${bytes / 1000} KB, more than the limit of ${limit / 1000} KB")
        }
        val desktop = modules.zip(jars).sumOf { (module, folder) ->
            folder.get().file("$module-jvm-$version.jar").asFile.also { require(it.isFile) { "$it is missing" } }.length()
        }
        check("Desktop, every module except the map", desktop, 1_000_000)
        val files = web.get().asFile.listFiles().orEmpty().filter { it.extension in setOf("wasm", "mjs", "html", "css", "svg") }
        require(files.any { it.extension == "wasm" }) { "The web build is missing" }
        val compressed = files.sumOf { file ->
            val bytes = java.io.ByteArrayOutputStream()
            java.util.zip.GZIPOutputStream(bytes).use { it.write(file.readBytes()) }
            bytes.size().toLong()
        }
        check("Web, the whole demo compressed", compressed, 500_000)
    }
}
