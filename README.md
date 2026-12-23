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

The items are MIL-STD-2525D symbols. Zoom in to see their labels, and drag a label to move it. In the
browser, click a symbol to switch its label off or to write a note in it. On the desktop, a right
click switches a label on or off, S switches between symbols and arrows, and L goes from the labels
that fit to all labels and to none. **Labels** does the same in the browser.

**Debug** in the browser changes the number of symbols and how often each one is updated, while the
map is running. On the desktop, `+` and `-` change the number, and `.` and `,` the update rate.

**Item list** in the browser, and the right side of the Skia window, list all items. Click any column
title to sort by that column, click again to reverse it, and drag it to move the column. **Filters** opens a drawer with a filter for each column, for
example `hos` or `> 400`, and **Columns** chooses which ones are shown. Click a row to highlight its item
on the map, or double-click it to centre the map there. Clicking a symbol on the map finds it in the list.

To measure drawing speed, press **Run benchmark** in the browser, or add `-Pbenchmark` to a desktop
command. It takes about 30 seconds and prints a report. Run it on a computer with a real graphics
card, and keep the window visible.

**Background** puts a map picture under the items, and **Open map file** shows an MBTiles or GeoTIFF
file from your computer. On the desktop, B changes the background, and `-Pfile=map.mbtiles` opens a file.

**Terrain** shows heights from DTED files as a coloured map, a gray height map or hill shading, with
the height under the pointer. It starts with a part of the Alps. **Open map file** also takes DTED
files, several at once. On the desktop, T changes the terrain, and `-Pfile=folder` opens all DTED files
in a folder.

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
| `core` | Geometry in flat arrays, Web Mercator, equirectangular, UTM, polar stereographic | 36 KB |
| `index` | Packed Hilbert R-tree | 7 KB |
| `formats` | GeoJSON, WKB and WKT, reading and writing | 54 KB |
| `map` | View, moving items, icons, labels, clustering, line and raster layers, highlights, renderer for OpenGL and WebGL | 141 KB |
| `raster` | Raster maps from tile servers, WMS, MBTiles and GeoTIFF, and heights from DTED. Optional | 187 KB |
| `symbols` | MIL-STD-2525D symbol codes and pictures. Optional | 27 KB, and 1.9 MB for mil-sym-java |
| `table` | The logic of an item list: columns, sorting, filters and selection. Optional, and needs no other module | 40 KB |
| `prototype`, `prototype-desktop` | The demo programs, not part of the library | |
| `benchmarks` | Processor benchmarks, not part of the library | |

The whole browser prototype, with the Kotlin runtime, is 208 KB compressed, plus map data. The
military symbols are another 1.5 MB compressed, which the browser loads only when an app asks for them.

## How it works

- **Positions are longitude and latitude.** The projection belongs to the view. When it changes,
  every item and line is projected again before the next frame.
- **The graphics card moves the items.** An update stores a position and a speed. Between updates
  the shader works out where each item is, so an item without news costs nothing.
- **Coordinates go to the graphics card as 32-bit whole numbers**, accurate to about 1 cm anywhere
  in the world, so items don't shake when zoomed in.
- **One renderer, thin platforms.** The shaders and the renderer are shared. A platform only
  implements `GraphicsDevice`, about 100 lines.

## Raster maps

```kotlin
scene.addRaster(RasterLayer(XyzSource("https://example.com/{z}/{x}/{y}.png", attribution = "© Example")))
scene.addRaster(RasterLayer(WmsSource("https://example.com/wms", listOf("depth")), opacity = 0.6f))

// Opening a file suspends. On the desktop it answers on another thread, so go back to the one that draws.
val file = MbTilesSource.open(FileSource(File("map.mbtiles")))   // in the browser: BlobSource
val photo = GeoTiffSource.open(FileSource(File("photo.tif")))
```

- **Pictures follow the projection.** Each tile is drawn as a mesh that is bent to the projection of
  the map. A projection change moves the tiles that are there and loads none of them again.
- **Tiles load as needed**, from the middle of the screen outwards. Until one arrives, a coarser or
  finer one fills its place. The layer keeps 256 pictures (64 MB) and forgets the oldest.
