`projection_reference.py` prints the PROJ values that `ProjectionTest` compares with. Run it when you
add a projection. It needs `pip install pyproj`.

`epsg_register.py` makes the register of the `epsg` module and the PROJ values of its test. It needs `pip install pyproj`.
Run it with a newer pyproj to get a newer EPSG dataset.

`mgrs_reference.py` makes the GEOTRANS values of `MgrsComparisonTest`. It needs `pip install mgrs`.

`geodesic_reference.py` prints the GeographicLib values for `GeodesicTest`. It needs
`pip install geographiclib`.

`dted_sample.py` makes the detailed DTED file of the demo from the Copernicus DEM. It needs
`pip install numpy rasterio`.

`dted_world.py` makes the terrain of the whole world from the same source. It loads about 90 GB, in 8 minutes on a fast
connection, and needs `pip install numpy rasterio requests`.

`blue_marble.sh` loads the Blue Marble tiles of the demo from NASA GIBS. It needs only `curl`.

`s57_sample.py` makes the chart of a harbour that doesn't exist, for the tests of `charts` and as the example of the demo, where
it is `example.zip`. `s57_expected.py` writes what GDAL reads from a chart, which the test compares with. It needs GDAL for Python
(`apt install python3-gdal`). `s101_sample.py` makes the same chart in the format S-101,
which has to give the same result. `s57_catalogue.py` makes the names of S-57 from the tables that come with GDAL.
`s102_sample.py` makes the depth grids of the same harbour, for the example and for the tests of `raster`. It needs `pip install h5py numpy`.

`app_icons.py` makes the icon files of the desktop programs, and the one for phones, from `logo/icon.svg` and
`logo/icon-small.svg`. It needs `pip install cairosvg pillow`.
