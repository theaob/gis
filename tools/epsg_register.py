"""Makes epsg/src/commonMain/resources/epsg.txt and the PROJ values that ProjComparisonTest compares it with.

Needs: pip install pyproj. Its proj.db holds a copy of the EPSG Dataset. Run it from the root of the repository.
The terms of use of the dataset allow what this does to it: leaving parts out, other units, and other signs for the
rotations of a coordinate frame transformation.
"""
import gzip, math, os, random, re, sqlite3, sys, warnings
import pyproj
from pyproj import CRS, Transformer

warnings.filterwarnings("ignore")
db = sqlite3.connect(os.path.join(pyproj.datadir.get_data_dir(), "proj.db"))
db.row_factory = sqlite3.Row
rows = lambda sql: db.execute(sql).fetchall()
meta = {r[0]: r[1] for r in rows("select key, value from metadata")}
units = {r["code"]: r["conv_factor"] for r in rows("select * from unit_of_measure where auth_name='EPSG'")}


def metres(value, unit):
    return value * units[unit]


def degrees(value, unit):
    if unit == 9110:  # DDD.MMSSsss
        text = f"{abs(value):.12f}"
        whole, part = text.split(".")
        result = int(whole) + int(part[:2]) / 60 + float(part[2:4] + "." + part[4:]) / 3600
        return math.copysign(result, value)
    if unit == 9102 or unit == 9122:
        return value
    if unit == 9105:  # Grads
        return value * 0.9
    return math.degrees(value * units[unit])


def number(value):
    value = float(value)
    text = repr(round(value, 13)) if abs(value) < 1e3 else repr(value)
    if "e" in text:
        text = f"{value:.15f}".rstrip("0")
    return text[:-2] if text.endswith(".0") else text.rstrip(".") or "0"


def area_of(table, code):
    found = rows(f"""select west_lon w, south_lat s, east_lon e, north_lat n from usage u join extent x
        on x.auth_name = u.extent_auth_name and x.code = u.extent_code
        where object_table_name = '{table}' and object_auth_name = 'EPSG' and object_code = {code}""")
    found = [r for r in found if r["w"] is not None]
    if not found:
        return "-180,-90,180,90"
    # A few have more than one, for different purposes.
    r = max(found, key=lambda r: ((r["e"] - r["w"]) % 360 or 360) * (r["n"] - r["s"]))
    return ",".join(number(r[k]) for k in "wsen")


crs = {r["code"]: r for r in rows("select * from geodetic_crs where auth_name='EPSG'")}
geographic = {c: r for c, r in crs.items() if r["type"] == "geographic 2D" and not r["deprecated"]}
datums = {r["code"]: r for r in rows("select * from geodetic_datum where auth_name='EPSG'")}
ellipsoids = {r["code"]: r for r in rows("select * from ellipsoid where auth_name='EPSG'")}
meridians = {r["code"]: r for r in rows("select * from prime_meridian where auth_name='EPSG'")}
axes = {}
for r in rows("select * from axis where auth_name='EPSG' order by coordinate_system_order"):
    axes.setdefault(r["coordinate_system_code"], []).append(r)
WGS84 = crs[4326]["datum_code"]


def params(r):
    result = {}
    for i in range(1, 8):
        if r[f"param{i}_code"] is None:
            continue
        code, value, unit = (r[f"param{i}_{k}"] for k in ("code", "value", "uom_code"))
        kind = db.execute("select type from unit_of_measure where auth_name='EPSG' and code=?", (unit,)).fetchone()[0]
        result[code] = degrees(value, unit) if kind == "angle" else metres(value, unit) if kind == "length" else value * units[unit]
    return result


