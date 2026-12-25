"""Makes a small S-57 chart of a harbour that doesn't exist, and an update for it, to test the module charts.

Needs nothing but Python. The first argument is the folder for the files XX5TEST1.000 and XX5TEST1.001. The chart is
built like a real one: areas next to each other share their edges, and edges start and end at nodes.
"""
import math, os, struct, sys

FT, UT = b"\x1e", b"\x1f"
COMF, SOMF = 10_000_000, 10
FIELDS = [
    ("0001", "0500", "ISO 8211 Record Identifier", "", "(b12)"),
    ("DSID", "1600", "Data set identification field", "RCNM!RCID!EXPP!INTU!DSNM!EDTN!UPDN!UADT!ISDT!STED!PRSP!PSDN!PRED!PROF!AGEN!COMT",
     "(b11,b14,2b11,3A,2A(8),R(4),b11,2A,b11,b12,A)"),
    ("DSSI", "1600", "Data set structure information field", "DSTR!AALL!NALL!NOMR!NOCR!NOGR!NOLR!NOIN!NOCN!NOED!NOFA", "(3b11,8b14)"),
    ("DSPM", "1600", "Data set parameter field", "RCNM!RCID!HDAT!VDAT!SDAT!CSCL!DUNI!HUNI!PUNI!COUN!COMF!SOMF!COMT", "(b11,b14,3b11,b14,4b11,2b14,A)"),
    ("FRID", "1600", "Feature record identifier field", "RCNM!RCID!PRIM!GRUP!OBJL!RVER!RUIN", "(b11,b14,2b11,2b12,b11)"),
    ("FOID", "1600", "Feature object identifier field", "AGEN!FIDN!FIDS", "(b12,b14,b12)"),
    ("ATTF", "2600", "Feature record attribute field", "*ATTL!ATVL", "(b12,A)"),
    ("NATF", "2600", "Feature record national attribute field", "*ATTL!ATVL", "(b12,A)"),
    ("FSPC", "1600", "Feature record to spatial record pointer control field", "FSUI!FSIX!NSPT", "(b11,2b12)"),
    ("FSPT", "2600", "Feature record to spatial record pointer field", "*NAME!ORNT!USAG!MASK", "(B(40),3b11)"),
    ("VRID", "1600", "Vector record identifier field", "RCNM!RCID!RVER!RUIN", "(b11,b14,b12,b11)"),
    ("ATTV", "2600", "Vector record attribute field", "*ATTL!ATVL", "(b12,A)"),
    ("VRPT", "2600", "Vector record pointer field", "*NAME!ORNT!USAG!TOPI!MASK", "(B(40),4b11)"),
    ("SGCC", "1600", "Coordinate control field", "CCUI!CCIX!CCNC", "(b11,2b12)"),
    ("SG2D", "2500", "2-D coordinate field", "*YCOO!XCOO", "(2b24)"),
    ("SG3D", "2500", "3-D coordinate (sounding array) field", "*YCOO!XCOO!VE3D", "(3b24)"),
]
PARENT = {"0001": "", "DSID": "0001", "DSSI": "DSID", "DSPM": "0001", "FRID": "0001", "FOID": "FRID", "ATTF": "FRID", "NATF": "FRID",
          "FSPC": "FRID", "FSPT": "FRID", "VRID": "0001", "ATTV": "VRID", "VRPT": "VRID", "SGCC": "VRID", "SG2D": "VRID", "SG3D": "VRID"}


def record(kind, fields):
    directory, data = b"", b""
    for tag, value in fields:
        value += FT
        directory += f"{tag}{len(value):05d}{len(data):05d}".encode()
        data += value
    directory += FT
    base = 24 + len(directory)
    lead = "3LE1 09" if kind == "L" else " D     "
    leader = f"{base + len(data):05d}{lead}{base:05d}{' ! ' if kind == 'L' else '   '}5504"
    assert len(leader) == 24, leader
    return leader.encode() + directory + data


def description():
    pairs = "".join(PARENT[tag] + tag for tag, *_ in FIELDS if PARENT[tag])
    fields = [("0000", f"0000;&   ".encode() + UT + pairs.encode())]
    for tag, control, name, names, form in FIELDS:
        fields.append((tag, f"{control};&   {name}".encode() + UT + names.encode() + UT + form.encode()))
    return record("L", fields)


