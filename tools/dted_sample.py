"""Writes the detailed DTED file of the demo, prototype/src/commonMain/resources/terrain/e007/n46.dt1.

It shows a part of the Alps and comes from the Copernicus DEM with 90 m between heights. Download these files
first, for latitudes 45 and 46 and longitudes 7 and 8, and name them like n46e007.tif:
https://copernicus-dem-90m.s3.amazonaws.com/Copernicus_DSM_COG_30_N46_00_E007_00_DEM/Copernicus_DSM_COG_30_N46_00_E007_00_DEM.tif

Heights keep the zero level of the source, EGM2008, which differs from that of DTED by less than a
metre here. dted_world.py makes the rest of the world.

Usage: python dted_sample.py <folder with the downloads> <target folder>. Needs numpy and rasterio.
"""
import os
import sys
from pathlib import Path

import numpy
import rasterio
import rasterio.shutil
from rasterio.transform import Affine

LONGITUDE, LATITUDE = 7, 46

source, target = map(Path, sys.argv[1:])


def read(longitude, latitude):
    with rasterio.open(source / f"n{latitude}e{longitude:03}.tif") as file:
        return file.read(1)


# 1201 x 1201 heights. A download starts at its northern edge and stops one height before the southern one, so
# the last column and row come from the neighbours to the east and south.
here = numpy.hstack([read(LONGITUDE, LATITUDE), read(LONGITUDE + 1, LATITUDE)[:, :1]])
south = numpy.hstack([read(LONGITUDE, LATITUDE - 1)[:1], read(LONGITUDE + 1, LATITUDE - 1)[:1, :1]])
heights = numpy.vstack([here, south])

# GDAL would put a second file with statistics next to it.
os.environ["GDAL_PAM_ENABLED"] = "NO"
folder = target / f"e{LONGITUDE:03}"
folder.mkdir(parents=True, exist_ok=True)
step = 1 / 1200
with rasterio.open("/vsimem/heights.tif", "w", driver="GTiff", width=1201, height=1201, count=1, dtype="int16",
                   crs="EPSG:4326",
                   transform=Affine(step, 0, LONGITUDE - step / 2, 0, -step, LATITUDE + 1 + step / 2)) as file:
    file.write(heights.round().astype("int16"), 1)
rasterio.shutil.copy("/vsimem/heights.tif", folder / f"n{LATITUDE}.dt1", driver="DTED")
