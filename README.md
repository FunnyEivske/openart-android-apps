<div align="center">

<img src="./branding/openart-logo.png" alt="OpenArt Android Logo" width="112" height="112" />

# OpenArt Android Apps

</div>

Native **arm64-v8a** Android-utgaver av alle **16 ArtCraft-appene** (`storytold/*`) pluss offisiell katalogoppføring for **Krita Android**, skreddersydd for **Lenovo Idea Tab Pro Gen 2** (`3504×2190`, `144 Hz`) og **Lenovo Tab Pen Plus** (4 096 trykknivåer, helning, hover, håndflateavvisning og sideknapp).

> **Sikkerhetsprinsipp (Ingen automatisk upstream-publisering):**
> Upstream (`storytold/*`) kan **aldri** automatisk sende ut en oppdatering eller skadelig kode. Alle oppdateringer må inspiseres, pinnes til en nøyaktig 40-tegns commit-SHA og slippes manuelt av deg.

## 9 prioriterte nettbrett-apper (Lenovo først)

| App | Pennprofil | Sideknapp (primær / sekundær) | Ekstra optimalisering |
| :--- | :--- | :--- | :--- |
| **VectorCraft** | Myk tegnekurve | Node-redigering / Fargevelger | Snap, Shift/Ctrl/Alt, Kun penn |
| **PhotoCraft** | Myk tegnekurve + helning | Viskelær / Fargevelger | Maske, Kun penn, `largeHeap` |
| **CADCraft** | Lineær presisjonskurve | Snap / Høyreklikk | Ortho, Mål, Snap, Kun penn |
| **FilmCraft** | Lineær presisjonskurve | Kutt / Høyreklikk | Spill/Pause, Loop, `largeHeap` |
| **EffectCraft** | Lineær presisjonskurve | Keyframe / Hurtigmeny | Maske, Spill/Pause, `largeHeap` |
| **DesignCraft** | Lineær presisjonskurve | Snap / Høyreklikk | Hjelpelinjer, 3.5K-skalering |
| **FigCraft** | Myk tegnekurve | Node-redigering / Fargevelger | Hjelpelinjer, Snap, Kun penn |
| **LightCraft** | Myk tegnekurve + helning | Før/Etter / Viskelær | Maskepensel, `largeHeap` |
| **SoundCraft** | Lineær presisjonskurve | Kutt / Høyreklikk | **Lav-latens lyd**, `RECORD_AUDIO`, Opptak/Loop |

*(De 7 andre appene — AniCraft, TextureCraft, MaterialCraft, PdfCraft, WordCraft, DeckCraft og GridCraft — ligger klare som standardprofiler. Samsung S Pen og andre penner legges til etter at Lenovo er testet og bugfikset.)*

---

## Rask arbeidsflyt for trygge oppdateringer (3 steg)

### 1. Sjekk og skann upstream (read-only)
```bash
./scripts/check-upstream.sh vectorcraft
```
Viser nye commits siden `pinned_commit` og flagger risikable endringer (`build.rs`, `proc-macro`, nettverkskode, `std::process::Command`, `unsafe`, binærfiler). Skriptet endrer **ingenting** i repoet.

### 2. Pinn godkjent commit og øk versjon
```bash
./scripts/review-and-pin.sh vectorcraft <40-tegns-commit-sha> 0.1.0-alpha.2
```
Oppdaterer `apps-manifest.json` med `pinned_commit`, ny `version_code`, `approved_by` og `approved_at`, og regenererer `android-catalog.json`.

### 3. Push tagg manuelt for å bygge & signere APK
```bash
git add apps-manifest.json android-catalog.json
git commit -m "chore(release): pin vectorcraft v0.1.0-alpha.2"
git tag release/vectorcraft-v0.1.0-alpha.2
git push origin main release/vectorcraft-v0.1.0-alpha.2
```
GitHub Actions bygger APK-en fra den eksakte pinned commit-en, signerer den med din ene nøkkel, beregner SHA-256 og publiserer til GitHub Releases + `android-catalog.json`. Deretter får brukere i **OpenArt Hub Android** et varsel og kan oppdatere trygt med SHA-256-verifisering.

---

## GitHub Secrets (én felles signeringsnøkkel)

Legg inn disse 4 hemmelighetene under *Settings → Secrets and variables → Actions* i **både** `FunnyEivske/artcraft-hub` og `FunnyEivske/openart-android-apps`:

| Secret | Beskrivelse |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | Base64-kodet `.jks`-fil (se `~/.config/openart-signing/keystore.base64`) |
| `ANDROID_KEYSTORE_PASSWORD` | Passord for keystore-filen |
| `ANDROID_KEY_ALIAS` | `openart-release` |
| `ANDROID_KEY_PASSWORD` | Passord for selve nøkkelen |

## Verifiser lokalt

```bash
cargo test --workspace
python3 scripts/test-pipeline.py
```

---

## English Summary

This workspace provides a shared native Android shell (`crates/artcraft-android-shell`) and thin adapters for all 16 `storytold/*` ArtCraft creative apps (`apps/*-android`), with **Lenovo Idea Tab Pro Gen 2 (144 Hz)** and **Lenovo Tab Pen Plus** as Priority #1. Releases are strictly human-gated: zero cron jobs, mandatory 40-char `pinned_commit` verification in CI, single release keystore signing, and SHA-256 verification inside OpenArt Hub Android before handing APKs to Android's package installer.