- **No extra libraries.** MBTiles and GeoTIFF are read in pure Kotlin, piece by piece, so files can be
  larger than the memory.
- GeoTIFF works with up to 8 bits per colour, uncompressed or with Deflate, LZW, PackBits or JPEG, in
  EPSG:4326, 3857, 3413, 3031, UTM and UPS. Add overviews to large files with `gdaladdo`.
- Your own source is a class with one function, `TileSource.load`.
- Show `attribution` on the map. In a browser, a server must allow other websites to use it (CORS).

## Terrain

```kotlin
val files = File("dted").walk().filter { it.extension == "dt1" }.map { DtedFile.open(FileSource(it)) }
val terrain = DtedSource(files.toList())                     // opening files suspends
val layer = RasterLayer(terrain)
scene.addRaster(layer)

terrain.heightAt(7.5, 46.5)                                  // metres above sea level, or null
terrain.style = HeightStyle.SHADING                          // or RELIEF, gray(0.0, 4000.0), or your own
layer.reload()
```

- Reads DTED levels 0, 1 and 2, piece by piece. Files of different levels can be mixed. The finest one
  that knows a height is used, and gaps stay clear or show the next coarser file.
- `heightAt` gives the heights in the file, and mixes the four nearest ones in between.
- A `HeightStyle` sets the colours for heights, and the strength and direction of the light.
  `HeightStyle.SHADING` has no colours, so it can lie over a satellite picture.
- From far away, heights are averages. Of level 2 files, only some columns are read then, so that
  many files can be shown at once.
- Checksums in the files are not verified.

## Military symbols

```kotlin
val symbols = SymbolIcons(JavaSymbolSource(), scene.icons)   // in the browser: loadSymbolSource
val fighter = SymbolCode.of(Identity.HOSTILE, SymbolSet.AIR, "110104")
items.setIcon(item, symbols.icon(fighter))
items.setIcon(other, symbols.icon(SymbolCode.parse("11031000161211000000")))
```

- Units, equipment, installations, activities and every other symbol with one position can be drawn.
  `canDraw` tells if the standard has a symbol. Lines and areas (tactical graphics) are not there yet.
- Items with the same symbol share one picture, so 100,000 of them are still drawn in one go. A map
  has room for a few thousand different pictures.
