# Features in depth

The design reasoning behind the map colours, the passport answers and the data
export. For the short version, see the [README](../README.md).

## Choosing the map colours

Settings → **Map colours** repaints Been, Lived and Want to. Six presets each, not a
colour picker: the four map states have to stay tellable apart, and a free picker can
land on three shades of one hue just as easily as Material You can.

- **Picking a colour another status holds swaps the two.** A swap always works and is its
  own undo, so the three colours are distinct by construction rather than by validation.
- **Each preset is a light/dark pair**; a single hex would look chosen for daylight.

Readability is a test rather than a promise:
[`MapColorsTest`](../app/src/test/java/com/riedel/beyondborders/settings/MapColorsTest.kt)
computes each preset's WCAG contrast against unmarked land and open water in both
themes and fails below 3:1, and separately checks that no two presets sit within 40°
of each other on the colour wheel — because contrast says a fill is *visible*, not
that two fills are *distinguishable*. Adding a seventh colour breaks the build until
it earns its place.

## Where the passport gets you

Passport → **Where I can go** answers the other half of the question the map answers,
entirely offline, for any passport in a searchable picker over about 200
passports. A German passport gets the full 252-destination answer (the dataset's rows plus hand-written answers for the places it lacks); every
other passport gets a generic, programme-based answer wherever a rule applies, and an
honest grey gap where none does.

Optionally you can enter an expiry date for each of your own passports in Settings. The date stays on the phone (not in backups); when a passport has under 9 months left ("Watch out") or under 6 ("Renew"), a line under the data-as-of note in this card says so. No per-country rules are involved.

The dataset follows Wikipedia's per-nationality articles, which cover most territories
only patchily, while Beyond Borders has 252 places because Greenland is not Denmark. The
gaps are hand-written in [`tools/visa/rules.py`](../tools/visa/rules.py), one entry at a
time, and they are exactly the ones other apps get wrong:

- **Greenland** is outside the EU *and* outside Schengen — a Schengen visa is not valid
  there, and an ID card is not enough.
- **French Guiana** *is* the EU with full freedom of movement, but outside Schengen, so
  expect a passport check on a domestic flight from Paris. No 90-day limit, because
  freedom of movement does not have one.
- **American Samoa** does not accept an ESTA even though Guam does.

Each carries a traveller-facing note and a **confidence** the app displays, so these
read as uncertain rather than authoritative. A bundled dataset is a navigation aid, not an
authority.

## Getting the data out

Settings → **Export** writes every place you have marked to a JSON file through the
system file picker. It is plain text, sorted by code, and small enough to read:

```json
{ "code": "GL", "name": "Greenland", "status": "visited",
  "updatedAt": 1786536430561, "deviceId": "019ff5dc-…" }
```

**Import merges, it does not restore.** Each entry is applied only if it is newer
than what is already on the phone, so importing an old backup cannot undo newer
trips, and importing the same file twice does nothing. Un-markings travel as
tombstones so they propagate too, and a place code this build does not know is
skipped and named rather than stored. The rules are in
[`data/backup/BackupMerge.kt`](../app/src/main/java/com/riedel/beyondborders/data/backup/BackupMerge.kt)
as a pure function.

**Moving to a new phone needs no file.** Android's Auto Backup carries your places, not
the app's database: the app writes a small JSON snapshot of the places you marked to its own
storage whenever it goes to the background, and the system copies that file to your own
Google account. After a reinstall, Settings shows **Restore from Android's backup**; it
opens the same preview an imported file gets, and nothing is applied until you confirm.
Theme, colours, passports and widget configuration are deliberately left out and start
fresh, as does the per-install id the merge uses to tell this device's writes from
another's. The app never uploads anything itself (its only network use is downloading visa data, travel advisories and reference data); the
copy is made by the system, and Android's backup settings are where to switch it off.

**Delete everything** (Settings) clears your places, both passports (and their expiry dates), your
vaccination ticks and the display settings, removes the downloaded reference data (the bundled copy
is what is left) and the staged snapshot, so there is nothing for a restore to offer.
Google may still hold an earlier backup until Android next runs one, so a reinstall
before that can bring the places back; Android's backup settings can delete that copy.

## Rating prompt

Installs from the Play Store (and debug builds) get one small dialog asking for a
rating, once you have marked five places Been or Lived and the app is a week old. It
appears after you mark a place Been or Lived (one at a time; an import or restore does not
count), but only once the app has been quiet
for 12 seconds (no further mark, no place sheet or Quick add open, app in front, not on Settings), so it does not interrupt someone
adding several countries in a row. It quotes your count and says what Rate does.
**Rate** opens the Play page, **Later** asks again after 30 days, **Don't ask again**
ends it; it never asks more than twice. Dismissing it by back or tapping outside is
not an answer, but it waits 30 days too. The app uses no Google library for this. Settings →
**Rate on Google Play** opens the same page at any time. The answer is kept on the device
only, survives *Delete everything* and is not part of the JSON export.

## Language

Settings → **Language** switches the app between English, German and Russian, or follows the
phone; a language chosen in an earlier version that is no longer offered is dropped at startup, so the
phone's own language applies (English when that is not one of the three). The choice is Android's per-app locale, so it also appears under the system's
App languages and the app keeps no setting of its own. Every string has a translation in each
of them, a test fails if a key or a placeholder exists in only one language, and
place, continent, region and grouping names come from the platform's own country names
(English where it has none, such as for several territories). Search and the sorted
lists use the localised names, so "Deutschland" finds Germany and sorts under D, and Russian
keeps its own alphabet in the A–Z sections. The
widget follows the language too. The change applies at once,
without restarting the app.

## The stats screen, share cards and widget

The passport card's headline number opens a stats screen: a bar per continent, the
least-covered continent and the next milestone, and a grid of achievement badges
(counts, continents, regions, named groupings, territories, tiny places, landlocked countries, island nations and more). Badges are
derived from the current map, so unticking a place can take one away again; they ignore
the Denominator setting and store nothing of their own. Each badge group has an icon and
colour, and Regions and named groupings have their own headers ("Regions · 3 of 28") that
expand in place to show the locked ones; earned badges are always visible. The hero card at the top shows
the share of the world as a ring and a traveller rank (Newcomer up to Legend), which
counts every place visited, like the badges. Above the badge groups, "Closest to unlocking" shows the three nearest locked badges and "Recently unlocked" tags new ones; the first visit after an unlock also shows a one-time message. Which badges were already seen is kept on the device only. Tapping a badge opens its details with progress, and an unlocked badge can be shared as a card with its icon, description and your traveller rank; on a phone held upright the card takes the screen's shape (up to
9:21), so a story shows no black bars. **Share** renders the map as an image in
three styles: a caption bar, a corner badge, or a numbers-only stats card.

