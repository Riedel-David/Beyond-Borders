# Data and regenerating assets

The bundled assets are committed, so a normal build never needs any of this.
Sources and checksums are recorded in [ASSET_SOURCES.md](../ASSET_SOURCES.md).

## Regenerating the visa asset

The bundled copy is the fallback; the app's own updater fetches newer publications (see below).

The source is the Visa-requirements dataset (<https://riedel-david.github.io/Visa-requirements/>, CC BY-SA 4.0,
derived from Wikipedia). The build downloads the latest publication every time and rewrites the `generated_at` date
and the per-passport Wikipedia revisions into `docs/visa-source-revisions.txt`, so nothing else needs updating by
hand for provenance.

```sh
mkdir -p tools/visa/cache
curl -sL -o tools/visa/cache/aa-travelwarning.json https://www.auswaertiges-amt.de/opendata/travelwarning
python3 tools/visa/build_visa.py                  # every passport (downloads the dataset first)
python3 tools/visa/build_visa.py --passport GB --source tools/visa/cache/visa-requirements
                                                    # just visa_gb.json, from the cached dataset
python3 tools/visa/build_visa.py --source ~/Visa-requirements/data   # offline, from a checkout
```

After rebuilding, refresh the recorded hashes as described in [ASSET_SOURCES.md](../ASSET_SOURCES.md).

### The weekly refresh pull request

`.github/workflows/visa-refresh.yml` runs the same steps every Monday 07:00 UTC (after Visa-requirements
republishes), regenerates `docs/visa-checksums.txt`, and opens one `data/visa-YYYY-MM-DD` pull request listing the
changed rows, but only when the data differs from `main` beyond `asOf` and the per-passport `sourceRevision`
(revision drift alone opens nothing; with no change an open data PR is closed). A failed build opens nothing and
opens or comments on a "Visa data refresh failed" issue. Merging releases nothing. The manual steps remain the
fallback (job red, territory CORRECTIONS needing a re-review). The workflow needs "Allow GitHub Actions to create and
approve pull requests" under Settings > Actions > General. An open `data/visa-` PR needs attention: see "Data PRs and
auto-merge".

The build refuses to write unless every one of the 252 places resolves to exactly one answer and every rule is still
live, so when the dataset starts covering a territory itself the override is reported dead instead of preserved.

- `special` (tourist card, invitation, partial bans) is the "Check requirements" category (violet band) at low
  confidence, with the dataset's note (cut at a sentence end to about 280 characters, `NOTE_MAX_CHARS`) or a generic
  "check the official requirements" note.
- Schema 1.1.0 adds `travel_ban`: the traveller's *own* government forbids travel (`allowed_stay_days` always null,
  raw text in `allowed_stay_raw`). Same CHECK category at low confidence, note = upstream note or the English-only
  `TRAVEL_BAN_FALLBACK_NOTE` (data in the asset, not a string resource); the ban statement always leads. A combined
  cell such as "eVisa / Travel banned" is `travel_ban` with the destination's rule in `alternative_statuses`; here
  `status` is **not** the least restrictive option, and the build never reads those alternatives, so it cannot become
  less restrictive than CHECK. The app never sees `alternative_statuses`; its two-passport combine works on the
  shipped category, where CHECK loses to any definite visa path of the other passport. The build accepts any 1.x
  `schema_version`; `status.json` is not read.
- Upstream files ESTA and Canada's eTA under `visa_free`; `ETA_RULES` in `rules.py` turns them back into
  authorisations (the ESTA match skips notes saying who is *exempt*, `ESTA_NEGATIONS`; a note that mentions ESTA but
  matches neither that nor `ESTA_REQUIRED` fails the build). Sovereign-gap exceptions go to
  `docs/visa-gap-allowlist.txt`, which the coverage test reads.
- Whole states filed upstream under an area such as "and territories" are read as the state
  (`WHOLE_SOVEREIGN_AREAS`). The build fails if a sovereign place has no row for a passport unless it is a named gap
  (`SOVEREIGN_GAP_*`), and a passport with fewer than `MIN_DATASET_ROWS` (150) answers is not shipped (Northern
  Cyprus).
- A fallback rule no passport needs any more (an unused `GENERIC_RULE` place, `IGNORED_DESTINATIONS`, `GAP_FILLS` or
  ETA rule, a stale `SOVEREIGN_GAP_*`, a `CORRECTIONS` entry upstream now agrees with) is only a `WARNING:` line
  (repeated in the job summary): it changes no output, so upstream catching up must not turn the job red. A
  `CORRECTIONS` entry whose place upstream stopped answering ships as the override it has become (source `curated`)
  with a warning. Fatal: an uncovered sovereign place with no rule, a table entry naming a non-place, an override
  shadowing a special or travel_ban row.

