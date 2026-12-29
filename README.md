# The AoB's GIS

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="logo/logo-on-dark.svg">
  <img src="logo/logo-on-light.svg" width="378" height="80" alt="">
</picture>

A pure Kotlin mapping library for command and control applications, on desktop (JVM) and in the
browser (Kotlin/Wasm). This is release 0.1, the foundation: geometry, projections, file formats and
a drawing prototype that keeps 100,000 items moving while the map projection changes.

**Commercial and government use, military use included, need written permission first.** Other use is free. See
[License](#license).

## Run the prototype

You need a JDK, version 21 or newer. Gradle downloads the rest.

| Version | Command |
| --- | --- |
| Browser (WebGL 2) | `./gradlew :prototype:wasmJsBrowserDevelopmentRun` |
| Desktop (OpenGL 3.3) | `./gradlew :prototype-desktop:runDesktop` |

Drag to move, scroll to zoom. The toolbar has an icon for each feature. Point at an icon to see its
name, and on the desktop also its key. An icon with a small corner opens a menu. On a phone, the icons
and their names are in four menus: **Map**, **Items**, **Tools** and **Panels**. The logo at the left end opens
a window with the version, the license and links. The **projection** can also be changed with keys 1 to 9 on the desktop, and 0 shows
the whole map. **3D globe**, or W, bends the flat map into a globe, and the same button or any
projection makes it flat again. **Group nearby items**, or G on the desktop, turns clustering on.

The items are military symbols. **Military symbols** chooses between MIL-STD-2525D, NATO's APP-6D and plain arrows. Zoom in to see their labels, and drag a label to move it. In the
browser, click a symbol to switch its label off or to write a note in it. On the desktop, a right
click switches a label on or off, S goes through the two standards and arrows, H switches the heading lines,
and L goes from the labels that fit to all labels and to none. **Labels** in the toolbar does the same.

**Debug** changes the number of symbols and how often each one is updated, while the map is running. On
the desktop, `+` and `-` also change the number, and `.` and `,` the update rate.

**Item list** opens and closes the list of all items next to the map. It is closed at the start. Click any column
title to sort by that column, click again to reverse it, and drag it to move the column. **Filters** opens a drawer with a filter for each column, for
example `hos` or `> 400`, and **Columns** chooses which ones are shown. Click a row to highlight its item
on the map, or double-click it to centre the map there. Clicking a symbol on the map finds it in the list.

**Tactical graphics**, or C on the desktop, draws the lines and areas of MIL-STD-2525D or APP-6D, such as phase lines,
objectives and minefields. Search for one, click its points on the map, then change its side, name and times in the panel.
**Add examples** shows a made-up operation.

**Layers** lists everything on the map from top to bottom. Drag a layer by its dots to put it above or below
others, switch it on or off, and set its opacity. The button at the end of each line sets the zoom levels at which
the layer is shown. In the browser, the arrow keys also move a layer.

**Data from a server**, or F on the desktop, connects to a feature service (WFS). Type its address, for
example from GeoServer, and add what it offers to the map. Click a feature to see its properties. On the desktop, they
appear in the same panel, so leave it open. **Layers** tells how many features are shown. The button at the end of a layer's line
also has **Remove layer**.

**Nautical charts**, or N on the desktop, opens electronic charts in the format S-57, or S-101 of the newer S-100: files that end with `.000`, with
their updates, S-102 depth grids that end with `.h5`, or ZIP files as chart offices give them out. The desktop also takes folders, and `-Pfile=folder` opens them at the start.
**Show example** has a small made-up harbour. The charts of the United States are free at
[NOAA](https://www.charts.noaa.gov/ENCs/ENCs.shtml). Choose colours for day, dusk or night, how much is shown, and the depth that your ship
needs. Click the chart to see what is there. It is not for navigation.

**Coordinates**, or P on the desktop, shows the position under the pointer as MGRS, UTM and degrees. Type a position in any
of these ways to go there, for example `35T PF 68207 40683`, `35N 668208 4540684` or `41°00'44"N 29°00'00"E`. While the panel
is open, a right click marks a place. Search for a national grid by name or EPSG number to see positions in it as well,
type its coordinates, and show the map in its projection.

### Measure the drawing speed

Press **Run benchmark** in the browser, or M on the desktop. The same eight steps run in every
version, with 100,000 and 1 million items, and take about a minute. Run them on a computer with a real
graphics card, and keep the window in front. On the desktop, the report opens by itself and is saved in
`The AoB's GIS measurements` in your home folder. If you already have a folder `AoB GIS measurements`, from
before the new name, reports still go there. Escape stops early.

- The desktop version doesn't wait for the screen while it is measured, so a frame can take less than
  1/60 second. A browser always waits, so its times are never shorter than one refresh of the screen.
- **Ours of it** tells how much of the slowest frame was our own code. The rest is the graphics driver and
  the system.
- If a phone or a computer is slow, add `?benchmark=cause` to the address of the web page. **Run benchmark** then
  leaves out one part of the map at a time, which tells what takes the time. With `?benchmark=cause&rough`, edges are
  not smoothed either.
- `-Pbenchmark` on the desktop command measures at once, prints the report and closes. With `-Pquick` as
  well, it takes seconds and only shows that everything works.

### Run it for 8 hours

Operators leave a map open for a whole shift, so its memory must not grow. Start **The AoB's GIS 8-hour test**, next to
the desktop program, or run `./gradlew :prototype-desktop:longTest`. It opens the map in its own window and
in Edge or Chrome, and tests both at the same time.

- 100,000 military symbols get a new position every second. A simulated operator goes through the same
  two minutes again and again: moving the map, labels, drawing, tactical graphics, measuring, selecting, terrain, grouping, projections, the globe
  and the item list. At the end of each round the memory is cleaned up and measured.
- Leave both windows open and don't minimize them. Other windows may cover them. The test keeps the
  computer awake. Time in which the map could not draw does not count.
- Each map has a report in the same folder as [the drawing speed](#measure-the-drawing-speed). It is saved every two
  minutes, says itself whether the test is complete, and opens at the end.
- It lists the frames that took more than 100 ms: what the simulated operator had done just before, the time on the
  clock, and which work the time went to. For the desktop it also tells how fast the memory of the program still rises,
  and how much of it belongs to Java. The rest belongs to the graphics driver and the system.
- If the memory of the desktop program grows, start **The AoB's GIS memory comparison**. It runs the desktop test in
  three windows at once, which differ in one thing each, and saves a report for each of them. On Windows, the
  reports also tell how much memory the program has taken from the system's heaps, how much of it is unused, and
  in which kinds of blocks all of its memory lies: for sending data to the graphics card, below 1 MB, and larger.
- `-Poptions="--minutes=30 --items=5000 --only=browser"` makes the test shorter or easier, or leaves out one of the maps.
- The workflow **Long test** runs it on GitHub's machines for up to 5.5 hours, with 5,000 symbols because
  they have no graphics card.

#### Why the desktop uses OpenGL

Measured on 24 December 2026, with the first version of the desktop window: Windows 11, NVIDIA GeForce RTX 5090,
1920 x 1200 pixels, 108,174 points of coastlines and grid, one update per second for each item. Times are
milliseconds per frame, and smooth means at most 17 ms for 95% of the frames.

| Step | OpenGL, median | OpenGL, 95% within | OpenGL, slowest | Skia, median | Skia, 95% within |
| --- | --- | --- | --- | --- | --- |
| 100,000 arrows, whole world | 0.5 | 1.7 | 12.2 | 164.9 | 177.6 |
| 100,000 symbols, whole world | 0.4 | 1.5 | 73.1 | 195.8 | 207.0 |
| 100,000 symbols, moving the map, labels | 0.3 | 1.0 | 12.6 | 18.3 | 118.0 |
| 100,000 symbols, one region, all labels | 1.6 | 4.5 | 13.0 | 26.5 | 34.7 |
| 100,000 symbols, changing projection | 0.4 | 1.6 | 74.2 | 128.2 | 216.1 |
| 100,000 symbols, turning 3D globe | 0.4 | 1.6 | 21.1 | 157.0 | 186.1 |
| 1,000,000 symbols, whole world | 0.9 | 8.0 | 133.8 | 270.6 | 292.8 |
| 1,000,000 symbols, moving the map, labels | 1.6 | 14.1 | 75.9 | 183.2 | 291.3 |

OpenGL was smooth in all steps and Skia in none, so the Skia version was removed. This is one of the fastest
graphics cards. A laptop with a middle-class one has not been measured yet.

One projection change took OpenGL 54.8 ms in the median, because all items and coastlines are projected
again in one frame. The other rare slow frames are only partly explained. See **Ours of it** in a new report.

### A desktop program without a separate Java

`./gradlew :prototype-desktop:app` makes the desktop program for the system it runs on, in
`prototype-desktop/build/apps`. The workflow **Desktop programs** does it for Mac (Apple chips), Windows
and Linux, and keeps the files under Artifacts on the page of the run. They are not signed by a known developer, so Mac and
Windows ask before they start one for the first time.

**Background** puts a map picture under the items, and **Open map file** shows an MBTiles or GeoTIFF
file from your computer. **Blue Marble**, NASA's picture of the Earth, comes with the app and needs no
internet connection. A pixel of it is 4 km wide. **Satellite** loads the same picture from NASA with 500 m per pixel.
On the desktop, B also changes the background, and `-Pfile=map.mbtiles` opens a file.

**Terrain** shows heights from DTED files as a coloured map, a gray height map, hill shading, a slope map or a
map of the directions that slopes face, with the height and the slope under the pointer. **Contour lines**, or O on the
desktop, draws lines of equal height, over any of these or alone. The land of the whole world comes with the app at the spacing of DTED level 0,
about 900 m between two heights, and needs no internet connection on the desktop. A part of the Alps has 90 m. **Open map file**
also takes DTED files, several at once, and shows them on top of it. On the desktop, T also changes the terrain, and `-Pfile=folder` opens all DTED files
in a folder.

**Draw shapes** opens the drawing tools, with undo. In the browser they also have colours, and **Save**
and **Open** for GeoJSON files. On the desktop, D goes through the tools, Delete removes the selected shape, Z and Y undo and redo, and X adds examples.

While drawing or measuring, a right click or Enter finishes and keeps what you have so far, and Escape drops it.
Once nothing is unfinished, Escape puts the tool away, and so does a right click while a drawing or measuring mode is chosen.
A right click on a point of the selected shape removes that point. Tactical graphics work the same way.

**Measure** shows distances, bearings and areas next to the lines, in metric, nautical or imperial units. Click
for each point, and right-click or click the last one again to finish. Measurements stay on the map, and their points can be
dragged afterwards. On the desktop, R goes from distance to area and to changing, and the keys for drawing work
here too.

**Select items in an area** highlights items on the map and in the list. Drag a box or a circle, or click the
corners of a polygon. Shift adds to what is highlighted, and Alt takes away. On the desktop, A starts it and goes
through the kinds of area, and Enter closes a polygon.

**Line of sight** works on the terrain that is open. Click an observer and a target to find out if one can see
the other, and what is in the way. **Profile** shows the heights along a route. **Viewshed** colours the land that can be
seen around an observer. **Antenna** does the same for an antenna on the ground. A rotating one covers the whole circle, and
a fixed one a sector with a direction and a width. Both can have a lowest and a highest beam angle, which leaves a hole
above the antenna. Drag the end of the dashed line to turn a fixed antenna. Heights are in metres above the ground.

An antenna can look for up to six **target altitudes** at once, each in a colour of your choice. Every place on the map
gets the colour of the lowest altitude that is covered there, and the result lists how much is covered at each. The
altitudes are above the ground or above sea level. Above sea level, what would be inside a mountain counts as hidden.

Several antennas can be **merged** into one analysis. It shows what at least one of them covers and how much land two or more
cover, and can make the colours stronger there. It takes over the altitudes of its antennas, up to six, and all of them then look
for the same ones. If some are above the ground and others above sea level, those of the first antenna count. Merged antennas stay
in the list, where they can still be changed, moved, taken out or split up again.

Up to 20 of these analyses can be on the map at the same time, each with its own settings and colour. Click a point or a
row of the list to select one, and drag its points to move it. Delete removes the selected one. A single area also
shows in dark what is hidden, but with several of them only what is seen has a colour. **Follow the mouse** shows
a viewshed or an antenna below the mouse while it moves, coarse at first and in full detail once it rests. On the desktop,
V goes from one kind to the next, and the keys for undo work here too.

## Use it in your application

The [integration and migration guide](docs/integration-guide.md) shows how to put the library into a desktop or web application,
what replaces the parts of WorldWind, ArcGIS, Luciad, Leaflet, OpenLayers, MapLibre and Cesium, and what is missing. Its last section
has a prompt with which an AI assistant can assess how much work a migration of your code base is.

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
| `core` | Geometry in flat arrays, Web Mercator, geographic (equirectangular), Lambert cylindrical equal-area, Lambert conformal conic, azimuthal equidistant, Mercator, gnomonic, UTM, polar stereographic, Albers and other projections of national grids on any ellipsoid, datum shifts, MGRS, distances, directions and areas | 114 KB |
| `epsg` | 5,833 coordinate systems of the EPSG register with their datum shifts. Optional | 120 KB |
| `index` | Packed Hilbert R-tree | 6 KB |
| `formats` | GeoJSON, WKB and WKT, reading and writing | 43 KB |
| `map` | View, layers, moving items, icons, labels, clustering, shapes, line and raster layers, highlights, area selection, the globe, renderer for OpenGL and WebGL | 306 KB |
| `drawing` | Drawing and editing shapes by pointer, saving them as GeoJSON, and measuring. Optional | 53 KB |
| `raster` | Raster maps from tile servers, WMS, MBTiles and GeoTIFF, depth grids of S-102, heights, slopes and contour lines from DTED, elevation profiles, lines of sight, viewsheds and antenna coverage. Optional | 327 KB |
| `charts` | Nautical charts in the formats S-57 and S-101 with their updates, drawn in the manner of ship displays. Optional | 161 KB |
| `wfs` | Map data from feature services (WFS), loaded as GeoJSON for the part of the world in view. Optional | 57 KB |
| `symbols` | MIL-STD-2525D and APP-6D symbol codes, pictures and tactical graphics. Optional | 60 KB, and 1.9 MB for mil-sym-java |
| `table` | The logic of an item list: columns, sorting, filters and selection. Optional, and needs no other module | 36 KB |
| `prototype`, `prototype-desktop` | The demo programs, not part of the library | |
| `benchmarks` | Processor benchmarks, not part of the library | |

The whole browser prototype, with the Kotlin runtime, is 445 KB compressed, plus map data. The
military symbols are another 1.5 MB compressed, which the browser loads only when an app asks for them.

The JARs have no names of local variables, which only a debugger inside the library would show, and no notes for the compiler about
classes that only the library itself uses. Line numbers are there.

## How it works

- **Positions are longitude and latitude.** The projection belongs to the view. When it changes,
  every item and line is projected again before the next frame.
- **Equal areas or plain degrees.** `LambertCylindrical()` shows every area at its true size compared with the
  others. `Equirectangular` is the geographic projection, longitude and latitude as x and y.
- **Charts and true distances.** `LambertConformalConic.around(29.0, 41.0)` is a chart for the surroundings of a place,
  with standard parallels 10 degrees north and south of it. Give the parallels yourself for a national grid, for example
  `LambertConformalConic(10.0, 52.0, 35.0, 65.0, 4_000_000.0, 2_800_000.0)` for the parameters of EPSG:3034. On
  `AzimuthalEquidistant(29.0, 41.0)`, every distance and direction from that place is true, up to 15,000 km.
- **Sea charts.** On `Mercator()` (EPSG:3395), a straight line keeps the same bearing all the way, which is the course a
  ship steers. On `Gnomonic(-40.0, 45.0)`, a straight line is a great circle, the shortest way. It reaches 60 degrees
  from that place, enough for one ocean. The earth is a little flattened, so the exact shortest way can lie up to 6 km
  beside the line on a crossing of 8,700 km. Polar waters have `PolarStereographic`, and harbours UTM.
- **The graphics card moves the items.** An update stores a position and a speed. Between updates
  the shader works out where each item is, so an item without news costs nothing.
- **Coordinates go to the graphics card as 32-bit whole numbers**, accurate to about 1 cm anywhere
  in the world, so items don't shake when zoomed in.
- **One renderer, thin platforms.** The shaders and the renderer are shared. A platform only
  implements `GraphicsDevice`, about 150 lines.
- On a crowded map, with more than 50,000 items near the screen, only the ones that can be seen are
  drawn: the top item of each square a quarter of a symbol wide. The others stay in the data, the item
  list and `itemAt`. The choice is made again ten times per second, so a change can take a tenth of a
  second to appear, or a little longer with a million items.

## Coordinates

`Mgrs` and `CoordinateText` are in `core`:

```kotlin
Mgrs.format(29.0, 41.0)                  // 35T PF 68207 40683
Mgrs.format(29.0, 41.0, digits = 3)      // 35T PF 682 406, a square of 100 m
Mgrs.parse("35TPF682406").middleLatitude // also corners, size, easting and northing
CoordinateText.parse("41°N 29°E")        // reads MGRS, UTM and degrees with minutes and seconds
```

The optional `epsg` module knows the systems of the EPSG register: 5,222 projected ones, such as national grids, and 611 with
longitude and latitude.

```kotlin
val register = EpsgRegister.load()               // in a browser: EpsgRegister.read(text of epsg.txt)
val system = register.system(23035)!!            // ED50 / UTM zone 35N
val grid = system.converter(system.shiftAt(29.0, 41.0))
val (east, north) = grid.fromWgs84(29.0, 41.0)
scene.changeProjection(grid.projection)          // shows the map in it
register.search("lambert 93")                    // by name, number or datum
register.systemsAt(29.0, 41.0)                   // for a place, the most local ones first
```

- **Datum shifts.** An old datum can be hundreds of metres away from WGS 84. The converter applies the shift
  that the register gives for the place, with three, seven or ten parameters. `accuracy` is what the register promises, often 1 to
  10 m. When there is no usable shift, `isShiftKnown` is false, so tell people.
- One converter uses one shift. Where a datum has different shifts for different countries, get a converter for each place.
- GeoTIFF files in these systems open when you pass a `GeoTiffSystems` that looks them up, as the demo does in `Coordinates.fileSystem`.
- Not included: shifts from grid files (NTv2, NADCON), which reach a few centimetres, movement of the continents over time,
  heights, and 124 projected systems with rare projections, such as Krovak, Cassini and the west-orientated conic ones.
- **Terms.** The register is the property of IOGP and comes under its [terms of use](https://epsg.org/terms-of-use.html). They allow shipping it inside a product, also a commercial
  one, but not selling the data itself. The library around it has its own [license](#license). Tell your users about the terms, as `EpsgRegister.notice` does.

## Layers

```kotlin
scene.layers                                     // everything on the map, from bottom to top
scene.moveLayer(satellite, 0)                    // to the bottom
scene.moveLayer(coastlines, scene.layers.lastIndex)

satellite.opacity = 0.6f
coastlines.isVisible = false
scene.itemLayer.maxMetresPerPixel = 5_000.0      // no moving items when zoomed out further
texts.shownWith = shapes                         // hidden whenever that layer is
```

- Raster maps, lines and shapes are layers, and so are the moving items, with their heading lines, groups and labels.
- `isVisible`, `opacity`, `minMetresPerPixel` and `maxMetresPerPixel` work for each of them, at any time.
- `itemAt` and `shapeAt` find nothing in a layer that is not shown, and a raster layer that is not shown loads nothing.
- The opacity counts for the layer as a whole, so symbols that overlap don't shine through each other. While it is
  between 0 and 1, a layer other than a raster map is first drawn in a picture of its own. That costs graphics
  memory, about five times the screen. A layer that is shown in full costs nothing extra.

## 3D globe

```kotlin
scene.showGlobe(1200)                            // the flat map bends into a globe, in 1.2 seconds
scene.changeProjection(WebMercator, 1200)        // and unfolds again, into any projection
```

- **Everything stays on the map**: items, labels, groups, shapes, raster maps and terrain. Dragging turns
  the globe, and `itemAt`, `shapeAt` and the drawing tools work as before.
- **The graphics card does the bending.** It gets longitude and latitude, and a few numbers for each frame.
  Turning the globe sends no data again. The flat map has its own shaders, so it is as fast as without a globe.
- **No holes at the poles.** Web Mercator pictures, such as most street maps, end at 85 degrees. On the globe,
  their outermost pixels go on to the pole.
- The earth is a smooth ball, seen from straight above with north up. Heights and a tilted view are not there yet.
- With `MapRenderer`, the change runs by itself. If you draw in another way, call `scene.advanceGlobe` for each
  frame.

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
  EPSG:4326, 3857, 6933, 3413, 3031, UTM and UPS, and with the `epsg` module in thousands more. Add overviews to large files with `gdaladdo`.
- To ship a map inside your app, use `ResourceSource` on the desktop, for tiles in the JAR, and `XyzSource` in the
  browser, with an address relative to the page.
- Your own source is a class with one function, `TileSource.load`.
- Show `attribution` on the map. In a browser, a server must allow other websites to use it (CORS).

## Data from feature services

A Web Feature Service (WFS) sends the things on a map themselves, with their properties, and not a picture of them.

```kotlin
val service = WfsService.open("https://example.com/geoserver/wfs")   // suspends
service.types.map { it.title }                                       // what it offers

val roads = WfsLayer(service, service.type("topp:roads")!!, style = WfsLayer.style(0xF4A259))
scene.addShapes(roads.shapes)                    // a ShapeLayer like any other
roads.update(scene.view, nowMillis)              // before each frame

roads.featureAt(scene, x, y, 6f)?.properties     // what a click hits
service.features(type, Bounds(26.0, 36.0, 45.0, 42.0), limit = 100)   // without a map. Suspends
```

- **It loads what is in view.** When the map comes to rest somewhere new, the layer asks for the features there. The
  old ones stay until the answer arrives. Once it has all that the server offers, it asks for nothing more.
- A layer shows at most `limit` features, 5,000 if you don't say. `isComplete` and `matchedCount` tell if there are
  more, and a closer view loads them.
- `style` and `text` can be different for each feature. `reload` asks again, for data that changes.
- Works with versions 1.0.0, 1.1.0 and 2.0. Tested with GeoServer 2.28, MapServer 8.0 and QGIS Server 3.34. Servers
  don't agree if longitude or latitude comes first, so the library follows what each one uses and checks the answer.
- The server must offer GeoJSON. GML can't be read yet, `isReadable` tells. Features can't be changed on the server.
- `open` takes headers, for example to sign in. In a browser, the server must allow other websites to use it (CORS), and
  a page with https can only use servers with https.
- `MapView.visibleArea()` gives the longitudes and latitudes on the screen, for sources of your own.

## Nautical charts

The optional `charts` module reads electronic navigational charts in the format S-57, or S-101 of the newer S-100, and
draws them.

```kotlin
val cell = ChartCell.read(baseFile, listOf(update1, update2))      // the bytes of US5NYCDF.000, .001 and .002
cell.features.filter { it.type == "WRECKS" }.map { it.number("VALSOU") }    // without a map

val charts = ChartLayer(AwtLabelFont(font), pixelScale)      // in the browser: CanvasLabelFont
charts.cells = listOf(cell)
charts.settings = ChartSettings(ChartPalette.DUSK, ChartDetail.STANDARD, safetyDepth = 8.0, shallowDepth = 4.0)
scene.addShapes(charts.shapes, 0)                // a ShapeLayer like any other, here under the rest
charts.update(scene.view, nowMillis)             // before each frame

charts.featuresAt(scene, x, y, 8f).map { ChartNames.type(it.feature.type) }     // what a click hits
```

- **It follows S-52, the standard for ship displays, in a simpler form**: the same colours of the water around the safety
  depth, a bold safety contour, and dangers that stand out where the ship can go. The symbols are our own drawings.
- **Many charts at once.** A more detailed chart lies above the others. Each is shown when the map is close enough for it, and as a
  frame before that. Where symbols or soundings crowd, the most important ones stay, and of soundings the least depth.
- The work is divided over many frames, so the map goes on moving while charts are drawn.
- Tested with 60 charts of NOAA: all 48,000 objects are the same as GDAL reads them, updates included.
- **S-101 looks and reads the same.** Its features get the short names of S-57, and what S-57 doesn't have keeps its name, such as
  `MooringArea`. The rules of S-101 for drawing are not used: the look is that of S-57. Tried with
  charts of Saint-Malo from SHOM, which has the same ones in both formats.
- **Depth grids of S-102** are in the module `raster`, because they are pictures and not lines. `DepthGrid` reads the HDF5 files,
  and `DepthSource` shows them. When the map is zoomed out, each pixel has the least depth in it. Tried with 10 files of NOAA and
  SHOM: number, sum, least and greatest depth are the same as with h5py. Of S-100, nothing else can be read.
- It can't read encrypted charts (S-63), and it doesn't show how good the positions are or which objects belong together.
- **Not for navigation.** It doesn't replace an approved system.

```kotlin
val depths = DepthSource(listOf(DepthGrid.open(FileSource(File("102US005AK2JY262257.h5")))))
depths.depthAt(-135.33, 57.05)                                   // metres, or null where nothing was measured
scene.addRaster(RasterLayer(depths))

// Under a chart, in its colours. The chart leaves out its own water there.
depths.style = DepthSource.bands(charts.settings.waterColors)
charts.settings = charts.settings.copy(measuredAreas = depths.grids.map { it.bounds })
```

Where such a grid has gaps, the map below shows. The demo puts a second `ChartLayer` under the grid, so the chart fills them.

`ShapeLayer.marks` puts such symbols, texts and short lines on any map. They keep their size on the screen.

## Terrain

```kotlin
val files = File("dted").walk().filter { it.extension == "dt1" }.map { DtedFile.open(FileSource(it)) }
val terrain = DtedSource(files.toList())                     // opening files suspends
val layer = RasterLayer(terrain)
scene.addRaster(layer)

terrain.heightAt(7.5, 46.5)                                  // metres above sea level, or null
terrain.slopeAt(7.5, 46.5)                                   // degrees, percent and the direction it faces
terrain.style = SlopeStyle.STEEPNESS                         // or HeightStyle.RELIEF, SHADING, gray(0.0, 4000.0),
layer.reload()                                               // AspectStyle.DIRECTIONS, or your own

val contours = ContourLayer(terrain, AwtLabelFont(font))     // in the browser: CanvasLabelFont
scene.addShapes(contours.shapes)
contours.interval = 50.0                                     // null, the default, follows the zoom
contours.update(scene.view, nowMillis)                       // before each frame
terrain.contours(Bounds(7.0, 46.0, 8.0, 47.0), 100.0)        // the lines without a map. Suspends
```

- Reads DTED levels 0, 1 and 2, piece by piece. Files of different levels can be mixed. The finest one
  that knows a height is used, and gaps stay clear or show the next coarser file.
- `heightAt` gives the heights in the file, and mixes the four nearest ones in between.
- A `HeightStyle` sets the colours for heights, and the strength and direction of the light.
  `HeightStyle.SHADING` has no colours, so it can lie over a satellite picture.
- A `SlopeStyle` has a colour for each range of slopes in degrees, and an `AspectStyle` one for each direction.
  Ranges without a colour stay clear, for example to mark only what is too steep for a vehicle.
- Slopes are measured between neighbouring heights of the file, 90 m apart in level 1, so smaller cliffs look
  gentler than they are. On the map, zoomed out, they are measured between averages, which are gentler still.
  `slopeAt` always uses the finest file.
- **Contour lines are shapes**, made for what is on the screen when the map comes to rest. They stay sharp and follow the
  projection. Every fifth one is thicker and has its height on it. Lines that would lie too close together
  are left out, and `shownInterval` tells what is drawn.
- From far away, heights are averages. Of level 2 files, only some columns are read then, so that
  many files can be shown at once.
- **`DtedPack` holds the whole world** at level 0 in 165 MB of small files, about a third of the size of the DTED files. The library
  does not contain them: `tools/dted_world.py` makes them, and an app that wants them brings them along. Only the
  files for the places in view are loaded, 1 MB for the whole world and up to 0.5 MB for each square of 5 degrees up close.
  `DtedSource(files + DtedPack.open { path -> ... }.files)` puts finer files on top. The sea has the height 0, and
  `isSeaClear` lets the map below show through there.
- Checksums in the files are not verified.

### Elevation profiles, lines of sight and viewsheds

```kotlin
val profile = TerrainProfile.of(terrain, doubleArrayOf(7.5, 46.5, 7.9, 46.6))    // suspends, as do all of these
profile.heights                                              // also distances, range, climb and descent
val line = profile.lineOfSight(observerHeight = 2.0, targetHeight = 10.0)
line.sight                                                   // VISIBLE, HIDDEN or UNKNOWN
line.neededHeight                                            // metres above the ground to be seen

val viewshed = Viewshed.of(terrain, 7.5, 46.5, observerHeight = 2.0, radius = 20_000.0)!!
viewshed.sight(7.6, 46.55, targetHeight = 10.0)
viewshed.area(Sight.VISIBLE, targetHeight = 10.0)            // square metres
scene.addRaster(RasterLayer(viewshed.picture(targetHeight = 10.0)))

// What an antenna covers: any viewshed, limited to its beam
val radar = Viewshed.of(terrain, 7.5, 46.5, observerHeight = 10.0, radius = 50_000.0, Refraction.RADAR)!!
val rotating = radar.within(AntennaBeam.rotating(lowest = 0.0, highest = 40.0))
val fixed = radar.within(AntennaBeam.fixed(bearing = 120.0, width = 60.0))
fixed.area(Sight.VISIBLE, targetHeight = 300.0)

// Several altitudes in one picture, here above sea level. Each place has the colour of the lowest one covered.
val altitudes = listOf(ViewshedTarget(3_000.0, 0xFFE14D), ViewshedTarget(5_000.0, 0x5C8DFF))
scene.addRaster(RasterLayer(rotating.picture(altitudes, HeightReference.SEA)))

// Several of them as one: what at least one covers, what two or more cover, and one picture
val joint = JointViewshed(listOf(rotating, fixed))
val area = joint.area(targetHeight = 300.0)
println("${area.seenByAtLeast(1)} of ${area.total} square metres, ${area.seenByAtLeast(2)} by both")
scene.addRaster(RasterLayer(joint.picture(altitudes, HeightReference.SEA, showsOverlap = true)))

// A coarse one at once, for example while the observer follows the mouse
Viewshed.of(terrain, 7.5, 46.5, observerHeight = 10.0, radius = 20_000.0, maxCells = 150)
```

- The curve of the earth counts, and so does the air, which bends light and radar around it.
  `Refraction.LIGHT` uses the same number as GDAL, `Refraction.RADAR` the usual 4/3 of the earth's radius.
- A viewshed keeps the height that is needed at each place. A new target height needs no new calculation.
- `within` only limits what is known already, so turning an antenna needs no new calculation either. Beside the beam
  the answer is `UNKNOWN`, as outside the radius. Above and below the beam it is `HIDDEN`.
- `JointViewshed` only looks at finished viewsheds, so when one antenna moves, the others need no new calculation. Its areas are
  estimates from a grid of places.
- An `AntennaBeam` has sharp edges. Power, gain, side lobes and reflections don't count, so this is what an antenna can
  see and not how strong the signal is.
- Compared with GDAL 3.12 at three places in the Alps, with a radius of 20 km on level 1 terrain, 98.7 to 99.8 %
  of all places get the same answer. Lines of sight worked out one by one agree with 98.5 to 99.9 %.
  The differences lie on the edges between visible and hidden.
- Up to 1,500 heights in each direction, every height in the file counts. With a larger radius they are averaged,
  so narrow ridges get lower. The largest radius is 500 km.
- Where a height is missing, the answer is `UNKNOWN`, unless the known land hides the place already.
- DTED has the heights of the land, so buildings and trees count only as far as the files contain them.

## Shapes

```kotlin
val shapes = ShapeLayer(AwtLabelFont(font))      // in the browser: CanvasLabelFont
scene.addShapes(shapes)

val circle = Shape(EllipseForm(29.0, 41.0, 50_000.0), text = "No fly zone")
val id = shapes.add(circle)
shapes[id] = circle.copy(style = ShapeStyle(lineRgb = 0xFF7A6B, dash = LineDash.DASHED, fillPattern = FillPattern.DIAGONAL))
scene.shapeAt(x, y)                              // the shape under a pixel
```

- There are points, lines, polygons with holes, rectangles, circles and ellipses, sectors, and corridors.
  Lines can have arrowheads, follow the shortest way over the globe (`greatCircle`), and be dashed or
  dotted. Areas have a colour, an opacity and a pattern. Every shape can have a text.
- **Shapes follow the projection.** They are kept in degrees and metres, so a circle keeps its radius on
  the ground in every projection, also across longitude 180 and around a pole.
- All shapes of a layer are drawn in one go, in the order of the list. `move` changes the order.

The `drawing` module lets the user draw them:

```kotlin
val editor = ShapeEditor(scene, shapes)
editor.tool = DrawingTool.POLYGON
if (!editor.pointerDown(x, y)) moveTheMap()      // also pointerMove and pointerUp, in pixels
editor.undo()

val text = ShapeJson.write(shapes.ids.mapNotNull { shapes[it] })
ShapeJson.read(text).forEach(editor::add)
```

- Click or drag to draw. A selected shape has handles to move, resize and turn it, and to add points.
- Files are GeoJSON with the simplestyle colours. Other programs show circles, sectors and corridors
  too, as polygons, and The AoB's GIS reads them back as what they were.

## Measuring

```kotlin
Geodesic.between(29.0, 41.0, 32.9, 39.9).distance            // metres, and bearing in degrees
Geodesic.area(doubleArrayOf(29.0, 41.0, 32.9, 39.9, 27.1, 38.4))   // square metres
Measurement.of(shape.form).length                            // of any shape, also legs and area

val measuring = MeasureTool(scene, AwtLabelFont(font))       // in the browser: CanvasLabelFont
measuring.editor.tool = DrawingTool.POLYGON                  // LINE for distances, SELECT to change
measuring.units = MeasureUnits.NAUTICAL
measuring.update()                                           // before each frame
```

- **The projection makes no difference.** Everything is worked out on the WGS 84 ellipsoid, along the
  shortest way over the earth, and tested against GeographicLib. Distances are right to a millimetre, and areas
  to about a square metre or a billionth, whichever is more. Between places on nearly opposite sides of the
  earth, a distance is only right to 0.6 %.
- A bearing is the direction at the start of a line, clockwise from true north. On a long line it changes on the way.
- Heights don't count: a distance over mountains is as long as over the sea.
- An outline that crosses itself has no area. Of the two parts of the earth that an outline divides, the smaller one counts.
- `MeasureTool` uses a `ShapeEditor`, so it gets the pointer, undo and the handles in the same way as drawing.

## Military symbols

```kotlin
val symbols = SymbolIcons(JavaSymbolSource(), scene.icons)   // in the browser: loadSymbolSource
val fighter = SymbolCode.of(Identity.HOSTILE, SymbolSet.AIR, "110104")
items.setIcon(item, symbols.icon(fighter))
items.setIcon(other, symbols.icon(SymbolCode.parse("11031000161211000000")))

// APP-6D, the standard of NATO
val rifleman = SymbolCode.of(Identity.FRIEND, SymbolSet.DISMOUNTED_INDIVIDUAL, "110301", standard = SymbolStandard.APP_6D)
```

- The first two digits of a code tell its standard: 11 is MIL-STD-2525D change 1, and 10 is APP-6D. Symbols of both can be
  on one map. The first edition of MIL-STD-2525D also used 10, and such codes are drawn as APP-6D.
- The two share most codes. Only APP-6D has individuals on foot and tasks such as Envelop, Pursue and Infiltrate. What
  the renderer has only for MIL-STD-2525D are cyberspace, signals intelligence and ice and sea charts.

- Units, equipment, installations, activities and every other symbol with one position can be drawn.
  `canDraw` tells if the standard has a symbol. Lines and areas are [tactical graphics](#tactical-graphics).
- Items with the same symbol share one picture, so 100,000 of them are still drawn in one go. A map
  has room for a few thousand different pictures.
- `Amplifier` adds text around a symbol. Text that differs for every item belongs in a label.
- The pictures come from [mil-sym-java](https://github.com/missioncommand/mil-sym-java) and
  [mil-sym-ts](https://github.com/missioncommand/mil-sym-ts), Apache License 2.0. They
  include later proposals for APP-6D, so some symbols are not in the published edition.
- In the browser, a bundler or an import map has to provide `@armyc2.c5isr.renderer/mil-sym-ts-web`.
  `prototype/src/wasmJsMain/resources/index.html` shows how.

### Tactical graphics

```kotlin
val source = JavaSymbolSource()                  // in the browser: loadSymbolSource
val phaseLine = source.graphicTypes().first { it.name == "Phase Line" }
val iron = TacticalGraphic(phaseLine.code(Identity.FRIEND), mapOf(Amplifier.UNIQUE_DESIGNATION to "IRON"), source)
shapes.add(Shape(LineForm(points), ShapeStyle(0x80E0FF), symbol = iron))

editor.symbol = iron                             // or let the user draw it
ShapeJson.read(text) { TacticalGraphic.of(it, source) }
```

- A tactical graphic is a [shape](#shapes) with a `symbol`. It is drawn, changed, saved and undone like any other shape,
  in every projection and on the globe.
- `graphicTypes()` has all 265 lines and areas of the control measures in MIL-STD-2525D, and
  `graphicTypes(SymbolStandard.APP_6D)` the 294 in APP-6D. Each knows how many points it needs, which
  texts it can have, and a hint for the user. Weather graphics are not there.
- Teeth, arrowheads and texts keep their size on the screen, so a graphic is drawn again when the zoom has settled. Far away,
  names disappear first, and then only the outline is left.
- Radii and widths are in metres on the ground, and come from the form of the shape. Altitudes are given in metres
  and shown in feet, as the standard asks.
- Anything can be a symbol: `ShapeSymbol` draws lines, texts and pictures on a flat sheet of pixels.

### Heading lines

`scene.headings = HeadingLines()` draws an arrow from every moving item in its direction of travel, the
direction of movement of the standard. The graphics card does the work, from the course and speed that
the item already has. `null`, the default, switches them off. The arrow starts at the edge of the
symbol for land units too, where the standard bends it down from the bottom of the frame.

## Labels

Every item can have a label, joined to it by a line. The label follows its item.

```kotlin
val labels = ItemLabels(items, icons, AwtLabelFont(font))    // in the browser: CanvasLabelFont
val scene = MapScene(view, lines, items, icons, labels)

labels.set(item, "Fuel", "78%")            // adds or changes a field, at any time
labels.setEnabled(item, false)             // switches one label off

labels.startDrag(x, y)                     // pointer down: takes hold of the label there, if any
labels.dragTo(x, y)                        // pointer moves: the label stays under it
labels.endDrag(nowMillis)                  // pointer up: a double click puts the label back

labels.formatter = LabelFormatter { item, fields, label ->      // any layout, with live values
    label.line("Track $item")
    label.line("${items.speed(item).toInt()} m/s", rgb = 0xB4CBD6)
    fields["Fuel"]?.let { label.line("Fuel $it") }
}
```

- A user can drag a label as far away as they like. It stays joined to its symbol by the line and
  follows it at the new distance. A double click or `resetPosition` puts it back, and `move` moves it from code.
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

## Selecting items in an area

```kotlin
val selector = AreaSelector(scene, pixelRatio, onArea = { area ->
    selection.pick(scene.itemsIn(area, nowMillis), PickMode.ADD)   // or REPLACE, or REMOVE
})
scene.areaSelector = selector                    // draws the outline
selector.tool = AreaTool.POLYGON                 // or BOX, or CIRCLE
if (!selector.pointerDown(x, y)) moveTheMap()    // also pointerMove and pointerUp, in pixels
```

- An area belongs to the screen, so a box selects what the user sees in it, in every projection and on the
  globe. The far side of the globe is left out.
- An item counts if the middle of its symbol is inside. Items in a group, or hidden under others, count too.
- The map can be moved and zoomed between two corners of a polygon. Another projection drops the polygon.
- `itemsIn` also works without the tool, with a `ScreenBox`, `ScreenCircle` or `ScreenPolygon` of your own.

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
- With `MeshBuilder`, for other drawing libraries, the app draws the markers itself.

## Test and measure

```
./gradlew allTests                            # every test, on the JVM and in Wasm
./gradlew :benchmarks:runJvm                  # processor benchmarks on the JVM
./gradlew :benchmarks:wasmJsNodeProductionRun # the same in Wasm
./gradlew :benchmarks:runJvm --args=--worldwind # only the comparison with WorldWind Kotlin
./gradlew checkSizes                          # fails when the library or the web demo gets too large
```

Projections are tested against PROJ to 1 mm (the gnomonic one against its view from the centre of the earth), also all 5,222 systems of the `epsg` module and 790 datum shifts, MGRS against GEOTRANS, and WKB and WKT against JTS.

Measured on 23 December 2026 on a 4-core cloud machine without a graphics card:

| Measure | JVM 21 | Kotlin/Wasm (V8) |
| --- | --- | --- |
| Projection change, 100,000 items and 108,000 static points, processor work | 26 ms | 70 ms |
| Processor work per frame at 60 frames per second, before the upload | 0.3 ms | 1.3 ms |
| The same with 100,000 labelled items, about 250 labels fit, zoomed in to a region | 3.7 ms | 4.6 ms |
| The same, whole world on the screen, about 160 labels fit | 6.0 ms | 14 ms |
| The same with the labels of all items, zoomed in to a region, about 1,900 labels in sight | 3.2 ms | 7.8 ms |
| The same with the labels of all items, whole world on the screen, about 2,100 labels in sight | 11 ms | 24 ms |
| A million items, each with one update per second, whole world on the screen, no labels | 11 ms | 22 ms |
| The same with labels where they fit | 22 ms | 42 ms |
| The same with the labels of all items | 22 ms | 49 ms |
| Item list, 100,000 items sorted by a live value, twice per second | 8.3 ms | 29 ms |
| The same, also filtered down to 25,000 | 4.5 ms | 15 ms |
| Grouping 100,000 items once, whole world on the screen | 1.9 ms | 9.0 ms |
| Selecting with a box among 100,000 items, flat map / 3D globe (24 December) | 1.3 / 5.7 ms | 3.0 / 6.4 ms |
| The same with a polygon of 20 corners | 3.3 / 7.7 ms | 6.1 / 10.0 ms |
| Viewshed, 20 km around an observer, DTED level 2, 3.6 million heights (24 December) | 230 ms | 550 ms |
| The same with `maxCells = 150`, as below the moving mouse (25 December) | 10 ms | 19 ms |
| GeoJSON, 0.9 MB of coastlines (compared with Spatial K 0.8.0) | 2.9 ms (3.3×) | 4.9 ms (12.6×) |
| GeoJSON, 10,000 features, 5.3 MB (compared with Spatial K 0.8.0) | 14 ms (4.8×) | 43 ms (6.5×) |
| Projection change, 10,000 shapes, Web Mercator / UTM / polar | 135 / 100 / 202 ms | 343 / 185 / 503 ms |
| Changing one of 10,000 shapes, before the upload | 0.1 ms | 0.3 ms |
| Finding the shape under the pointer among 10,000 | 0.2 ms | 0.2 ms |
| Filling a polygon with 100,000 points | 34 ms | 52 ms |
| Memory per 2D point (JTS: 45 bytes) | 16.7 bytes | |

The two GeoJSON rows were measured again on 24 December 2026. The coastlines vary a lot between runs on
the JVM, from 2.4× to 3.4×.

The AoB's GIS reads properties only when you ask for them, which is part of its lead on features.

Compared with WorldWind Kotlin 2.2.1, processor work per frame on JVM 21, measured on 24 December 2026 on
the same kind of machine. Items are plain squares or arrows without labels, and 1 in 60 gets a new position
in each frame:

| Items | The AoB's GIS | WorldWind Kotlin |
| --- | --- | --- |
| 10,000, flat map | 0.11 ms | 3.8 ms, 10,600 drawing commands |
| 10,000, 3D globe | 0.16 ms | 2.6 ms, 6,272 drawing commands |
| 100,000, flat map | 0.22 ms | 62.8 ms, 105,600 drawing commands |
| 100,000, 3D globe | 0.33 ms | 58.1 ms, 62,343 drawing commands |

WorldWind gives each item its own drawing command. Neither the graphics driver nor the graphics card is in
these numbers. WorldWind is a full 3D globe with terrain and tilted views, which The AoB's GIS does not have.

On a Mac mini with an Apple M4, the browser version draws a million moving items in 4.6 ms per frame,
with the whole world in view, military symbols and one update per second for each item. With heading
lines it takes 8.3 ms, and with the labels of all items as well, 15 ms. These are averages at 1920 x 1032
pixels, measured on 24 December 2026 with up to two frames under way at once. One frame alone takes
longer from its start until it is finished: about 16 ms, or 22 ms with heading lines.

## Releases

The programs of each version are on the [releases page](https://github.com/theaob/gis/releases). To publish a new version, add
its number and commit to `releases/versions.txt` and its notes as `releases/0.4.0.md`. Merging that to `main` publishes it. What the programs contain from others is in [THIRD-PARTY-NOTICES.txt](THIRD-PARTY-NOTICES.txt).

## Known limits of 0.1

- The API will change. Nothing is published to Maven Central.
- `LineLayer` draws polygons as outlines. Use a `ShapeLayer` to fill them.
- Shapes: an outline that crosses itself has no defined fill, a radius is at most 10,000 km, and thick
  see-through lines overlap a little at sharp corners of shapes as large as a continent.
- Raster maps: no GeoTIFF with 16-bit or decimal values, no WebP on the desktop, no reading of WMS
  capabilities, and no WMTS beyond servers that a tile address can describe.
- WFS: only GeoJSON, no GML, and no filters by property.
- `MovingItems` must be updated on the thread that draws.
- If the browser resets the graphics card, the page has to be reloaded.

Coastlines: [Natural Earth](https://www.naturalearthdata.com/), public domain, through
[world-atlas](https://github.com/topojson/world-atlas).

Coordinate systems: extracts of the EPSG Geodetic Parameter Dataset, version 12.029, owned by the International Association of
Oil & Gas Producers (IOGP), under its [terms of use](https://epsg.org/terms-of-use.html).

Terrain of the demo: produced using Copernicus WorldDEM-90 © DLR e.V. 2010-2014 and © Airbus Defence
and Space GmbH 2014-2018 provided under COPERNICUS by the European Union and ESA; all rights reserved. Every tenth height of the source is kept, as in DTED level 0. The
data is not from original DTED files, and heights refer to EGM2008 where DTED uses EGM96.

## License

The AoB's GIS is under its own [noncommercial license](LICENSE.md). The source is public, but it is not open source.

- **Free:** personal use, study, teaching, academic research and charity work.
- **Permission needed first:** any use by or for a company, and any use by or for a government body, such as a ministry, an agency, armed
  forces or police. Trials and work by contractors count too.
- **To ask,** open a [permission request](https://github.com/theaob/gis/issues/new?template=permission.yml). Requests are public.

Parts that come from others keep their own terms: the method of `Triangulator` (Mapbox, ISC), the constants in `Trigonometry.kt` (Sun
Microsystems), the names in `S57Names.kt` (GDAL, MIT), the EPSG register, the map data and pictures named above, and the
libraries that the build downloads.
