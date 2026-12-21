# Preparing and Installing Offline Regions

PeakBud reads real 1 arc-second SRTM HGT elevation files and a named peak catalogue.
The Explorer demo is fictional. The built-in catalogue supplies real peak
snapshots and terrain download links; see [region-catalog.md](region-catalog.md).

## Prepare the source files

1. Download **SRTMGL1 v003** tiles for your region from
   [NASA Earthdata Search](https://search.earthdata.nasa.gov/search?q=SRTMGL1).
   Authentication may be needed on the preparation machine. Unzip the elevation
   files, keeping names such as `N28E083.hgt`. Each supported tile is 25,934,402
   bytes: 3601 × 3601 signed big-endian metre samples referenced to EGM96.
   GeoTIFFs and 1201 × 1201 HGT are not accepted by this initial importer.
2. Include terrain around the observer area out to the entire viewing radius.
   The preparation tool checks the tile list for the expanded rectangle. Actual
   NoData can still occur within these tiles; it remains unknown in the app.
3. Obtain an OSM peak extract over that **expanded terrain area**. For a small
   development region, use an Overpass query such as:

   ```text
   [out:json][timeout:60];
   node["natural"="peak"](27,83,29,85);
   out meta;
   ```

   This is an example extent, not a verified hiking dataset. Respect the
   [public Overpass resource policy](https://dev.overpass-api.de/overpass-doc/en/preface/commons.html).
   Save the JSON as `peaks-overpass.json`. For production packs, use regional OSM
   downloads and an offline extraction pipeline instead of repeated public queries.
4. Create `attribution.txt` with source dataset versions, extraction dates, credits,
   source/download links, and applicable licence notices. For OSM include
   `© OpenStreetMap contributors`, the [ODbL link](https://www.openstreetmap.org/copyright),
   and access to the distributed derived database as applicable. The ZIP includes
   its normalized `peaks.json`; retain the original extract for reproducibility.
   Retain NASA product notices and cite the exact DEM used. Do not label arbitrary
   third-party HGT files as NASA SRTMGL1 v003.
5. Put additional redistribution notices in plain files passed with `--licence`.
   Copernicus heights use a different vertical datum and are not supported by this
   initial EGM96-only format. Do not simply rename a GeoTIFF or mix providers.

## Create a ZIP

Requires Python 3.9 or later; no Python packages or Android native GIS library are
needed. Example for a small **proposed** viewpoint area near Poon Hill:

```sh
python3 tools/prepare-region/prepare.py \
  --id annapurna-demo \
  --name 'Annapurna viewpoints' \
  --version 1 \
  --hgt-dir /path/to/srtm \
  --peaks /path/to/peaks-overpass.json \
  --attribution /path/to/attribution.txt \
  --observer-bounds 28.39,83.68,28.41,83.70 \
  --viewpoint 28.4,83.69 \
  --radius-km 50 \
  --heading 0 \
  --output region-output/annapurna.zip
```

For these bounds, the tool expects `N27E083.hgt`, `N27E084.hgt`, `N28E083.hgt`, and
`N28E084.hgt`. Confirm actual viewpoint coordinates and reference summit identities
before field validation. The example is not evidence that those files have been
downloaded or that the panorama is accurate.

The tool preserves missing summit heights rather than inventing values, keeps raw
height tags and source IDs, counts NoData cells, and hashes every payload file.
All viewing geometry uses sampled terrain heights; published peak heights remain
separate display metadata. The supported observer area is currently a rectangle,
away from the poles/date line, and the maximum viewing radius is 300 km. A pack is
limited to 4 GiB unpacked and 20,000 peaks. DEM samples may include voids; the
app must report incomplete directions and unknown visibility for affected paths.

## Product installation flow

Users choose a named area under **Regions** and tap **Download**. There is no
file-picker import or URL field. See [region-catalog.md](region-catalog.md) for the
built-in source links, bundled peak snapshots, and automated installation.

The preparation instructions above are developer utilities. They are not steps
that hikers need to follow. Existing manually installed packs remain readable
for upgrade compatibility. Pack files, download fragments, and Room metadata stay
in app-private storage, with the selected pack persisted by DataStore.

Before hiking, cold-start the app in airplane mode and open a downloaded region.
Verify that your viewpoint is inside its advertised coverage. GPS satellite
fixes and camera/compass use do not require a terrain web service.

## Distant terrain: planned by what can be seen

An area download holds full-detail terrain for a 30 km view. Terrain farther out
comes as a separate far-view pack, and only the tiles that may be visible from
where you stand are planned. There is no fixed range (no "150 km"): every limit
comes from geometry, the bundled data, or the air.

**How far to look (`Horizon`, `ViewReach`).** With refraction coefficient
k = 0.13 a sight line curves as over an Earth of radius R′ = R/(1 − k). Ground of
height h drops below the horizon beyond √(2R′h), so an eye at height e can see
ground of height h no farther than √(2R′e) + √(2R′h) (sea-level eye to an 8 km
summit: 342 km; 319 km without refraction). The only hard bound is that sum for
Earth's highest ground, Everest at 8,848.86 m (`Horizon.limitM`: 360 km from sea
level, 720 km from the top of Everest); it also bounds pack radii and the
coverage-map "far view" selection.

- Per direction (every quarter degree), `ViewReach` first scans the bundled
  relief table every half cell, each cell taken with its eight neighbours, and
  traces only as far as some cell top (+100 m summit margin) could still rise
  above the horizon. The same scan gives the highest ground still ahead, so a
  sight line stops as soon as nothing farther can clear what is already in front.
- The trace steps 1 % of the distance (≥ 30 m), at most 1 km over downloaded
  terrain and a quarter relief cell elsewhere. Downloaded terrain is used where it
  exists (its height error taken in favour of seeing more); elsewhere each 1/8°
  cell's highest ground (+100 m) is what might show and its lowest what might
  block. About 0.12 s from Mussoorie or from Kala Patthar by Everest (JVM).
- Ground counts only if it also stands out through **clear air** (below).
  Without that, a city on the plains would plan Himalayan tiles 300 km away that
  only exceptionally clean air ever reveals.

**Haze (`Atmosphere`).** Koschmieder: contrast of dark ground against the sky
falls as e^(−τ); it is visible while above 2 %, so the meteorological range is
V = 3.912/β. Aerosol extinction falls with height as e^(−h/1.2 km) (Elterman's
1968 aerosol scale height), integrated along the curved sight line. Reference
ranges are the LOWTRAN/MODTRAN rural model's 23 km ("clear") and 5 km ("hazy").
Planning uses clear air; a peak that hazy air would hide gets a fainter label
(Simple name cards use the quieter detail colour, Classic pins 60 % alpha), and
the Extend view dialog says distant mountains show only on clear days. From
Mussoorie (2,000 m) Nanda Devi at 190 km is visible in clear air but not in haze;
from Delhi the Himalaya are in line of sight but never visible through 23 km air,
so nothing there is planned.

**Detail that can be resolved (`FarDetail`).** A post spacing s at distance d
subtends s/d. One skyline pixel at the default zoom is 100° / 2,400 px (the
skyline's default field of view across the long side of a 1080 × 2400 panel) =
7.3 × 10⁻⁴ rad. Each tile gets the coarsest whole-second spacing dividing a degree
whose north–south length is ≤ d × pixel, d being the nearest distance at which the
tile may show (from `ViewReach`; geometric nearest distance for map-picked tiles),
never finer than 3″. The Terrarium zoom is the coarsest whose pixels are no wider
than a post; the latitude cancels: z = ⌈log₂(2π·6,378,137 / (256 · 30.9 m · p))⌉
(3–4″ → z11, 5–8″ → z10, 9–18″ → z9).

**Source: Mapzen/Tilezen Terrarium tiles** on AWS Open Data
(`https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{z}/{x}/{y}.png`,
height = R·256 + G + B/256 − 32768 m; 256 × 256 8-bit RGB PNG, verified at
z6–z12). Free, already hosted, no key; attribution per the Mapzen terrain tiles
attribution (fetched into each pack's credits) and the AWS registry page
<https://registry.opendata.aws/terrain-tiles/>. A small common-Kotlin PNG reader
(Okio zlib + the five PNG filters) decodes them; platform decoders were avoided
because premultiplied alpha or colour management would corrupt heights packed in
colour bytes. At install each 1° tile is resampled (bilinear between pixel
centres) into an HGT-format grid at its chosen spacing and stored as
`terrain/N..E...hgt` in the FAR pack; heights below sea level are written as 0
(Terrarium includes bathymetry and has no land mask). `HgtTerrain` reads any
square grid whose spacing divides a degree, and `RegionStore.viewTerrain` keeps
the active area's tile, then the finest copy (1″ > 3″ > coarser), so near detail
always wins. FAR packs accept grids of 3″ or coarser; a plan holds at most 248
tiles (the 250-file manifest limit), nearest first.

Sizes, measured with HEAD requests (old = the previous 150 km plan of 1″ Skadi
tiles downloaded and kept at 3″):

| Spot | Old download / stored | New download / stored | New reach |
| --- | --- | --- | --- |
| Mussoorie 30.46, 78.07 (2,000 m) | 10 tiles, 123 MB / 29 MB | 13 tiles, 521 Terrarium tiles, 30 MB / 30 MB | 280 km |
| Gornergrat 45.983, 7.785 (3,090 m) | 14 tiles, 167 MB / 40 MB | 14 tiles, 731 Terrarium tiles, 90 MB / 33 MB | 234 km |

The plan's download size is an estimate (94 kB per Terrarium tile, the mean of
those 3,186 tiles).

**Far peak names (`WorldPeaks`).** `shared/assets/regions/world-peaks.tsv.gz`
(about 0.85 MB, 41,000 summits) is built by `tools/peaks/build_peaks.py` from
Wikidata (CC0) via SPARQL. Rule: with a stated prominence P, keep the summit when
P ≥ 30 km × 7.3 × 10⁻⁴ ≈ 22 m (it stands out as its own top somewhere beyond the
area's own 30 km); without one, keep it when its height is within the relief
table's own uncertainty (40 m step + 100 m margin) of its cell's top. Records
within 250 m, or with the same name within 2.6 km (arc-minute coordinates), are
one summit. In the view, world summits on downloaded tiles are merged with the
packs' OpenStreetMap peaks by the same rule (the pack's record wins and borrows
the world height if it has none); the terrain engine then decides visibility as
for any peak. Android unpacks `.gz` assets, so `WorldPeaks.load` (like
`Relief.load`) reads either form.

- The relief table is `shared/assets/regions/relief.bin.gz` (about 0.8 MB), built
  by `tools/relief/build_relief.py` from the USGS GMTED2010 30″ maximum and
  minimum statistics (public domain). If it can't be read, the plan falls back to
  every tile within 120 km.
- Known limits: the 30″ relief reads sharp summits low (Matterhorn's cell tops at
  4,180 m against 4,478 m), more than the 100 m margin; Terrarium tiles are
  fetched for whole 1° tiles, not only their visible parts.

## Archive contract

```text
manifest.json
terrain/N28E083.hgt
terrain/...
peaks.json
attribution.txt
licences/optional-notice.txt
```

`manifest.json` contains schema version 1, region ID/name/version, EPSG:4326,
EGM96, observer and terrain bounds, radius in metres, default viewpoint/heading,
source information, preparation timestamp, and a `files` array of
`{path, size, sha256}`. All payload files must be listed; `manifest.json` itself
is not listed. Directory traversal, unexpected payload files, duplicates, and
incomplete required tile lists are rejected.

`peaks.json` is an array of `{id, name, latitude, longitude, elevationM, source}`.
The preparation tool also retains raw elevations, localized names, and OSM object
versions where available. `elevationM` may be null. Longitude is east-positive;
latitude is north-positive. All heights and distances in pack files use metres.

## Verification

```sh
./gradlew :app:checkDebugAarMetadata :app:assembleDebug :app:testDebugUnitTest
python3 -m unittest discover -s tools/prepare-region -p 'test_*.py'
python3 tools/check-room-schema.py
```

If Gradle cannot start in a restricted environment, `python3 tools/check-core.py`
compiles the actual platform-independent Kotlin sources and runs their JUnit
suite using already cached Maven artifacts. `check-room-schema.py` separately
checks the exported tables and actual DAO SQL in host SQLite. These do not replace
Android build, Room runtime, emulator, or hardware verification. Set `JAVA_HOME` to a JDK 21 install
for that fallback when the default system JDK is newer.
