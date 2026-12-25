<p align="center">
  <img src="docs/images/icon.png" width="96" alt="PeakBud app icon">
</p>

<h1 align="center">PeakBud</h1>

<p align="center">Point your phone at the mountains and see their names. Works offline.</p>

<p align="center">
  <a href="https://github.com/1-harshr/PeakBud/releases/latest/download/PeakBud.apk"><b>Download for Android</b></a> ·
  <a href="https://github.com/1-harshr/PeakBud/releases/latest/download/PeakBud-unsigned.ipa"><b>Download for iPhone</b></a> ·
  <a href="https://github.com/1-harshr/PeakBud/releases">All releases</a>
</p>

<p align="center">
  <img src="docs/images/camera.png" width="240" alt="Camera with peak labels">
  <img src="docs/images/home.png" width="240" alt="Home skyline view">
  <img src="docs/images/regions.png" width="240" alt="Hiking areas">
</p>

PeakBud is a hiking companion for Android and iPhone. It uses your GPS position, compass and a downloaded elevation map to work
out which summits are in view, then labels them on the live camera or on a drawn skyline. Once an
area is downloaded, no internet is needed on the trail. What the app sends, and when, is in the
[privacy policy](https://1-harshr.github.io/peakbud/privacy/).

## What it does

| Tab | Purpose |
| --- | --- |
| **Camera** | Full-screen camera with peak names. **Align with camera** matches the skyline the camera sees to the one the map predicts and corrects compass drift; manual nudge stays as a fallback. |
| **Home** | A drawing of the skyline around you, made from the map. Drag to look around, pinch to zoom, tap ⓘ for a key. Works indoors. |
| **Peaks** | Every nearby summit with height, distance, bearing and whether terrain blocks it. |
| **Regions** | Selected ready-made hiking areas, sorted by distance, plus **Near you** and **Download an area**: search a mountain or destination, or enter coordinates to prepare your own offline area. |

Also: a first-run tutorial (Settings → Help), **Demo mode** that runs everything on a made-up landscape and demo
camera footage, light/dark themes, metric or imperial units, landscape layout, and optional crash reporting.

**Download your own area.** In Regions, choose **Download an area**, search for a mountain or place (or enter latitude,
longitude), select the result, review its storage needs, then choose **Download and use**. PeakBud fetches the
terrain for a 30 km view from Mapzen/Tilezen Skadi and named peaks from OpenStreetMap through Overpass, validates
and installs the area, and makes it available offline. Curated areas remain a limited selection; custom areas
are fetched on demand rather than bundled in the APK. Place search and setup require internet; named-peak and
terrain coverage vary. The current pack format supports viewpoints between 55° S and 59° N, away from the date
line. Custom downloads record hashes of HTTPS-fetched data; curated downloads retain their bundled source hashes.
If the public peak-name service is unavailable, the terrain is still saved and a message explains how to retry the names. Completed terrain transfers are retained for retries.

Labels are estimates. Compass interference, GPS error, clouds and trees affect what you actually see.

## How it works

1. **Terrain.** Each area is a set of 1° elevation tiles (Mapzen/Tilezen Skadi, ~30 m) downloaded on demand and
   verified against SHA-256 checksums pinned in the app. Peak names come from GeoNames (CC BY 4.0) and ship in the APK.
2. **Visibility.** For every peak, a sight line is traced across the terrain, accounting for Earth curvature, to decide
   whether a nearer ridge hides it.
3. **Projection.** Peaks are placed on the camera preview using the phone's heading, pitch and roll and the camera's
   real intrinsics from CameraX.
4. **Camera alignment.** The app extracts the mountain–sky boundary from camera frames and registers it against a
   skyline predicted from your location and the terrain only (no reference photos). Ambiguous matches are rejected.
   See [the algorithm and validation notes](docs/camera-alignment-validation.md).

## Install

Every version of both apps is on the [Releases page](https://github.com/1-harshr/PeakBud/releases).

**Android.** Open [PeakBud.apk](https://github.com/1-harshr/PeakBud/releases/latest/download/PeakBud.apk) on the phone and allow the install. Requires
Android 8.0 (API 26) or newer with GPS and a compass; a rear camera is needed for the Camera tab.

**iPhone.** PeakBud isn't in the App Store. Download
[PeakBud-unsigned.ipa](https://github.com/1-harshr/PeakBud/releases/latest/download/PeakBud-unsigned.ipa) and sign it with your own free Apple ID
using AltStore or Sideloadly ([steps and limits](docs/releasing.md#installing-on-an-iphone)). A free Apple ID means the
app has to be refreshed every 7 days.

**From source.**

1. Install Android Studio with JDK 21 and Android SDK Platform 37.
2. Clone the repository and open it in Android Studio.
3. Optional: add `app/google-services.json` from your Firebase project to enable crash reports
   ([setup](docs/firebase.md)). The app builds and runs without it.
4. Run on a device, or from the command line:

```sh
./gradlew :app:assembleDebug                 # build
adb install -r app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:testDebugUnitTest             # unit tests
./gradlew :app:connectedDebugAndroidTest     # instrumented tests (device or emulator)
```

On first launch, grant location and camera, open **Regions**, download an area near you, then try **Camera** or **Home**.

## Project layout

```
app/src/main/java/com/harsh/peakbud/
  core/          terrain engine, geometry, camera projection, skyline alignment (no Android dependencies)
  data/          region catalogue, downloads, HGT terrain reader, peak database, settings
  device/        GPS, orientation sensors, place names
  feature/       Compose screens: camera, home/panorama, tutorial
  telemetry/     Firebase logging and crash reporting
  ui/            theme, design tokens and string helpers
app/src/main/assets/regions/   built-in catalogue, peak lists and credits
tools/catalog/                 script that builds the catalogue from GeoNames and terrain tiles
docs/                          design notes, catalogue, alignment research and validation
```

Kotlin, Jetpack Compose, Material 3, CameraX, coroutines, Room and DataStore. Minimum API 26, target API 36.

## Data and credits

Terrain: Mapzen/Tilezen Skadi (SRTM and other sources, courtesy of the U.S. Geological Survey). Peak names:
[GeoNames](https://www.geonames.org/), CC BY 4.0. Each downloaded area lists its credits in the app.
More detail: [region catalogue](docs/region-catalog.md), [design system](docs/design-system.md),
[implementation status](docs/implementation-status.md).
