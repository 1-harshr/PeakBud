#!/usr/bin/env python3
"""Build shared/assets/regions/world-peaks.tsv.gz, the bundled list of major summits the app names in distant terrain.

Source: Wikidata (all structured data CC0), via the public SPARQL endpoint https://query.wikidata.org/sparql.
Usage: build_peaks.py relief.bin.gz output.tsv.gz [cache-directory]
(relief.bin.gz is shared/assets/regions/relief.bin.gz; the cache keeps query answers between runs.)

Candidates are items with a coordinate that are mountains, summits, hills or volcanoes, or that state a topographic
prominence. Which to keep is decided from data, not a count:

* With a stated prominence P, a summit stands out as its own top on a skyline seen from distance d while P / d is at
  least one pixel. Distant terrain begins where a hiking area's own 30 km of terrain ends, and one skyline pixel is
  100 degrees / 2400 px (FarDetail.PIXEL_RAD in the app), so the summit is kept when P >= 30 km x 7.27e-4 = 22 m: it can
  be told apart somewhere in distant terrain.
* Without a stated prominence there is nothing to measure a summit against but the bundled relief table, which the
  app also uses to decide what may be seen: the summit is kept when the table cannot tell it from the top of its 1/8
  degree cell, i.e. its elevation is within the table's own uncertainty of the cell's highest ground (the 40 m rounding
  step plus the 100 m by which its 30" source reads sharp summits low, ViewReach.SUMMIT_MARGIN_M). Lower summits in
  the cell are spurs of that top as far as any data here can say. Items with neither prominence nor elevation are
  left out.

Names: English label, else the language-neutral ("mul") label, else the first of a few widely used languages.
"""
import csv
import gzip
import io
import json
import math
import os
import struct
import sys
import time
import urllib.parse
import urllib.request

ENDPOINT = "https://query.wikidata.org/sparql"
AGENT = "PeakBudTools/1.0 (world peak list builder)"
CLASSES = ["Q8502", "Q207326", "Q54050", "Q8072"]  # mountain, summit, hill, volcano
LANGUAGES = ["en", "mul", "de", "fr", "it", "es", "pt", "hi", "ne", "ja", "zh", "ru", "pl", "sv", "nb"]

AREA_RADIUS_M = 30_000.0              # DownloadArea.RADIUS_M
PIXEL_RAD = math.radians(100.0 / 2400.0)  # FarDetail.PIXEL_RAD
MIN_PROMINENCE_M = AREA_RADIUS_M * PIXEL_RAD

# Relief table (see Relief.kt): "PBRF", version, cells per degree, land bitmap from 56 S, then 64 high + 64 low per tile.
SOUTH, NORTH, STEP, BASE, SEA = -56, 60, 40, 500, 255
SUMMIT_MARGIN = 100  # ViewReach.SUMMIT_MARGIN_M


def query(text, cache, name):
    path = os.path.join(cache, name + ".csv")
    if not os.path.exists(path):
        url = ENDPOINT + "?" + urllib.parse.urlencode({"query": text})
        request = urllib.request.Request(url, headers={"Accept": "text/csv", "User-Agent": AGENT})
        for attempt in range(4):
            try:
                with urllib.request.urlopen(request, timeout=300) as response:
                    data = response.read()
                break
            except Exception:
                if attempt == 3:
                    raise
                time.sleep(10 * (attempt + 1))
        with open(path, "wb") as out:
            out.write(data)
    with open(path, newline="", encoding="utf-8") as f:
        return list(csv.DictReader(f))


def qid(uri):
    return int(uri.rsplit("/Q", 1)[1])


