"""Prints the PROJ reference values used by ProjectionTest. Needs: pip install pyproj"""
from pyproj import Transformer
def t(crs,pts):
    f=Transformer.from_crs("EPSG:4326",crs,always_xy=True)
    print(crs)
    for lo,la in pts:
        x,y=f.transform(lo,la); print(f"        Case({lo!r}, {la!r}, {x:.6f}, {y:.6f}),")
t("EPSG:3857",[(0.0,0.0),(29.0,41.0),(-122.4194,37.7749),(179.9,85.0),(-70.5,-54.2)])
for crs in ("+proj=cea +lat_ts=0 +datum=WGS84","EPSG:6933"):
    t(crs,[(0.0,0.0),(29.0,41.0),(-122.4194,37.7749),(179.9,89.0),(-70.5,-54.2),(10.0,90.0)])
t("EPSG:32635",[(27.0,0.0),(29.0,41.0),(32.5,39.9),(24.1,60.2),(27.0,83.9),(7.0,45.0),(57.0,30.0)])
t("EPSG:32735",[(28.05,-26.2),(24.5,-79.5)])
t("EPSG:32661",[(0.0,90.0),(29.0,75.0),(-150.0,60.0),(100.0,10.0)])
t("EPSG:3413",[(-45.0,80.0),(29.0,70.0),(170.0,65.5)])
t("EPSG:3031",[(0.0,-71.0),(166.7,-77.85),(-60.0,-62.0)])
