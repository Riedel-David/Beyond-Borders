# Data and regenerating assets

The bundled assets are committed, so a normal build never needs any of this.
Sources and checksums are recorded in [ASSET_SOURCES.md](../ASSET_SOURCES.md).

## Regenerating the visa asset

The bundled copy is the fallback; the app's own updater fetches newer publications (see below).

The source is the Visa-requirements dataset
(<https://riedel-david.github.io/Visa-requirements/>, CC BY-SA 4.0, derived from
Wikipedia). The build downloads the latest publication every time, so the
`generated_at` date and the per-passport Wikipedia revisions are rewritten into
`docs/visa-source-revisions.txt` by a full build, and nothing else needs updating by
hand for provenance.

```sh
mkdir -p tools/visa/cache
curl -sL -o tools/visa/cache/aa-travelwarning.json https://www.auswaertiges-amt.de/opendata/travelwarning
python3 tools/visa/build_visa.py                  # every passport (downloads the dataset first)
python3 tools/visa/build_visa.py --passport GB --source tools/visa/cache/visa-requirements
                                                    # just visa_gb.json, from the cached dataset
python3 tools/visa/build_visa.py --source ~/Visa-requirements/data   # offline, from a checkout
```

After rebuilding, refresh the recorded hashes as described in
[ASSET_SOURCES.md](../ASSET_SOURCES.md).

### The weekly refresh pull request

`.github/workflows/visa-refresh.yml` runs these same steps every Monday at 07:00 UTC (after
Visa-requirements republishes), regenerates `docs/visa-checksums.txt`, and, only when the
data differs from `main` beyond the `asOf` date and the per-passport `sourceRevision` (Wikipedia revision drift alone opens nothing; with no change an open data PR is closed), opens one `data/visa-YYYY-MM-DD` pull
request listing the changed rows. A failed build opens nothing. Merging it does not release
anything. The manual steps above remain the fallback (for example when the job is red or
the territory CORRECTIONS need a re-review); the workflow needs "Allow GitHub Actions to
create and approve pull requests" enabled under Settings > Actions > General.
An open `data/visa-` PR needs attention: see "Data PRs and auto-merge" below.

It refuses to write unless every one of the 252 places resolves to exactly one answer
and every rule is still live — so the day the dataset starts covering a territory
itself, the build says the override is dead instead of preserving a stale opinion
forever. The dataset's `special` status (tourist card, invitation, partial bans such as
"Travel banned in most areas", ...)
is its own "Check requirements" category (a violet band on the map) at low confidence,
with the dataset's note (cut to about 280 characters at a sentence end, `NOTE_MAX_CHARS`) or,
when it has none, a generic "check the official requirements" note.

Schema 1.1.0 adds the status `travel_ban`: the traveller's *own* government forbids
travel there (these rows used to be `special`; `allowed_stay_days` is always null, the raw
text is in `allowed_stay_raw`). It maps to the same CHECK category at low confidence, with
the upstream note or, when it has none, `TRAVEL_BAN_FALLBACK_NOTE` (English only, like the
special fallback: the note is data in the asset, not a string resource). A combined cell
such as "eVisa / Travel banned" is `travel_ban` with the destination's own rule in
`alternative_statuses` (for example `["evisa"]`); unlike other combined cells, `status` is
**not** the least restrictive option there. The shipped note always leads with the ban
statement, then the upstream note. The build never reads the alternatives of a `travel_ban`
row, so it cannot become less restrictive than CHECK. The app never sees `alternative_statuses` at all; its
two-passport combine works on the shipped category, where CHECK loses to any definite visa
path of the other passport. The build accepts any 1.x `schema_version` (1.0.0 and 1.1.0
both build); `status.json` (a freshness file) is not read by the build.
Upstream files ESTA and Canada's eTA under `visa_free`;
`ETA_RULES` in `rules.py` turns those back into authorisations (the ESTA match skips the notes that say
who is *exempt*, `ESTA_NEGATIONS`; a note that mentions ESTA but matches neither that nor
`ESTA_REQUIRED` fails the build). The sovereign-gap exceptions are written to
`docs/visa-gap-allowlist.txt`, which the coverage test reads.

Two more guards: whole states that upstream files under an area such as "and
territories" are read as the state (`WHOLE_SOVEREIGN_AREAS`), and the build fails if a
sovereign place has no dataset row for a passport unless it is a named gap
(`SOVEREIGN_GAP_*`); and a passport with fewer than `MIN_DATASET_ROWS` (150) dataset
answers is not shipped at all (Northern Cyprus, whose article gives one).

A fallback rule that no passport needs any more (an unused `GENERIC_RULE` place,
`IGNORED_DESTINATIONS`, `GAP_FILLS` or ETA rule, a stale `SOVEREIGN_GAP_*` entry, a `CORRECTIONS` entry upstream
now agrees with) is only a `WARNING:` line, repeated in the job summary of the scheduled refresh: it changes no
output, so upstream catching up must not turn the weekly job red or stop the publication. A `CORRECTIONS` entry whose
place upstream stopped answering ships as the override it has become (same answer, source `curated`) with a
warning. What stays fatal is what guards upstream data or leaves a place unanswered: an uncovered sovereign place with
no rule, a table entry naming a non-place, an override shadowing a special or travel_ban row. A failed scheduled refresh opens (or comments on) a "Visa data
refresh failed" issue.

