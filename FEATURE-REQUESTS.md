# Feature requests

New or changed functionality for SpacePixels: what the application does, as opposed to how its code is organised. Design and refactoring work is in [DESIGN-IMPROVEMENTS.md](DESIGN-IMPROVEMENTS.md). Detection and photometry algorithm proposals belong to JTransient's [feature requests](../JTransient/FEATURE-REQUESTS.md), and solver features to JPlateSolve's [feature requests](../JPlateSolve/FEATURE-REQUESTS.md).

A request is a proposal until the maintainer decides on it. A settled choice is marked **Decision (made)** and kept in the maintainer's words, followed by what that choice resolves. Points that are still open stay listed as decision points. Remove requests when implemented or closed; describe implemented behaviour in [MANUAL.md](MANUAL.md) and the developer documentation, and use git history for the proposal and its reviews.

| ID | Request | Status |
|---|---|---|
| [F04](#f04-command-line-for-asteroid-searches-by-ai-agents) | Command line for asteroid searches by AI agents | Stages 1 and 2, recover and identify implemented 2026-11-30; masks and batch remain; stage 3 (general use) proposed |
| [F09](#f09-consolidated-super-report-for-iterative-runs) | Consolidated "super report" for iterative runs | Retained for future work; the matching policy is to be proposed. |
| [F23](#f23-fixed-camera-and-all-sky-sequence-analysis) | Fixed-camera and all-sky sequence analysis | Analysed 2026-11-02: streaming design proposed; needs camera details and sample data |
| [F24](#f24-calibrated-magnitudes-for-variable-stars) | Calibrated magnitudes for variable stars | Reviewed 2026-11-03; estimated-G scope proposed, implementation deferred |
| [F32](#f32-excluded-areas-for-runs-on-converted-copies) | Excluded areas for runs on converted copies | Noted 2026-11-14; to be understood first, kept for later |
| [F33](#f33-mpc-observation-export-and-find_orb) | MPC observation export and Find_Orb | Decided 2026-11-14: Asteroids & Comets window, five stages; stage 1 done, stage 2 next |
| [F34](#f34-moving-object-light-curves-and-rotation-periods) | Moving-object light curves and rotation periods | Decided 2026-11-14: part of F33, with JTransient MP-1 (stage 5) |
| [F35](#f35-raw-colour-frames-in-the-viewers) | Raw colour frames in the viewers | Left for later (2026-11-24); the rest of the Bayer-metadata request is implemented |
| [F37](#f37-data-quality-masks-and-a-session-exclusion-mask) | Data-quality masks and a session exclusion mask | First version implemented 2026-11-30 (DECam masks); download and other formats remain |
| [F38](#f38-agent-board-the-agent-shows-results-and-the-user-reviews-them) | Agent board: the agent shows results and the user reviews them | Step 1 implemented 2026-12-01: board and review files, Board window (Agent ▾), `spacepixels-cli board` with orbit-following blinks; later steps proposed |
| [F39](#f39-faint-mover-modes-off-point-trail-or-both-in-one-run) | Faint-mover modes: off, point, trail or both in one run | Done 2026-12-02: engine mode, separate FT# category and report, GUI selector, profile migration, FT viewer layer, single-run CLI `--search` |
| [F40](#f40-sessions-with-changing-transparency-and-seeing) | Sessions with changing transparency and seeing | Noted 2026-12-02 from the DECam nights of 22–24 May 2023; proposals, not decided |
| [F41](#f41-one-way-to-the-engine-for-the-gui-api-and-cli) | One way to the engine for the GUI, API and CLI | Done 2026-12-02: rules in DEVELOPER.md, one detection operation, shared Auto-Tune, preparation and quality stages; workspace operations command-line-only by decision |
| [F42](#f42-the-same-capabilities-and-policies-in-the-api-and-the-cli) | The same capabilities and policies in the API and the CLI | Implemented 2026-12-02: policies, stage outcomes, shared run options, conversion, JSON and reuse; see F43 for review findings |
| [F43](#f43-detection-alignment-follow-up) | Detection alignment follow-up | Open: reproduced two high-priority workspace issues and two issues with mask outcomes and report selection |

Registration quality is owned by JTransient: [registration quality](../JTransient/FEATURE-REQUESTS.md#pt-5-registration-quality-and-shared-jitter-tolerances). ST-7 is closed: the maintainer confirmed that the [existing single faint-streak retention](../JTransient/ALGORITHM.md#135-faint-streak-search), using the shared elongation/size and shape checks, meets the request; no separate threshold is needed. The requested [plain-English scientific photometry overview](../JTransient/ALGORITHM.md#photometry-in-plain-english) is now in the algorithm reference. Application settings, reports and callers must follow any agreed engine changes in the same work.

<a id="f01-slow-mover-and-per-frame-tuning-relation"></a>

**Slow and faint movers.** Digital tracking (JTransient SM-F2 / SpacePixels F25), maximum-stack position/time review and track correspondences are delivered. See the [manual](MANUAL.md#faint-movers-experimental) and [engine algorithm](../JTransient/ALGORITHM.md#faint-mover-search). The star-mask decision and supporting results are in the [research archive](docs/research/README.md#faint-mover-star-mask). F01's separate tuning experiment is retired. Stack and single-frame noise thresholds remain distinct, and Auto-Tune does not tune maximum-stack thresholds.

The engine's [XC-3 background proposal](../JTransient/FEATURE-REQUESTS.md#xc-3-local-background-and-noise-for-frame-extraction) remains open and parked at the maintainer's request. Its current decision and proposed local-sky-only next step are kept there; the verified restart bundle is recorded in the ignored machine environment notes. No extraction change is selected.

<!-- Stable targets for retired/implemented request IDs in historical documents. -->
<a id="f15-report-themes-and-custom-css"></a>
<a id="f29-preview-frame-and-blink-redesign"></a>

## F04. Command line for asteroid searches by AI agents

**Request (2026-11-30).** Give AI agents, and people writing scripts, the functions they need to search many datasets for new asteroids without writing their own tools: from preparing the frames to linking objects across nights and producing MPC observations. This replaces the earlier proposal of an MCP server over HTTP, because the focus has changed.

**Decision (made, 2026-11-30):** "Lets go with cli and a well documented interface." "We will finalise it before implementation."

**Decision (made, 2026-11-30):** "I would actually like you to proceed with the cli implementation, to implement what you need to do all this work using the cli tool." "I would also start by pointing to a directory like the [DECam sessions folder] (this is the first command I think), which kind of sets the root processing folder for this asteroid batch detection work. and then make some assumptions, that each folder has the images (and maybe a folder with the masks) and then this is the input to SpacePixels. (we would obviously not supoport calibration, we expect calibratewd frames - but we would align them if they are not aligned)"

**Implemented (2026-11-30):** the launcher `spacepixels-cli` with the workspace (`init`), `inventory`, `prepare`, `solve` and `detect` (stage 1), and `objects`, `itf`, `link`, `orbit`, `coverage`, `stamps` and `export` (stage 2); see [CLI.md](CLI.md). Also done: `recover`, `identify` (Identify all without a magnitude limit, shared with the window), and `solve --solver` with several solvers tried in order. Not yet: `masks` (suggesting excluded areas without data-quality masks) and `batch`.

**Where the list comes from.** An agent searched 30 DECam datasets from one site (2026-11-29/30) with the current command line. It had to write its own program for every step in the table except detection: headless preparation, solving, re-identification, ITF checks, orbits, linking, targeted recovery, pictures and artefact filters. Each command below replaces one of those programs.

### Proposed commands (for agreement)

One launcher, `spacepixels-cli <command>` (name to decide), with subcommands. Each command calls the same service the window uses for that job (principle 5): the import and preparation, **Identify all**, **Check MPC ITF…**, multi-night linking, recovery planning and the MPC export. The existing `BatchDetectionCli` becomes the `detect` command. Nothing below is implemented yet.

| Command | What it does | Main inputs | Returns | First version? |
|---|---|---|---|---|
| `init` | Makes a folder a workspace: its subfolders are sessions of calibrated frames, with masks in `dq_masks`; saves the site, profile and frame minimum. | root folder, site, profile | the sessions | Done (stage 1) |
| `inventory` | Lists the sessions under a folder without processing them: time span, frames, exposure, filter, detector, site, field centre and footprint. It also lists each session's preparation state and saved products with their provenance: plate solution, catalogue depth, plate correction, known-object predictions (depth, sources, date), excluded areas and detection reports. It shows which work is missing or stale, for example predictions shallower than the frames. | root folder | one entry per session | Done (stage 1) |
| `prepare` | Converts and aligns a session as the import does, with every question answered by an option: convert to 16-bit, **Align with Siril** (yes, no, or when the measured shift needs it), mixed exposures, quality warnings. It says what it measured (star shift, hot pixels) and what it did. A question without an answering option stops the command with a message naming the option. | session folder, options | prepared session folder, measurements, frames left out | Done (stage 1) |
| `solve` | Plate solves (Astrometry.net online or local, ASTAP), fetches the Gaia catalogue, fits the plate correction, and fetches known-object predictions to the frames' depth (JPL, SkyBoT) for the site. Each step can run alone and is skipped when its product exists, unless forced or stale. | session, solver, catalogue magnitude, prediction depth and sources, site | products written, with summaries | Done (stage 1) |
| `detect` | Detection with a profile and optional Auto-Tune, as `BatchDetectionCli` does today. It can run the point and the short-trail faint-mover searches in one call. When Auto-Tune cannot tune (for example fewer than four frames), it says so and runs the profile as given, marked in the output. Report or data only. | session, profile, Auto-Tune level, searches | report folders | Done (stage 1) |
| `objects` | Exports a report's objects: kind, known-object status and names, plate-corrected sky positions with times and uncertainties, magnitude, signal-to-noise, rate and direction. Faint movers get positions from sub-stacks along their path. Each object carries **artefact flags** computed by the application: on a satellite-trail line, at a saturated star's column, next to an excluded area, at the frame edge, nearly stationary, in a registration-flagged zone. | report folder | JSON (or CSV) | Done (stage 2) |
| `identify` | Compares a report's objects with the session's current known-object predictions again, without detecting again (for example after deeper predictions were fetched). | report, optionally fetch predictions again | updated statuses | Yes |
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

**Decision (made, 2026-11-30):** add these as stage 3, to be built after the DECam asteroid search is complete and finalised, like stages 1 and 2, before implementation.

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

- The launcher's name, and whether `BatchDetectionCli` stays as an alias.
- The first version's commands (proposed: those marked Yes).
- Whether a thin MCP server over these commands follows later.
- How much of `link`, `orbit` and `recover` belongs in the public [Java API](API.md) and how much stays internal to the command line.
- Whether results may contain the site's coordinates, or only its IAU code. They are needed for astrometry, but they are private.

**Acceptance.** Using only `CLI.md`, an agent repeats the DECam search above without its own programs: inventory, prepare, solve, detect, objects, identify, itf, link, coverage and stamps. It finds the same known-object links and multi-night objects as the search's own programs.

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

**Cost estimate, to be confirmed by a prototype.** Extraction took 1.36 s per 61-megapixel frame on klangwolke-2, so about 0.15 s for a 6.4-megapixel all-sky frame. The rolling reference costs 0.2–1.5 s per frame depending on the method and is the main unknown, so 3,000 frames take about 15–90 minutes. A 16-bit 6.4-megapixel frame is about 13 MB, about 39 GB per night. Memory stays bounded whatever the length of the night: about 0.3 GB for 21 frames of 6.4 megapixels, about 1 GB at 24 megapixels, plus working buffers.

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

- First run a scratch calibration experiment on existing klangwolke-2 and M81 Kumar exports and saved catalogues, without rerunning detection or generating new reports, to establish feasible selection and acceptance limits. The read-only review confirmed both sequences use `L`, and their saved catalogues stop at G = 15 and lack photometric quality/error fields. This inventory establishes data availability, not achievable calibration accuracy.
- Hold out reference stars independently of fit/clipping, inspect prediction errors and residual trends by magnitude, colour and field position, and use independent standard photometry where available to test accuracy beyond internal agreement with Gaia. Compare Night & Equipment's colour/linearity diagnostics as a consistency check, without copying its zero points or assuming the two measurement scales coincide.
- Use synthetic known zero points, colour terms, noise and non-linear inputs to check coefficient recovery, uncertainty behavior and rejection. Cover false/duplicate matches, blends, catalogue truncation, known variables, saturation, inadequate valid coverage, missing/extreme colours, narrow or degenerate reference ranges and too few references.
- Check m31-b/g/red or other separate filtered sequences as well as mixed/unknown filters, absent catalogue/WCS and missing quality fields. Withheld calibration must have an explicit reason while preserving the existing photometry.
- Verify the selected-aperture/main-mean convention and unchanged differential amplitudes, errors and flags. For VSX-matched variables, respect passband and epoch/phase coverage; Gaia means and historical VSX ranges are not exact predictions for the observing night.
- Check offline reopening, older caches/reports, additive CSV/schema behavior, saved provenance and uncertainty labels. Detection outputs, scores, candidates and engine readiness must be unchanged.

**Scientific references used in the review.** [Gaia DR3 photometric relationships](https://gea.esac.esa.int/archive/documentation/GDR3/Data_processing/chap_cu5pho/cu5pho_sec_photSystem/cu5pho_ssec_photRelations.html) describe the validity ranges and limitations of passband transformations. [AAVSO's guide to using its data](https://archive.aavso.org/index.php/quickstart-guide-using-aavso-data) distinguishes filtered and unfiltered observations and calibration limitations.

## F32. Excluded areas for runs on converted copies

**Note (2026-11-14), kept for later.** A headless or iterative run that converts its input first (for example 32-bit frames) works on a copy in a new subfolder and reads `excluded_areas.json` beside that copy, so areas saved in the original folder are not used. The catalogue and plate-correction files behave the same way. Areas are drawn in the window, on a session that is already 16-bit, so it is not yet clear how a user would reach this case; understand that before proposing a change.

The workspace CLI review reproduced the exclusion loss on an aligned 32-bit FITS session. See [F43](#f43-detection-alignment-follow-up) for the reproduction and proposed handling.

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

1. **Identification.** Done 2026-11-14: the SkyBoT search beside JPL and a depth to V 25; the horizon check in the fetch and the report; the report's **Asteroids and comets** section with Known, Check, No known match and Not compared, and the O−C of the known objects (see the [manual](MANUAL.md#known-asteroids-and-comets)). On a DECam session the known asteroids' mean O−C was 0.05–0.20″. Done 2026-11-15: **Check** for unusual motion, for all objects with its limits stated ("Yes let's do this check for all objects and mention any uncertainties"): motion compared with a circular main-belt orbit between 2.1 and 3.3 AU at the same place and time; an unmatched object much faster, much slower or moving well off that direction is Check, a known one keeps its name with a note. On a DECam session one faint mover became Check and Apophis was noted as possibly near Earth. **Weak** stays in the window only ("We do not do this on the report"). Also done 2026-11-15 ("Lets do all 3"): the predictions are fetched as deep as the frames reach (their Gaia limit plus one magnitude, never shallower than the setting), the report warns when its predictions are shallower than the frames, **Compare again** in the window re-identifies a report's objects with newer predictions offline, and **Identify all** lists the known objects within 1′ of each object from JPL and SkyBoT without a magnitude limit, as MPChecker does. On a DECam report, a V 23.2 asteroid missed by V 23 predictions was found both ways.
2. **Track astrometry and export.** In progress. Done: the reduction against the Gaia-checked plate solution with per-observation uncertainties (`mpc.AstrometricReduction`; on a DECam session the three known asteroids came within 0.07–0.17″ RMS of their JPL predictions), ADES PSV writing and its checks, and the station lookup with the code-against-site check. Also done: the **Asteroids & Comets** window (objects with statuses, object- and star-centred blink, observations with selection and straight-line residuals, MPC details kept in the settings, station check, ADES PSV preview, copy and save). Done 2026-11-15 ("Both"): **Check schema** against the ADES submission schema, fetched from the IAU's ADES repository on first use (not shipped: the repository states no licence), and **Test with the MPC…** to the MPC's test service after the user confirms, with an e-mail address kept in the settings; one DECam export was received there without complaint. Planned: the window with selection; the check that the observatory code's MPC coordinates agree with the site (moved here from stage 1: it guards the station written to the export); ADES PSV export and validation with the MPC test endpoint.
3. **Find_Orb and digest2.** Decided 2026-11-14: Find_Orb online, a local program optional; digest2 left out ("Leave digest2 out"). Findings: the online form posts to `https://www.projectpluto.com/cgi-bin/fo/fo_serve.cgi` (multipart; `TextArea` or `upfile`, `file_no=2` for JSON elements and residuals), but two scripted requests with six DECam positions both returned another user's stale result (object X89330, February 2026), so the service cannot be used automatically. Done: a local Find_Orb (`fo64.exe` with the console Find_Orb, GPL-2.0) run from its own folder on the selected observations, its `total.json` read only when the residual times match the observations sent, and the orbit drawn from above the ecliptic with the elements ± 1σ; without it, the observations are copied for the online page. Open: digest2 needs a local program (C or the PyPI package) and has no online service.
4. **Faint-mover astrometry.** Done 2026-11-14: JTransient's `SubStackAstrometry` (three independent sub-stacks, median-subtracted, windowed centroids, clear at SNR 5 within 2 FWHM of the path), the window's **Measure in sub-stacks**, observations noted K, and **Weak** blocking export. On the DECam session FM1 gave three clear sub-stacks (SNR 26–32). Still open: Weak in the report itself, which would need the measurement at report time.
5. **Photometry and light curves.** In progress. Done 2026-11-14: JTransient's moving-object photometry (MP-1, see its [ALGORITHM](../JTransient/ALGORITHM.md#166-forced-aperture-photometry)): an aperture of 1.5 FWHM with a sky annulus from 3 to 5 FWHM on the frames' median-subtracted cut-outs, comparison-star offsets, a per-frame saturation level and the shape check; the window's **Light curve** tab with summary, plot and CSV (see the [manual](MANUAL.md#reporting-to-the-minor-planet-center)). On a DECam session the shape check flagged 5 of about 260 measurements, each 0.2 to 2 mag off its neighbours. Done 2026-11-15: the light curves of every track and faint mover in the report, from the saved catalogue only ("not download deeper Gaia stars in the report"); bins of 2 and 4 frames; comparison stars chosen by measurement, a check after the catalogue fetch that warns with fewer than 10 usable ones, and a fetch of Gaia stars to *G* 20 in the window when the saved ones fall short. The period search waits for multi-night support, which orbits need too ("Wait for multi night support"). Done 2026-11-15: objects linked across nights, kept beside both reports; orbits fitted to all linked nights beside this night alone; an unidentified object's nights exported in one tracklet under its first night's ID (see the [manual](MANUAL.md#objects-seen-on-more-than-one-night)). The period search is still open: it needs the nights' magnitudes on one scale, corrected for distance and phase.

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

**Remaining from the Bayer-metadata request (2026-11-24).** The rest of the request is implemented; see the [manual](MANUAL.md#preparing-an-observing-session). That covers the `BAYERPAT` and `ROWORDER` keywords, the Seestar presets, the import question, the API and command-line refusal, Convert to Mono and Export stretched copies, and the prepared frames' provenance. The maintainer left one part for later: showing raw colour frames in colour in the viewers (Preview Frame, Blink, Show in Preview). Today a raw frame imported as monochrome shows as a grey mosaic there.

**Open points.**
- Whether **Align with Siril** should be offered in the raw colour question itself.
- Whether the command line needs a way to accept a monochrome sequence that wrongly carries `BAYERPAT`. None is planned. SpacePixels' own monochrome copies of colour images no longer carry the card.
- The S30, S50 and S50 Pro row order has not been checked on raw frames. Check it with the green-pair test in [preparation integrations](docs/features/preparation-integrations.md) when frames are available.

## F37. Data-quality masks and a session exclusion mask

**Decision (made, 2026-11-30):** "I agree with the F37 comments. excellent. Lets go ahead." The first version is implemented: DECam Community Pipeline masks become derived excluded areas at import (chip-edge band plus 8 px, saturated stars and bleed trails widened by the FWHM, joined over all frames, interior bad pixels and changing values not used), placed by the registration Siril preparation records or by the sky solutions. See the [manual](MANUAL.md#excluded-areas).

**Remaining.**
- Downloading the masks: at first the user downloads them; a download could come with the [F04](#f04-command-line-for-asteroid-searches-by-ai-agents) command line.
- Other mask formats (other pipelines, plain FITS masks with documented values).
- Re-deriving when masks are added or change: today the user removes all areas and imports again.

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
- **Acceptance.** The agent builds a board of the DECam candidates of 2026-11-30 (2022, 2024, 2025), the user reviews them in the window, and the agent reads the marks.

**Starting point (decided, 2026-11-30).** "Please add this clarification to F38." In step 1 the conversation with the agent stays in the agent's own terminal or app; SpacePixels is where the agent shows its results and where the user gives verdicts. No session needs to be imported or open:

1. The user asks the agent (for example "check the 2024 candidates").
2. The agent works through the command line on the workspace.
3. The agent writes a board into the workspace's `boards/` folder and says it is ready.
4. The user opens it in SpacePixels from a menu item (for example **Agent → Open board…**), with nothing else open; a list of recently opened boards saves browsing. The board names the session folder and frame of each cut-out, and SpacePixels reads those frames directly, also for sessions never opened in the window.
5. The user marks the panels; the marks are saved beside the board.
6. The user tells the agent, which reads the marks and continues.

A board is a file, so it can also sit in any folder, for example beside a session opened in the window. SpacePixels does not wake the agent in step 1: the agent reads the marks when the user tells it to. Opening the board from the agent's side is the later **show** step, and asking the agent from inside SpacePixels the later assistant.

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

## F39. Faint-mover modes: off, point, trail or both in one run

**Decision (made, 2026-12-02), replacing the earlier two-pass decision.** "I think we should separate F39." "Taking into account that the faint trail discovery is expensive, we should have the default as I'm not sure. Maybe we should have like an option to detect also for faint trails. So [...] off, point, trails only or both." "Both should certainly not mean that we run the whole. Both should be like we run the one pipeline, and there is one step, the faint point movers, and there is then afterwards another step for the faint trail."

The earlier decision ("run the faint movers search twice, one for point like searches and one for trailed faint searches") is replaced: **Both** is one detection run in which the engine runs the point-like faint-mover search and then the short-trail search, after the same quality control, tracking and other stages. The separation of the two kinds of candidates stands: "I think we should separate the normal faint movers from the trailed faint movers, in 2 different categories, shown one after the other and perhaps reported even differently at the top level."

| Mode | What the run does |
|---|---|
| **Off** | No faint-mover search. |
| **Point** | The point-like search (2 star widths over the session up to about 2 star widths per exposure). |
| **Trail** | The short-trail search (about 2 to 6 star widths per exposure). |
| **Both** | Both searches in the same run, point first, each with its own speed rules, time limit and telemetry. |

**Measured cost (2026-12-02).** On three DECam sessions with both reports, the trail search took 5 times as long as the point search (155 s against 1,211 s, 166 s against 715 s). The engine's other stages run once in every mode.

**What this needs:**

1. **Engine (JTransient).** One mode setting in `DetectionConfig` (for example `faintMoverMode`: `OFF`, `POINT`, `TRAIL`, `BOTH`) replacing the pair `enableFaintMoverSearch` and `enableTrailedFaintMoverSearch`, read from the old pair when absent. `runPipeline` runs the selected searches in order on the same kept frames and upstream results; the result and telemetry hold each search's candidates, coverage, status (completed, skipped with reason, truncated) and timings separately. A failed, skipped or truncated trail search leaves the point result intact. The searches' shared preparation (star width, kept frames, transparency measurement) is done once.
2. **Two finding categories.** Point-like and trailed faint movers get their own `FindingCategory`, IDs, Overview entries, navigation, report sections, CSV exports, inclusion controls and markers in the maps and viewers, each with its own searched frames, coverage and status. Point candidates keep `FM#`. Old reports stay readable, including trail-only reports whose candidates are `FM#` (`trailScoring`).
3. **One report per run** with both categories, so the report, **Asteroids & Comets**, the overlays and the workspace commands (`objects`, `link`, `stamps`, `export`) see one report per session and run.
4. **The same choice everywhere.** The mode is a detection setting: a selector on the **Faint Movers** page shown in **Analyses in This Run**, a profile key, a request option in the API, and `--search off|point|trail|both` in both CLIs (the workspace CLI's current `both` becomes one run). Rules for how the entry points reach the engine are in [F41](#f41-one-way-to-the-engine-for-the-gui-api-and-cli).
5. **Migration.** Profiles and Java configurations with the old pair map to the matching mode; the profile migration step writes the new key. **Search speed** stays available whenever the point search runs.
6. **Verification.** For **Both**, each search's candidates, fitted positions, coverage and status must match the single-mode run of that search on the same frames and settings; the ordinary findings must match a run with faint movers off. Reference-data regression with run time and peak memory per search before the default is set.

**Decisions (made, 2026-12-02).** "Agree with the default to be points with opt-in trails. The ID prefix should be FT#. We do not need the cloud correction for the faint trail search, as it is a fast speed." "Perhaps we need to finish F41 and F42 first to have a good foundation for F39 and F40."

- **Default:** **Point** for new profiles, with trails as an opt-in (**Trail** or **Both**); existing profiles keep the mode they select today.
- **Trailed candidates** are `FT#` (point-like candidates keep `FM#`).
- **No cloud correction in the trail search:** it searches fast motions, which the residuals of static sources do not line up with.
- **Order:** after [F41](#f41-one-way-to-the-engine-for-the-gui-api-and-cli) and [F42](#f42-the-same-capabilities-and-policies-in-the-api-and-the-cli), so the mode is added once, in the shared detection operation.
- **Detect Iteratively** runs the selected mode on each frame subset, like every other setting.

See [F43](#f43-detection-alignment-follow-up) for the report-selection regression when an Off run follows a Both run.

## F40. Sessions with changing transparency and seeing

**Request (2026-12-02).** On the cloudy DECam nights of 23 and 24 May 2023: "There is a big issue with the transparency change not only in slow movers, but also in moving object tracks, as due to the detection settings, it detects the moving object only in the brightest frames. Overall this is not a good dataset, but it is a good opportunity to see what we can improve on SpacePixels." "This affects also the animations on the report, some of the frames are completely black due to the transparency change." For the seeing: "Maybe the solution is to create the star mask from the frames with the largest FWHM?"

**What is already done.** The faint-mover search allows for clouds when the frames' transparency varies enough (JTransient's [faint-mover search](../JTransient/ALGORITHM.md#21-experimental-faint-mover-search)), quality control reports frames that lost more than 1 mag of starlight in the report's [Transparency Check](MANUAL.md#transparency-check), and `recover` uses the same preparation. The rest of the pipeline treats every frame alike.

**Measured on those nights.** The frames showed 7 % to 100 % of the clearest frames' starlight; quality control flagged 24 of 82 frames on 23 May and 44 of 118 on 24 May. On 24 May the star width also changed from 7–11 px over the first half of the night to 5.5 px at the end. After the cloud correction, 99 of the 151 faint-mover candidates left that night lie within 20 px of a bright star (4 % of random places do): the stars' wings change with the seeing and reach past the star mask, which is made from the median stack.

**Proposals (not decided):**

1. **Tracks through cloud.** The single-frame detection uses one threshold for every frame, so a moving object is found only in the clear frames, and its track has gaps or splits. Options: scale each frame's detection threshold, or the linker's expectations, by the frame's transparency; or, once a track is found in the clear frames, measure it along its path in the cloudy ones (forced photometry, as the faint-mover sub-stacks do) and add those positions with a flag. The report should say which frames of a track were cloudy.
2. **Report animations.** Frames through cloud are shown with the session's stretch and look black. Stretch each animation frame for its own transparency (or its own sky and noise), and label frames that the Transparency Check flagged, so a dimmed object is still visible and the viewer knows why.
3. **Star mask for changing seeing.** The maintainer's idea: when the seeing changes a lot during the session, make the faint-mover star mask from the frames with the widest stars, or grow it by the difference between the widest and the median star width. Test on 24 May (151 candidates) and on the reference sessions; it costs one mask per run but masks more area near bright stars, so apply it only when the seeing varies.
4. **A warning before the run.** Show the Transparency Check in the main window after quality control, as the Registration chip does, so a cloudy session is noticed before detection.

## F41. One way to the engine for the GUI, API and CLI

**Request (2026-12-02).** "I really have the concern that we have the CLI, and it uses sort of a different entry point to the engine than the API, and then we have the GUI as well. So I think I really want to kind of harmonize the way the CLI, the GUI, and the API access the engine. And ideally I want to use all the same implementation, maybe with some different entry points, and to have clear design rules in developer, like how to do this." "In some areas the CLI uses the API, the actual API surface, to access the engine, but in other cases not. And I think we should also align in terms of functionality, what you can do from the API and the CLI [...] it's just a different use case. From the API also I think you can have more flexibility, callbacks, decisions. From the CLI you need to specify in advance what you want the behavior to be, and you want to have a run. You cannot stop and ask for feedback."

### How the entry points reach the engine today (code review, 2026-12-02)

| Entry point | Path | Composes the stages itself |
|---|---|---|
| GUI **Detect Moving Targets** | `DetectionTask` → `StandardDetectionPipelineService.run` (live session values, preflight and report prompts, previews) | Partly: the calibration preflight is in the task; Auto-Tune is a separate action |
| GUI **Auto-Tune** | `AutoTuneTask` → `AutoTunerRunner` | Yes |
| GUI **Detect Iteratively** | `IterativeDetectionPipelineService` → `AutoTunerRunner` and the detection service per subset | Yes; no API or CLI equivalent |
| GUI quality control, star-mask stack, manual inspection | `QualityControlService`, `StarMaskStackTask`, `ManualTransientInspectionTask` → JTransient directly | Yes |
| Java API | `DefaultSpacePixelsPipelineApi.run`: preparation, excluded areas, data-quality masks, Auto-Tune, `runDetectionPipeline`, then `ReportExporter` | Yes, a second composition of the same stages |
| `batchDetect` / `spacepixels-batch` | the Java API | No |
| `spacepixels-cli detect` | the Java API once per search, after its own `DataQualityAreas.apply`, with its own retry without Auto-Tune on any failure | Partly: masks and retry are in the CLI |
| `spacepixels-cli` other commands (`prepare`, `solve`, `identify`, `objects`, `link`, `recover`, `export`, `board`) | internal services shared with the GUI (`FitsImportService`, `PlateSolveService`, `NightLinks`, `FaintMoverSubStacks`, JTransient's `PathSearch`, ...) | Shared with the GUI, but not part of the public API |

So detection is composed twice (the GUI's `run` and the API's own sequence), the workspace CLI adds stage logic of its own around the API, iterative detection exists only in the GUI, and everything beyond detecting one folder is reachable from the GUI and the workspace CLI but not from the Java API. The differences this causes are listed in [F42](#f42-the-same-capabilities-and-policies-in-the-api-and-the-cli): Auto-Tune fallbacks, mask handling, input snapshots, compute options and reuse checks.

### Design rules (decided 2026-12-02)

**Decision (made).** "I fully agree with [the F41] design rules." "Agree with the order. Perhaps we need to finish F41 and F42 first to have a good foundation for F39 and F40." The rules are in [DEVELOPER.md](DEVELOPER.md#entry-points-to-the-engine); they are repeated here for the history of the request.

1. **One application pipeline per operation.** Each operation (detect, quality control, Auto-Tune alone, iterative detection, and later the workspace operations) has one implementation that owns its stages in order: input snapshot, preparation, quality warnings, masks and excluded areas, Auto-Tune, detection, export. The GUI, the API and the CLIs build a request and call it; they do not compose stages themselves.
2. **Entry points are thin adapters.** An adapter turns its input (GUI controls and session, Java request, command-line options, workspace layout) into a request, and the result into its own presentation (windows, Java objects, JSON or text). No detection logic, retries or file derivations in an adapter.
3. **Decisions are policies; interactivity is only how a policy is given.** Every point where a run can stop or choose (quality warning, Auto-Tune failure, mask problem, conversion of negative values and outliers, too many findings for the report) is a named policy in the request with fixed values (for example `warn`, `stop`, `use-profile`). The GUI and API may supply a decider instead, a callback asked at that point (the GUI's prompts are deciders); the CLI gives fixed values from its options, never asks, and rejects an option it cannot honour.
4. **One set of defaults, with documented exceptions.** A setting has the same default everywhere unless a table in the documentation names the entry point and the reason (for example Auto-Tune off in the API and on in the workspace CLI).
5. **Every stage reports its outcome.** The run result lists each stage's outcome (completed, skipped with reason, failed with reason, fallback taken) and the effective settings and inputs. The API returns it, the CLI prints it as JSON, the GUI shows it. A fallback is never silent.
6. **One progress and cancellation channel.** Progress goes through one listener and cancellation through the engine's cancellation scope, in every entry point.
7. **Capabilities go into the shared pipeline first.** A new capability is added to the shared operation and request, then exposed in the API, the CLI and the GUI as fits each; a parity table in the documentation lists what each entry point offers, and a test compares the entry points on the same frames and request.
8. **The public API is the supported contract for programs; the CLI is the supported contract for scripts and agents.** Both are built on the same operations; an operation reachable from the CLI is either in the public API or documented as CLI-only with the reason.

### Proposed steps

1. ~~Agree the rules and add them to DEVELOPER.md~~ (done 2026-12-02: [Entry points to the engine](DEVELOPER.md#entry-points-to-the-engine)).
2. ~~Make detection one operation~~ (done 2026-12-02): `DetectionOperation` runs preparation, masks, the quality check, Auto-Tune, detection and the report with `DetectionPolicies` or deciders and records each stage's outcome; **Detect Moving Targets**, `StandardDetectionPipelineService.run` (iterative passes), the Java API and through it both command lines call it. The command lines take `--on-quality-warning`, `--on-mask-error` and `--on-auto-tune-error` (the first slice of [F42](#f42-the-same-capabilities-and-policies-in-the-api-and-the-cli)). Decided for this step: policies as typed request options with stage outcomes on the result; the grow-sigma limit after Auto-Tune for every entry point; an unreadable mask warns by default everywhere; Auto-Tune failure falls back to the profile in the workspace command line and stops in the API and the batch tool. Still outside the operation: the window's standalone **Auto-Tune** (`AutoTuneTask`), iterative detection's own preparation and tuning, and standalone quality control (step 3).
3. ~~Do the same for iterative detection and for standalone quality control and Auto-Tune~~ (done 2026-12-02): `AutoTuneStage` is the one Auto-Tune (the detection operation, the window's **Auto-Tune**, iterative detection); iterative detection uses the operation's `prepareFolder` (raw-colour refusal, conversion, data-quality masks) and `checkQuality`, and its passes run the operation; standalone quality control was already one service, `QualityControlService`.
4. ~~Decide which workspace operations become public API~~ (decided 2026-12-02: command-line-only for now, recorded in DEVELOPER.md).

**Decisions (made, 2026-12-02)**, with "Lets complete F41 and F42 first so that we have a clean design behind" before F39 and F40:

- **Workspace operations stay command-line-only for now** (prepare, solve, identify, objects, link, recover, export, board), documented as such with the reason under rule 8: the workspace layout is their contract. A public Java API is added per operation when a program needs it.
- **Iterative detection** moves onto the shared operation (same stages, policies and outcomes) and stays a window feature; API and command-line entries come when there is a use for them.
- **The window's standalone Auto-Tune** uses the shared Auto-Tune stage (candidate pool, tuner, grow-sigma limit, outcome); its live view and its choice to apply the result stay as the window's presentation around it.
- **Reuse in `spacepixels-cli detect`** compares the report's recorded settings (effective profile values, Auto-Tune level, compute mode, report kind) and its stage outcomes with the request, not only file times; skipped or partial searches are not reused, and a data-only report does not satisfy an `--html` request.

**To decide:** whether the GUI's live-session values (unsaved edits, the session's sidecars in memory) become an input snapshot passed to the shared pipeline, as proposed; which workspace operations become public API.

## F42. The same capabilities and policies in the API and the CLI

**Request (2026-12-02).** From [F41](#f41-one-way-to-the-engine-for-the-gui-api-and-cli): "We should also align in terms of functionality, what you can do from the API and the CLI." This entry lists the gaps and the proposed options; they follow the F41 rules (policies given in advance in the CLI, policies or deciders in the API).

### Differences between the entry points (code review, 2026-12-02)

Written when **Both** meant two separate runs: with [F39](#f39-faint-mover-modes-off-point-trail-or-both-in-one-run) it is one run and one report, so the parts of items 1, 4 and 5 about pairing a point and a trail report apply only to old reports.

1. **Requested mode versus coverage.** The workspace CLI changes the trail flag but preserves the profile's main faint-mover switch. With that switch off, either requested mode can produce a report without running digital tracking. `ReportSummary` labels a report from its trail flag, and `SessionSteps.upToDate` can accept that report as satisfying the request. The same applies to skipped or truncated searches. The existing `faintMoverSearch` report data distinguishes completed, skipped and truncated, and gives skip reasons and coverage. JTransient needs at least eight kept, timed frames in a session. The trail plan also requires positive exposure durations and a search domain that fits the speed, motion and memory limits. Surface the requested and effective modes and the outcome of each pass in the GUI, CLI and API. Decide when skipped or partial results qualify for reuse. [Report summary](src/main/java/eu/startales/spacepixels/tools/cli/ReportSummary.java), [search telemetry export](src/main/java/eu/startales/spacepixels/report/FaintMoverPresentation.java).
2. **Tuning and retries.** The callers share the candidate-pool builder and calibrated tuner. The tuner preserves the faint-mover switches, but its thresholds and measured star width can change upstream detections and faint-mover coverage. Workspace CLI tunes both modes separately. Its fallback catches any exception from the API run, including input, detection and export failures, and can retry the whole run with tuning off while reporting an Auto-Tune failure. Scope fallback to the tuning stage and report other failures as such. Keep standalone GUI Auto-Tune available for reviewing settings. [Shared tuner](src/main/java/eu/startales/spacepixels/detection/AutoTunerRunner.java), [CLI fallback](src/main/java/eu/startales/spacepixels/tools/cli/SessionSteps.java).
3. **Input snapshots and masks.** The GUI uses the live session values captured at admission, while headless runs load saved sidecars. In the API, Auto-Tune resolves excluded areas before the detection service captures its own context. The workspace CLI reads metadata and calls `DataQualityAreas.apply` before invoking the API, which reads metadata and calls the same method again. Existing derived areas usually make the second call a no-op, but the CLI treats a mask I/O error as a detection failure while API and GUI import warn and proceed. GUI iterative runs use a matching session snapshot or saved sidecars and have no corresponding derivation step when run directly on a folder. Capture the effective frame inventory, masks and sidecars once per logical run. Decide how prepared copies inherit valid exclusions as part of [F32](#f32-excluded-areas-for-runs-on-converted-copies). Keep GUI preflight prompts and headless policies available. [Context capture](src/main/java/eu/startales/spacepixels/report/ReportRunContext.java), [mask derivation](src/main/java/eu/startales/spacepixels/detection/DataQualityAreas.java).
4. **Compute and resuming.** Bare API requests default to CPU. The GUI and workspace CLI capture application GPU preferences (Auto by default), and the batch CLI can select a backend. Backend, available heap and time budget can change the faint-mover search domain, so the same profile alone does not establish a comparable run. CLI resume checks the profile and selected sidecar timestamps. It does not check the prepared-frame inventory or modifications, the requested tune level, compute policy, or whether HTML was requested. A previously skipped or data-only report can therefore satisfy a later request. Use the effective run inputs and stage outcomes to decide reuse, with export requirements checked independently. [Run options](src/main/java/eu/startales/spacepixels/config/DetectionRunOptions.java), [resume checks](src/main/java/eu/startales/spacepixels/tools/cli/SessionSteps.java).
5. **Getting both sets into review.** CLI readers can find data-only outputs and `objects` combines the latest report for each mode, keeping only trailed faint movers from the trail report when both reports exist. The desktop's latest-report and saved-overlay discovery require HTML, and **Asteroids & Comets** opens one report at a time. Full HTML and the desktop review already understand individual trailed candidates. The GUI can omit findings from its export while showing them in live overlays, and the API can return the raw engine result with export disabled. Define how both modes appear in the report, **Asteroids & Comets**, overlays and API, including a failed or skipped mode and report-local IDs such as `FM1`. Reusing ordinary tracks from one pass assumes equivalent frames and effective settings. The CLI's artefact flags are downstream review criteria. Faint-mover sub-stack measurement and known-object identification already share code with the desktop. Multi-night linking and targeted recovery belong to the separate [workspace workflow](#f04-command-line-for-asteroid-searches-by-ai-agents). [Desktop report discovery](src/main/java/eu/startales/spacepixels/report/SessionReports.java), [saved overlays](src/main/java/eu/startales/spacepixels/detection/SavedReportOverlays.java), [CLI object review](src/main/java/eu/startales/spacepixels/tools/cli/ObjectSteps.java).

The code review also found smaller entry-point differences. The API applies a grow-sigma clamp after Auto-Tune that the GUI does not, although the default tuner grid already keeps grow sigma below detection sigma. The batch tool loads saved visualization settings and offers GPU and card-limit overrides. The workspace CLI uses visualization defaults and has neither override. [API Auto-Tune](src/main/java/eu/startales/spacepixels/api/DefaultSpacePixelsPipelineApi.java), [batch CLI](src/main/java/eu/startales/spacepixels/tools/BatchDetectionCli.java).

### Java API capabilities missing from the CLIs (2026-12-02)

This source review compares the supported `SpacePixelsPipelineApi.run` request and result with `spacepixels-cli` and the single-directory `batchDetect` launcher (`spacepixels-batch` on Windows). Both launchers use the same Java pipeline service. The gaps are in the inputs they accept, the run policies they expose and the results they return. [Public API](API.md#official-api-surface), [workspace runner](src/main/java/eu/startales/spacepixels/tools/cli/SessionSteps.java), [batch runner](src/main/java/eu/startales/spacepixels/tools/BatchDetectionCli.java).

| API capability | CLI equivalent or gap |
|---|---|
| **Normalize an already aligned sequence and detect in one call.** `AUTO_PREPARE_TO_16BIT_MONO` converts supported XISF, RGB FITS and other supported FITS representations to unsigned mono16 FITS, then runs detection on the prepared directory. | Both detection commands use `FAIL_IF_NOT_READY`. The workspace's separate `prepare` workflow can convert supported inputs and uses Siril to align them. An already aligned sequence that only needs format conversion has no equivalent CLI workflow that converts and detects without invoking Siril. The batch launcher can detect an arbitrary directory once its frames are detection-ready. [API input preparation](API.md#input-preparation-modes), [workspace preparation](CLI.md#prepare). |
| **Choose conversion policies explicitly.** The API can add a common offset or clip negative samples to zero. It can separately refuse outliers with a diagnostic, clip extremes, or preserve all finite samples at reduced precision. | Workspace preparation answers the import prompts automatically. Where those conversion prompts apply, it chooses an offset for negative values and the first outlier option, which depends on how many pixels are outside the headroom. There is no CLI switch to select the API's policies. [API outlier policies](API.md#conversion-headroom-and-outliers), [CLI import decisions](src/main/java/eu/startales/spacepixels/tools/cli/CliImportInteraction.java), [outlier prompt ordering](src/main/java/eu/startales/spacepixels/fits/ImageScaling.java). |
| **Reject sampled calibration or alignment warnings before detection.** `failIfUncalibratedOrMisaligned(true)` makes a flagged sequence fail before tuning, detection and report export. | Both detection commands surface the warning and proceed. Parsing the warning after the command finishes cannot prevent the run or its export. [API warning policy](API.md#sampled-calibration-and-alignment-warnings). |
| **Run without exporting a report and consume the raw engine result.** `generateReport(false)` returns a `PipelineResult` without creating a detection report. Preparation and derived mask files can still be written if applicable. | Both CLIs require a report export for a new detection run. Data-only mode writes `report-data.json` and `detection_config.json`. These files expose selected findings and diagnostics. The complete raw result is available through Java, including engine stack arrays, master stars, per-frame transient collections, masks and retained faint-mover diagnostic pixels. [API results](API.md#result-object-overview), [engine result](../JTransient/src/main/java/io/github/ppissias/jtransient/engine/PipelineResult.java). |
| **Receive structured run information in process.** The API returns original and prepared directory information, frame descriptors with FITS headers, base and effective configurations, the Auto-Tune telemetry report, and typed exception causes. It also accepts a progress callback independently of debug logging. | The workspace CLI gives JSON summaries and report paths. The batch CLI prints a report path and warnings. The effective detection configuration is available on disk, and debug logging can expose tuner diagnostics and batch progress as text. Neither CLI returns the full run metadata, the typed failure details or a structured progress stream. [API results](API.md#result-object-overview), [API diagnostics and errors](API.md#error-handling), [workspace output](CLI.md#output-and-exit-codes). |
| **Set observing-site and compute options for a single call.** `DetectionRunOptions` carries a site fallback, GPU mode and GPU device ID. | Workspace `init` can set a site's code, coordinates and altitude for a workspace. The batch CLI offers `--gpu` and reads the site from application settings. Both can inherit a saved GPU device ID from `spacepixels_app.json`, with no per-invocation device selector. Workspace detection also inherits the saved GPU mode. [Run options](src/main/java/eu/startales/spacepixels/config/DetectionRunOptions.java), [workspace settings](CLI.md#settings). |
| **Control rendering for one report.** The API can set the stretch, animation speed, crop sizes, target-circle geometry, animation marker limit, CSS and enhanced-stack choice per request. | Batch can read the saved `spacepixels_visualization.json` subset, including stretch, GIF speed, crop padding, CSS and enhanced-stack choice. The saved format has no object-centric crop size, target-circle radius or stroke width, or animated-marker limit fields. Workspace detection uses built-in visualization settings plus the profile's variable-star options. The general card cap is available through batch `--max-category-items` and has no workspace `detect` counterpart. [API rendering options](API.md#run-options-and-isolation), [saved visualization fields](src/main/java/eu/startales/spacepixels/config/SpacePixelsVisualizationPreferences.java). |

**Already reachable from the CLI.** Both CLIs read a supplied detection profile with engine settings, the Auto-Tune candidate-frame limit and variable-star card limit and ordering. Both support tuning and HTML or data-only export. Batch also matches the API's fail-on-tuning-error behavior. The workspace command retries with tuning disabled and has no option to require the requested tuning to succeed. The batch tool can select off, point or trail through the existing profile flags. The workspace CLI exposes point, trailed and both on the command line. Disabling faint movers through its profile suppresses the engine stage, while the workspace command can still run and label both nominal searches. The explicit **Off** mode in F39 will give that case its own request and outcome. [Profile loading](src/main/java/eu/startales/spacepixels/config/SpacePixelsDetectionProfileIO.java), [workspace detection options](CLI.md#detect), [batch flags](API.md#limiting-report-items-per-category).

### Proposed API and CLI policy alignment (2026-12-02)

The same explicit policy should give the same result in Java, `spacepixels-cli detect` and the single-directory batch runner. Each caller can supply defaults that suit its workflow. Keep warning and proceeding as the default for sampled calibration and alignment concerns, and let callers request a stop before detection. Use separate policies for separate stages so a warning about one condition says nothing about whether other failures can be retried.

| Area | Proposed CLI option and public API mapping |
|---|---|
| Sampled calibration and alignment | Add `--on-quality-warning warn\|stop` to both detection commands. Default to `warn`. Map `stop` to the existing `failIfUncalibratedOrMisaligned(true)`. Both outcomes should identify the same measured warning. Conversion and mask preparation can occur before this check. In a workspace invocation, stop the affected session and report its failure through the existing per-session outcome. Other requested sessions can continue. [API warning policy](API.md#sampled-calibration-and-alignment-warnings). |
| Auto-Tune failure | Add `--on-auto-tune-error stop\|use-profile` and a matching typed request option. Default to `use-profile` for workspace detection and `stop` for Java and single-directory batch, matching their current intent. Apply the fallback inside the shared tuning step, then run detection once for that pass using the original profile. Record the fallback and reason. Input, detection and export errors retain their own failure stage, and cancellation ends the operation. [API tuner call](src/main/java/eu/startales/spacepixels/api/DefaultSpacePixelsPipelineApi.java), [workspace retry](src/main/java/eu/startales/spacepixels/tools/cli/SessionSteps.java). |
| Data-quality mask problems | Move mask derivation and its diagnostics into the shared pipeline. Give callers a separate `--on-mask-error warn\|stop` policy if they need to choose whether an unreadable or unusable mask should stop that session. An absent optional mask is valid. Keep the existing defaults initially for mask I/O errors, which stop workspace detection and warn in API and batch. Make the mask outcome available to the workspace JSON so it can use the shared result. Include the relevant mask inputs in the reuse check. [Mask derivation](src/main/java/eu/startales/spacepixels/detection/DataQualityAreas.java). |
| Format conversion | Expose `--input-preparation strict\|convert`, `--negative-values offset\|clip` and `--outliers stop\|clip\|preserve` on directory-based detection. Map them to the existing API preparation and conversion options. Keep detection strict by default. Conversion is for already aligned sequences and uses the API conversion service. The workspace's Siril-based `prepare` remains the alignment workflow. Apply the same conversion choices there where applicable through [F04](#f04-command-line-for-asteroid-searches-by-ai-agents). For workspace detection, only expose conversion once it can record and reuse the normalized directory as the source for downstream commands. [API preparation](API.md#input-preparation-modes), [workspace preparation](CLI.md#prepare). |
| Export and result | Add `--report html\|data\|none`, mapped to the existing API export flags. Keep the current defaults and accept the existing `--html` and `--data-only` options as aliases in their respective launchers. With `none`, return a detection summary with no report path. Workspace commands that consume reports still need an exported report. A reportless run produces no reusable report. [API results](API.md#result-object-overview). |
| Per-run settings | Share `--gpu auto\|gpu\|cpu` and `--max-category-items` from the batch tool and add `--gpu-device <id>` and `--visualization <file>` in both CLIs. Reuse the workspace `init` site arguments as per-invocation site overrides. Map these settings to `DetectionRunOptions` and `VisualizationSettings`. Explicit options take precedence over profile, workspace and user preferences. Valid FITS site metadata still takes priority, with the resolved request site as fallback. Document which rendering fields the settings file accepts. [API run options](API.md#run-options-and-isolation), [workspace site arguments](CLI.md#init). |

**Reuse the pipeline and keep the adapters small.** Resolve CLI values into the existing immutable request. The workspace adapter owns session discovery, Siril preparation, resume and per-session output. The single-directory adapter takes an input folder and preserves its existing command-line contract. Add shared option parsing or binding only for options both commands use. Keep the pipeline responsible for conversion, quality and mask decisions, tuning, detection and report export. **Both** is one run with both searches ([F39](#f39-faint-mover-modes-off-point-trail-or-both-in-one-run)), with each search's outcome reported separately. [Shared detection service](src/main/java/eu/startales/spacepixels/detection/StandardDetectionPipelineService.java), [batch runner](src/main/java/eu/startales/spacepixels/tools/BatchDetectionCli.java).

**Make outcomes usable by scripts.** Add a small shared run summary available to Java and CLI callers, with the input and prepared directories, selected search and applied settings, stage outcome and reason, warnings, tuning fallback, and any report path. The workspace CLI already emits JSON. Offer an opt-in JSON view in the batch tool and keep its existing text output as the default. Keep the full raw engine result and progress callback available to Java callers. Use existing report data and diagnostics for deeper CLI review. Reject invalid or unsupported policy flags explicitly so a requested stop cannot be silently ignored. [Java result](src/main/java/eu/startales/spacepixels/api/SpacePixelsPipelineResult.java), [workspace output](CLI.md#output-and-exit-codes).

**First implementation slice.** Start with the quality-warning flag and the tuning fallback policy because both can reuse existing checks and remove the CLI's broad retry. Compare Java and both CLIs with the same explicit policy. A quality stop ends the affected session before tuning, detection or export. A tuning fallback records its reason and runs one detection pass. An export failure is reported once, and a trail failure leaves the completed point result available. Add the optional conversion, report and rendering controls in later slices, with tests for legacy flags and defaults.

**Done (2026-12-02), with [F41](#f41-one-way-to-the-engine-for-the-gui-api-and-cli) step 2:** `--on-quality-warning`, `--on-mask-error` and `--on-auto-tune-error` in both command lines and `DetectionPolicies` in the API; the workspace command line's broad retry is gone; each run's stage outcomes in the API result and the workspace JSON. **Found on the way:** the workspace command line accepts options it does not know (a mistyped `--on-quality-warnng stop` is silently ignored), which rule 3 forbids; fixed 2026-12-02: a command refuses an option its help does not list (exit code 2), and a test checks that every option a command reads is in its help.

**Done (2026-12-02), second slice:** `--report html|data|none` (with `--html` and `--data-only` as aliases), `--gpu`, `--gpu-device`, `--max-category-items`, `--visualization <file>` and the site options in both command lines (`RunArguments`, shared), the conversion options `--input-preparation strict|convert`, `--negative-values offset|clip` and `--outliers stop|clip|preserve` in `batchDetect` (`ConversionArguments`), and its opt-in `--json` summary from the stage outcomes. `spacepixels-cli detect` keeps strict input: converting a workspace session belongs to `prepare` (F04). Reuse by recorded settings in `spacepixels-cli detect` done 2026-12-02 (`run.json` beside each report).

**Consolidated (2026-12-02).** `spacepixels-cli detect` now handles both workspace sessions and direct folders. Conversion defaults to `convert` in both forms, and CLI output is JSON. The `batchDetect` launcher was retired. See [CLI usage](CLI.md#detect) and the [follow-up review](#f43-detection-alignment-follow-up).

## F43. Detection alignment follow-up

**Review (2026-12-02).** Standard detection in the window, Java API and CLI converges on `DetectionOperation` as planned in [F41](#f41-one-way-to-the-engine-for-the-gui-api-and-cli). The review reproduced these issues after the retirement of `batchDetect`. The fixes below are proposals. [Shared operation](src/main/java/eu/startales/spacepixels/detection/DetectionOperation.java).

1. **High — Report reuse bypasses stop policies.** In a workspace, run detection on frames with a calibration warning, then rerun with `--on-quality-warning stop`. The CLI returns exit code 0 and `already detected`. It also reuses a report generated after an Auto-Tune failure under `use-profile` when the next request uses the default `stop`. Adding `--again` makes both requests stop. Compare the requested policies and effective settings with the recorded inputs and stage outcomes before reuse. Include frame and mask changes in invalidation. Verify that an unchanged compatible report still resumes and that stricter requests take effect without `--again`. [Workspace detection and run records](src/main/java/eu/startales/spacepixels/tools/cli/SessionSteps.java).

2. **High — Converted sessions lose saved exclusions and their reports are undiscoverable.** On an aligned 32-bit FITS workspace session with one drawn exclusion, `detect` wrote a report under the new mono16 folder and ran without that exclusion. The next `objects` command returned `No detection report: run 'detect' first`. Resolve the metadata applicable when conversion preserves frame geometry in the shared preparation stage, including the saved exclusions from [F32](#f32-excluded-areas-for-runs-on-converted-copies). Record the detected frame folder so downstream workspace commands find the report and use the exact frames that produced it. Verify the exclusion in the resulting run and check that `objects` finds the report. [Conversion](src/main/java/eu/startales/spacepixels/detection/DetectionInputPreparation.java), [workspace report discovery](src/main/java/eu/startales/spacepixels/tools/cli/WorkspaceSession.java).

3. **Medium — Mask failures lose their stage outcome.** A matching mask without registration or a plate solution was marked `completed`, and the CLI proceeded under `--on-mask-error stop`. An unsupported mask pixel type with registration present stopped the run, but the API wrapper unwrapped the typed stop and the CLI returned a generic failure. Give masks that cannot be placed an explicit outcome and apply the configured policy. Preserve the typed stop and original cause through the Java API so the CLI can report `stopped` at the masks stage. Exercise absent masks, unplaceable masks and unreadable masks under both policies. [Mask derivation](src/main/java/eu/startales/spacepixels/detection/DataQualityAreas.java), [mask policy](src/main/java/eu/startales/spacepixels/detection/DetectionOperation.java), [API adapter](src/main/java/eu/startales/spacepixels/api/DefaultSpacePixelsPipelineApi.java).

4. **Medium — A later Off report hides earlier point findings.** With a Both report containing `FM1` and `FT1` followed by an Off report, the default selector takes the Off report as its point source. It keeps `FT1` and drops `FM1` from the Both report. Select report coverage independently for ordinary tracks, point movers and trailed movers. Verify Both followed by Off, a later single-mode report, and explicit report selection. [Report selection](src/main/java/eu/startales/spacepixels/tools/cli/ObjectSteps.java).

**Verification.** All four findings were reproduced with synthetic fixtures against the current Java sources. The focused API, CLI, detection, report and profile suite passed 59 tests, and the archive CLI launcher answered `help detect`. Native installer upgrades, live GUI behavior and real-data parity remain unverified.

### Proposed way forward

1. **Check report reuse against the current request.** Version `run.json` and record the requested policies, actual stage outcomes, and a fingerprint of relevant inputs and settings, including frames, masks, sidecars and conversion options. Reuse a report only when its input and settings record matches and its outcomes satisfy the new policies. A calibration warning blocks reuse under `--on-quality-warning stop`, and an Auto-Tune fallback blocks reuse when the request requires tuning to succeed. Older records with missing information trigger a fresh run. Verify that an unchanged compatible report still resumes, changed inputs invalidate it, and stricter requests take effect without `--again`.

2. **Preserve metadata and record the detected frames.** When shared preparation converts a sequence while preserving its frame geometry, carry forward the exclusions and applicable catalogue, plate correction, and predictions. Use the source-to-converted filename mapping for metadata keyed to individual frames. The workspace records the resulting frame folder and report path together. Commands such as `objects` and `stamps` resolve that pair and read the exact frames used for detection. Verify that a drawn exclusion still applies after conversion and that workspace commands find and use the new report.

3. **Apply the mask policy to a typed outcome.** Distinguish no applicable masks, masks successfully applied, and masks found but unreadable or impossible to place. Record the first as skipped and the second as completed. In the failure case, `warn` records a warning and continues, while `stop` ends the run before tuning or detection. Preserve the stage and original cause through the Java API so the CLI can emit `stopped` at `masks` without parsing exception text. Verify absent, successfully applied, unplaceable and unreadable masks with both policies.

4. **Select report sources by coverage.** Use one selector across workspace commands to choose sources independently for ordinary tracks, point faint movers and trailed faint movers. An Off run can supply ordinary tracks while an earlier Both run still supplies `FM#` and `FT#`. A later Point run replaces the point source alone. A partial trail search leaves an earlier completed trail source eligible. Explicit `--report` selects the named report. Verify Both followed by Off, a later single-mode run, a partial search, and explicit selection.
