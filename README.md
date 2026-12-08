<img src="docs/screenshots/social-preview.png" alt="Beyond Borders" />

An Android app for tracking where you have been and where your passport gets you
without a visa. Works offline, no account; visa data and government travel advisories refresh themselves weekly (the automatic check can be switched off in Settings).

**Needs Android 11+ on an arm64 phone** (no x86 emulators). Install steps are [below](#install).

[![Get it on Google Play](https://img.shields.io/badge/Google%20Play-Get%20it%20on%20Google%20Play-3DDC84?style=for-the-badge&logo=googleplay&logoColor=white)](https://play.google.com/store/apps/details?id=com.riedel.beyondborders)
[![Download APK](https://img.shields.io/badge/Android-Download%20APK-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://github.com/Riedel-David/Beyond-Borders/releases/latest/download/BeyondBorders.apk)

[![CI](https://github.com/Riedel-David/Beyond-Borders/actions/workflows/ci.yml/badge.svg)](https://github.com/Riedel-David/Beyond-Borders/actions/workflows/ci.yml)
![License: GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-blue)

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/map.jpg" width="216" alt="Travel map"><br><sub>Travel map</sub></td>
    <td align="center"><img src="docs/screenshots/visa-lens.jpg" width="216" alt="Visa lens"><br><sub>Visa lens</sub></td>
    <td align="center"><img src="docs/screenshots/passport-list.jpg" width="216" alt="Passport list"><br><sub>Passport list</sub></td>
    <td align="center"><img src="docs/screenshots/where-i-can-go.jpg" width="216" alt="Where I can go"><br><sub>Where I can go</sub></td>
    <td align="center"><img src="docs/screenshots/stats.jpg" width="216" alt="Statistics"><br><sub>Statistics</sub></td>
  </tr>
</table>

[Install](#install) · [Features](docs/FEATURES.md) · [Privacy](docs/PRIVACY.md) · [Data](docs/DATA.md) · [Contributing](CONTRIBUTING.md)

## Why

I tried a number of travel trackers before writing this one. Many were full of ads, and
the rest did not do what I wanted. The ones that came close all selected more than you
ask for — tap Denmark and you get Greenland, tap France and you get French Guiana.
Beyond Borders has no ads and no account, and is built on a dataset
where those are separate places and on a data model with no parent-child link at all,
so a cascade is not a bug that was fixed, it is a thing the code cannot express.

## Features

- **Travel map** — 252 places, tap to select, Been / Lived / Want, a visa lens and a
  region-completion heatmap.
- **Passport list and stats** — search, filters, a passport card whose headline number
  opens a stats screen: per-continent bars, your least-covered continent, the next milestone.
- **Passport visas** — where any of about 200 passports goes, offline. DE gets a full
  252-place curated answer; a second passport is optional, and the easier of its two
  answers wins. A snapshot that can be out of date: confirm entry rules with
  [the official source](#data-and-licences) before you travel.
- **Travel advisories** — the US, UK and German governments' travel advisories for a country side by
  side, from the country row or the map's country sheet, with each government's own date and a link to its country page. A
  snapshot too: check the official source before you travel.
- **Partner mode** — pick a travel partner's passport and the Visa tab and the map's Visa
  lens show the stricter of your two passports, and who sets the limit.
- **Visa data updater** — a weekly check on an unmetered network such as Wi-Fi for newer visa files for the passports you have set (a partner passport included)
  and for the travel advisories, over HTTPS, verified before use (the visa files via a signed manifest, the advisory file by format, date and plausibility); the bundled data is the fallback. The weekly check can be switched off in Settings; *Check now* still works.
- **Rating prompt** — once or twice the app asks for a Google Play rating, and Settings has a
  *Rate on Google Play* row.
- **Share** — your travels as an image in one of three styles: the map with a caption bar,
  the map with a corner badge, or a numbers-only stats card.
- **Home-screen widget** — configurable per instance: headline metric and card background.
  It adds the logo, wordmark and stat tiles as it is resized. Tapping it opens the map, or
  the stats screen for the percent and continents widgets.
- **Settings** — theme (including a pure black option for OLED screens), map colours, *Visa data*
  (automatic updates, *Check now*), *Data sources and licences*, a *Partner passport*, JSON export / import, restoring from Android's backup
  after a reinstall, and *Delete everything*, which clears your places, passports and
  display settings.

More detail in [docs/FEATURES.md](docs/FEATURES.md).

## Privacy

Everything stays on your phone. The app has no account, no
basemap, no tile server and no API key; the geometry is bundled in the APK. Its only network use is a weekly download of public visa data and travel advisories from GitHub Pages, on an unmetered network, with nothing about you sent; Settings → Visa data switches the weekly check off, and *Check now* contacts GitHub Pages only when tapped. Details in
the [privacy policy](docs/PRIVACY.md).

## Install

Download `BeyondBorders.apk` from the [Releases](../../releases) page. Requires
Android 11 (API 30) or newer on a 64-bit ARM (arm64) device, which is nearly every phone
from the last several years.

1. Open the APK on your phone. Android will ask you to allow installs from that
   app (your browser or file manager); this is the "install unknown apps" setting.
2. Play Protect may warn that the developer is unknown. To continue, tap
   **More details → Install anyway**; you only need to do this once. The APK is
   signed with a fixed key, so updates install over it. The Google Play build is
   signed with a different key, so switching between the two needs an uninstall first;
   use Settings → Export beforehand and Import afterwards to keep your places.
3. To check the download, compare `sha256sum BeyondBorders.apk` with the
   contents of `BeyondBorders.apk.sha256` next to it.

The app refreshes its visa data and travel advisories itself but cannot update itself: watch the
Releases page, or point [Obtainium](https://github.com/ImranR98/Obtainium) at this
repository to be notified of new versions (Obtainium is untested with this app's release
files, so treat that as a suggestion).

## Build and run

Requires a JDK 21 (Android Studio bundles one) and an arm64 device or emulator image
with API 30+. The APK is arm64-only and MapLibre needs Vulkan, so x86 emulator
images will not run it.

```sh
# macOS path shown; any JDK 21 works
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"

./gradlew :app:testDebugUnitTest        # host tests, no device needed
./gradlew :app:connectedDebugAndroidTest # needs a device: Room (migrations, DAO, recovery) and settings storage
./gradlew :app:installDebug              # build + install
```

The unit tests are the useful ones to run first: they read the shipped geo and visa
assets directly and assert the territory splits, the visa coverage and the colour
contrast, so they catch a broken dataset without launching anything.

**Tech stack:** Kotlin, Jetpack Compose with Material 3, Room (KSP), MapLibre Native.
Manual dependency injection, no Hilt. Reference data is generated by Python scripts under
`tools/` and bundled as assets.

## Guides

- [Features in depth](docs/FEATURES.md) — map colours, how passport answers work,
  export and import.
- [Data and regenerating assets](docs/DATA.md) — rebuilding the geo and visa assets.
- [Asset sources](ASSET_SOURCES.md) — provenance and checksums of every bundled asset.
- [Contributing](CONTRIBUTING.md), [Security](SECURITY.md), [Privacy policy](docs/PRIVACY.md).

## Data and licences

Visa rules change often and the visa data is bundled with each release, so it can be out
of date. Answers are per passport, for citizens only; residence permits and EU/Schengen
family-member rules are not covered. Check the official sources of your destination before you travel.

Boundaries come from [Natural Earth](https://www.naturalearthdata.com/) (public domain),
visa requirements from the [Visa-requirements dataset](https://github.com/Riedel-David/Visa-requirements)
(derived from Wikipedia contributors, CC BY-SA 4.0) plus hand-curated territory answers of our own, and map labels use Noto Sans
(SIL OFL 1.1). Map rendering is [MapLibre Native Android](https://github.com/maplibre/maplibre-native)
(BSD-2-Clause). Travel advisories come from the US State Department (public domain), the UK Foreign, Commonwealth
& Development Office (Open Government Licence v3.0) and the German Auswärtiges Amt's open data. Provenance and checksums are in
[ASSET_SOURCES.md](ASSET_SOURCES.md); the full notices, including the upstream copyright
text, are in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

## Licence

The code is licensed under the [GNU GPL v3](LICENSE). The bundled data keeps its own licences, listed above. Licence texts and upstream copyright notices are in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