def method(code, p, sphere):
    """The letter of a projection in EpsgRegister, its parameters, and flags for turned axes."""
    lat, lon, k, fe, fn = (p.get(c) for c in (8801, 8802, 8805, 8806, 8807))
    flat, flon, sp1, sp2, ef, nf = (p.get(c) for c in (8821, 8822, 8823, 8824, 8826, 8827))
    if code == 9807: return "T", [lon, lat, k, fe, fn], ""
    if code == 9808: return "T", [lon, lat, k, -fe, -fn], "WS"
    if code == 9801: return "L", [lon, lat, lat, lat, k, fe, fn], ""
    if code == 1102: return "L", [flon, flat, lat, lat, k, ef, nf], ""
    if code == 9802: return "L", [flon, flat, sp1, sp2, 1, ef, nf], ""
    if code == 9822: return "A", [flon, flat, sp1, sp2, ef, nf], ""
    if code == 9804 and lat == 0: return "M", [lon, k, fe, fn], ""
    if code == 9805: return "N", [lon, sp1, fe, fn], ""
    if code == 9810: return "P", [lon, 1 if lat > 0 else -1, k, fe, fn], ""
    if code == 9829: return "Q", [p[8833], p[8832], fe, fn], ""
    if code == 9820 or code == 1027 and sphere: return "Z", [lon, lat, fe, fn], ""
    if code == 9809: return "O", [lon, lat, k, fe, fn], ""
    if code in (9812, 9815):
        a = [p[8812], p[8811], p[8813], p[8814], p[8815]]
        return ("H", a + [p[8806], p[8807]], "") if code == 9812 else ("I", a + [p[8816], p[8817]], "")
    return None


def flags_of(system, extra):
    a = axes[system]
    north_first = a[0]["orientation"] in ("north", "south") and a[1]["orientation"] in ("east", "west")
    return ("N" if north_first else "") + extra


# The transformations between datums. Those that change with time need a date, and maps don't have one.
superseded = {r[0] for r in rows("""select superseded_code from supersession where superseded_table_name =
    'helmert_transformation' and superseded_auth_name = 'EPSG' and replacement_auth_name = 'EPSG' and same_source_target_crs = 1""")}
shifts = {}
for r in rows("select * from helmert_transformation_table where auth_name='EPSG' and deprecated=0"):
    if r["method_code"] not in (1031, 1032, 1033, 1061, 1063, 9603, 9606, 9607, 9636) or r["code"] in superseded: continue
    if r["source_crs_auth_name"] != "EPSG" or r["target_crs_auth_name"] != "EPSG": continue
    if r["source_crs_code"] not in crs or r["target_crs_code"] not in crs: continue
    a, b = crs[r["source_crs_code"]]["datum_code"], crs[r["target_crs_code"]]["datum_code"]
    if a == b: continue
    values = [metres(r[k], r["translation_uom_code"]) for k in ("tx", "ty", "tz")]
    if r["rx"] is not None:
        frame = r["method_code"] in (1032, 9607, 9636)
        second = math.radians(1 / 3600)
        values += [r[k] * units[r["rotation_uom_code"]] / second * (-1 if frame else 1) for k in ("rx", "ry", "rz")]
        values += [r["scale_difference"] * units[r["scale_difference_uom_code"]] * 1e6]
        if r["px"] is not None:
            values += [metres(r[k], r["pivot_uom_code"]) for k in ("px", "py", "pz")]
    shifts.setdefault((a, b), []).append((r, [round(v, 9) for v in values]))
# The same datum with another prime meridian needs no shift.
same = {}
for r in rows("select * from other_transformation where auth_name='EPSG' and deprecated=0 and method_code=9601"):
    a, b = crs[r["source_crs_code"]]["datum_code"], crs[r["target_crs_code"]]["datum_code"]
    same[a] = b


def ways(datum):
    """Chains of (transformation, is it used backwards) from a datum to WGS 84, as short as possible."""
    if datum == WGS84: return []
    if (datum, WGS84) in shifts: return [[(datum, WGS84, 1)]]
    if (WGS84, datum) in shifts: return [[(WGS84, datum, -1)]]
    found = []
    for (a, b) in shifts:
        if a == datum and (b, WGS84) in shifts: found.append([(a, b, 1), (b, WGS84, 1)])
        if b == datum and (a, WGS84) in shifts: found.append([(a, b, -1), (a, WGS84, 1)])
    return found


def filled(values):
    """Leaves out what is the same as in the row before."""
    return ["" if i and value == values[i - 1] else value for i, value in enumerate(values)]


def differences(values):
    """How much each number is above the one before."""
    values = [int(v) for v in values]
    return [str(b - a) for a, b in zip([0] + values, values)]