### Publication for the app's updater

The same workflow's `publish` job rebuilds the assets every Monday and deploys them to GitHub Pages (Settings >
Pages > Source = "GitHub Actions"): `manifest.json` plus one `visa_<code>.json` per passport (the default passport's
`visa.json` is published as `visa_de.json`), assembled by `tools/visa/make_site.py`. It publishes whether or not a
data PR is open or merged, so installed apps are current without a release, and published data can be newer than
`main` until the PR merges (intentional: ship as published, no app-side curation). It refuses to publish unless every
file parses, names its passport and has requirements, and at least 150 passports are present. The manifest's
`dataFormat` must be bumped with any change to the shape of a visa file; the app checks it against
`SUPPORTED_DATA_FORMAT` in `VisaUpdate.kt` (app side: `app/src/main/java/com/riedel/beyondborders/data/visa/update/`).
Before a release, run the workflow once (Actions tab, "Run workflow" on main) or the app has nothing to fetch.
`visa-freshness.yml` also checks the published `manifest.json` (reachable, version 1, generated within 10 days, at
least 150 passports).

### Signing the manifest

The manifest comes from the same host as the data, so its sha256 values only catch corruption. `manifest.sig` closes
that: base64 of an ECDSA P-256 / SHA-256 signature (DER) over the exact bytes of `manifest.json`, made in
`visa-refresh.yml` by `tools/visa/sign_manifest.sh` with the private key in the repository secret
`MANIFEST_SIGNING_KEY`. The step fails (no skip) when the secret is missing or empty and verifies its own output
before upload. `advisory-refresh.yml` carries `manifest.sig` with `manifest.json` when it redeploys the site. The app
(`ManifestSignature.kt`, `ManifestPublicKeys.kt`) checks the signature before parsing. A missing or malformed
signature counts as "manifest not recognised"; one that does not verify is a failed check retried later (Pages caches
each file separately for about ten minutes, so right after a deploy a device can briefly see an old manifest with the
new signature and show "offline"). Either way nothing is downloaded or deleted. There is no unsigned fallback, and an
empty `MANIFEST_PUBLIC_KEYS` would reject everything.

Replay protection: `generatedAt` must be ISO-8601 with an offset (`make_site.py` writes it). The app ignores a
manifest whose `generatedAt` is missing, unparseable, more than 90 days old or more than 2 days ahead (UTC date),
and any manifest strictly older than the newest `generatedAt` it ever accepted (kept in `SettingsStore`, survives
*Delete everything*; an equal one is fine, so re-running a publish works). An ignored manifest behaves like an
unrecognised one: no download, no deletion, no retry scheduled. Reinstalling loses the mark, leaving only the 90-day
bound. So `make_site.py --generated-at` with an old date yields a manifest apps ignore.

One-time key setup (the private key never goes into the repo):

```bash
openssl ecparam -name prime256v1 -genkey -noout -out manifest-key.pem
# public key as one base64 line (X.509 SubjectPublicKeyInfo, DER): this goes into ManifestPublicKeys.kt
openssl pkey -in manifest-key.pem -pubout -outform DER | base64 | tr -d '\n'; echo
gh secret set MANIFEST_SIGNING_KEY < manifest-key.pem
# store manifest-key.pem in the password manager, then:
rm -P manifest-key.pem   # or shred -u on Linux
```

Rollout order (an app holding the key rejects an unsigned manifest; old apps ignore `manifest.sig`, so steps 1 and 2
are safe for them):

1. Merge the PR that adds signing and the key.
2. Run "Visa data refresh", then "Advisory refresh" from the Actions tab. The first signs and publishes
   `manifest.sig`; the second must carry it along (`advisory-refresh.yml` refuses a run whose live manifest/signature
   pair does not verify).
3. Confirm the live signature verifies (`<public key base64>` is the string in `ManifestPublicKeys.kt`):

   ```bash
   curl -fsS https://riedel-david.github.io/Beyond-Borders/manifest.json -o m.json
   curl -fsS https://riedel-david.github.io/Beyond-Borders/manifest.sig | base64 -d > s.der
   echo '<public key base64>' | base64 -d | openssl pkey -pubin -inform DER -out pub.pem
   openssl dgst -sha256 -verify pub.pem -signature s.der m.json   # must print: Verified OK
   ```

4. Set the repository variable `MANIFEST_SIGNING_LIVE=true` (Settings > Secrets and variables > Actions > Variables),
   so `advisory-refresh.yml` refuses to carry a manifest that has lost its signature.
5. Only then cut any app release.

**Do not build a release from `main` until the live signature has verified (step 3)**: the app would reject every
manifest and never update visa data. Once the key is listed, `visa-freshness.yml` also verifies the live signature.

