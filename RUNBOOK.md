# Runbook: keeping the pipelines alive

For whoever maintains this repo when the owner is not around. Names of secrets and variables only; values
live in GitHub (Settings > Secrets and variables > Actions) and the owner's password manager. Deeper
detail: `docs/DATA.md` (data refresh, manifest signing and its rotation). This file is checked by
`tools/ci/test_runbook.py`: it must name every workflow file and contain no secret material.

Installed apps get new data only from the GitHub Pages site, which the data workflows publish. A new app
version needs a human (release.yml plus an upload to Play). Everything else is meant to run unattended.

## The eleven workflows (`.github/workflows/`)

| File | When (UTC) | What it does |
|---|---|---|
| `ci.yml` | every push to `main`, every PR, manual | Required checks `test` (python tool tests, Gradle compile, unit tests, release assemble) and `lint`. Data PRs are opened with the default token, which does not trigger PR checks, so the refresh workflows dispatch `ci.yml` on their branch. |
| `visa-refresh.yml` | Mondays 07:00, manual | Job `refresh`: rebuilds visa assets and opens one `data/visa-YYYY-MM-DD` PR (auto-merge armed unless held). Job `publish`: rebuilds, signs, runs the pre-deploy gate and deploys the whole Pages site. Failed scheduled run: opens or comments on an issue. |
| `advisory-refresh.yml` | Mondays 08:00, manual | Job `publish`: builds `advisory.json` plus a heartbeat file and deploys the Pages site (carrying the live visa files). Job `pull-request`: a `data/advisory-YYYY-MM-DD` PR for the bundled copy. Failure opens or comments on an issue. It has no pre-deploy gate. |
| `climate-refresh.yml` | 15 July, manual | Rebuilds `climate.json` (CRU-CY monthly temperature and rainfall per country, 1991-2020 means) and opens one `data/climate-...` PR. Not auto-merged: the data is ODbL and changes at most yearly. The same run also rebuilds `climate_regions.json` (per-region monthly values for countries whose regions differ materially, from CRU TS 0.5 degree grid data and Natural Earth admin-1 polygons; about 100 MB download, around 9 minutes). A failure writes nothing; a `WARNING dropped: disagrees with the grid` line (Nepal and Bhutan today; temperature only, checked against the same CRU grid) means a country was left out, and more than 6 such countries, or a required one, fails the run. A failed scheduled run opens an issue. |
| `facts-refresh.yml` | 2nd of each month 06:30, manual | Rebuilds `facts.json` (time zones, currency, holidays, plus Wikidata plugs and driving side) and opens one `data/facts-...` PR. With no merged data PR yet to compare against, any build warning, and any change to a plug or driving-side value, more than 5 changed countries or a coverage drop hold the PR for review (exit 3 and a hold marker). A failed run opens an issue. The first run after emergency numbers, calling codes and languages left the build shrinks the file: if `datasets-publish.yml` then fails the size gate, run it once with `allow_big_change`. |
| `entry-refresh.yml` | 3rd of each month 07:30, manual | Rebuilds `entry.json` (official entry portal address per destination, from UK FCDO links, Wikipedia visa-policy references and Wikidata; only the destination's own government hosts, link-checked) and opens one `data/entry-...` PR. With no merged data PR yet to compare against, any build warning, more than 10 changed destinations or a URL moving to another host hold the PR for review (exit 3). Exit 1 = a source is down or coverage collapsed; nothing is written and the run fails. A full first build takes about 25 minutes. |
| `vaccines-refresh.yml` | Tuesdays 08:30, manual | Rebuilds `vaccines.json` (per country: vaccines named under the TravelHealthPro tiers 'Certificate requirements', 'Most travellers', 'Some travellers', as ids and a regional flag only, no prose) from the UKHSA TravelHealthPro country pages (OGL v3.0, about 262 pages, 1 s apart, about 10 minutes) and opens one `data/vaccines-...` PR. With no merged data PR yet to compare against, any build warning, any change to a country's certificate-requirement list or more than 25 changed countries hold the PR for review (exit 3). Exit 1 = too few pages, unparseable tiers, coverage below 80% of the previous file or a non-https URL; nothing is written. |
| `datasets-publish.yml` | Tuesdays 11:00, push to `main` touching the five dataset assets or `tools/datasets/formats.json`, after `visa-refresh.yml` and `advisory-refresh.yml` finish, manual | Builds `datasets.json` (second signed manifest: climate, climate_regions, facts, entry, vaccines, copied from `main`), carries the live visa and advisory files unchanged, signs `datasets.sig`, runs the pre-deploy gate and deploys the Pages site. Skips when nothing changed and the live manifest is under 5 days old (`force` overrides). A held data PR is not on `main`, so it is not published. Failed scheduled run: opens or comments on `Datasets publish failed`. |
| `visa-freshness.yml` | Mondays 09:30, manual | Read-only alarm. Opens issues titled `Visa data: ...` (passport added or removed upstream, schema change, unhealthy published site) and `Advisory data: refresh is not running` (heartbeat missing or older than 10 days), `Datasets: published manifest is unhealthy` (`datasets.json` missing, unsigned, older than 10 days or serving a file that does not match), plus `Upstream data: the visa source has stopped updating` and `Upstream data: the <US|UK|DE> advisory source has stopped updating` (the sources' own dates, visa `asOf` older than 21 days or advisory `updated` older than 45; one issue per kind). |
| `keepalive.yml` | Wednesdays 05:17, manual | Calls the enable endpoint for every workflow that is `active` or `disabled_inactivity`, never `disabled_manually`. Opens the issue `Workflows disabled and could not be re-enabled` and fails if one stays disabled. |
| `release.yml` | manual only | Reads `versionName` from `app/build.gradle.kts`, refuses an existing tag, verifies the signer against the pin, builds the signed APK (optionally the AAB), creates a GitHub release (draft by default). Never touches Pages or Play. |

The three publishers (`visa-refresh.yml`, `advisory-refresh.yml`, `datasets-publish.yml`) share the concurrency group `pages-publish` so they never deploy at the same time; each carries the others' files, because a deploy replaces the whole site.
Merging a data PR changes only `main`; it releases nothing.

## Secrets and variables (names only)

| Name | Kind | Used by | Purpose |
|---|---|---|---|
| `MANIFEST_SIGNING_KEY` | secret | `visa-refresh.yml` (publish) and `datasets-publish.yml`; `advisory-refresh.yml` carries the live signatures over | Signs `manifest.sig` and `datasets.sig`. Apps reject an unsigned or wrongly signed manifest. Rotation needs an app release (see `docs/DATA.md`). |
| `MANIFEST_SIGNING_LIVE` | variable | `advisory-refresh.yml`, `datasets-publish.yml` | When `true`, adds `--require-signature` to the advisory site check. |
| `RELEASE_KEYSTORE_B64` | secret | `release.yml` | Base64 of the release keystore. |
| `RELEASE_KEYSTORE_PASSWORD` | secret | `release.yml` | Keystore password. |
| `RELEASE_KEY_ALIAS` | secret | `release.yml` | Key alias. |
| `RELEASE_KEY_SHA256` | variable | `release.yml` | Pinned digest of the release key; unset or a different signer fails the release. |

Everything else uses the built-in workflow token with per-job permissions. `keepalive.yml` and `ci.yml`
need no secret. GitHub never shows a secret again after it is set, so a lost value must come from the owner's offline copy.

## Failures and the first step

- **A Pages deploy failed** (visa-refresh, advisory-refresh or datasets-publish `publish`): start a NEW run
  (Actions > the workflow > Run workflow on `main`). Do not use "Re-run failed jobs": it uploads a second
  `github-pages` artifact and `deploy-pages` refuses duplicates. The previous site stays live meanwhile.
- **Scheduled workflows stopped** (GitHub disables schedules after 60 days without repo activity): run
  `keepalive.yml` by hand, or open the Actions tab and press Enable workflow. If `keepalive.yml` itself is
  disabled nothing re-enables it and nothing alerts, because the alerting workflows are scheduled too. Re-enable it by hand (Actions tab,
  Enable workflow); whether repo activity clears the disabled state is unverified. Check the live `manifest.json` `generatedAt` now and then; the
  freshness check cannot warn you when it is itself disabled.
- **Refresh build failed** (red `refresh` or `publish`, issue opened): read the build's own error text in the
  issue. The builds fail closed and write nothing, so the last publication stays up. Fix upstream or the tool
  and run the workflow again; do not hand-edit generated assets under `app/src/main/assets`.
- **Pre-deploy gate failed** (`tools/ci/predeploy_gate.py`, visa-refresh `publish`): it fails closed on an
  unsound or unsigned manifest, a bad checksum, more than 3 passports lost, total size changing more than 20
  percent, any file shrinking more than 40 percent, or a `generatedAt` that is not strictly newer than the live one. A live
  fetch failure other than 404 also fails it. If the change is real, the owner override is: Run workflow on
  `visa-refresh.yml` with `allow_big_change` ticked. That softens only the comparison against the live site;
  signature and checksum checks stay fatal.
- **Advisory publication held for size** (`advisory-refresh` issue, reason "advisory.json grows from ... bytes, over the 1048576 cap of apps up to 0.12.1"): the live file was published again unchanged. The new file carries each source's text and is about 2 MB; apps up to 0.12.1 cap it at 1 MiB and would stop getting advisory updates. Release 0.12.2 first (it reads up to 4 MiB), then Run workflow on `advisory-refresh.yml` with `allow_big_change` ticked. The hold only fires on the crossing; once the live file is over 1 MiB it is quiet.
- **Datasets publish failed** (`Datasets publish failed` issue, or the gate in its log): the previous site stays up and apps keep their data. Read the gate line: a `versionCode` complaint means `tools/datasets/formats.json` asks for a newer app than `app/build.gradle.kts` has; a size, place or `generatedAt` complaint is a real data change, check the data PR, then Run workflow on `datasets-publish.yml` with `allow_big_change` ticked if it is intended. A site missing `datasets.json` is never softened. A corrected file is published by merging a corrected one; there is no rollback.
- **A data PR is held** (its body says why): a build warning or a withheld/skipped/carried advisory record that was
  NOT in the last merged data PR of the same kind (a repeating one is listed as "known" or "long-standing" and does
  not hold; a reworded sentence of an already-withheld country counts as known, and a feed name auto-mapped to a place by the advisory build holds once as an `AUTO-MAPPED` warning), an overdue or expired German carry, a change of a withheld country's German stance, more than 100 changed
  visa rows, more than 250 advisory changes, an unreadable count, or branch rules that do not require `test` and
  `lint`. The warning set is stored in each PR body as an HTML comment `<!-- hold-baseline: {...} -->`; do not
  delete it from a PR you merge, it is next week's baseline (without it every warning holds). Review it and merge by
  hand. Visa and advisory data do not wait for the PR; climate, facts, entry and vaccines are published from `main`, so a held PR for those stays unpublished until merged. Only one data PR per kind is open; a newer one closes the older.
- **Checks never report on a data PR**: the dispatch of `ci.yml` failed; run `ci.yml` on that branch by hand.
- **`visa-freshness` issue**: a passport added or removed upstream or a schema change needs a human refresh
  (`docs/DATA.md`). The heartbeat issue means advisory-refresh has not run for two Mondays: check it is enabled, then run it.
- **Release failed**: tag exists (bump `versionName`), `RELEASE_KEY_SHA256` unset or not a 64-hex digest, signer
  mismatch (the keystore secret was swapped), or a signature that does not verify. Never publish around the pin.

## What the app does with stale data

The app never hides data; it softens what it says. Weekly publication exists so this rarely shows.
- Installed apps accept a manifest only if its signature verifies, `generatedAt` is at most 90 days old and
  its data is strictly newer than what the device has. Past 90 days of silence the apps ignore the site and
  fall back to the data bundled in their release, which stays frozen until a new release.
- Visa data is marked outdated after 120 days and very outdated after 365 days from its `asOf` date;
  advisories after 30 and 90 days from `generatedAt`.
- A broken or unsigned publication is therefore not trusted by the app; the risk is staleness, not wrong data.

## Not in this repo

Play Console state (declarations, target SDK deadline each year, account contact), the offline copies of the
release keystore and manifest key, and the F-Droid or Izzy listings are the owner's. They cannot be checked from
here and are not covered by any workflow.
