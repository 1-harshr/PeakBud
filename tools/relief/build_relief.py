#!/usr/bin/env python3
"""Build shared/assets/regions/relief.bin.gz, the coarse worldwide relief table the app uses to judge how far a spot can see.

Input: the USGS GMTED2010 30 arc-second maximum and minimum statistic grids (public domain), as downloaded:
  https://edcintl.cr.usgs.gov/downloads/sciweb1/shared/topo/downloads/GMTED/Grid_ZipFiles/mx30_grd.zip
  https://edcintl.cr.usgs.gov/downloads/sciweb1/shared/topo/downloads/GMTED/Grid_ZipFiles/mi30_grd.zip

Needs numpy and rasterio (for example: uv venv && uv pip install numpy rasterio).
Usage: build_relief.py mx30_grd.zip mi30_grd.zip output.bin.gz

For every 1/8 degree cell from 56 S to 60 N it records the highest and lowest ground in 40 m steps (highest rounded up,
lowest rounded down). Cells that are exactly 0 m throughout are taken as sea. Each cell also takes in the samples just across its edges, so a summit on a cell border counts
for both cells. The format is described in shared/src/commonMain/kotlin/com/harsh/peakbud/data/terrain/Relief.kt.
"""
import gzip
import sys
import zipfile

import numpy as np
import rasterio
from rasterio.windows import Window

CELLS = 8          # cells per degree
SOUTH, NORTH = -56, 60
STEP, BASE = 40, 500
SEA = 255


def grid_path(zip_path):
    """GDAL path of the ArcInfo grid inside a GMTED zip (the folder that holds hdr.adf)."""
    with zipfile.ZipFile(zip_path) as archive:
        header = next(n for n in archive.namelist() if n.lower().endswith("hdr.adf"))
    return f"/vsizip/{zip_path}/{header.rsplit('/', 1)[0]}"


def band(dataset, latitude):
    """Samples whose centres lie in the 1 degree band [latitude, latitude + 1], plus one more on every side (longitude
    wraps at 180 degrees; beyond the grid's ends counts as sea), south row first."""
    top = dataset.bounds.top
    first = int(round((top - (latitude + 1)) * 120))       # first row whose centre is below latitude + 1
    rows = range(first - 1, first + 121)
    nodata = int(dataset.nodata)
    out = np.full((len(rows), dataset.width + 2), nodata, dtype=np.int32)
    inside = [r for r in rows if 0 <= r < dataset.height]
    if inside:
        values = dataset.read(1, window=Window(0, inside[0], dataset.width, len(inside))).astype(np.int32)
        at = inside[0] - rows.start
        out[at: at + len(inside), 1:-1] = values
        out[at: at + len(inside), 0] = values[:, -1]
        out[at: at + len(inside), -1] = values[:, 0]
    return np.flipud(out), nodata


def cell_stats(values, nodata, highest):
    """Highest (or lowest) sample of each 1/8 degree cell, taking in one sample beyond each edge; NaN where all is sea."""
    rows, cols = values.shape
    assert (rows - 2) % CELLS == 0 and (cols - 2) % (360 * CELLS) == 0, values.shape
    fill = -np.inf if highest else np.inf
    data = np.where(values == nodata, fill, values.astype(np.float64))
    pick = np.maximum if highest else np.minimum
    # Spread every sample to its 8 neighbours, then drop the margin: each cell then sees its border samples.
    spread = data[1:-1, 1:-1].copy()
    for dy in (-1, 0, 1):
        for dx in (-1, 0, 1):
            spread = pick(spread, data[1 + dy: rows - 1 + dy, 1 + dx: cols - 1 + dx])
    per_row, per_col = (rows - 2) // CELLS, (cols - 2) // (360 * CELLS)
    blocks = spread.reshape(CELLS, per_row, 360 * CELLS, per_col)
    out = blocks.max(axis=(1, 3)) if highest else blocks.min(axis=(1, 3))
    out[np.isinf(out)] = np.nan
    return out


def main(max_zip, min_zip, output):
    with rasterio.open(grid_path(max_zip)) as highs, rasterio.open(grid_path(min_zip)) as lows:
        assert abs(highs.res[0] - 1 / 120) < 1e-9 and highs.res == lows.res, highs.res
        bitmap = bytearray(((NORTH - SOUTH) * 360 + 7) // 8)
        tiles = []
        for index_lat, latitude in enumerate(range(SOUTH, NORTH)):
            high_values, high_nodata = band(highs, latitude)
            low_values, low_nodata = band(lows, latitude)
            high = cell_stats(high_values, high_nodata, True)
            low = cell_stats(low_values, low_nodata, False)
            # GMTED stores the open sea as 0 m, not as no data: a cell that is exactly 0 m at both ends is sea.
            sea = (high == 0) & (low == 0)
            high[sea] = np.nan
            low[sea] = np.nan
            for longitude in range(-180, 180):
                columns = slice((longitude + 180) * CELLS, (longitude + 181) * CELLS)
                h, l = high[:, columns], low[:, columns]
                if np.isnan(h).all():
                    continue
                hi = np.where(np.isnan(h), SEA, np.clip(np.ceil((h + BASE) / STEP), 0, 254)).astype(np.uint8)
                lo = np.where(np.isnan(l) | np.isnan(h), SEA, np.clip(np.floor((l + BASE) / STEP), 0, 254)).astype(np.uint8)
                hi[np.isnan(l)] = SEA
                i = index_lat * 360 + longitude + 180
                bitmap[i // 8] |= 1 << (i % 8)
                tiles.append(hi.tobytes() + lo.tobytes())
            print(f"{latitude:+d}: {len(tiles)} land tiles so far", file=sys.stderr)
    payload = b"PBRF" + bytes([1, CELLS]) + bytes(bitmap) + b"".join(tiles)
    with gzip.open(output, "wb", compresslevel=9) as out:
        out.write(payload)
    print(f"{len(tiles)} land tiles, {len(payload)} bytes before compression", file=sys.stderr)


if __name__ == "__main__":
    if len(sys.argv) != 4:
        sys.exit(__doc__)
    main(*sys.argv[1:])