Rotation: ship the new public key in an app release next to the old one, switch the secret once enough installs have
it, drop the old key in a later release. `sign_manifest.sh` refuses a signing key not in `MANIFEST_PUBLIC_KEYS`.

### Datasets over the air

The app can update five bundled reference datasets without a release: `climate.json`, `climate_regions.json`,
`facts.json`, `entry.json` and `vaccines.json` (ids `climate`, `climate_regions`, `facts`, `entry`, `vaccines`). They
are published as a **second signed manifest**, `datasets.json` + `datasets.sig`, plus `datasets/<id>.json`
(byte-identical copies of the files on `main`). It is separate from `manifest.json` because that one is rebuilt from
upstream on its own clock and its `generatedAt` drives the visa replay rules, while these files come from `main`; an
app that does not know a file ignores it.

```json
{"manifestVersion": 1, "generatedAt": "2026-12-14T06:00:00+00:00",
 "datasets": {"vaccines": {"file": "datasets/vaccines.json", "sha256": "<hex>", "bytes": 69683,
                           "revision": "2026-12-14T06:00:00+00:00", "format": 1,
                           "minAppVersionCode": 35, "large": false}}}
```

- `generatedAt` is renewed by every deploying run, so the 90-day rule means "no successful publish for 90 days". A
  file's `revision` is when its content last changed (kept from the live manifest while the sha256 is unchanged); the
  app installs a file only if its revision is strictly newer than what it has.
- `format` and `minAppVersionCode` come from `tools/datasets/formats.json`. Edit it **in the same PR that changes a
  parser**: bump `format` when the shape changes and `minAppVersionCode` to the first app build that reads it. Apps
  skip a dataset whose format they do not know. An app test compares the file with its own table; the pre-deploy gate
  refuses a `minAppVersionCode` above the `versionCode` in `app/build.gradle.kts`.
- `large` (file at least 100 KB: `climate_regions`, `facts`) is informational only.
- Signed with the same key and script (`tools/visa/sign_manifest.sh <dir> datasets.json` writes `datasets.sig`).

**`datasets-publish.yml`** builds it from `main`'s assets (`tools/datasets/make_datasets.py`), carries the live visa
files, `manifest.json`/`manifest.sig`, `advisory.json` and the advisory heartbeat unchanged
(`tools/datasets/carry_live.py site`), signs, runs the pre-deploy gate and deploys. Triggers: a push to `main`
touching one of the five assets or `formats.json` (latency only: a merge by the default token may emit no push
event), the end of `visa-refresh.yml` and `advisory-refresh.yml`, every Tuesday 11:00 UTC (the guarantee, after the
08:30 vaccines refresh and its auto-merge), and manual dispatch. It is idempotent: when every file matches the live
manifest and that was signed under 5 days ago nothing is deployed (dispatch input `force` overrides). All three
publishers share the concurrency group `pages-publish`; a dropped pending run only delays. Both other publishers carry
`datasets.json`, `datasets.sig` and the listed files over from the live site (`carry_live.py datasets`, verified
against the signature and every sha256; failure stops the job and the previous site stays up), or their deploy would
delete them; the gate refuses a site without `datasets.json` when the live one has it, never softened.

**Held means unpublished.** Data PRs open and auto-merge unless held, and the publisher reads only `main`, so a held
PR never reaches the app until a human merges it. Cadences: vaccines weekly (Tuesdays 08:30), facts and entry
monthly, climate yearly.

**The gate** (`tools/ci/predeploy_gate.py ... --datasets-only --build-datasets`; thresholds in its docstring). Hard
failures: a missing or badly signed `datasets.json`; a listed file that is missing, mismatches sha256/size or lacks
the structure the parser needs; a future `generatedAt`; a revision later than `generatedAt`; flags differing from
`formats.json`; a `minAppVersionCode` above the build's `versionCode`. Against the live manifest (softened by the
`allow_big_change` dispatch input): `generatedAt` not newer, a dataset dropped, a file shrinking over 40 %, over 5 %
of a file's places lost, total size moving over 20 %. A failure deploys nothing (apps keep their data for up to 90
days, then use the bundled copy) and a scheduled one opens or comments on "Datasets publish failed".

**Rollout order.** Release the app that loads these files first (it treats a missing `datasets.json` as "nothing to
do"), then merge this pipeline and run "Datasets publish" once from `main` (`versionCode` must be at least
`minAppVersionCode`). `visa-freshness.yml` then checks the published manifest (reachable, signature, `generatedAt`
within 10 days, every file served and matching) and opens "Datasets: published manifest is unhealthy"; before the
first publish it reports "not published".

