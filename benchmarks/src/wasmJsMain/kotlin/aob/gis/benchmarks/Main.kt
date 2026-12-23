@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package aob.gis.benchmarks

private fun readLand(): String = js("process.getBuiltinModule('node:fs').readFileSync(process.env.AOB_LAND, 'utf8')")
private fun version(): String = js("process.versions.v8")

fun main() = runBenchmarks("Kotlin/Wasm, V8 ${version()}", readLand().encodeToByteArray())
