# UX sweep, December 2026

Goal: fewer calls to action and less to think about. Method: every flow in Simple and Classic walked on an Android
emulator standing at Lal Tibba, Mussoorie (first run, offline, online, camera, settings), judged with the
[ux-audit-skill](https://github.com/EliaAlberti/ux-audit-skill) checklist (Nielsen's heuristics H1–H10, severity 0–4).
"Fixed" means changed in this branch.

![First screen, before and after](images/ux-sweep/first-screen.jpg)
![Online skyline, before and after](images/ux-sweep/online.jpg)
![Classic camera, before and after](images/ux-sweep/classic-camera.jpg)

## Controls on screen

| Screen | Before | After |
| --- | --- | --- |
| Simple, first card: choices | 4 (up to 6) | 2 |
| Simple, online skyline | 8 | 4, plus a compass button after a drag |
| Simple, camera: photo buttons | 3 | 2 |
| Simple, tutorial pages | 4 | 2 |
| Classic, camera (without tabs) | 6 | 4 |
| Classic, peak dialog: actions | 4 | 1 or 2, the rest under Show details |

## Findings

| # | Severity | Heuristic | Problem | Status |
| --- | --- | --- | --- | --- |
| 1 | 3 | H2 match the real world | At Mussoorie the app said "You're in Kedarkantha trek" and offered 70 MB for it: a trek's terrain covers the spot | Fixed; the 32 MB Mussoorie area comes first |
| 2 | 3 | H8 minimalist design | First card had four competing choices; the fastest one was the faintest link | Fixed: one main button |
| 3 | 3 | H1, H5 | Location permission asked on top of tutorial page 1, before any reason was given | Fixed: asked after the tutorial, which says why |
| 4 | 3 | H3 user control | "Online ✕" left the mode in one tap and landed on an empty screen | Fixed: moved to Settings |
| 5 | 3 | Contrast | Settings icon almost invisible over the camera | Fixed |
| 6 | 2 | H7 efficiency | Skyline stayed still until you found the compass button | Fixed: follows the phone from the start (Simple) |
| 7 | 2 | H3 | Back from areas went to Settings, which was never opened | Fixed |
| 8 | 2 | H8 | Several notices could stack up | Fixed: one at a time |
| 9 | 2 | H6 recognition over recall | Tutorial ended with settings to remember | Fixed: pages removed |
| 10 | 2 | H4 consistency | Areas and treks were two lists with the same search box | Fixed: one list, closest first |
| 11 | 2 | H8 | Rare settings sat beside everyday ones | Fixed: More settings / Advanced |
| 12 | 2 | H8 | Classic camera had two chips for one sheet, and the shutter hid behind "Full screen" | Fixed: one chip, "Take a photo" |
| 13 | 2 | H4 | Classic peak dialog said "Height unknown" where the list said "About 1,982 m" | Fixed |
| 14 | 1 | H2 | "Max" and an always-on "1×" chip meant little | Fixed: view distance in Settings; zoom shown only when zoomed |
| 15 | 2 | H1 | Notification permission appears unexplained when a download starts | Open, idea 2 |
| 16 | 1 | H8 | "You · 1,960 m" runs into a peak's dot | Open, idea 4 |

## What already works
- The mountains fill the screen, and peak names come first.
- "+1,688 m" on a label says how much higher a peak is without opening anything.
- The peak card stays small and leaves the view visible.
- The app works fully offline once an area is downloaded.

## Ideas, not done
1. **Start online by itself when nothing is downloaded.** Removes the first card. It also sends roughly where you are
   to the map servers without asking, so it is a privacy decision.
2. **Ask for notifications only when the app is left during a download**, which is when they help.
3. **One search box in Choose a spot.** It already reads coordinates and map links, so the Place / Coordinates switch
   could go.
4. **Move the "You · 1,960 m" label to the right edge**, away from the peaks.
5. **Take far mountains with the area.** One download instead of an area and then "See mountains up to 100 km away".
6. **Retire Classic in the long run.** Two interfaces double every decision; moving camera alignment into Simple would
   cover the main reason to switch.