**The advisory is signed by the same manifest.** `datasets.json` has a sixth entry, `advisory`, whose `file` is the
root `advisory.json` itself (not a copy; `formats.json` carries its `format` and `minAppVersionCode`, 35 since no
build has a lower code; apps that predate the entry ignore it). Apps that predate signing keep fetching
`advisory.json` unsigned, so it stays at the root. A build with verification (`runAdvisoryUpdate`,
`parseAdvisoryManifest` in `data/advisory/`) fetches `datasets.json` and `datasets.sig`, checks the signature against
the same keys and 90-day window, and installs `advisory.json` only if its size and sha256 equal the entry's. There is
**no unsigned fallback**: no entry means "not published", a signature or hash mismatch is retried like being offline,
and an entry with a newer `format` or `minAppVersionCode` waits for an app update. Manifest and file must change in
one deploy, so `advisory-refresh.yml` carries the live manifest, lists the new advisory with
`tools/datasets/with_advisory.py` (the other entries are copied as published) and signs it;
`datasets-publish.yml` builds the manifest from the `advisory.json` it carried (`--advisory`), and the gate refuses a
site whose root `advisory.json` is not the one `datasets.json` signs. Until the first datasets publish there is
nothing to extend and `advisory-refresh.yml` skips that step (exit 3).

**Content gate on the publish jobs** (`tools/ci/content_gate.py`). Data PRs are held for a human when a week changes
too much, but the publish jobs of `visa-refresh.yml` and `advisory-refresh.yml` rebuild from upstream on their own, so
before assembling they count changes against the LIVE files: visa rows by `diff_rows.py`'s rule (more than
`VISA_MAX_CHANGED_ROWS`, 100, holds); advisory entries by the PR body's rule (more than `ADVISORY_MAX_CHANGES`, 250,
holds, and so does any country whose stance fell by 2 or more levels at once; a rise is never held, since a delayed
warning is the worse mistake). Held, the job republishes the LIVE files (visa: site rebuilt from the live passport
files with a fresh `generatedAt`; advisory: the previous file with a renewed heartbeat and signature), writes the
entries to the job summary, and the notify job opens "Visa data publication held" / "Advisory data publication
held". Nothing is broken and no re-run is needed: next Monday judges again, so an upstream that corrects itself
heals alone. A meant change is released by dispatching with `allow_big_change`. Unreadable live files fail the job
(the previous site stays up).

**Alarms** (`visa-freshness.yml`): `held-prs` (`tools/ci/held_prs.py`) opens "Data PR held: <kind>" when an open data
PR exists and nothing of a weekly kind (visa, advisory, vaccines) has merged for 14 days, or a monthly or yearly one
(facts, entry, climate) has been open that long. `datasets` also flags a dataset whose OWN `revision` is older than
its renewal rule (vaccines 105 days, facts and entry 125, climate 400), which `generatedAt` cannot show. `ci.yml` has
a non-required `actionlint` job.

**A wrongly published file** is never rolled back: publish a corrected one (a changed file gets a new `revision`, so
reverting on `main` publishes the old content as new).

### Is a newer snapshot out?

`visa-freshness.yml` runs every Monday and on demand. It downloads the dataset's `index.json` and opens an issue (one
per kind of problem, fixed title, none while one of that kind is open) only when a passport is added or removed
upstream, the index `schema_version` major changes, the index cannot be fetched or read, or the published manifest is
missing, older than 10 days, of another format version or has fewer than 150 passports. A separate `upstream-age` job
(`tools/ci/upstream_age.py`) reads the LIVE files and opens one issue per kind (visa, or the US, UK or DE advisory
source) when the newest upstream date is older than 21 days (visa `asOf`) or 45 days (newest `updated` per advisory
source); it alerts and stops nothing, because `generatedAt` is stamped at publish time and would hide a dead upstream.
Wikipedia revision drift (`source_revision` against `dataset.sourceRevision`) is expected weekly and only listed in
the job summary. The workflow changes nothing in the repo.

## Regenerating the geo assets

Only needed after changing the curation rules or taking a new Natural Earth release.

```sh
mkdir -p tools/geo/cache
curl -sL -o tools/geo/cache/ne_10m_admin_0_map_units.geojson \
  https://raw.githubusercontent.com/nvkelso/natural-earth-vector/master/geojson/ne_10m_admin_0_map_units.geojson

python3 tools/geo/build_geo.py
```

