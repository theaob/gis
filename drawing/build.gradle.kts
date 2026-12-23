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
            implementation(project(":formats"))
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}
