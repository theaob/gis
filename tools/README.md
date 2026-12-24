`projection_reference.py` prints the PROJ values that `ProjectionTest` compares with. Run it when you
add a projection. It needs `pip install pyproj`.

`epsg_register.py` makes the register of the `epsg` module and the PROJ values of its test. It needs `pip install pyproj`.
Run it with a newer pyproj to get a newer EPSG dataset.

`mgrs_reference.py` makes the GEOTRANS values of `MgrsComparisonTest`. It needs `pip install mgrs`.

`geodesic_reference.py` prints the GeographicLib values for `GeodesicTest`. It needs
`pip install geographiclib`.

`dted_sample.py` makes the DTED files of the demo from the Copernicus DEM. It needs
`pip install numpy rasterio`.

`blue_marble.sh` loads the Blue Marble tiles of the demo from NASA GIBS. It needs only `curl`.
