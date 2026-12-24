"""Makes the references that MgrsComparisonTest reads, with GEOTRANS of the NGA. Needs: pip install mgrs"""
import gzip, os, random
import mgrs

random.seed(2)
geotrans = mgrs.MGRS()
places = [(random.uniform(-180, 180), random.uniform(-90, 90)) for _ in range(3000)]
# The irregular zones of Norway and Svalbard, both poles, and the ends of UTM.
places += [(random.uniform(-3, 15), random.uniform(55, 65)) for _ in range(300)]
places += [(random.uniform(-3, 45), random.uniform(71, 84)) for _ in range(300)]
places += [(random.uniform(-180, 180), random.choice((-1, 1)) * random.uniform(79, 90)) for _ in range(600)]
places += [(random.randrange(-174, 180, 6) + random.choice((-1e-5, 1e-5)), random.randrange(-80, 81, 8) + random.choice((-1e-5, 1e-5))) for _ in range(300)]
# GEOTRANS lets UTM go on for a metre past 80 degrees south, where the standard already has UPS.
places = [(x, y) for x, y in places if not -80.001 < y < -80]
lines = []
for longitude, latitude in places:
    longitude, latitude = round(longitude, 7), round(latitude, 7)
    digits = random.randint(0, 5)
    text = geotrans.toMGRS(latitude, longitude, MGRSPrecision=digits)
    south, west = geotrans.toLatLon(text)
    lines.append(f"{longitude:.7f} {latitude:.7f} {digits} {text} {west:.9f} {south:.9f}")
os.makedirs("core/src/jvmTest/resources", exist_ok=True)
with open("core/src/jvmTest/resources/mgrs.txt.gz", "wb") as file:
    file.write(gzip.compress(("\n".join(lines) + "\n").encode(), mtime=0))
