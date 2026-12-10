"""Country borders for offline country lookup (Android assets + web), from Natural Earth (public domain).

python tools/make_countries.py ne_50m_admin_0_countries.geojson
Writes app/src/main/assets/countries.json and web/countries.json:
{"TR": [[lon*100, lat*100, ...ring...], ...], ...}  (0.01 deg = ~1 km; even-odd rule, holes included)
"""
import json, sys

src = json.load(open(sys.argv[1], encoding="utf-8"))
out = {}
for f in src["features"]:
    p = f["properties"]
    code = p.get("ISO_A2_EH") if p.get("ISO_A2") in (None, "-99") else p["ISO_A2"]
    if not code or code == "-99":
        continue
    g = f["geometry"]
    polys = g["coordinates"] if g["type"] == "MultiPolygon" else [g["coordinates"]]
    for poly in polys:
        for ring in poly:
            flat, last = [], None
            for lon, lat in ring:
                pt = (round(lon * 100), round(lat * 100))
                if pt != last:
                    flat += pt
                    last = pt
            if len(flat) >= 8:
                out.setdefault(code, []).append(flat)
data = json.dumps(out, separators=(",", ":"))
for path in ("app/src/main/assets/countries.json", "web/countries.json"):
    open(path, "w", encoding="utf-8").write(data)
print(len(out), "countries", len(data) // 1024, "KB")