This writes `app/src/main/assets/places.geojson` (polygons, ~2.6 MB), `places_labels.geojson` (label points, ~40 kB)
and `places.json` (the registry, ~70 kB; besides names and areas it carries curated `landlocked` and `island` flags
the achievement badges read). It fails loudly rather than shipping a regression: territory splits, reverse merges and
continent buckets are asserted before anything is written. Merged places are dissolved into one outline and a
junction shared by neighbours is rounded once, so no seams or needle spikes appear; `tools/geo/test_dissolve.py`
covers both (`python3 -m unittest discover -s tools/geo -p 'test_*.py'`). The curation rules (what gets merged,
dropped, renamed or given a private code, and why) live in [`tools/geo/rules.py`](../tools/geo/rules.py); read it
before changing the place list.

## Regenerating the travel advisories

`app/src/main/assets/advisory.json` holds the US State Department, UK FCDO and German Auswärtiges Amt advisories side
by side: per country and source a `stance` (0-3, a common key only), the source's `label`, an `updated` date and the
`url` of its country page. The US label is the feed's own wording; the UK and German labels are short summaries the
build writes from the feeds' flags. It is generated, never edited by hand.

```sh
python3 tools/advisory/build_advisory.py                        # downloads all three feeds (~430 small calls)
python3 tools/advisory/build_advisory.py --source tools/advisory/cache   # offline, from the last download
python3 -m unittest discover -s tools/advisory -p 'test_*.py'   # CI runs the same for tools/visa and tools/geo
```

**German entries.** The feed's four flags only encode the formal *Reisewarnung* and *Teilreisewarnung*; the second
tier, "Von Reisen nach X wird (dringend) abgeraten", appears only in each country page's text, and the AA's terms
forbid showing its information incomplete or out of context, so the build also fetches every country's page
(`/opendata/travelwarning/<node id>`, cached in `tools/advisory/cache/de_detail/`). Mapping: `warning` is stance 3
"Reisewarnung"; `partialWarning` is stance 2 "Teilreisewarnung"; otherwise a sentence about travelling ("Reise(n)",
"Aufenthalte", "abgeraten") gives stance 2 "Keine formelle Reisewarnung, aber Reiseabraten (siehe Hinweise)", and none
gives stance 0 "Keine formelle Reisewarnung". Text alone never reaches 3, so the headline count ("Sources advising
against travel to the whole country") is the formal warning only. Those sentences are the optional DE-only field
`notes` (at most 3 strings, each at most `DE_NOTE_MAX_CHARS` = 1500 UTF-16 units, verbatim, de-duplicated; the app's
`MAX_ADVISORY_NOTE_CHARS` is the same number and it drops longer ones; a parser ignores non-strings). A note is never
cut. A German note over the limit never fails the build: with a formal flag the notes are left out with a warning
(stance and label stay); without one the entry is withheld like any sentence the build cannot judge (`[no hash]`;
remedy: raise the limit or change the extractor). A US or UK note over it is dropped with a warning. The field is
additive, so `dataFormat` stays 1. The build refuses (and writes nothing) if a page is missing for more than 10 % of
countries; a country with all flags false whose page is missing is withheld (tripwire, below), not an error.

**Full text.** Each entry may also carry `text`, the source's own advisory text, whole: a list of strings, one per
paragraph, where `# ` starts a heading line and `\u2022 ` a list item. It is nothing like `notes`: nothing is selected or
judged, so the skip, tripwire and reason rules do not apply to it. Scope per source: DE everything before the
`Reiseinfos` heading (whole sections only; the entry, health and FAQ parts after it are left out, and a page without
that heading carries no text); UK the warnings part only (part 0), without the insurance sentence and the "Before you
travel", "Travel insurance", "About FCDO travel advice" and "Get travel advice updates" sections, while embedded alerts
such as Niger's "US Security Alert" stay; US the feed `Summary` with its HTML stripped. A page that is only boilerplate has
no `text`. A German entry may be nothing but `text` (`textOnly`, see the tripwire). Over `MAX_TEXT_CHARS` (60,000 per entry) the text is left out with a warning and the entry keeps stance and
label; a build never fails for it. Additive, `dataFormat` stays 1, but not harmless for old apps: `advisory.json` grows from about
170 KB to about 2 MB (about 0.5 MB gzipped), and an app up to 0.12.1 caps it at 1 MB (`MAX_ADVISORY_BYTES`, now 4 MiB). Such an app
reads the manifest entry as `NoEntry` (`bytes !in 1..MAX`), keeps its bundled advisory data and gets no further advisory
updates until the app is updated. So publish the file only after 0.12.2 is on Play; the first publication needs
`allow_big_change=true`; until then the content gate of `advisory-refresh` holds the publication by itself
(`size_reason` in `tools/ci/content_gate.py`: the live file is under 1 MiB and the new one over it) and opens an issue. Rewriting `text` is not counted as a change by the data PR, the PR hold or
the content gate (`data_pr.change_lines`): the PR body lists "text of N entries changed" instead, so the first publication
and a week of reworded pages do not hold every data PR.

**Label keys.** UK and German `label` texts are English and German whatever the app's language, so each such entry
also carries the optional `labelKey`: UK `uk_none`, `uk_all_whole`, `uk_essential_whole`, `uk_all_parts`,
`uk_essential_parts`, `uk_all_parts_essential_other`; DE `de_none`, `de_advised_against`, `de_partial`, `de_warning`.
US entries have none. The app falls back to `label` for a missing, blank or unknown key (additive, `dataFormat`
stays 1). A new key needs a string in every `values*/strings_advisory.xml`.

When several US entries map to one ISO code (Gaza and the West Bank are both Palestine), the most cautious supplies
link, tags and notes and the label names every rating; if ratings differ the stance is capped at 2, so one part's
Level 4 does not count the whole territory.

**Skips, never guesses.** Every `url` must be on `https` hosts `travel.state.gov`, `www.gov.uk` or
`www.auswaertiges-amt.de` (`URL_HOSTS` in `build_advisory.py`, `ADVISORY_URL_HOSTS` in `Advisory.kt`; keep them
equal): an entry elsewhere is skipped and listed. A skipped row is never defaulted or carried over: the source shows
"No data" for that country until fixed, even if last week had a rating. The same holds for a US or UK name with no
ISO mapping (`US_ALIASES`, `UK_ALIASES`; the US feed's `Category` is FIPS and the UK feed has no code, so both are
matched by name against `places.json`), a malformed or undated entry, and (except the UK cases below) a German entry
with a bad flag, node id, date or country code. Exceptions: a UK page that cannot be fetched or read, and an unknown
FCDO alert flag, carry last week's UK row forward unchanged, listed as CARRIED (`updated` untouched; the optional row
key `carriedSince` dates the first carry; after `DE_MAX_CARRY_DAYS` (35) days, or with no previous row, the country is
skipped as "No data" with a warning). Carried rows count against the skip budget. The one hard stop for a single row
is German: a withheld entry carried forward from a standing stance older than 35 days fails the build, so a stale
warning cannot stand for ever. A name in neither alias table is auto-mapped only when exactly one place is a near match
(`fuzzy_resolve`: similarity at least 0.92, runner-up more than 0.05 behind, no sibling-territory word such as
South/New/Papua/Dominican among the differing words); the guess is an `AUTO-MAPPED` warning, so the first week holds
the data PR for a look, and an alias entry makes it permanent. Skips appear in the build log (`warning: SKIPPED ...`),
the job summary, the PR body and the failure issue. The skip budget is the app's `MIN_ADVISORY_RETAINED` (0.8): more
than 20 % of a source's countries skipped fails the build, as does any feed that is unreachable or yields under 150
countries (nothing is written). `--previous FILE` names the file "unchanged" is judged against (the weekly job passes
the live copy, so `generatedAt` only moves when an advisory does).

