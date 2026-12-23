"""Prints the GeographicLib reference values used by GeodesicTest. Needs: pip install geographiclib"""
import random
from geographiclib.geodesic import Geodesic

random.seed(4)
g = Geodesic.WGS84
cases=[(29,41,12.5,1.0),(29,41,200,250000),(-70,-33,301,9000000),(179.9,10,90,50000),(10,89.9,0,30000),(0,0,90,10000000),(0,90,45,2000000),(25,60,270,9999999)]
for _ in range(8): cases.append((round(random.uniform(-180,180),3),round(random.uniform(-85,85),3),round(random.uniform(0,360),2),round(10**random.uniform(1,7),1)))
for lon,lat,b,d in cases:
    r=g.Direct(lat,lon,b,d)
    print(f"        doubleArrayOf({float(lon)}, {float(lat)}, {float(b)}, {float(d)}, {r['lon2']:.10f}, {r['lat2']:.10f}),")
