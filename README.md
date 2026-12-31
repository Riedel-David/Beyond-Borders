<img src="docs/screenshots/social-preview.png" alt="Beyond Borders" />

An Android app for tracking where you have been and where your passport gets you
without a visa. Works offline, no account; visa data, government travel advisories and the country reference data are checked for updates weekly (the automatic check can be switched off in Settings).

**Needs Android 11+ on an arm64 phone** (no x86 emulators). Install steps are [below](#install).

[![Get it on Google Play](https://img.shields.io/badge/Google%20Play-Get%20it%20on%20Google%20Play-3DDC84?style=for-the-badge&logo=googleplay&logoColor=white)](https://play.google.com/store/apps/details?id=com.riedel.beyondborders)
[![Download APK](https://img.shields.io/badge/Android-Download%20APK-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://github.com/Riedel-David/Beyond-Borders/releases/latest/download/BeyondBorders.apk)

[![CI](https://github.com/Riedel-David/Beyond-Borders/actions/workflows/ci.yml/badge.svg)](https://github.com/Riedel-David/Beyond-Borders/actions/workflows/ci.yml)
![License: GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-blue)

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/map.jpg" width="216" alt="Travel map"><br><sub>Travel map</sub></td>
    <td align="center"><img src="docs/screenshots/passport-list.jpg" width="216" alt="Passport list"><br><sub>Passport list</sub></td>
    <td align="center"><img src="docs/screenshots/visa-lens.jpg" width="216" alt="Visa lens"><br><sub>Visa lens</sub></td>
    <td align="center"><img src="docs/screenshots/where-i-can-go.jpg" width="216" alt="Where I can go"><br><sub>Where I can go</sub></td>
    <td align="center"><img src="docs/screenshots/stats.jpg" width="216" alt="Statistics"><br><sub>Statistics</sub></td>
  </tr>
</table>

[Install](#install) · [Features](docs/FEATURES.md) · [Privacy](docs/PRIVACY.md) · [Data](docs/DATA.md) · [Contributing](CONTRIBUTING.md) · [Security](SECURITY.md) · [Asset sources](ASSET_SOURCES.md)

## Why

I tried a number of travel trackers before writing this one. Many were full of ads, and
the rest did not do what I wanted. The ones that came close all selected more than you
ask for — tap Denmark and you get Greenland, tap France and you get French Guiana.
Beyond Borders has no ads and no account, and is built on a dataset
where those are separate places and on a data model with no parent-child link at all,
so a cascade is not a bug that was fixed, it is a thing the code cannot express.

## Features

- **Travel map**: 252 places, tap to select, Been / Lived / Want, a visa lens and a
  region view that shows which countries you have been to.
- **Passport list and stats**: search, filters, one-tap Been / Lived / Want pills on every row, a
  stats screen with per-continent bars, your least-covered continent, the next milestone and
  achievement badges.
- **Next trip** and **passport strength**: your wishlist ordered by how easy the visa is, what
  governments advise and the weather in a month you pick (a rough order, not a safety rating); and how
  your passport ranks by visa-free places in the bundled visa data, with what a second passport would add.
- **Passport visas**: where any of about 200 passports goes, offline; DE gets a full
  252-place curated answer. A snapshot that can be out of date: confirm entry rules with
  [the official source](#data-and-licences) before you travel.
- **Partner mode**: a second passport; the Visa tab and the map's Visa lens show the
  stricter of the two and who sets the limit.
- **Travel advisories**: the US, UK and German governments' advisories side by side as three
  chips (level word and icon, not colour alone), with the details and a link to each country page
  behind a *Show details* toggle and one advisory date in the footer.
- **Country sheet**: weather (monthly temperature and rainfall, regional for 64 countries, metric or
  imperial), vaccination advice (a section you can fold away) from UKHSA TravelHealthPro compared with ticks you set in Settings (stored
  only on the phone, not in backups; not medical advice), the official entry portal for 45 destinations, each destination's own minimum passport validity where the UK FCDO states one,
  plug types, currency, time zone with local time, driving side (when it differs from your passport
  country's) and public holidays, all offline.
- **Updater**: a weekly check on an unmetered network for newer visa files, advisories and country
  reference data (HTTPS, signature-checked before use; the bundled data is the fallback). Switch it off in
  Settings; *Check now* still works.
- **Share** (three image styles), a configurable **home-screen widget**, a rating prompt
  (once or twice), JSON export / import, restore from Android's backup, themes (including
  pure black for OLED) and three languages (English, German, Russian).

How each of these works: [docs/FEATURES.md](docs/FEATURES.md).

## Privacy

Everything stays on your phone: no account, no basemap, no tile server, no API key; the
geometry is bundled. The only network use is the weekly download of public visa data,
travel advisories and country reference data from GitHub Pages, with nothing about you sent; Settings → Data updates
switches it off, and *Check now* contacts GitHub Pages only when tapped. Details in the
[privacy policy](docs/PRIVACY.md).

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

The app refreshes its visa data, travel advisories and country data itself but cannot update itself: watch the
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

## Data and licences

Visa rules change often and the visa data is bundled with each release (and refreshed weekly), so it can be out
of date. Answers are per passport, for citizens only; residence permits and EU/Schengen
family-member rules are not covered. Check the official sources of your destination before you travel.

Boundaries come from [Natural Earth](https://www.naturalearthdata.com/) (public domain),
visa requirements from the [Visa-requirements dataset](https://github.com/Riedel-David/Visa-requirements)
(derived from Wikipedia contributors, CC BY-SA 4.0) plus hand-curated territory answers of our own, and map labels use Noto Sans
(SIL OFL 1.1). Map rendering is [MapLibre Native Android](https://github.com/maplibre/maplibre-native)
(BSD-2-Clause). Travel advisories come from the US State Department (public domain), the UK Foreign, Commonwealth
& Development Office (Open Government Licence v3.0) and the German Auswärtiges Amt's open data.

The country sheet also shows data bundled with the app:

- **Weather**: monthly temperature and rainfall per country, 1991-2020 averages, from the Climatic Research
  Unit, University of East Anglia (CRU TS v4.10, via CRU-CY; Open Database License 1.0, contents under the
  Database Contents License 1.0).
- **Regional weather**: the same averages per first-level region for some countries, derived from CRU TS v4.10
  (ODbL 1.0); region boundaries from Natural Earth (public domain).
- **Plug types, driving side**: Wikidata (CC0). **Time zones**: IANA tz
  database (public domain). **Currency**: Unicode CLDR (Unicode License v3). **Public holidays**:
  generated with python-holidays (MIT).
- **Entry links** (the official application page for e-visa and ETA destinations): UK FCDO travel advice (Open
  Government Licence v3.0), external links of English Wikipedia articles (CC BY-SA 4.0) and Wikidata (CC0);
  only web addresses are taken.
- **Vaccine advice** (general categories per country, compared with ticks that never leave the device): UKHSA
  TravelHealthPro (Open Government Licence v3.0). Not medical advice.

Provenance and checksums are in
[ASSET_SOURCES.md](ASSET_SOURCES.md); the full notices, including the upstream copyright
text, are in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md), which the app also shows under Settings.

## Licence

The code is licensed under the [GNU GPL v3](LICENSE); the bundled data keeps its own licences, listed above.
