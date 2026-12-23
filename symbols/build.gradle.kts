plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

kotlin {
    explicitApi()
    jvm()
    wasmJs { nodejs() }

    sourceSets {
        commonMain.dependencies {
            api(project(":map"))
        }
        // Both libraries come from the same project, under the Apache License 2.0.
        jvmMain.dependencies {
            implementation(libs.milsym.java)
        }
        wasmJsMain.dependencies {
            implementation(npm("@armyc2.c5isr.renderer/mil-sym-ts-web", libs.versions.milsym.web.get()))
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}
