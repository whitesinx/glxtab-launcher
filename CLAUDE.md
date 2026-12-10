# Head Unit launcher - orientation for Claude Code

A CarPlay-style HOME launcher (Kotlin + Compose) for the owner's Galaxy Tab S7 LTE (SM-T875, Android 13 / One UI 5.1),
used as a car head unit. Sideload-only; the README is the full manual.

## Source of truth, in order
1. `README.md` - modes, setup, permissions, routines, debugging.
2. `docs/ONE_UI_NOTES.md` - One UI quirks; `docs/DESIGN.md` - design tokens.
No decision log or bug log yet.

## Architecture
- `MainActivity` is the HOME activity; Tablet mode forwards HOME to One UI Home, head-unit modes show the Compose UI.
- App launches go through `launchApp` in `ui/HeadUnitRoot.kt`. While Google Maps navigates it sits in the map card as a
  One UI pop-up (freeform) window (`ui/dashboard/MapCard.kt`); pop-ups stay above fullscreen apps, so apps opened then
  must be opened as pop-ups too (`SystemActions.openInBounds`).

## Commands
```
./gradlew testDebugUnitTest testReleaseUnitTest
./gradlew assembleRelease
adb -s <ip:port> install -r app/build/outputs/apk/release/app-release.apk
```
**Deploy target**: the existing `com.afdalah.headunit` install on the tablet (install over it with `-r`; release is signed
with the debug key, so it replaces a debug install too). Never uninstall first: that wipes settings and the default-HOME choice.
**Before every deploy**: bump `versionCode` and `versionName` in `app/build.gradle.kts`. No in-app changelog.
**Verify**: `adb shell dumpsys package com.afdalah.headunit | grep version` shows the new version.

**Wireless ADB**: the tablet's IP and ports change; current values live in `debug.properties` (gitignored).
Pair with `adb pair <ip>:<pair-port> <code>`, then `adb connect <ip>:<adb-port>`.

## Deployed
- 1.0.1 (versionCode 2), 9 Dec 2026: apps open above the Maps pop-up while navigating (commit 20348e0).
- 1.0.2 (versionCode 3), 10 Dec 2026: in-card navigation on a MapLibre map (3D buildings, SPBU prices, rest areas),
  tolls and ganjil-genap routing, Google Maps handover and close, top places, GPS status (commits 072d1ab, 2a609f3).
  Accessibility service turned on over adb the same day.
- 1.0.3 (versionCode 4), 10 Dec 2026: draggable map with Recenter (auto after 12 s while driving).
- 1.0.4 (versionCode 5), 10 Dec 2026: weather + AQI pill on the map, folding map credits, karaoke camera and
  recording, Wi-Fi button (joins the most used known network via the accessibility service; the auto-join path was
  not tested, adb runs over Wi-Fi), regrouped sidebar with glyph shortcuts, Close Maps fix, design polish (commit a396e59).
- 1.0.5 (versionCode 6), 10 Dec 2026: coffee places and jogging tracks with Go, one simple marker style, neutral
  dark map, Bluetooth button (auto-connect not tested on the device), sidebar trimmed, idle layout with full-width
  map, weather-first pill wording, App Library and Settings unlocked while driving (commit f3e3c2c).
- 1.0.6 (versionCode 7), 10 Dec 2026: everyday places (hospitals, stations, shops…) on the dark map too, Go from
  any place on the map.
- 1.0.7 (versionCode 8), 10 Dec 2026: Google Maps pop-up refits the map card (closes an old window with One UI's
  close button via an accessibility gesture, then reopens), fold on 10 s pause, layout and button motion, Bluetooth
  pulse then hide, battery/GPS/temperature and App Library in the sidebar, Home fixed in the bottom bar's far-right
  corner, audit polish (commit 0204e39). Not seen on the device: the bar during a trip, the Bluetooth pulse.
  Owner chose not to swap the music player and the map.
- 1.0.8 (versionCode 9), 10 Dec 2026: next likely place with drive time in the bottom bar (Valhalla every 5 min),
  off-white Play in the folded strip, opaque search with hint and quiet Clear all, theme names Classic / Glass /
  Midnight with outline selection, plain Settings copy (commit 5815f8b). Not tested: starting a trip from the bar.
- 1.0.9 (versionCode 10), 10 Dec 2026: Telkomsel SIM follows the car (Flight mode off on connect; hotspot off,
  Flight mode on, Bluetooth back on at disconnect; only SIM can't be switched off), hotspot button in the bottom
  bar with a small QR code (commit 650549d). `airplane_mode_radios=cell,nfc,wimax` set over adb so Wi-Fi stays on.
  Not tested on the device: the car flow and the hotspot switch; no QR until hotspotName/Password are in config.json.
- 1.0.10 (versionCode 11), 10 Dec 2026: hotspot state from its interface (`swlan0`; One UI doesn't send
  WIFI_AP_STATE_CHANGED to apps), connected-device count badge from `dumpsys wifi` (DUMP granted over adb), switch
  tapped once then the interface watched (a second tap flipped it back off). Hotspot name/password are in the
  tablet's config.json only. Tested over adb: off and on each ~1 s, QR shows. Not seen: the badge with a device on.
- 1.0.11 (versionCode 12), 10 Dec 2026: unslop polish of the hotspot: off-white QR (#E9E9E6, 80% in Night Drive)
  with "Scan to join", count badge as a quiet grey chip (owner kept the badge on the icon), calmer big QR with
  "Tap to close" (commit 97255ce). Seen on the device: bar and big QR. Not seen: the badge with a device on.
- 1.0.12 (versionCode 13), 10 Dec 2026: hotspot button and its QR code in one pill (24 dp corners while the code
  shows, round when off), count chip a step lighter, "Scan to join" caption removed (owner found it ugly).
  Seen on the device: the pill with the hotspot on. Not seen: the count chip with a device on.
