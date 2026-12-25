"""Makes the chart of s57_sample.py in the format S-101, with an update, to test the module charts.

Needs nothing but Python. The first argument is the folder for the files 101XX00TEST1.000 and 101XX00TEST1.001. With the
update, the chart has the same content as XX5TEST1 with its own. The chart before it is wrong in more places, so that every
kind of change is tested.
"""
import os, struct, sys

import s57_sample as s57

FT, UT = s57.FT, s57.UT
POINT, SOUNDINGS, CURVE, COMPOSITE, SURFACE, FEATURE = 110, 115, 120, 125, 130, 100
INSERT, DELETE, MODIFY = 1, 2, 3
FIELDS = {
    "DSID": ("3600", "Data Set Identification", "RCNM!RCID!ENSP!ENED!PRSP!PRED!PROF!DSNM!DSTL!DSRD!DSLG!DSAB!DSED\\\\*DSTC", "(b11,b14,7A,A(8),3A,(b11))"),
    "DSSI": ("1600", "Data Set Structure Information", "DCOX!DCOY!DCOZ!CMFX!CMFY!CMFZ!NOIR!NOPN!NOMN!NOCN!NOXN!NOSN!NOFR", "(3b48,10b14)"),
    "ATCS": ("2600", "Attribute Codes", "*ATCD!ANCD", "(A,b12)"),
    "FTCS": ("2600", "Feature Type Codes", "*FTCD!FTNC", "(A,b12)"),
    "PRID": ("1100", "Point Record Identifier", "RCNM!RCID!RVER!RUIN", "(b11,b14,b12,b11)"),
    "C2IT": ("1100", "2-D Integer Coordinate Tuple", "YCOO!XCOO", "(2b24)"),
    "MRID": ("1100", "Multi Point Record Identifier", "RCNM!RCID!RVER!RUIN", "(b11,b14,b12,b11)"),
    "COCC": ("1100", "Coordinate Control", "COUI!COIX!NCOR", "(b11,2b12)"),
    "C3IL": ("3100", "3-D Integer Coordinate List", "VCID\\\\*YCOO!XCOO!ZCOO", "(b11,3b24)"),
    "CRID": ("1100", "Curve Record Identifier", "RCNM!RCID!RVER!RUIN", "(b11,b14,b12,b11)"),
    "PTAS": ("2100", "Point Association", "*RRNM!RRID!TOPI", "(b11,b14,b11)"),
    "SECC": ("1100", "Segment Control", "SEUI!SEIX!NSEG", "(b11,2b12)"),
    "SEGH": ("1100", "Segment Header", "INTP", "(b11)"),
    "C2IL": ("2100", "2-D Integer Coordinate List", "*YCOO!XCOO", "(2b24)"),
    "CCID": ("1100", "Composite Curve Record Identifier", "RCNM!RCID!RVER!RUIN", "(b11,b14,b12,b11)"),
    "CCOC": ("1100", "Curve Component Control", "CCUI!CCIX!NCCO", "(b11,2b12)"),
    "CUCO": ("2100", "Curve Component", "*RRNM!RRID!ORNT", "(b11,b14,b11)"),
    "SRID": ("1100", "Surface Record Identifier", "RCNM!RCID!RVER!RUIN", "(b11,b14,b12,b11)"),
    "RIAS": ("2100", "Ring Association", "*RRNM!RRID!ORNT!USAG!RAUI", "(b11,b14,3b11)"),
    "FRID": ("1100", "Feature Type Record Identifier", "RCNM!RCID!NFTC!RVER!RUIN", "(b11,b14,2b12,b11)"),
    "FOID": ("1100", "Feature Object Identifier", "AGEN!FIDN!FIDS", "(b12,b14,b12)"),
    "ATTR": ("2600", "Attribute", "*NATC!ATIX!PAIX!ATIN!ATVL", "(3b12,b11,A)"),
    "SPAS": ("2100", "Spatial Association", "*RRNM!RRID!ORNT!SMIN!SMAX!SAUI", "(b11,b14,b11,2b14,b11)"),
    "MASK": ("2100", "Masked Spatial Record", "*RRNM!RRID!MIND!MUIN", "(b11,b14,2b11)"),
}
TYPES = {4: "AnchorageArea", 7: "LateralBeacon", 14: "CardinalBuoy", 16: "IsolatedDangerBuoy", 17: "LateralBuoy", 18: "SafeWaterBuoy",
         22: "CableSubmarine", 30: "Coastline", 42: "DepthArea", 43: "DepthContour", 71: "LandArea", 72: "LandElevation", 74: "Landmark",
         75: "LightAllAround", 86: "Obstruction", 112: "RestrictedArea", 121: "SeabedArea", 129: "Sounding", 148: "TrafficSeparationSchemeLanePart",
         153: "UnderwaterAwashRock", 159: "Wreck", 302: "DataCoverage"}
