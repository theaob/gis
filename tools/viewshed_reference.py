"""Writes raster/src/jvmTest/resources/viewsheds.bin, what GDAL sees on the terrain of the demo.

GDAL turns the DTED file into a map of equal distances around each observer, with bilinear mixing, and
works out the viewshed there. The test does the same with our own code.

Usage: python viewshed_reference.py. Needs numpy and rasterio, whose package contains all of GDAL.
"""
import ctypes
import glob
import os
import struct
import zlib
from pathlib import Path

import numpy
import rasterio
from rasterio.transform import Affine
from rasterio.warp import Resampling, reproject

ROOT = Path(__file__).parent.parent
TERRAIN = ROOT / "prototype/src/commonMain/resources/terrain/e007/n46.dt1"
TARGET = ROOT / "raster/src/jvmTest/resources/viewsheds.bin"

# Longitude, latitude, height of the observer and of the target, radius, and the factor for light or radar.
CASES = [
    (7.4033, 46.3467, 2.0, 0.0, 20_000.0, 7 / 6),  # on a peak of 2,858 m in the Bernese Alps
    (7.45, 46.55, 10.0, 50.0, 20_000.0, 7 / 6),  # on the slopes above the Simmental
    (7.35, 46.23, 30.0, 100.0, 20_000.0, 4 / 3),  # in the valley of the Rhone, with a radar
]
REACH = 300

gdal = ctypes.CDLL(glob.glob(os.path.join(os.path.dirname(rasterio.__file__), "../rasterio.libs/libgdal*"))[0])
gdal.GDALOpen.restype = gdal.GDALGetRasterBand.restype = gdal.GDALViewshedGenerate.restype = ctypes.c_void_p
gdal.GDALOpen.argtypes = [ctypes.c_char_p, ctypes.c_int]
gdal.GDALGetRasterBand.argtypes = [ctypes.c_void_p, ctypes.c_int]
gdal.GDALClose.argtypes = [ctypes.c_void_p]
gdal.GDALViewshedGenerate.argtypes = (
    [ctypes.c_void_p, ctypes.c_char_p, ctypes.c_char_p, ctypes.c_void_p] + [ctypes.c_double] * 9
    + [ctypes.c_int, ctypes.c_double, ctypes.c_void_p, ctypes.c_void_p, ctypes.c_int, ctypes.c_void_p])
EDGE_MODE = 2  # GVM_Edge, the default of gdal_viewshed.


def viewshed(longitude, latitude, observer, target, radius, earth):
    cell = radius / REACH
    size = 2 * REACH + 1
    edge = (REACH + 0.5) * cell
    crs = f"+proj=aeqd +lat_0={latitude} +lon_0={longitude} +datum=WGS84 +units=m"
    transform = Affine(cell, 0, -edge, 0, -cell, edge)
    heights = numpy.full((size, size), numpy.nan, "float32")
    with rasterio.open(TERRAIN) as file:
        reproject(file.read(1).astype("float32"), heights, src_transform=file.transform, src_crs="EPSG:4326",
                  dst_transform=transform, dst_crs=crs, resampling=Resampling.bilinear, dst_nodata=numpy.nan,
                  tolerance=0)
    assert not numpy.isnan(heights).any()
    with rasterio.open("/vsimem/heights.tif", "w", driver="GTiff", width=size, height=size, count=1, dtype="float32",
                       crs=crs, transform=transform) as file:
        file.write(heights, 1)
    source = gdal.GDALOpen(b"/vsimem/heights.tif", 0)
    result = gdal.GDALViewshedGenerate(
        gdal.GDALGetRasterBand(source, 1), b"GTiff", b"/vsimem/seen.tif", None, 0.0, 0.0, observer, target,
        255.0, 0.0, 0.0, -1.0, 1 / earth, EDGE_MODE, radius, None, None, 1, None)
    assert result
    gdal.GDALClose(result)
    gdal.GDALClose(source)
    with rasterio.open("/vsimem/seen.tif") as file:
        seen = file.read(1)
        # GDAL leaves out what is outside the radius.
        column, row = ~file.transform * (-edge, edge)
        whole = numpy.zeros((size, size), "uint8")
        whole[round(-row):round(-row) + file.height, round(-column):round(-column) + file.width] = seen
    return whole > 0


out = bytearray(struct.pack(">i", len(CASES)))
for case in CASES:
    seen = viewshed(*case)
    print(case, f"{seen.sum() / (numpy.pi * REACH ** 2):.1%} visible")
    packed = zlib.compress(numpy.packbits(seen).tobytes(), 9)
    out += struct.pack(">6dii", *case, REACH, len(packed)) + packed
TARGET.parent.mkdir(exist_ok=True)
TARGET.write_bytes(out)
print(len(out), "bytes")