class Cell:
    def __init__(self):
        self.records, self.vectors, self.features = [], [], []
        self.nodes, self.edges, self.next = {}, {}, 1

    def number(self):
        self.next += 1
        return self.next

    def vector(self, kind, fields, number=None, version=1, action=1):
        number = number or self.number()
        self.vectors.append([("VRID", struct.pack("<BIHB", kind, number, version, action))] + fields)
        return kind, number

    @staticmethod
    def places(points):
        return b"".join(struct.pack("<ii", round(y * COMF), round(x * COMF)) for x, y in points)

    def node(self, point, kind=120):
        key = (kind, point)
        if key not in self.nodes:
            self.nodes[key] = self.vector(kind, [("SG2D", self.places([point]))])
        return self.nodes[key]

    def edge(self, points):
        start, end = self.node(points[0]), self.node(points[-1])
        link = lambda node, role: struct.pack("<BIBBBB", *node, 255, 255, role, 255)
        fields = [("VRPT", link(start, 1) + link(end, 2))]
        if len(points) > 2:
            fields.append(("SG2D", self.places(points[1:-1])))
        return self.vector(130, fields)

    def feature(self, code, shape, links, attributes, number=None, version=1, action=1, more=()):
        number = number or self.number()
        fields = [("FRID", struct.pack("<BIBBHHB", 100, number, shape, 2, code, version, action)), ("FOID", struct.pack("<HIH", 999, number, 1))]
        plain = b"".join(struct.pack("<H", a) + str(v).encode("latin-1") + UT for a, v in attributes.items() if a < 300)
        national = b"".join(struct.pack("<H", a) + str(v).encode("latin-1") + UT for a, v in attributes.items() if a >= 300)
        if plain: fields.append(("ATTF", plain))
        if national: fields.append(("NATF", national))
        fields += more
        if links: fields.append(("FSPT", b"".join(struct.pack("<BIBBB", *target, turn, usage, mask) for target, turn, usage, mask in links)))
        self.features.append(fields)
        return number

    def point(self, code, place, **attributes):
        return self.feature(code, 1, [(self.node(place, 110), 255, 255, 255)], codes(attributes))

    def line(self, code, edges, **attributes):
        return self.feature(code, 2, [(edge, turn, 255, 2) for edge, turn in edges], codes(attributes))

    def area(self, code, edges, **attributes):
        return self.feature(code, 3, [(edge, turn, usage, 1 if usage == 3 else 2) for edge, turn, usage in edges], codes(attributes))

    def soundings(self, places, **attributes):
        data = b"".join(struct.pack("<iii", round(y * COMF), round(x * COMF), round(z * SOMF)) for x, y, z in places)
        return self.feature(129, 1, [(self.vector(110, [("SG3D", data)]), 255, 255, 255)], codes(attributes))

    def save(self, path, update=0, scale=20000):
        name = os.path.basename(path)
        text = lambda *parts: b"".join(part.encode() + UT for part in parts)
        header = (struct.pack("<BIBB", 10, 1, 1 if not update else 2, 5) + text(name, "2", str(update)) + b"20261220" + b"20261224" + b"03.1" + b"\x01"
                  + text("", "2.0") + b"\x01" + struct.pack("<H", 999) + text("made up"))
        counts = struct.pack("<BBBIIIIIIII", 2, 1, 1, 0, 0, len(self.features), 0, 0, 0, 0, 0)
        records = [[("DSID", header), ("DSSI", counts)]]
        if not update:
            records.append([("DSPM", struct.pack("<BIBBBIBBBBII", 20, 1, 2, 17, 23, scale, 1, 1, 1, 1, COMF, SOMF) + text(""))])
        records += self.vectors + self.features
        with open(path, "wb") as out:
            out.write(description())
            for number, fields in enumerate(records, 1):
                out.write(record("D", [("0001", struct.pack("<H", number % 65536))] + fields))