**Publishing.** `.github/workflows/advisory-refresh.yml` runs Mondays 08:00 UTC (after visa-refresh) and publishes to
GitHub Pages (the `publish` job); its `pull-request` job rebuilds independently and opens a `data/advisory-YYYY-MM-DD`
PR when the bundled `advisory.json` differs from main in anything but `generatedAt` and the sources' `fetchedAt`
(`tools/advisory/data_pr.py`, which also writes the list of changed countries, capped at 40 lines). Only one such PR
is open at a time (an older one is closed for the new one, a stale one when main already matches); merging releases
nothing. The two jobs do not wait for each other, either failing opens the same issue quoting the build's error, and
the PR job needs the same repo setting as the visa one. Each workflow closes only its own branches (`data/advisory-`,
`data/visa-`). Pages deployments replace the whole site, so `tools/advisory/make_site.py` copies the live visa files
(verified against the live manifest) into the same deployment and `visa-refresh.yml` carries the live `advisory.json`
the other way (`tools/advisory/fetch_live.py`; a first request for a missing path answers 503 then 404, which counts as
absent). A live file that fails validation falls back to the bundled copy with a `::warning::`; any other error fails
the job, because silently publishing an older bundled copy over a newer live one is worse. Every refresh also
publishes `advisory-heartbeat.json` (the run time), even when data is unchanged; `visa-freshness.yml` opens an issue
when it is over 10 days old or missing while `advisory.json` is live. Before a release, check that no `data/advisory-`
PR is waiting; if the PR job is broken, run the build (`--previous` the live file) and commit `advisory.json`.

