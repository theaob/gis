"""Writes the world's land at DTED level 0 for DtedPack: prototype/src/commonMain/resources/dted0.

The heights come from the Copernicus DEM with 90 m between heights. As in DTED level 0, every tenth one is
kept, and columns are further apart from latitude 50 on. Heights keep the zero level of the source, EGM2008,
which differs from that of DTED, EGM96, by less than a metre in most places. The sea has the height 0.

The first step loads about 90 GB, keeps 760 MB of them in the working folder, and goes on where it stopped.

Usage: python3 dted_world.py <working folder> <target folder>. Needs numpy, rasterio and requests.
"""
import re
import shutil
import sys
import threading
import time
import zlib
from concurrent.futures import ProcessPoolExecutor
from functools import lru_cache
from pathlib import Path

import numpy
import rasterio
import requests

SERVER = "https://copernicus-dem-90m.s3.amazonaws.com"
DEGREES = 5  # Width and height of a square.
FACTORS = 1, 4, 16  # The full detail and two smaller copies, as in DtedPack.
SQUARES_PER_FILE = 6
source, target = map(Path, sys.argv[1:])
local = threading.local()


def spacing(south):
    """Seconds between two columns of a square with this southern edge."""
    nearest = south if south >= 0 else -south - 1
    return 30 if nearest < 50 else 60 if nearest < 70 else 90 if nearest < 75 else 120 if nearest < 80 else 180


def download(name):
    """Keeps 120 rows of one degree. The last row and column belong to the neighbours in the south and east."""
    north, latitude, east, longitude = re.search(r"_([NS])(\d\d)_00_([EW])(\d\d\d)_00_DEM", name).groups()
    latitude = int(latitude) * (1 if north == "N" else -1)
    longitude = int(longitude) * (1 if east == "E" else -1)
    file = source / f"{latitude}_{longitude}.npy"
    if file.exists():
        return
    for attempt in range(6):
        try:
            if not hasattr(local, "session"):
                local.session = requests.Session()
            answer = local.session.get(f"{SERVER}/{name}/{name}.tif", timeout=60)
            answer.raise_for_status()
            break
        except requests.RequestException:
            if attempt == 5:
                raise
            time.sleep(2**attempt)
    with rasterio.MemoryFile(answer.content) as memory, memory.open() as picture:
        heights = picture.read(1)
    assert heights.shape[0] == 1200, name
    rows = heights[::10]
    # The source has other steps between its columns near the poles.
    columns = 3600 // spacing(latitude)
    place = numpy.arange(columns) * heights.shape[1] / columns
    west = place.astype(int)
    share = place - west
    rows = rows[:, west] * (1 - share) + rows[:, numpy.minimum(west + 1, heights.shape[1] - 1)] * share
    numpy.save(file, rows.round().astype("int16"))


@lru_cache(3000)
def degree(south, west):
    file = source / f"{south}_{(west + 180) % 360 - 180}.npy"
    return numpy.load(file) if file.exists() else None


def square(south, west):
    """The heights with both edges, from the north west, or None if all of them are 0."""
    columns = 3600 // spacing(south)
    result = numpy.zeros((DEGREES * 120 + 1, DEGREES * columns + 1), "int16")
    for y in range(DEGREES):
        for x in range(DEGREES + 1):
            part = degree(south + y, west + x)
            if part is None:
                continue
            top = (DEGREES - 1 - y) * 120
            width = columns if x < DEGREES else 1
            result[top:top + 120, x * columns:x * columns + width] = part[:, :width]
    # The southern edge is the first row of the next squares, which can have fewer or more columns.
    parts = [degree(south - 1, west + x) for x in range(DEGREES + 1)]
    below = 3600 // spacing(south - 1)
    edge = numpy.concatenate([numpy.zeros(below) if part is None else part[0] for part in parts])
    places = numpy.arange(result.shape[1]) * below / columns
    result[-1] = numpy.interp(places, numpy.arange(edge.size), edge).round()
    return result if result.any() else None


def smaller(heights, factor):
    """The averages that DtedFile.Reduction describes."""
    if factor == 1:
        return heights
    sums = numpy.zeros((heights.shape[0] + 1, heights.shape[1] + 1), "int64")
    sums[1:, 1:] = heights.astype("int64").cumsum(0).cumsum(1)

    def ranges(size):
        count = -(-(size - 1) // factor) + 1
        step = (size - 1) / (count - 1)
        middle = numpy.arange(count) * step
        reach = numpy.minimum(step / 2, numpy.minimum(middle, size - 1 - middle))
        return numpy.ceil(middle - reach - 1e-6).astype(int), numpy.floor(middle + reach + 1e-6).astype(int) + 1

    (top, bottom), (left, right) = ranges(heights.shape[0]), ranges(heights.shape[1])
    total = sums[bottom][:, right] - sums[top][:, right] - sums[bottom][:, left] + sums[top][:, left]
    return numpy.floor(total / numpy.outer(bottom - top, right - left) + 0.5).astype("int16")


def packed(heights):
    """Differences to the expected heights, upper bytes first. DtedPack.unpack does the opposite."""
    heights = heights.astype(int)
    expected = numpy.zeros_like(heights)
    expected[0, 1:] = heights[0, :-1]
    expected[1:, 0] = heights[:-1, 0]
    west, north, corner = heights[1:, :-1], heights[:-1, 1:], heights[:-1, :-1]
    low, high = numpy.minimum(west, north), numpy.maximum(west, north)
    expected[1:, 1:] = numpy.where(corner >= high, low, numpy.where(corner <= low, high, west + north - corner))
    difference = heights - expected
    coded = ((difference << 1) ^ (difference >> 31)).astype("uint16")
    return zlib.compress((coded >> 8).astype("uint8").tobytes() + (coded & 255).astype("uint8").tobytes(), 9)


def row(south):
    """Writes the files of one row of squares, and returns its part of the overview."""
    first = (south + 90) // DEGREES * (360 // DEGREES)
    copies = []
    for column, west in enumerate(range(-180, 180, DEGREES)):
        heights = square(south, west)
        copies.append([b"" if heights is None else packed(smaller(heights, factor)) for factor in FACTORS])
        if heights is not None:
            (target / "1" / str(first + column)).write_bytes(copies[-1][0])
    for start in range(0, len(copies), SQUARES_PER_FILE):
        parts = [copy[1] for copy in copies[start:start + SQUARES_PER_FILE]]
        if any(parts):
            (target / str(FACTORS[1]) / str((first + start) // SQUARES_PER_FILE)).write_bytes(joined(parts))
    return joined(copy[2] for copy in copies)


def joined(parts):
    return b"".join(len(part).to_bytes(4, "big") + part for part in parts)


if __name__ == "__main__":
    source.mkdir(parents=True, exist_ok=True)
    names = requests.get(f"{SERVER}/tileList.txt", timeout=60).text.split()
    with ProcessPoolExecutor(28) as pool:
        for number, _ in enumerate(pool.map(download, names, chunksize=4), 1):
            if number % 1000 == 0:
                print(f"{number} of {len(names)}", flush=True)
    shutil.rmtree(target, ignore_errors=True)
    for factor in FACTORS[:2]:
        (target / str(factor)).mkdir(parents=True, exist_ok=True)
    with ProcessPoolExecutor() as pool:
        (target / "overview").write_bytes(b"DTEDPACK1" + b"".join(pool.map(row, range(-90, 90, DEGREES))))