### Publication for the app's updater

The same workflow has a `publish` job that rebuilds the assets every Monday and deploys them to
GitHub Pages (Settings > Pages > Source = "GitHub Actions"): `manifest.json` plus one
`visa_<code>.json` per passport (the default passport's `visa.json` is published as `visa_de.json`),
assembled by `tools/visa/make_site.py`. It publishes whether or not a data PR is open or merged, so
installed apps are current without a release. It refuses to publish unless every file parses, names
its passport and has requirements, and at least 150 passports are present. The manifest's
`dataFormat` must be bumped together with any change to the shape of a visa file.

The app side lives in `app/src/main/java/com/riedel/beyondborders/data/visa/update/`; the manifest's
`dataFormat` is checked against `SUPPORTED_DATA_FORMAT` in `VisaUpdate.kt`. Before a release, run the workflow once
(Actions tab, "Run workflow" on main) or the app has nothing to fetch. The publish job rebuilds from upstream independently of the data PR, so
published data can be newer than what is on main until the PR merges. That is intentional: ship as
published, no app-side curation. `visa-freshness.yml` also checks the published `manifest.json` (reachable,
versions 1, generated within 10 days, at least 150 passports).

### Signing the manifest

The manifest comes from the same host as the data (GitHub Pages of this repo), so its sha256 values only
catch corruption. `manifest.sig` closes that: base64 of an ECDSA P-256 / SHA-256 signature (DER) over the exact
bytes of `manifest.json`, made in `visa-refresh.yml` by `tools/visa/sign_manifest.sh` with the private key in the
repository secret `MANIFEST_SIGNING_KEY`. The step fails (no skip) when the secret is missing or empty, and
verifies its own output before upload. `advisory-refresh.yml` carries `manifest.sig` together with
`manifest.json` when it redeploys the site; a manifest without its signature would make every new app reject
updates. The app (`ManifestSignature.kt`, `ManifestPublicKeys.kt`) checks the signature before it parses the
manifest. A missing or malformed signature counts as "manifest not recognised" and a signature that does
not verify as a failed check that is retried later (GitHub Pages caches each file separately for about ten
minutes, so right after a deploy a device can briefly get an old `manifest.json` with the new `manifest.sig`;
the user sees "offline"): either way nothing is downloaded or deleted, and bundled and stored data stay.
There is no unsigned fallback. An empty `MANIFEST_PUBLIC_KEYS` would reject everything.

A valid signature alone would let an old signed manifest verify for ever, and a stale one lacks passports
added since, so the app would delete their stored copies. The manifest's `generatedAt` must therefore be
ISO-8601 with an offset (`make_site.py` writes it), and the app ignores a manifest whose `generatedAt` is
missing, unparseable, more than 90 days old or more than 2 days in the future (compared by UTC date). It also
persists the newest `generatedAt` it has ever accepted (`SettingsStore`, kept by *Delete everything*) and
ignores any manifest strictly older than that (a manifest dated after today is accepted but never recorded);
an equal one is fine, so re-running a publish works. An
ignored manifest behaves like an unrecognised one: nothing is downloaded or deleted and no retry is
scheduled. Clearing app data or reinstalling loses that mark, and replay protection then falls back to the 90-day bound
alone. Consequently `make_site.py --generated-at` with an old date produces a manifest that apps ignore.

One-time key setup (on your machine; the private key never goes into the repo):

```bash
openssl ecparam -name prime256v1 -genkey -noout -out manifest-key.pem
# public key as one base64 line (X.509 SubjectPublicKeyInfo, DER): this goes into ManifestPublicKeys.kt
openssl pkey -in manifest-key.pem -pubout -outform DER | base64 | tr -d '\n'; echo
gh secret set MANIFEST_SIGNING_KEY < manifest-key.pem
# store manifest-key.pem in the password manager, then:
rm -P manifest-key.pem   # or shred -u on Linux
```

The public key was generated on 2026-11-26 and is already in `ManifestPublicKeys.kt`; the private half is
the secret. An app that holds the key rejects an unsigned manifest, so the order matters (old apps ignore
`manifest.sig`, so steps 1 and 2 are safe for them):

1. Merge the PR that adds signing and the key.
2. Run "Visa data refresh" from the Actions tab, then "Advisory refresh". The first signs and publishes
   `manifest.sig`; the second must carry it along (`advisory-refresh.yml` refuses a run whose live
   manifest/signature pair does not verify).
3. Confirm the live signature verifies, by hand (`<public key base64>` is the string in `ManifestPublicKeys.kt`):

   ```bash
   curl -fsS https://riedel-david.github.io/Beyond-Borders/manifest.json -o m.json
   curl -fsS https://riedel-david.github.io/Beyond-Borders/manifest.sig | base64 -d > s.der
   echo '<public key base64>' | base64 -d | openssl pkey -pubin -inform DER -out pub.pem
   openssl dgst -sha256 -verify pub.pem -signature s.der m.json   # must print: Verified OK
   ```

4. Set the repository variable `MANIFEST_SIGNING_LIVE=true` (Settings > Secrets and variables > Actions >
   Variables), so `advisory-refresh.yml` refuses to carry a manifest that has lost its signature.
5. Only then cut any app release.

**Do not build a release from `main` until the live signature has verified (step 3).** The app holds the key,
so it rejects every unsigned or mismatched manifest and would never update visa data. From the moment the key
is listed, `visa-freshness.yml` also verifies the live signature against it.

Rotation: ship the new public key in an app release next to the old one, switch the secret once enough
installs have it, and drop the old key in a later release. `sign_manifest.sh` refuses a signing key that is not
in `MANIFEST_PUBLIC_KEYS`, so a wrong secret cannot publish an update that every
app rejects.

### Datasets over the air

Besides visa data and advisories the app can update five bundled reference datasets without a release (the advisories are signed by the same manifest, see below):
`climate.json`, `climate_regions.json`, `facts.json`, `entry.json` and `vaccines.json`. They are published as a
**second signed manifest**, `datasets.json` + `datasets.sig`, plus `datasets/<id>.json` (byte-identical copies of the
files on `main`; manifest ids `climate`, `climate_regions`, `facts`, `entry`, `vaccines`). It is separate from
`manifest.json` on purpose: that one is rebuilt from upstream on its own clock and its `generatedAt` drives the visa
replay rules, while these files come from `main` and move on other cadences, and an app that does not know the new
file simply ignores it.

```json
{"manifestVersion": 1, "generatedAt": "2026-12-14T06:00:00+00:00",
 "datasets": {"vaccines": {"file": "datasets/vaccines.json", "sha256": "<hex>", "bytes": 69683,
                           "revision": "2026-12-14T06:00:00+00:00", "format": 1,
                           "minAppVersionCode": 35, "large": false}}}
```

- `generatedAt` is renewed by every deploying run, so the app's 90-day rule means "no successful publish for 90
  days", not "no data change". `revision` is when that file's content last changed (kept from the live manifest while
  the sha256 is unchanged); the app installs a file only if its revision is strictly newer than what it has.
