# Feature requests

New or changed functionality for SpacePixels: what the application does, as opposed to how its code is organised. Design and refactoring work is in [DESIGN-IMPROVEMENTS.md](DESIGN-IMPROVEMENTS.md). Detection and photometry algorithm proposals belong to JTransient's [feature requests](../JTransient/FEATURE-REQUESTS.md), and solver features to JPlateSolve's [feature requests](../JPlateSolve/FEATURE-REQUESTS.md).

A request is a proposal until the maintainer decides on it. A settled choice is marked **Decision (made)** and kept in the maintainer's words, followed by what that choice resolves. Points that are still open stay listed as decision points. Remove requests when implemented or closed; describe implemented behaviour in [MANUAL.md](MANUAL.md) and the developer documentation, and use git history for the proposal and its reviews.

| ID | Request | Status |
|---|---|---|
| [F04](#f04-command-line-for-asteroid-searches-by-ai-agents) | Command line for asteroid searches by AI agents | Stages 1–3 (22 commands, incl. `object --link-reports`, `quality`, `tune`, `profile`, `sky`, `sources`) implemented (2026-12-09); `picture`, `masks`, lock file, extra `objects` flags and `--progress json` deferred until needed |
| [F09](#f09-consolidated-super-report-for-iterative-runs) | Consolidated "super report" for iterative runs | Retained for future work; matching and evidence-selection policy to be proposed |
| [F23](#f23-fixed-camera-and-all-sky-sequence-analysis) | Fixed-camera and all-sky sequence analysis | Analysed 2026-11-02: streaming design proposed; needs camera details and sample data |
| [F24](#f24-calibrated-magnitudes-for-variable-stars) | Calibrated magnitudes for variable stars | Reviewed 2026-11-03; estimated-G scope proposed, implementation deferred |
| [F34](#f34-moving-object-light-curves-and-rotation-periods) | Moving-object light curves and rotation periods | Light curves shipped (F33 stage 5 + JTransient MP-1); rotation-period search remains open (F33 retired) |
| [F35](#f35-raw-colour-frames-in-the-viewers) | Raw colour frames in the viewers | Left for later (2026-11-24); the rest of the Bayer-metadata request is implemented |
| [F37](#f37-data-quality-masks-and-a-session-exclusion-mask) | Data-quality masks and a session exclusion mask | DECam masks and **Refresh from masks** implemented; mask downloads and other formats remain |
| [F38](#f38-agent-board-the-agent-shows-results-and-the-user-reviews-them) | Agent board: the agent shows results and the user reviews them | Steps 1–2 and Board drill-down into HTML report & standalone Asteroids & Comets implemented (2026-12-09); later steps deferred |
| [F40](#f40-sessions-with-changing-transparency-and-seeing) | Sessions with changing transparency and seeing | Report & Asteroids & Comets frame evening-out implemented (2026-12-07); main-window blink, cloudy tracks, seeing-adaptive mask and main-window chip remain |
| [F45](#f45-faster-and-more-resilient-solar-system-predictions) | Faster and more resilient solar-system predictions | Stage 1 and within-session Horizons reuse implemented (2026-12-03, 2026-12-05); stages 2–4 remain |
| [F54](#f54-consistent-asteroid-follow-up-and-export) | Consistent asteroid follow-up and export | Five proposed fixes from the CLI and desktop review (2026-12-09) |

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
<a id="f49-closing-the-cli-orbit-refinement-and-mpc-export-loop"></a>
<a id="f50-cli-efficiency-external-request-reduction-and-correctness-fixes"></a>
<a id="f51-support-gaia-dr4-alongside-dr3"></a>
<a id="f52-follow-up-planner-recovery-search-in-the-window-and-a-follow-up-list"></a>
<a id="f53-close-the-follow-up-planning-and-recovery-review"></a>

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

## F23. Fixed-camera and all-sky sequence analysis

**Request (2026-11-02).** Analyse thousands of short exposures from a stationary wide-field or all-sky camera across a night, without requiring aligned input, to find satellite/meteor streaks and optical flashes. Develop ideas and a preliminary design first.

**Application and engine ownership.** SpacePixels owns chronological file inventory, bounded reading, batching, progress, restart/cancellation and presentation; JTransient owns detection and calibration of the science. Investigate a separate input/processing mode with an explicit contract. The existing aligned-frame pipeline must continue to receive aligned frames.

**Questions to investigate.** Compare fixed batches of 50 or 100 frames with time-based windows and adaptive segmentation driven by sky brightness, clouds and stellar motion. Assess overlaps and state needed to avoid losing or double-counting events at boundaries. Explore robust temporal backgrounds in camera coordinates, moving-star suppression, sensor defects, lens distortion and horizon masks, intermittent clouds, per-window tuning and cross-window event association. Distinguish single-frame meteor evidence, multi-frame satellite evidence and point-like flashes; do not assume every isolated bright event is astronomical.

### F23 analysis (2026-11-02)

**Star motion rules out batches of a fixed number of frames.** In a fixed camera the stars drift at about 15″/s × cos δ. With a star width (FWHM) of 2 px, or 2.5 px for the 50 mm lens:

| Setup | Scale | Drift of one FWHM at δ = 0 | Star trail in a 10 s exposure | Drift over 50 × 10 s |
|---|---|---|---|---|
| All-sky fisheye, 1.55 mm lens, 2.4 µm pixels | 319″/px | 42 s | 0.5 px | 24 px |
| 14 mm lens, 5.9 µm pixels | 87″/px | 12 s | 1.7 px | 87 px |
| 50 mm lens, 4.3 µm pixels | 18″/px | 3 s | 8.5 px | 424 px |

A median of a batch keeps the stars only while they move less than about half a FWHM: about two 10 s frames for the all-sky camera. Otherwise the stars drop out of the median, escape the star mask and become sidereal-rate "tracks". Warping the frames onto a common sky frame would allow batches, but then the horizon, trees and hot pixels move instead and must be masked in camera coordinates first. Fisheye distortion would also have to be modelled to about 0.1–0.2 px over tens to hundreds of pixels.

### F23 proposed design

- **Rolling reference.** Each frame's reference comes from its neighbours within a time window (about ±2–5 minutes, not a frame count). The sky part is motion-compensated; static scenery uses a plain temporal median.
- **Star-motion model from the data.** Bright stars tracked over 1–2 minutes give the motion field: a rotation about the image of the celestial pole for a rectilinear lens, a smooth field for a fisheye. The model also predicts each pixel's star-trail direction and length, which rejects star residuals and trailed stars. Geostationary satellites stay fixed in camera coordinates, like hot pixels, and need their own rule if they are wanted.
- **Segments by conditions.** A cheap first pass records each frame's sky level, noise, star count (a drop means cloud), FWHM and any exposure or gain change. It splits the night at twilight, clouds, moonrise and setting changes, and builds the hot-pixel map and the horizon mask. A reference never spans a segment boundary.
- **Boundaries.** A rolling window has no internal boundaries. At segment edges and on resume, open satellite chains are carried over and the window's frames are read again.
- **Detection.** On each difference image (frame minus its reference), reuse `SourceExtractor`, the streak classification and `StreakLinker`-style joining, in camera coordinates and only between neighbouring frames, because long paths curve.
- **Event classes.** No isolated bright event is assumed to be astronomical:
  - satellite: a streak that continues end to end across consecutive frames at a steady rate, possibly flaring;
  - meteor: a single-frame streak without continuation, varying in brightness;
  - aircraft: slow, with dotted lights blinking at about 1 Hz, often coloured;
  - flash: point-like and star-shaped in one frame, checked against hot pixels, cosmic rays (sharper than a star), star positions and glints on a satellite path.
- **Thresholds.** Set from the noise of the difference images, with false alarms per hour measured on negated difference images (the null test used for the faint-streak gate). The calibrated Auto-Tune works on aligned stacks and does not carry over.
- **Contract.** JTransient gets a new entry point that accepts frames one at a time in time order, says when each frame can be released, and returns events, a conditions timeline and timings. Its results must not depend on how the application reads the frames. SpacePixels does the chronological inventory (times, gaps, format checks), read-ahead, progress, cancel and resume (results saved per segment), and a night report. The aligned pipeline is unchanged.

**Cost estimate, to be confirmed by a prototype.** Extraction took 1.36 s per 61-megapixel frame on a wide-field test session, so about 0.15 s for a 6.4-megapixel all-sky frame. The rolling reference costs 0.2–1.5 s per frame depending on the method and is the main unknown, so 3,000 frames take about 15–90 minutes. A 16-bit 6.4-megapixel frame is about 13 MB, about 39 GB per night. Memory stays bounded whatever the length of the night: about 0.3 GB for 21 frames of 6.4 megapixels, about 1 GB at 24 megapixels, plus working buffers.

**Validation.** Use nights that are clear, partly cloudy and moonlit, with twilight edges and with heavy air traffic. Label events by manual review, by SatChecker once the camera is calibrated, and by a second camera when one is available. Inject synthetic streaks and flashes into real frames to measure recovery by brightness, length and rate. Use negated differences and a cloudy night as negative controls. Measure false alarms per clear hour, events across segment edges and resumes, throughput and peak memory.

### F23 open questions and next steps

Questions for the maintainer:

1. Camera and lens: all-sky fisheye or wide-field; the exposure, the cadence and the gap between frames.
2. Files: FITS, or JPEG/PNG from all-sky software (8-bit and stretched, which limits sensitivity); mono or colour; whether the capture software changes exposure or gain during the night.
3. Timestamps: exposure start or middle, and how the clock is synchronised (NTP, GPS). One second of error is up to 0.87° of motion for a satellite in low Earth orbit.
4. Sample data: one or two nights, or a few hundred frames with known events.
5. The first version's priority among satellites, meteors and flashes, and whether camera pixels and times are enough or sky coordinates are needed from the start.

Next steps:

1. A scratch spike: measure star motion and conditions, compare two or three reference methods on about 500 frames, and measure recovery of injected events, false alarms per hour, throughput and memory.
2. Write the input and output contract here and in JTransient, for agreement.
3. First version: detection in camera coordinates (satellites, meteors, flashes) in JTransient; chronological inventory, streaming reads, cancel and resume, and a night report with a timeline in SpacePixels.
4. Second version: an alt/az calibration per camera, which gives every frame a sky solution from its time; sky coordinates and SatChecker identification; meteor shower association; several cameras.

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

## F54. Consistent asteroid follow-up and export

**Request (2026-12-09).** Use the same recovery inputs and evidence rules when following an asteroid from CLI or desktop, from linking the first detections to exporting measured observations. This extends the CLI and agent-board workflows. [F04](#f04-command-line-for-asteroid-searches-by-ai-agents) · [F38](#f38-agent-board-the-agent-shows-results-and-the-user-reviews-them)

**Review evidence.** The CLI and the desktop detection task produced the same effective settings, 15 frame records and 15 findings on the Apophis smoke session. Synthetic checks reproduced the board export, conflicting link group and coverage issues below. The observing-site and transparency issues were identified by tracing the inputs in code.

**Reproduction setup.** Run the examples from a test workspace with prepared, plate-solved sessions and saved detection reports. Replace placeholders with the session names from `inventory` and detection keys from `objects`. Where an example uses `--object candidate`, use the object created in that example or first save the relevant detection keys with `spacepixels-cli object candidate "<session/report#id>"`.

### 1. Apply the same export rules to recovered observations

- **Reproduce.** In a workspace with a detection report and a later solved session where the object was missed by detection, create a follow-up panel with `spacepixels-cli board follow-up "<session/report#id>" --panel candidate --sessions <later-session>`. Use a recovery with only one measured centroid at signal-to-noise 5 or more. Import the panel with `spacepixels-cli object candidate --board follow-up --panel candidate`, then run `spacepixels-cli export --object candidate --out candidate.psv`. Inspect the later night's row in the PSV and `placesLeftOut` in the JSON.
- **Bug.** The CLI can write that one centroid with exit code 0 even when the later session has never been checked for nearby known objects. Export of a recovery report requires a clear find, at least two clear sub-stacks and a completed known-object check with no other compatible body. A tracklet can therefore include a measurement from the wrong object through the board workflow. [CLI export](src/main/java/eu/startales/spacepixels/tools/cli/StampSteps.java#L145) · [Recovery report rules](src/main/java/eu/startales/spacepixels/mpc/RecoveryReport.java#L128)
- **Proposed fix.** Preserve recovery evidence when adding board positions to an object. Apply one eligibility check per recovered session to the board and recovery-report paths. Carry a reason when the evidence is missing, the check is incomplete or a different known object is compatible with the find.
- **Expected behaviour.** An ineligible visit can still contribute positions to a preliminary orbit. The ADES file omits that visit and the export result explains why. A confirmed visit with two clear sub-stacks and a completed, clear known-object check is eligible through either path.

### 2. Flag conflicts in groups of linked detections

- **Reproduce.** Run `spacepixels-cli link --all-pairs` over three sessions whose reports admit the mutually best pairs A/T1–B/T1, B/T1–C/T1 and A/T2–C/T1. A small regression fixture can supply those three passing pairs directly to `NightLinker.mutuallyBest` and `NightLinker.groups`. Inspect the resulting group for both track IDs from A's report.
- **Bug.** The grouping code joins every connected pair. It reports A/T1 and A/T2 in one group without checking the combined orbit or flagging the competing tracks from the same report. An agent can then save both detections as one object. [Pair selection and grouping](src/main/java/eu/startales/spacepixels/mpc/NightLinker.java#L225) · [CLI groups](src/main/java/eu/startales/spacepixels/tools/cli/LinkSteps.java#L85)
- **Proposed fix.** Check each proposed group for competing detections within a report and fit the group's observations together. Expose ambiguous links with their pairwise evidence so they can be reviewed before saving a group.
- **Expected behaviour.** Consistent detections from several nights form one group. Competing tracks stay visible as alternatives, with the conflict shown in the CLI output.

### 3. Use the workspace site for orbit forecasts

- **Reproduce.** Set the workspace site to the intended follow-up observatory and use reports whose earliest observation has a different site in its FITS headers. Run `spacepixels-cli orbit --object candidate --at 2026-12-10T02:00:00Z`. Compare the prediction with one for the same fitted orbit and time at the workspace site.
- **Bug.** The fit uses the observation sites, and the forecast then uses the earliest observation's site. The CLI promises a forecast at the workspace site. For a nearby object, the resulting pointing can be displaced by parallax. [CLI contract](CLI.md#orbit) · [Site selection](src/main/java/eu/startales/spacepixels/tools/cli/LinkSteps.java#L208)
- **Proposed fix.** Keep each observation's site for fitting and resolve the forecast site from the workspace. Report the effective site using an IAU code or non-coordinate label, including an explicit geocentric result when the workspace has no usable site.
- **Expected behaviour.** Changing the workspace forecast site changes the prediction for a fixed fitted orbit. The JSON shows which site the prediction uses.

### 4. Honour the effective transparency threshold in both recovery paths

- **Reproduce.** Set **Allow for clouds above** (`faintMoverCloudSpread`) to a custom value in the desktop detection profile and the workspace profile. Use the same fit, site, solved frames and exclusions in the GUI's **Search a session** tab and `spacepixels-cli recover --object candidate --session <later-session>`. Choose a session whose measured spread falls between the custom value and the built-in default, then compare the scores and verdicts.
- **Bug.** The CLI reads the workspace profile, while the GUI starts with the built-in threshold. The same shared search can therefore take different transparency-correction branches and report different candidate or control scores. [GUI search](src/main/java/eu/startales/spacepixels/gui/SessionSearchPanel.java#L431) · [CLI search](src/main/java/eu/startales/spacepixels/tools/cli/LinkSteps.java#L420)
- **Proposed fix.** Capture the effective profile threshold when each entry point admits the recovery and pass it in the shared search request.
- **Expected behaviour.** With the same frames, orbit, site, search area and profile, both entry points apply the same transparency correction and give the same search scores and verdict.

### 5. Make coverage report whether recovery can run

- **Reproduce.** Use a solved session where a low-uncertainty prediction falls on only two usable frames. A session with three in-frame exposures and one excluded frame also works. Run `spacepixels-cli coverage --object candidate --sessions <later-session>`, followed by `spacepixels-cli recover --object candidate --session <later-session>`.
- **Bug.** Coverage reports `searchable`, while recovery refuses because it needs at least three frames. The coverage check also treats a missing uncertainty estimate as zero, so it can label a nominal-only forecast searchable when the default ellipse search refuses it. [Coverage classification](src/main/java/eu/startales/spacepixels/tools/cli/LinkSteps.java#L306) · [Recovery plan](src/main/java/eu/startales/spacepixels/mpc/TargetedSearch.java#L236)
- **Proposed fix.** Use the shared recovery planner to determine default search eligibility and report its reason when it refuses. Keep the in-frame count and available pointing information for planning.
- **Expected behaviour.** Coverage still shows the two frames and the predicted positions. It reports why recovery would skip the session. A session labelled `searchable` passes the default search's planning checks.

### Review and recommended priority

The five findings are valid, but they have different scientific and operational consequences:

| Item | Assessment | Real-world likelihood |
|---|---|---|
| 1. Recovery export evidence | **Fix first.** This is a data-integrity boundary: board places are exported after checks for centroid, signal-to-noise and site, while report-based recoveries also require sufficient clear sub-stacks and a complete, clear known-object check. A board recovery can therefore be submitted as the fitted object without the evidence required of the same visit in a recovery report. | A normal board → object → export workflow, so not contrived. One clear centroid on a later visit is plausible. |
| 2. Conflicting link groups | **Fix with the linking work.** Pair selection can be valid while a connected group still contains competing tracks from one report. Enforce at most one candidate from each report in a consistent group, retain the alternatives and their pairwise evidence, and reject an ambiguous group at the save boundary as well as marking it in `link` output. A combined-orbit fit is useful additional evidence, not a substitute for the per-report conflict rule. | Most likely in crowded fields or with short, ambiguous arcs. The exact A/T1–A/T2 reproduction is deliberately constructed, but the failure class is realistic. |
| 3. Forecast observing site | **Fix as a CLI contract error.** Observation sites remain inputs to the fit, but the forecast observer is a separate value. Resolve it from the workspace and report the effective site in the JSON, using an explicit geocentric result when no usable site exists. For a nearby object, the difference can be a real pointing parallax. | Common when observations come from different sites or a workspace is reused for another observatory. Usually small for distant objects. |
| 4. Transparency threshold | **Fix for CLI/GUI parity.** This is a genuine divergence in the same search, but only when the profile is customized and the session's transparency falls between the custom and built-in thresholds. Pass the effective threshold as admitted input; do not reread mutable settings on the worker. | A realistic user customization, but the narrow set of conditions makes this the clearest edge case in F54. |
| 5. Coverage eligibility | **Fix as planning correctness.** Coverage can claim `searchable` while recovery safely refuses the work. Reuse the planner so every `searchable` label passes the default search preconditions, while preserving frames, positions and exclusions for inspection. | Possible with two-frame visits, exclusions or nominal-only fits, but it misleadingly labels work rather than causing an unsafe submission. |

Treat items 1–3 as the **safe follow-up and submission** slice and items 4–5 as the **parity and planning** slice. The first slice should preserve one invariant across all entry points: a visit can refine a preliminary orbit before it is eligible for ADES export. Store recovery evidence at the **visit/session** level, rather than only on each astrometric place, including search outcome, clear-substack count, known-object-check completeness and compatible known objects, plus a stable reference to the source recovery/board session. Legacy board places without that evidence should be conservatively omitted from ADES and explained in the export result. A user click remains useful orbital evidence, but does not by itself establish that the source is uniquely identified.

Add focused tests for the board-place export bypass, an ambiguous three-night connected group, forecast site selection and reporting, custom transparency parity, and coverage with fewer than three usable frames or no uncertainty ensemble. No real-data regression is needed for items 4–5 or the non-algorithmic site/export guards; item 3 should use a nearby synthetic orbit to make topocentric parallax measurable. The normal pairwise-link and targeted-search behaviour should remain unchanged.