**The tripwire.** German pages with no warning flag are scanned for travel-advice sentences extraction missed. A hit
does not stop the build and needs no one. A sentence whose sha256 is in `tools/advisory/de_reviewed.json` (per country
code, with a reason) is known and ignored; any other hit *quarantines* that feed entry (a reworded sentence has a new
hash). One exception is the deterministic rule layer `auto_review` in `build_advisory.py` (no LLM, no network): a
short sentence that is clearly hazard or hygiene guidance (fires, floods, volcanoes, bird flu, sun, food, night
driving) with no conflict, border, ban or travel word is allowed, and the build adds its hash and reason to
`de_reviewed.json` (`--reviewed FILE` picks another), visible as a diff in the data PR. A reworded sentence of a
country the last merged PR already withheld does not hold the PR again if it replaces that sentence one for one; a
second distinct sentence, a country not withheld before, a sibling record or a hashless record still holds.

A miss stays withheld: it gets no level (nothing says "no warning"), everything else builds and the run stays green.
If last week's file has a German stance of 1 or more for that code, that entry is carried forward instead
(`carriedForward` and `previousStance` in the withheld record; previous file is `--previous`, else `--out`). Otherwise
the country is not left without a German row: where the page has `text` (see above) the build publishes a *text-only*
entry, `{"stance": 0, "textOnly": true, "label": "German page text only; no level derived", "labelKey": "de_text_only",
"updated", "url", "text"}` with no `notes` and no `tags`. It claims no level, stance 0 only keeps the field a number, and
`textOnly` (additive, optional) tells a reader not to take that 0 for "no warning"; the withheld record gets
`textOnlyPublished`. A page with no text, an unreadable previous file or a stance-1 carry that has expired (a standing
warning going missing must be seen, not softened to text) leaves the country without a German entry, as before. Judging is per feed
entry, then per code (Gaza and the West Bank are both PS): if any entry of a code tripped the whole code is withheld,
unless another entry of it carries a formal or partial warning flag (a note alone is not enough), in which case the
code publishes with that sibling's stance and the sentence is listed as "sibling entry published". The build logs
`warning: DE XX withheld, no German entry this week: [sha12] sentence` per sentence (`no level this week ... - text-only
entry published` when one was) and a closing `warning: German entries withheld this week (no level; text-only entry
published for XX, no DE entry for the others): XX, YY`; `--quarantine-out` writes the list (also when
the limits fail the build), both jobs put it in the job summary with a `::warning::`, and the PR body lists
`CODE [sha12] sentence` (plus "kept last week's German stance N" or "published as a text-only German entry"). Teach the extractor or add the hash and a reason
later. More than 10 % of feed entries, or more than 15 (`DE_MAX_MISSING_SHARE`, `DE_MAX_QUARANTINE`; withheld
countries, carried-forward included) is a changed feed or broken extractor and fails the build.

German notes are not taken from a section about a territory of the country (Denmark's page keeps its Greenland advice
under a `Grönland` heading, and Denmark is not Greenland). Headings are flat, so `TERRITORY_HEADINGS` in
`build_advisory.py` lists them per country (DK, FR, GB, NL, US); a sentence under one is no note, but the tripwire
still sees it, so on a country with no formal flag a new one withholds the German entry until reviewed. Domestic
sub-regions (Xinjiang, Oromia) are not territories.

### Decision on the Auswärtiges Amt's terms