- `format` and `minAppVersionCode` come from `tools/datasets/formats.json`. Edit that file **in the same PR that
  changes a parser**: bump `format` when the file's shape changes, and `minAppVersionCode` to the first app build
  that reads it. Apps skip a dataset whose format they do not know. The app has a test that compares the file with its
  own table; the pre-deploy gate refuses a `minAppVersionCode` above the `versionCode` in `app/build.gradle.kts`.
- `large` is computed (file at least 100 KB: `climate_regions`, `facts`); it is informational only, since the weekly job
  runs on unmetered networks and Check now fetches everything on any connection.
- Signed with the same key and script as the visa manifest (`tools/visa/sign_manifest.sh <dir> datasets.json`
  writes `datasets.sig`; secret `MANIFEST_SIGNING_KEY`, keys in `ManifestPublicKeys.kt`).

**`datasets-publish.yml`** builds it from `main`'s assets (`tools/datasets/make_datasets.py`), carries the live visa
files, `manifest.json`/`manifest.sig`, `advisory.json` and the advisory heartbeat unchanged
(`tools/datasets/carry_live.py site`, which reuses the advisory site assembler), signs, runs the pre-deploy gate and
deploys. Triggers: a push to `main` touching one of the five assets or `formats.json` (latency only: a merge made with
the default token may not emit a push event), the end of `visa-refresh.yml` and `advisory-refresh.yml`, every
Tuesday 11:00 UTC (the guarantee: after the Tuesday 08:30 vaccines refresh and its auto-merge), and manual dispatch.
It is idempotent: when every file matches the live manifest and that was signed under 5 days ago, nothing is
deployed (dispatch input `force` overrides). All three publishers share the concurrency group `pages-publish`; GitHub
keeps only one pending run per group, so a run can be dropped, which only delays it.

Both other publishers carry `datasets.json`, `datasets.sig` and the listed files over from the live site
(`carry_live.py datasets`, verified against the signature and every sha256; a failure stops the job and the previous
site stays up), or their deploy would delete them. The gate checks it: a site without `datasets.json` when the live
one has it is refused, and that check is never softened.

**Held means unpublished.** The data PRs are unchanged (they open and auto-merge unless held), and the publisher reads
only `main`, so a held PR never reaches the app until a human merges it. Cadences: vaccines weekly (Tuesdays 08:30),
facts and entry monthly, climate yearly.

