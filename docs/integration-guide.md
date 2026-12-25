# Integration and migration guide

This guide is for two readers: a developer who wants to put The AoB's GIS into an application, and an AI assistant that
is asked how much work it is to move an application here from another GIS. Everything is in this one file, so you can
hand it over as it is.

- To build something, read sections 1 to 6.
- To compare with the GIS you have, read sections 1, 2, 7, 8 and 9.
- To let an AI assess a code base, copy the prompt in [section 10](#10-assess-a-migration-with-ai).

It describes the `main` branch on 25 December 2026, version `0.1.0-SNAPSHOT`. The complete programs and the Kotlin
examples were compiled against that version, and both quick starts were run, on Linux and in Chromium. Where this guide and the source disagree, the source is right.

Contents: [1 Before you start](#1-before-you-start) · [2 How it thinks](#2-how-it-thinks) ·
[3 Add it to your build](#3-add-it-to-your-build) · [4 Desktop quick start](#4-desktop-quick-start) ·
[5 Browser quick start](#5-browser-quick-start) · [6 Recipes](#6-recipes) · [7 What it can do](#7-what-it-can-do) ·
[8 Coming from another product](#8-coming-from-another-product) · [9 How to migrate](#9-how-to-migrate) ·
[10 Assess a migration with AI](#10-assess-a-migration-with-ai)

## 1. Before you start

The AoB's GIS is a map library in pure Kotlin for command and control applications: many moving items, military symbols,
drawing, measuring and terrain analysis, on the desktop and in the browser. It is young. Check these points first, because
each of them can decide the question alone.

| Check | State today | What it means for you |
| --- | --- | --- |
| License | **[Noncommercial](../LICENSE.md)**. Commercial and government use, military use included, need written permission | Reading the code and this guide is fine. [Ask](https://github.com/theaob/gis/issues/new?template=permission.yml) before you build or run it for a company or a government body, trials included |
| Stability | 0.1, and the API will change | Pin a commit, and keep the library behind an interface of your own |
| Packages | Not on Maven Central, not on npm | Build it from source, see [section 3](#3-add-it-to-your-build) |
| Desktop | JVM 21 or newer, OpenGL 3.3, Swing | An application on Java 8, 11 or 17 must move to 21 first. JavaFX and Compose have not been tried |
| Browser | Kotlin/Wasm and WebGL 2 | JavaScript and TypeScript need a small Kotlin layer in between, see [section 5](#5-browser-quick-start) |
| Android, iOS, .NET, C++, Python | Not available | Android and iOS are planned after 1.0 |
| World in 3D | A smooth globe, seen from straight above, north up | No tilted view, raised terrain, buildings or 3D models |
| Vector tiles | Not available | Street maps come as pictures: tile servers, WMS, MBTiles or GeoTIFF |
| Approval | None. Nautical charts are not for navigation | It can't replace a certified system |

## 2. How it thinks

Most mistakes in a migration come from these differences.

| Topic | Here | Watch out for |
| --- | --- | --- |
| Order of coordinates | **Longitude first**, then latitude, in degrees, WGS 84 | WorldWind, Leaflet, Google Maps and JXMapViewer put latitude first. Swapped values give no error |
| Lists of points | One `DoubleArray`: `lon, lat, lon, lat, ...` | No point objects |
| Zoom | `metresPerPixel`, in metres of the projection. Smaller is closer | Not a zoom level, see the formula below |
| Pixels | Real pixels of the canvas, origin at the top left | Multiply mouse positions by the pixel ratio of the screen |
| Colours | `0xRRGGBB`. Opacity is a separate number from 0 to 1 | `IconImage` is the exception, with `0xAARRGGBB` |
| Speed and direction | Metres per second, and degrees clockwise from true north | Convert knots with 0.514444 |
| Heights | Metres. Items and shapes have none | Keep altitudes in your own data, and show them in a label |
| Time | `nowMillis: Int` from a clock of your choice, the same one for updates and drawing | Start the clock near 0. An `Int` lasts 24 days |
| Identity | A moving item is a number from 0 to `capacity - 1`, not an object | Keep your own table from track id to number |
| Projection | Belongs to the view. All data stays in longitude and latitude | Don't project your data before you hand it over |
| Threads | All calls to a scene, its layers and its items come from **the thread that draws** | Hand feed messages over to that thread. `Projection`, `Geodesic` and the file formats can be used on others |
| Frame loop | **Yours.** Call `MapRenderer.draw` for each frame | No timer, no window and no canvas in the library |
| Input | **Yours.** Pass on the pointer with `pan`, `zoom`, `pointerDown` and so on | No event listeners. You ask `itemAt` or `shapeAt` |
| Controls | None: no buttons, scale bar, legend, popup or credit line | Build them in your own user interface. `MapView.toPixel` places them |

For Web Mercator, a zoom level becomes a scale like this. Use a tile size of 256 for Leaflet, OpenLayers and Google Maps, and 512
for MapLibre and Mapbox GL.

```kotlin
fun metresPerPixel(zoom: Double, tileSize: Int = 256): Double = 40_075_016.685578488 / tileSize / 2.0.pow(zoom)
```

These are pixels as the other product counts them. If it counts CSS pixels, divide the result by the pixel ratio of the screen.

**Between updates, items move by themselves.** The graphics card carries an item on at its last speed and course, for
at most 10 seconds after its last update, and then the item stops where it is. With a feed that reports every 30 seconds, call `update` in
between with positions of your own, or accept that the item waits. Give the speed 0 to items that shouldn't move.

The pieces fit together like this:

```
MapView        what is on the screen: projection, centre, scale, size
MapScene       everything on the map, in layers from bottom to top
  RasterLayer  pictures: tile servers, WMS, files, terrain, viewsheds
  LineLayer    coastlines and other fixed lines
  ShapeLayer   drawn shapes, tactical graphics, WFS features, charts, contour lines
  ItemLayer    MovingItems with icons, labels, heading lines and groups
MapRenderer    draws a scene
  GraphicsDevice   WebGL 2 or OpenGL 3.3
```

## 3. Add it to your build

Clone the repository next to your project and pin a commit, for example as a Git submodule. Then choose one of two ways.

**As part of your build.** Gradle takes the modules from the source, and builds them when they change:

```kotlin
// settings.gradle.kts
includeBuild("../gis")
```

**As packages in your own Maven repository.** The build has no publishing set up, but a small file outside it adds that:

```kotlin
// publish.init.gradle.kts
allprojects {
    plugins.withId("org.jetbrains.kotlin.multiplatform") { apply(plugin = "maven-publish") }
}
```

```
./gradlew -I publish.init.gradle.kts publishToMavenLocal
```

Either way, the names are the same. Take only the modules you use:

```kotlin
val gis = "0.1.0-SNAPSHOT"
implementation("io.github.theaob.gis:map:$gis")       // the map itself. Brings core with it
implementation("io.github.theaob.gis:raster:$gis")    // tile servers, WMS, MBTiles, GeoTIFF, DTED, S-102, line of sight, viewsheds
implementation("io.github.theaob.gis:drawing:$gis")   // drawing, editing and measuring with the pointer
implementation("io.github.theaob.gis:symbols:$gis")   // MIL-STD-2525D and APP-6D
implementation("io.github.theaob.gis:wfs:$gis")       // feature services
implementation("io.github.theaob.gis:charts:$gis")    // S-57 and S-101 charts
implementation("io.github.theaob.gis:epsg:$gis")      // national grids and datum shifts
implementation("io.github.theaob.gis:formats:$gis")   // GeoJSON, WKT and WKB
implementation("io.github.theaob.gis:index:$gis")     // spatial index
implementation("io.github.theaob.gis:table:$gis")     // the logic of an item list
```

- The library is built with Kotlin 2.5.0 and Gradle 9.8.1. Use the same version, above all for the browser and with `includeBuild`.
- The modules have no dependencies apart from the Kotlin standard library. Only `symbols` needs
  mil-sym-java (1.9 MB) or, in the browser, mil-sym-ts (1.5 MB compressed), both under the Apache License 2.0.
- [Sizes of all modules](../README.md#modules).

## 4. Desktop quick start

A window with a street map, a labelled military symbol that moves, and a no fly zone. The desktop needs one more file: **copy
[`OpenGlDevice.kt`](../prototype-desktop/src/jvmMain/kotlin/aob/gis/prototype/OpenGlDevice.kt)** into your project. It connects the
library to OpenGL through LWJGL, and lives in the demo, not in a module.

```kotlin
// build.gradle.kts, besides the modules above
val lwjgl = "3.4.2"
val natives = "natives-windows"   // or natives-linux, natives-macos-arm64
implementation("org.lwjgl:lwjgl:$lwjgl")
implementation("org.lwjgl:lwjgl-opengl:$lwjgl")
implementation("org.lwjglx:lwjgl3-awt:0.2.5")
runtimeOnly("org.lwjgl:lwjgl-jawt:$lwjgl")
runtimeOnly("org.lwjgl:lwjgl-egl:$lwjgl")
runtimeOnly("org.lwjgl:lwjgl:$lwjgl:$natives")
runtimeOnly("org.lwjgl:lwjgl-opengl:$lwjgl:$natives")
implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")   // for functions that suspend
```

<!-- check: desktop -->
```kotlin
import aob.gis.map.*
import aob.gis.projection.WebMercator
import aob.gis.prototype.OpenGlDevice   // the file you copied
import aob.gis.raster.XyzSource
import aob.gis.symbols.*
import org.lwjgl.opengl.GL
import org.lwjgl.opengl.awt.AWTGLCanvas
import org.lwjgl.opengl.awt.GLData
import java.awt.Font
import java.awt.event.*
import javax.swing.*
import kotlin.math.pow

/** Everything on the map. It knows nothing about windows, so a browser version can share it. */
class TrackMap(font: LabelFont, symbolSource: SymbolSource) {
    val view = MapView(WebMercator, 1280, 800)
    val items = MovingItems(1000)
    val icons = IconAtlas()
    val labels = ItemLabels(items, icons, font)
    val shapes = ShapeLayer(font)
    val scene = MapScene(view, emptyList(), items, icons, labels)
    private val symbols = SymbolIcons(symbolSource, icons)

    // The library knows items by number. This is the table from your own ids.
    private val slots = HashMap<String, Int>()
    private val free = ArrayDeque<Int>()

    init {
        // A public server for a first try. Use your own, or a file, for a product.
        scene.addRaster(RasterLayer(XyzSource("https://tile.openstreetmap.org/{z}/{x}/{y}.png",
            attribution = "© OpenStreetMap contributors", headers = mapOf("User-Agent" to "MyApplication/1.0"))))
        scene.addShapes(shapes)
        shapes.add(Shape(EllipseForm(29.0, 41.0, 50_000.0), text = "No fly zone"))
        view.lookAt(29.0, 41.0, metresPerPixel = 500.0)
    }

    fun trackReceived(id: String, sidc: String, lon: Double, lat: Double, course: Float, speed: Float, nowMillis: Int) {
        val item = slots.getOrPut(id) { free.removeFirstOrNull() ?: slots.size }
        if (item >= items.capacity) items.resize(2 * items.capacity)
        items.update(item, lon, lat, course, speed, nowMillis)
        val code = SymbolCode.parseOrNull(sidc)
        if (code != null && symbols.canDraw(code)) items.setIcon(item, symbols.icon(code)) else items.setColor(item, 0xFFFFFF)
        labels.set(item, "Track", id)
    }

    fun trackLost(id: String) {
        val item = slots.remove(id) ?: return
        items.hide(item)
        labels.clear(item)
        free += item
    }
}

private val started = System.nanoTime()
fun nowMillis(): Int = ((System.nanoTime() - started) / 1_000_000).toInt()

class MapCanvas(private val map: TrackMap) : AWTGLCanvas(GLData().apply {
    majorVersion = 3
    minorVersion = 3
    profile = GLData.Profile.CORE
    forwardCompatible = true
    samples = 4
    swapInterval = 1
}) {
    private lateinit var renderer: MapRenderer
    private val ratio get() = graphicsConfiguration.defaultTransform.scaleX

    override fun initGL() {
        GL.createCapabilities()
        renderer = MapRenderer(OpenGlDevice(), map.scene, 0x0B1A24)
    }

    override fun paintGL() {
        map.view.resize(framebufferWidth, framebufferHeight)
        renderer.draw(nowMillis(), itemSizePixels = 16f * ratio.toFloat())
        swapBuffers()
    }

    init {
        val mouse = object : MouseAdapter() {
            private var x = 0
            private var y = 0

            override fun mousePressed(event: MouseEvent) {
                x = event.x
                y = event.y
            }

            override fun mouseDragged(event: MouseEvent) {
                map.view.pan((event.x - x) * ratio, (event.y - y) * ratio)
                x = event.x
                y = event.y
            }

            override fun mouseWheelMoved(event: MouseWheelEvent) =
                map.view.zoom(1.2.pow(-event.preciseWheelRotation), event.x * ratio, event.y * ratio)

            override fun mouseClicked(event: MouseEvent) {
                val item = map.scene.itemAt((event.x * ratio).toFloat(), (event.y * ratio).toFloat(), nowMillis(), 12f)
                if (item >= 0) println("${map.labels.get(item, "Track")} was clicked")
            }
        }
        addMouseListener(mouse)
        addMouseMotionListener(mouse)
        addMouseWheelListener(mouse)
    }
}

fun main() = SwingUtilities.invokeLater {
    val map = TrackMap(AwtLabelFont(Font(Font.SANS_SERIF, Font.PLAIN, 13)), JavaSymbolSource())
    map.trackReceived("TK1234", "11030100001101040000", 28.8, 41.1, 90f, 230f, nowMillis())
    val canvas = MapCanvas(map)
    JFrame("Tracks").apply {
        defaultCloseOperation = JFrame.EXIT_ON_CLOSE
        add(canvas)
        setSize(1280, 800)
        isVisible = true
    }
    // Swing's thread draws. A feed on another thread calls SwingUtilities.invokeLater { map.trackReceived(...) }.
    Timer(16) { if (canvas.isShowing) canvas.render() }.start()
}
```

For a product, look at `MapCanvas` in
[`AppWindow.kt`](../prototype-desktop/src/jvmMain/kotlin/aob/gis/prototype/AppWindow.kt). It adds what this short version leaves out:

- some graphics cards offer no smooth edges or can't wait for the screen, so it tries again without `samples` and `swapInterval`
- minimized windows, and drawing no faster than the screen shows
- popup menus above the map, which need `JPopupMenu.setDefaultLightWeightPopupEnabled(false)`.

### Code bases in Java

Java can call most of the library: `WebMercator.INSTANCE`, `new MovingItems(1000)`, `scene.addShapes(layer, 0)`. Three things don't
work well from Java, so put them in a small Kotlin class like `TrackMap` above:

- functions with a `SymbolCode`, because Kotlin gives them names that Java can't write
- `suspend` functions, such as opening a file or computing a viewshed
- default values. Java has to give every argument.

## 5. Browser quick start

There is no JavaScript package. You write a Kotlin/Wasm module that exports the functions your page needs, and the
page calls them. This is also the way into an existing TypeScript or React application: treat the result as an ES module that you serve
with your files.

```kotlin
// build.gradle.kts
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.KotlinBrowserBundler

plugins { kotlin("multiplatform") version "2.5.0" }

kotlin {
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        outputModuleName = "my-map"
        browser(bundler = KotlinBrowserBundler.NONE)   // plain ES modules
        binaries.executable()
    }
    sourceSets.wasmJsMain.dependencies {
        implementation("io.github.theaob.gis:map:0.1.0-SNAPSHOT")
        implementation("io.github.theaob.gis:raster:0.1.0-SNAPSHOT")
    }
}
```

<!-- check: web -->
```kotlin
// src/wasmJsMain/kotlin/Map.kt
@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class, kotlin.js.ExperimentalJsExport::class)

import aob.gis.map.*
import aob.gis.projection.WebMercator
import aob.gis.raster.XyzSource

private lateinit var scene: MapScene
private lateinit var renderer: MapRenderer

/** @param gl a `WebGL2RenderingContext`. */
@JsExport
fun start(gl: JsAny, width: Int, height: Int, pixelRatio: Double) {
    val items = MovingItems(10_000)
    val icons = IconAtlas()
    val labels = ItemLabels(items, icons, CanvasLabelFont(sizePixels = (12 * pixelRatio).toFloat()))
    scene = MapScene(MapView(WebMercator, width, height), emptyList(), items, icons, labels)
    scene.addRaster(RasterLayer(XyzSource("https://tile.openstreetmap.org/{z}/{x}/{y}.png")))
    renderer = MapRenderer(WebGlDevice(gl), scene, 0x0B1A24)
}

@JsExport
fun frame(now: Double, width: Int, height: Int, pixelRatio: Double) {
    scene.view.resize(width, height)
    renderer.draw(now.toInt(), itemSizePixels = (16 * pixelRatio).toFloat())
}

@JsExport
fun updateItem(item: Int, lon: Double, lat: Double, course: Float, speed: Float, rgb: Int, now: Double) {
    scene.items.update(item, lon, lat, course, speed, now.toInt())
    scene.items.setColor(item, rgb)
}

@JsExport
fun setLabel(item: Int, text: String): Unit = scene.labels!!.set(item, "Name", text)

@JsExport
fun lookAt(lon: Double, lat: Double, metresPerPixel: Double): Unit = scene.view.lookAt(lon, lat, metresPerPixel)

@JsExport
fun pan(x: Double, y: Double): Unit = scene.view.pan(x, y)

@JsExport
fun zoom(factor: Double, x: Double, y: Double): Unit = scene.view.zoom(factor, x, y)

@JsExport
fun itemAt(x: Float, y: Float, now: Double): Int = scene.itemAt(x, y, now.toInt(), 12f)
```

<!-- check: page -->
```html
<!-- src/wasmJsMain/resources/index.html -->
<!doctype html>
<meta charset="utf-8">
<canvas id="map" style="position:fixed;inset:0;width:100%;height:100%;touch-action:none"></canvas>
<p style="position:fixed;right:8px;bottom:0">© OpenStreetMap contributors</p>
<script type="module">
  import * as map from "./my-map.mjs";

  const canvas = document.getElementById("map");
  const gl = canvas.getContext("webgl2", { antialias: true, alpha: false });
  const ratio = window.devicePixelRatio || 1;
  const fit = () => {
    canvas.width = canvas.clientWidth * ratio;
    canvas.height = canvas.clientHeight * ratio;
  };
  fit();
  addEventListener("resize", fit);

  map.start(gl, canvas.width, canvas.height, ratio);
  map.lookAt(29, 41, 500);
  map.updateItem(0, 28.8, 41.1, 90, 230, 0xC02040, performance.now());
  map.setLabel(0, "TK1234");

  canvas.onpointermove = event => {
    if (event.buttons & 1) map.pan(event.movementX * ratio, event.movementY * ratio);
  };
  canvas.onwheel = event => {
    event.preventDefault();
    map.zoom(Math.pow(1.002, -event.deltaY), event.offsetX * ratio, event.offsetY * ratio);
  };
  canvas.onclick = event => {
    const item = map.itemAt(event.offsetX * ratio, event.offsetY * ratio, performance.now());
    if (item >= 0) console.log("Item", item, "was clicked");
  };

  requestAnimationFrame(function draw() {
    map.frame(performance.now(), canvas.width, canvas.height, ratio);   // the same clock as in updateItem
    requestAnimationFrame(draw);
  });
</script>
```

Run `./gradlew wasmJsBrowserDistribution` and serve `build/dist/wasmJs/productionExecutable` from a web server. A page that is opened as
a file doesn't work. The `.mjs` files and the `.wasm` file of this example are 127 KB compressed.

- **Exported functions take numbers, texts, booleans, functions and JavaScript objects** (`JsAny`). For many updates at once, don't
  export a function per item. Pass one text or typed array, or read the feed in Kotlin.
- **Security rules of the page.** WebAssembly needs `'wasm-unsafe-eval'` in the `script-src` of a Content Security Policy.
- **Other servers** must allow your page to read their pictures and data (CORS). Your old library may have shown tiles without that.
- **Military symbols** need `@armyc2.c5isr.renderer/mil-sym-ts-web`, from a bundler or an import map. The demo's
  [`index.html`](../prototype/src/wasmJsMain/resources/index.html) shows how, and `loadSymbolSource` loads it.
- A complete list of exports, with files, terrain and symbols, is in the demo's
  [`Main.kt`](../prototype/src/wasmJsMain/kotlin/aob/gis/prototype/Main.kt).

## 6. Recipes

The names `scene`, `items`, `icons`, `view` and `font` come from the quick starts, `x` and `y` are pixels, and `now` is your clock. The [README](../README.md) describes
every feature with its limits.

**Functions that suspend** open files, ask servers and compute. Start them in a coroutine on the thread that
draws, and they come back to it:

```kotlin
fun openMap(scene: MapScene, window: CoroutineScope) = window.launch(Dispatchers.Main) {
    val file = MbTilesSource.open(FileSource(File("map.mbtiles")))   // in a browser: BlobSource
    scene.addRaster(RasterLayer(file))
}
```

**Your own marker pictures**

<!-- check: recipe -->
```kotlin
val picture = ImageIO.read(File("truck.png"))
val pixels = picture.getRGB(0, 0, picture.width, picture.height, null, 0, picture.width)
val truck = icons.add(IconImage(picture.width, picture.height, pixels))   // once per picture, not per item
items.setIcon(7, truck)
```

**Lines and areas from GeoJSON, with their properties**

<!-- check: recipe -->
```kotlin
val data = GeoJson.read(File("zones.geojson").readBytes())
val shapes = data.geometries
val zones = ShapeLayer(font)
val featureOf = HashMap<Int, Int>()
for (feature in 0 until shapes.size) for (part in shapes.partStart(feature) until shapes.partEnd(feature)) {
    val rings = (shapes.ringStart(part) until shapes.ringEnd(part)).map {
        shapes.coordinates.copyOfRange(2 * shapes.pointStart(it), 2 * shapes.pointEnd(it))
    }
    val form = when (shapes.partType(part)) {
        PartType.POINT -> PointForm(rings[0][0], rings[0][1])
        PartType.LINE_STRING -> LineForm(rings[0])
        PartType.POLYGON -> PolygonForm(rings)
    }
    featureOf[zones.add(Shape(form, ShapeStyle(lineRgb = 0xF4A259)))] = feature
}
scene.addShapes(zones)
val hit = scene.shapeAt(zones, x, y, radius = 6f)
if (hit >= 0) println(data.properties(featureOf.getValue(hit))["name"])
```

**Maps and data from servers and files**

<!-- check: recipe -->
```kotlin
scene.addRaster(RasterLayer(WmsSource("https://example.com/wms", listOf("depth")), opacity = 0.6f))
scene.addRaster(RasterLayer(GeoTiffSource.open(FileSource(File("photo.tif")))))

val service = WfsService.open("https://example.com/geoserver/wfs")
val roads = WfsLayer(service, service.type("topp:roads")!!, style = WfsLayer.style(0xF4A259))
scene.addShapes(roads.shapes)
roads.update(view, now)                                  // before each frame
```

**Projection, globe, groups and selection**

<!-- check: recipe -->
```kotlin
scene.changeProjection(TransverseMercator.utm(35, north = true))
scene.showGlobe(1200)                                    // milliseconds
scene.clustering = ItemClustering()
val chosen = scene.itemsIn(ScreenBox(100f, 100f, 400f, 300f), now)
scene.centerOn(chosen, now)
```

**Drawing and measuring by the user.** The editor gets the pointer first, and what it doesn't take moves the map:

<!-- check: recipe -->
```kotlin
val drawn = ShapeLayer(font)
scene.addShapes(drawn)
val editor = ShapeEditor(scene, drawn)
editor.tool = DrawingTool.POLYGON
val isTaken = editor.pointerDown(x, y)                   // also pointerMove, pointerUp, undo, redo
val saved = ShapeJson.write(drawn.ids.mapNotNull { drawn[it] })

val metres = Geodesic.between(29.0, 41.0, 32.9, 39.9).distance
val measuring = MeasureTool(scene, font)
measuring.update()                                       // before each frame
```

**Coordinates**

<!-- check: recipe -->
```kotlin
val (lon, lat) = view.toGeographic(x.toDouble(), y.toDouble())
Mgrs.format(lon, lat)                                    // 35T PF 68207 40683
val place = CoordinateText.parse("41°00'44\"N 29°00'00\"E")

val system = EpsgRegister.load().system(23035)!!         // ED50 / UTM zone 35N
val converter = system.converter(system.shiftAt(lon, lat))
val (east, north) = converter.fromWgs84(lon, lat)
```

**Terrain and visibility**

<!-- check: recipe -->
```kotlin
val terrain = DtedSource(listOf(DtedFile.open(FileSource(File("n46.dt1")))))
scene.addRaster(RasterLayer(terrain))
val height = terrain.heightAt(7.5, 46.5)
val seen = Viewshed.of(terrain, 7.5, 46.5, observerHeight = 2.0, radius = 20_000.0)!!
scene.addRaster(RasterLayer(seen.picture(targetHeight = 10.0)))
```

**Tactical graphics**

<!-- check: recipe -->
```kotlin
val source = JavaSymbolSource()
val phaseLine = source.graphicTypes().first { it.name == "Phase Line" }
val iron = TacticalGraphic(phaseLine.code(Identity.FRIEND), mapOf(Amplifier.UNIQUE_DESIGNATION to "IRON"), source)
val lines = ShapeLayer(font)
lines.add(Shape(LineForm(doubleArrayOf(28.8, 41.1, 29.4, 41.2)), symbol = iron))
scene.addShapes(lines)
```

**A source of your own.** Anything that can deliver square pictures is a `TileSource`, with one function, `load`. Anything
that can produce lines, areas and texts goes into a `ShapeLayer`. A symbol with its own drawing is a `ShapeSymbol`. Another graphics
interface is a `GraphicsDevice`.

## 7. What it can do

The ids are for reports, so that two assessments can be compared. **Full** means a direct replacement exists. **Partial** means
it exists with a limit that you must check. **None** means that you keep another library for it, build it, or give it up.

| Id | You need | State | Use | Limits |
| --- | --- | --- | --- | --- |
| M1 | Moving tracks, up to 100,000 and more | Full | `MovingItems` | No heights. Items stop 10 s after their last update |
| M2 | Markers with pictures | Full | `IconAtlas`, `setIcon` | About 4,000 different pictures of 40 x 40 pixels. One size factor for all items |
| M3 | Labels on markers | Full | `ItemLabels` | Letters are placed one by one, so Arabic and other joined scripts look wrong |
| M4 | Clustering | Full | `ItemClustering` | |
| M5 | Tracks behind items (history) | Partial | `LineForm` in a `ShapeLayer` | You keep the positions and update the shape |
| M6 | Heading lines | Full | `HeadingLines` | |
| M7 | Item list or attribute table | Partial | `ItemTable` | Logic only, you draw it |
| M8 | Pictures that turn with the heading | Partial | The built-in arrow turns. Pictures stay upright | Add the picture in steps, for example 72 of 5 degrees, and choose one with `setIcon` |
| S1 | MIL-STD-2525D and APP-6D point symbols | Full | `SymbolIcons` | Codes of 20 digits. Letter codes of 2525B and C (`SFGPUCI----K---`) must be translated |
| S2 | Tactical graphics | Full | `TacticalGraphic` | No weather graphics |
| D1 | Lines, polygons, circles, ellipses, sectors, corridors | Full | `ShapeLayer` | Outlines that cross themselves have no defined fill. Radius up to 10,000 km |
| D2 | Drawing and editing by the user, undo | Full | `ShapeEditor` | No snapping |
| D3 | Selection by click, box, circle, polygon | Full | `itemAt`, `shapeAt`, `AreaSelector` | `AreaSelector` selects items, not shapes |
| D4 | Measuring distance, bearing, area | Full | `MeasureTool`, `Geodesic` | On the ellipsoid, without heights |
| D5 | Buffer, union, intersection, simplify | None | JTS on the JVM, Turf in JavaScript | Exchange data as WKB, WKT or GeoJSON |
| D6 | Text along a line, lines with changing colours | None | One shape for each colour | A shape has one text and one line colour |
| R1 | Tile servers (XYZ, TMS) | Full | `XyzSource` | Own headers only on the desktop |
| R2 | WMS | Partial | `WmsSource` | No reading of capabilities, no `GetFeatureInfo`. Projections of `Epsg` only |
| R3 | WMTS | Partial | `XyzSource` with a `TileGrid` | Only if an address template and halving zoom levels describe it |
| R4 | MBTiles, GeoTIFF | Partial | `MbTilesSource`, `GeoTiffSource` | No vector tiles, no 16-bit or decimal GeoTIFF, no WebP on the desktop |
| R5 | Vector tiles and style files | None | Pictures from a server that draws them | Also MapLibre and Mapbox styles |
| V1 | GeoJSON, WKT, WKB | Full | `GeoJson`, `Wkt`, `Wkb` | |
| V2 | Shapefile, KML, GML, GeoPackage, GPX, CZML | None | Convert to GeoJSON, for example with GDAL | |
| V3 | WFS | Partial | `WfsLayer` | GeoJSON answers only, no filters, no editing on the server |
| P1 | Projections, changed at run time | Full | `changeProjection` | |
| P2 | National grids, datum shifts, MGRS | Partial | `epsg`, `Mgrs` | No grid file shifts (NTv2, NADCON) |
| P3 | Turned map, course up | None | | North is always up |
| G1 | Globe | Partial | `showGlobe` | Smooth, no tilt, no atmosphere settings |
| G2 | Raised terrain, 3D models, buildings, flights through the scene | None | | |
| T1 | Terrain from DTED, slope, contour lines | Full | `DtedSource`, `ContourLayer` | DTED levels 0 to 2. No GeoTIFF or terrain tiles |
| T2 | Line of sight, viewshed, elevation profile, antenna coverage of one or several antennas | Full | `TerrainProfile`, `Viewshed`, `AntennaBeam`, `JointViewshed` | Geometry only, no signal strength. Radius up to 500 km |
| N1 | Nautical charts S-57, S-101, S-102 | Partial | `ChartLayer`, `DepthSource` | A simpler S-52 look. No encrypted charts (S-63). Not for navigation |
| U1 | Layer order, visibility, opacity, zoom range | Full | `MapScene.layers` | You build the list |
| U2 | Popups, scale bar, legend, zoom buttons, credit line | None | Your user interface with `toPixel` | |
| U3 | Smooth camera flights | None | Call `lookAt` for each frame | Only the change to and from the globe is animated |
| U4 | Export to a picture, printing | None | Read the canvas or the frame buffer yourself | |
| U5 | Replay | Partial | Your clock drives `draw` | You store and feed the positions |
| U6 | Events such as "the map has moved" | None | Compare centre and scale of `MapView` in each frame | |

Measured speeds, with the machines they were measured on, are in the README under [Test and measure](../README.md#test-and-measure) and
[Why the desktop uses OpenGL](../README.md#why-the-desktop-uses-opengl). A laptop with a middle-class graphics card has not been
measured yet, so measure on your own hardware.

## 8. Coming from another product

The tables name the usual classes to search for. Other products change too, so check names against the version you use. An empty right side doesn't
mean that a feature is missing. Look it up by id in section 7.

### NASA WorldWind (Java)

Close in purpose, and also on the JVM. The biggest difference is 3D: WorldWind is a globe with terrain and a free camera. Applications
that look straight down move well, and those that need the tilted view can't (G2).

| WorldWind | The AoB's GIS |
| --- | --- |
| `WorldWindowGLCanvas`, `WorldWindow` | Your canvas with `MapRenderer`, see section 4. JOGL goes, LWJGL comes |
| `Model`, `LayerList` | `MapScene`, `layers`, `moveLayer` |
| `Position.fromDegrees(lat, lon, alt)`, `LatLon` | `lon, lat` as numbers. **Swap the order**, and altitude has no place |
| `BasicOrbitView`, eye position | `MapView.lookAt`, `metresPerPixel`. No heading or pitch |
| `RenderableLayer` with `PointPlacemark`, `MarkerLayer` | `MovingItems` for what moves, `PointForm` for a few fixed points |
| `SurfaceCircle`, `SurfacePolygon`, `Path`, `Polygon` | `EllipseForm`, `PolygonForm`, `LineForm` with `greatCircle` |
| `airspaces` | The outline as a shape. Floor and ceiling go into the text |
| `MilStd2525SymbolFactory`, `TacticalSymbol` | `SymbolIcons`, `SymbolCode`. Codes of 2525C need translation (S1) |
| `MilStd2525GraphicFactory`, `TacticalGraphic` | `TacticalGraphic` |
| `MeasureTool`, `ShapeEditor` | `MeasureTool`, `ShapeEditor` in `drawing` |
| `SelectListener`, `PickedObject` | `itemAt`, `shapeAt` from your mouse listener |
| `ElevationModel`, terrain intersections | `DtedSource`, `TerrainProfile`, `Viewshed` |
| `WMSTiledImageLayer`, `BasicTiledImageLayer` | `WmsSource`, `XyzSource` |
| `KMLRoot`, `Shapefile` | None (V2) |

### ArcGIS Maps SDK for Java

Esri announced that version 200.6 is the last one, and [retirement for November 2028](https://www.esri.com/arcgis-blog/products/sdk-java/announcements/announcing-the-deprecation-of-arcgis-maps-sdk-for-java).
The map itself moves well. What is bound to ArcGIS Online, Enterprise or geodatabases doesn't.

| ArcGIS | The AoB's GIS |
| --- | --- |
| `MapView` (JavaFX) | A Swing canvas, see section 4. JavaFX has not been tried, so plan a trial first |
| `ArcGISMap`, `Basemap` | `MapScene` with a `RasterLayer` at the bottom |
| `GraphicsOverlay`, `Graphic` | `MovingItems` for what moves, `ShapeLayer` for shapes. Attributes stay with you |
| `Point(x, y, SpatialReferences.getWgs84())` | `lon, lat`. Project everything else to WGS 84 first |
| `Viewpoint`, map scale 1:n | `lookAt`. About n × 0.0254 / 96 metres per pixel on a screen of 96 dpi |
| `DictionaryRenderer`, `DictionarySymbolStyle` | `SymbolIcons`, `TacticalGraphic` |
| `identifyGraphicsOverlayAsync` | `itemAt`, `shapeAt`, which answer at once |
| `GeometryEngine` | `Geodesic` for distances and areas, otherwise JTS (D5) |
| `SceneView`, `LineOfSight`, `Viewshed` | `TerrainProfile`, `Viewshed`, drawn flat |
| `FeatureLayer`, `ServiceFeatureTable`, `.geodatabase`, `.mmpk`, `.vtpk` | None. Offer the data as WFS, tiles or files |
| `EncCell`, `EncLayer` | `ChartCell`, `ChartLayer`, with the limits of N1 |

### LuciadLightspeed and LuciadRIA

The nearest in purpose, and much larger. Plan for the 3D view, the many model decoders and the styling language to be the
hard parts, and compare S-52 and S-63 line by line if you use charts.

| Lightspeed | RIA | The AoB's GIS |
| --- | --- | --- |
| `TLspAWTView`, `TLspViewBuilder` | `WebGLMap` | Your canvas with `MapRenderer` |
| `ILspLayer`, `TLspShapeLayerBuilder` | `FeatureLayer` | `ShapeLayer`, or `MovingItems` for realtime layers |
| `TLspRasterLayerBuilder` | `RasterTileSetLayer`, `WMSTileSetLayer` | `RasterLayer` with a source |
| `ILcdModel`, `TLcdVectorModel` | `FeatureModel`, `MemoryStore` | Your own data. The library keeps only what it draws |
| `ILcdModelReference`, `ILcdGeoReference` | `getReference("EPSG:...")` | Data in WGS 84. `epsg` converts the rest |
| `TLcdLonLatPoint(lon, lat)` | `createPoint(reference, [lon, lat])` | `lon, lat`. The order is the same |
| `ILspStyler` | `FeaturePainter` | `ShapeStyle` for each shape. Style by zoom with the range of a layer |
| `TLspMilitarySymbologyLayerBuilder` | `MilitarySymbologyPainter` | `SymbolIcons`, `TacticalGraphic`. Only 2525D and APP-6D |
| `ILspController` | `Controller` | Your input code with `ShapeEditor`, `AreaSelector`, `MeasureTool` |
| `ILcdModelDecoder` for many formats | Stores and codecs | Section 7, V1 to V3 and R1 to R4 |

### Swing maps: JXMapViewer2, GeoTools

| Theirs | The AoB's GIS |
| --- | --- |
| `JXMapViewer`, `TileFactoryInfo` | The canvas of section 4, `XyzSource` |
| `GeoPosition(lat, lon)` | `lon, lat`. **Swap the order** |
| `WaypointPainter`, `Painter<JXMapViewer>` | `MovingItems`, `ShapeLayer`. Painting with `Graphics2D` over the map doesn't work on an OpenGL canvas |
| GeoTools `JMapPane`, `MapContent`, `StreamingRenderer`, SLD | `MapScene`, layers, `ShapeStyle` in code. No SLD |
| GeoTools `DataStore`, `CRS`, `JTS` | Keep them. Pass results over as WKB or GeoJSON in WGS 84. Mind the axis order of `CRS.decode` |

### Leaflet

| Leaflet | The AoB's GIS |
| --- | --- |
| `L.map`, `new LeafletMap` in version 2 | Your canvas and exports, see section 5 |
| `[lat, lng]` | `lon, lat`. **Swap the order**, except in GeoJSON |
| `setView(center, zoom)` | `lookAt` with the formula of section 2 |
| `L.tileLayer`, `L.tileLayer.wms` | `XyzSource`, `WmsSource` |
| `L.marker`, `L.icon`, `L.divIcon` | `MovingItems` with an `IconAtlas`. HTML can't be a marker |
| `L.polyline`, `L.polygon`, `L.circle` | `LineForm`, `PolygonForm`, `EllipseForm` |
| `L.geoJSON` with `style`, `onEachFeature` | The GeoJSON recipe |
| Tiles in EPSG:3395 (`L.CRS.EPSG3395`, plugins) | `XyzSource` with a `TileGrid` in the projection `Mercator()` |
| `moveend`, `zoomend` | None (U6) |
| Leaflet.RotatedMarker, Leaflet.TextPath | M8, D6 |
| `bindPopup`, `bindTooltip` | HTML of your own, placed with `toPixel` |
| `map.on("click")`, `marker.on("click")` | Your listener on the canvas with `itemAt`, `shapeAt` |
| Leaflet.markercluster, Leaflet.draw, Geoman | `ItemClustering`, `ShapeEditor` |

### OpenLayers

| OpenLayers | The AoB's GIS |
| --- | --- |
| `Map`, `View` | `MapScene`, `MapView`. `View.getResolution()` is close to `metresPerPixel`, for a pixel ratio of 1 |
| `fromLonLat`, `toLonLat`, coordinates in EPSG:3857 | Not needed. Hand over longitude and latitude |
| `layer/Tile` with `source/XYZ`, `TileWMS`, `WMTS` | `XyzSource`, `WmsSource`, see R3 for WMTS |
| `layer/Vector`, `source/Vector`, `Feature` | `ShapeLayer`, and a table of your own for the attributes |
| `layer/WebGLVector`, `layer/WebGLPoints` | `MovingItems` |
| `source/Cluster` | `ItemClustering` |
| `style/Style`, style functions | `ShapeStyle`, `setIcon` when your data changes |
| `interaction/Draw`, `Modify`, `Select`, `DragBox`, `Snap` | `ShapeEditor`, `AreaSelector`. No snapping |
| `Overlay` | HTML of your own with `toPixel` |
| `format/GeoJSON`, `WKT`, `WKB` | `GeoJson`, `Wkt`, `Wkb`. `KML`, `GML`, `GPX` have no counterpart |
| `proj4` with `ol/proj/proj4` | `epsg` |
| `source/VectorTile`, view rotation | None (R5, P3) |

### MapLibre GL JS and Mapbox GL JS

Look at the base map first. If it is vector tiles with a style, you need a server that turns them into pictures, and texts then can't
change with your data (R5).

| MapLibre, Mapbox | The AoB's GIS |
| --- | --- |
| `new Map({ style, center, zoom })` | Section 5, and `lookAt` with a tile size of 512 in the formula |
| `[lng, lat]` | The same order |
| `addSource` of type `raster` | `XyzSource`, `WmsSource` |
| `addSource` of type `geojson` with `setData` for moving points | `MovingItems.update`, for each item that changed |
| Layers of type `circle`, `symbol`, `line`, `fill` | `MovingItems`, `ShapeLayer`, `LineLayer` |
| Expressions, `setFeatureState` | Your own code that sets icons and styles |
| `queryRenderedFeatures` | `itemAt`, `itemsIn`, `shapeAt` |
| `setProjection` with a globe | `showGlobe`. More projections with `changeProjection` |
| `bearing`, `pitch`, `setTerrain`, `fill-extrusion` | None (P3, G2) |
| Own WebGL layers (`CustomLayerInterface`) | None. Use a `ShapeSymbol` or a `TileSource` |

### CesiumJS

Move only what looks straight down. If the application needs height, time or 3D models on the screen, keep Cesium for that part.

| Cesium | The AoB's GIS |
| --- | --- |
| `Viewer`, `Scene`, `Camera` | Section 5, `MapView`. No free camera |
| `Cartesian3.fromDegrees(lon, lat, height)` | `lon, lat`. Height has no place |
| Radians in `Cartographic` | Degrees everywhere |
| `Entity`, `BillboardCollection`, `PointPrimitiveCollection` | `MovingItems` |
| `SampledPositionProperty`, `Clock` | Speed and course in `update`, and a clock of your own (U5) |
| `EntityCluster` | `ItemClustering` |
| `UrlTemplateImageryProvider`, `WebMapServiceImageryProvider` | `XyzSource`, `WmsSource` |
| `CesiumTerrainProvider`, `sampleTerrain` | `DtedSource.heightAt`, from DTED only |
| `EllipsoidGeodesic` | `Geodesic` |
| `Cesium3DTileset`, `Model`, CZML | None |

### Helper libraries

| Library | Advice |
| --- | --- |
| JTS, Turf | Keep them for operations on shapes (D5) |
| PROJ, Proj4J, proj4js | `epsg` can replace them if you don't use grid files, heights or time-dependent shifts |
| mgrs.js, GeographicLib | `Mgrs`, `Geodesic` |
| milsymbol, mil-sym | `symbols` uses mil-sym itself. For milsymbol, compare the pictures with your users |
| GDAL | Keep it for converting files. It is not needed to show them |

### Products that are not listed

Carmenta, MapLink, Qt Location, QGIS, Google Maps and others: search the code for the ideas in section 2 (order of coordinates, zoom, events, threads), and
map each feature to an id in section 7. An application in C++, C# or Python can't call the library. It would have to host the browser version in a web view.

## 9. How to migrate

1. **Settle section 1.** License, platform and 3D end a project faster than any code.
2. **Count what you really use.** Most applications use a small part of their GIS.
3. **Put an interface between your application and the old GIS**, in your own words: `showTrack`, `drawZone`, `onTrackClicked`. This step is
   useful even if you don't migrate.
4. **Build a pilot** behind that interface: base map, live tracks, one drawn zone, one click. Use your own feed and your slowest computer.
5. **Move feature by feature**, and let users switch between both maps until the last one is accepted.
6. **Remove the old library**, with its natives, license keys and tile caches.

What to test, because it goes wrong without an error:

- A known place appears where it belongs, and not with longitude and latitude swapped.
- Mouse positions on a screen with 150 or 200 % scaling.
- Data across longitude 180 and near the poles.
- A feed that pauses for longer than 10 seconds.
- Every symbol code in your data: `canDraw` tells which ones can't be shown.
- Distances against the old system. A difference often means that the old one measured on a sphere or on the flat map.
- Memory and speed over a whole shift, with the real number of items.
- Credits of map providers on the screen.

## 10. Assess a migration with AI

Give this to an AI assistant that can read your code base, such as a coding agent in your repository. It reads and reports,
and changes nothing. Check first that your rules allow the assistant to see the code.

```text
Assess how much work it is to migrate this code base from its current GIS or map library to The AoB's GIS.

Read this guide completely first, and follow its section 10:
https://raw.githubusercontent.com/theaob/gis/main/docs/integration-guide.md
The source of the library is at https://github.com/theaob/gis. Check there when the guide is not clear.

Only read and report. Don't change any file. Don't write migration code.
Write the result to me in the format of section 10.4.
```

An assistant without internet access needs this file, and better the whole repository, next to your code.

### 10.1 Rules for the assistant

- Every statement about the code base names a file and a line, or the search that found nothing.
- Every statement about The AoB's GIS comes from this guide or its source. Don't assume a feature because other libraries
  have it. If you can't find it, write "None".
- Say what you didn't look at: generated code, private packages, configuration on servers, features that load at run time.
- Separate what you found from what you guess. Mark guesses with "Assumption".
- Don't give days or cost. There are no measured migrations yet that such numbers could come from. Use the sizes of 10.3.
- "Don't migrate" and "migrate only a part" are good answers if the evidence says so.

### 10.2 Steps

1. **Find the GIS.** Read the build files and lock files (`build.gradle*`, `pom.xml`, `package.json`, `*.csproj`), then the imports. List each library, its
   version, and how many files import it. Look for plugins too, because they often carry the features that are hard to replace. In web applications, also read
   the `<script>` tags and import maps of the HTML files, and folders with copied libraries: neither has to appear in `package.json`. Leave
   copied and minified libraries out of all counts. Useful searches:

   | Product | Search for |
   | --- | --- |
   | WorldWind | `gov.nasa.worldwind`, `earth.worldwind` |
   | ArcGIS | `com.esri.arcgisruntime`, `@arcgis/core`, `esri/` |
   | Luciad | `com.luciad`, `@luciad/ria`, `luciad/` |
   | Swing maps, GeoTools | `org.jxmapviewer`, `org.geotools`, `org.openstreetmap.gui.jmapviewer`, `com.bbn.openmap` |
   | Leaflet, OpenLayers | `leaflet`, `L.map`, `from "ol/`, `ol.Map` |
   | MapLibre, Mapbox, Cesium, Google | `maplibre-gl`, `mapbox-gl`, `from "cesium"`, `Cesium.`, `google.maps` |
   | Helpers | `org.locationtech.jts`, `proj4`, `@turf/`, `milsymbol`, `armyc2`, `mgrs` |

2. **Check the blockers** of section 1 one by one: platform and Java version, user interface toolkit, 3D, vector tiles, certification, license.
3. **List the features in use.** Go through all ids of section 7, and search for each one in the code. For each feature found, note its places, how many there are, and
   whether users can reach it. Don't skip an id. "Not found" is a result.
4. **Look for the hidden costs** of section 2: latitude first, zoom levels in stored settings, coordinates in stored projections, map calls from other
   threads, HTML markers, painting over the map, letter codes for symbols, knots and feet.
5. **See how well the GIS is separated.** Do its types appear in the domain code, in messages, in the database? Count the
   files outside the map code that import it.
6. **Give each feature a size** from 10.3, and a risk: low, medium or high, with the reason.
7. **Recommend** one of: migrate, migrate a part, pilot first, wait, don't migrate. For "wait", say for what.

### 10.3 Sizes

| Size | Meaning | Typical |
| --- | --- | --- |
| 0 | Nothing to do | Not used, or a helper library that stays |
| S | One call or class replaced by its counterpart, in one place | A tile layer, a distance |
| M | A new adapter or a changed way of working, in a few files | The canvas and frame loop, input, the feed with its table of ids, popups |
| L | A part of the feature must be built by you | 2525C codes, layers from Shapefiles, history tracks with styles |
| XL | The library can't do it, and there is no reasonable substitute | Tilted 3D view, encrypted charts |

- Raise the size by one if the GIS types reach into domain code in more than 10 files, or if there are no tests for the feature.
- One XL that users need every day means "don't migrate" or "migrate a part", however small the rest is.
- Add these once for every migration: build setup (S on the desktop, M for a JavaScript project), canvas, frame loop and input (M), side by side tests (M).

To turn sizes into time, let the team do the pilot of section 9, measure how long its S and M features took, and use these numbers for the rest.

### 10.4 Format of the report

```markdown
# Migration to The AoB's GIS: <name of the application>

## Answer
<Migrate | Migrate a part | Pilot first | Wait | Don't migrate>, and why, in at most three sentences.

## What is there today
| Library | Version | Files that import it | Used for |

## Blockers
| Check (section 1) | Finding | Evidence (file:line) | Blocks? (yes, no, unclear) |

## Features
| Id | Feature in this application | Evidence (file:line, count) | State (Full, Partial, None) | Replacement | Size | Risk and reason |

## Hidden costs
Findings of step 4, each with evidence.

## Total
Number of features of each size, and what drives the effort.

## Suggested order
Pilot first, then the rest, with what can go live after each step.

## Not checked, and assumptions

## Questions for the team
At most five, the most decisive one first.
```