SIMPLE = {2: "beaconShape", 4: "buoyShape", 36: "categoryOfLateralMark", 35: "categoryOfLandmark", 71: "categoryOfWreck", 76: "colourPattern",
          87: "depthRangeMinimumValue", 88: "depthRangeMaximumValue", 90: "elevation", 95: "height", 131: "restriction", 133: "scaleMinimum",
          174: "valueOfDepthContour", 178: "valueOfNominalRange", 179: "valueOfSounding", 187: "waterLevelEffect", 67: "categoryOfTrafficSeparationScheme"}


def attributes(old):
    """The attributes of S-57 as a tree: pairs of a name and either a text or more pairs."""
    tree, names = [], []
    for code, value in old.items():
        if code in SIMPLE:
            tree.append((SIMPLE[code], value))
        elif code == 75:
            tree += [("colour", part) for part in value.split(",")]
        elif code == 116:
            names.append([("language", "eng"), ("name", value)])
        elif code == 301:
            # The other language comes first here, and must not become the main one.
            names.insert(0, [("language", "deu"), ("name", value)])
        elif code == 117:
            tree.append(("orientation", [("orientationValue", value)]))
        elif code == 113:
            tree += [("surfaceCharacteristics", [("natureOfSurface", part)]) for part in value.split(",")]
        elif code not in (18, 107, 141, 142, 136, 137, 171):
            raise ValueError(code)
    return tree + [("featureName", name) for name in names]


def rhythm(old):
    return [("lightCharacteristic", old[107]), ("signalGroup", old[141]), ("signalPeriod", old[142])]


class File:
    def __init__(self):
        self.records, self.types, self.names, self.next = [], {}, {}, 1

    def number(self):
        self.next += 1
        return self.next

    def record(self, tag, kind, fields, number=None, version=1, action=INSERT, middle=b""):
        number = number or self.number()
        self.records.append([(tag, struct.pack("<BI", kind, number) + middle + struct.pack("<HB", version, action))] + fields)
        return kind, number

    def row(self, name, index, parent, action, value=""):
        code = self.names.setdefault(name, len(self.names) + 1)
        return struct.pack("<HHHB", code, index, parent, action) + str(value).encode() + UT

    def tree(self, pairs):
        rows = []

        def add(pairs, parent):
            counts = {}
            for name, value in pairs:
                counts[name] = counts.get(name, 0) + 1
                rows.append(self.row(name, counts[name], parent, INSERT, "" if isinstance(value, list) else value))
                if isinstance(value, list):
                    add(value, len(rows))

        add(pairs, 0)
        return [("ATTR", b"".join(rows))] if rows else []

    def feature(self, name, fields, number=None, version=1, action=INSERT):
        code = self.types.setdefault(name, len(self.types) + 1)
        number = number or self.number()
        return self.record("FRID", FEATURE, [("FOID", struct.pack("<HIH", 999, number, 1))] + fields, number, version, action, struct.pack("<H", code))[1]

    def save(self, path, edition):
        header = (struct.pack("<BI", 10, 1) + b"".join(part.encode() + UT for part in (
            "S-100 Part 10a", "5.2", "INT.IHO.S-101.2.0", "2.0", "1" if edition.endswith(".0") else "2", os.path.basename(path), "Prüfhafen"))
            + b"20261224" + b"EN" + UT + UT + edition.encode() + UT + b"\x0e\x12")
        structure = struct.pack("<3d10I", 0, 0, 0, s57.COMF, s57.COMF, s57.SOMF, 0, 0, 0, 0, 0, 0, 0)
        codes = lambda table: b"".join(name.encode() + UT + struct.pack("<H", code) for name, code in table.items())
        records = [[("DSID", header), ("DSSI", structure), ("ATCS", codes(self.names)), ("FTCS", codes(self.types))]] + self.records
        # Only the fields that are used are described.
        used = [tag for tag in FIELDS if any(tag == field for record in records for field, _ in record)]
        description = [("0000", b"0000;&   " + UT)] + [
            (tag, f"{FIELDS[tag][0]};&   {FIELDS[tag][1]}".encode() + UT + FIELDS[tag][2].encode() + UT + FIELDS[tag][3].encode()) for tag in used]
        with open(path, "wb") as out:
            out.write(s57.record("L", description))
            for fields in records:
                out.write(s57.record("D", fields))