**The gate** (`tools/ci/predeploy_gate.py ... --datasets-only --build-datasets`; thresholds in its docstring): hard
failures are a missing or badly signed `datasets.json`, a listed file that is missing, does not match its sha256/size
or does not have the structure the app's parser needs (top-level key, enough places), a future `generatedAt`, a
revision later than `generatedAt`, flags that differ from `formats.json`, a `minAppVersionCode` above the build's
`versionCode`. Against the live manifest (softened by the `allow_big_change` dispatch input): `generatedAt` not newer, a
dataset dropped, a file shrinking over 40 %, over 5 % of a file's places lost, total size moving over 20 %. A failure
deploys nothing; the apps keep the data they have for up to 90 days, then fall back to the bundled copy. A scheduled
failure opens or comments on the issue "Datasets publish failed".

**Rollout order.** Release the app that loads these files first (it treats a missing `datasets.json` as "nothing to
do"), then merge this pipeline and run "Datasets publish" once from `main` (it needs `versionCode` in
`app/build.gradle.kts` to be at least `minAppVersionCode`). `visa-freshness.yml` then checks the published manifest
(reachable, signature, `generatedAt` within 10 days, every file served and matching) and opens "Datasets: published
manifest is unhealthy"; before the first publish it reports "not published".

**The advisory is signed by the same manifest.** `datasets.json` has a sixth entry, `advisory`, whose `file` is the
root `advisory.json` itself (not a copy under `datasets/`; `tools/datasets/formats.json` carries its `format` and
`minAppVersionCode`, 35 because no build can have a lower code than the declared one and apps that predate the entry
read only the five ids they know and ignore it). Apps that predate signing keep fetching `advisory.json` unsigned, so
it stays at the root and is published exactly as before; a build with the verification (`runAdvisoryUpdate`,
`parseAdvisoryManifest` in `data/advisory/`) fetches `datasets.json` and `datasets.sig`, checks the signature against
the same keys and the same 90-day window, and installs `advisory.json` only if its size and sha256 equal the entry's.
It has **no unsigned fallback**: a manifest without the entry is "not published", a signature or hash mismatch is
retried like being offline (Pages caches each file separately, so a device can briefly hold the new file with the old
manifest), an entry with a newer `format` or `minAppVersionCode` waits for an app update. Because the manifest and
the file it vouches for must change in one deploy, `advisory-refresh.yml` carries the live manifest, lists the new
advisory with `tools/datasets/with_advisory.py` (the other five entries are copied as published) and signs it with the
same key; `datasets-publish.yml` builds the manifest from the `advisory.json` it carried (`--advisory`), and the
pre-deploy gate refuses a site whose root `advisory.json` is not the one `datasets.json` signs. The app contacts only
GitHub Pages. Until the first datasets publish there is no `datasets.json` to extend and `advisory-refresh.yml` skips
that step (exit 3).

**Content gate on the publish jobs** (`tools/ci/content_gate.py`). The data PRs are held for a human when a week
changes too much, but `visa-refresh.yml`'s and `advisory-refresh.yml`'s publish jobs rebuild from upstream on their own.
Before assembling, they now count what would change against the files that are live (not main's): visa rows by
`diff_rows.py`'s rule, more than `VISA_MAX_CHANGED_ROWS` (100) holds; advisory entries by the PR body's rule, more than
`ADVISORY_MAX_CHANGES` (250) holds, and so does any country whose stance fell by 2 or more levels at once (a rise is
never held: a delayed warning is the worse mistake). Held, the job publishes the LIVE files again instead (visa: the
site is rebuilt from the live passport files with a fresh `generatedAt`, so the 90-day window keeps accepting it;
advisory: the previous file, with a renewed heartbeat and signature), writes the entries to the job summary and the
notify job opens "Visa data publication held" / "Advisory data publication held". Nothing is broken then and nothing
needs a re-run: next Monday judges again against the live files, so an upstream that corrects itself heals alone. A
change that is meant is released by dispatching the workflow with `allow_big_change`. Live files that cannot be read
fail the job (the previous site stays up). Past advisory weeks had no 2-level fall; if a real lifting ever trips it, the
hold is the intended outcome.

**Alarms** (`visa-freshness.yml`): `held-prs` (`tools/ci/held_prs.py`) opens "Data PR held: <kind>" when an open data
PR exists and nothing of a weekly kind (visa, advisory, vaccines) has merged for 14 days, or a monthly or yearly one
(facts, entry, climate) has been open that long; `datasets` also flags a dataset whose OWN `revision` is older than its
renewal rule allows (vaccines 105 days, facts and entry 125, climate 400), which `generatedAt` cannot show because
every publish renews it. `ci.yml` has a non-required `actionlint` job (workflow syntax, shellcheck off).

**A wrongly published file** is never rolled back: publish a corrected one (a changed file gets a new `revision`, so
reverting on `main` publishes the old content as new).

### Is a newer snapshot out?

`.github/workflows/visa-freshness.yml` runs every Monday, and on demand from the Actions
tab. It downloads the dataset's `index.json` and opens an issue (one per kind of problem, with a fixed title
per kind, none while one of that kind is open) only when a passport is added or removed upstream, the index
`schema_version` major changes, the index cannot be fetched or read, or the published
site's manifest is missing, older than 10 days, from another format version or has fewer than 150 passports. A separate `upstream-age` job (`tools/ci/upstream_age.py`) reads the LIVE files and opens one issue per kind (visa, or the US, UK or DE advisory source) when the newest upstream date is older than 21 days (visa `asOf`) or 45 days (newest `updated` per advisory source); it alerts and stops nothing, because `generatedAt` is stamped at publish time and would hide a dead upstream. Wikipedia
revision drift (`source_revision` against `dataset.sourceRevision` in `visa*.json`) is
expected weekly and is only listed in the job summary. It changes nothing in the repo;
the weekly pull request above carries the data itself.

