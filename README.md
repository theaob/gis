# AoB GIS

A pure Kotlin mapping library for command and control applications, on desktop (JVM) and in the
browser (Kotlin/Wasm). This is release 0.1, the foundation: geometry, projections, file formats and
a drawing prototype that keeps 100,000 items moving while the map projection changes.

## Run the prototype

You need a JDK, version 21 or newer. Gradle downloads the rest.

| Version | Command |
| --- | --- |
| Browser (WebGL 2) | `./gradlew :prototype:wasmJsBrowserDevelopmentRun` |
| Desktop, direct OpenGL | `./gradlew :prototype-desktop:runOpenGl` |
| Desktop, Skia (the engine inside Compose) | `./gradlew :prototype-desktop:runSkia` |

Drag to move, scroll to zoom. In the browser, buttons change the projection. On the desktop, keys
1 to 4 do, and 0 shows the whole map. **Group nearby items**, or G on the desktop, turns clustering on.

To measure drawing speed, press **Run benchmark** in the browser, or add `-Pbenchmark` to a desktop
command. It takes about 30 seconds and prints a report. Run it on a computer with a real graphics
card, and keep the window visible.

## Web page

`site/index.html` is the project page, <https://theaob.github.io/gis/>. Each push to `main` publishes
it together with the browser prototype. To see it on your computer:

```
./gradlew :prototype:wasmJsBrowserDistribution
site/build.sh
python3 -m http.server -d build/site
```

## Modules

| Module | Contents | Desktop size |
| --- | --- | --- |
| `core` | Geometry in flat arrays, Web Mercator, UTM, polar stereographic | 34 KB |
| `index` | Packed Hilbert R-tree | 7 KB |
| `formats` | GeoJSON, WKB and WKT, reading and writing | 54 KB |
| `map` | View, moving items, clustering, line layers, renderer for OpenGL and WebGL | 52 KB |
| `prototype`, `prototype-desktop` | The demo programs, not part of the library | |
| `benchmarks` | Processor benchmarks, not part of the library | |

The whole browser prototype, with the Kotlin runtime, is 118 KB compressed, plus map data.

## How it works

- **Positions are longitude and latitude.** The projection belongs to the view. When it changes,
  every item and line is projected again before the next frame.
- **The graphics card moves the items.** An update stores a position and a speed. Between updates
  the shader works out where each item is, so an item without news costs nothing.
- **Coordinates go to the graphics card as 32-bit whole numbers**, accurate to about 1 cm anywhere
  in the world, so items don't shake when zoomed in.
- **One renderer, thin platforms.** The shaders and the renderer are shared. A platform only
  implements `GraphicsDevice`, about 100 lines.

## Clustering

Clustering is optional and off by default. It shows items that are close together on the screen as
one marker with their number. The ring shows how much of the group has each item colour.

```kotlin
scene.clustering = ItemClustering(keepSingle = { item -> item == selected }) // on
scene.clustering = null                                                      // off
```

- `minimumItems`, `spacingPixels` and `minimumMetresPerPixel` set when items are grouped.
- `keepSingle` names items that are always shown by themselves.
- `groupAt` finds the group under a pixel, and `items` lists what is in it.
- Items are grouped again four times per second. In between, a marker moves with its items.
- With `MeshBuilder`, for example in Skia, the app draws the markers. `SkiaMain.kt` shows how.

## Test and measure

```
./gradlew allTests                            # every test, on the JVM and in Wasm
./gradlew :benchmarks:runJvm                  # processor benchmarks on the JVM
./gradlew :benchmarks:wasmJsNodeProductionRun # the same in Wasm
```

Projections are tested against PROJ to 1 mm, and WKB and WKT against JTS.

Measured on 23 December 2026 on a 4-core cloud machine without a graphics card:

| Measure | JVM 21 | Kotlin/Wasm (V8) |
| --- | --- | --- |
| Projection change, 100,000 items and 108,000 static points, processor work | 26 ms | 70 ms |
| Processor work per frame at 60 frames per second, before the upload | 0.3 ms | 1.3 ms |
| Grouping 100,000 items once, whole world on the screen | 1.9 ms | 9.0 ms |
| GeoJSON, 0.9 MB of coastlines (compared with Spatial K 0.8.0) | 2.3 ms (4.1×) | 5.5 ms (11.5×) |
| GeoJSON, 10,000 features, 5.3 MB (compared with Spatial K 0.8.0) | 14 ms (4.7×) | 44 ms (6.1×) |
| Memory per 2D point (JTS: 45 bytes) | 16.7 bytes | |

AoB GIS reads properties only when you ask for them, which is part of its lead on features.

Frame rates on real graphics cards are not measured yet.

## Known limits of 0.1

- The API will change. Nothing is published to Maven Central.
- Polygons are drawn as outlines, without a fill.
- `MovingItems` must be updated on the thread that draws.
- If the browser resets the graphics card, the page has to be reloaded.

Coastlines: [Natural Earth](https://www.naturalearthdata.com/), public domain, through
[world-atlas](https://github.com/topojson/world-atlas).
