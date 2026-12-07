# Feature requests

New or changed functionality for SpacePixels: what the application does, as opposed to how its code is organised. Design and refactoring work is in [DESIGN-IMPROVEMENTS.md](DESIGN-IMPROVEMENTS.md). Detection and photometry algorithm proposals belong to JTransient's [feature requests](../JTransient/FEATURE-REQUESTS.md), and solver features to JPlateSolve's [feature requests](../JPlateSolve/FEATURE-REQUESTS.md).

A request is a proposal until the maintainer decides on it. A settled choice is marked **Decision (made)** and kept in the maintainer's words, followed by what that choice resolves. Points that are still open stay listed as decision points. Remove requests when implemented or closed; describe implemented behaviour in [MANUAL.md](MANUAL.md) and the developer documentation, and use git history for the proposal and its reviews.

| ID | Request | Status |
|---|---|---|
| [F04](#f04-command-line-for-asteroid-searches-by-ai-agents) | Command line for asteroid searches by AI agents | Stages 1 and 2, recover, identify, object files, exclude and board implemented (2026-11-30 to 2026-12-05); masks and batch remain; stage 3 (general use) proposed |
| [F09](#f09-consolidated-super-report-for-iterative-runs) | Consolidated "super report" for iterative runs | Retained for future work; the matching policy is to be proposed. |
| [F23](#f23-fixed-camera-and-all-sky-sequence-analysis) | Fixed-camera and all-sky sequence analysis | Analysed 2026-11-02: streaming design proposed; needs camera details and sample data |
| [F24](#f24-calibrated-magnitudes-for-variable-stars) | Calibrated magnitudes for variable stars | Reviewed 2026-11-03; estimated-G scope proposed, implementation deferred |
| [F33](#f33-mpc-observation-export-and-find_orb) | MPC observation export and Find_Orb | Stages 1 to 5 done 2026-11-14/15; open: Weak in the report, digest2 (left out for now) and the period search ([F34](#f34-moving-object-light-curves-and-rotation-periods)) |
| [F34](#f34-moving-object-light-curves-and-rotation-periods) | Moving-object light curves and rotation periods | Decided 2026-11-14: part of F33, with JTransient MP-1 (stage 5) |
| [F35](#f35-raw-colour-frames-in-the-viewers) | Raw colour frames in the viewers | Left for later (2026-11-24); the rest of the Bayer-metadata request is implemented |
| [F37](#f37-data-quality-masks-and-a-session-exclusion-mask) | Data-quality masks and a session exclusion mask | First version implemented 2026-11-30 (DECam masks), with **Refresh from masks** 2026-12-04; download and other formats remain |
| [F38](#f38-agent-board-the-agent-shows-results-and-the-user-reviews-them) | Agent board: the agent shows results and the user reviews them | Step 1 implemented 2026-12-01: board and review files, Board window (Agent ▾), `spacepixels-cli board` with orbit-following blinks; later steps proposed |
| [F40](#f40-sessions-with-changing-transparency-and-seeing) | Sessions with changing transparency and seeing | Noted 2026-12-02 from two cloudy test nights; item 2 (report animations) implemented 2026-12-07, the rest proposals, not decided |
| [F45](#f45-faster-and-more-resilient-solar-system-predictions) | Faster and more resilient solar-system predictions | Requested 2026-12-03; stage 1 (User-Agent, one JPL request at a time, retries, timings) implemented 2026-12-03; Horizons reuse within a session done 2026-12-05; stages 2–4 proposed |
| [F51](#f51-support-gaia-dr4-alongside-dr3) | Support Gaia DR4 alongside DR3 | Requested 2026-12-07. Repair the Heidelberg DR3 route, add opt-in DR4, and try IDIA first for SIMBAD. |
| [F52](#f52-follow-up-planner-recovery-search-in-the-window-and-a-follow-up-list) | Follow-up planner, recovery search in the window and a follow-up list | Implemented 2026-12-07 (all three steps, including background Prepare and search / Solve and search in the Search a session tab); separate short-arc ellipse request remains |

Registration quality is owned by JTransient: [registration quality](../JTransient/FEATURE-REQUESTS.md#pt-5-registration-quality-and-shared-jitter-tolerances). ST-7 is closed: the maintainer confirmed that the [existing single faint-streak retention](../JTransient/ALGORITHM.md#135-faint-streak-search), using the shared elongation/size and shape checks, meets the request; no separate threshold is needed. The requested [plain-English scientific photometry overview](../JTransient/ALGORITHM.md#photometry-in-plain-english) is now in the algorithm reference. Application settings, reports and callers must follow any agreed engine changes in the same work.

<a id="f01-slow-mover-and-per-frame-tuning-relation"></a>

**Slow and faint movers.** Digital tracking (JTransient SM-F2 / SpacePixels F25), maximum-stack position/time review and track correspondences are delivered. See the [manual](MANUAL.md#faint-movers-experimental) and [engine algorithm](../JTransient/ALGORITHM.md#faint-mover-search). The star-mask decision and supporting results are in the [research archive](docs/research/README.md#faint-mover-star-mask). F01's separate tuning experiment is retired. Stack and single-frame noise thresholds remain distinct, and Auto-Tune does not tune maximum-stack thresholds.

The engine's [XC-3 background proposal](../JTransient/FEATURE-REQUESTS.md#xc-3-local-background-and-noise-for-frame-extraction) remains open and parked at the maintainer's request. Its current decision and proposed local-sky-only next step are kept there; the verified restart bundle is recorded in the ignored machine environment notes. No extraction change is selected.

<!-- Stable targets for retired/implemented request IDs in historical documents. -->
<a id="f15-report-themes-and-custom-css"></a>
<a id="f29-preview-frame-and-blink-redesign"></a>
<a id="f32-excluded-areas-for-runs-on-converted-copies"></a>
<a id="f39-faint-mover-modes-off-point-trail-or-both-in-one-run"></a>
<a id="f41-one-way-to-the-engine-for-the-gui-api-and-cli"></a>
<a id="f42-the-same-capabilities-and-policies-in-the-api-and-the-cli"></a>
<a id="f43-detection-alignment-follow-up"></a>
<a id="f44-own-registration-when-siril-fails-in-crowded-fields"></a>
<a id="f46-prepared-import-layout-intermediate-cleanup-and-data-quality-mask-handling"></a>
<a id="f48-excluding-frames-and-finding-frames-with-many-false-detections"></a>
<a id="f49-closing-the-cli-orbit-refinement-and-mpc-export-loop"></a>
<a id="f50-cli-efficiency-external-request-reduction-and-correctness-fixes"></a>

## F04. Command line for asteroid searches by AI agents

**Request (2026-11-30).** Give AI agents, and people writing scripts, the functions they need to search many datasets for new asteroids without writing their own tools: from preparing the frames to linking objects across nights and producing MPC observations. This replaces the earlier proposal of an MCP server over HTTP, because the focus has changed.

**Decision (made, 2026-11-30):** "Lets go with cli and a well documented interface." "We will finalise it before implementation."

**Decision (made, 2026-11-30):** "I would actually like you to proceed with the cli implementation, to implement what you need to do all this work using the cli tool." "I would also start by pointing to a directory like the [sessions folder] (this is the first command I think), which kind of sets the root processing folder for this asteroid batch detection work. and then make some assumptions, that each folder has the images (and maybe a folder with the masks) and then this is the input to SpacePixels. (we would obviously not supoport calibration, we expect calibratewd frames - but we would align them if they are not aligned)"

**Implemented (2026-11-30):** the launcher `spacepixels-cli` with the workspace (`init`), `inventory`, `prepare`, `solve` and `detect` (stage 1), and `objects`, `itf`, `link`, `orbit`, `coverage`, `stamps` and `export` (stage 2); see [CLI.md](CLI.md). Also done: `recover`, `identify` (Identify all without a magnitude limit, shared with the window), and `solve --solver` with several solvers tried in order. Not yet: `masks` (suggesting excluded areas without data-quality masks) and `batch`.

**Where the list comes from.** An agent searched 30 archive sessions from one survey telescope (2026-11-29/30) with the current command line. It had to write its own program for every step in the table except detection: headless preparation, solving, re-identification, ITF checks, orbits, linking, targeted recovery, pictures and artefact filters. Each command below replaces one of those programs.

### Proposed commands (for agreement)

One launcher, `spacepixels-cli <command>`, with subcommands. Each command calls the same service the window uses for that job (principle 5): the import and preparation, **Identify all**, **Check MPC ITF…**, multi-night linking, recovery planning and the MPC export. The former `BatchDetectionCli` became the `detect` command.

| Command | What it does | Main inputs | Returns | First version? |
|---|---|---|---|---|
| `init` | Makes a folder a workspace: its subfolders are sessions of calibrated frames, with masks in `dq_masks`; saves the site, profile and frame minimum. | root folder, site, profile | the sessions | Done (stage 1) |
| `inventory` | Lists the sessions under a folder without processing them: time span, frames, exposure, filter, detector, site, field centre and footprint. It also lists each session's preparation state and saved products with their provenance: plate solution, catalogue depth, plate correction, known-object predictions (depth, sources, date), excluded areas and detection reports. It shows which work is missing or stale, for example predictions shallower than the frames. | root folder | one entry per session | Done (stage 1) |
| `prepare` | Converts and aligns a session as the import does, with every question answered by an option: convert to 16-bit, **Align with Siril** (yes, no, or when the measured shift needs it), mixed exposures, quality warnings. It says what it measured (star shift, hot pixels) and what it did. A question without an answering option stops the command with a message naming the option. | session folder, options | prepared session folder, measurements, frames left out | Done (stage 1) |
| `solve` | Plate solves (Astrometry.net online or local, ASTAP), fetches the Gaia catalogue, fits the plate correction, and fetches known-object predictions to the frames' depth (JPL, SkyBoT) for the site. Each step can run alone and is skipped when its product exists, unless forced or stale. | session, solver, catalogue magnitude, prediction depth and sources, site | products written, with summaries | Done (stage 1) |
| `detect` | Detection with a profile and optional Auto-Tune, as `BatchDetectionCli` does today. It can run the point and the short-trail faint-mover searches in one call. When Auto-Tune cannot tune (for example fewer than four frames), it says so and runs the profile as given, marked in the output. Report or data only. | session, profile, Auto-Tune level, searches | report folders | Done (stage 1) |
| `objects` | Exports a report's objects: kind, known-object status and names, plate-corrected sky positions with times and uncertainties, magnitude, signal-to-noise, rate and direction. Faint movers get positions from sub-stacks along their path. Each object carries **artefact flags** computed by the application: on a satellite-trail line, at a saturated star's column, next to an excluded area, at the frame edge, nearly stationary, in a registration-flagged zone. | report folder | JSON (or CSV) | Done (stage 2) |
| `identify` | Compares a report's objects with the session's current known-object predictions again, without detecting again (for example after deeper predictions were fetched). | report, optionally fetch predictions again | updated statuses | Done |
| `itf` | Checks objects against the MPC Isolated Tracklet File (cached copy with its date), as **Check MPC ITF…** does. | report or objects | matching tracklets | Done (stage 2) |
| `orbit` | Fits an orbit to observations from one or more nights (built-in solver, Find_Orb optional), and predicts the position with its uncertainty ellipse and motion for given times and a site. | observations or object IDs; times, site | orbit, predictions | Done (stage 2) |
| `coverage` | Says which sessions and frames contain a predicted object, using each frame's own sky solution and the uncertainty ellipse. | orbit or predictions, root folder | sessions, frames, pixel positions | Done (stage 2) |
| `link` | Links objects across reports and nights (the multi-night linking of the Asteroids & Comets window), with documented gates. Groups get known, ITF or new tags. An optional chance-link control (positions mirrored about the field centre) estimates how many links chance alone gives. | report folders, gates, control on/off | links, groups with joint orbits, control count | Done (stage 2) |
| `recover` | Searches a session along a predicted path within its uncertainty ellipse with the engine's digital tracking. Reports the best detection's position, significance and offset, and the same search at a control place. Useful where too few frames or a shallow session gave no detection of its own. | session, orbit or predictions | detection or upper limit, control | Done |
| `stamps` | Writes cut-outs and blink GIFs around given positions or objects, with a fixed, documented stretch. Agents can look at pictures, and these show whether a candidate is real. | session, positions or object IDs, size | image files | Done (stage 2) |
| `masks` | Suggests excluded areas (sensor defects, saturated-star columns, places where false detections pile up, the [F37](#f37-data-quality-masks-and-a-session-exclusion-mask) data-quality masks), and copies a session's areas to other sessions from the same detector. Suggestions are written for review, never applied silently. | session(s) | proposed `excluded_areas.json` | Later |
| `export` | Writes MPC observations (ADES PSV, as [F33](#f33-mpc-observation-export-and-find_orb) does) for chosen objects, with the observatory code. | objects or links | ADES file | Done (stage 2) |
| `batch` | Runs a list of steps over many sessions one after the other, resumable, with one log per session and a summary at the end. | plan file | progress and summary | Later |

### Stage 3: commands for general use (proposed, for agreement)

**Request (2026-11-30).** "I think we should enhance the cli commands to a few more use cases, not just for this one, this can be done after we complete the asteroids search." "I am thinking the general case where an agent wants to use the functions of SpacePixels." For example: "i) run auto-tune to get initial settings ii) detect objects." On the list below: "sounds good, lets add them."

**Decision (made, 2026-11-30):** add these as stage 3, to be built after the archive asteroid search is complete and finalised, like stages 1 and 2, before implementation.

They let an agent use SpacePixels for more than asteroid searches: check whether data is usable, tune and adjust the detection settings, look at the results, and work with single frames, positions and brightness. Each follows the contract below and calls the service the window uses for the same job.

| Command | What it does | Main inputs | Returns | Order |
|---|---|---|---|---|
| `quality` | The per-frame quality check on its own, without detecting: star size, background, star count, transparency, and which frames would be rejected and why. Answers "is this data usable?" before a long run. | session | per-frame measurements, rejected frames with reasons, a summary | 1 |
| `tune` | Runs Auto-Tune on a session and returns the proposed settings, without detecting; optionally saves them as a profile for `detect`. | session, Auto-Tune level, optional profile file to write | proposed settings, what was measured, the profile file | 2 |
| `profile` | Shows the detection settings, or changes named settings in a profile file, with each setting's meaning, unit, range and default; settings are named as on the settings panel. Saves agents from editing the JSON by hand. | profile file, `get` or `set <name> <value>` | the settings, or the changed settings | 3 |
| `picture` | A PNG of a frame, a stack or a region, with optional markings: a report's objects, known objects, excluded areas, a predicted path. Agents that can see images can check results the way a person does in the viewer. `stamps` does part of this today. | session, frame or stack, region, markings, stretch | image file | 4 |
| `sources` | The sources in one frame (or the session's median stack): position, sky position through the corrected sky solution, brightness, size, and the Gaia star it matches. | session, frame | source list | 5 |
| `sky` | Pixel ↔ RA/Dec for a frame through the corrected sky solution, and what lies at a position: catalogue stars, known asteroids and comets at the frame's time, excluded areas. | session, frame, positions | converted positions and what is there | 6 |
| `photometry` | Brightness of a position or star across the frames, with comparison stars, as the variable-star photometry measures it: a light curve. | session, positions or star, comparison stars | per-frame magnitudes with uncertainties | 7 |

`identify` and `masks` (in the table above) and a thin MCP server over the same commands (under "Still to decide") also belong to general use.

### Contract for every command

- **No questions.** Every choice the window asks about is an option. A command never waits for input.
- **Output.** One JSON document on standard output. It has a schema version, the command, its inputs, its results and any problems. Logs and progress go to standard error; `--progress json` makes the progress lines machine-readable too.
- **Exit codes.** The same small set for every command: success, invalid input, needs an option, external service failed, cancelled or timed out, internal error.
- **Repeatable.** Products are saved in the session folder, as today, with their provenance. A second run skips finished steps unless they are forced or stale, so an interrupted batch can simply be run again.
- **Never hangs.** External tools and services have time limits, and the command reports which one stopped.
- **Memory.** A heap limit can be passed in, and long-running commands say how much memory they expect.
- **Settings.** Profile and site come from options, from a settings file or the application settings named by option, or from the defaults. Settings files in the user's home folder are never changed.
- **One command at a time per session.** A lock file stops a second command from writing the same session folder.

### Documentation

`CLI.md` documents every command: purpose, options with units and defaults, output schema with a real example, exit codes, and how the command relates to the window. `spacepixels-cli help <command>` prints the same text, and `spacepixels-cli schema <command>` prints the output schema. A test checks that every command and option is documented and that the examples match the schemas.

### Still to decide

- Whether a thin MCP server over these commands follows later. For now, no ([F38](#f38-agent-board-the-agent-shows-results-and-the-user-reviews-them), 2026-11-30).
- How much of `link`, `orbit` and `recover` belongs in the public [Java API](API.md) and how much stays internal to the command line.
- Whether results may contain the site's coordinates, or only its IAU code. They are needed for astrometry, but they are private.

**Deferred (2026-12-05).** Saving links confirmed on the command line into the window's `linked_nights.json`, so the Asteroids & Comets window shows the same links (F49 item 4b).

**Not built yet from the contract above:** `--progress json`, `spacepixels-cli schema <command>`, and the lock file per session.

**Acceptance.** Using only `CLI.md`, an agent repeats the archive search above without its own programs: inventory, prepare, solve, detect, objects, identify, itf, link, coverage and stamps. It finds the same known-object links and multi-night objects as the search's own programs.

## F09. Consolidated super report for iterative runs

Basic iterative detection is implemented: independent runs over growing subsets of a directory, with an index of the per-pass reports. This request adds one combined report.

**Decision (made):** "Agreed. please also use a similar page layout for the super report (colors, background, ...) as the individual reports."

**Maintainer priority (2026-11-02).** Keep this request: the combined report will be useful at a later stage. The matching and evidence-selection policy still needs agreement before implementation.

**Proposal.** Read the completed pass reports and their saved run metadata, recognise findings that are the same physical object or event, and present each once with the best information from the passes that saw it. The individual reports, and their own identities, stay available.

- **Associate findings across passes** using input identities, timestamps, sky and pixel positions, motion and category-specific evidence. Report-local IDs (T, ST, A, V) are not enough. Handle split and merged tracks, missing WCS, ambiguous matches and incompatible datasets explicitly, and show disagreements instead of forcing a merge.
- **Combine evidence with provenance.** A finding may have its strongest detection in one pass, its longest track in another and its best astrometry, photometry or pictures in a third. Say how each measurement is chosen or combined, and link it to its pass and report anchor. Passes that reuse the same frames are correlated evidence, not independent confirmation.
- **Present a useful combined view:** distinct findings, the passes that contributed and their frame counts, coverage and limitations, the best pictures, and links to every source report. Combined counts are shown separately from per-pass counts.
- **Persist enough evidence.** `run-data.json` and the per-pass input manifests already record settings, outcomes, file names, dimensions, exposure and timestamps. `report-data.json` is a findings summary, not a per-frame record. Decide, and version, what per-frame positions, associations, quality flags, WCS and catalogue provenance or light-curve data must be added before promising consolidation of every category.
- **Work from saved data,** with bounded memory, including after a cancelled or failed pass.

**Next step.** Propose the matching and evidence-selection policy for agreement before implementing.

**Acceptance.** One finding seen in several passes, distinct nearby objects, split tracks, conflicting measurements, changed or missing inputs, different fields with matching file names, missing WCS and older summary-only reports. Chosen measurements stay traceable, ambiguous associations stay visible, unique counts are justified, and the individual reports are unchanged.

## F23. Fixed-camera and all-sky sequence analysis

**Request (2026-11-02).** Analyse thousands of short exposures from a stationary wide-field or all-sky camera across a night, without requiring aligned input, to find satellite/meteor streaks and optical flashes. Develop ideas and a preliminary design first.

**Application and engine ownership.** SpacePixels owns chronological file inventory, bounded reading, batching, progress, restart/cancellation and presentation; JTransient owns detection and calibration of the science. Investigate a separate input/processing mode with an explicit contract. The existing aligned-frame pipeline must continue to receive aligned frames.

**Questions to investigate.** Compare fixed batches of 50 or 100 frames with time-based windows and adaptive segmentation driven by sky brightness, clouds and stellar motion. Assess overlaps and state needed to avoid losing or double-counting events at boundaries. Explore robust temporal backgrounds in camera coordinates, moving-star suppression, sensor defects, lens distortion and horizon masks, intermittent clouds, per-window tuning and cross-window event association. Distinguish single-frame meteor evidence, multi-frame satellite evidence and point-like flashes; do not assume every isolated bright event is astronomical.

**Cost and validation.** Estimate throughput, I/O and memory for realistic nights before selecting batch sizes or an Auto-Tune strategy. Require representative camera sequences and labelled events/negative controls, with recovery, false alarms per unit observing time, boundary behavior and changing-condition tests. Record unresolved acquisition metadata, colour/raw handling and astrometric-calibration needs. A full night should be processable with bounded memory and traceable settings/evidence per interval.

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
4. Second version: an alt/az calibration per camera, which gives every frame a sky solution from its time; sky coordinates and SatChecker identification with the F21 comparison; meteor shower association; several cameras.

## F24. Calibrated magnitudes for variable stars

**Request (2026-11-02).** Use the magnitudes in a fetched sky catalogue to estimate calibrated magnitudes for variable stars alongside their instrumental magnitudes and relative light curves. Label the calibration's passband, uncertainty and limitations explicitly.

**Decision (made, 2026-11-03):** "Lets update the issue now and implement it a bit later". Record the review and revise the accuracy claims now; implementation is deferred. The first-version scope and unresolved policies below remain proposals.

**Review (2026-11-03).** The approach is feasible, and fitting on photometry's own ensemble means is the right starting point. The current code and saved data support an initial calibration experiment, but do not yet establish its accuracy. Before implementation, settle calibration-star selection, uncertainty estimation and acceptance limits. In particular, the diagnostic Gaia matcher is not yet a precision-calibration selector, and the scatter of stars used in the fit is not the complete uncertainty of a new target.

**What exists today.** Photometry reports each star's mean instrumental magnitude (main aperture, camera scale) and a differential light curve against that mean (`delta_mag`). A candidate card shows the matched star's catalogue values, Gaia DR3 G and BP−RP and the VSX magnitudes or amplitude, beside the measurements without converting them. Night & Equipment already matches the extracted stars with Gaia and fits a zero point per frame (Gaia G with one colour term in BP−RP for the session, plus a linearity slope), but only for the sky brightness and the linearity reading; the photometry does not use it.

The saved Gaia star model contains source identity when available, position, proper motion, G and BP−RP, but no photometric uncertainties or quality/variability flags. Night & Equipment's matcher uses a nearest match within 2.5 px and a neighbour veto within 8 px for stars less than 2.5 magnitudes fainter. It does not enforce one-to-one assignments. Those fixed distances and the roughly 10%-flux neighbour criterion do not establish calibration accuracy at the few-hundredths level; catalogue magnitude limits can also hide contaminating neighbours.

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

- First run a scratch calibration experiment on the exports and saved catalogues of two existing test sessions, a wide field and a galaxy field,, without rerunning detection or generating new reports, to establish feasible selection and acceptance limits. The read-only review confirmed both sequences use `L`, and their saved catalogues stop at G = 15 and lack photometric quality/error fields. This inventory establishes data availability, not achievable calibration accuracy.
- Hold out reference stars independently of fit/clipping, inspect prediction errors and residual trends by magnitude, colour and field position, and use independent standard photometry where available to test accuracy beyond internal agreement with Gaia. Compare Night & Equipment's colour/linearity diagnostics as a consistency check, without copying its zero points or assuming the two measurement scales coincide.
- Use synthetic known zero points, colour terms, noise and non-linear inputs to check coefficient recovery, uncertainty behavior and rejection. Cover false/duplicate matches, blends, catalogue truncation, known variables, saturation, inadequate valid coverage, missing/extreme colours, narrow or degenerate reference ranges and too few references.
- Check separate filtered sequences (for example blue, green and red sequences of one field) as well as mixed/unknown filters, absent catalogue/WCS and missing quality fields. Withheld calibration must have an explicit reason while preserving the existing photometry.
- Verify the selected-aperture/main-mean convention and unchanged differential amplitudes, errors and flags. For VSX-matched variables, respect passband and epoch/phase coverage; Gaia means and historical VSX ranges are not exact predictions for the observing night.
- Check offline reopening, older caches/reports, additive CSV/schema behavior, saved provenance and uncertainty labels. Detection outputs, scores, candidates and engine readiness must be unchanged.

**Scientific references used in the review.** [Gaia DR3 photometric relationships](https://gea.esac.esa.int/archive/documentation/GDR3/Data_processing/chap_cu5pho/cu5pho_sec_photSystem/cu5pho_ssec_photRelations.html) describe the validity ranges and limitations of passband transformations. [AAVSO's guide to using its data](https://archive.aavso.org/index.php/quickstart-guide-using-aavso-data) distinguishes filtered and unfiltered observations and calibration limitations.

## F33. MPC observation export and Find_Orb

**Request (2026-11-14).** For a reviewed moving-object track (T) or faint mover (FM), generate astrometric observations for the Minor Planet Center (MPC), use Find_Orb to check them with an orbit, and present the observations and orbit in the application and the report. Support known objects and unmatched candidates; a catalogue match is not a confirmed identity. The maintainer's mockups of the window and the report section were reviewed on 2026-11-14.

**Decision (made, 2026-11-14):** "I agree with a separate window." "I agree with all you propose on the workflow table." "Both raise the JPL limit and add SkyBoT." "Agree with all the names." Submission to the MPC is left out at first, and the 80-column format is dropped in favour of ADES PSV. MP-1 photometry and the [F34](#f34-moving-object-light-curves-and-rotation-periods) light curves are implemented in the same feature.

### Agreed design

**Window.** An **Asteroids & Comets** window, opened from Main after a run and from a saved report, built like Blink and Preview Frame: it reads the frames, releases them when closed and closes on a session change. Left, the objects (tracks and faint movers, with their status); centre, the object-centred or star-centred blink and the measurements; right, identification, checks and the light curve. The steps are **Identify → Measure → Check → Export**:

| Step | Tracks (T) | Faint movers (FM) |
|---|---|---|
| Identify | Match against the known objects at the track's times, in position and motion | The same, at the fitted reference time |
| Measure | Per-frame centroids reduced against Gaia DR3; select the positions to report (by default a few spread over the arc) | Centroids in independent sub-stacks along the motion, each frame used once, marked K (stacked) |
| Check | O−C against the prediction for known objects; MPChecker; Find_Orb residuals and digest2 | The same, once the sub-stacks are measured; each sub-stack must show the object clearly |
| Export | ADES PSV, validated with the MPC test endpoint | ADES PSV with note K |

**Statuses and names.** **Known: \<name\>** when position and motion agree with a known object; **No known match** when no known object is near (the text names the catalogue limit, such as V ≤ 23 within 3′); **Check** for a track with unusual motion; **Weak** for a faint mover not clearly seen in its sub-stacks. Slow prograde motion near opposition is reported as unusual, not excluded: it is what a distant object looks like. The action is **MPC observations…**; the blink choices are **Object-centred** and **Star-centred**.

**Report.** One **Asteroids & comets** section replaces the separate known-object section: the predicted objects of the field, and every track and faint mover with its status, identification and readiness. The report shows; it does not measure. It offers an ADES download only where measured astrometry was saved, and never contains the submitter's name or contact details.

**Identification sources.** JPL SB-Ident and Horizons stay the source of the predicted positions and paths; the magnitude limit of the fetch is raised. A SkyBoT (IMCCE) cone search runs beside it, and objects it finds that JPL left out get their paths from Horizons too, so fainter objects are covered. MPChecker is the check before an unmatched object is reported; its programmatic access must be verified first.

**Station and site.** The IAU observatory code setting gives the station for export. Its MPC coordinates must agree with the configured site, and the field must be above the horizon for that site at the frames' times; otherwise the window and the report say so before any lookup is trusted.

**Astrometry.** Positions for the MPC are measured, not taken from the report's rounded values or a fitted path: per-frame plate constants fitted against Gaia DR3 stars in the frame, the catalogue actually used in `astCat`, and `rmsRA`/`rmsDec` from the centroid error and the plate-fit residuals. For known objects the O−C against the JPL prediction is shown first; it is the check that the astrometry, the clock and the site are right before anything unmatched is reported.

**Tracklet IDs.** A `trkSub` must not be reused across submissions, so it is unique per session and object (for example built from the date); check the ADES length limit. A track and a faint mover of the same object share one ID.

### Stages

1. **Identification.** Done 2026-11-14: the SkyBoT search beside JPL and a depth to V 25; the horizon check in the fetch and the report; the report's **Asteroids and comets** section with Known, Check, No known match and Not compared, and the O−C of the known objects (see the [manual](MANUAL.md#known-asteroids-and-comets)). On a test session from a survey telescope the known asteroids' mean O−C was 0.05–0.20″. Done 2026-11-15: **Check** for unusual motion, for all objects with its limits stated ("Yes let's do this check for all objects and mention any uncertainties"): motion compared with a circular main-belt orbit between 2.1 and 3.3 AU at the same place and time; an unmatched object much faster, much slower or moving well off that direction is Check, a known one keeps its name with a note. On a test session one faint mover became Check and a known near-Earth asteroid was noted as possibly near Earth. **Weak** stays in the window only ("We do not do this on the report"). Also done 2026-11-15 ("Lets do all 3"): the predictions are fetched as deep as the frames reach (their Gaia limit plus one magnitude, never shallower than the setting), the report warns when its predictions are shallower than the frames, **Compare again** in the window re-identifies a report's objects with newer predictions offline, and **Identify all** lists the known objects within 1′ of each object from JPL and SkyBoT without a magnitude limit, as MPChecker does. On a test report, a V 23.2 asteroid missed by V 23 predictions was found both ways.
2. **Track astrometry and export.** Done: the reduction against the Gaia-checked plate solution with per-observation uncertainties (`mpc.AstrometricReduction`; on a test session the three known asteroids came within 0.07–0.17″ RMS of their JPL predictions), ADES PSV writing and its checks, and the station lookup with the code-against-site check. Also done: the **Asteroids & Comets** window (objects with statuses, object- and star-centred blink, observations with selection and straight-line residuals, MPC details kept in the settings, station check, ADES PSV preview, copy and save). Done 2026-11-15 ("Both"): **Check schema** against the ADES submission schema, fetched from the IAU's ADES repository on first use (not shipped: the repository states no licence), and **Test with the MPC…** to the MPC's test service after the user confirms, with an e-mail address kept in the settings; one test export was received there without complaint.
3. **Find_Orb and digest2.** Decided 2026-11-14: Find_Orb online, a local program optional; digest2 left out ("Leave digest2 out"). Findings: the online form posts to `https://www.projectpluto.com/cgi-bin/fo/fo_serve.cgi` (multipart; `TextArea` or `upfile`, `file_no=2` for JSON elements and residuals), but two scripted requests with six test positions both returned another user's stale result (object X89330, February 2026), so the service cannot be used automatically. Done: a local Find_Orb (`fo64.exe` with the console Find_Orb, GPL-2.0) run from its own folder on the selected observations, its `total.json` read only when the residual times match the observations sent, and the orbit drawn from above the ecliptic with the elements ± 1σ; without it, the observations are copied for the online page. Open: digest2 needs a local program (C or the PyPI package) and has no online service.
4. **Faint-mover astrometry.** Done 2026-11-14: JTransient's `SubStackAstrometry` (three independent sub-stacks, median-subtracted, windowed centroids, clear at SNR 5 within 2 FWHM of the path), the window's **Measure in sub-stacks**, observations noted K, and **Weak** blocking export. On a test session one faint mover gave three clear sub-stacks (SNR 26–32). Still open: Weak in the report itself, which would need the measurement at report time.
5. **Photometry and light curves.** Done 2026-11-14: JTransient's moving-object photometry (MP-1, see its [ALGORITHM](../JTransient/ALGORITHM.md#166-forced-aperture-photometry)): an aperture of 1.5 FWHM with a sky annulus from 3 to 5 FWHM on the frames' median-subtracted cut-outs, comparison-star offsets, a per-frame saturation level and the shape check; the window's **Light curve** tab with summary, plot and CSV (see the [manual](MANUAL.md#reporting-to-the-minor-planet-center)). On a test session the shape check flagged 5 of about 260 measurements, each 0.2 to 2 mag off its neighbours. Done 2026-11-15: the light curves of every track and faint mover in the report, from the saved catalogue only ("not download deeper Gaia stars in the report"); bins of 2 and 4 frames; comparison stars chosen by measurement, a check after the catalogue fetch that warns with fewer than 10 usable ones, and a fetch of Gaia stars to *G* 20 in the window when the saved ones fall short. The period search waits for multi-night support, which orbits need too ("Wait for multi night support"). Done 2026-11-15: objects linked across nights, kept beside both reports; orbits fitted to all linked nights beside this night alone; an unidentified object's nights exported in one tracklet under its first night's ID (see the [manual](MANUAL.md#objects-seen-on-more-than-one-night)). The period search is still open: it needs the nights' magnitudes on one scale, corrected for distance and phase.

### Reference: formats and required observations

MPC prefers the Astrometric Data Exchange Standard (ADES); PSV is the format exported. Validate against the [submission schema](https://github.com/IAU-ADES/ADES-Master/blob/master/xsd/submit.xsd) and the MPC test endpoint: general ADES validity alone does not mean a file is acceptable. [MPC ADES documentation](https://docs.minorplanetcenter.net/mpc-ops-docs/observations/ades-format/)

| Information | Source and checks |
|---|---|
| Object identity | `permID`/`provID` for a reviewed known object, or a unique `trkSub` for an unmatched one. Never invent a designation or claim a discovery. |
| Observation time | `obsTime` in UTC at the exposure midpoint, with the frame, exposure and clock provenance. A report's trial clock offset is diagnostic only. |
| Sky position | Measured topocentric RA/Dec (ICRF) in decimal degrees from the Gaia reduction. Pointing hints and predicted ephemerides are not observations. |
| Observing location | The acquisition station's code (`stn`). Archive data uses its acquisition site. Never substitute the geocentre (500) or an assumed height. |
| Reduction metadata | `mode`, `astCat`, `rmsRA`, `rmsDec`, `exp` from the actual reduction. |
| Submission context | Observatory, submitter, observers, measurer and telescope, entered in the export; contact details only where the MPC asks for them. |
| Photometry | Optional: a calibrated magnitude with its band only; relative light-curve magnitudes and predicted magnitudes are not reported. |

MPC asks for at least three observations per object per night, spread over about an hour, and observations on more nights for a designation; show counts, nights and arc, and detect duplicates. For stacked observations the MPC requires independent stacks ("an image cannot be used in more than one stack") and warns against submitting marginal detections. [MPC reporting guidance](https://docs.minorplanetcenter.net/mpc-ops-docs/astrometry/reporting-observations/)

**Find_Orb.** [Online Find_Orb](https://www.projectpluto.com/fo.htm) accepts ADES and can return JSON with elements, residuals and ephemerides. Treat it as an integration to verify with fixtures, not a stable REST API. Short single-night arcs admit very different orbits: present a fit as preliminary, distinguish too few constraints from a service failure, and infer no impact risk or long-term ephemeris from a nominal fit. [Find_Orb](https://www.projectpluto.com/find_orb.htm)

**Ownership and outputs.** Measurements belong in JTransient; WCS, the Gaia reduction, export and the online services in SpacePixels. Save a versioned observation set (frames or sub-stacks, measurements, timing, WCS and site provenance, review state) beside the report; network work runs on workers, and a failed or cancelled lookup leaves the run and the report intact. The station, submitter and contact details leave the machine only in an export or a lookup the user starts.

## F34. Moving-object light curves and rotation periods

**Request (2026-11-14).** Draw a brightness-versus-time curve for moving-object tracks and faint movers in the report, with the same review available in the desktop application. Investigate measurements suitable for asteroid rotation-period analysis. A light curve can constrain rotation through changing projected shape/albedo; sky-plane motion is a different measurement, and a light curve does not establish the orbital period.

**Decision (made, 2026-11-14):** "Let's make MP-1 part of the feature implementation." The light curves are built in the [F33](#f33-mpc-observation-export-and-find_orb) Asteroids & Comets window and report section, as its stage 5, from JTransient's MP-1 aperture photometry. A light curve, its amplitude or a magnitude difference is never drawn from detection footprint flux: the footprint follows the seeing and the threshold, so its changes are not the object's.

**Measurement proposal (simplified 2026-11-14).** Use the standard aperture photometry of JTransient's MP-1 (implemented, see its [ALGORITHM](../JTransient/ALGORITHM.md#166-forced-aperture-photometry)): begin with an object-aperture radius of 1.5 x stellar FWHM and a sky annulus from 3 to 5 x FWHM, reusing existing photometry helpers. Follow the moving position on original linear pixels, subtract local sky and normalize by exposure duration. Reuse comparison-star correction when available, otherwise label the curve uncorrected. Retain faint/negative flux and flag contamination or significant trailing. Advanced PSF/trail modelling is outside the initial scope. Neither threshold-footprint `totalFlux` nor processed faint-search scores are suitable light-curve measurements. This feature must work independently of enabling variable-star candidate detection.

**Report and desktop presentation.** Add a compact **Light curve** below each eligible T/FM animation, with exposure-midpoint time in UTC/elapsed minutes and relative flux, error bars, quality flags and hover links to source frames. Offer relative magnitude for valid positive signals, retaining the flux view for faint sources. Label corrected versus uncorrected curves and approximate errors. Provide a measurement table and CSV with time, exposure, position, measured/predicted-position provenance, flux/error, correction, flags and optional relative magnitude. This requires no WCS or external catalogue for relative photometry. Absolute magnitudes need their own validated calibration, not simply a Gaia label or an assumed asteroid colour.

For faint targets offer optional non-overlapping time bins with membership and effective time shown, while keeping per-exposure measurements available. Binning improves precision at the expense of time resolution and can hide a fast rotation. Do not replace missing measurements with zero or select only positive/detected frames. Reuse the existing report chart infrastructure; save enough versioned data for headless, iterative and offline reports, independent of bounded animation/review samples.

**Rotation-period investigation.** Offer an optional period search after usable curves exist: an error-weighted floating-mean search and low-order Fourier models, followed by phase-folded curves for the strongest competing periods. Asteroids often have double-peaked rotational light curves, so compare half/double-period alternatives and daily/cadence aliases instead of automatically labelling the strongest sinusoidal period as rotation. Display the periodogram, candidate periods, amplitude, phase coverage, observed span and exposure/bin widths; distinguish a tentative synodic rotation period from a uniquely measured value. The [MOA-II asteroid study](https://ntrs.nasa.gov/api/citations/20230003067/downloads/stac674.pdf) illustrates Fourier/period analysis and double-peak checking. A low periodogram false-alarm probability does not select the correct alias. [Astropy's periodogram guidance](https://docs.astropy.org/en/stable/timeseries/lombscargle.html)

A short trend may remain useful even when no period is supported. Do not force a result from a fraction of a cycle or detrend away a slow rotation. For combined nights, preserve passbands and calibration offsets, establish the target identity, and account for changing distance/phase geometry and light travel time when ephemerides support them. Keep observed UTC times intact for F33 exports; any emission-time correction is a separate analysis coordinate. [PTF rotation and phase-function study](https://arxiv.org/abs/1504.04041)

**Acceptance and staging.** Begin with MP-1's simple aperture/annulus checks and a useful relative light curve, then consider period estimation separately. Period tests need single/double peaks, irregular cadence, daily aliases, partial cycles, long exposures/bins and multi-night offsets. Establish period-quality limits from those checks rather than a universal frame count. Preserve detection results and document added time/memory cost.

## F35. Raw colour frames in the viewers

**Remaining from the Bayer-metadata request (2026-11-24).** The rest of the request is implemented; see the [manual](MANUAL.md#preparing-an-observing-session). That covers the `BAYERPAT` and `ROWORDER` keywords, the Seestar presets, the import question, the API and command-line refusal, Export stretched copies, and the prepared frames' provenance. The maintainer left one part for later: showing raw colour frames in colour in the viewers (Preview Frame, Blink, Show in Preview). Today a raw frame imported as monochrome shows as a grey mosaic there.

**Open points.**
- Whether **Align with Siril** should be offered in the raw colour question itself.
- Whether the command line needs a way to accept a monochrome sequence that wrongly carries `BAYERPAT`. None is planned. SpacePixels' own monochrome copies of colour images no longer carry the card.
- The S30, S50 and S50 Pro row order has not been checked on raw frames. Check it with the green-pair test in [preparation integrations](docs/features/preparation-integrations.md) when frames are available.

## F37. Data-quality masks and a session exclusion mask

**Decision (made, 2026-11-30):** "I agree with the F37 comments. excellent. Lets go ahead." The first version is implemented: DECam Community Pipeline masks become derived excluded areas at import (chip-edge band plus 8 px, saturated stars and bleed trails widened by the FWHM, joined over all frames, interior bad pixels and changing values not used), placed by the registration Siril preparation records or by the sky solutions. See the [manual](MANUAL.md#excluded-areas).

**Remaining.**
- Downloading the masks: at first the user downloads them; a download could come with the [F04](#f04-command-line-for-asteroid-searches-by-ai-agents) command line.
- Other mask formats (other pipelines, plain FITS masks with documented values).

## F38. Agent board: the agent shows results and the user reviews them

**Request (2026-11-30).** "I want to have SpacePixels integrated with you (or any Agent in a way) ... what would be interesting is perhaps a way for you to share information back to the user through SpacePixels." "I was even thinking of a new screen where you can show images you generate, or even blink parts of images of a session or different sessions."

**Decision (made, 2026-11-30):** no MCP server for now: "Do we really need an Mcp server? With the cli and it's description you seem to be able to operate just fine." The command line ([F04](#f04-command-line-for-asteroid-searches-by-ai-agents), [CLI.md](CLI.md)) stays the interface for agents. Step 1 below was recommended and agreed ("Agreed").

**Why.** An agent searching many sessions produces candidates faster than a person can check them one picture at a time in a chat. The board lets the agent put its evidence in front of the user in SpacePixels, with real blinks, and the user's verdicts go back to the agent: the agent shows, the user judges, the agent reads the judgement and continues (settings, recovery, MPC export).

### Step 1: a file-based board with blinks and review marks (implemented 2026-12-01)

- **Board file.** The agent writes `boards/<name>.board.json` in the workspace: a title and a list of panels. Each panel has an id, a title and the agent's note, and one of:
  - **picture**: a PNG or JPEG the agent made (a plot, a sheet of stamps, an annotated frame);
  - **blink**: a list of cut-outs, each a session, frame, centre (x, y) and size, with an optional label. SpacePixels cuts them from the frames itself, with one fixed, documented stretch, and blinks them. Placed where an orbit predicts the object (positions from `coverage` and `orbit`), the cut-outs give a blink that follows the object across sessions and nights: a real object stays in the centre while the stars move.
- **Board window.** Opened from the menu; shows a board's panels as a list, a picture or blink per panel with its note; reloads when the file changes, so panels appear while the agent works.
- **Review marks.** On each panel the user chooses real, artefact or unsure, and can add a comment. Marks are saved in a separate file beside the board (`<name>.review.json`), so the agent never overwrites the user's marks and the user never changes the agent's panels. The agent reads them back.
- **Documentation.** The board and review formats are documented in [CLI.md](CLI.md), so any agent can write and read them.
- **Acceptance.** The agent builds a board of the candidates of its archive search of 2026-11-30, the user reviews them in the window, and the agent reads the marks.

**Starting point (decided, 2026-11-30).** "Please add this clarification to F38." In step 1 the conversation with the agent stays in the agent's own terminal or app; SpacePixels is where the agent shows its results and where the user gives verdicts. No session needs to be imported or open:

1. The user asks the agent (for example "check the 2024 candidates").
2. The agent works through the command line on the workspace.
3. The agent writes a board into the workspace's `boards/` folder and says it is ready.
4. The user opens it in SpacePixels from a menu item (for example **Agent → Open board…**), with nothing else open; a list of recently opened boards saves browsing. The board names the session folder and frame of each cut-out, and SpacePixels reads those frames directly, also for sessions never opened in the window.
5. The user marks the panels; the marks are saved beside the board.
6. The user tells the agent, which reads the marks and continues.

A board is a file, so it can also sit in any folder, for example beside a session opened in the window. SpacePixels does not wake the agent in step 1: the agent reads the marks when the user tells it to. Opening the board from the agent's side is the later **show** step, and asking the agent from inside SpacePixels the later assistant.

### Step 2: a clearer board (decided 2026-12-06, implemented 2026-12-07)

**Request (2026-12-06).** A blink that plays by itself is confusing; stretch controls should be dragged, not typed; the text under a cut-out did not wrap; and each panel should say at once which detection is the original, where the object was also detected, what the joint orbit rests on, what happened in the other sessions, and what each cut-out shows and asks of the user.

**Decisions (made, 2026-12-06).**

- **No animation.** The user steps through the cut-outs (◀ ▶, Left and Right); the board file's `frameMillis` is no longer used.
- **Overview first.** A blink opens as an overview of all its cut-outs, grouped by session under a heading with the session's status. Clicking a cut-out, or Left or Right, shows it alone; **Show overview**, at the top below the panel's text, goes back. A click places the object only on a cut-out shown alone.
- **Zoom.** A cut-out shown alone zooms with the mouse wheel (around the pointer), −, + and **Fit**, by whole factors so pixels stay square, and is moved by dragging.
- **Sliders** for the black and white points and the asinh strength, each with its value beside it.
- **A status and a question for each cut-out:** original detection, also detected, found by search, possibly found, not found, or prediction, with what to look at and what to do, in wrapping text.
- **A structured summary for each panel** instead of the generated paragraph: the original detection, the detections linked to it, the joint orbit and what it is fitted to, and one line for each other session with its result. The board file gets the facts as optional fields (the orbit and each session's result) and the window writes the words.
- **No cut-outs where the prediction cannot point anywhere.** Up to 57" of uncertainty a session is searched; up to what the largest cut-out holds it is shown as a prediction to look at; beyond that it gets no cut-out and is listed as too uncertain. `coverage` says the same for each session.
- **Order:** the window first (it helps existing boards at once), then the fields, the command and the migration of existing boards.

**Implemented (2026-12-07)**, as decided; [MANUAL](MANUAL.md#7-other-tools) and [CLI.md](CLI.md#agent-boards) describe it. On the way: the cut-outs aimed at a frame's corner were predictions that came out as no number, which passed every "inside the frame" check; such frames are now on no path. Older boards keep working: the window derives the statuses and the summary from the cut-outs, and hides predictions that could be anywhere.

### Later steps (proposed, not decided)

- **Show from the agent.** A command (`spacepixels-cli show ...`) that brings the running SpacePixels to a board panel, a session or an object, through a small local connection.
- **Blinks defined by an orbit.** A panel naming objects (`session/report#id`), from which SpacePixels predicts the positions itself, instead of the agent listing them.
- **Agent notes on objects.** The agent's verdicts and reasons shown in Asteroids & Comets and as markers in Preview and Blink, with a review queue ordered by the agent's confidence; saved beside the report with their source, as later identifications are.
- **An assistant inside SpacePixels.** A panel to ask an agent about the open session, using the command line. Only after the steps above show what is useful.

### Principles

- SpacePixels' own results stay the source of truth: the agent adds suggestions with their source and date, and changes nothing without the user.
- Everything is plain files in the workspace: it works offline, can be reviewed, and nothing is hidden.
- Privacy as elsewhere: no site coordinates or personal details leave the computer through the agent.

**Implemented (2026-12-01).** The maintainer asked for step 1 once identify was finished, with "any additional functionality if you think it is useful / necessary now". Built as specified, with these choices for the questions that were open:

- **Where the Board window lives.** Its own window, opened from **Agent ▾** beside **Help ▾** at the right of the main window's tab bar, with the recent boards (Java preference `gui/agent.recentBoards`). A board already open is brought to the front.
- **Stretch, sizes, scales.** One fixed stretch per cut-out, from 2σ below to 8σ above its median, shared with `stamps` (`board.Cutouts`). Cut-outs are 16 to 512 px, 64 by default, and enlarged by whole factors on screen. Nothing is resampled: frames of different scales show different sky areas.
- **Marks.** Real, artefact or unsure, plus a comment ("follow up" goes in the comment). A mark records the panel's title and fingerprint, so a panel the agent changed afterwards shows its mark as out of date. A mark stays when its panel is removed.

Added because they make the review practical:

- **`spacepixels-cli board`.** It adds a blink that follows objects along their joint orbit, through every session the orbit crosses, detected or not. It uses the same per-frame prediction as `coverage` and `recover`. An uncertain prediction gets a larger cut-out of its own. `board` also adds picture panels, and it reads the board back with the marks and with what cannot be shown.
- **Keys for a long review.** 1, 2 and 3 mark, 0 clears, N goes to the next unmarked panel, Up and Down change panel, Left and Right step, and Space plays.
- **Side by side.** Shows every cut-out of a blink at once. Centre ticks point at the prediction and leave the object itself clear.

Formats: [CLI.md, Agent boards](CLI.md#agent-boards). Tests: `BoardTest`, `SpacePixelsCliTest.boardPanelsAndMarksAreReadBack`, `BoardMechanicsTest`.

## F40. Sessions with changing transparency and seeing

**Request (2026-12-02).** On two cloudy test nights: "There is a big issue with the transparency change not only in slow movers, but also in moving object tracks, as due to the detection settings, it detects the moving object only in the brightest frames. Overall this is not a good dataset, but it is a good opportunity to see what we can improve on SpacePixels." "This affects also the animations on the report, some of the frames are completely black due to the transparency change." For the seeing: "Maybe the solution is to create the star mask from the frames with the largest FWHM?"

**What is already done.** The faint-mover search allows for clouds when the frames' transparency varies enough (JTransient's [faint-mover search](../JTransient/ALGORITHM.md#21-experimental-faint-mover-search)), quality control reports frames that lost more than 1 mag of starlight in the report's [Transparency Check](MANUAL.md#transparency-check), and `recover` uses the same preparation. The rest of the pipeline treats every frame alike.

**Measured on those nights.** The frames showed 7 % to 100 % of the clearest frames' starlight; quality control flagged 24 of 82 frames on the first night and 44 of 118 on the second. On the second night the star width also changed from 7–11 px over the first half of the night to 5.5 px at the end. After the cloud correction, 99 of the 151 faint-mover candidates left that night lie within 20 px of a bright star (4 % of random places do): the stars' wings change with the seeing and reach past the star mask, which is made from the median stack.

**Proposals (not decided):**

1. **Tracks through cloud.** The single-frame detection uses one threshold for every frame, so a moving object is found only in the clear frames, and its track has gaps or splits. Options: scale each frame's detection threshold, or the linker's expectations, by the frame's transparency; or, once a track is found in the clear frames, measure it along its path in the cloudy ones (forced photometry, as the faint-mover sub-stacks do) and add those positions with a flag. The report should say which frames of a track were cloudy.
2. **Report animations (implemented 2026-12-07).** The maintainer also noted (2026-12-07) that on nights with changing transparency and background the animations of moving objects, anomalies and streaks change brightness from frame to frame. Every animation used one stretch for all its frames, so a frame with brighter sky turned grey and one with darker sky or cloud turned black. Now **Even Out Animation Frames** (Report settings, on by default) shows each frame's crop against its own sky and brightens a frame that lost starlight by its Transparency Check loss, at most ×4 (1.5 mag); all frames then share one stretch, so real brightness changes stay visible, and frames brightened ×1.5 or more are labelled. It applies to every report animation and comparison, the faint-mover review viewer included, and changes no measurement. On one of the two cloudy test nights (85 frames, losses up to 1.9 mag) the track and anomaly animations no longer jump between black and grey; `report-data.json` was unchanged. Per-frame stretching was rejected: it makes noise in empty or cloudy frames look like signal, makes stars pulse and hides real changes such as an anomaly's flash. The Asteroids & Comets window has the same evening-out as an **Even out frames** checkbox beside its Stretch controls, off by default at the maintainer's request (2026-12-07), with one stretch made from all the object's evened frames. Still open: the main window's report-findings blink does not even out its frames.
3. **Star mask for changing seeing.** The maintainer's idea: when the seeing changes a lot during the session, make the faint-mover star mask from the frames with the widest stars, or grow it by the difference between the widest and the median star width. Test on the second cloudy night (151 candidates) and on the reference sessions; it costs one mask per run but masks more area near bright stars, so apply it only when the seeing varies.
4. **A warning before the run.** Show the Transparency Check in the main window after quality control, as the Registration chip does, so a cloudy session is noticed before detection.

## F45. Faster and more resilient solar-system predictions

**Request (2026-12-03).** Improve the speed, reliability and offline capability of known asteroid and comet lookups and ephemerides. Unlike the ESA Gaia Archive (which offers registered Cosmos accounts), NASA JPL Solar System Dynamics (SSD) services have no user registration tier, API key system or priority queue. Every external client shares the same public pool, so gains have to come from how the client is built, from caching and from coping with service failures.

**JPL's Fair Use Policy** (on the [SSD API home page](https://ssd-api.jpl.nasa.gov/), checked 2026-12-03; the individual API pages do not repeat it):

- "You agree to submit *only* one API request at a time (no simultaneous requests)."
- "Applications making automated connections must provide a valid, application-specific User-Agent request header that includes correct product name, version, and contact information."
- "Automated processes must not make unnecessarily frequent, repetitive, or redundant requests. Where practical, applications should cache and reuse results rather than repeatedly requesting unchanged or predictably changing data."
- "You agree to configure automated processes to appropriately handle errors, rate limits, and service unavailability, including by backing off or reducing request rates rather than repeatedly retrying failed requests."
- "JPL may rate-limit, throttle, or block access that places an unreasonable load on the service or is inconsistent with this Fair Use Policy."

The pages document no HTTP 429 or `Retry-After`. SB-Ident's response codes include 503, which they explain as temporary overload or maintenance, "which will likely be alleviated after some delay". IMCCE SkyBoT's `-from` parameter is "the name of the caller application" (a short string without spaces). SkyBoT's conesearch documentation describes `-observer` as an observatory or location code, default `500` (geocentre). It does not say that geographic coordinates are accepted.

**Current state.** SpacePixels already follows several of the usual client-side practices:

- Field searches use box queries via JPL `sb_ident.api` (main field plus a 5° near-Earth-object sweep), merged with IMCCE SkyBoT (`ssp.imcce.fr/webservices/skybot/api/conesearch.php`).
- JPL Horizons (`horizons.api`) is asked once per crossing object, not once per frame. It uses `START_TIME`/`STOP_TIME`/`STEP_SIZE` (10 min normal, 2 min fast) over the session span plus ±14 h for the clock review, with cubic Lagrange interpolation to each frame's exposure midpoint.
- SpacePixels has its own BSD-licensed astrodynamics (`EarthEphemeris`, `OrbitGeometry`, `OrbitDetermination` with RK4 N-body integration, `RecoveryEphemeris` with light-time and IAU H–G magnitudes). It also has a conditional-refresh cache for bulk catalogues (`MpcItfCatalog`).
- `SolarSystemClient` sends its requests one after another, so it alone never sends two at once.

**Bottlenecks and gaps** (checked against the code, 2026-12-03):

1. **A failed JPL field search ends the whole fetch.** When `sb_ident.api` fails (HTTP 500/400, or the 5-minute timeout, up to 10 minutes with one retry), [SolarSystemClient](src/main/java/eu/startales/spacepixels/solarsystem/SolarSystemClient.java#L273-L286) records the failure and returns without asking SkyBoT or Horizons. This is deliberate ("Without the main search the result would be incomplete"). For a search for new objects, incomplete predictions turn known objects into "no known match", the route to a false discovery. On 2026-12-03 it left two test sessions with no predictions at all: one HTTP 500 and one 300 s timeout. SkyBoT fails too: on another test session the same day, it "answered without a list of objects" while JPL worked.
2. **The JPL field searches dominate the time, not Horizons.** `identify` over 17 test sessions on 2026-12-03 took about 90 minutes, 5–17 minutes per session. Each session asked Horizons for only 0–10 objects: one took about 17 minutes with 3 Horizons requests. The time went into `sb_ident`: the field search and the 5° near-Earth-object sweep without a magnitude limit (**Identify all**, [KnownObjectIdentification](src/main/java/eu/startales/spacepixels/mpc/KnownObjectIdentification.java#L102-L120)), plus any silent timeout and retry. The log does not show which of the two searches is slow, because the fetch steps record no elapsed time.
3. **Neighbouring sessions repeat the same searches.** Sessions from the same night and exposures, such as the 8 CCDs of one mosaic exposure in the test data, each send their own `sb_ident` searches for adjacent fields. Their Horizons requests are often for the same bodies. A run over all of a mosaic's CCDs, about 60 for a large survey camera, would repeat them 60 times. The Fair Use Policy asks clients to cache and reuse results.
4. **Horizons requests have no retry.** [askHorizons](src/main/java/eu/startales/spacepixels/solarsystem/SolarSystemClient.java#L548-L560) keeps the field search's straight-line motion for an object whose request fails, with no wait and second try. The field search (`loadField`) retries after HTTP errors and once after a timeout.
5. **The User-Agent does not meet the Fair Use Policy.** It needs the product name, version and contact information. SpacePixels sends `SpacePixels` (`SolarSystemClient`, `SkyCatalogueClient`, `MpcItfCatalog`, `AdesValidation`, `MpcTestSubmission`), `SpacePixels-ReportLookupProxy/1.0` (`ReportLookupUpstreamClient`) or `SpacePixels/<version>` (`ApplicationWindow`'s release check). None has a version and contact together.
6. **Several JPL callers can overlap.** `SolarSystemClient` alone is sequential. Requests from the HTML report's lookup proxy (`ReportLookupProxyServer`, a cached thread pool), a station check during a fetch, or a second SpacePixels process (the GUI and a CLI batch) can still reach JPL at the same time.

**Evaluated and rejected approaches:**

- **Concurrent JPL requests (`Semaphore(2)` / `Semaphore(3)`):** against the Fair Use Policy ("only one API request at a time"), and they risk throttling or blocking.
- **Switching Horizons to `TLIST` / `horizons_file.api`:** Horizons still accepts only one target `COMMAND` per request. SpacePixels already fetches one multi-epoch table per object, so `TLIST` saves no requests and complicates the ±14 h clock-offset interpolation.
- **Orekit or JPARSEC:** JPARSEC is GPL, which is incompatible with SpacePixels' BSD 2-Clause licence. Orekit brings heavy dependencies and external data packs, conflicts with the lean runtime JAR set checked in `build.gradle`, and duplicates SpacePixels' own astrodynamics.
- **Using the JPL Horizons `EMAIL_ADDR` parameter:** it is optional and would send the user's address with every request. The User-Agent's contact information is enough.

### Proposals

**Order:** Stage 1, measure again, then Stage 2, Stage 3 and Stage 4. Stage 4 is a larger feature and is deferred.

**Stage 1 implemented (2026-12-03).** The maintainer agreed the stage ("Sounds good, please go ahead as you propose"), with the repository URL as the contact. Where it now lives:

- `HttpIdentity` holds the User-Agent and the shared client.
- `JplRequestGate` covers the known-object fetch, Identify all and the report's JPL lookups.
- Horizons asks again after HTTP 429/5xx, waiting 5 s and then 20 s, or JPL's `Retry-After` up to 2 min. After five objects in a row fail for the service's sake, the rest are not asked, and a row and a problem say so.
- The report's JPL lookup asks once more after 5 s, or after `Retry-After` up to 30 s.
- `FetchStep.elapsedMillis` is shown in the fetch summary and written to `solar_system.json` and the sky catalogue. In the CLI JSON it is `solarSystemSeconds` and `skyCatalogueSeconds` (solve) and `fetchSeconds` (identify).
- The rules are in [DEVELOPER.md](DEVELOPER.md#design-patterns-in-use) under "Online services".

The `identify` measurement over the test sessions, with step times, is still to be repeated.

**Also done (2026-12-05, with the CLI review).** `identify` asks JPL and SkyBoT once per session for all its reports, and Identify all, in the window and the CLI, keeps the Horizons positions the session's predictions already hold for the same site and span instead of asking again. The field searches are always asked again. The cross-session Horizons cache of stage 3 is still open.

2. **Stage 2: SkyBoT as the fallback, with partial predictions marked.**
   - **When JPL's field search fails, ask SkyBoT, and still refine its objects with Horizons.** This gives nearly the full result: only the 5° near-Earth-object sweep is lost. The reverse also holds: when SkyBoT fails, JPL's result is kept as now.
   - **Mark such predictions as partial** in `fetchSteps`, `problems`, `source` and the session's predictions file, and name what is missing: the near-Earth-object sweep, or JPL's or SkyBoT's list. `identify`, `objects`, the report and the agent board must respect it. No object of such a session is classed as new on that basis. The next `solve` or `identify` asks the failed service again.
   - SkyBoT can run at the same time as `sb_ident`, since they are different hosts and organisations, with one request in flight per host. The gain is small, because SkyBoT answers in seconds. The fallback is the important part.
   - Check live whether SkyBoT accepts geographic coordinates for `-observer`; its documentation describes only location codes. Until then, sites without an IAU code keep the geocentre fallback for SkyBoT.
   - Evaluate SkyBoT's `Err (arcsec)` field (a 1σ uncertainty from ASTORB, unlike Horizons' 3σ) for diagnostics, or as a conservative tolerance when Horizons is unavailable. Never mix 1σ and 3σ in the report.
3. **Stage 3: share and reuse results.**
   - **Group sessions of the same night (first).** In a workspace run (`solve`, `identify`), sessions with overlapping times whose fields lie close together, such as the CCDs of one mosaic exposure, share one `sb_ident` search over their combined footprint. Each session keeps the objects that cross its own field. For the 8-CCD test sessions that is 8 times fewer field searches; for an all-CCD night, about 60 times fewer.
   - **Horizons cache across sessions,** keyed by designation, observer and time window, so neighbouring sessions and repeated runs reuse paths already fetched. It belongs in the user cache directory, with an expiry. A newly fitted orbit changes a path, so a cached path should carry the solution date Horizons reported.
   - **Tighter search areas for Identify all:** when only a few findings are checked in a wide field, search a box around them, or around clusters of them, instead of the whole frame without a magnitude limit. The margin must still allow for poorly known objects, which can be arcminutes off their predictions. `identify` adds what it finds to the session's predictions, so a smaller area changes that file. Document that.
   - **Optional deferred Horizons mode:** first refine only fast or bright objects and objects near findings, and leave the rest of the up to 300 bodies for full field overlays or deep inventories.
4. **Stage 4 (deferred): a local orbital-elements engine.**
   - Download and cache daily bulk orbital elements (`MPCORB.DAT.gz` plus comet elements, or JPL `ELEMENTS.NUMBR`/`UNNUM`/`COMET`), using the `MpcItfCatalog` pattern (`If-Modified-Since`, atomic staging). An optional compact binary index would load about 1.4 million records in tens to hundreds of milliseconds.
   - Screen the catalogue with two-body propagation over a generous sky box, then refine the candidates near the field with `OrbitDetermination`'s N-body integration and `RecoveryEphemeris` (parallax, light-time, H–G magnitudes), with no new dependencies.
   - **Not only near the catalogue's epoch.** Two-body motion alone drifts by arcminutes over years for main-belt asteroids and by degrees for near-Earth objects. Integrating with the planets back a few years is accurate to arcseconds for well-observed orbits, so archive sessions can be covered once this is measured. MPC's uncertainty parameter `U` can give a coarse tolerance. Local-only predictions have no formal 3σ uncertainty: they are marked as such, the Clock check is disabled, and JPL and SkyBoT stay authoritative for O−C checks.

**Verification.**

- Unit tests with local mock HTTP servers for:
  - the shared User-Agent on every client;
  - one JPL request at a time;
  - Horizons retries and backoff;
  - the SkyBoT fallback and its partial marking, including that a partial session never yields a new object;
  - grouped field searches returning the same per-session objects as separate searches;
  - Horizons cache hits and expiry;
  - the tighter Identify all areas.
- Live checks of SkyBoT's `-observer` coordinates and `Err` field before relying on them.
- A multi-session test workspace as the speed benchmark: `identify` over all sessions before and after Stages 1 and 3, with elapsed time per step.
- For Stage 4: scan time and peak memory on the full catalogue, and positions and magnitudes compared with Horizons on a current session and on a multi-year archive session.

**Open questions:**

- Whether the SkyBoT fallback is automatic (recorded in `problems` and `fetchSteps`), as proposed, or a policy, and whether a "SkyBoT first" fast mode is wanted.
- How close in time and on the sky sessions must be to share a field search.
- For Stage 4, MPC or JPL elements, and the epoch gap beyond which local predictions defer to SkyBoT and JPL.

## F51. Support Gaia DR4 alongside DR3

**Request (2026-12-07).** Let users choose Gaia DR4 when fetching a session's sky catalogue, with Gaia DR3 as the initial default. Use the chosen release for overlays, the plate correction, field-depth estimates and catalogue-based photometry. Keep saved DR3 sessions usable without a new fetch.

### Restore the Heidelberg DR3 route

SpacePixels explicitly asks for `gaiadr3.gaia_source` in both the main star query and the field-depth queries. ARI Heidelberg moved older releases to a separate TAP service when it put DR4 online on 2026-12-02. Its existing `/tap/sync` endpoint serves DR4 and rejects the DR3 table with HTTP 400. The reported fetch recovered through VizieR Harvard. ESA's timeout was a separate service failure.

Point SpacePixels' Heidelberg DR3 requests to `https://gaia.ari.uni-heidelberg.de/dr3_tap/sync` and keep the existing DR3 ADQL and CSV parsing. Live one-row probes verified the corrected route with both SpacePixels query shapes. The DR4 probe returned a row only after explicitly selecting `gaiadr4.gaia_source` on Heidelberg's DR4 endpoint. [ARI release notice](https://gaia.ari.uni-heidelberg.de/news.html) · [ARI DR3 TAP](https://gaia.ari.uni-heidelberg.de/dr3_tap.html) · [Current SpacePixels endpoint](src/main/java/eu/startales/spacepixels/skycatalog/SkyCatalogueClient.java#L94)

### Gaia endpoints by release

The 2026-12-07 audit used small anonymous queries to check the URL, table and response format. The main catalogue and field-depth queries should use the same release routing. [Configured services](src/main/java/eu/startales/spacepixels/skycatalog/SkyCatalogueClient.java#L81)

| Provider | DR3 | DR4 |
|---|---|---|
| ESA Gaia Archive | Keep `https://gea.esac.esa.int/tap-server/tap/sync` with `gaiadr3.gaia_source`. A bounded request returned the expected CSV. | Use the same URL with `gaiadr4.gaia_source`. ESA documents both releases on this archive. DR4 probes reached the service and received HTTP 503 because the synchronous queue was full. Reuse the existing ESA login for either release. [ESA archive documentation](https://gea.esac.esa.int/archive/documentation/GDR4/index.html) · [TAP service description](https://arxiv.org/abs/2612.02808) |
| ARI Heidelberg | Change the URL to `https://gaia.ari.uni-heidelberg.de/dr3_tap/sync` with `gaiadr3.gaia_source`. The query returned the expected CSV. | Use `https://gaia.ari.uni-heidelberg.de/tap/sync` with `gaiadr4.gaia_source`. The query returned the expected CSV and epoch 2017.5. [ARI release notice](https://gaia.ari.uni-heidelberg.de/news.html) |
| CDS Strasbourg VizieR TAP | Keep `https://tapvizier.cds.unistra.fr/TAPVizieR/tap/sync` with `"I/355/gaiadr3"`. The probe timed out during the documented Strasbourg service disruption. Fall back to the working same-release providers. | Use the VizieR routes for DR3 only in the initial implementation. Add DR4 when a VizieR table and column mapping are verified. [CDS service status](https://cdsweb.u-strasbg.fr/) · [VizieR DR3 catalogue](https://cdsarc.cds.unistra.fr/viz-bin/cat/I/355) |
| CfA Harvard and IDIA VizieR cone mirrors | Keep `https://vizier.cfa.harvard.edu/viz-bin/votable` and `https://vizier.idia.ac.za/viz-bin/votable` with `-source=I/355/gaiadr3`. Both returned VOTables with the expected DR3 fields. | Reserve these routes for DR3 until DR4 is verified through the mirror responses. [CDS mirror list](https://cdsweb.u-strasbg.fr/#vizier) |
| Gaia@AIP, possible additional provider | The published TAP service is `https://gaia.aip.de/tap/sync` and hosts DR3. The probe returned HTTP 502. | The same service documents the full DR4 catalogue. The DR4 probe also returned HTTP 502. Consider adding it after live CSV checks pass. [Gaia@AIP scripted access](https://gaia.aip.de/cms/services/scripted-access/) · [Gaia@AIP DR4](https://gaia.aip.de/cms/data/gdr4/) |

### SIMBAD mirror order

**Use IDIA first for SIMBAD**, at `https://simbad.idia.ac.za/simbad/sim-tap/sync`, followed by CfA Harvard and then Strasbourg. In the 2026-12-06 saved sky-catalogue fetch, Strasbourg answered HTTP 404 and the Harvard query timed out at 60 seconds. IDIA was the first successful answer and returned 61 rows for deep-sky catalogue names in 7.9 seconds. It also answered the large-galaxy, common-name and named-bright-star queries. Live one-row checks of the same deep-sky query succeeded on both mirrors. Strasbourg still returned HTTP 404. [CDS service status and TAP mirrors](https://cdsweb.u-strasbg.fr/#simbad) · [Current SIMBAD order](src/main/java/eu/startales/spacepixels/skycatalog/SkyCatalogueClient.java#L348)

**Timing recheck (2026-12-07).** Five paired runs of the saved, full deep-sky names query through SpacePixels' TAP client returned 61 rows from each mirror every time. Harvard was faster in all five pairs, with a median of 0.61 s (range 0.56–0.77 s) versus 0.94 s for IDIA (0.93–1.48 s). A separate check timed all four saved SIMBAD queries twice, using one HTTP client per mirror in each run. Both mirrors completed both runs. IDIA was faster in the first (6.05 s versus Harvard's 7.16 s), and Harvard was faster in the second (1.38 s versus IDIA's 2.09 s). Strasbourg returned HTTP 404. The first-query results favour Harvard for response time in this sample. The full sequence had a different winner in each run, and IDIA answered in the original fetch when Harvard stalled.

### Proposed DR4 support

1. **One release choice for the fetch.** Offer DR3 and DR4 in **Fetch Sky Catalogue** and expose the same choice to workspace `solve`. Query the main `gaiadr4.gaia_source` table for positions, proper motions, G, BP−RP, source ID and `ref_epoch`. Use the selected release for the main star list, depth patches and any deeper stars requested for plate fitting. Reuse ESA's authenticated TAP session when credentials are configured. Fail over to another provider that offers the selected release, such as ARI. If all providers fail, keep the previous usable catalogue and report its release. [Gaia DR4 data model](https://gea.esac.esa.int/archive/documentation/GDR4/Gaia_archive/chap_datamodel/sec_dm_main_source_catalogue/ssec_dm_gaia_source.html)
2. **Carry the release and epoch through every consumer.** Persist both with the catalogue and show the actual release in the fetch summary, inventory and reports. Read older catalogues as DR3 at J2016.0. Use the recorded epoch for proper-motion propagation in overlays, plate fitting and report matching. DR4 uses J2017.5. Store source IDs as text and qualify them by release. Use the published cross-match if a workflow needs to compare source identities between releases. Ensure older SpacePixels builds cannot silently interpret a DR4 file as DR3. [Current epoch](src/main/java/eu/startales/spacepixels/skycatalog/SkyCatalogue.java#L24) · [ESA cross-match guidance](https://gea.esac.esa.int/archive/documentation/GDR4/Catalogue_consolidation/chap_cu9dr3xm/sec_cu9dr3xm_motivation/)
3. **Record the catalogue used for each reduction.** Refit the plate correction when a session changes release. Tie saved astrometry to the correction used to produce it, so reopening an older report or exporting stored measurements preserves their provenance. For MPC submission, continue to use observations reduced against DR3 until the MPC publishes an accepted DR4 `astCat` value. SpacePixels currently writes `Gaia3`, and the MPC's list checked on 2026-12-07 has no DR4 code. [Astrometric reduction](src/main/java/eu/startales/spacepixels/mpc/AstrometricReduction.java#L25) · [MPC accepted ADES values](https://docs.minorplanetcenter.net/mpc-ops-docs/observations/valid-ades-values/#astcat-photcat-star-catalogs)

### Verification

- Check both query paths with recorded CSV responses, including missing proper motions or colour, and verify that a high-proper-motion star projects correctly from each release's epoch. Test same-release fallback, loading legacy DR3 files and invalidating the plate correction after a release change.
- Check that SIMBAD tries IDIA, Harvard and Strasbourg in that order, stops at the first successful result for each query, and records the attempts in the fetch summary.
- Run both releases on the same wide and deep reference sessions. Compare matched-star coverage, plate residuals on stars held out of the fit, photometric zero-point scatter, and main-field and depth-patch completeness. Check saved observations and ADES export after switching releases. Use those results to decide whether DR4 should become the default.


## F52. Follow-up planner, recovery search in the window and a follow-up list

**Request (2026-12-07).** After finding an unknown moving object, the observer needs to see where it will be on the following nights, and how uncertain that is, in order to plan the next observations. The calculations exist in the Asteroids & Comets window, but **Plan recovery…** shows them only as a table of numbers. The maintainer asked for a window that shows the sky from the observer's site, the observations so far, the orbit and the predicted position with its uncertainty at a chosen time, with a time slider that starts at the latest observation and stops where the prediction becomes too uncertain to use. A linked object observed on several nights uses the same window. Two further gaps were agreed: searching a later session for the object from the window, as `spacepixels-cli recover` does, and a list of the objects awaiting follow-up.

**Decision (made, 2026-12-07).** "Follow-up planner sounds good!" The window is called **Follow-up planner** and replaces the **Plan recovery…** button; the plan table, **Copy plan** and **Save plan…** stay in it.

**Decision (made, 2026-12-07).** Bundle a bright-star catalogue for the sky view, with an acknowledgement: "Yes please bundle and add an acknowledgement". The Yale Bright Star Catalogue's terms turned out not to allow a reduced copy, so the HYG database v4.1 (CC BY-SA 4.0, built from Hipparcos, Yale and Gliese) was proposed instead, and the maintainer asked to go deeper than magnitude 6.5 within 5 MB: "can we go higher mag? … let's go a bit higher (5 mb limit)". All 119,625 HYG stars are bundled (1.25 MB), complete to about magnitude 8.

**Decision (made, 2026-12-07).** The time slider stops at 2° of uncertainty, "we should align with the cli … we should find a common approach".

**Decision (made, 2026-12-07).** "We should be able to explicitly add / remove observations from the follow-up list, it should not add all unknown objects by default."

### What exists

- `RecoveryEphemeris`: position, rate and direction, altitude and azimuth, Sun altitude, Moon distance and phase, the 3σ uncertainty ellipse along the line of variation from the fitted orbit's ensemble, the brightness change and predicted magnitude, mosaic pointings for the camera's field, and the next dark window. N-body propagation, the site's parallax and light travel time are included.
- `OrbitDetermination`: one-night fits by statistical ranging, whose ensemble gives honest spreads for short arcs, and multi-night least-squares fits with a covariance.
- `RecoveryPlanner`: the plan as text. `OrbitViewerDialog`: the orbit in 3D with a time animation.
- `spacepixels-cli coverage`, `recover` and `board` (`LinkSteps`): where an orbit falls in a session's frames, a path search along it with control places (JTransient `PathSearch`), and the levels `searchable`, `lookable` and `too uncertain`.

### One rule for how far a prediction can be used

The command line and the planner use the same measure: the semi-major axis of the 3σ ellipse, from the same ensemble. The levels answer different questions, so they have different limits, all kept in one shared class used by both:

| Level | Limit | Question it answers |
|---|---|---|
| Searchable | up to 3′ (57" until step 2) | Can the targeted search look for it in frames already taken? |
| In one field | the ellipse fits in the camera's field, with a margin | Does one pointing cover it? Depends on the camera. |
| Mosaic | up to 2° | How many pointings cover it (the existing mosaic plan). |
| Too uncertain | beyond 2° | The planner's slider stops here. |

The command line's `lookable` (the circle fits in the largest cut-out) stays as it is: it is about frames already taken, whose field cannot be moved. `coverage` would also report the new levels for planning.

### Proposed window

- **Sky from your site:** an all-sky dome or a horizon view, with horizon, compass points, twilight colour, the Moon, the bundled bright stars and the object's path across the chosen night with hour marks.
- **Field chart:** a close-up around the prediction with Gaia stars down to about the predicted magnitude (from the existing catalogue fetch, cached; offline, the bright stars and a grid only), the camera's field and the mosaic's pointings, the ensemble as dots with the 1σ and 3σ ellipses, the predicted path, and the detections of earlier nights.
- **Time slider** from the latest observation to the 2° limit, with the usable dark hours marked; ◀ ▶ for the previous and next dark window; Play.
- **Side panel:** the numbers at the chosen time, **Copy pointing**, the plan table, and **Open 3D orbit** at the same time.
- The bright stars: the HYG database v4.1, in the desktop jar only, credited in the acknowledgements and in NOTICE.txt with its CC BY-SA 4.0 licence; the program that writes the reduced copy is kept beside it.

### Recovery search in the window

From the planner or the Asteroids & Comets window, choose a later session and search it along the prediction, with the code that `recover` uses moved out of the command line into a shared class. The window shows the signal over the searched offsets, the best stack beside the controls, the verdict, and **Add as a night**, which links the new observations and refits the orbit. As first proposed, beyond 57" the search would run along several of the ensemble's orbits; the decisions below replace this with the ellipse search up to 3′.

**Measured (2026-12-07): how the uncertainty grows.** A numbered asteroid in the golden DECam session (98 positions over 4.3 h), fitted with the built-in solver and compared with JPL's positions; the second night was simulated from JPL's positions with 0.1" noise:

| Days after the latest night | One night: 3σ semi-major | One night: real error | Two nights 2 days apart: 3σ semi-major | Two nights: real error |
|---|---|---|---|---|
| 1 | 44" | 2" | 1.2" | 0.4" |
| 2 | 1.5′ | 5" | 3" | 1" |
| 3 | 2.8′ | 8" | 6" | 2" |
| 5 | 11′ | 16" | 15" | 6" |
| 7 | 27′ | 26" | 29" | 12" |
| 10 | 1.1° | 48" | 58" | 24" |
| 14 | 2.8° | 1.5′ | 1.9′ | 48" |
| 30 | | | 9.4′ | 4.0′ |

The real position was always inside the ellipse. Over a 5-hour session after one night, the ensemble's orbits drift apart by up to 25" on day 2 (a 15-minute visit: about a twentieth of that). A 0.9-hour arc gave a 176° ellipse from the first day, because more than half of its ensemble are near-Earth orbits that count as much as the likely ones, while the prediction itself was 1" off.

**Decision (made, 2026-12-07).** A fixed limit in arcseconds, not one that depends on the dataset: "I would be more in favour of an arcsecond limit". The targeted search reaches 3′ of 3σ uncertainty ("Sounds good for 3'"): after one night of a few hours, about three nights; after two nights, about two and a half weeks.

**Decision (made, 2026-12-07).** The planning limit and the search limit must fit together: "it would not make sense to plan an observation but later when we actually do the observation, not be able to recover". A planned night is recovered in one of two ways: by detection and **Link another night…**, which has no uncertainty limit but needs the object to be detected on its own, or by the targeted search, up to 3′, which also works for a few frames or a faint object. The planner keeps its 2° limit and marks both stretches on the time line: **targeted search possible** up to 3′, **only if detected** beyond. Its side panel gives the way of recovery at the chosen time, and, for an object found only as a faint mover, advises planning within the targeted-search stretch. The search, `recover`, `coverage` and `board` refuse beyond 3′ with the same words.

**Decision (made, 2026-12-07)**, "as recommended":
- 3′ takes effect everywhere at once, together with JTransient's search over the ellipse (not a circle) with the frames prepared once, since a 3′ circle on a fine pixel scale would be about 1.5 million offsets.
- Board cut-outs: centred on the found place when the search finds the object; otherwise on the prediction with the ellipse drawn, saying when the region is larger than the cut-out.
- Short arcs: a separate request, after F52 (weight the ensemble by likelihood, or use a 99 % region); until then the planner says the uncertainty of a short arc is overstated.
- A recovered night is kept as a small recovery report beside the session, holding only that object; an existing detection report is not changed. Linking, refitting, the planner, the follow-up list and the export treat it like any other night.
- MPC export of a recovered night: the verdict is found and confirmed by the user, and at least two sub-stack centroids each reach a signal-to-noise of 5; a known object in the region must be checked first. A recovery seen only in the whole stack refines the orbit but is not exported.
- A possible result is not stored: the window says more frames are needed.
- A folder of a few frames without a report goes through the existing session preparation (conversion, alignment, plate solving, Gaia correction), without detection, plus a look-up of known objects at the predicted place.
- The search is a **Search a session** tab in the Follow-up planner. Several motions are followed only when the ensemble's drift over the session passes half a star width, at most 20. The control places lie outside the whole searched region and are searched with the same offsets and motions.

**Decision (made, 2026-12-07).** Frames already taken can be searched beyond 3′ on request ("Yes, please go ahead"): the **Search a session** tab says the prediction is beyond what the targeted search covers, in the same words as elsewhere, and offers **Search the whole ellipse anyway**, with a warning that the search is less sensitive (more places tried raise the noise peaks; the controls cover the same area and motions) and takes longer, and the number of offsets. The search covers the whole ellipse with the same motions, cut where it leaves the frames. The command line gets the same through an option; `--radius` stays a circle. The export rule is unchanged. The planner's advice for a night still to be taken does not change: beyond 3′, only if detected.

Order within this step: JTransient (ellipse, motions, frames prepared once); the shared search class with `recover` on it; 3′ everywhere; the planner's stretches and **Recovery** line; the **Search a session** tab with its review; the recovery report and the export rule.

**Implemented (2026-12-07): the first three parts.**
- **JTransient:** `PathSearch` takes several motions, each with its own area (an ellipse, or a band of one), and prepares the frames once, in pieces of 256 px that the areas reach. Each control probe names its control offset, and a piece's noise needs at least 200 sampled positions. See JTransient's ALGORITHM.md, section 22.
- **Shared search class:** `TargetedSearch` holds the path prediction and the search that `recover` and `board` share. The searched area is the 3σ ellipse at the middle frame on the path, with its semi-axes widened by 3″ and at least 5″; `--radius` still searches a circle.
- **Several motions:** when the possible orbits drift apart by more than half a star width over the session, the search follows several motions, at most 20. The motions are chosen by a greedy cover of the orbits' drifts, so that each orbit is within half a star width of a followed motion.
- **Controls:** up to four, placed across the ellipse's long axis first, then along it, outside the whole searched region. A find with no measured control is at most possible.
- **3′ everywhere:** `PredictionReach` makes `recover`, `coverage` and `board` refuse beyond 3′ with the same words.
- **Board cut-outs:** where the object is not found, they show the ellipse and say when the searched region is larger than the cut-out.
- **Checked on the golden DECam sessions** against the previous build. The three later sessions of a two-night object are found as before, at SNR 16.7, 10.8 and 8.7 (before: 16.8, 10.0, 8.8), with the same positions within about a pixel. The session of two visits 5 hours apart follows 14 motions. A known asteroid whose prediction was uncertain by 5.5′ is now refused; with `--radius 60` it is found as before.

**Implemented (2026-12-07): searching beyond 3′ on request, and the planner's stretches.**
- **Beyond 3′:** `recover --whole-ellipse` searches the whole ellipse with the same motions. The area is cut by JTransient's `Area.within` to the offsets that keep the middle frame's position on the frames. `TargetedSearch.plan` gives the area, motions and places tried before any pixels are read, for the tab's warning. When no control place fits beside a region that fills the frames, the best other peak of the same search (`SignalMap.peakAway`, at least three star widths from the find) stands in, provided the region holds at least six times the places near the find. On the golden DECam data, the known asteroid uncertain by 5.5′ is found in 3 s over 168,000 places, at SNR 20.4 against a control beside the region at 4.5.
- **Planner:** the time line has a strip, green while the 3σ uncertainty is within 3′ and amber beyond (`FollowUpForecast.searchableUntil`), with the end of the green stretch written under it. The side panel has a **Recovery** line for the chosen time; for an object found only as a faint mover, it advises planning in the green stretch. The one-night note says that the ellipse is usually too large, though the object may lie outside it.

**Implemented (2026-12-07): the Search a session tab** (`SessionSearchPanel`), on its own thread with **Cancel**:
- **Choosing:** a session folder or a report folder in it. The tab gives the frames on the path, the uncertainty, and the area, motions and places from `TargetedSearch.plan`. Beyond 3′ it gives the refusal and **Search the whole ellipse anyway** with its places.
- **Review:** the verdict with the signal-to-noise, the comparison and the offset; the stack along the motion found (48 px, up to 40 frames spread over the path) beside the same stack at each control place; the signal map with the find circled; the sub-stack measurements, saying whether two or more reach SNR 5.
- **Shared search:** `TargetedSearch.Fitted` lets it search from the planner's orbit and ensemble, and `Result.controlPaths` gives the control stacks. The cloud limit is the default profile's.
- **Checked off-screen on the golden DECam data:**
  - the two-visit session: found at SNR 10.8 in 1.6 s, 14 motions, controls at most 3.2, sub-stacks at SNR 19, 25 and 7;
  - the known asteroid beyond 3′, searched anyway: found at SNR 20.4 in 1.1 s.

**Implemented (2026-12-07): keeping a find, and the export rule.**
- **Keeping:** **Keep as a recovered night…** (found only, after a confirmation that says whether the night can be exported) writes `recovery_<time>/report-data.json` beside the session's frames (`RecoveryReport`). It holds the session's frames, one track `T1`, and a `recovery` block with the search's result, the sub-stacks and `knownObjectsChecked`.
- **Places:** the sub-stacks at SNR 5 or more when at least two are; else the whole stack's place at the middle frame, its error widened by the 0.5 px rounding of the search.
- **Linking:** the Asteroids & Comets window links it to the object (`NightLinks.link`) and fits again; **Link another night…** and the export read it like any report.
- **Export rule:** `LinkedExport` leaves out a recovery that is not exportable, with a note giving the reason, and refuses one exported alone.
- **Known-object look-up (2026-12-07):**
  - The kept report records the find's sky place and rates in the middle frame.
  - After keeping, the tab asks JPL and SkyBoT (`fetchNear`, no magnitude limit, 1′) and records `knownNearby` and `knownObjectsChecked`. **Check known objects** asks again when the services did not answer.
  - A known object within 1′ moving as the find does blocks the export: the find may be that object. One that matches the object's own identification confirms it instead.
  - **Real-data check:** a real session and the wide search for a known asteroid. JPL and SkyBoT answered in 114 s and named that asteroid at 0″, moving alike.
  - **Command line:** `identify --report recovery_<time>` asks the same question and records the answer. The object's own names come from the reports the recovery is linked to.

- **Few-frame folders and background preparation (decided and implemented 2026-12-07):**
  - Preparation has no lower limit on the number of frames, and the search needs no detection.
  - **Decision (made, 2026-12-07):** "Excellent please go ahead, please show the preparation live progress and allow the user to stop." Rather than importing into the main window (which would replace its open session), the **Search a session** tab prepares and solves the frames in the background on its own thread.
  - **Prepare and search** (for unprepared images) and **Solve and search** (for prepared frames without a plate solution) run `SessionPreparation.prepare` (with question dialogs parented over the planner and Siril/conversion progress routed into the tab's inline progress bar), `SessionSolving.solveOne` (shared with the command line's `solve`), and `SessionSolving.checkAgainstGaia`, then open the session and run the search automatically.
  - Live progress shows a monotonic progress bar with a ticking elapsed-seconds readout on long waits; **Stop** interrupts preparation, plate solving or Gaia fetching cleanly (leaving no working folders if stopped before preparation completes, and keeping already-prepared/solved frames if stopped later).

**Implemented (2026-12-07): the follow-up list (step 3).**
- **Adding:** **Add to follow-up list** / **Remove from follow-up list** in the planner (`FollowUpList`, `spacepixels_follow_up_list.json` in the settings folder). An entry holds the planner's inputs: the orbit, the ensemble without residuals, nights, latest observation, site, camera and observations. A trial orbit cannot be listed.
- **Window:** **Follow-up list** in the main window's header (`FollowUpListWindow`) gives the latest observation, the next dark window, the prediction's limit and when the entry was added. It opens the planner without the report, and removes entries.
- **Updates:** a listed object whose planner is opened from its report takes the newer fit; added time is kept.
- **Not available from the list:** the 3D orbit, ITF lines and keeping a recovery (they need the report window).

Next:
- open a separate request for weighting/trimming short-arc ensembles so their 3σ ellipses are not overstated.

### Follow-up list

Objects are added and removed by the user, from the Asteroids & Comets window or the planner; nothing is added automatically. Each entry shows the object, its latest observation, the next usable dark window and the date its prediction passes 2°. Opening an entry opens the planner without opening its report.

### Settled points (2026-12-07)

The maintainer agreed to these proposals:
- **The list is for the window only, for now:** "GUI only for now". It is kept in one file in the SpacePixels settings folder; there is no command-line `followup` command.
- **Site and equipment:** the report's site and camera by default, both editable in the planner (a remote telescope, another camera).
- **Upper limit:** the slider also stops 60 days after the latest observation, since the prediction model is meant for short arcs.
- **One-night orbits:** their 3σ ellipse is drawn lighter, with the note "one night: the object may lie outside".

### Suggested order

1. The shared rule and the planner window (implemented 2026-12-07: `PredictionReach`, `FollowUpForecast`, `FollowUpPlanner`; the command line's searchable limit, now 3′, comes from the shared rule).
2. The recovery search in the window (implemented 2026-12-07: the search itself, 3′ everywhere, searching beyond 3′ on request, the planner's stretches, the **Search a session** tab with its review, keeping a find as a recovery report, the export rule, the known-object look-up in the window and command line, and background **Prepare and search** / **Solve and search** with live progress and **Stop**).
3. The follow-up list (implemented 2026-12-07).

### Review notes (2026-12-07)

Findings from a code review of Step 1 and the in-progress Step 2 (`PathSearch` and `TargetedSearch`), to address during Step 2.

**State (2026-12-07):** all ten items are fixed.

**Follow-up planner (Step 1):**
1. **All-sky dome night path uses a single timestamp.** `FollowUpSkyViews.Dome.drawPath` (`src/main/java/eu/startales/spacepixels/gui/FollowUpSkyViews.java`) calls `scene.horizontal(...)`, which uses `scene.time()` instead of `point.time()`, freezing Earth's rotation so the night's arc collapses to a sub-pixel dot instead of spanning altitude/azimuth with hour marks. Project each path point at `point.time()`. **Fixed (2026-12-07):** each point is projected at its own time.
2. **`IllegalPathStateException` on wide ellipses or fields in `Chart`.** `Chart.drawField` and `Chart.ellipsePath` skip null gnomonic projections (`cos <= 0.05`) without a `boolean drawing` guard; if index `0` projects behind the hemisphere (e.g. a wide short-arc ellipse), the next valid point calls `lineTo` on an empty `Path2D` on the EDT. Guard with a `drawing` flag as `drawPath` and `polyline` do. **Fixed (2026-12-07):** the field outlines and the ellipse start again after points behind the chart; a field with fewer than two corners in front is not drawn.
3. **Plan table updates synchronously on the EDT and resets controls.** `FollowUpPlanner.showTime` rebuilds `RecoveryPlanner.panel(...)` on the EDT whenever the **Plan table** tab is active, running `RecoveryEphemeris.predict` on every slider/Play tick and resetting **Step** and **Rows**. **Fixed (2026-12-07):** the table is built once per site and camera; a new time moves its start 300 ms after the time rests, keeping **Step** and **Rows**.
4. **Shared single worker and stale Gaia caption.** `FollowUpPlanner.fetchGaia` runs a blocking network call on the same single-thread `worker` as `showTime`, stalling slider/chart updates (keep both Gaia fetches and the upcoming **Search a session** tab off that worker). Also, `Chart.draw` keeps captioning `"stars: Gaia to G ... and bundled"` after sliding to a later night far outside the fetched Gaia square. **Fixed (2026-12-07):** Gaia is fetched on its own thread, and its stars (and the caption naming them) are shown only while the prediction lies within the fetched square.

**Targeted search and `PathSearch` (Step 2, in progress):**
5. **Axis-aligned control shifts can leave zero controls for 3′ ellipses.** `TargetedSearch.search` (`src/main/java/eu/startales/spacepixels/mpc/TargetedSearch.java`) shifts along sensor axes by `max(400, maxX - minX + 200)` / `maxY - minY + 200`. At fine pixel scales (e.g. 0.26″/px), a tilted 3′ ellipse spans ~1,000–1,400 px across both axes, pushing axis-aligned shifts off a 2K-wide sensor, leaving `controls` empty and capping verdicts at `possible`. Shift perpendicular to the ellipse's major axis (`axis`, e.g. `±1×` and `±2×` the perpendicular extent plus gap) so controls fit beside a long thin ellipse. **Fixed (2026-12-07):** the controls are shifted across the ellipse's long axis (±1× and ±2× its extent across plus the gap), then along it, up to four.
6. **`FOUND` cap checks requested `controls` instead of measured `result.controls()`.** If all requested control offsets land on excluded areas so `PathSearch` returns no control probes (`controlMax = NaN`, `margin = +Infinity`), `controls.isEmpty()` is still `false` and `verdict` stays `found` with zero measured controls. Check `result.controls().isEmpty()` (or `Double.isNaN(controlMax)`). **Fixed (2026-12-07):** the cap checks the measured controls.
7. **`PathSearch` drops null control probes without keeping their control offset index.** In `PathSearch.search` (`../JTransient/src/main/java/io/github/ppissias/jtransient/core/PathSearch.java`), omitting `best[p] == null` breaks index alignment with `controlOffsets`. Record which control offset (or shift) produced each control `Probe` so the **Search a session** review stacks the right coordinates beside the object stack. **Fixed (2026-12-07):** `Probe.control` names the control offset (-1 for the path).
8. **Noise underestimation in edge or mostly-masked pieces.** `PathSearch.noise` accepts any `count > 0`; a piece barely overlapping usable pixels next to a border or excluded mask can get a tiny MAD from a few PSF-correlated samples and inflate `score` into a false peak. Require a minimum sample count. (Minor cleanups in `PathSearch`: return early before `transparencyReference` when `pieces.isEmpty()`, and drop the unused trailing `dx0, dy0, dx1, dy1` elements in `Piece.of`.) **Fixed (2026-12-07):** at least 200 samples (`MIN_NOISE_SAMPLES`); the early return and the trimmed boxes are done too.
9. **1D `u`-sorted greedy motion grouping can over-split 2D ensembles.** `TargetedSearch.groups` sorts ensemble orbits strictly by LOV coordinate `u` and splits whenever `largest(end, start) > fwhm / 2`. If a statistical-ranging ensemble interleaves different velocities at similar `u`, greedy 1D splitting can exceed `MAX_MOTIONS` (20) and refuse to search; also, because the group path uses the midpoint `(first + last) / 2`, allowing up to `fwhm` between `first` and `last` keeps every member within `fwhm / 2` of the midpoint and roughly halves motion count. **Fixed differently (2026-12-07):** allowing a star width between the first and last orbit was not enough. On a real session of two visits 5 hours apart, the axis-ordered grouping needed 45 motions and the search was refused. The grouping is now a greedy cover of the orbits' drifts: the orbit with the most remaining orbits within half a star width of its drift becomes a motion and takes them. The same session needs 14 motions and the object is found.
10. **Cancellation and polar vector in `TargetedSearch`.** `TargetedSearch.path` and `TargetedSearch.groups` propagate the sample ensemble across frames without `CancellationScope.check()`, delaying cancellation from the planner UI until `PathSearch.search` starts. `skyVector` can also reuse `RecoveryEphemeris.offsetDirection` to avoid `1 / cos(dec)` issues near the poles. **Fixed (2026-12-07):** both loops check for cancellation, and `skyVector` uses `RecoveryEphemeris.offsetDirection`.