## Regenerating the geo assets

The three assets are committed, so a normal build never needs this. Run it only after
changing the curation rules or taking a new Natural Earth release.

```sh
mkdir -p tools/geo/cache
curl -sL -o tools/geo/cache/ne_10m_admin_0_map_units.geojson \
  https://raw.githubusercontent.com/nvkelso/natural-earth-vector/master/geojson/ne_10m_admin_0_map_units.geojson

python3 tools/geo/build_geo.py
```

This writes `app/src/main/assets/places.geojson` (polygons, ~2.6 MB),
`places_labels.geojson` (label points, ~40 kB) and `places.json` (the registry, ~70 kB; besides names and areas it carries curated `landlocked` and `island` flags, which the achievement badges read). It fails loudly rather than shipping a
regression: the territory splits, the reverse merges and the continent buckets are
all asserted before anything is written. The polygons of a merged place are dissolved into one
outline (the internal borders go) and a junction shared by neighbours is rounded once, so no
seams or needle spikes appear; `tools/geo/test_dissolve.py` covers both
(`python3 -m unittest discover -s tools/geo -p 'test_*.py'`).

The curation rules — what gets merged, dropped, renamed or given a private code,
and why — live in [`tools/geo/rules.py`](../tools/geo/rules.py). Read that file
before changing anything about the place list.


## Regenerating the travel advisories

`app/src/main/assets/advisory.json` holds the US State Department, UK FCDO and German Auswärtiges Amt
travel advisories side by side: per country and source a `stance` (0-3, a common key only), the source's `label`, an `updated` date and the `url` of its country page. The US label is the feed's own
wording; the UK and German labels are short summaries the build writes from the flags those feeds
publish. It is generated, never edited by hand.

The German feed's four flags only encode the formal *Reisewarnung* and *Teilreisewarnung*. The AA's
second tier, "Von Reisen nach X wird (dringend) abgeraten", appears only in each country page's text
(Georgia, Israel and North Korea carry it with every flag false), and the AA's terms forbid showing its
information incomplete or out of context, so the build also fetches every country's page
(`/opendata/travelwarning/<node id>`, cached in `tools/advisory/cache/de_detail/`). The DE entry maps:
`warning` is stance 3 "Reisewarnung"; `partialWarning` is stance 2 "Teilreisewarnung"; otherwise a
sentence about travelling ("Reise(n)", "Aufenthalte", "abgeraten") gives stance 2 "Keine formelle
Reisewarnung, aber Reiseabraten (siehe Hinweise)", and none gives stance 0 "Keine formelle
Reisewarnung". Text alone never reaches 3, so the headline count, "Sources advising against travel to the whole country", is the formal warning only.
Those sentences are the optional DE-only field `notes` (a list of at most 3 strings, each at most 1500
characters, verbatim from the page, de-duplicated). Absent `notes` means none; a parser must ignore
anything in it that is not a string. A note is never cut. A German note over
`DE_NOTE_MAX_CHARS` never fails the build: on an entry with a formal flag the notes are left out with a warning and the stance and label stay those of the flag; on an entry without one the entry is withheld like any sentence the build cannot judge (listed as `[no hash]`; the remedy is raising `DE_NOTE_MAX_CHARS` or changing the extractor, there is no hash to review). A US or UK note over it is dropped with a warning naming source, country and length in the build log, and the build continues (the stance and label are unaffected). The limit is `DE_NOTE_MAX_CHARS` (1500, UTF-16 units; `MAX_ADVISORY_NOTE_CHARS` in the app is the same number), and the app drops one that is. It is an additive field, so `dataFormat` stays 1. The build refuses
(and writes nothing) if a page is missing for more than 10% of countries. A country with all flags false whose page is missing is
withheld (see the tripwire below), not an error.

