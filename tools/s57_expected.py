"""Reads an S-57 chart with GDAL and writes what is in it, one feature in a line, for the tests of the module charts.

Arguments: the chart (.000, with its updates beside it) and the text file to write. Needs GDAL for Python.
A line is: type | geometry | attributes | numbers. The numbers are the place of a point; count, sums of longitudes, latitudes
and depths of soundings; length in degrees and bounds of a line; area in square degrees, number of rings and bounds of an area.
"""
import math, os, sys

os.environ["OGR_S57_OPTIONS"] = "UPDATES=APPLY,SPLIT_MULTIPOINT=OFF,LNAM_REFS=OFF,RETURN_LINKAGES=OFF,LIST_AS_STRING=ON"
from osgeo import ogr

ogr.UseExceptions()
OWN = {"RCID", "PRIM", "GRUP", "OBJL", "RVER", "AGEN", "FIDN", "FIDS"}


def numbers(shape):
    if shape is None:
        return "NONE", []
    name = shape.GetGeometryName()
    if name == "POINT":
        return "POINT", [shape.GetX(), shape.GetY()]
    west, east, south, north = shape.GetEnvelope()
    if name == "MULTIPOINT":
        points = [shape.GetGeometryRef(i).GetPoint() for i in range(shape.GetGeometryCount())]
        return "SOUNDINGS", [len(points)] + [math.fsum(p[i] for p in points) for i in range(3)]
    if name in ("LINESTRING", "MULTILINESTRING"):
        return "LINE", [shape.Length(), west, south, east, north]
    if name == "POLYGON":
        return "AREA", [shape.GetArea(), shape.GetGeometryCount(), west, south, east, north]
    raise ValueError(name)


lines = []
data = ogr.Open(sys.argv[1])
for i in range(data.GetLayerCount()):
    layer = data.GetLayer(i)
    if layer.GetName() == "DSID":
        continue
    for feature in layer:
        attributes = []
        for f in range(feature.GetFieldCount()):
            field = feature.GetFieldDefnRef(f).GetName()
            if field in OWN or not feature.IsFieldSetAndNotNull(f):
                continue
            value = feature.GetFieldAsString(f)
            if value:
                attributes.append(f"{field}={value}")
        kind, values = numbers(feature.GetGeometryRef())
        lines.append("|".join([layer.GetName(), kind, ";".join(sorted(attributes)), " ".join(repr(round(v, 9)) for v in values)]))
with open(sys.argv[2], "w", encoding="utf-8") as out:
    out.write("\n".join(sorted(lines)) + "\n")
print(len(lines), "features")
