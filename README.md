<div align="center">

<img src="assets/banner.png" alt="Teleport — free open-source mock location app for Android" width="100%" />

# 📍 Teleport

**Your free, open-source mock location app for Android.**

*Fake GPS / location spoofer — no root, no ads, no account.*

*Tap a place on the map, press Start, and your phone reports that fake location.*

[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)](https://github.com/Afnas-shan/teleport/releases)
[![Java](https://img.shields.io/badge/Java-17-orange?logo=openjdk&logoColor=white)](#build-from-source)
[![MapLibre](https://img.shields.io/badge/Map-MapLibre%20GL-396CB2)](https://maplibre.org/)
[![Release](https://img.shields.io/badge/Release-v3.1.1-2df59a)](https://github.com/Afnas-shan/teleport/releases/tag/v3.1.1)
[![PRs Welcome](https://img.shields.io/badge/PRs-welcome-c9a96a.svg)](#contributing)

📱 **[Download APK](https://github.com/Afnas-shan/teleport/releases/download/v3.1.1/Teleport-v3.1.1.apk)** |
🚀 **[Releases](https://github.com/Afnas-shan/teleport/releases)** |
🐛 **[Issues](https://github.com/Afnas-shan/teleport/issues)**

</div>

---

Most fake GPS apps are full of ads, subscriptions, and dark patterns — and
half of them still want root. Teleport does one job, cleanly: it is a
**mock location app** (also called a fake GPS or GPS spoofer) with a modern
dark map UI, built on Android's official **Developer Options → Mock location
app** mechanism. No root, no account, no ads, and the source is right here.

If you searched for a *mock GPS Android* app, a *fake location* app, or a
*location spoofer* without root, this is that — free and open source.

## ✨ Features

- 🗺️ **Full-screen map** — Night, Day, and Satellite styles with street
  names, place labels, road signs, and 3D buildings at close zoom
- 📍 **Tap to drop a pin** — tap anywhere, search a place by name, or type
  `lat, lng` coordinates; drag the pin to fine-tune
- ▶️ **One-tap Start / Stop** — green Start begins the mock location,
  red Stop returns your real GPS position
- 🎯 **Opens on your current location** — view only; no pin is placed and
  nothing is mocked until you press Start
- 🕹️ **Routes / walk joystick** — hold N/S/E/W to move at walking speed
  (1.4 m/s), with coordinates and accuracy controls
- ⭐ **Favourites** — save places and jump back to them in one tap
- 🧭 **Current-location button** — tap to see your real location,
  long-press to place the pin there
- 🌙 **Premium dark UI** — clean bottom sheet, Map / Routes / Favourites /
  Settings navigation, smooth iOS-like animations, high-refresh-rate support
- 🛰️ **Realistic location stream** — natural GPS wander, real speed/bearing
  while you move, varying accuracy/altitude/satellite count, and GPS,
  network, and fused providers that each behave like themselves
- 🔓 **No root required** — uses Android's built-in mock location support
- 🚫 **No ads, no account, no tracking** — nothing to sign up for

## 🆕 What's new in v3.1.1

- **F-Droid preparation** — MapLibre GL JS/CSS is now bundled inside the
  app (no CDN download), icons are original MIT line icons, and a Gradle
  build + F-Droid/Fastlane store metadata were added
- No behaviour change from v3.1.0

## What's new in v3.1.0

- **Realistic movement** — speed and bearing are computed from your actual
  pin/joystick movement and decay to zero when you stop, instead of always
  reporting `0 m/s` facing north
- **Natural GPS wander** — the reported point drifts smoothly within a
  couple of metres of your pin, like a real fix, instead of being frozen
- **Per-provider behaviour** — GPS is the most accurate, network is coarser
  with a small consistent offset, fused sits in between; accuracy, altitude,
  and GPS satellite count (8–14) vary gently over time
- **Smooth small moves** — moving the pin a short distance (<500 m) glides
  there at a realistic pace; far jumps still teleport instantly
- Honest note: this makes the location stream behave like a real one, but
  Android still marks it as mock — apps that check the mock flag can still
  tell. There is no undetectable mode.

## 📥 Install

1. Download the latest APK:
   **[Teleport-v3.1.1.apk](https://github.com/Afnas-shan/teleport/releases/download/v3.1.1/Teleport-v3.1.1.apk)**
   (or browse all [releases](https://github.com/Afnas-shan/teleport/releases)).
2. Install it. Android may ask you to allow **"install unknown apps"** for
   your browser/file manager — that is normal for sideloaded APKs.
3. Enable **Developer Options**: Settings → About phone → tap
   **Build number** 7 times.
4. Go to Settings → Developer Options → **Mock location app** → select
   **Teleport**.
5. Open Teleport, allow location permission, tap the map to place your
   pin, and press **Start**.

> APKs are debug-signed for direct sideloading (not a Play Store release),
> so an install warning is expected. Updates install over the top as long
> as they are signed with the same key.

**Requires:** Android 8.0+ and an internet connection for map tiles and
place search.

## 🚀 How to use

1. Open Teleport — the map centres on your current location.
2. **Tap the map**, use **search**, or enter coordinates to drop the pin
   where you want to appear.
3. Press **Start**. Other apps now see the fake location — try it in
   Google Maps.
4. Use **Routes** to walk around with the joystick, or save the spot in
   **Favourites** for next time.
5. Press **Stop** to go back to your real location.

## ⚙️ How it works

Android has a built-in developer feature for testing location-based apps:
you pick one app under **Developer Options → Mock location app**, and that
app can feed test coordinates to the system location providers. Teleport is
a friendly front-end for exactly that — a foreground service publishes your
chosen pin as the mock GPS/network location until you press Stop.

The map is [MapLibre GL JS](https://maplibre.org/) with free, no-API-key
[OpenFreeMap](https://openfreemap.org/) styles (OpenStreetMap data) and Esri
satellite imagery. The app itself is plain Java with a WebView map — small,
fast, and easy to audit.

## ❓ FAQ

**Is Teleport a fake GPS app?**
Yes. "Mock location", "fake GPS", "GPS spoofer", and "location spoofer" all
describe the same thing: your phone reports a location you chose instead of
your real one. Teleport does this through Android's official mock location
setting.

**Does it need root?**
No. Teleport is a no-root mock location app. You only need Developer
Options enabled and Teleport selected as the mock location app (see
[Install](#-install)).

**Why does an app detect the mock location?**
Android marks mock locations, and apps can check that flag. Some apps and
games refuse to work, show a warning, or may restrict your account when a
mock location is detected. There is no honest way around that without root
tricks — use Teleport at your own risk, especially in games.

**Why doesn't the fake location show in some app?**
Fused-location behaviour varies by device and app; some apps cache your
real position or use Wi-Fi/cell positioning. Force-stopping the target app
after pressing Start often helps. Also confirm Teleport is still selected
under Developer Options → Mock location app.

**Does it work on iPhone?**
No — Teleport is Android-only. iOS has no equivalent user-facing mock
location setting.

**Is it really free?**
Yes: MIT-licensed, no ads, no account, no subscription. The map tiles are
free OpenStreetMap-based styles with no API key.

## 🛠️ Build from source

No Gradle — the build script uses `aapt2`, `javac`, `d8`, `zipalign`, and
`apksigner` directly.

Requirements: JDK 17, Android SDK platform 34 + build-tools 34, Python 3
with Pillow (launcher icons are generated by the script).

```bash
git clone https://github.com/Afnas-shan/teleport.git
cd teleport/android
export ANDROID_SDK_ROOT=/path/to/android-sdk
./build-apk.sh
```

This produces `Teleport.apk` in the repository root. If no `debug.keystore`
exists, the script generates a local debug keystore automatically — it is
git-ignored; **never commit a keystore**. A GitHub Actions workflow template
is included at `android/android-workflow.yml` (move it to
`.github/workflows/android.yml` to activate CI builds).

## 🗺️ Roadmap

- [ ] GPX route playback (walk/drive along a recorded route)
- [ ] Saved routes and route speed control
- [ ] Quick Settings tile to start/stop mocking
- [ ] More map styles and offline tile caching
- [ ] Play Store–ready release signing

Ideas and bug reports are welcome in
[Issues](https://github.com/Afnas-shan/teleport/issues).

## 🤝 Contributing

PRs are welcome. Keep changes small and focused, match the existing clean
dark UI, and test on a real device if you can (mock location behaviour
varies by phone). Please don't add ads, analytics, accounts, or anything
that needs an API key — free and no-key is the point.

## ⚖️ Licence and attribution

Teleport's code is [MIT](LICENSE) © Afnas Palamadathil. Map data and icons
remain under their own licences:

- Map rendering: [MapLibre GL JS](https://maplibre.org/) 4.7.1, bundled
  locally in `assets/vendor/` (BSD-3-Clause, licence file included) —
  no CDN, F-Droid friendly
- Day/Night styles and tiles: [OpenFreeMap](https://openfreemap.org/)
  © OpenMapTiles © [OpenStreetMap](https://www.openstreetmap.org/copyright)
  contributors
- Satellite imagery: Esri World Imagery (Esri, Maxar, Earthstar
  Geographics) with Esri reference labels
- Place search: OpenStreetMap Nominatim
- UI icons: original line icons drawn for Teleport, MIT like the code

Map attribution is shown in the app via the small ⓘ button and in
Settings, as the data licences require.

## ⚠️ Disclaimer

Teleport is a developer/testing tool for mock locations. Use it lawfully
and responsibly — for app testing, development, privacy experimentation,
and other legitimate purposes. You are responsible for how you use a fake
location, including any terms-of-service or account consequences in other
apps and games. The author is not liable for misuse.

---

<div align="center">

**Teleport — your location, anywhere.** 📍

⭐ Star the repo if it helped you find a clean, no-root fake GPS app.

</div>