The UK and German `label` texts are English and German whatever the app's language, so each such entry
also carries the optional `labelKey`, which names the text and lets the app show its own translation:
UK `uk_none`, `uk_all_whole`, `uk_essential_whole`, `uk_all_parts`, `uk_essential_parts`,
`uk_all_parts_essential_other`; DE `de_none`, `de_advised_against`, `de_partial`, `de_warning`. US
entries (the feed's own wording) have none. The app falls back to `label` for a missing, blank or
unknown key, so the field is additive and `dataFormat` stays 1. A new key needs a string in every
`values*/strings_advisory.xml`. Adding the field changes every UK/DE entry, so the first run after it
counts as a change and moves `generatedAt` once (`keep_if_unchanged` compares whole entries).

When several US feed entries map to one ISO code (Gaza and the West Bank are both Palestine), the most cautious
supplies link, tags and notes and the label names every rating. If the ratings differ the stance is capped at 2
(parts of the country), so one part's Level 4 does not count the whole territory as advised against.

```sh
python3 tools/advisory/build_advisory.py                        # downloads all three feeds (~430 small calls)
python3 tools/advisory/build_advisory.py --source tools/advisory/cache   # offline, from the last download
python3 -m unittest discover -s tools/advisory -p 'test_*.py'   # CI runs the same for tools/visa and tools/geo
```

Every `url` must be on `https`-hosts `travel.state.gov`, `www.gov.uk` or `www.auswaertiges-amt.de` (`URL_HOSTS` in `build_advisory.py`, `ADVISORY_URL_HOSTS` in `Advisory.kt`; keep them equal): an entry on any other host is skipped by the build and listed, and the app would drop it anyway. A skipped row is never guessed, defaulted or carried over: the source shows "No data" for that country until the cause is fixed, even if last week had a rating. The same holds for a US or UK name with no ISO mapping (`US_ALIASES`, `UK_ALIASES`), a malformed or undated entry, and, except for the two UK cases below, a German entry with a bad flag, node id, date or country code. The two exceptions are a UK page that cannot be fetched or read and an unknown FCDO alert flag: last week's UK row for that country is carried forward unchanged and listed as CARRIED, not refreshed (`updated` is untouched; the optional row key `carriedSince` dates the first carry and ages it, so after `DE_MAX_CARRY_DAYS` (35) days, or with no previous row, the country is skipped as 'No data' with a warning, never a build failure); carried rows count against the skip budget. The one deliberate hard stop left for a single row is German: a withheld entry carried forward from a standing stance older than 35 days (`DE_MAX_CARRY_DAYS`) fails the build, so a stale warning cannot stand for ever and a [no hash] entry is fixed in the extractor or the limit. Skips appear in the build log (`warning: SKIPPED ...`), the job summary, the data PR body and the failure issue. The skip budget is the app's `MIN_ADVISORY_RETAINED` (0.8): if more than 20 % of a source's countries would be skipped, the build fails. `--previous FILE` names the file "unchanged" is judged against (the weekly job passes the live published copy, so `generatedAt` only moves when an advisory does).

The build writes nothing unless every feed is reachable and each yields at least 150 countries. A feed
entry that does not map to an ISO code is skipped and listed (the source shows "No data" for it), not an
error; add the name to `US_ALIASES` or
`UK_ALIASES` in `build_advisory.py` (the US feed's `Category` is FIPS, not ISO, and the UK feed has no
code at all, so both are matched by name against `places.json`). For a row that is otherwise valid, a name in
neither table is auto-mapped only when exactly one place is a near match (`fuzzy_resolve`: similarity at least
0.92, a runner-up more than 0.05 behind, no sibling-territory word such as South/New/Papua/Dominican among the
differing words); the guess is logged as an `AUTO-MAPPED` build warning, so the first week holds the data PR for a
look, and adding the name to the alias table makes it permanent. No match means skipped as before.

`.github/workflows/advisory-refresh.yml` runs it on Mondays at 08:00 UTC (after visa-refresh) and publishes the result to GitHub Pages
(the `publish` job), and its `pull-request` job rebuilds independently and opens a data pull request on
`data/advisory-YYYY-MM-DD` when the bundled `advisory.json` differs from main in anything but
`generatedAt` and the sources' `fetchedAt` (`tools/advisory/data_pr.py`, which also writes the PR's list
of changed countries, capped at 40 lines). Only one such PR is open at a time, an older one is closed in
favour of the new one, and a stale one is closed when main already matches; merging it releases nothing.
The two jobs do not wait for each other, so a failed PR job does not stop the publication, and the other
way round; either failing opens the same issue. The PR job needs the same repo setting as the visa one; its
branches start `data/advisory-`, the visa ones `data/visa-`, and each workflow closes only its own.
Pages deployments replace the whole site, so `tools/advisory/make_site.py` copies
the live visa files (verified against the live manifest) into the same deployment, and
`visa-refresh.yml` carries the live `advisory.json` the other way. A failed run publishes nothing and
opens an issue that quotes the build's error text (also in the run's step summary).

The advisory file rides along on every visa publish too: `visa-refresh.yml` fetches the live
`advisory.json` and heartbeat (`tools/advisory/fetch_live.py`; Pages answers a first request for a missing
path with 503 then 404, which counts as absent). A live file that fails validation falls back to the bundled
copy with a `::warning::`; any other error fails the job, because the previous deployment keeps the live file
and silently publishing an older bundled copy over a newer one is worse.

