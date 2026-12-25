"""Makes charts/src/commonMain/kotlin/aob/gis/charts/S57Names.kt from the tables that come with GDAL (MIT license).

Needs the files s57objectclasses.csv, s57attributes.csv and s57expectedinput.csv in the folder given as the first argument,
usually /usr/share/gdal. Run it from the root of the repository.
"""
import csv, os, sys

folder = sys.argv[1] if len(sys.argv) > 1 else "/usr/share/gdal"
read = lambda name: list(csv.DictReader(open(os.path.join(folder, name), encoding="latin-1"), skipinitialspace=True))
clean = lambda text: " ".join(text.replace("$", "").replace('"', "").split())
capital = lambda text: text[:1].upper() + text[1:]

# From 17000 on, there are the classes of inland charts. Classes with $ are for paper charts.
classes = [r for r in read("s57objectclasses.csv") if r["Code"].isdigit() and 0 < int(r["Code"]) < 17000 and "$" not in r["Acronym"]]
attributes = [r for r in read("s57attributes.csv") if r["Code"].isdigit() and 0 < int(r["Code"]) < 17000 and "$" not in r["Acronym"]]
values = {}
for r in read("s57expectedinput.csv"):
    if int(r["Code"]) < 17000:
        values.setdefault(int(r["Code"]), []).append(f"{r['ID']} {clean(r['Meaning']).replace('|', '/')}")

with open("charts/src/commonMain/kotlin/aob/gis/charts/S57Names.kt", "w", encoding="utf-8") as out:
    out.write("package aob.gis.charts\n\n// Made by tools/s57_catalogue.py from the tables of GDAL. Don't change it by hand.\n\n")
    out.write("/** The object classes of S-57, one per line: number, short name, name. */\n")
    out.write('internal const val S57_CLASSES: String = """')
    out.write("\n".join(f"{r['Code']} {r['Acronym']} {capital(clean(r['ObjectClass']))}" for r in classes))
    out.write('"""\n\n/** The attributes in the same way, then the meaning of each number that a value can have. */\n')
    out.write('internal const val S57_ATTRIBUTES: String = """')
    out.write("\n".join("|".join([f"{r['Code']} {r['Acronym']} {capital(clean(r['Attribute']))}"] + values.get(int(r["Code"]), []))
                        for r in attributes))
    out.write('"""\n')
