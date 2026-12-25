import java.io.File
import java.util.zip.CRC32
import java.util.zip.Deflater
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
import org.objectweb.asm.tree.ClassNode
import kotlin.metadata.Visibility
import kotlin.metadata.jvm.KotlinClassMetadata
import kotlin.metadata.jvm.Metadata
import kotlin.metadata.visibility

buildscript {
    repositories { mavenCentral() }
    dependencies {
        classpath("org.ow2.asm:asm:9.8")
        classpath("org.ow2.asm:asm-tree:9.8")
        classpath("org.jetbrains.kotlin:kotlin-metadata-jvm:2.5.0")
    }
}

plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
}

allprojects {
    group = "io.github.theaob.gis"
    version = "0.1.0-SNAPSHOT"
}

/**
 * Takes out of the JARs of the library what only a debugger or a compiler reads: the names of local variables, and what Kotlin
 * notes about classes that nobody outside can use. That makes them a sixth smaller. Line numbers stay, so error reports are as
 * before. Programs in this project run with the classes themselves.
 */
class SmallerJar : Action<Task> {
    override fun execute(task: Task) {
        val jar = task.outputs.files.singleFile
        val smaller = File(task.temporaryDir, jar.name)
        ZipFile(jar).use { from ->
            val files = from.entries().asSequence().filterNot { it.isDirectory }.associate { it.name to from.getInputStream(it).use { file -> file.readBytes() } }
            val hidden = files.filter { (name, bytes) -> name.endsWith(".class") && isHidden(bytes) }.keys.map { it.removeSuffix(".class") }.toSet()
            ZipOutputStream(smaller.outputStream()).use { to ->
                to.setLevel(Deflater.BEST_COMPRESSION)
                for ((name, bytes) in files) {
                    // A class inside a hidden one is hidden too.
                    val outer = name.removeSuffix(".class").let { path -> path.indices.filter { path[it] == '$' }.map { path.substring(0, it) } + path }
                    val content = if (name.endsWith(".class")) strip(bytes, outer.any { it in hidden }) else bytes
                    to.putNextEntry(entry(name, content, from.getEntry(name)))
                    to.write(content)
                    to.closeEntry()
                }
            }
        }
        smaller.copyTo(jar, overwrite = true)
    }

    /** With the sizes known before, the file doesn't need to say them again after the content. */
    private fun entry(name: String, content: ByteArray, old: ZipEntry) = ZipEntry(name).also {
        // The same time in every build keeps the file the same.
        it.timeLocal = old.timeLocal
        it.size = content.size.toLong()
        it.crc = CRC32().apply { update(content) }.value
        val counted = Deflater(Deflater.BEST_COMPRESSION, true)
        counted.setInput(content)
        counted.finish()
        val buffer = ByteArray(8192)
        while (!counted.finished()) counted.deflate(buffer)
        it.compressedSize = counted.bytesWritten
        counted.end()
    }

    /** True for a class that is private or internal, or made by the compiler. */
    private fun isHidden(bytes: ByteArray): Boolean {
        val node = ClassNode().also { ClassReader(bytes).accept(it, ClassReader.SKIP_CODE) }
        val annotations = node.visibleAnnotations.orEmpty() + node.invisibleAnnotations.orEmpty()
        if (annotations.any { it.desc == "Lkotlin/PublishedApi;" }) return false
        val values = annotations.firstOrNull { it.desc == METADATA }?.values ?: return false
        fun value(name: String) = values.indexOf(name).let { if (it < 0) null else values[it + 1] }
        @Suppress("UNCHECKED_CAST")
        val metadata = Metadata(
            kind = value("k") as Int, metadataVersion = (value("mv") as List<Int>).toIntArray(),
            data1 = (value("d1") as List<String>?).orEmpty().toTypedArray(), data2 = (value("d2") as List<String>?).orEmpty().toTypedArray(),
            extraString = value("xs") as String?, packageName = value("pn") as String?, extraInt = value("xi") as Int?,
        )
        return when (val read = KotlinClassMetadata.readLenient(metadata)) {
            is KotlinClassMetadata.Class -> read.kmClass.visibility != Visibility.PUBLIC && read.kmClass.visibility != Visibility.PROTECTED
            is KotlinClassMetadata.SyntheticClass -> true
            else -> false
        }
    }

    private fun strip(bytes: ByteArray, isHidden: Boolean): ByteArray {
        val writer = ClassWriter(0)
        ClassReader(bytes).accept(object : ClassVisitor(Opcodes.ASM9, writer) {
            // Where inlined code comes from, which is also only for debuggers.
            override fun visitSource(source: String?, debug: String?) = super.visitSource(source, null)
            override fun visitAnnotation(type: String, isVisible: Boolean): AnnotationVisitor? =
                if (type in DEBUGGING || isHidden && type == METADATA) null else super.visitAnnotation(type, isVisible)

            override fun visitMethod(access: Int, name: String, type: String, signature: String?, exceptions: Array<String>?): MethodVisitor =
                object : MethodVisitor(Opcodes.ASM9, super.visitMethod(access, name, type, signature, exceptions)) {
                    override fun visitLocalVariable(name: String, type: String, signature: String?, start: Label, end: Label, index: Int) = Unit
                }
        }, 0)
        return writer.toByteArray()
    }

    private companion object {
        const val METADATA = "Lkotlin/Metadata;"

        /** The second one names the variables of a suspended function. */
        val DEBUGGING = setOf("Lkotlin/jvm/internal/SourceDebugExtension;", "Lkotlin/coroutines/jvm/internal/DebugMetadata;")
    }
}

subprojects {
    if (name.startsWith("prototype") || name == "benchmarks") return@subprojects
    tasks.withType<Jar>().configureEach { if (name == "jvmJar") doLast(SmallerJar()) }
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