- `Amplifier` adds text around a symbol. Text that differs for every item belongs in a label.
- The pictures come from [mil-sym-java](https://github.com/missioncommand/mil-sym-java) and
  [mil-sym-ts](https://github.com/missioncommand/mil-sym-ts), Apache License 2.0. They support
  MIL-STD-2525D change 1, codes that start with 11.
- In the browser, a bundler or an import map has to provide `@armyc2.c5isr.renderer/mil-sym-ts-web`.
  `prototype/src/wasmJsMain/resources/index.html` shows how.

## Labels

Every item can have a label, joined to it by a line. The label follows its item.

```kotlin
val labels = ItemLabels(items, icons, AwtLabelFont(font))    // in the browser: CanvasLabelFont
val scene = MapScene(view, lines, items, icons, labels)

labels.set(item, "Fuel", "78%")            // adds or changes a field, at any time
labels.setEnabled(item, false)             // switches one label off

labels.startDrag(x, y)                     // pointer down: takes hold of the label there, if any
labels.dragTo(x, y)                        // pointer moves: the label stays under it
labels.endDrag()                           // pointer up

labels.formatter = LabelFormatter { item, fields, label ->      // any layout, with live values
    label.line("Track $item")
    label.line("${items.speed(item).toInt()} m/s", rgb = 0xB4CBD6)
    fields["Fuel"]?.let { label.line("Fuel $it") }
}
```

- A user can drag a label as far away as they like. It stays joined to its symbol by the line and
  follows it at the new distance. `resetPosition` puts it back, and `move` moves it from code.
- For touch, give `startDrag` a radius of about 12 pixels times the pixel ratio.
- A label that would cover another one is left out. Labels that a user has moved are always drawn.
- `avoidOverlap = false` shows the labels of all items, one above the other where they are close
  together. Labels that others cover completely cost almost nothing, so this works with 100,000 items.
- `items.resize(count)` changes the number of items, and the labels follow.
- `maxMetresPerPixel` hides labels when zoomed out.
- Letters are placed one by one, so scripts that join letters, such as Arabic, don't look right yet.
- With clustering, an item in a group has no symbol and no label. `keepSingle = labels::isMoved` keeps
  the items out of groups whose labels were moved.

## Item list

`table` decides which items a list shows and in what order. It draws nothing, so it fits any user
interface: the browser demo draws it with HTML, and the desktop demo with Swing.

```kotlin
val table = ItemTable(
    columns = listOf(
        TextColumn("name", "Name") { names[it] },
        ChoiceColumn("side", "Side", listOf("Friend", "Hostile")) { sides[it] },
        NumberColumn("speed", "Speed", " m/s") { items.speed(it).toDouble() },
    ),
    itemCount = items.capacity,
)
table.setFilter(table.column("speed"), Filter.parseRange("> 200"))
table.toggleSort(table.column("name"))
table.moveColumn(table.column("side"), 0)
table.setVisible(table.column("speed"), false)
table.refresh()                             // twice per second is enough
table.visibleColumns.map { it.text(table.item(row)) }   // only for the rows on the screen

val highlights = ItemHighlights(items, icons)
scene.highlights = highlights
val selection = ItemSelection(table) { highlights.set(it.items) }
selection.click(item, toggle = controlKey, extend = shiftKey)
scene.centerOn(selection.items, nowMillis)  // zooms out if they don't fit
```

- A column reads its values when they are needed, so the list always shows what the map shows.
- `refreshPart` does a few milliseconds of the work per frame, so that a long list never holds up the
  map. Only the first sorting by a text column can't be split. It takes about 0.2 seconds in the
  browser for 100,000 names.
- `layout` is the choice and order of the columns as text, to be saved for the next time.
- For columns that don't change by themselves, call `invalidate` after a change.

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
| The same with 100,000 labelled items, about 250 labels fit, zoomed in to a region | 3.7 ms | 4.6 ms |
| The same, whole world on the screen, about 160 labels fit | 6.0 ms | 14 ms |
| The same with the labels of all items, zoomed in to a region, about 1,900 labels in sight | 3.2 ms | 7.8 ms |
| The same with the labels of all items, whole world on the screen, about 2,100 labels in sight | 11 ms | 24 ms |
| Item list, 100,000 items sorted by a live value, twice per second | 8.3 ms | 29 ms |
| The same, also filtered down to 25,000 | 4.5 ms | 15 ms |
| Grouping 100,000 items once, whole world on the screen | 1.9 ms | 9.0 ms |
| GeoJSON, 0.9 MB of coastlines (compared with Spatial K 0.8.0) | 2.3 ms (4.1×) | 5.5 ms (11.5×) |
| GeoJSON, 10,000 features, 5.3 MB (compared with Spatial K 0.8.0) | 14 ms (4.7×) | 44 ms (6.1×) |
| Memory per 2D point (JTS: 45 bytes) | 16.7 bytes | |

AoB GIS reads properties only when you ask for them, which is part of its lead on features.

Frame rates on real graphics cards are not measured yet.

## Known limits of 0.1

- The API will change. Nothing is published to Maven Central.
- Polygons are drawn as outlines, without a fill.
- Raster maps: no GeoTIFF with 16-bit or decimal values, no WebP on the desktop, no reading of WMS
  capabilities, and no WMTS beyond servers that a tile address can describe.
- `MovingItems` must be updated on the thread that draws.
- If the browser resets the graphics card, the page has to be reloaded.

Coastlines: [Natural Earth](https://www.naturalearthdata.com/), public domain, through
[world-atlas](https://github.com/topojson/world-atlas).

Terrain of the demo: produced using Copernicus WorldDEM-90 © DLR e.V. 2010-2014 and © Airbus Defence
and Space GmbH 2014-2018 provided under COPERNICUS by the European Union and ESA; all rights reserved.