Every advisory refresh also publishes `advisory-heartbeat.json` (the run time), even when the data is
unchanged. `visa-freshness.yml` opens an issue when it is more than 10 days old or missing while
`advisory.json` is live. German pages with no warning flag are scanned for travel-advice sentences
that extraction missed. A hit does not stop the build and needs no one. A sentence whose sha256 is in
`tools/advisory/de_reviewed.json` (per country code, with a reason) is known and ignored; any other hit
*quarantines* that feed entry (a reworded sentence has a new hash). The one exception is a deterministic rule layer, `auto_review` in `build_advisory.py` (no LLM, no network): a short sentence that is clearly hazard or hygiene guidance (fires, floods, volcanoes, bird flu, sun, food, night driving) and contains no conflict, border, ban or travel word is allowed, and the build adds its hash and reason to `de_reviewed.json` (`--reviewed FILE` picks another file), so the bot's additions show up as a diff of that file in the data PR. A reworded sentence of a country the last merged PR already withheld does not hold the PR again (its German entry is absent either way) as long as it replaces that sentence one for one; a second distinct sentence, a country not withheld before, a sibling record or a hashless record still holds. A miss stays withheld: its German
entry is left out (the app shows only the sources that are present, so nothing says "no warning"), every
other country and source builds, and the run stays green. If last week's file has a German stance of 1 or
more for that code, that entry is carried forward instead of dropped (`carriedForward` and
`previousStance` in the withheld record; stance 0, no entry or an unreadable previous file: dropped). The
previous file is `--previous`, else `--out`. Judging is per feed entry, then per code (Gaza and the West Bank
are both PS): if any entry of a code tripped, the whole code is withheld, unless another entry of it carries
a formal or partial warning flag (an extracted note alone is not enough), in which case the code publishes
with that sibling's stance (a formal warning is never dropped) and the tripped sentence is listed as
"sibling entry published". A calm sibling never leaves a plain "no warning" behind. The build logs
`warning: DE XX withheld, no German entry this week: [sha12] sentence` per sentence (`... entry withheld,
sibling entry published: ...` when another entry of the code still shows, listed but not counted) and a
closing `warning: German entries withheld this week (no DE entry for these countries): XX, YY`;
`--quarantine-out` writes the list (also when the limits below fail the build), both workflow jobs put it
in the job summary with a `::warning::` annotation on every run, and the data PR body lists "German
entries withheld this week" as `CODE [sha12] sentence`, with "kept last week's German stance N" for a
carried-forward one. Teach the extractor or add the hash and a reason later, at leisure. More than 10% of
the feed's entries, or more than 15 (`DE_MAX_MISSING_SHARE`, `DE_MAX_QUARANTINE`; countries withheld,
carried-forward ones included, against feed entries), is a changed feed or a broken extractor and fails
the build.

German notes are also not taken from a section about a territory of the country (Denmark's page keeps
its Greenland advice under a `Grönland` heading, and Denmark is not Greenland). The page's headings are
flat, so `TERRITORY_HEADINGS` in `build_advisory.py` lists them per country (DK, FR, GB, NL, US); a
sentence under such a heading is no note, but the tripwire still sees it, so on a country with no
formal flag a new one withholds that country's German entry until it is reviewed. Domestic sub-regions (Xinjiang, Oromia) are not territories.

The weekly data PR keeps the bundled asset current, so a fresh install without network starts from
current data once it is merged. Before a release, check that no `data/advisory-` PR is waiting; if the PR
job is broken, refresh by hand as the fallback: run the build (`--previous` the live file) and commit
`advisory.json`.

### Decision on the Auswärtiges Amt's terms

