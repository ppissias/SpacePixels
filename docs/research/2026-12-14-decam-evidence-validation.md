# DECam evidence-pack scientific validation (F57)

Date: 2026-12-13 to 2026-12-14. This archive records the completed scientific validation (retired feature request [F57](../../FEATURE-REQUESTS.md#f57-scientific-validation-of-the-decam-evidence-packs)) of the nine DECam multi-night asteroid candidates on the `decam-final` board before their evidence packs go to the observing teams and to SARC, the Minor Planet Center's committee for archival observations:

- **DEEP (NOIRLab program `2019A-0337`):** `A01`, `A03`, `A05` and `B02` (`A01` also has two positions on 23 Aug 2022 from `2019A-0308`, LoVoCCS).
- **NOIRLab program `2024B-416996`:** `A07`, `A08`, `A09`, `A10` and `A11`.

## Baseline (12 Dec 2026 packs)

Nine objects over two or more nights, 95 positions, 79 with a Gaia G-referenced magnitude, orbit fit RMS 0.06–0.17″, arcs 2.1–6.2 days. Both ADES files passed the official ADES schema and the MPC test service. The 12 Dec 2026 packs were kept unchanged as the baseline; all rebuilt packs were written to a new folder.

## Decisions

- **2026-12-13:** Work one check at a time, reporting after each. Leave weak sub-stacks out of multi-night exports with a note rather than blocking export. Keep the 2024 magnitudes, labelled as approximate with each one's filter. Make the known-asteroid O − C test a reusable CLI command (`offsets`).
- **2026-12-14:** Postpone DECam-specific DECam Asteroid Database (DAD) checks (manual re-check later; do not hardcode a DECam-specific DAD line into SpacePixels). Fix the `PlateCorrectionFitter` overfitting bug uncovered on CCD `S24`, refit the DECam sessions, re-run `offsets`, rebuild both packs into new folders (keeping the 12 Dec 2026 packs untouched as baseline), and run the schema and MPC test-service check on the rebuilt files.

## Initial audit findings (2026-12-13)

Read from the code, the workspace's `objects/*.object.json`, each detection report's `mpc_measurements.json` and `identification_checks.json`, and the 12 Dec packs' HTML, CSV and ADES files.

1. **Weak sub-stacks reported, and an undetected one given the smallest σ.** [SubStackAstrometry](../../../JTransient/src/main/java/io/github/ppissias/jtransient/core/SubStackAstrometry.java) classifies a sub-stack below `CLEAR_SNR = 5` as marginal. Three such sub-stacks reached the 12 Dec `2024B-416996` ADES file:

   | Object | Position (UTC) | Filter | Sub-stack SNR | σ in 12 Dec ADES |
   |---|---|---|---|---|
   | A08 | 2024-11-01 03:42:56.963 | i | **−1.0** | **0.10″** |
   | A08 | 2024-11-01 02:20:38.971 | i | 4.1 | 0.17″ |
   | A07 | 2024-11-03 03:43:00.352 | r | 1.3 | 0.42″ |

   Two causes: [LinkedExport.object](../../src/main/java/eu/startales/spacepixels/mpc/LinkedExport.java) lacked the clear-sub-stack guard, and [AstrometricReduction](../../src/main/java/eu/startales/spacepixels/mpc/AstrometricReduction.java) dropped the centroid uncertainty term when SNR ≤ 0 (treating a measured non-detection as "unknown SNR"). Removing all three positions leaves every object with at least two positions per night.
2. **No exposure counted twice.** On 1 Nov 2024 the `r` and `i` sessions are alternating separate exposures (~3 min apart). Within a session, sub-stacks partition consecutive frames with each frame used once, and every reported stack position is a measured centroid rather than a fitted-path sample.
3. **Timestamps.** Single-frame times use `DATE-OBS + EXPTIME/2`; sub-stack times use the mean of contributing frame mid-exposure times, with frames shifted along the motion to that epoch.
4. **Mixed filters under band `G`.** Magnitudes are calibrated on the frames' Gaia DR3 stars with a solar colour term ([GaiaMagnitudes](../../src/main/java/eu/startales/spacepixels/mpc/GaiaMagnitudes.java)); the 12 Dec pack did not report which filter each magnitude came from.
5. **Absolute astrometry not yet measured.** Saved `identify` logs also flagged numbered asteroid `636966 (2015 BX26)` 35″ from detection `T4` in the 1 Nov 2024 `r` session, requiring explanation.
6. **DECam Asteroid Database (DAD): no coverage.** Queried via the NOIRLab Data Lab TAP service on 2026-12-13: `dad_dr2` spans 2012-10-25 to 2018-04-21 (MJD 56225–58230, 23,622 exposures) and `dad_dr1` spans 2012-10-25 to 2016-10-25 (4,073 datasets). Neither covers `2019A-0337`, `2019A-0308`, `2024B-416996`, or fields near the two search areas (no coverage, not "no match").
7. **Nights found along a predicted orbit.** `A01`'s nights of 22, 23 and 27 Aug 2022 were recovered along the orbit rather than blindly detected, requiring explicit control-place evidence in the pack.

## Checks 1–7

1. **Clear sub-stacks only (`06640ff`, SP-29).** Both `export` and the Asteroids & Comets window exclude sub-stacks below `CLEAR_SNR` (recording them under `subStacksLeftOut` / export notes), and `AstrometricReduction` produces no observation when measured SNR ≤ 0. Re-exporting dropped exactly the three weak positions above; the `DEEP` ADES file was unchanged.
2. **Known-asteroid O − C (`df042ca`, `8cf00ff`).** Implemented as `spacepixels-cli offsets` (single frames and `--sub-stacks` against JPL Horizons, prediction 3σ ≤ 1.0″). `636966 (2015 BX26)` was confirmed as a separate detection (`T1`/`T2`/`T7`, within 0.07″ of Horizons), ruling out any offset on `T4`. Initial runs flagged a systematic +0.27″ offset on `63655 (2001 QV113)` and `(2022 QD256)` on CCD `S24` (28 Aug 2022), matching `A01`'s 27 Aug `S24` offset; resolved by the `PlateCorrectionFitter` fix and 16-session refit below.
3. **Photometry, filters and colour rule (`f0dfde1`, `4d59aae`).** Magnitudes are measured using all reportable positions of an object on a night (independent of export subset); single-position nights emit no magnitude (`A08` 1 Nov `i` stack at 00:58:35). Packs label magnitudes `"approximate, Gaia G-referenced"`, list per-position filters and per-filter medians, and check two-filter pairs within 20 minutes (`r − i` on 1 Nov 2024: `A10 +0.61 ± 0.19` over 3 pairs; `A09 −0.24 ± 0.30` over 2 pairs; neither exceeds 3σ outside the asteroid range `+0.10` to `+0.25`).
4. **Timestamps (`94c8390`).** Audited across all 2,617 original frames: `MJD-END − MJD-OBS = EXPTIME` (120.000 s), `MJD-OBS` agrees with `DATE-OBS` to 0.45 ms, prepared frames and detection runs agree to < 1 ms, and all 92 exported `obsTime` values (12 single / 36 sub-stack in `2024B`; 32 single / 12 sub-stack in `DEEP`) agree with frame mid-exposure times and exposures to within 1.5 ms.
5. **Nights found along the orbit (`a2adcfd`, SP-29).** Both CLI and GUI evidence packs now include the two-detected-night recovery search, control-place SNRs, side-by-side comparison pictures and leave-one-night-out orbit predictions. Re-running `recover` on `A01`'s two detected nights alone (`T9` on 24 Aug, `T6` on 28 Aug):

   | Night | Frames | Places tried | SNR | Control SNRs | Offset from prediction | 3σ uncertainty |
   |---|---|---|---|---|---|---|
   | 22 Aug | 3 | 13,957 | 16.7 | 3.3, 4.3, 3.9 | 3.0″ | 35″ |
   | 23 Aug | 5, two visits (7 motions) | 20,342 | 10.7 | 3.3, 3.5, 3.4, 3.2 | 1.3″ | 15″ |
   | 27 Aug | 3 | 2,411 | 8.7 | 2.4, 2.9, 3.2 | 0.45″ | 7.6″ |

   Each found place is 2.7–3.9× the strongest control, visible in single frames (centroid SNR 8–24), and moves along the predicted track to ≤ 0.1″ over ~4″ of motion. Leave-one-night-out fits predict the omitted night to 0.12–0.19″ (22 Aug, 3σ 1.8″), 0.16–0.21″ (23 Aug, 3σ 0.33″) and 0.25–0.35″ (27 Aug, 3σ 0.46″).
6. **Independent orbit cross-check (`fe26431`, `6af3019`).** Checked with SpacePixels and Find_Orb (isolated scratch copy). `A01` agrees closely across both fitters, and removing its two `2019A-0308` (23 Aug) positions barely changes its orbit. Across all 92 positions, 53% / 88% / 96% fall within 1 / 2 / 3σ (2D normal expectation 39% / 86% / 99%). Cut-outs of the four ≥ 3σ positions (`A09` 3 Nov 03:29:14, `A07` 1 Nov 02:48:38, `A08` 1 Nov 03:42:56.909, `A09` 3 Nov 00:53:15) showed no nearby star, cosmic ray, edge or artefact, so all four were retained.
7. **Rebuilt packs schema and MPC test service (2026-12-14).** Both rebuilt ADES files pass the official ADES schema (`valid: true, problems: []`) and were accepted by the MPC test service (HTTP 200; test submissions are not processed):
   - **`2024B-416996`:** submission ID `2026-12-14T15:04:16.794_000013KJ`; SHA-256: ADES `e60392e9f1ef85c9f2ef41ad44590f3238e3578fafaed8c64c1f6bc8364b55bd`, CSV `556578ffe229897a3b912f94cde3cba9d05b56bb47ed897b7f5ec5276c9a0257`, HTML `020a744183a6ef18fd44e5174a3a83667f218bfe5113f3bfefe94a3ed1c32700`, PDF `9091c41c22ac795b2f0ef943d8e5b5bf6d97a8536cc925bea7f0a3abe8f27a99`.
   - **`DEEP_2019A-0337`:** submission ID `2026-12-14T15:05:41.210_000013Kg`; SHA-256: ADES `9218dd070ce701fb60d8d8ed0dd1ba10c9f0420ffabd8cb5279ec320bb5949cc`, CSV `9ad0becd48850fe2ef289ffc1e006cd00dc5f8c4e9dc719189721bbd8d0a73af`, HTML `0968691aed66e87fc31ec42dff31246fe9a7192ca8c9a6ffed01b3b4b3c2868b`, PDF `7fcb0c4cb92cf09df536b3de180e22c932fc453afcd81f7abcad0da53d8d4dfc`.

## CCD S24 root cause, `PlateCorrectionFitter` fix, and refit (`8cf00ff`)

FITS cut-outs ruled out star blends; the source NOIRLab `TPV` WCS headers were sound. `PlateCorrectionFitter` had four defects on sparse aligned sessions:

1. Cross-validation split by frame index (`f % 2 == 0`), placing identical aligned star coordinates into both training and test sets.
2. Sample floors counted `frames × stars` rather than distinct catalogue stars.
3. Flat-topped saturated stars and extended sources (galaxies) were retained during matching.
4. Sparse-field Gaia fetching stopped at `G = 18.5`, leaving high-latitude DECam CCDs with only 30–48 stars and empty corners where cubic fits overfit and extrapolated by +0.3–0.5″ on `S24` (and doubled RMS on `S19`).

Fixing `PlateCorrectionFitter` (5-fold star-level CV, distinct-star floor `terms × 3`, outer-residual regression guard, saturation and `> 1.7×` median-FWHM filtering, sparse-field Gaia fallback to `G = 20.0`, and `GOOD_ENOUGH_P90_PX = 0.25`) and refitting the 16 DECam sessions brought after-fit p90 to 0.20–0.37 px across all sessions, eliminated all 4 `S24` sub-stack outliers (`5 → 1` total), and tightened dataset-level O − C:

| Dataset | Single frames | Mean (RA, Dec) | RMS (RA, Dec) | Sub-stacks | Mean (RA, Dec) | RMS (RA, Dec) |
|---|---|---|---|---|---|---|
| 2022 VR (before refit) | 1718 (40 objects) | +0.04″, −0.01″ | 0.11″, 0.09″ | 133 (42 objects) | +0.03″, −0.01″ | 0.09″, 0.08″ |
| **2022 VR (after refit)** | **1718 (40 objects)** | **+0.03″, −0.04″** | **0.08″, 0.08″** | **133 (42 objects)** | **+0.02″, −0.03″** | **0.05″, 0.06″** |
| 2024 r (before refit) | 264 (7 objects) | −0.01″, +0.01″ | 0.08″, 0.09″ | 30 (7 objects) | −0.02″, +0.02″ | 0.04″, 0.04″ |
| **2024 r (after refit)** | **264 (7 objects)** | **−0.00″, +0.01″** | **0.07″, 0.09″** | **30 (7 objects)** | **−0.01″, +0.02″** | **0.03″, 0.03″** |
| 2024 i (before refit) | 137 (5 objects) | −0.01″, +0.00″ | 0.10″, 0.07″ | 18 (6 objects) | −0.01″, +0.03″ | 0.05″, 0.04″ |
| **2024 i (after refit)** | **137 (5 objects)** | **−0.00″, −0.00″** | **0.09″, 0.08″** | **18 (6 objects)** | **+0.00″, +0.02″** | **0.04″, 0.03″** |

## Before/after comparison against the untouched 12 Dec 2026 baseline

- **Positions removed (3 weak sub-stacks, Check 1):** `2024B-416996` drops from 51 → 48 (`A07` 2024-11-03 03:43:00 SNR 1.3; `A08` 2024-11-01 02:20:38 SNR 4.1 and 03:42:56 SNR −1.0). `DEEP_2019A-0337` stays at 44 positions. Total: 95 → 92 positions (78 with magnitudes, 14 without: 3 in `DEEP`, 11 in `2024B`).
- **Position shifts (from refitted `plate_correction.json`, `8cf00ff`):**
  - `2024B-416996`: all 48 retained positions shift by 0.004″–0.063″ (median 0.017″).
  - `DEEP_2019A-0337`: 35 positions shift by 0.005″–0.103″; `A01`'s 6 positions on 24 Aug (`S29`, previously cubic-overfit on 30 stars) shift by 0.209″–0.243″, and `A01`'s 3 positions on 27 Aug (`S24` top edge) shift by 0.128″–0.134″, cutting `A01`'s 27 Aug orbit residuals from +0.18–0.29″ to +0.03–0.12″ and its 5-night largest offset from 0.29″ to 0.14″ (`RMS 0.06″ → 0.05″`).
- **Magnitudes (Check 3):** `A08` 2024-11-01 00:58:35 (`i`, sole reportable position on that night) loses its magnitude (`23.83 → none`). Retained magnitudes move by up to 0.42 mag in `2024B-416996` (`A09` 3 Nov 03:29:14 `+0.42`, `A07` 3 Nov 00:55:29 `−0.38`) and up to 0.31 mag in `DEEP_2019A-0337` (`A03` 28 Aug 07:50:18 `+0.31`); all medians are reported per filter.
- **Orbits (12 Dec → 14 Dec):**
  - `A01`: `a 3.11 → 3.09`, `e 0.066 → 0.045`, `i 8.27° → 8.52°`, `RMS 0.06″ → 0.05″`, `max 0.29″ → 0.14″`
  - `A03`: unchanged (`a 2.67`, `e 0.199`, `i 11.04°`, `RMS 0.10″`, `max 0.18″`)
  - `A05`: `a 2.61`, `e 0.101`, `i 2.38°`, `RMS 0.06″ → 0.05″`, `max 0.12″ → 0.11″`
  - `B02`: unchanged (`a 2.64`, `e 0.043`, `i 0.82°`, `RMS 0.10″`, `max 0.22″`)
  - `A07`: `a 2.40 → 2.44`, `e 0.068 → 0.052`, `i 2.42° → 2.39°`, `RMS 0.12″`, `max 0.42″ → 0.41″`
  - `A08`: `a 3.08 → 3.19`, `e 0.110 → 0.116`, `i 2.80° → 2.75°`, `RMS 0.11″`, `max 0.33″ → 0.31″`
  - `A09`: unchanged (`a 2.41`, `e 0.145`, `i 2.26°`, `RMS 0.17″`, `max 0.48″`)
  - `A10`: unchanged (`a 2.60`, `e 0.028`, `i 1.53°`, `RMS 0.10″`, `max 0.22″`)
  - `A11`: `a 2.44 → 2.50`, `e 0.111 → 0.124`, `i 7.85° → 7.76°`, `RMS 0.09″ → 0.10″`, `max 0.24″ → 0.25″`
- **`A11` 1 Nov sub-stacks (SNR 5–8 visual review):** Inspected all 6 sub-stack PNGs in the rebuilt pack: all three `r` sub-stacks (S/N 7.5–7.6) and the first and third `i` sub-stacks (S/N 8.7, 7.9) show clean detections centred on the crosshairs; the middle `i` sub-stack (02:20:38 UTC, S/N 5.8) is the faintest (`−0.25″, +0.04″` from orbit, ~1.8σ) and is directly inspectable in the pack.

## Evidence additions and GUI verification

All five evidence-pack additions were implemented and included in both rebuilt packs:
- Per-position provenance table (HTML/PDF) and CSV columns (`snr`, `frame_count`, `fits_files`) (`2373038`).
- One labelled PNG per reported sub-stack (`images/<obj>/<obj>_substack_<nn>_<time>.png`, HTML/PDF grid) (`635a4af`).
- Known-asteroid O − C table per dataset via `--offsets <[label=]file.json>` (`d739f38`).
- Expanded known-object and MPC ITF search records (services, search radii, magnitude limit, dates, ITF snapshot) (`3b24a3c`).
- Reproducibility section: SpacePixels version and 7-char git commit (`BuildInfo`), copied `settings/*_detection_config.json`, and SHA-256 checksums (`<key>_checksums.sha256`, HTML/PDF, both zips) (`7aa62b3`).

The Asteroids & Comets window click-through (post-SP-29) passed on an isolated scratch copy with in-memory settings and preferences: indeterminate progress bar + `"Measuring magnitudes…"` and completed summary line; `"Wait"` / `"Go on without magnitudes"` dialog on **Copy**, **Save .psv…**, **Test with the MPC…**, and **Export evidence pack…**; weak sub-stack note and exclusion for `FM1` (SNR 1.3); and **Export evidence pack…** with a linked recovery report and `mpc_context.json`.

## Commits and deferred items

| Part | Commits |
|---|---|
| Check 1, weak sub-stacks out of ADES | `06640ff` |
| Check 2, `offsets` command & `PlateCorrectionFitter` fix | `df042ca`, `8cf00ff` |
| Check 3, magnitudes, filters, colours, colour rule | `f0dfde1`, `4d59aae` |
| Check 4, timestamps | `94c8390` |
| Check 5, nights found along the orbit | `a2adcfd` |
| Check 6, orbits & ≥ 3σ inspection | `fe26431`, `6af3019` |
| SP-29, shared pack and MPC export for GUI and CLI | `d1a60b5`, `ec04f06`, `4d922b2` |
| Evidence additions (provenance, sub-stacks, O − C, checks, reproducibility & SHA-256) | `2373038`, `635a4af`, `d739f38`, `3b24a3c`, `7aa62b3` |

**Deferred or left out:** manual DECam Asteroid Database (DAD) re-check; injection–recovery tests; statistical-ranging orbit uncertainties; residual maps against detector position; differential chromatic refraction; trailing losses; Gaia XP synthetic photometry; running more of the 62 CCDs before these nine are settled. No real MPC submission and no contact with the observing teams were part of this validation work.
