# PeakBud Simple UI ("Slate") — redesign

A second, complete interface for PeakBud. When **Settings › Mode** is *Simple*, the whole app renders with this
UI and theme; *Classic* is the forest green UI. Everyone starts in Simple, which is called
**Basic** on screen ("Simple" in this document and the code). Both share one `PanoramaViewModel`, the
terrain engine, the camera preview and the drawn skyline — only the screens, chrome and colours differ.

Why tie it to the existing Simple/Full switch rather than a separate "Interface" setting: Simple mode already means
"only the peaks that matter, advanced tools tucked away" (`simplePeaks()`); a casual UI that still showed Full's
data, or a Full data set in a casual UI, would be two half-modes. One switch, two clear products.

## Principles

1. **One screen, one question.** "What is that peak next to me called?" The main screen is the mountains, full
   screen, each named peak labelled with its name and how much higher or lower it is than you. No bearings, angles,
   accuracy, coverage or credits; no cards or lists over the view.
2. **Full screen, full context.** The skyline is edge to edge like the camera — never a card or half-screen panel.
3. **Normal app, light first.** Cool neutral greys, white cards, one restrained accent. Dark variant mirrors it.
4. **Landscape first, stock parts.** Simple holds landscape (Skyline and Camera, and its pages, so it never flips
   while you navigate). Controls are each platform's own; on Android, stock Material 3 Expressive (see
   [design-system.md](design-system.md#android-controls)), coloured only through the Slate colour scheme.
5. **Your level is the reference.** A thin dashed "your height" line runs across the view at eye level (0°):
   peaks above it are higher than you, below it lower.
6. **Readable.** Body 15–17 sp, WCAG AA (≥ 4.5:1) for every text pair, 48 dp touch targets, 16–24 dp spacing.

## Palette

Accent: **slate blue `#2F5DA8`**. Blue reads as "sky / calm / system" rather than "brand", it is the most
common accent in everyday apps (so the app feels native), it separates clearly from the green/brown of mountain
photos so the accent never blends into the scene, and it is distinct from the amber we keep for warnings.

| Role | Light | Dark |
|---|---|---|
| background | `#F5F6F8` | `#111317` |
| surface (cards, sheets) | `#FFFFFF` | `#181B20` |
| surfaceContainer / High / Highest | `#EEF0F3` / `#E8EBEF` / `#E1E5EA` | `#1E2228` / `#262A31` / `#2F343C` |
| onBackground / onSurface | `#1A1D23` | `#E6E8EC` |
| onSurfaceVariant (secondary text) | `#5A6270` | `#A7AFBB` |
| outlineVariant (dividers) | `#DDE1E7` | `#353A42` |
| primary / onPrimary | `#2F5DA8` / `#FFFFFF` | `#9DB8EE` / `#0E2A5A` |
| primaryContainer / on | `#DCE6F7` / `#0F2A57` | `#26437A` / `#DCE6F7` |
| tertiary (warning) container / on | `#FBEBC8` / `#3A2600` | `#5A3E00` / `#FBEBC8` |
| error container / on | `#FDE3E1` / `#5A0F0A` | `#8C1D18` / `#FFDAD6` |

Contrast (WCAG 2.x), verified by `SimpleDesignContrastTest`:

| Pair | Light | Dark |
|---|---|---|
| onSurface on surface | 16.9 | 14.1 |
| onBackground on background | 15.6 | 15.2 |
| secondary text on surface / containerHigh | 6.2 / 5.1 | 7.8 / 6.5 |
| onPrimary on primary (buttons) | 6.5 | 7.0 |
| primary text on surface | 6.5 | 8.7 |
| onPrimaryContainer on primaryContainer | 11.2 | 7.7 |
| warning / error containers | 12.2 / 11.4 | 8.4 / 7.1 |

**Skyline scene:** sky `#DCE8F5 → #EEF3F9 → #F6F8FB` (dark `#141A24 → #1A2230 → #202A38`), ridges slate
`#9AA9BC → #55657A` (dark `#46546A → #1E2734`), compass ruler text `#4A5363` (6.2:1 on the sky; dark `#B5BECB`, 7.7:1).

**Peak labels:** upright white name cards (`#FFFFFF`, 96 % opaque) with `#1A1D23` names (16.9:1, ≥ 15:1 over any
photo), a soft shadow, a thin stick and a small white dot with a dark rim — names only, no heights. Legible over snow
(the shadow and rim separate it) and over rock/sky. The focused peak gets an accent outline. When labels would
collide the less important one is lifted a row or left out (`SimplePins.layout`, unit-tested).

## Type scale (system sans)

| Role | Size / line | Weight | Use |
|---|---|---|---|
| headlineSmall | 26 / 32 | SemiBold | Pointed peak name, sheet titles |
| titleLarge | 22 / 28 | SemiBold | Screen titles |
| titleMedium | 17 / 24 | SemiBold | List row titles |
| bodyLarge | 17 / 24 | Regular | Primary text |
| bodyMedium | 15 / 22 | Regular | Secondary text |
| bodySmall | 13 / 18 | Regular | Captions, canvas label text |
| labelLarge | 15 / 20 | Medium | Buttons |

## Spacing and shape tokens (`SimpleSpace`, `SimpleRadius`)

Space: 4, 8, 12, 16 (screen margin), 24 (section gap), 32. Radius: 10 (small), 14 (buttons/fields),
20 (cards, view frame), 28 (sheets). Elevation: cards are flat (colour separates them); only floating view
buttons have a 2 dp shadow.

## Components

- **Navigation** (Android) — landscape: a collapsed **WideNavigationRail** on the start edge, solid so its labels stay
  readable, with the two destinations *Skyline* / *Camera* (filled icon when selected, labelled) centred, *Search* at
  its head (skyline only) and *Settings* at its foot. A rail rather than a bottom bar because in landscape height is
  the scarce axis: a bar would take 64 dp of ~410 dp, the rail takes 96 dp of ~900 dp, and the top and bottom of the
  view stay clear. Settings stays an action, not a third destination: it
  is a page you visit, not a way of looking. Portrait fallback (only if the lock is refused, e.g. iPad Split View):
  a bottom **ShortNavigationBar** with the same two items, Settings as a top-right IconButton, Follow phone above the bar.
  Over the camera the controls use the dark Slate scheme so they read on any photo.
- **Snackbar** — stock Material 3 `Snackbar` (one line + action, optional second action or close): messages,
  area switched (*Undo*, ✕), location off (*Use my location*), no area (*Download · size* / *Choose an area*),
  download progress (*Cancel*), empty filter (*Show all*). Bottom-centre of the view, at most 480 dp wide.
- **Eye line** — dashed 1.5 dp white line with a faint dark shadow (`EyeLineColors`), labelled just above its start
  "You · 3,109 m" (feet when chosen) in small light text (90 % of axis size) with a thin dark halo and a soft shadow —
  no pill. Tests check ≥ 4.5:1 for the text against its halo over pale sky, snow, haze and dark rock. The label keeps
  clear of the rail and side cutout (`LocalViewStartInset`).
- **PeakSheet** — landscape: a 300 dp card at the end edge (close button, system back), so the peak stays visible
  beside it; portrait: stock ModalBottomSheet.
- **Pages** — stock Scaffold + TopAppBar with a back arrow.
- **SettingsGroup / LinkRow / SwitchRow / ChoiceRow** — Settings rows (`ui/platform/Rows.kt`): Material's segmented list on
  Android. No explanations under the rows, except for crash reports.
- **SimplePins** — upright name labels (canvas), shared by skyline and camera.

### iOS

What floats over the mountains and the pages around them are the system's own on iOS; Android draws its Material
versions, and the skyline, circle, camera, coverage map, tutorial and photo page are shared. Each shared screen asks for
the system version first and draws its own when there is none (`if (!NativeGlassButton(…)) IconButton(…)`,
`platform/NativeUi.kt`, null on Android).

- **Tab bar**: `UITabBar` (Liquid Glass on iOS 26), filled symbol and a darker accent for the selected tab.
- **Floating buttons and notices**: Liquid Glass with SF Symbols (`NativeControls.swift`). Compose lays them out and
  Swift draws them at that place, so a new button needs a symbol in `sfSymbol`. Before iOS 26: blurred material.
- **Settings, Browse areas, Choose a spot, credits, Location details, treks, Extend view, Classic's peak**: system
  sheets with a grouped list (`NativePages.swift`), described row by row in `ui/system/`. A new setting goes there and
  in the Material screen. The state stays in the view model.
- **Delete**: a system alert, Cancel and a red Delete. **Regions' row menu**: a system menu.
- **Basic's peak card stays a Compose card** in landscape: a system sheet takes the full height and hides the mountain.

## Screens

### 1. Main — full screen
- The view fills the whole display, behind the status bar:
  - *Skyline*: the drawn panorama, pale sky and slate ridges, upright name labels. Removed vs Classic: bearing ruler,
    angle grid, level-horizon line, range caption, ⋮ menu (share, choose spot, info), locate button, header with
    app name/place/accuracy, tab bar.
  - *Camera*: live preview, upright name labels. Removed: alignment control, drag-to-nudge, horizon line,
    heading/location chips, full-screen toggle, compass sheet, tab bar. Blocking notices (camera permission,
    location, no area) remain.
- Landscape, immersive (system bars hidden on the main view). Over it: the navigation rail and snackbars. Nothing else.
- **Framing (landscape):** the skyline's vertical window maps to 36–76 % of the height (portrait/Classic: 45–75 %),
  giving the relief more of the short screen while leaving two label rows above; labels never sit under the rail.
- **Following:** the skyline turns with the phone from the start. A drag lets go of it; only then a compass button
  appears bottom-right, to take it back.
- **Zoom chip (Skyline only):** shown only while pinched away from the starting view (100° = 1×, `SimpleZoom`): how far
  ("0.8×", "1.5×", "2×"), and a tap goes back to 1×. Camera has none: its preview does not zoom.
- **Search:** a magnifier at the top of the skyline in both modes, online or not (Basic: beside Settings, or first on the
  Android rail; Classic: in Home's header). It opens "Choose a spot". Not on the camera, in Demo mode or in full screen.
- **Classic Home** has no ⋮ menu: Full screen and Share this view are buttons above the compass at the bottom right
  (two rows in landscape). The "What you're seeing" guide is gone.
- **Online:** after choosing a place, a pill with its name at the bottom left, clear of the names, whose
  ✕ goes back to where you are. Turning online off and the view distance are in Settings.
- **Notices:** one at a time, most important first; the next shows when it goes.
- **Compass letters (Skyline):** N, NE, E … NW at their true bearings along the top edge, in the eye-line label's
  quiet style (small light text, thin dark halo); skipped where they would touch a peak label or the rail.
- **Eye line** at 0° elevation on both views (the camera line follows the phone's roll; checked in landscape on the emulator).
- **Labels:** name plus the signed height difference to where you stand — "Dom  +1,436 m", "Bodmen  −576 m" —
  the difference smaller (85 %) and in the secondary colour. Tap a label for the Peak sheet.
- **Height filter** (Settings › Peaks to show): *All visible* / *Higher than me* (default) /
  *500 m+ above me* ("1,600 ft+" in imperial), saved in `Preferences.heightFilter`; drives the skyline and camera
  labels (`simpleUiPeaks`). If it leaves nothing (e.g. on a summit), one snackbar line: "No peaks higher than you
  here" · *Show all*.
- **Depth (skyline):** ridges are drawn in distance bands (0–2, 2–5, 5–12, 12–30, 30–70, 70+ km, computed in the
  same terrain ray march — `DepthBands`, `DepthLayers`), far to near. Near bands are dark slate, far ones blend on a
  log scale (1–100 km) toward a pale haze close to the sky; each band gets a thin light crest line, except where a
  band's top is only its far boundary (a slope running on across it: `DepthBands.isRidge`), which removes most fake
  crests. Labels of far peaks are up to 15 % smaller. Depth is **Simple-only**; Classic still draws one fill.
  Night: near `#10151C`, haze `#2A3546` (contrast against the night sky is low by nature; crests carry the shape).
- Nothing to show (no area, or outside every downloaded one): one card, `EmptyViewCard` — "See the names of the peaks
  around you" · **See peaks now** (online; says what it shares) · *Download for offline · size*.

### 2. Peak (side card / sheet)
Name, "12 km away", "4,545 m · 1,436 m above you" ("… below you", "About your height" within 10 m), then *Find in camera* (from Skyline only; in Camera you are already looking at it) and *Open in Maps*.

### Photo
*Photo* is the last tab in Classic. It opens the photo picker over the current view and names the peaks in the photo
chosen. Basic has no Photo. It is not beside the shutter.

### 3. Settings (page)
- **Mode**: *Basic* / *Classic*, first and in the same place in both modes. Mode, Peaks to show and Appearance are
  dropdowns (`ChoiceRow`); rows carry no explanations, except what crash reports leave out.
- **Peaks to show** (height filter), **Online view** and, while it is on, **View distance**.
- **Hiking areas**: download progress (Cancel); the recommended area + Download; downloaded areas (tap to use, delete
  with confirm); *Browse areas and treks*.
- **Display**: Appearance (Device / Light / Dark), Feet and miles, True heights.
- **Help and privacy**: Tutorial, crash reports switch (kept in plain sight: it is the consent control).
- *Map credits* (the only place credits appear in Simple).
Removed vs Classic: maybe-visible peaks, follow tilt, demo mode, phone height, coverage map, About/developer text,
report-an-issue, data-source disclaimer.

### 4. Browse areas and treks (page)
Search field and one list of areas and treks (closest first when located; at the same distance, areas before treks): name, country · size, one button
(Download / Use / In use).

### What to download first (`AreaRecommendation`)
Shown on the main view whenever there is nothing to show (first launch, or outside every downloaded area), as one
card, and at the top of Settings › Hiking areas. Worked out off the main thread from the bundled relief table, the
catalogue and the around-me plan (about 0.1–0.2 s on a phone, ~1 s on a loaded emulator):
1. **Inside a catalogue area** → that area. A trek whose terrain merely covers the spot never wins over an area.
2. **Mountains in view** — sight lines over the relief table ([ViewReach], out to 150 km) find ground ≥ 1,000 m
   above yours (`MIN_RISE_M`) standing ≥ 1° above the horizontal after the Earth's curve (`MIN_ELEVATION_DEG`):
   - some within 30 km (the around-me radius) → "Mountains around you" · *The area around you* · N named peaks · size;
   - all farther out (Saharanpur, Roorkee facing the Garhwal Himalaya) → "From here you can see mountains up to
     150 km away" · *This view* · one total size (around-me pack + the far tiles in view, estimated where unpinned).
     Download installs the around-me pack, then plans the far view again from the downloaded ground and installs it.
3. **Nothing worth seeing** (Delhi) → "No mountains around you" and the three nearest catalogue areas, each with
   distance, size and *Download*.
With nothing worth seeing the card offers *Browse areas and treks* first. Ground is a good GPS altitude (vertical accuracy ≤ 30 m) or else the
lowest ground of the relief cell. Classic keeps its Regions list; it only hides the around-me card when there is
nothing to see.

### Navigation
Main → Settings → Browse areas as a page stack (or Main → Browse areas from the card); system back pops to where you came from (and leaves Camera for Skyline on Main).
Settings › Mode, the first row in both modes, changes between Simple (Basic) and Classic.

### Orientation
`LandscapeLock` (expect/actual) is composed by the Simple app only. Android: `SCREEN_ORIENTATION_SENSOR_LANDSCAPE`,
restored to the previous value when Simple leaves (kept across rotation recreation). iOS: `OrientationLock` in
Composables.ios.kt; the Swift `AppDelegate` (iOSApp.swift) answers `supportedInterfaceOrientationsFor` with
landscape while it is set, and `requestGeometryUpdate` (iOS 16+, deployment target is 17) rotates; if refused the
app stays as it is and the portrait layout applies. Classic never sets it, so it rotates exactly as before.

### Attribution
Map and peak-name credits are one row at the bottom of Simple Settings (Map credits), never on the main view.
Classic keeps its own (Regions › ⋮ › Map credits).

## Out of scope / TODO
- The eye-line label can sit under a low peak's label at the left edge; it is drawn first so labels win.
- The Nearby list and "You're looking at" card were removed in round 3 (they could fill the screen with many peaks).
- Camera alignment ("Align with camera") is hidden, not reimplemented; labels use the compass pose only.
- The tutorial puts illustration and text side by side in landscape (stacked in portrait). In Simple it has two pages
  (Camera, Skyline). On the first run the location prompt comes after it, once the last page has said why.
- Share view, choose-a-spot and demo mode are Classic-only.