The home-screen widget shows one headline number (countries, percent of the world or
continents) and grows with its size: a corner logo and number when small, the wordmark
when narrow but tall, a progress bar at 3×2 with the three stat tiles in a column beside
it, and the tiles in a row beneath at 4×3. A box wide enough for tiles but too short for
the progress bar (a 3×2 on some launchers, for one) gets a strip instead: the number with three
one-line tiles beside it. Tapping a countries widget opens the map; percent and
continents widgets open the stats screen.

## The passport list

Each row shows the place's flag as a thumbnail, the name, and three pills: Been, Lived and Want. One tap
sets that status and the filled pill is in that status's map colour; tapping the filled one clears it. The
pills sit beside the name, and drop beneath it when the name would get under about 104 dp (a narrow phone,
a large font or a longer language). TalkBack reads a row as one item and offers the same choices as
actions. The search field is a rounded
filled bar with a clear button, and the visa summary shows a short disclaimer with the data date; the
credit, licence and source links are behind its info button. When a visa passport is set, the Passport tab's modes are a tab row, and the
grouping (continent, region, A-Z) sits behind a sort button beside the search field.

## The map controls

The Search, Visa and Regions buttons sit together in one group, with a passport icon on
the Visa button. The travel legend starts as coloured dots and bare counts; a
tap expands it to labelled chips (Been, Lived, Want to). The visa lens uses its own
palette, chosen to read on both the light and the dark base map rather than following
the theme.

## The home-screen widget settings

The widget's configuration screen previews the widget at the size it will actually have
on your home screen, and offers size chips (scrollable, so none is cut off) including a
3×2 preset for launchers that give that size less height than others.

## Theme and type

Surfaces in the light and dark themes use the app's own tint instead of the Material
default lavender, including cards in Settings and the passport and visa summaries. Text
uses the bundled Inter font on a re-weighted type scale, and numbers in stats, counts and the legend use tabular
figures so they do not jitter as they change. Settings → **Pure black** (shown for the
dark theme, "For OLED screens") swaps the dark surfaces, and the map's ocean when the default
map background is chosen, for black; it is a display setting, so *Delete everything* resets it.

## The selected place

Tapping a place on the map shows it in a card: its flag as a thumbnail beside the
name, on a background tinted in the flag's own colours. The flags are bundled, so this
works offline; the two places without one (Northern Cyprus, Somaliland) get a plain
dark card. The Share button steps aside while a place is selected.