def read_relief(path):
    raw = gzip.open(path).read()
    assert raw[:4] == b"PBRF" and raw[4] == 1
    cells = raw[5]
    rows = NORTH - SOUTH
    bitmap = raw[6:6 + (rows * 360 + 7) // 8]
    body = raw[6 + len(bitmap):]
    first, land = {}, 0
    for i in range(rows * 360):
        if bitmap[i // 8] >> (i % 8) & 1:
            first[i] = land * 2 * cells * cells
            land += 1

    def highest(lat, lon):
        la, lo = math.floor(lat), math.floor(lon)
        if not SOUTH <= la < NORTH:
            return None
        start = first.get((la - SOUTH) * 360 + lo + 180)
        if start is None:
            return None
        r = min(int((lat - la) * cells), cells - 1)
        c = min(int((lon - lo) * cells), cells - 1)
        v = body[start + r * cells + c]
        return None if v == SEA else v * STEP - BASE
    return highest


def distance(a, b):
    p, q = math.radians(a["lat"]), math.radians(b["lat"])
    h = math.sin((q - p) / 2) ** 2 + math.cos(p) * math.cos(q) * math.sin(math.radians(b["lon"] - a["lon"]) / 2) ** 2
    return 2 * 6_371_008.8 * math.asin(math.sqrt(min(1.0, h)))


def normalized(name):
    """Same rule as normalizedName in WorldPeaks.kt: letters and digits, lower case, without a leading Mount/Mt/Monte/Mont/Piz."""
    words = "".join(c if c.isalnum() else " " for c in name.lower()).split()
    if len(words) > 1 and words[0] in ("mount", "mt", "monte", "mont", "piz"):
        words = words[1:]
    return "".join(words)


def main():
    relief_path, output = sys.argv[1], sys.argv[2]
    cache = sys.argv[3] if len(sys.argv) > 3 else "peaks-cache"
    os.makedirs(cache, exist_ok=True)
    highest = read_relief(relief_path)

    items = {}
    def add(rows):
        for row in rows:
            point = row["coord"]
            if not point.startswith("Point("):
                continue
            lon, lat = map(float, point[6:-1].split())
            item = items.setdefault(qid(row["i"]), {"lat": lat, "lon": lon, "ele": None, "prom": None})
            for key in ("ele", "prom"):
                if row.get(key):
                    value = float(row[key])
                    item[key] = value if item[key] is None else max(item[key], value)

    # Normalised (psn:) quantities are in metres whatever unit the statement used.
    add(query("SELECT ?i ?prom ?ele ?coord WHERE { ?i p:P2660/psn:P2660/wikibase:quantityAmount ?prom ; wdt:P625 ?coord . "
              "OPTIONAL { ?i p:P2044/psn:P2044/wikibase:quantityAmount ?ele } }", cache, "prominence"))
    for c in CLASSES:
        add(query(f"SELECT ?i ?ele ?coord WHERE {{ ?i wdt:P31 wd:{c} ; wdt:P625 ?coord ; p:P2044/psn:P2044/wikibase:quantityAmount ?ele . }}",
                  cache, "class-" + c))

    kept = {}
    for key, item in items.items():
        if not (-90 <= item["lat"] <= 90 and -180 <= item["lon"] <= 180):
            continue
        if item["prom"] is not None:
            if item["prom"] >= MIN_PROMINENCE_M:
                kept[key] = item
        elif item["ele"] is not None:
            top = highest(item["lat"], item["lon"])
            if top is not None and item["ele"] >= top - STEP - SUMMIT_MARGIN:
                kept[key] = item

    names = {}
    for language in LANGUAGES:
        rows = query(f'SELECT ?i ?l WHERE {{ {{ ?i p:P2660 [] }} UNION {{ VALUES ?c {{ {" ".join("wd:" + c for c in CLASSES)} }} ?i wdt:P31 ?c ; wdt:P2044 [] }} '
                     f'?i wdt:P625 [] ; rdfs:label ?l . FILTER(LANG(?l) = "{language}") }}', cache, "labels-" + language)
        for row in rows:
            names.setdefault(qid(row["i"]), " ".join(row["l"].split()))

    # One record per summit: Wikidata sometimes holds the same top twice (a mountain and its summit, or a duplicate item).
    # Records are the same summit within 250 m whatever their names (the app snaps every name to the highest ground
    # within 250 m), or within 2.6 km under the same name (arc-minute coordinates); see SAME_SUMMIT_M and SAME_NAME_M in
    # WorldPeaks.kt. The record with a stated prominence, then the larger one, then the older item, is kept.
    named = {k: v for k, v in kept.items() if names.get(k) and len(names[k]) <= 200 and "\t" not in names[k]}
    order = sorted(named, key=lambda k: (named[k]["prom"] is None, -(named[k]["prom"] or 0), -(named[k]["ele"] or 0), k))
    grid, final = {}, []
    for key in order:
        item = named[key]
        cell = (math.floor(item["lat"] / 0.025), math.floor(item["lon"] / 0.025))
        key_name = normalized(names[key])
        duplicate = False
        for dy in (-1, 0, 1):
            for dx in (-1, 0, 1):
                for other in grid.get((cell[0] + dy, cell[1] + dx), []):
                    d = distance(item, named[other])
                    if d <= 250 or d <= 2600 and normalized(names[other]) == key_name:
                        duplicate = True
        if not duplicate:
            grid.setdefault(cell, []).append(key)
            final.append(key)

    lines = ["qid\tname\tlatitude\tlongitude\televationM\tprominenceM"]
    for key in sorted(final, key=lambda k: (named[k]["lat"], named[k]["lon"])):
        name = names[key]
        item = named[key]
        ele = "" if item["ele"] is None or not -500 <= item["ele"] <= 10000 else str(round(item["ele"]))
        prom = "" if item["prom"] is None else str(round(item["prom"]))
        lines.append(f"{key}\t{name}\t{item['lat']:.4f}\t{item['lon']:.4f}\t{ele}\t{prom}")
    data = ("\n".join(lines) + "\n").encode("utf-8")
    with open(output, "wb") as out:
        out.write(gzip.compress(data, compresslevel=9, mtime=0))
    with_prom = sum(1 for line in lines[1:] if line.rsplit("\t", 1)[1])
    print(f"{len(lines) - 1} summits ({with_prom} by prominence >= {MIN_PROMINENCE_M:.0f} m, "
          f"{len(lines) - 1 - with_prom} within the relief uncertainty of their cell top); {len(data)} bytes raw, "
          f"{os.path.getsize(output)} gzip", file=sys.stderr)


if __name__ == "__main__":
    main()