def link(target, turn, action=INSERT):
    return struct.pack("<BIBIIB", *target, turn, 0, 0xFFFFFFFF, action)


def convert():
    old, new, change = s57.harbour(), File(), File()
    change.next = 100_000
    nodes, curves, sets = {}, {}, {}
    ends = {}
    for fields in old.vectors:
        kind, number, _, _ = struct.unpack("<BIHB", fields[0][1])
        values = dict(fields)
        if kind == 130:
            pointers = values["VRPT"]
            start, end = (struct.unpack("<BI", pointers[i:i + 5]) for i in (0, 9))
            places = ends[start] + values.get("SG2D", b"") + ends[end]
            nearby = b"".join(struct.pack("<BIB", *nodes[node], role) for node, role in ((start, 1), (end, 2)))
            curves[number] = new.record("CRID", CURVE, [("PTAS", nearby), ("SEGH", b"\x04"), ("C2IL", places)]), places
        elif "SG3D" in values:
            sets[kind, number] = values["SG3D"]
        else:
            ends[kind, number] = values["SG2D"]
            nodes[kind, number] = new.record("PRID", POINT, [("C2IT", values["SG2D"])])

    def parts(values):
        return [struct.unpack("<BIBBB", values["FSPT"][i:i + 8]) for i in range(0, len(values["FSPT"]), 8)]

    features = []
    for fields in old.features:
        values = dict(fields)
        code = struct.unpack("<BIBBHHB", values["FRID"])[4]
        texts = {}
        for tag in ("ATTF", "NATF"):
            data = values.get(tag, b"")
            while data:
                end = data.index(UT)
                texts[struct.unpack("<H", data[:2])[0]] = data[2:end].decode("latin-1")
                data = data[end + 1:]
        features.append((code, texts, parts(values)))
    # Marks on top and sectors are parts of other features here.
    tops = {places[0][:2]: texts for code, texts, places in features if code == 144}
    towers = {}
    for code, texts, places in features:
        if code == 75 and 136 in texts:
            towers.setdefault(places[0][:2], []).append(texts)

    is_wrong_ring = True
    for code, texts, places in features:
        first, name = places[0][:2], TYPES.get(code)
        tree = attributes(texts)
        if code == 144:
            continue
        if code == 75 and 136 in texts:
            if first not in towers: continue
            sectors = towers.pop(first)
            name, tree = "LightSectored", [("height", texts[95]), ("sectorCharacteristics", rhythm(texts) + [("lightSector", [
                ("colour", sector[75]), ("valueOfNominalRange", sector[178]), ("sectorLimit", [
                    ("sectorLimitOne", [("sectorBearing", sector[136])]), ("sectorLimitTwo", [("sectorBearing", sector[137])])])]) for sector in sectors])]
        elif code == 75:
            tree.append(("rhythmOfLight", rhythm(texts)))
        elif first in tops and code != 74:
            top = tops.pop(first)
            tree.append(("topmark", [("colour", top[75]), ("topmarkDaymarkShape", top[171])]))
        elif code == 302:
            tree += [("maximumDisplayScale", 10000), ("minimumDisplayScale", 80000), ("optimumDisplayScale", 20000)]

        if first in sets:
            data, count = sets[first], len(sets[first]) // 12
            if count < 10:
                # One sounding too many, one that is wrong, and one that is missing.
                wrong = struct.pack("<iii", 1, 2, 3)
                target = new.record("MRID", SOUNDINGS, [("C3IL", b"\x02" + data[:12] + wrong + data[24:] + wrong)])
                change.record("MRID", SOUNDINGS, [("COCC", struct.pack("<BHH", MODIFY, 2, 1)), ("C3IL", b"\x02" + data[12:24])], target[1], 2, MODIFY)
                change.record("MRID", SOUNDINGS, [("COCC", struct.pack("<BHH", DELETE, count + 1, 1))], target[1], 3, MODIFY)
            else:
                target = new.record("MRID", SOUNDINGS, [("C3IL", b"\x02" + data)])
            space = link(target, 255)
        elif first in nodes:
            space = link(nodes[first], 255)
        elif code in TYPES and len(places[0]) and places[0][3] in (1, 2, 3):
            rings = []
            outer = [place for place in places if place[3] != 2]
            holes = [place for place in places if place[3] == 2]
            if len(outer) > 1:
                # Turned around twice, it is the same again.
                members = b"".join(struct.pack("<BIB", *curves[edge][0], 3 - turn) for _, edge, turn, _, _ in reversed(outer))
                step = 6
                if is_wrong_ring:
                    # The first ring has its last curve only after the update.
                    target = new.record("CCID", COMPOSITE, [("CUCO", members[:-step])])
                    change.record("CCID", COMPOSITE, [("CCOC", struct.pack("<BHH", INSERT, len(outer), 1)), ("CUCO", members[-step:])], target[1], 2, MODIFY)
                    is_wrong_ring = False
                else:
                    target = new.record("CCID", COMPOSITE, [("CUCO", members)])
                rings.append((target, 2, 1))
            else:
                rings.append((curves[outer[0][1]][0], outer[0][2], 1))
            rings += [(curves[edge][0], turn, 2) for _, edge, turn, _, _ in holes]
            ring = lambda entry, action: struct.pack("<BIBBB", *entry[0], *entry[1:], action)
            if texts.get(87) == "2" and texts.get(88) == "10":
                # The hole for the island comes with the update, instead of one that is wrong.
                other = curves[next(iter(curves))][0], 1, 2
                surface = new.record("SRID", SURFACE, [("RIAS", ring(rings[0], INSERT) + ring(other, INSERT))])
                change.record("SRID", SURFACE, [("RIAS", ring(other, DELETE) + ring(rings[1], INSERT))], surface[1], 2, MODIFY)
            else:
                surface = new.record("SRID", SURFACE, [("RIAS", b"".join(ring(entry, INSERT) for entry in rings))])
            space = link(surface, 1)
        else:
            curve = curves[places[0][1]]
            space = link(curve[0], places[0][2])
            if code == 22:
                # The cable has a point too many before the update, as the last but one.
                size = len(curve[1])
                record = next(r for r in new.records if r[0][1][:5] == struct.pack("<BI", *curve[0]))
                record[-1] = ("C2IL", curve[1][:-8] + curve[1][:8] + curve[1][-8:])
                change.record("CRID", CURVE, [("SECC", struct.pack("<BHH", MODIFY, 1, 1)), ("COCC", struct.pack("<BHH", DELETE, size // 8, 1))],
                              curve[0][1], 2, MODIFY)
        extra = []
        if code == 42 and texts[87] == "0":
            # Where the chart ends in the east, the line of its outline is not drawn.
            extra = [("MASK", struct.pack("<BIBB", *curves[places[1][1]][0], 1, INSERT))]
        number = new.feature(name, new.tree(tree) + [("SPAS", space)] + extra)

        # The same changes as in the other update.
        if texts.get(116) == "T1":
            change.record("PRID", POINT, [("C2IT", s57.Cell.places([(10.021, 50.0305)]))], nodes[first][1], 2, MODIFY)
        elif texts.get(179) == "7.4":
            change.feature(name, [], number, 2, DELETE)
        elif texts.get(116) == "Fairway":
            rows = change.row("colourPattern", 1, 0, DELETE) + change.row("featureName", 1, 0, MODIFY) + change.row("name", 1, 2, MODIFY, "Fairway New")
            # A colour in front, which another change takes away again.
            change.feature(name, [("ATTR", rows + change.row("colour", 1, 0, INSERT, 9))], number, 2, MODIFY)
            change.feature(name, [("ATTR", change.row("colour", 1, 0, DELETE))], number, 3, MODIFY)
        elif code == 121:
            # The ground is moved to another place and back.
            other = change.record("PRID", POINT, [("C2IT", s57.Cell.places([(10.0, 50.0)]))])
            change.feature(name, [("SPAS", link(nodes[first], 255, DELETE) + link(other, 255))], number, 2, MODIFY)
            change.feature(name, [("SPAS", link(nodes[first], 255) + link(other, 255, DELETE))], number, 3, MODIFY)
    rock = change.record("PRID", POINT, [("C2IT", s57.Cell.places([(10.08, 50.007)]))])
    change.feature("UnderwaterAwashRock", change.tree([("waterLevelEffect", 5)]) + [("SPAS", link(rock, 255))])
    # The records of an update come in this order: places first.
    order = ["PRID", "MRID", "CRID", "CCID", "SRID", "FRID"]
    for file in (new, change):
        file.records.sort(key=lambda fields: order.index(fields[0][0]))
    return new, change


if __name__ == "__main__":
    folder = sys.argv[1]
    os.makedirs(folder, exist_ok=True)
    chart, update = convert()
    chart.save(os.path.join(folder, "101XX00TEST1.000"), "2.0")
    update.save(os.path.join(folder, "101XX00TEST1.001"), "2.1")