The German feed is used under the AA's interface terms
(<https://www.auswaertiges-amt.de/de/service/opendata/open-data-schnittstelle-736118>). The app shows the warning
status and up to three quoted sentences and links to the full text. The contact step the terms suggest
(<https://www.diplo.de/kontakt>) was not taken (decided 2026-12-11, risk accepted). The terms are a revocable
permission, not a licence, and "komplett" is read as "nothing shown is altered or taken out of context", not "the
whole page". If the AA objects, switch German advisories to link-only (status and link, no quoted sentences) and stop
publishing its derived `advisory.json` entries.

## Plug overrides (`facts.json`)

`facts.json` carries time zones, currency, holidays, plugs and driving side. `plugs` comes from Wikidata, which cannot
name a single IEC letter for the IEC 60906-1 plug (Brazil, South Africa), so the generator drops those countries.
`PLUG_OVERRIDES` in `tools/facts/build_facts.py` supplies Brazil (C, N) and South Africa (C, M, N) from the IEC World
Plugs list and national standards (ABNT NBR 14136, SANS 164). An override applies only where Wikidata produced
nothing; its rows carry source tag `std` (listed under `sources.std`). If Wikidata later supplies those countries the
facts gate sees a plug change and holds the run. The gate (`tools/facts/gate.py`) holds on any change or removal of a
plug or driving-side value. If `datasets-publish.yml` stops at the size gate after a shrinking facts PR, check the data
PR, then Run workflow with `allow_big_change`.

## Entry portals and passport validity (`entry.json`)

`tools/entry/build_entry.py`, monthly via `entry-refresh.yml`. Per destination (ISO code under `places`):

- `url`, `host`, `sources`, `asOf`, `checkedAt`: the official e-visa / ETA / arrival-card portal (see the header of
  `build_entry.py`).
- `validity`: `{"n": <int>, "u": "m"|"d", "f": "a"|"l"}`, the minimum passport validity the UK FCDO states: `n`
  months (`m`) or days (`d`), counted from arrival (`a`) or departure (`l`). Read by `tools/entry/validity.py` from the
  text under the "Passport validity requirements" heading of the FCDO entry-requirements part and nowhere else. Exactly
  one sentence shape is accepted ("'expiry date' at least N months|days after the date|day you
  arrive|enter|leave|depart|plan to leave"; N a number or one..twelve; 1 to 12 months or 1 to 365 days). The key is
  omitted, never guessed, when the heading is missing, the text says only "valid for the duration of your stay", two
  different figures appear (resident or visa exceptions, "more than", "usually"), or any other month/day figure sits
  in the section. The Schengen 10-year issue-date rule is not modelled. Without the key the app shows its generic
  six-month warning.

A row may carry `validity` and no `url`; consumers must not assume a `url`. An app that predates the field skips such
rows (its parser needs `url`) and ignores the key elsewhere, so the format number stays 1 and `minAppVersionCode` is
unchanged.

Gate (`tools/entry/gate.py`, exit 3, the data PR is not armed for auto-merge): fewer than 80 % of previously matched
validity destinations still match (FCDO reworded the page), or more than 10 destinations gained, lost or changed a
figure in one run. Both are skipped while the previous file has fewer than 20 matches. The build keeps last month's
`validity` for a destination whose FCDO page could not be fetched; a page that was read and no longer matches loses it.

## Keepalive

GitHub disables scheduled workflows after 60 days without repository activity, which would stop weekly publishing
(and after 90 days every app ignores the manifest). `keepalive.yml` runs weekly and calls the enable API on every
workflow in `.github/workflows`; a workflow found `disabled_inactivity` that stays so, or a failed enable call, fails
the run and opens "Workflows disabled and could not be re-enabled". It commits nothing and uses only the built-in
token. Two premises are unverified (GitHub documents neither): that an enable call restarts the 60-day clock, and what
counts as "activity". Auto-merged data PRs are a second, independent source of activity.

Manual recovery: Actions tab, pick the workflow, "Enable workflow"; or merge any PR. If `keepalive.yml` itself is the
disabled one nothing alerts, so check the Actions tab when published data stops updating.

## Data PRs and auto-merge

**Data PRs arm auto-merge.** After opening or updating its PR, each refresh workflow runs
`tools/ci/enable_auto_merge.sh`, which runs `gh pr merge --auto --merge` on its `data/` branch only (never
Dependabot), so the PR merges once `test` and `lint` pass. A PR that looks unusual is not armed and says why in its
body ("Not auto-merged: ..."). `tools/ci/auto_merge_hold.py` holds it for: a build warning (visa) or a skipped,
carried or withheld advisory record not in the last merged data PR (the body carries a `hold-baseline` comment with
the warnings, records and first-seen dates; a repeat is listed as known and does not hold; an unreadable baseline
holds on any warning); always an overdue or expired German carry and a German stance change; more than
`VISA_MAX_CHANGED_ROWS` changed rows (visa) or `ADVISORY_MAX_CHANGES` changed entries. The visa and advisory publish
jobs do not depend on the PR, so holding costs nothing there; climate, facts, entry and vaccines are published from
`main` by `datasets-publish.yml`, so a held PR for those is unpublished until merged. Auto-merge needs Settings >
General > "Allow auto-merge" (while off the step only warns) and a `main` ruleset requiring `test` and `lint`, readable
with the workflow token; if the rules cannot be read or lack either check the PR is held ("fail closed"). A hold also
switches off an auto-merge armed earlier the same day, and fails the job if that cannot be confirmed. The checks come
from the `workflow_dispatch` run of `ci.yml` on the branch and attach to the PR head commit.

A held PR is not carried over: the next weekly run closes it as superseded and judges the fresh PR on its own.

**An open data PR means** a check failed, auto-merge is blocked (setting off, or a required check missing), or the PR
was held. Read the PR body: a hold reason is stated there; otherwise open the failed `test` or `lint` run. Fix or
review and merge by hand, or close it (the next weekly run opens a fresh one).

**Known gap.** A merge made with `GITHUB_TOKEN` does not trigger the push-to-main CI run, and the visa and advisory
PRs are each tested only against their own base, not each other. The next human push to `main` runs the full suite.