ATTRIBUTES = dict(BCNSHP=2, BOYSHP=4, CATCOV=18, CATLAM=36, CATLMK=35, CATOBS=42, CATWRK=71, COLOUR=75, COLPAT=76, DRVAL1=87, DRVAL2=88, HEIGHT=95,
                  LITCHR=107, NATSUR=113, OBJNAM=116, ORIENT=117, RESTRN=131, SCAMIN=133, SECTR1=136, SECTR2=137, SIGGRP=141, SIGPER=142,
                  TOPSHP=171, VALDCO=174, VALNMR=178, VALSOU=179, WATLEV=187, NOBJNM=301, ELEVAT=90, CATTSS=67, CATSPM=66, VERCLR=181)
codes = lambda attributes: {ATTRIBUTES[name]: value for name, value in attributes.items()}


def harbour():
    cell = Cell()
    west, east, south, north = 10.0, 10.12, 50.0, 50.08
    steps = 60
    fraction = lambda value: round(value, 7)

    def curve(level):
        """A line from west to east. Level 0 is the coast."""
        base = 50.062 - level * 0.0105
        return [(fraction(west + (east - west) * i / steps),
                 fraction(base + (0.006 - level * .0006) * math.sin(i / 7) + 0.003 / (1 + level) * math.sin(i / 2.3) + 0.0003 * level))
                for i in range(steps + 1)]

    depths = [0, 2, 5, 10, 20, 40]
    curves = [curve(level) for level in range(5)]
    edges = [cell.edge(points) for points in curves]
    top = cell.edge([(west, north), (east, north)])
    bottom = cell.edge([(west, south), (east, south)])
    stops = [[(west, north)] + [c[0] for c in curves] + [(west, south)], [(east, north)] + [c[-1] for c in curves] + [(east, south)]]
    sides = [[cell.edge([side[i], side[i + 1]]) for i in range(len(side) - 1)] for side in stops]
    rows = [top] + edges + [bottom]

    def strip(i, code, holes=(), **attributes):
        """The area between two lines: along the upper one, down in the east, back, and up in the west."""
        outer = [(rows[i], 1, 3 if i == 0 else 1), (sides[1][i], 1, 3), (rows[i + 1], 2, 3 if i + 2 == len(rows) else 1), (sides[0][i], 2, 3)]
        return cell.area(code, outer + [(hole, 2, 2) for hole in holes], **attributes)

    def ring(x, y, rx, ry, count=24):
        points = [(fraction(x + rx * math.cos(2 * math.pi * i / count) * (1 + .15 * math.sin(3 * i))),
                   fraction(y + ry * math.sin(2 * math.pi * i / count))) for i in range(count)]
        return cell.edge(points + points[:1])

    shoal, island = ring(10.075, 50.0215, .009, .0045), ring(10.075, 50.0215, .003, .0016)
    strip(0, 71, OBJNAM="Testland", NOBJNM="Prüfland")
    for i in range(1, 6):
        strip(i, 42, holes=[shoal] if i == 4 else (), DRVAL1=depths[i - 1], DRVAL2=depths[i])
    cell.area(42, [(shoal, 1, 1), (island, 2, 2)], DRVAL1=2, DRVAL2=10)
    cell.area(71, [(island, 1, 1)], OBJNAM="Test Island")
    cell.line(30, [(edges[0], 1)])
    cell.line(30, [(island, 1)])
    for i in range(1, 5):
        cell.line(43, [(edges[i], 1)], VALDCO=depths[i])
    cell.line(43, [(shoal, 1)], VALDCO=10)
    cell.area(302, [(top, 1, 1), *((e, 1, 1) for e in sides[1]), (bottom, 2, 1), *((e, 2, 1) for e in reversed(sides[0]))], CATCOV=1)

    places = []
    for i in range(3, steps - 2, 3):
        for level in range(1, 5):
            for part in (.3, .7):
                (x, y0), (_, y1) = curves[level - 1][i], curves[level][i]
                y = y0 + (y1 - y0) * part
                if math.hypot((x - 10.075) / .012, (y - 50.0215) / .006) > 1:
                    places.append((x, y, round(depths[level - 1] + (depths[level] - depths[level - 1]) * part + .03 * i % 1, 1)))
    cell.soundings(places, SCAMIN=60000)
    cell.soundings([(10.075, 50.0246, 3.4), (10.0815, 50.0215, 6.1), (10.06, 50.052, -0.6)])

    cell.point(17, (10.02, 50.031), BOYSHP=2, CATLAM=1, COLOUR=3, OBJNAM="T1")
    cell.point(17, (10.024, 50.034), BOYSHP=1, CATLAM=2, COLOUR=4, OBJNAM="T2")
    cell.point(14, (10.075, 50.012), BOYSHP=5, COLOUR="6,2", COLPAT=1, OBJNAM="Island South")
    cell.point(144, (10.075, 50.012), TOPSHP=14, COLOUR=2)
    cell.point(18, (10.04, 50.008), BOYSHP=3, COLOUR="3,1", COLPAT=2, OBJNAM="Fairway")
    cell.point(16, (10.1, 50.029), BOYSHP=4, COLOUR="2,3,2", COLPAT=1)
    cell.point(144, (10.1, 50.029), TOPSHP=4, COLOUR=2)
    cell.point(75, (10.1, 50.029), LITCHR=2, SIGGRP="(2)", SIGPER=5, COLOUR=1, VALNMR=4)
    cell.point(7, (10.03, 50.052), BCNSHP=3, COLOUR="3,1,3", COLPAT=1)
    cell.point(74, (10.075, 50.0215), CATLMK=17, OBJNAM="Test Island Light")
    for start, end, colour in ((30, 120, 3), (120, 250, 1), (250, 30, 4)):
        cell.point(75, (10.075, 50.0215), LITCHR=2, SIGGRP="(3)", SIGPER="10.0", COLOUR=colour, HEIGHT=25, VALNMR=12, SECTR1=start, SECTR2=end)
    cell.point(159, (10.05, 50.03), CATWRK=2, WATLEV=3)
    cell.point(159, (10.09, 50.035), CATWRK=2, VALSOU=7.4, WATLEV=3)
    cell.point(159, (10.015, 50.004), CATWRK=1, VALSOU=31, WATLEV=3)
    cell.point(153, (10.045, 50.0475), WATLEV=4)
    cell.point(153, (10.11, 50.05), WATLEV=3)
    cell.point(86, (10.06, 50.006), VALSOU=4.2, WATLEV=3)
    cell.point(121, (10.035, 50.02), NATSUR="4,1")
    cell.point(74, (10.09, 50.072), CATLMK=20, OBJNAM="St. Test")
    cell.point(72, (10.03, 50.074), ELEVAT=85)

    def box(x0, y0, x1, y1):
        return cell.edge([(x0, y0), (x1, y0), (x1, y1), (x0, y1), (x0, y0)])

    cell.area(4, [(box(10.028, 50.012, 10.045, 50.019), 1, 1)], OBJNAM="Anchorage A")
    cell.area(112, [(box(10.1, 50.036, 10.115, 50.042), 1, 1)], RESTRN=7)
    cell.area(148, [(box(10.05, 50.001, 10.115, 50.004), 1, 1)], ORIENT=90, CATTSS=1)
    cell.line(22, [(cell.edge([(10.085, 50.065), (10.09, 50.045), (10.108, 50.02), (10.12, 50.012)]), 1)])
    return cell


def update():
    """Moves buoy T1, takes the wreck of 7.4 m away, changes the name of a buoy, and adds a rock."""
    chart, change = harbour(), Cell()
    change.next = 100_000
    find = lambda code, text: next(f for f in chart.features if struct.unpack("<BIBBHHB", f[0][1])[4] == code and text in f[2][1])
    number = lambda feature: struct.unpack("<BIBBHHB", feature[0][1])[1]
    node = find(17, b"T1")[3][1][1:5]
    change.vector(110, [("SGCC", struct.pack("<BHH", 3, 1, 1)), ("SG2D", Cell.places([(10.021, 50.0305)]))], struct.unpack("<I", node)[0], 2, 3)
    change.feature(159, 255, [], {}, number(find(159, b"7.4")), 2, 2)
    change.feature(18, 255, [], {116: "Fairway New", 76: "\x7f"}, number(find(18, b"Fairway")), 2, 3)
    change.point(153, (10.08, 50.007), WATLEV=5)
    return change


if __name__ == "__main__":
    folder = sys.argv[1]
    os.makedirs(folder, exist_ok=True)
    harbour().save(os.path.join(folder, "XX5TEST1.000"))
    update().save(os.path.join(folder, "XX5TEST1.001"), update=1)