The German advisory feed is used under the Auswärtiges Amt's interface terms
(<https://www.auswaertiges-amt.de/de/service/opendata/open-data-schnittstelle-736118>). The app shows the
warning status and up to three quoted sentences and links to the full text. The contact step the terms
suggest (<https://www.diplo.de/kontakt>, naming the app and confirming acceptance) was not taken: decided
2026-12-11, risk accepted. The terms are a revocable permission, not a licence, and "komplett" is read
here as "nothing shown is altered or taken out of context", not "the whole page". If the Auswärtiges Amt
objects, switch the German advisory to link-only (status and link, no quoted sentences) and stop publishing
its derived `advisory.json` entries.

## Plug overrides (`facts.json`)

`plugs` comes from Wikidata, which cannot name a single IEC letter for the IEC 60906-1 plug (Brazil, South
Africa), so the generator drops those countries. `PLUG_OVERRIDES` in `tools/facts/build_facts.py` supplies
Brazil (C, N) and South Africa (C, M, N) from the IEC World Plugs list and the national standards (ABNT NBR
14136, SANS 164). An override applies only where Wikidata produced nothing, so a mapped Wikidata value
always wins. Rows from an override carry source tag `std` (listed under `sources.std`). If Wikidata later
supplies those countries, the facts gate sees a plug change and holds the run for review.

`facts.json` carries time zones, currency, holidays, plugs and driving side. Emergency numbers, calling
codes and official languages were removed from the app and the build on 2026-12-15 (not actionable enough to
keep unattended; the parser ignores such keys, so no schema change). The gate (`tools/facts/gate.py`) holds the run on any
change or removal of a plug or driving-side value. The first facts PR after that removal shrinks the file:
if `datasets-publish.yml` stops at the size gate, check the data PR, then Run workflow with `allow_big_change`.

## Entry portals and passport validity (`entry.json`)

`tools/entry/build_entry.py`, monthly via `entry-refresh.yml`. Per destination (ISO code under `places`):

- `url`, `host`, `sources`, `asOf`, `checkedAt`: the official e-visa / ETA / arrival-card portal (see the header of
  `build_entry.py`).
- `validity`: `{"n": <int>, "u": "m"|"d", "f": "a"|"l"}`, the minimum passport validity the UK FCDO states for the
  destination: `n` months (`m`) or days (`d`), counted from arrival (`a`) or from departure (`l`). Read by
  `tools/entry/validity.py` from the text under the "Passport validity requirements" heading of the FCDO
  entry-requirements part and nowhere else. Exactly one sentence shape is accepted ("'expiry date' at least N
  months|days after the date|day you arrive|enter|leave|depart|plan to leave"; N a number or one..twelve; 1 to 12 months
  or 1 to 365 days). The key is omitted, never guessed, when the heading is missing, the text says only "valid for the
  duration of your stay", two different figures appear (resident or visa exceptions, "more than", "usually"), or any
  other month/day figure sits in the section. The Schengen 10-year issue-date rule is not modelled. The app falls back
  to its generic six-month warning for a destination without the key.

A row may carry `validity` and no `url` (a destination with a stated rule but no published portal); consumers must not
assume a row has a `url`. An app that predates the field skips such rows (its parser needs `url`) and ignores the key on
the rows that have both, so the format number stays 1 and `minAppVersionCode` is unchanged.

Gate (`tools/entry/gate.py`, exit 3, the data PR is not armed for auto-merge): fewer than 80 % of the previously matched
validity destinations still match (FCDO reworded the page), or more than 10 destinations gained, lost or changed a figure
in one run. Both are skipped while the previous file has fewer than 20 matches. The build keeps last month's `validity`
for a destination whose FCDO page could not be fetched; a page that was read and no longer matches loses it.

## Keepalive

GitHub disables scheduled workflows after 60 days without repository activity, which would stop
the weekly data publishing (and after 90 days every app ignores the manifest). `keepalive.yml` runs
weekly and calls the enable API on every workflow in `.github/workflows`; a workflow found in state
`disabled_inactivity` that stays that way, or an enable call that fails, fails the run and opens the
issue "Workflows disabled and could not be re-enabled". It commits nothing and uses only the
built-in token.

Two premises are unverified (GitHub documents neither): that an enable call on an active workflow
restarts the 60-day clock, and what exactly counts as "activity". Auto-merged data PRs (a merge
commit on main whenever the data changes) are a second, independent source of activity.

Manual recovery: Actions tab, pick the workflow, "Enable workflow"; or merge any PR. If
`keepalive.yml` itself is the disabled one, nothing alerts, so check the Actions tab when the
published data stops updating.

## Data PRs and auto-merge

**Data PRs arm auto-merge.** After opening or updating its PR, each refresh workflow runs `tools/ci/enable_auto_merge.sh`, which runs `gh pr merge --auto --merge` on its `data/` branch only (never Dependabot), so the PR merges once `test` and `lint` pass. A PR that looks unusual is not armed and says why in its body ("Not auto-merged: ..."): `tools/ci/auto_merge_hold.py` holds it for a build warning (visa) or a skipped, carried or withheld advisory record that was not in the last merged data PR (the PR body carries a `hold-baseline` comment with the warnings and records, and their first-seen dates; a repeat is listed as known or long-standing and does not hold; an unreadable baseline holds on any warning), always for an overdue or expired German carry and for a German stance change, for more than `VISA_MAX_CHANGED_ROWS` changed rows (visa; past PRs changed 3 to 48), or more than `ADVISORY_MAX_CHANGES` changed entries (past PRs 12 and 122). The visa and advisory publish jobs do not depend on the PR, so holding costs nothing there; the climate, facts, entry and vaccines files are published from `main` by `datasets-publish.yml`, so a held PR for those is not published until it is merged. This needs Settings > General > "Allow auto-merge" (while it is off the step only warns) and a `main` ruleset requiring `test` and `lint`, readable with the workflow token; if the rules cannot be read or lack either check, the PR is held ("fail closed"). A hold also switches off an auto-merge armed by an earlier run the same day, and fails the job if that cannot be confirmed. The checks come from the `workflow_dispatch` run of `ci.yml` on the branch; their check runs attach to the PR head commit.

A held PR is not carried over: the next weekly run closes it as superseded and judges the fresh PR on its own run, so a one-off hold does not stick.

**An open data PR means** a check failed, auto-merge is blocked (setting off, or a required check missing), or the PR was held for review. Read the PR body: a hold reason is stated there; otherwise open the failed `test` or `lint` run. Fix or review it and merge by hand, or close it (the next weekly run opens a fresh one).

**Known gap.** A merge made with `GITHUB_TOKEN` does not trigger the push-to-main CI run, and the visa and advisory PRs are each tested only against their own base, not against each other. The next push to `main` by a human runs the full suite.