Swipe the card up, or tap its handle, and it expands into a country sheet: the status
chips (Been, Lived, Want to), the full visa answer with its note and partner rows, and
the advisories of the US, the UK and Germany (see *Travel advisories*). The card's height follows the finger; swipe down
or tap the handle again to collapse it.

Each section of the sheet sits on a neutral panel over the flag colours, so a warning colour never
competes with a red or brown flag. Below the visa and advisory rows the sheet carries the rest of the
trip-planning facts, each section only where the data has something for that place:

- **Entry**: for the 45 destinations that have one, a link under the visa line to the government's
  own entry portal (e-visa, ETA or online registration). Only the address is stored; nothing is
  checked on the page.
- **Passport validity**: under the visa line, a small line such as "Passport must be valid 6 months
  after arrival" for the destinations whose UK FCDO page states one in a strict, parseable form (about
  160 of 222 pages; the rest keep the generic 6-month hint in Settings). It turns into a warning when
  the expiry date you set in Settings falls short today. The data is built by the entry workflow, not
  by hand; see docs/DATA.md.
- **Vaccinations**: general advice from the UK Health Security Agency's TravelHealthPro in three tiers
  (certificate may be required, recommended for most travellers, consider depending on your trip),
  with a note when the advice varies by region. The vaccines you ticked in Settings → *Vaccinations*
  (a fixed list of 17, stored only on the phone, not in backups or the export) show as ticked, and the
  line says how many recommended ones are still open. The section is collapsed by default; one fold
  setting for every country is remembered on the phone (not in backups or the export; *Delete everything*
  resets it). The same row appears in the expanded visa row
  of the Passport tab. It is general information, not medical advice: ask a doctor or travel clinic.
- **Weather**: monthly temperature and rainfall bars (1991-2020 averages). For the 64 countries whose
  regions differ materially a region picker swaps in that region's numbers. Settings → *Units* chooses
  metric, imperial or automatic (follows the phone's locale); it affects only this section.
- **Plug types** with a note whether your passport country's plugs fit (a type your plugs do not cover
  carries a small red "!"), and a voltage reminder (the data
  holds no voltage or frequency).
- **Money and basics**: currency with its full name, time zone with the current
  local time, and the driving side when it differs from your passport country's.
- **Public holidays**, collapsed by default, with the next 7 days highlighted.

A fact whose as-of date is older than 18 months is hidden rather than shown stale. One combined footer
lists every as-of date, the climate credit and the reminder to check official sources; Settings → *About the data and licences* shows the data
disclaimer and the map-data text, then lists all sources with their licences, and the full notices.

## Quick add

After the first-run welcome (the passport can be skipped), Quick add lists the 15 most visited
countries to tick off in one go; places you have already marked stay in the list. Typing in its
search box widens it to every sovereign state, except Northern Cyprus and Somaliland, which are
marked from the map or the Passport list. Lived places are locked there so a stray tap cannot
downgrade them.

## Partner mode

Settings → *Travel partner passport* adds a second person's passport, and the Visa tab and
the map's Visa lens can then show where you both can go. For each place the stricter answer
wins: a definite permit or refusal outranks an unknown (check requirements), which outranks
any easier definite answer, and within one category the shorter stated stay wins (a stated
limit beats an unstated one). The row says who sets the limit: you, your partner, or
neither. Low confidence on either side carries onto the result, and a place either person
has no answer for shows as no data. If you hold two passports, the easier of yours is used
first, then compared with your partner's.

It applies to the Visa tab and the map Visa lens only, not to the stats or share cards. Your
own passports are left out of the picker, since one of them would be no partner. Per passport
only: residence permits and EU/Schengen family-member rules are not taken into account.

## Travel advisories

