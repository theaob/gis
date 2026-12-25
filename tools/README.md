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

`app_icons.py` makes the icon files of the desktop programs, and the one for phones, from `logo/icon.svg` and
`logo/icon-small.svg`. It needs `pip install cairosvg pillow`.
