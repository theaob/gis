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
# The parameters of EPSG:3034, Europe's grid for maps at 1:500,000 and smaller.
t("+proj=lcc +lat_0=52 +lon_0=10 +lat_1=35 +lat_2=65 +x_0=4000000 +y_0=2800000 +datum=WGS84",
  [(10.0,52.0),(29.0,41.0),(-122.4194,37.7749),(-139.0,-29.0),(159.0,89.0),(10.0,90.0)])
t("+proj=lcc +lat_0=-33 +lon_0=175 +lat_1=-23 +lat_2=-43 +datum=WGS84",[(175.0,-33.0),(-170.0,-45.0),(29.5,20.0),(151.2,-33.9)])
t("+proj=lcc +lat_0=41 +lon_0=29 +lat_1=41 +lat_2=41 +datum=WGS84",[(29.0,41.0),(44.0,37.0),(-10.0,65.0)])
for lon,lat in ((29,41),(-179,0),(-45,90),(0,-90),(100.25,-62.5)):
    t(f"+proj=aeqd +lat_0={lat} +lon_0={lon} +datum=WGS84",
      [(29.0,41.0),(29.001,41.001),(-122.4194,37.7749),(-70.5,-54.2),(179.9,-10.0)])
t("EPSG:3395",[(0.0,0.0),(29.0,41.0),(-122.4194,37.7749),(179.9,84.9),(-70.5,-54.2)])
# Gnomonic: where a ray from the centre of the earth meets the flat sheet that touches the middle of the map.
def gnomonic(lon,lat,pts):
    print("gnomonic",lon,lat)
    topo=f"+proj=topocentric +ellps=WGS84 +lon_0={lon} +lat_0={lat} +h_0=0"
    cx,cy,cz=Transformer.from_pipeline(topo).transform(0,0,0)
    f=Transformer.from_pipeline("+proj=pipeline +step +proj=unitconvert +xy_in=deg +xy_out=rad +step +proj=cart +ellps=WGS84 +step "+topo)
    for lo,la in pts:
        x,y,z=f.transform(lo,la,0); s=cz/(cz-z)
        print(f"        Case({lo!r}, {la!r}, {cx+s*(x-cx):.6f}, {cy+s*(y-cy):.6f}),")
gnomonic(29.0,41.0,[(29.0,41.0),(29.001,41.001),(-10.0,65.0),(85.0,20.0)])
gnomonic(-179.0,0.0,[(-150.0,20.0),(179.9,-10.0)])
gnomonic(-45.0,90.0,[(29.0,41.0),(179.9,60.0)])
gnomonic(100.25,-62.5,[(18.4,-34.0),(151.2,-33.9)])