The expanded country row in the Visa tab, and the map's country sheet, show what the US State Department, the UK Foreign,
Commonwealth & Development Office and the German Auswärtiges Amt currently advise for that
country, side by side as three chips in one row (US, UK, DE; a level word wraps rather than clips, and each
level has an icon, so colour is never the only cue). The details are closed by default behind a *Show details*
toggle (never opened for you, not remembered); while closed, the first note of the strongest source that has
one is previewed in full under the chips. In the details: each government's own rating (the US wording as published; the UK and
German ones are short summaries of the flags those governments publish, shown in the app's language with the German official terms kept in brackets), a link to its country page. Where a government publishes sentences about parts of a country or, for
Germany, "wird abgeraten" advice, up to three of them are quoted word for word under its row (the German
ones in German quotation marks, tagged German for screen readers and, when the app is not in German, labelled "German original"). Where a source publishes its own advisory text, the row shows a few lines of it (about 400 characters, cut at a sentence end); tapping the text opens all of it with its headings and lists, tapping again closes it, while the pill and arrow still open the source's page. Such a row shows the text instead of the quoted sentences. Where Germany's page cannot be reduced to a level, the DE chip is a neutral "See text" chip and the row shows the page text; it is never counted as advising against travel or read as "no warning". Nothing is combined or scored beyond a count of how many
sources advise against travel to the whole country (US Level 4, UK all or all-but-essential, German formal Reisewarnung; a partial warning or the AA's "abgeraten" text does not count). That line appears only when the count is at least one; at zero the rows speak for themselves, so a quoted German "abgeraten" sentence is never contradicted by a "0 of 3". A place a source does not cover says so. The data is a
snapshot, bundled with each release and refreshed weekly (see below), with one "as of" date
in the sheet's footer; confirm with the official source before you travel. The expanded visa row no longer links to the official visa source or the IATA Travel Centre (deliberately removed: the advisory block has its own per-source links), though the data model still carries `officialUrl` and `iataUrl`. Settings → *About the data and
licences* names the three advisory sources and every other data source, with their licences and links.

## Next trip and passport strength

**Next trip** (a chip on the Passport tab) orders your wishlist by three things: how easy the visa
answer is for your passport (with a second passport set, the easier of the two answers counts), what the
governments' advisories say, and how comfortable the weather is in the month you pick (whole-country
averages, not the zone). An own-passport country takes no advisory score, and a feed older than the
advisory sheet's strong-outdated limit counts as "no data" rather than "calm". It is a rough order,
not a safety rating.

**Passport strength** ranks passports by how many places they reach without a visa appointment
(visa-free, eTA or on arrival) in the visa data on the device, and shows which passport would add the
most places on top of yours. It is ranked by this dataset, not by an official index.

## Visa data updates

Downloaded visa data, travel advisories and reference data are used straight away, without closing the app.

The reference data (climate, regional climate, country facts, entry links and vaccine advice) comes from a
second signed manifest, `datasets.json`, on the same GitHub Pages site. The app verifies its ECDSA P-256 signature
and each file's SHA-256 before use, installs a file only if its revision is newer than what it has, skips a file
whose format or minimum app version it does not know, and falls back to the bundled copy when nothing valid
has been accepted for 90 days. Check now fetches everything on any connection, because you asked for it; the weekly job runs on
unmetered networks only. *Delete everything* removes the downloaded copies, as it does for the visa files.

The visa manifest is signed (ECDSA P-256) and the app verifies the signature before it trusts
any file the manifest lists; the travel advisory file is covered by the signed `datasets.json` manifest (signature, size and SHA-256) and is also checked for format, date
and plausibility.

*Check now* in Settings refreshes the visa data, the advisories and the reference data, on any connection, whether or not the automatic check
is on, and says whether each was already current (one "Everything is up to date." line when both the visa and the advisory data are; otherwise only the line with news), was updated, or could not be fetched (a travel advisory file that is not published yet gets its own neutral message, "No travel advisory update has been published yet", rather than being called current, and the background check treats it as success; one written for a newer app version is reported as needing it, not as a failure); one
failing never stops the other. The Data updates section also shows the date of the advisory data in
use. The weekly automatic check runs on unmetered networks only, and the Settings → *Data updates*
switch turns that weekly check off for all of them; it does not stop *Check now*.

## Data status

Settings → *Data status* lists the six datasets the answers run on (visa requirements, travel advisories, entry links and
passport validity, vaccinations, country facts, climate): each with its as-of date and age, its source, whether the bundled
or an over-the-air copy is in use, a status (current, getting old, out of date, age unknown; climate has "no age limit")
and one line on what the app does once that data is old. The status uses the rules the sheet already applies (visa 120/365
days, advisories 30/90, entry links 120, vaccines 180, facts 18 months) and the row's old-data line names them; for entry
links, vaccines and facts that means the content is dropped, and the expanded sheet says so in one footer line ("Some information is hidden because its data is out of date", shown when any of the three is hidden for age). Entry links and facts are dropped one by one by
their own dates, so those two rows count the entries currently hidden ("Some hidden", e.g. 3 of 40 links) instead of judging
the file's date alone (holidays also count as hidden when the file does not cover the current year). The visa row's origin is
that of the passport supplying the displayed, oldest date. Everything is read from the phone, so it works offline; the screen loads off the main thread.
