"""Writes the DTED files of the demo, prototype/src/commonMain/resources/terrain.

They show the Alps and come from the Copernicus DEM with 90 m between heights. Download these files
first, for latitudes 45 to 48 and longitudes 6 to 12, and name them like n46e007.tif:
https://copernicus-dem-90m.s3.amazonaws.com/Copernicus_DSM_COG_30_N46_00_E007_00_DEM/Copernicus_DSM_COG_30_N46_00_E007_00_DEM.tif

Heights keep the zero level of the source, EGM2008, which differs from that of DTED by less than a
metre here.

Usage: python dted_sample.py <folder with the downloads> <target folder>. Needs numpy and rasterio.
"""
import os
import sys
from pathlib import Path

import numpy
import rasterio
import rasterio.shutil
from rasterio.transform import Affine

WEST, SOUTH, COLUMNS, ROWS = 6, 45, 6, 3
DETAILED = [(7, 46)]  # Also written as level 1.

source, target = map(Path, sys.argv[1:])


def read(longitude, latitude):
    with rasterio.open(source / f"n{latitude}e{longitude:03}.tif") as file:
        return file.read(1)


def cell(longitude, latitude):
    """1201 x 1201 heights. The last column and row come from the neighbours to the east and south."""
    # A file starts at its northern edge and stops one height before the southern one.
    here = numpy.hstack([read(longitude, latitude), read(longitude + 1, latitude)[:, :1]])
    if latitude == SOUTH:
        return numpy.vstack([here, here[-1:]])
    south = numpy.hstack([read(longitude, latitude - 1)[:1], read(longitude + 1, latitude - 1)[:1, :1]])
    return numpy.vstack([here, south])


def write(heights, longitude, latitude, level):
    folder = target / f"e{longitude:03}"
    folder.mkdir(parents=True, exist_ok=True)
    step = 1 / (heights.shape[0] - 1)
    with rasterio.open("/vsimem/heights.tif", "w", driver="GTiff", width=heights.shape[1], height=heights.shape[0],
                       count=1, dtype="int16", crs="EPSG:4326",
                       transform=Affine(step, 0, longitude - step / 2, 0, -step, latitude + 1 + step / 2)) as file:
        file.write(heights.round().astype("int16"), 1)
    rasterio.shutil.copy("/vsimem/heights.tif", folder / f"n{latitude}.dt{level}", driver="DTED")


# GDAL would put a second file with statistics next to each one.
os.environ["GDAL_PAM_ENABLED"] = "NO"
for longitude in range(WEST, WEST + COLUMNS):
    for latitude in range(SOUTH, SOUTH + ROWS):
        heights = cell(longitude, latitude)
        write(heights[::10, ::10], longitude, latitude, 0)
        if (longitude, latitude) in DETAILED:
            write(heights, longitude, latitude, 1)
