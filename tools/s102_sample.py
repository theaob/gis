"""Makes a small S-102 depth grid of the harbour of s57_sample.py, to test the module raster and for the example of the demo.

Needs `pip install h5py numpy`. The argument is a folder. It gets 102XX00TEST1.h5 for the example, a coarse one with the name
coarse.h5 for the test, and coarse.txt with the depths of that one as h5py reads them back, row by row from the south.
"""
import math, os, sys
import h5py, numpy as np

WEST, EAST, SOUTH = 10.0, 10.12, 50.0
LEVELS = [0, 2, 5, 10, 20, 40]
NOTHING = 1_000_000.0


def contour(level, x):
    """The latitude of a contour, as in s57_sample.py. Level 0 is the coast."""
    i = (x - WEST) / (EAST - WEST) * 60
    base = 50.062 - level * 0.0105
    return base + (0.006 - level * .0006) * math.sin(i / 7) + 0.003 / (1 + level) * math.sin(i / 2.3) + 0.0003 * level


def depth(x, y):
    # The island has land inside, and a shoal around it.
    out = math.hypot((x - 10.075) / .009, (y - 50.0215) / .0045)
    if out < 0.36:
        return NOTHING
    if out < 0.95:
        return 2 + 8 * (out - 0.36) / 0.59
    limits = [contour(level, x) for level in range(5)] + [SOUTH - 0.002]
    if y > limits[0]:
        return NOTHING
    for i in range(5):
        if y >= limits[i + 1]:
            part = (limits[i] - y) / (limits[i] - limits[i + 1])
            # Small waves of sand, which a chart doesn't show.
            wave = 0.04 * math.sin(x * 9000 + y * 14000) * math.sin(part * math.pi)
            return LEVELS[i] + (LEVELS[i + 1] - LEVELS[i]) * min(max(part + wave, 0), 1)


def save(path, step, chunks):
    columns, rows = round((EAST - WEST) / step), round(0.07 / step)
    values = np.zeros((rows, columns), dtype=[("depth", "<f4"), ("uncertainty", "<f4")])
    for row in range(rows):
        for column in range(columns):
            values["depth"][row, column] = round(depth(WEST + (column + .5) * step, SOUTH + (row + .5) * step), 1)
    values["uncertainty"] = np.where(values["depth"] < NOTHING, 0.5, NOTHING)
    with h5py.File(path, "w") as file:
        file.attrs["productSpecification"] = np.bytes_("INT.IHO.S-102.3.0.0")
        file.attrs["horizontalCRS"] = np.int32(4326)
        file.attrs["verticalDatum"] = np.uint16(23)
        file.attrs["issueDate"] = np.bytes_("20261225")
        coverage = file.create_group("BathymetryCoverage")
        coverage.attrs["dimension"] = np.uint8(2)
        grid = coverage.create_group("BathymetryCoverage.01")
        grid.attrs["gridOriginLongitude"], grid.attrs["gridOriginLatitude"] = WEST + step / 2, SOUTH + step / 2
        grid.attrs["gridSpacingLongitudinal"] = grid.attrs["gridSpacingLatitudinal"] = step
        grid.attrs["numPointsLongitudinal"], grid.attrs["numPointsLatitudinal"] = np.uint32(columns), np.uint32(rows)
        group = grid.create_group("Group_001")
        # The filters and chunks of this file cover what the reader knows.
        group.create_dataset("values", data=values, chunks=chunks, compression="gzip", compression_opts=9, shuffle=True, fletcher32=True)


if __name__ == "__main__":
    folder = sys.argv[1]
    os.makedirs(folder, exist_ok=True)
    save(os.path.join(folder, "102XX00TEST1.h5"), 0.0004, (100, 100))
    save(os.path.join(folder, "coarse.h5"), 0.0025, (12, 20))
    with h5py.File(os.path.join(folder, "coarse.h5")) as file, open(os.path.join(folder, "coarse.txt"), "w") as out:
        for row in file["BathymetryCoverage/BathymetryCoverage.01/Group_001/values"]["depth"]:
            out.write(" ".join("-" if value >= NOTHING else f"{value:.1f}" for value in row) + "\n")