def next_name(name):
    """The name with its last number one higher, as zones follow each other."""
    return re.sub(r"([0-9]+)([^0-9]*)$", lambda m: str(int(m[1]) + 1) + m[2], name)


def short_names(systems):
    """Shorter names. EpsgRegister.kt explains them."""
    base = {}
    for r in systems:
        if r[0] == "G": base.setdefault(r[3], r[2])
    result, before = [], ""
    for r in systems:
        name, start = r[2], base.get(r[3], "") + " / "
        assert name[0] not in "~+", name
        if r[0] != "G" and name.startswith(start): name = "~" + name[len(start):]
        if name == next_name(before) != before:
            result.append("+")
        else:
            same = min(len(os.path.commonprefix([name, before])), 60)
            result.append(chr(ord("0") + same) + name[same:])
        before = name
    return result


def pack(lines):
    """Turns the rows into columns, one on each line, because similar values next to each other compress much better.

    EpsgRegister.kt explains the columns, and reads them in the same order.
    """
    rows = [line.split("|") for line in lines]
    datum_rows, shift_rows = ([r for r in rows if r[0] == letter] for letter in "DS")
    systems = [r for r in rows if r[0] not in "DS"]
    place = {r[1]: i for i, r in enumerate(datum_rows)}
    parameters = {}
    for r in systems: parameters.setdefault(r[0], []).append(r[4].split(",") if r[4] else [])
    kinds = sorted(parameters)
    # Each area is there only once. The others tell how many new ones back it is.
    seen, back, areas = {}, [], []
    for area in [r[7] for r in systems] + [r[5] for r in shift_rows]:
        back.append(str(len(seen) - seen[area]) if area in seen else "")
        if area not in seen:
            seen[area] = len(seen)
            west, south, east, north = (round(float(v) * 100) for v in area.split(","))
            assert [west / 100, south / 100, east / 100, north / 100] == [float(v) for v in area.split(",")], area
            areas.append((west, south, east - west + (36000 if east < west else 0), north - south))
    columns = [
        ["columns"] + [kind + str(len(parameters[kind][0])) for kind in kinds],
        differences(r[1] for r in datum_rows),
        [r[2] for r in datum_rows],
        filled([r[3] + "," + r[4] for r in datum_rows]),
        filled([r[5] for r in datum_rows]),
        filled([r[6] or "0" for r in datum_rows]),
        back,
        differences(a[0] for a in areas),
        differences(a[1] for a in areas),
        [str(a[2]) for a in areas],
        [str(a[3]) for a in areas],
        [r[1] for r in shift_rows],
        differences(place[r[2]] for r in shift_rows),
        filled([str(place[r[3]]) for r in shift_rows]),
        filled([r[4] or "?" for r in shift_rows]),
        filled([r[6] for r in shift_rows]),
        [r[0] for r in systems],
        differences(r[1] for r in systems),
        differences(place[r[3]] for r in systems),
        short_names(systems),
        filled([r[5] for r in systems]),
        filled([r[6] or "-" for r in systems]),
    ]
    for kind in kinds: columns += [filled(list(column)) for column in zip(*parameters[kind])]
    return "\n".join("|".join(column) for column in columns) + "\n"


lines, used_datums, used_shifts, left_out = [], set(), set(), {}
systems = []
for code, r in sorted(geographic.items()):
    pm = meridians[datums[r["datum_code"]]["prime_meridian_code"]]
    unit = axes[r["coordinate_system_code"]][0]["uom_code"]
    factor = degrees(1, unit) if unit != 9110 else 1
    used_datums.add(r["datum_code"])
    systems.append((code, r["name"], r["datum_code"], "G", [factor], 1, flags_of(r["coordinate_system_code"], ""), area_of("geodetic_crs", code)))
projected = rows("""select p.code, p.name, p.coordinate_system_code system, p.geodetic_crs_code base, c.* from projected_crs p
    join conversion_table c on c.auth_name = p.conversion_auth_name and c.code = p.conversion_code
    where p.auth_name = 'EPSG' and p.deprecated = 0 order by p.code""")
