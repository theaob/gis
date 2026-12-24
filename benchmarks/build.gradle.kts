import org.jetbrains.kotlin.gradle.targets.js.nodejs.NodeJsExec

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

kotlin {
    jvm()
    wasmJs {
        nodejs()
        binaries.executable()
    }

    sourceSets {
        commonMain.dependencies {
            implementation(project(":index"))
            implementation(project(":formats"))
            implementation(project(":prototype"))
            implementation(libs.spatialk.geojson)
        }
        jvmMain.dependencies {
            implementation(libs.jts.core)
            implementation(libs.worldwind)
        }
    }
}

tasks.register<JavaExec>("runJvm") {
    group = "benchmark"
    description = "Runs the processor benchmarks on the JVM. For the web, use wasmJsNodeProductionRun."
    val compilation = kotlin.jvm().compilations["main"]
    classpath(compilation.output.allOutputs, compilation.runtimeDependencyFiles)
    mainClass = "aob.gis.benchmarks.MainKt"
    jvmArgs("-Xmx2g")
}

tasks.withType<NodeJsExec>().configureEach {
    environment("AOB_LAND", rootProject.file("prototype/src/commonMain/resources/land.geojson").path)
}
