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

print("areas:")
rings = [
    [(29, 41), (29.0001, 41), (29.0001, 41.0001), (29, 41.0001)],
    [(29, 41), (29.05, 41.01), (29.04, 41.06), (28.99, 41.03)],
    [(8, 60), (12, 60), (12, 64), (8, 64)],
    [(170, -20), (-170, -25), (-175, 10)],
    [(-60, -50), (60, -35), (100, 50), (0, 20), (-80, 40)],
    [(0, 70), (90, 75), (180, 65), (-90, 80)],
    [(0, 0), (90, 0), (0, 90)],
    [(10, 89.95), (130, 89.9), (-110, 89.97)],
    [(0, -30), (120, -30), (-120, -30)],
    [(0, 85), (179, 85), (150, 60)],
    [(20, -5), (21, 5), (22, -5)],
]
for _ in range(6):
    lon, lat, size = random.uniform(-180, 180), random.uniform(-80, 80), 10 ** random.uniform(3.5, 6.3)
    ring = []
    for k in range(random.randint(3, 8)):
        r = g.Direct(lat, lon, 45 * k, size * random.uniform(0.4, 1))
        ring.append((round(r["lon2"], 6), round(r["lat2"], 6)))
    rings.append(ring)
earth = 510065621724088.44
for ring in rings:
    polygon = g.Polygon()
    for lon, lat in ring: polygon.AddPoint(lat, lon)
    area = abs(polygon.Compute(False, True)[2])
    print(f"        {min(area, earth - area):.4f} to doubleArrayOf({', '.join(f'{float(a)}, {float(b)}' for a, b in ring)}),")