for r in projected:
    code, name = r[0], r[1]
    base = crs[r["base"]]
    datum = datums[base["datum_code"]]
    e = ellipsoids[datum["ellipsoid_code"]]
    sphere = e["inv_flattening"] is None and e["semi_minor_axis"] in (None, e["semi_major_axis"])
    if code in (3857, 6933):
        found = ("C", [], "")
    else:
        found = method(r["method_code"], params(r), sphere)
    if found is None:
        left_out[r["method_code"]] = left_out.get(r["method_code"], 0) + 1
        continue
    kind, values, extra = found
    if None in values: sys.exit(f"EPSG:{code} lacks parameters for {kind}: {params(r)}")
    if values:
        # All longitudes in the file count from Greenwich.
        pm = meridians[datum["prime_meridian_code"]]
        values = [values[0] + degrees(pm["longitude"], pm["uom_code"])] + values[1:]
    a = axes[r["system"]]
    used_datums.add(base["datum_code"])
    systems.append((code, name, base["datum_code"], kind, values, units[a[0]["uom_code"]], flags_of(r["system"], extra), area_of("projected_crs", code)))

todo = set()
for d in used_datums:
    for chain in ways(same.get(d, d)):
        todo.update((a, b) for a, b, _ in chain)
for key in todo: used_datums.update(key)

NOTICE = f"""\
# EPSG Geodetic Parameter Dataset, version {meta['EPSG.VERSION']} of {meta['EPSG.DATE']}.
# The EPSG Dataset is owned by the International Association of Oil & Gas Producers (IOGP).
# This is a part of it, for the software AoB GIS. It is provided under the terms of use at https://epsg.org/terms-of-use.html,
# which apply to everyone who gets this file: it may be used, copied and passed on, but not sold for profit, its
# owner must be named, and it comes as it is, without any warranty.
# Changed, as the terms allow: units are metres, degrees and arc seconds, longitudes count from Greenwich, and all
# rotations are position vector rotations. Deprecated entries, heights, and projections that AoB GIS doesn't have are left out.
# Made by tools/epsg_register.py. The lines are explained in EpsgRegister.kt.
"""
for c in sorted(used_datums):
    d = datums[c]
    e = ellipsoids[d["ellipsoid_code"]]
    a = e["semi_major_axis"] * units[e["uom_code"]]
    if e["inv_flattening"]:
        inverse = e["inv_flattening"]
    else:
        b = e["semi_minor_axis"]
        inverse = 0 if b is None or b == e["semi_major_axis"] else e["semi_major_axis"] / (e["semi_major_axis"] - b)
    pm = meridians[d["prime_meridian_code"]]
    lines.append("|".join(["D", str(c), d["name"], number(a), repr(float(inverse)).removesuffix(".0"),
                           number(degrees(pm["longitude"], pm["uom_code"])), str(same.get(c, ""))]))
for key in sorted(todo):
    for r, values in shifts[key]:
        accuracy = "" if r["accuracy"] is None else number(r["accuracy"])
        lines.append("|".join(["S", str(r["code"]), str(key[0]), str(key[1]), accuracy,
                               area_of("helmert_transformation", r["code"]), ",".join(map(number, values))]))
for code, name, datum, kind, values, unit, flags, area in sorted(systems):
    assert "|" not in name
    lines.append("|".join([kind, str(code), name, str(datum), ",".join(map(number, values)), repr(float(unit)).removesuffix(".0"), flags, area]))
