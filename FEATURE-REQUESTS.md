# Feature requests

New or changed functionality for SpacePixels: what the application does, as opposed to how its code is organised. Design and refactoring work is in [DESIGN-IMPROVEMENTS.md](DESIGN-IMPROVEMENTS.md). Detection and photometry algorithm proposals belong to JTransient's [feature requests](../JTransient/FEATURE-REQUESTS.md), and solver features to JPlateSolve's [feature requests](../JPlateSolve/FEATURE-REQUESTS.md).

A request is a proposal until the maintainer decides on it. A settled choice is marked **Decision (made)** and kept in the maintainer's words, followed by what that choice resolves. Points that are still open stay listed as decision points. Remove requests when implemented or closed; describe implemented behaviour in [MANUAL.md](MANUAL.md) and the developer documentation, and use git history for the proposal and its reviews.

| ID | Request | Status |
|---|---|---|
| [F04](#f04-command-line-for-asteroid-searches-by-ai-agents) | Command line for asteroid searches by AI agents | Stages 1–3 (22 commands, incl. `object --link-reports`, `quality`, `tune`, `profile`, `sky`, `sources`) implemented (2026-12-09); `picture`, `masks`, lock file, extra `objects` flags and `--progress json` deferred until needed |
| [F09](#f09-consolidated-super-report-for-iterative-runs) | Consolidated "super report" for iterative runs | Retained for future work; matching and evidence-selection policy to be proposed |
| [F24](#f24-calibrated-magnitudes-for-variable-stars) | Calibrated magnitudes for variable stars | Reviewed 2026-11-03; estimated-G scope proposed, implementation deferred |
| [F34](#f34-moving-object-light-curves-and-rotation-periods) | Moving-object light curves and rotation periods | Light curves shipped (F33 stage 5 + JTransient MP-1); rotation-period search remains open (F33 retired) |
| [F35](#f35-raw-colour-frames-in-the-viewers) | Raw colour frames in the viewers | Left for later (2026-11-24); the rest of the Bayer-metadata request is implemented |
| [F37](#f37-data-quality-masks-and-a-session-exclusion-mask) | Data-quality masks and a session exclusion mask | DECam masks and **Refresh from masks** implemented; mask downloads and other formats remain |
| [F38](#f38-agent-board-the-agent-shows-results-and-the-user-reviews-them) | Agent board: the agent shows results and the user reviews them | Steps 1–2 and Board drill-down into HTML report & standalone Asteroids & Comets implemented (2026-12-09); later steps deferred |
| [F40](#f40-sessions-with-changing-transparency-and-seeing) | Sessions with changing transparency and seeing | Report & Asteroids & Comets frame evening-out implemented (2026-12-07); main-window blink, cloudy tracks, seeing-adaptive mask and main-window chip remain |
| [F45](#f45-faster-and-more-resilient-solar-system-predictions) | Faster and more resilient solar-system predictions | Stage 1 and within-session Horizons reuse implemented (2026-12-03, 2026-12-05); stages 2–4 remain |
| [F58](#f58-mpc-itf-check-for-recovered-and-added-nights) | MPC ITF check for recovered and added nights | Investigated and all decisions made (2026-12-18); ready to implement |
| [F59](#f59-live-image-view-during-fixed-camera-transients-analysis) | Live image view during fixed-camera transients analysis | Proposed (2026-12-20); the first GUI version shows normal progress only |
| [F60](#f60-fixed-camera-analysis-follow-ups) | Fixed-camera analysis: follow-ups | Open follow-ups recorded when F23 closed (2026-12-20) |
| [F61](#f61-prompt-for-an-agent-a-sessions-context-to-paste-into-a-local-agent) | Prompt for an agent: a session's context to paste into a local agent | Decided (2026-12-20); ready to implement |

Registration quality is owned by JTransient: [registration quality](../JTransient/FEATURE-REQUESTS.md#pt-5-registration-quality-and-shared-jitter-tolerances). ST-7 is closed: the maintainer confirmed that the [existing single faint-streak retention](../JTransient/ALGORITHM.md#135-faint-streak-search), using the shared elongation/size and shape checks, meets the request; no separate threshold is needed. The requested [plain-English scientific photometry overview](../JTransient/ALGORITHM.md#photometry-in-plain-english) is now in the algorithm reference. Application settings, reports and callers must follow any agreed engine changes in the same work.

<a id="f01-slow-mover-and-per-frame-tuning-relation"></a>

**Slow and faint movers.** Digital tracking (JTransient SM-F2 / SpacePixels F25), maximum-stack position/time review and track correspondences are delivered. See the [manual](MANUAL.md#faint-movers-experimental) and [engine algorithm](../JTransient/ALGORITHM.md#faint-mover-search). The star-mask decision and supporting results are in the [research archive](docs/research/README.md#faint-mover-star-mask). F01's separate tuning experiment is retired. Stack and single-frame noise thresholds remain distinct, and Auto-Tune does not tune maximum-stack thresholds.

The engine's [XC-3 background proposal](../JTransient/FEATURE-REQUESTS.md#xc-3-local-background-and-noise-for-frame-extraction) remains open and parked at the maintainer's request. Its current decision and proposed local-sky-only next step are kept there; the verified restart bundle is recorded in the ignored machine environment notes. No extraction change is selected.

<!-- Stable targets for retired/implemented request IDs in historical documents. -->
<a id="f15-report-themes-and-custom-css"></a>
<a id="f29-preview-frame-and-blink-redesign"></a>
<a id="f32-excluded-areas-for-runs-on-converted-copies"></a>
<a id="f33-mpc-observation-export-and-find_orb"></a>
<a id="f39-faint-mover-modes-off-point-trail-or-both-in-one-run"></a>
<a id="f41-one-way-to-the-engine-for-the-gui-api-and-cli"></a>
<a id="f42-the-same-capabilities-and-policies-in-the-api-and-the-cli"></a>
<a id="f43-detection-alignment-follow-up"></a>
<a id="f44-own-registration-when-siril-fails-in-crowded-fields"></a>
<a id="f46-prepared-import-layout-intermediate-cleanup-and-data-quality-mask-handling"></a>
<a id="f48-excluding-frames-and-finding-frames-with-many-false-detections"></a>
<a id="f54-consistent-asteroid-follow-up-and-export"></a>
<a id="f49-closing-the-cli-orbit-refinement-and-mpc-export-loop"></a>
<a id="f50-cli-efficiency-external-request-reduction-and-correctness-fixes"></a>
<a id="f51-support-gaia-dr4-alongside-dr3"></a>
<a id="f52-follow-up-planner-recovery-search-in-the-window-and-a-follow-up-list"></a>
<a id="f53-close-the-follow-up-planning-and-recovery-review"></a>
<a id="f55-restore-identification-check-evidence-in-asteroids--comets"></a>
<a id="f56-follow-up-planner-usability-and-searching-processed-sessions"></a>
<a id="f57-scientific-validation-of-the-decam-evidence-packs"></a>
<a id="f23-fixed-camera-and-all-sky-sequence-analysis"></a>

## F04. Command line for asteroid searches by AI agents

**Request (2026-11-30).** Give AI agents, and people writing scripts, the functions they need to search many datasets for new asteroids without writing their own tools: from preparing the frames to linking objects across nights and producing MPC observations. This replaces the earlier proposal of an MCP server over HTTP, because the focus has changed.

**Decision (made, 2026-11-30):** "Lets go with cli and a well documented interface." "We will finalise it before implementation."

**Decision (made, 2026-11-30):** "I would actually like you to proceed with the cli implementation, to implement what you need to do all this work using the cli tool." "I would also start by pointing to a directory like the [sessions folder] (this is the first command I think), which kind of sets the root processing folder for this asteroid batch detection work. and then make some assumptions, that each folder has the images (and maybe a folder with the masks) and then this is the input to SpacePixels. (we would obviously not supoport calibration, we expect calibratewd frames - but we would align them if they are not aligned)"

**Implemented (2026-11-30 to 2026-12-09).** The `spacepixels-cli` launcher ships 22 commands (`init`, `inventory`, `prepare`, `solve`, `detect`, `objects`, `identify`, `itf`, `link`, `orbit`, `coverage`, `recover`, `stamps`, `object` with `--link-reports`, `export`, `exclude`, `board`, plus Stage 3 `quality`, `tune`, `profile`, `sky`, `sources`), `help` and `@file` argument expansion; see [CLI.md](CLI.md) for current options and JSON schemas. Each command calls the shared services underneath the GUI.

**Decision (made, 2026-12-09):** Finalised the CLI's broader scope and CLI↔GUI boundary:
- **Implemented:** `object --link-reports` (syncs confirmed CLI detection links into GUI `linked_nights.json`), Stage 3 general-use & agent-vetting commands (`quality`, `tune`, `profile`, `sky`, `sources` with region filtering), and `BoardWindow` drill-down into the HTML report and standalone Asteroids & Comets ([F38](#f38-agent-board-the-agent-shows-results-and-the-user-reviews-them)).
- **Deferred until a concrete need arises:** `picture` (non-asteroid visual panels), `masks` (detector-template copy / hotspot suggestions only; survey archive downloads remain external), per-session OS file lock (`FileChannel.tryLock()`), extra `objects` artefact flags, and `--progress json`.
- **Closed / not pursued:** `batch` plan-file runner (commands are already resumable across a workspace), `schema <command>`, standalone `photometry`, CSV/`Find_Orb`/GIF minor extensions, and an MCP server.
- **Settled policy:** stdout JSON names the observing site by IAU code/label only, never raw latitude/longitude; workspace, linking, orbit, recovery and board operations stay CLI-internal rather than joining the published [Java API](API.md).

### Deferred commands and extensions (build only when needed)

| Item | Remaining scope |
|---|---|
| `picture` | A PNG of a frame, stack or region with optional markings (findings, known objects, excluded areas, predicted path) for non-asteroid visual review. |
| `masks` | Suggests excluded areas (hotspots where false detections pile up) and copies a session's drawn areas to other sessions from the same detector, written for review rather than applied silently. External survey mask downloads stay outside SpacePixels. |
| Per-session lock | Advisory OS file lock (`FileChannel.tryLock()`, auto-released by the OS on crash) if concurrent CLI processes run against the same session. |
| Extra `objects` flags | Additional artefact flags (saturated-star column, excluded-area proximity, registration-flagged zone) if real searches show recurring false candidates. |
| `--progress json` | Structured progress stream if an external UI/orchestrator wraps `spacepixels-cli`. |

## F09. Consolidated super report for iterative runs

Basic iterative detection is implemented: independent runs over growing subsets of a directory, with an index of the per-pass reports (`index.html`, `run-data.json`, `<n>_inputs.json`). This request adds one combined report.

**Decision (made):** "Agreed. please also use a similar page layout for the super report (colors, background, ...) as the individual reports."

**Maintainer priority (2026-11-02).** Keep this request: the combined report will be useful at a later stage. The matching and evidence-selection policy still needs agreement before implementation.

**Proposal.** Read the completed pass reports and their saved run metadata, recognise findings that are the same physical object or event, and present each once with the best information from the passes that saw it. The individual reports, and their own identities, stay available.

- **Associate findings across passes** using input identities, timestamps, sky and pixel positions, motion and category-specific evidence. Report-local IDs (T, ST, A, V) are not enough. Handle split and merged tracks, missing WCS, ambiguous matches and incompatible datasets explicitly, and show disagreements instead of forcing a merge.
- **Combine evidence with provenance.** A finding may have its strongest detection in one pass, its longest track in another and its best astrometry, photometry or pictures in a third. Say how each measurement is chosen or combined, and link it to its pass and report anchor. Passes that reuse the same frames are correlated evidence, not independent confirmation.
- **Present a useful combined view:** distinct findings, the passes that contributed and their frame counts, coverage and limitations, the best pictures, and links to every source report. Combined counts are shown separately from per-pass counts.
- **Saved evidence (rechecked 2026-12-08).** `run-data.json` and the per-pass input manifests record settings, outcomes, file names, dimensions, exposure and timestamps. `report-data.json` already persists per-frame finding positions (`frameNumber`, `x`, `y`, `fwhm`, `snr`), input/rejected/excluded frames, sky/registration/transparency checks, rescue associations, known solar-system matches, and Gaia/plate-correction provenance. Variable-star per-frame light curves (only `variableMarkers` are stored) and full WCS header cards are not in `report-data.json`; decide whether consolidating variable stars needs them.
- **Work from saved data,** with bounded memory, including after a cancelled or failed pass.

**Next step.** Propose the matching and evidence-selection policy for agreement before implementing.

**Acceptance.** One finding seen in several passes, distinct nearby objects, split tracks, conflicting measurements, changed or missing inputs, different fields with matching file names, missing WCS and older summary-only reports. Chosen measurements stay traceable, ambiguous associations stay visible, unique counts are justified, and the individual reports are unchanged.

## F24. Calibrated magnitudes for variable stars

**Request (2026-11-02).** Use the magnitudes in a fetched sky catalogue to estimate calibrated magnitudes for variable stars alongside their instrumental magnitudes and relative light curves. Label the calibration's passband, uncertainty and limitations explicitly.

**Decision (made, 2026-11-03):** "Lets update the issue now and implement it a bit later". Record the review and revise the accuracy claims now; implementation is deferred. The first-version scope and unresolved policies below remain proposals.

**Review (2026-11-03; rechecked post-Gaia DR4, 2026-12-08).** The approach is feasible, and fitting on photometry's own ensemble means is the right starting point. The current code and saved data support an initial calibration experiment, but do not yet establish its accuracy. Before implementation, settle calibration-star selection, uncertainty estimation and acceptance limits. In particular, the diagnostic Gaia matcher is not yet a precision-calibration selector, and the scatter of stars used in the fit is not the complete uncertainty of a new target.

**What exists today.** Photometry reports each star's mean instrumental magnitude (main aperture, camera scale) and a differential light curve against that mean (`delta_mag`). A candidate card shows the matched star's catalogue values, Gaia (DR3 or DR4) `G` and `BP−RP` and the VSX magnitudes or amplitude, beside the measurements without converting them. Night & Equipment already matches the extracted stars with Gaia and fits a zero point per frame (Gaia `G` with one colour term in `BP−RP` for the session, plus a linearity slope), but only for the sky brightness and the linearity reading; the photometry does not use it.

The saved Gaia star model (`SkyCatalogue.Star`) still contains source identity, position, proper motion, `G` and `BP−RP`, with no photometric uncertainties or quality/variability flags. Night & Equipment's matcher uses a nearest match within 2.5 px and a neighbour veto within 8 px for stars less than 2.5 magnitudes fainter, without enforcing one-to-one assignments. Those fixed distances and the roughly 10%-flux neighbour criterion do not establish calibration accuracy at the few-hundredths level; catalogue magnitude limits can also hide contaminating neighbours.

**Proposed first version.** Estimated Gaia G only, beside the existing instrumental values; differential light curves remain the default, with an optional calibrated view. Defer V/R transformations until the G calibration and its uncertainties have been validated. Withhold calibrated estimates for missing target colours or targets outside the validated colour or magnitude range. Preserve the existing differential measurements when calibration is unavailable.

**Proposed method.**

1. **Calibration stars.** Start with CONSTANT photometry stars with finite ensemble means, Gaia G and BP−RP, adequate usable measurements, and unsaturated, linear coverage supporting the main-aperture mean. Apply check B's linear range and relevant measurement flags, exclude known variables where available, and robustly reject outliers. CONSTANT means no detected variation during this session, not certified stability since Gaia's observations. Specify the usable-coverage rule instead of relying on "not mostly saturated".
2. **Associations and blends.** Reuse the demonstrated catalogue projection and matching mechanics, including proper motion at the observation epoch and the corrected plate solution, while adding unique assignments and ambiguity rejection. Assess contamination against the measured star width and actual apertures. Record match separations and reference source identities. Define how catalogue depth, missing quality fields and older caches limit calibration; do not silently treat unavailable quality information as a successful quality check.
3. **Fit and scale.** Robustly fit `G = meanMag + ZP + c × (BP−RP)` with the instrumental-magnitude coefficient fixed at 1. Use photometry's ensemble means, not Night & Equipment's fitted zero points: its measurements have a different flux scale. The means share the ensemble's transparency and spatial-plane reference conventions; describing them only as the mean at median transparency is incomplete. A session solution is appropriate only for a compatible passband and supported by residual checks. Diagnose the magnitude slope jointly with colour, and check magnitude/colour coverage and fit degeneracy. A non-unit slope can expose non-linearity or stretched input; it must not be used to rescale astrophysical variability amplitudes.
4. **Target values and apertures.** Estimate the mean as `meanMag + ZP + c × colour`, and anchor the differential curve by adding `delta_mag`. JTransient can select another aperture's differential curve while keeping the main aperture's mean magnitude. Respect and test that contract, including the main-reference validity, selected-aperture flags and error provenance. This gives a curve anchored to an estimated G mean; interpreting every point as G also assumes the target's colour correction remains applicable as it varies. Do not substitute a median colour with an invented uncertainty. A future fallback would need an explicit, validated colour prior and an assumption label.
5. **Quality and uncertainty.** Report accepted/rejected reference counts, colour and magnitude ranges, coefficients, the diagnostic slope, fit residual scatter and prediction errors on stars excluded from the fit. Check residual trends with brightness, colour, field position and observing conditions. Define an uncertainty estimate that accounts for target measurement error, coefficient/zero-point uncertainty, colour uncertainty and remaining transformation scatter without double-counting terms. Keep calibration uncertainty, including its common contribution to all curve points, separate from relative point precision; existing `mag_error` values are sky-noise lower bounds, not complete calibrated errors. Withhold values when coverage, fit conditioning, slope or validation errors fail the agreed limits, and state the reason.

**Where it would appear.** Estimated G beside the instrumental magnitude on candidate cards and tables, an optional calibrated light-curve axis, additive CSV columns for means, points and calibration quality, and a calibration note in the diagnostics. Retain the original values, column meanings, flags and magnitude-axis direction. With compatible VSX passbands, the catalogue comparison can show estimated observed extrema beside catalogue values, with the band, epoch and observed phase coverage stated. Historical extrema are context, not values that every session is expected to reach.

**Persistence.** Calculate from the admitted run's catalogue, astrometry and metadata snapshot. Save the calibration model/version, coefficients and uncertainties, reference-star identities, fit/validation ranges and residual summaries, acceptance/rejection reasons, filter information and catalogue provenance with the result. A saved report must remain interpretable offline without refetching the catalogue or using another session's live state. Define compatibility and unavailable-calibration behavior for older saved catalogues and reports.

**Limits to state in the report.**

- **Passband and accuracy.** Gaia G is broad; luminance, RGB, standard-filter and unfiltered observations have different responses. A fitted colour term may reduce the difference, but does not guarantee a standard-G measurement or a universal accuracy. Report the accuracy supported by validation for the relevant colour, magnitude and passband range. Published Gaia transformations have restricted colour intervals and population-dependent limitations; a few-hundredths accuracy claim is not established for these datasets.
- **Colour changes.** Gaia supplies a mean colour. Variable-star colour changes and colour-dependent extinction can affect the shape and amplitude of an anchored curve; a constant offset cannot correct them. The measured differential variation remains that of the observing passband.
- **Requirements and readiness.** A suitable plate solution, catalogue coverage and enough isolated, stable reference stars with adequate colour/magnitude coverage are required. Keep incompatible filters separate, and define handling of missing filter metadata. Internal photometric readiness does not certify catalogue-calibrated accuracy; calibration availability and diagnostics must remain separate from JTransient's readiness verdict.
- **Not automatically submission-ready.** These exports are estimates with the stated passband and uncertainty. AAVSO accepts appropriately labelled unfiltered as well as filtered observations; submission suitability requires the applicable calibration, comparison-star, metadata and quality checks. F24 alone does not establish that suitability.

**Ownership.** SpacePixels owns the catalogue and the plate solution, so the calibration belongs to the application. JTransient's instrumental means, differential curves, errors, flags, scores, candidates and readiness verdict remain unchanged. No engine algorithm change is proposed, but implementation and checks must follow the current ensemble-reference and aperture-selection contracts, including VS-12 changes.

**Decision points before implementation.**

1. Confirm the proposed estimated-G-only scope, additive presentation, default differential view and withholding of missing-colour/out-of-range estimates. V/R transformations and any colour-prior fallback remain later proposals.
2. Choose acceptance limits from a scratch calibration experiment: independent reference count, usable measurement coverage, colour/magnitude span, target validity range, matching/blend limits, slope departure, residual trends and held-out prediction error. Do not copy Night & Equipment's diagnostic tolerances as precision-photometry guarantees.
3. Decide which Gaia photometric uncertainties, quality/contamination and variability fields to fetch and persist, the treatment of absent fields in older caches, and the catalogue depth needed for blend checks.
4. Specify the uncertainty calculation and saved/exported fields, including the distinction between relative point precision and calibration uncertainty.
5. Define compatible filter/instrument cohorts and the policy for mixed or unknown `FILTER` metadata. One global solution must not pool incompatible passbands or observing configurations.

**Verification before and during implementation.**

- First run a scratch calibration experiment on the exports and saved catalogues of two existing test sessions, a wide field and a galaxy field, without rerunning detection or generating new reports, to establish feasible selection and acceptance limits. The read-only review confirmed both sequences use `L`, and their saved catalogues stop at G = 15 and lack photometric quality/error fields. This inventory establishes data availability, not achievable calibration accuracy.
- Hold out reference stars independently of fit/clipping, inspect prediction errors and residual trends by magnitude, colour and field position, and use independent standard photometry where available to test accuracy beyond internal agreement with Gaia. Compare Night & Equipment's colour/linearity diagnostics as a consistency check, without copying its zero points or assuming the two measurement scales coincide.
- Use synthetic known zero points, colour terms, noise and non-linear inputs to check coefficient recovery, uncertainty behavior and rejection. Cover false/duplicate matches, blends, catalogue truncation, known variables, saturation, inadequate valid coverage, missing/extreme colours, narrow or degenerate reference ranges and too few references.
- Check separate filtered sequences (for example blue, green and red sequences of one field) as well as mixed/unknown filters, absent catalogue/WCS and missing quality fields. Withheld calibration must have an explicit reason while preserving the existing photometry.
- Verify the selected-aperture/main-mean convention and unchanged differential amplitudes, errors and flags. For VSX-matched variables, respect passband and epoch/phase coverage; Gaia means and historical VSX ranges are not exact predictions for the observing night.
- Check offline reopening, older caches/reports, additive CSV/schema behavior, saved provenance and uncertainty labels. Detection outputs, scores, candidates and engine readiness must be unchanged.

**Scientific references used in the review.** [Gaia DR3 photometric relationships](https://gea.esac.esa.int/archive/documentation/GDR3/Data_processing/chap_cu5pho/cu5pho_sec_photSystem/cu5pho_ssec_photRelations.html) describe the validity ranges and limitations of passband transformations. [AAVSO's guide to using its data](https://archive.aavso.org/index.php/quickstart-guide-using-aavso-data) distinguishes filtered and unfiltered observations and calibration limitations.

## F34. Moving-object light curves and rotation periods

**Implemented (2026-11-14/15; F33 retired).** All stages of F33 (MPC observation export, built-in and Find_Orb orbit fitting, faint-mover sub-stacks, multi-night linking, and MP-1 moving-object light curves in both the Asteroids & Comets window and the HTML report with 1/2/4-frame bins and CSV) are complete and documented in [MANUAL.md](MANUAL.md#reporting-to-the-minor-planet-center) and JTransient's [ALGORITHM.md](../JTransient/ALGORITHM.md#166-forced-aperture-photometry). F33's two excluded items (`digest2`, "Leave digest2 out", 2026-11-14; report-level **Weak**, "We do not do this on the report", 2026-11-15) were closed by maintainer decision.

**Remaining scope: rotation-period search (and optional flux plot).** Multi-night linking is now in place, so the deferred rotation-period investigation remains open:

- **Rotation-period search.** Offer an optional period search over measured moving-object light curves: an error-weighted floating-mean search and low-order Fourier models, followed by phase-folded curves for the strongest competing periods. Asteroids often have double-peaked rotational light curves, so compare half/double-period alternatives and daily/cadence aliases instead of automatically labelling the strongest sinusoidal period as rotation. Display the periodogram, candidate periods, amplitude, phase coverage, observed span and exposure/bin widths; distinguish a tentative synodic rotation period from a uniquely measured value. [MOA-II asteroid study](https://ntrs.nasa.gov/api/citations/20230003067/downloads/stac674.pdf) · [Astropy's periodogram guidance](https://docs.astropy.org/en/stable/timeseries/lombscargle.html)
- **Multi-night alignment and geometry.** A short trend may remain useful even when no period is supported; do not force a result from a fraction of a cycle or detrend away a slow rotation. For combined nights, place the nights' magnitudes on one scale, preserve passbands and calibration offsets, establish target identity, and correct for changing heliocentric/geocentric distance, phase geometry and light travel time when ephemerides support them. Keep observed UTC times intact for MPC ADES exports; any light-time-corrected epoch is a separate analysis coordinate. [PTF rotation and phase-function study](https://arxiv.org/abs/1504.04041)
- **Optional relative-flux plot view.** Light-curve charts currently plot relative magnitude only (though CSV already exports `flux_per_s` including faint/negative measurements); an optional flux view would let faint sources with non-positive frames be plotted directly.
- **Acceptance.** Test single/double peaks, irregular cadence, daily aliases, partial cycles, long exposures/bins and multi-night offsets; establish period-quality limits from those checks rather than a universal frame count; preserve detection results and document added time/memory cost.

## F35. Raw colour frames in the viewers

**Remaining from the Bayer-metadata request (2026-11-24).** The rest of the request is implemented; see the [manual](MANUAL.md#preparing-an-observing-session). That covers the `BAYERPAT` and `ROWORDER` keywords, the Seestar presets, the import question, the API and command-line refusal, Export stretched copies, and the prepared frames' provenance. The maintainer left one part for later: showing raw colour frames in colour in the viewers (Preview Frame, Blink, Show in Preview). Today a raw frame imported as monochrome shows as a grey mosaic there.

**Open points.**
- Whether **Align with Siril** should be offered in the raw colour question itself.
- Whether the command line needs a way to accept a monochrome sequence that wrongly carries `BAYERPAT`. None is planned; SpacePixels' own monochrome copies of colour images no longer carry the card.
- The S30, S50 and S50 Pro row order has not been checked on raw frames (only S30 Pro is verified). Check them with the green-pair test in [preparation integrations](docs/features/preparation-integrations.md) when frames are available.

## F37. Data-quality masks and a session exclusion mask

**Decision (made, 2026-11-30):** "I agree with the F37 comments. excellent. Lets go ahead." The first version is implemented: DECam Community Pipeline masks become derived excluded areas at import (chip-edge band plus 8 px, saturated stars and bleed trails widened by the FWHM, joined over all frames, interior bad pixels and changing values not used), placed by the registration Siril preparation records or by the sky solutions, with **Refresh from masks** in Excluded Areas. See the [manual](MANUAL.md#excluded-areas).

**Remaining.**
- Downloading the masks: at first the user downloads them; a download could come with the [F04](#f04-command-line-for-asteroid-searches-by-ai-agents) `masks` command.
- Other mask formats (other survey pipelines, plain FITS masks with documented bit/value conventions).

## F38. Agent board: the agent shows results and the user reviews them

**Request (2026-11-30).** "I want to have SpacePixels integrated with you (or any Agent in a way) ... what would be interesting is perhaps a way for you to share information back to the user through SpacePixels." "I was even thinking of a new screen where you can show images you generate, or even blink parts of images of a session or different sessions."

**Decision (made, 2026-11-30):** no MCP server for now: "Do we really need an Mcp server? With the cli and it's description you seem to be able to operate just fine." The command line ([F04](#f04-command-line-for-asteroid-searches-by-ai-agents), [CLI.md](CLI.md)) stays the interface for agents.

**Implemented (Steps 1 & 2, 2026-12-01 and 2026-12-07; Board drill-down, 2026-12-09).** File-based `boards/<name>.board.json` + separate `<name>.review.json` verdicts, the **Agent ▾ → Open board…** window (`BoardWindow`) with overview-first session-grouped cut-outs, manual stepping (no auto-play), integer zoom/pan, stretch sliders, structured panel summaries, prediction-uncertainty gating (`3′` searchable limit via `PredictionReach`), direct **Open report** / standalone **Asteroids & Comets…** launchers (leaving the main window untouched), and `spacepixels-cli board`. See [MANUAL.md](MANUAL.md#7-other-tools) and [CLI.md](CLI.md#agent-boards).

**Decision (made, 2026-12-09):** Direct drill-down from `BoardWindow` into the HTML report and standalone `Asteroids & Comets` covers the board-to-GUI handoff cleanly without adding local IPC (`spacepixels-cli show`) now.

### Later steps (deferred, not decided)

- **Show from the agent.** A command (`spacepixels-cli show ...`) that brings the running SpacePixels to a board panel, a session or an object, through a small local connection.
- **Blinks defined by an orbit.** A panel naming objects (`session/report#id`), from which SpacePixels predicts the positions itself, instead of the agent listing explicit `cutouts`.
- **Agent notes on objects.** The agent's verdicts and reasons shown in Asteroids & Comets and as markers in Preview and Blink, with a review queue ordered by the agent's confidence; saved beside the report with their source, as later identifications are.
- **An assistant inside SpacePixels.** A panel to ask an agent about the open session, using the command line. Only after the steps above show what is useful.

### Principles

- SpacePixels' own results stay the source of truth: the agent adds suggestions with their source and date, and changes nothing without the user.
- Everything is plain files in the workspace: it works offline, can be reviewed, and nothing is hidden.
- Privacy as elsewhere: no site coordinates or personal details leave the computer through the agent.

## F40. Sessions with changing transparency and seeing

**Request (2026-12-02).** On two cloudy test nights: "There is a big issue with the transparency change not only in slow movers, but also in moving object tracks, as due to the detection settings, it detects the moving object only in the brightest frames. Overall this is not a good dataset, but it is a good opportunity to see what we can improve on SpacePixels." "This affects also the animations on the report, some of the frames are completely black due to the transparency change." For the seeing: "Maybe the solution is to create the star mask from the frames with the largest FWHM?"

**Implemented.** The faint-mover search allows for clouds when transparency varies enough ([JTransient ALGORITHM.md](../JTransient/ALGORITHM.md#21-experimental-faint-mover-search)), quality control reports >1 mag losses in the report's [Transparency Check](MANUAL.md#transparency-check), and `recover` uses the same preparation. On 2026-12-07, **Even Out Animation Frames** (`EvenFrames`, sky-referenced brightening up to ×4 / 1.5 mag, on by default) was added to all report animations and the faint-mover review viewer, plus an **Even out frames** checkbox (off by default) in the Asteroids & Comets window.

**Measured on the two cloudy nights.** Frames ranged from 7% to 100% of the clearest frames' starlight (24/82 and 44/118 frames flagged). On the second night star width varied from 7–11 px to 5.5 px; after cloud correction, 99 of 151 faint-mover candidates lay within 20 px of a bright star (vs 4% of random places) where wider-seeing star wings leaked past the median-stack star mask.

**Remaining proposals (not decided):**

1. **Tracks through cloud.** Single-frame detection uses one threshold for every frame, leaving gaps or splits in cloudy frames. Options: scale each frame's detection threshold or linker expectations by transparency; or measure a detected track along its path in cloudy frames via forced photometry and add those positions with a cloudy flag.
2. **Main-window report-findings blink.** Extend the `EvenFrames` option (implemented for report animations and Asteroids & Comets) to the main window's `BlinkFrame`.
3. **Star mask for changing seeing.** When seeing varies widely across a session, build the faint-mover star mask from the widest-FWHM frames or grow it by the difference between widest and median FWHM. Test on the second cloudy night and reference sessions; apply only when seeing varies. (Related engine star-residual proposals: JTransient [SM-F8](../JTransient/FEATURE-REQUESTS.md#sm-f8-frame-check-for-runs-of-leaky-frames) and [SM-F13](../JTransient/FEATURE-REQUESTS.md#sm-f13-fit-a-reference-to-each-exposure-for-faint-movers).)
4. **Warning before the run.** Show the Transparency Check chip in the main window after quality control, beside the Registration chip, so a cloudy session is noticed before detection.

## F45. Faster and more resilient solar-system predictions

**Request (2026-12-03).** Improve the speed, reliability and offline capability of known asteroid and comet lookups and ephemerides. Unlike ESA Gaia Archive, NASA JPL SSD services have no user tier or priority queue; gains must come from fair-use compliance, fallback resilience, caching and reuse.

**JPL's Fair Use Policy** (checked 2026-12-03 on [ssd-api.jpl.nasa.gov](https://ssd-api.jpl.nasa.gov/)): submit *only* one API request at a time, send an application-specific User-Agent with name/version/contact, cache and reuse unchanged/predictable data, and back off on errors/503s rather than repeatedly retrying. (Rejected: concurrent JPL requests, `TLIST`/`horizons_file.api`, Orekit/JPARSEC, and sending user `EMAIL_ADDR`.)

**Implemented (Stage 1, 2026-12-03, plus within-session reuse, 2026-12-05).**
- `HttpIdentity` sends the shared Fair-Use User-Agent (`SpacePixels/<version> (+https://github.com/ppissias/SpacePixels)`) across every HTTP client.
- `JplRequestGate` serialises all in-process JPL calls (`SolarSystemClient` and the HTML report lookup proxy; separate OS processes remain uncovered).
- `SolarSystemClient.askHorizons` retries HTTP 429/5xx after 5 s and 20 s (or `Retry-After` up to 2 min) and stops after five consecutive service failures; the report proxy retries once after 5 s (or `Retry-After` up to 30 s).
- `FetchStep.elapsedMillis` records per-step timings in `solar_system.json`, the sky catalogue, and CLI JSON (`solarSystemSeconds`, `fetchSeconds`).
- `identify` queries JPL and SkyBoT once per session across all reports, and Identify all reuses saved Horizons positions for the same site and time span.

**Remaining bottlenecks (rechecked 2026-12-08):**

1. **A failed JPL field search ends the whole fetch.** When `sb_ident.api` fails (HTTP 500/400 or timeout), [SolarSystemClient](src/main/java/eu/startales/spacepixels/solarsystem/SolarSystemClient.java#L340-L353) records the failure and returns without asking SkyBoT or Horizons, leaving the session with no predictions.
2. **Full-field + 5° NEO `sb_ident` sweeps dominate runtime.** In multi-session runs, the main field search and the 5° near-Earth-object sweep without a magnitude limit ([KnownObjectIdentification](src/main/java/eu/startales/spacepixels/mpc/KnownObjectIdentification.java#L102-L120)) dominate wall time; repeating the multi-session `identify` benchmark with the new per-step timings is still pending.
3. **Neighbouring sessions repeat searches.** Adjacent CCDs of the same night/exposure each send separate `sb_ident` sweeps and Horizons queries.

### Remaining stages (proposed)

1. **Stage 2: SkyBoT as the fallback, with partial predictions marked.**
   - When JPL's field search fails, still ask SkyBoT and refine its objects with Horizons (losing only the 5° NEO sweep). The reverse also holds when SkyBoT fails.
   - Mark such predictions as **partial** in `fetchSteps`, `problems`, `source` and `solar_system.json`, naming what is missing. `identify`, `objects`, the report and the agent board must respect it so no object in a partial session is classed as new; the next `solve` or `identify` retries the failed service.
   - Optionally run SkyBoT concurrently with `sb_ident` (different hosts, one request in flight per host).
   - Check live whether SkyBoT accepts geographic coordinates for `-observer` (until then, sites without an IAU code keep the geocentre fallback) and evaluate SkyBoT's 1σ `Err (arcsec)` field without mixing 1σ and Horizons' 3σ.
2. **Stage 3: share and reuse results across sessions.**
   - **Group sessions of the same night:** in a workspace run (`solve`, `identify`), combine overlapping-time adjacent fields (e.g. CCDs of one mosaic exposure) into one `sb_ident` search over their combined footprint, distributing crossing objects to each session.
   - **Cross-session Horizons cache:** store in the user cache directory keyed by designation, observer, time window and Horizons solution date, with expiry.
   - **Tighter search areas for Identify all:** when checking only a few findings in a wide field, search boxes around them (with generous margin for poorly known orbits) instead of the whole frame without a magnitude limit; document the effect on `solar_system.json`.
   - **Optional deferred Horizons mode:** refine only fast/bright objects and objects near findings first, leaving the rest for full field overlays.
3. **Stage 4 (deferred): local orbital-elements engine.**
   - Download and cache bulk orbital elements (`MPCORB.DAT.gz` + comet elements, or JPL `ELEMENTS.*`) using the `MpcItfCatalog` conditional-refresh pattern, with an optional compact binary index.
   - Screen with two-body propagation over a generous sky box, then refine near-field candidates with `OrbitDetermination`'s N-body integration and `RecoveryEphemeris` (parallax, light-time, H–G magnitudes), with no new dependencies.
   - Integrate with planetary perturbations back across archive epochs (using MPC uncertainty parameter `U` for coarse tolerance); mark local-only predictions as having no formal 3σ uncertainty (Clock check disabled; JPL and SkyBoT stay authoritative for O−C checks).

**Verification.** Local mock HTTP tests for SkyBoT fallback + partial marking (verifying a partial session never yields a new object), grouped field searches, Horizons cache hits/expiry, and tighter Identify all boxes; live checks of SkyBoT `-observer` and `Err`; multi-session `identify` timing benchmark before/after; for Stage 4, full-catalogue scan time/peak memory and accuracy vs Horizons on current and multi-year archive sessions.

**Open questions:**
- Whether SkyBoT fallback is automatic (recorded in `problems` and `fetchSteps`) or opt-in policy, and whether a "SkyBoT first" fast mode is wanted.
- Time and sky-separation thresholds for grouping sessions into one field search.
- For Stage 4: MPC vs JPL elements, and the epoch gap beyond which local predictions defer to SkyBoT and JPL.

## F58. MPC ITF check for recovered and added nights

**Request (2026-12-18).** A final pre-submission check of a multi-night object showed that only the nights found by detection had been compared with the MPC's Isolated Tracklet File (ITF). The nights added by recovery, by a board click or by `object --measure` never were. On agreeing to the approach: "We should check also the asteroids and comets window and how the recovery is managed, there. considering our design principles I assume we would not have a different approach there, but lets check. We should also give the possibility to run this ITF check also for the recovered object. It is a fast check in any case."

**Decision (made, 2026-12-18):** "a missing ITF check should be a warning to the user and mentioned in the evidence pack. I propose the motion recorded with the visit. I propose to run as one action, because it is a fast check."
- A missing ITF check on an added night is a **warning**, not an export block, and the evidence pack names the night as not checked. A same-night match still blocks, as an agreeing known object does.
- The query uses the **motion recorded with the visit**. See the second decision point below for visits whose recorded motion is zero.
- The known-object check and the ITF check run as **one action**.

**The gap.** An object's nights come from two places:
- **Detected nights:** objects in a session's `detections_<time>` report. `itf` (and **Check MPC ITF** in Asteroids & Comets) checks them and records the result in the report's `identification_checks.json`.
- **Added nights:** these are visits in `objects/<name>.object.json`, used only by the command line (`recover --save`, `object --board`, `object --measure`). They are also `recovery_<time>` reports, kept in the Follow-up planner's **Search a session** tab in the GUI and linked to the object's other nights. Both get a known-object check: `identify --object` and `identify --report recovery_<time>` from the command line, and **Check known objects** in the GUI, which runs by itself after **Keep**. Neither gets an ITF check, in the CLI or in the GUI.

**Consequences.** An object could be reported as new while another observer's unlinked tracklet of the same night is already in the ITF. The MPC would probably link the two, but the report, credit and designation can become muddled. The risk is highest when an object is recovered in *another* program's or observer's frames, the usual archival case.

**Investigation (2026-12-18).**
1. **`itf --report recovery_<time>` is not supported.** `WorkspaceSession.reports()` lists only `detections_*` folders, so `itf` rejects a recovery report ("No report …").
2. **What a recovery report holds.** `report-data.json` → `recovery.place` has the time, sky position and motion (`RecoveryReport.place`: first and last frames on the path, at least 3 frames). The known-object result sits beside it (`knownObjectsChecked`, `knownCheckedUtc`, `knownProblems`, `knownNearby`). An ITF result fits there in the same way.
3. **What an object-file visit holds.** `LinkedObjects.Visit` has `timeMillis`, sky position, `raRateArcsecPerHour`/`decRateArcsecPerHour`, site and the known-object fields. `recover --save` and board visits with a path take the motion from the path's first and last frames (`populateSkyFromPath`). Otherwise it comes from the first and last places (`populateSkyFromPlaces`).
4. **Zero recorded motion (a problem, and it already affects the known-object check).** A visit with a **single place** gets a motion of **0″/h**. This covers every `object --measure` visit (one frame per session) and a board visit with one click and no path. With zero motion:
   - **ITF:** a real tracklet moving ~28″/h fails the same-night speed test (tolerance max(5″/h, 25 % of the speed), `MpcItfCatalog.matchFinding`), so the check would wrongly come back clean.
   - **Known objects, already today:** a known asteroid at exactly the same place is classed as "motion differs", not "agrees" (`NearbyKnown.near`). So `identify --object` cannot block the export of a measured visit that is really a known object. It is only listed as "Nearby".
5. **Export warnings differ between the CLI and the GUI (existing).** CLI `export` warns when a detected object going to the MPC as new has no identify or ITF check (`StampSteps` → `IdentificationChecks.problems`). The window's export (`refreshExport` / `exportNights`) does not call this, so the GUI never shows that warning. The export rule for added nights is already shared: `RecoveryReport.exportBlock` is used by object visits and recovery reports, and by the CLI and GUI exports through `LinkedExport`.
6. **The evidence pack has one shared path.** The CLI (`EvidenceSteps`) and the GUI (`ReportEvidence`) both pass added nights to `EvidenceAssembly.knownObjectChecks` as `FoundCheck`, which carries no ITF fields. The "not checked on …" wording is therefore one change, in one place.
7. **The ITF file.** The ~130 MB `itf.txt.gz` is cached under the user's home folder. The GUI asks before downloading or updating it, and `itf` downloads it when it is missing or with `--refresh`. Searching the cached file for one object's four added nights took well under a minute.

**Proposed design (from the investigation).**
1. **Shared core (`mpc`).** An ITF check of one recovered place: time, position and motion → `MpcItfCatalog.search` with the `itf` rules → a result with date, ITF snapshot and same-night matches (nearby nights kept for display). It is recorded in `recovery.itf…` fields of a recovery report and in new `itf…` fields of an object-file visit. Older files without the fields read as "not checked".
2. **Export rule.** `RecoveryReport.exportBlock` gains: a same-night ITF match **blocks**. A missing or incomplete ITF check gives a **warning** in both exports, from one shared function used by CLI `export` and the window's export. That shared function also brings the existing detected-night warning (point 5) to the GUI.
3. **One action.**
   - **GUI:** **Check known objects** (after **Keep** and on the button) also runs the ITF check. If the ITF file is missing or old, it asks as **Check MPC ITF** does. Declining leaves the night "ITF not checked", which is a warning, not a block. The button could be renamed **Check known objects and ITF**.
   - **Command line:** `identify --object <name>` and `identify --report recovery_<time>` also run the ITF check on the same visits, downloading the file when missing. `itf --object <name>` and `itf --report recovery_<time>` re-run only the ITF check (for example after `--refresh`), with `--again` as in `identify --object`.
4. **Asteroids & Comets.** The linked-nights table shows each added night's ITF status (checked with snapshot, match, not checked).
5. **Evidence pack.** `FoundCheck` gains the ITF result. The ITF line then covers every night of the pack, naming matches and "not checked on …", and drops "on its detected nights". `REPRODUCE.txt` needs no new command when `identify --object` runs both.
6. **Documentation.** `CLI.md`, the manual's Follow-up planner and evidence sections, and `REPRODUCE.txt` wording.

**Decision (made, 2026-12-18), on the investigation's points:** "I agree with all points."
- **Zero recorded motion (point 4).** When a visit has a single place, `object --measure` and `object --board` record the **object's orbit motion** at that time (marked `motionFrom: "orbit"`) instead of 0. This keeps the rule "motion recorded with the visit" and fixes the known-object check too. Only when no orbit exists is the motion recorded as unknown: the ITF check then matches by position only (the 20″ rule `itf` already uses for tracklets without a rate), and the known-object check lists a nearby known object as a possible match instead of "motion differs". Existing object files with zero-motion single-place visits are corrected on the next `identify --object`, or need `--again`.
- **Command line "one action".** `identify --object <name>` and `identify --report recovery_<time>` also run the ITF check for added nights, mirroring the GUI. `itf --object` and `itf --report recovery_<time>` re-run the ITF check alone.
- **GUI export warning for detected nights (point 5).** The window's export also warns about a missing known-object or ITF check on detected nights. This is fixed together with the added-night warning, in the same shared function.

**Verification.** Unit tests (extend `RecoveryReportTest`, `RecoveryCliTest`, `MpcItfCatalogTest`, `IdentificationChecksTest`, `EvidenceAssemblyTest`, `EvidenceStepsTest`, `SessionSearchPanelTest`):
- recording into recovery reports and visits;
- a zero-motion visit now matching a moving tracklet and a known object;
- the warning/block rules in both exports;
- the evidence wording.

Then:
- a CLI run on a linked object with recovered, clicked and measured visits;
- a GUI check of **Keep** → known + ITF, the download prompt and the linked-nights table;
- an evidence-pack rebuild whose ADES is byte-identical, with only the ITF wording changed.

No detection regression is needed, because detection is not touched.


## F59. Live image view during fixed-camera transients analysis

**Request (2026-12-20).** The maintainer asked for a live image view during a fixed-camera (all-sky) transients run, like the normal detection shows, of what is going on. The framing is mostly to entertain the user so they are not bored, and so they can look at the internals of what is going on. It must be done with performance in mind.

**Requirements.**

- Render only from data already in memory; never extra disk reads or extra passes.
- Downscale for display off the EDT and throttle updates (for example at most one every 1-2 s).
- Drop a frame rather than queue it when the UI is behind.
- Acceptance check measured on the 2017 night: run time with the view on versus off within noise (state the target, for example at most 2 %), and no added peak heap beyond a few display buffers.

**Possible content per stage (proposed):** screening masks (foreground/hot pixels) on the current frame; residual with detections outlined during detection; star matches during the motion fit; injected test objects during sensitivity.

**Decision (2026-12-20).** The first fixed-camera GUI version shows the normal progress only. The maintainer decides whether F59 ships with that first version or after it.

## F60. Fixed-camera analysis: follow-ups

**Request (2026-12-20).** Keep the still-open fixed-camera items in one place after the first version was completed and F23 closed; none blocks the current fixed-camera mode.

- **Large frames.** Full analysis has been measured on frames up to about 2.5 megapixels (a 1920 x 1280 JPEG night and a 1752 x 1168 half-size Canon CR2 night); a 2604 x 1738 half-size CR2 night was screening-only, and larger frames such as 20+ megapixels are untested for time and memory (the maintainer has no such frames now). RAW metadata and Siril decoding were sample-checked on larger NEF/CR3 files, but no full analysis was run. Measure time and memory on a large night when frames are available.
- **Satellite trains.** Real satellite trains (for example Starlink satellites on the same path seconds apart) may be chained by the track linker's along-line tolerance (5 x expected + 30 px) into one long track, as same-row synthetic satellites were. Measure on a modern fixed-camera sequence with a train when one is available, and consider tightening the linker tolerance if needed.
- **Nikon NEF and Canon CR3.** After the CR3 CMT1+CMT2 and NEF SubIFD fixes, metadata and decoding were sample-checked on 11 files across camera models and crop modes: correct EXIF times/exposures and all decoded with Siril 1.4.4; header half-sizes matched the decoded NEF sizes and were 12 x 10-11 px smaller for CR3. No full-night NEF or CR3 run has been done (full-night RAW validation is Canon CR2 only); confirm on a full night when available, including the exact exclusion-size check after decoding.
- **HEIC through Siril.** Modern phone sequences: Siril reads HEIC (three 8-bit layers, no usable DATE-OBS), so this needs `.heic` inventory, colour-to-luminance handling and a Java HEIF/ISO-BMFF EXIF reader for times; not implemented.
- **Sidereal-tracked sequences.** A tracked mount is reported by the rate check ("star motion is ... what a fixed camera would show: tracked mount or wrong times") and is outside the fixed-camera path; perhaps something to consider as a separate mode or later extension.
- **JTransient 1.1.6 publication.** The fixed-camera JTransient package `io.github.ppissias.jtransient.fixedcamera` is in JTransient 1.1.6 and its release notes draft is committed, but 1.1.6 is not yet published to Maven Central or tagged. Publishing it is a prerequisite before SpacePixels builds without the sibling-checkout flags or ships. Do not publish or tag without the maintainer.

## F61. Prompt for an agent: a session's context to paste into a local agent

**Request (2026-12-20).** "A command that kind of copies in text the context so that one can paste it on an agent, on a local agent, and ask whatever question they want to ask. So this context should have relevant paths, the last report, and should point to relevant documentation files." The documentation should come with the release: "maybe it's one additional thing that we should include, for example, the manual and other related documentation about the CLI, about how to create boards and so on." The **Agent** menu creates the initial prompt, "and the user can ask additional questions", for example "why do you think I have so many false positives?" "It should have more or less whatever an agent would need, so that the user can discuss a data set with him."

It is a lighter first step towards [F38](#f38-agent-board-the-agent-shows-results-and-the-user-reviews-them)'s deferred assistant inside SpacePixels: SpacePixels writes the context, and the agent works through the command line, as it does now.

**Decisions (made, 2026-12-20).**

- **The design below:** "Agreed." The prompt points to files instead of copying them; one implementation serves a command and the **Agent** menu; the documentation ships with the release.
- **Documentation in the release, text only:** "Text only." Markdown is enough: "we will have the docs locally as markdown documents, and I guess that's enough for the agent." JTransient's `ALGORITHM.md` is taken from the sibling checkout: "when we prepare the Space Pixels release, we just get the version of from the sibling repo directly here, the local sibling repo for the algorithm."
- **The user's agent decides what it may do.** "Users have like an agent, and they configured it like with their own actually permissions ... Space Pixels like just provides the context ... the agent can do whatever they want. I mean, they can use the Space Pixel CLI, they can use their whatever own tools, own commands, or write their own files." SpacePixels sets no rules for the agent. The prompt gives it the facts it needs to apply its own permissions well (point 3). This replaces an earlier "ask first" rule. The facts are in the documentation, and the prompt points to them: "the prompt should point to the documentation, and the documentation should say like which commands are read-only and which commands change things".
- **Boards are offered, not required:** the agent brings results back "through the boards functionality", but "not to force the use of boards". A board is a shortcut "if they want to show a picture to the user, if they want to show an animated GIF to the user, if they want some input from the user. So as a general purpose, like interface with the user, and as a general purpose, in a way, graphics handling tool, so that the agent doesn't have to implement its own thing, or using its own Python code and so on." The agent answers in its own chat otherwise.
- **No changes to SpacePixels' outputs:** "let's scratch that all about quality control. I don't want to change anything about that. The agent could look into files, the report file, could examine the frames in its own." The prompt points to the files there are.
- **No prompt per finding:** "Not sure yet... Lets leave it out for the moment, let's drop it." The user names a finding by its report id (for example `FM17`) in the question.

**Design.**

1. **The prompt.** About one screen; it says where things are, and the agent reads them:
   - SpacePixels, its version and the full path of the installed `spacepixels-cli`;
   - the session folder, its prepared folder, the latest report folder with its `report-data.json` and `detection_config.json`, and the workspace file when there is one; without an open session, it says so;
   - a short summary, so the agent starts with the picture: frames kept and rejected, findings per category, known objects, faint movers, and the settings that differ from the defaults;
   - the documentation in the release, with what each file is for: `CLI.md` for the commands and boards, `MANUAL.md` for what the results mean, `API.md` for `report-data.json`, and JTransient's `ALGORITHM.md` for why detection finds what it finds;
   - where the documentation says what the agent should know (point 3), and a closing "My question:" for the user to type under.
2. **One builder, two entry points.** `spacepixels-cli context [<session>] [--report <detections folder>] [--workspace <folder>]` prints it, in the command's JSON (`prompt`) like every command, or alone with `--text`. **Agent ▾ → Copy prompt for an agent…** shows the same text for the session open in the window, in a dialog with **Copy**. An agent can run `context` again later to see the latest report.
3. **What the agent should know, in the documentation.** Facts, not rules: a general-purpose agent sees `spacepixels-cli exclude` as one more shell command and cannot tell that it changes what the window shows. [CLI.md](CLI.md) gets a short section for agents, and the prompt points to it instead of repeating it:
   - which commands only read (`inventory`, `objects` without `--measure-faint-movers`, `quality`, `link`, `coverage`, `orbit`, `offsets`, `sky`, `sources`, `profile get`, and `board` or `exclude` without changes), and which change the session's results, the workspace or the user's settings (`detect`, `prepare`, `solve`, `exclude`, `identify`, `itf`, `objects --measure-faint-movers`, `object`, `recover --save`, `export`, `profile set` without `--out`, `tune --out` and `init`), with how to undo a change where there is a way (an earlier report stays; `exclude --include`); each command's entry also says which kind it is;
   - a report open in the window does not follow changes made meanwhile: close it in the window before changing it from the command line, as `objects --measure-faint-movers` already says, since the window would write its own measurements back;
   - its own files can go into a `_agent` folder in the workspace: a folder starting with `_` is never taken for a session, while another new folder in a workspace of several sessions can be;
   - a board ([Agent boards](CLI.md#agent-boards)) is the ready way to show the user pictures and blinks and to ask for input (marks of the agent's choosing, comments, clicked positions) without writing its own viewer; the user opens it from **Agent ▾**.
4. **Documentation in the release.** The zip, the tar and the installer get a `docs/` folder with `MANUAL.md`, `CLI.md`, `API.md`, `RELEASE_NOTES.md` and JTransient's `ALGORITHM.md`, about 0.7 MB. The build copies `ALGORITHM.md` from the JTransient sibling checkout. It stops with a clear message when the checkout is missing (a release built from a scratch clone of the tag names the checkout with a property) or when the checkout's JTransient version is not the one SpacePixels depends on: the checkout is often already at the next version, whose `ALGORITHM.md` describes work not yet released. Picture links point to GitHub at the version's tag. **Help → Manual** and **How agents make boards** also open the version's tag instead of `master`, so they match the installed version (they stay on GitHub, since a browser shows a local `.md` file as plain text).
5. **Privacy.** The prompt names the observatory code, never the site coordinates, as the command line's output does. The dialog says in one line that the prompt holds local folder paths and that a cloud agent sends what is pasted to its provider.

**Examples.** The questions the request names: "why do I have so many false positives?", "is this a real moving object?", "can you tell me more about this transient?", "why is this frame rejected?". For the first, the agent reads the report and runs `objects` and `quality`, which only read: most faint movers come from a few consecutive frames whose background is high and whose star count is low (a passing cloud), but which passed quality control. It suggests leaving those frames out and detecting again. Whether it asks before running `exclude` and `detect` is the user's agent setting; the prompt tells it that both change the session (`exclude` saves `excluded_frames.json`, which the window also uses; `detect` writes a new report beside the old one). It then compares the two reports and, if the user wants, puts the remaining candidates on a board to mark.

**Verification.** Tests for the builder (paths, summary, no site coordinates, no open session), for `context`'s JSON and `--text`, for the dialog's **Copy**, and for `docs/` in the distribution (`verifyApplicationDistribution`, the installer's input check, and the build's stop when the JTransient checkout is missing or at another version). A trial: the prompt pasted into a local agent on a real session, asking the questions above.
