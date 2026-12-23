"""Writes GeoTiffSamples.kt, small GeoTIFF files made by GDAL for the tests of the raster module.

pip install rasterio numpy
python3 tools/geotiff_samples.py > raster/src/commonTest/kotlin/aob/gis/raster/GeoTiffSamples.kt
"""
import base64
import textwrap
import warnings

import numpy as np
import rasterio
from rasterio.enums import ColorInterp, Resampling
from rasterio.io import MemoryFile
from rasterio.transform import from_origin

warnings.filterwarnings("ignore")
WIDTH, HEIGHT = 48, 40
y, x = np.mgrid[0:HEIGHT, 0:WIDTH]
# The tests repeat this formula. The multiplications make data that hardly compresses.
RGB = np.stack([x * 5, y * 6, (x * 7919 + y * 104729) % 251]).astype("uint8")
GRAY = RGB[2]

UTM = dict(crs="EPSG:32635", transform=from_origin(500000, 4600000, 10, 10))
DEGREES = dict(crs="EPSG:4326", transform=from_origin(20, 50, 0.25, 0.25))
MERCATOR = dict(crs="EPSG:3857", transform=from_origin(3000000, 5000000, 100, 100))


def tiff(data, overviews=(), palette=None, bits=None, alpha=False, **options):
    options.setdefault("nodata", None)
    with MemoryFile() as memory:
        with memory.open(driver="GTiff", width=WIDTH, height=HEIGHT, count=len(data), dtype="uint8", **options) as file:
            if palette:
                file.write_colormap(1, palette)
            file.write(np.asarray(data, dtype="uint8"))
            if alpha:
                file.colorinterp = [ColorInterp.red, ColorInterp.green, ColorInterp.blue, ColorInterp.alpha]
            if overviews:
                file.build_overviews(overviews, Resampling.nearest)
        return memory.read()


smooth = np.stack([x * 5, y * 6, 255 - x * 5]).astype("uint8")
rgba = np.concatenate([RGB, [np.where(x < 24, 255, 0)]]).astype("uint8")
TILED = dict(tiled=True, blockxsize=16, blockysize=16)
samples = {
    "DEFLATE_TILED_UTM": tiff(RGB, [2], compress="deflate", predictor=2, **TILED, **UTM),
    "LZW_STRIP_DEGREES": tiff(RGB, compress="lzw", blockysize=HEIGHT, **DEGREES),
    "PACKBITS_PALETTE": tiff(
        [(x // 4 + y // 4) % 3], compress="packbits", palette={0: (255, 0, 0), 1: (0, 255, 0), 2: (0, 0, 255)}, **MERCATOR),
    "GRAY_NODATA_BIG_ENDIAN": tiff([GRAY], nodata=7, ENDIANNESS="BIG", BIGTIFF="YES", **MERCATOR),
    "ALPHA_PLANAR": tiff(rgba, compress="deflate", interleave="band", alpha=True, **MERCATOR),
    "ONE_BIT": tiff([(x + y) % 2], compress="lzw", nbits=1, **MERCATOR),
    "JPEG_YCBCR": tiff(smooth, compress="jpeg", photometric="ycbcr", JPEG_QUALITY=95, **TILED, **MERCATOR),
    "JPEG_RGB": tiff(smooth, compress="jpeg", photometric="rgb", JPEG_QUALITY=95, **TILED, **MERCATOR),
    "UNKNOWN_CRS": tiff([GRAY], compress="deflate", crs="EPSG:2154", transform=from_origin(0, 0, 1, 1)),
}
print("package aob.gis.raster\n\nimport kotlin.io.encoding.Base64\n")
print("/** Made by tools/geotiff_samples.py. */\ninternal object GeoTiffSamples {")
for name, data in samples.items():
    lines = textwrap.wrap(base64.b64encode(data).decode(), 110)
    print(f"    val {name} = decode(\n        \"\"\"")
    print("\n".join("        " + line for line in lines))
    print('        """,\n    )\n')
print("    private fun decode(text: String) = Base64.decode(text.filterNot { it.isWhitespace() })\n}")