os.makedirs("epsg/src/commonMain/resources", exist_ok=True)
data = NOTICE + pack(lines)
open("epsg/src/commonMain/resources/epsg.txt", "w", encoding="utf-8", newline="\n").write(data)
print(len(systems), "systems,", len(data) // 1000, "KB,", len(gzip.compress(data.encode())) // 1000, "KB compressed. Left out:", left_out)

# ---- What PROJ says. Places in the area of each system, on the datum of the system.
random.seed(1)
bases = {r[0]: r["base"] for r in projected}
out = []
for code, name, datum, kind, values, unit, flags, area in sorted(systems):
    if kind == "G": continue
    base_code = bases[code]
    base = CRS.from_epsg(base_code)
    # The projection alone, without a shift to another datum.
    try:
        t = Transformer.from_crs(base, CRS.from_epsg(code), always_xy=True)
    except pyproj.exceptions.ProjError as problem:
        print("PROJ can't convert to", code, name, problem, file=sys.stderr)
        continue
    pm = meridians[datums[datum]["prime_meridian_code"]]
    greenwich = degrees(pm["longitude"], pm["uom_code"])
    base_unit = degrees(1, axes[crs[base_code]["coordinate_system_code"]][0]["uom_code"])
    w, s, e, n = map(float, area.split(","))
    if e < w: e += 360
    for _ in range(2):
        lon, lat = round(random.uniform(w, e), 6), round(random.uniform(max(s, -89), min(n, 89)), 6)
        lon = (lon + 180) % 360 - 180
        lon = round(lon, 6)
        x, y = t.transform((lon - greenwich) / base_unit, lat / base_unit)
        if math.isfinite(x) and math.isfinite(y):
            out.append(f"{code} {lon} {lat} {x * unit:.4f} {y * unit:.4f}")
        else:
            print("PROJ has no result for", code, lon, lat, file=sys.stderr)
def cart(datum, back=False):
    e = ellipsoids[datums[datum]["ellipsoid_code"]]
    factor = units[e["uom_code"]]
    shape = f"+rf={e['inv_flattening']!r}" if e["inv_flattening"] else f"+b={(e['semi_minor_axis'] or e['semi_major_axis']) * factor!r}"
    ball = f"+proj=cart +a={e['semi_major_axis'] * factor!r} {shape}"
    if back: return f"+proj=pipeline +step +inv {ball} +step +proj=unitconvert +xy_in=rad +xy_out=deg"
    return f"+proj=pipeline +step +proj=unitconvert +xy_in=deg +xy_out=rad +step {ball}"


def swap(system, point, way):
    """Between degrees with the longitude first and the axes and units of a geographic system."""
    a = axes[system["coordinate_system_code"]]
    pm = meridians[datums[system["datum_code"]]["prime_meridian_code"]]
    greenwich, unit = degrees(pm["longitude"], pm["uom_code"]), degrees(1, a[0]["uom_code"])
    x, y, z = point
    north_first = a[0]["orientation"] == "north"
    if way > 0:
        x, y = (x - greenwich) / unit, y / unit
        return [y, x, z] if north_first else [x, y, z]
    if north_first: x, y = y, x
    return [x * unit + greenwich, y * unit, z]


# Every shift by itself, both ways, from the geographic system of its first datum.
for key in sorted(todo):
    for r, values in shifts[key]:
        w, s, e, n = map(float, area_of("helmert_transformation", r["code"]).split(","))
        if e < w: e += 360
        lon = (round(random.uniform(w, e), 6) + 180) % 360 - 180
        lat = round(random.uniform(max(s, -89), min(n, 89)), 6)
        source, target = crs[r["source_crs_code"]], crs[r["target_crs_code"]]
        urn = f"urn:ogc:def:coordinateOperation:EPSG::{r['code']}"
        if source["type"] == "geocentric":
            t = [Transformer.from_pipeline(p) for p in (cart(key[0]), urn, cart(key[1], back=True))]
        else:
            t = [Transformer.from_pipeline(urn)]
        def go(steps, x, y, ends, way):
            """Through the steps, with longitude and latitude in degrees from Greenwich at both ends."""
            point = [x, y, 0]
            if len(steps) == 1: point = swap(ends[0], point, 1)
            for step in steps: point = step.transform(*point, direction=way)
            return swap(ends[1], point, -1) if len(steps) == 1 else point
        there = go(t, lon, lat, (source, target), "FORWARD")
        back = go(t[::-1], lon, lat, (target, source), "INVERSE")
        out.append(f"S{r['code']} {lon:.6f} {lat} {there[0]:.12f} {there[1]:.12f} {back[0]:.12f} {back[1]:.12f}")
os.makedirs("epsg/src/jvmTest/resources", exist_ok=True)
with open("epsg/src/jvmTest/resources/proj.txt.gz", "wb") as file:
    file.write(gzip.compress(("\n".join(out) + "\n").encode(), mtime=0))
print(len(out), "values from PROJ", pyproj.proj_version_str)
