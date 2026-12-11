# Play health-app disclaimer: draft for the owner

The paragraphs below are now in `fastlane/metadata/android/*/full_description.txt` (under HEALTH NOTICE / GESUNDHEITSHINWEIS); the owner approves the wording at the Play Console step. Policy basis (read 2026-12-11): health and medical apps need a clear
disclaimer in the app description that the app is "not a medical device and does not diagnose, treat, cure, or
prevent any medical condition", plus a reminder to consult a healthcare professional
(support.google.com/googleplay/android-developer/answer/16679511).

## Text to append to the full description

English (en-US):

> Beyond Borders is not a medical device and does not diagnose, treat, cure or prevent any medical condition. The vaccine information is general and taken from public health sources, and your own record of vaccinations stays on your device. Always consult a healthcare professional or a travel health clinic for medical advice, diagnosis or treatment before you travel.

German (de-DE):

> Beyond Borders ist kein Medizinprodukt und dient weder der Diagnose noch der Behandlung, Heilung oder Vorbeugung von Krankheiten. Die Impfhinweise sind allgemein gehalten und stammen aus öffentlichen Gesundheitsquellen; deine eigenen Impfangaben bleiben auf deinem Gerät. Lass dich vor der Reise immer von medizinischem Fachpersonal oder einer reisemedizinischen Praxis beraten.

Check the German "du" against the rest of `de-DE/full_description.txt` before using it.

## Length against the 4000-character limit

Characters (not bytes) in the current `fastlane/metadata/android/*/full_description.txt`, plus one blank line (2) and the new paragraph:

| Locale | Current | Paragraph | Total | Headroom |
|--------|---------|-----------|-------|----------|
| en-US | 3178 | 367 | 3547 | 453 |
| de-DE | 3274 | 378 | 3654 | 346 |

Both fit. Place it after the "not affiliated with any government" paragraph, before the sources list. The
store-listing rules in the owner's notes also apply: DE and EN only, no price or promo wording.

## Play Console steps (owner only)

- [ ] Policy > App content > **Health apps declaration**: declare the app, answer that it is not a medical device
      and has no diagnosis or treatment function, and confirm the privacy policy link.
- [ ] **Privacy policy URL**: https://github.com/Riedel-David/Beyond-Borders/blob/main/docs/PRIVACY.md (same URL
      as in the declaration and the store listing; it must be reachable without login).
- [ ] **Data safety** > Health and fitness > *Health info*: not collected, not shared. The vaccine ticks stay in
      `beyondborders.settings.xml`, which is excluded from cloud backup and device transfer, and no network code
      sends them. ("Collect" means transmitting data off the device.)
- [ ] Data safety: re-read the rest of the form (the open B5 item). The weekly update check discloses the IP
      address to GitHub Pages and, when a passport file is downloaded, the nationality in the file name; keep
      the existing answers consistent with that.
- [ ] Approve the EN and DE wording above, then have it appended to both `full_description.txt` files in a
      change (done in the 0.11.0 release branch).
- [ ] Submit the declaration before or with the release that carries the vaccine section.
