# Release 0.11.0 (versionCode 35): owner actions, in order

1. **Merge PR1, then PR2** (PR2 is this release branch with the bump to 0.11.0 and the docs). Wait for `test` and `lint`.
2. **Run the Release workflow** (`release.yml`, manual). It reads `versionName` 0.11.0, builds the signed APK (and AAB if asked) and creates a draft GitHub release; publish it so the README download link moves on. Upload the AAB to Play.
3. **Run "Datasets publish" once** from `main` (Actions tab). It needs `versionCode` 35 on `main` (the bump). Expect: a signed `datasets.json` + `datasets.sig` + `datasets/<id>.json` for climate, climate_regions, facts, entry, vaccines on https://riedel-david.github.io/Beyond-Borders/, the visa and advisory files carried over unchanged, gate passes. Before this run `visa-freshness.yml` reports the datasets as "not published", which is expected.
4. **Watch the first scheduled runs**: Monday visa-refresh 07:00, advisory-refresh 08:00 UTC and visa-freshness 09:30 (each must carry `datasets.json` over; a missing one is refused by the gate); Tuesday vaccines-refresh 08:30 (first data PR is held for review: read it and merge) and datasets-publish 11:00. Watch for issues titled "Datasets publish failed" or "Datasets: published manifest is unhealthy".
5. **Play Console**
   - App content > Health apps declaration: not a medical device, no diagnosis or treatment; confirm the privacy policy link.
   - Privacy policy URL: https://github.com/Riedel-David/Beyond-Borders/blob/main/docs/PRIVACY.md
   - Data safety: Health info not collected, not shared (ticks never leave the device); IP address and passport file name reach GitHub Pages; no other changes.
   - Store listing en-US and de-DE: paste title, short and full description from `fastlane/metadata/android/` (approve the health notice wording); paste `changelogs/35.txt` as the release notes.
   - Screenshots: new phone screenshots of the country sheet (weather, vaccines, entry link) are needed; the current set in `docs/screenshots/` predates it.
6. **State Department copyright page**: re-check the US State Department site's copyright and permissions page still allows reuse of the travel advisory data as stated in `THIRD_PARTY_NOTICES.md`.
