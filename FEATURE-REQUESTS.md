# Feature requests

New or changed functionality for SpacePixels: what the application does, as opposed to how its code is organised. Design and refactoring work is in [DESIGN-IMPROVEMENTS.md](DESIGN-IMPROVEMENTS.md). Detection and photometry algorithm proposals belong to JTransient's [feature requests](../JTransient/FEATURE-REQUESTS.md), and solver features to JPlateSolve's [feature requests](../JPlateSolve/FEATURE-REQUESTS.md).

A request is a proposal until the maintainer decides on it. A settled choice is marked **Decision (made)** and kept in the maintainer's words, followed by what that choice resolves. Points that are still open stay listed as decision points. Remove requests when implemented or closed; describe implemented behaviour in [MANUAL.md](MANUAL.md) and the developer documentation, and use git history for the proposal and its reviews.

| ID | Request | Status |
|---|---|---|
| [F04](#f04-command-line-for-asteroid-searches-by-ai-agents) | Command line for asteroid searches by AI agents | Stages 1 and 2, recover and identify implemented 2026-11-30; masks and batch remain; stage 3 (general use) proposed |
| [F09](#f09-consolidated-super-report-for-iterative-runs) | Consolidated "super report" for iterative runs | Retained for future work; the matching policy is to be proposed. |
| [F23](#f23-fixed-camera-and-all-sky-sequence-analysis) | Fixed-camera and all-sky sequence analysis | Analysed 2026-11-02: streaming design proposed; needs camera details and sample data |
| [F24](#f24-calibrated-magnitudes-for-variable-stars) | Calibrated magnitudes for variable stars | Reviewed 2026-11-03; estimated-G scope proposed, implementation deferred |
| [F32](#f32-excluded-areas-for-runs-on-converted-copies) | Excluded areas for runs on converted copies | Workspace runs in place; direct conversion still loses saved exclusions (F43) |
| [F33](#f33-mpc-observation-export-and-find_orb) | MPC observation export and Find_Orb | Decided 2026-11-14: Asteroids & Comets window, five stages; stage 1 done, stage 2 next |
| [F34](#f34-moving-object-light-curves-and-rotation-periods) | Moving-object light curves and rotation periods | Decided 2026-11-14: part of F33, with JTransient MP-1 (stage 5) |
| [F35](#f35-raw-colour-frames-in-the-viewers) | Raw colour frames in the viewers | Left for later (2026-11-24); the rest of the Bayer-metadata request is implemented |
| [F37](#f37-data-quality-masks-and-a-session-exclusion-mask) | Data-quality masks and a session exclusion mask | First version implemented 2026-11-30 (DECam masks); download and other formats remain |
| [F38](#f38-agent-board-the-agent-shows-results-and-the-user-reviews-them) | Agent board: the agent shows results and the user reviews them | Step 1 implemented 2026-12-01: board and review files, Board window (Agent ▾), `spacepixels-cli board` with orbit-following blinks; later steps proposed |
| [F39](#f39-faint-mover-modes-off-point-trail-or-both-in-one-run) | Faint-mover modes: off, point, trail or both in one run | Done 2026-12-02: engine mode, separate FT# category and report, GUI selector, profile migration, FT viewer layer, single-run CLI `--search` |
| [F40](#f40-sessions-with-changing-transparency-and-seeing) | Sessions with changing transparency and seeing | Noted 2026-12-02 from the DECam nights of 22–24 May 2023; proposals, not decided |
| [F41](#f41-one-way-to-the-engine-for-the-gui-api-and-cli) | One way to the engine for the GUI, API and CLI | Done 2026-12-02: rules in DEVELOPER.md, one detection operation, shared Auto-Tune, preparation and quality stages; workspace operations command-line-only by decision |
| [F42](#f42-the-same-capabilities-and-policies-in-the-api-and-the-cli) | The same capabilities and policies in the API and the CLI | Implemented 2026-12-02: policies, stage outcomes, shared run options, conversion, JSON and reuse; see F43 for review findings |
| [F43](#f43-detection-alignment-follow-up) | Detection alignment follow-up | Open: mask revalidation, report reuse, prepared-folder compatibility, conversion metadata, and CLI documentation |
| [F44](#f44-own-registration-when-siril-fails-in-crowded-fields) | Own registration when Siril fails in crowded fields | Implemented 2026-12-04: frames Siril skips for star matching are registered by SpacePixels (67 of 68 on A1j); end-to-end check open |
| [F45](#f45-faster-and-more-resilient-solar-system-predictions) | Faster and more resilient solar-system predictions | Requested 2026-12-03; stage 1 (User-Agent, one JPL request at a time, retries, timings) implemented 2026-12-03; stages 2–4 proposed |
| [F46](#f46-prepared-import-layout-intermediate-cleanup-and-data-quality-mask-handling) | Prepared import layout, intermediate cleanup and data-quality mask handling | Decided 2026-12-04; one shared preparation (window and CLI, `prepared_<timestamp>` layout, cleanup prompt) once-only masks with Refresh, the alignment check of every frame, own alignment without Siril, the F44 fallback and the B1m detection comparison done |
| [F48](#f48-excluding-frames-and-finding-frames-with-many-false-detections) | Excluding frames, and finding frames with many false detections | Implemented 2026-12-04: Use column and `exclude`, uneven-sky flag in quality control, frame check and board after detection |
| [F49](#f49-closing-the-cli-orbit-refinement-and-mpc-export-loop) | Closing the CLI orbit-refinement and MPC export loop | Proposed 2026-12-05: recovered/board positions in orbits and export, shared `trkSub`, persisted faint-mover sub-stacks, and pre-export safeguards |
| [F50](#f50-cli-efficiency-external-request-reduction-and-correctness-fixes) | CLI efficiency, external request reduction, and correctness fixes | Proposed 2026-12-05: deduplicate `identify` JPL/SkyBoT/Horizons calls, skip pixel inspection in read-only steps, eliminate redundant orbit fits and frame reads, and fix CLI edge cases |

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

Workspace detection now runs in place on the prepared unsigned 16-bit monochrome frames. The desktop imports RGB FITS through monochrome conversion. Direct folder detection can still convert an already-aligned sequence into a new folder and lose its saved exclusions. That case is reproduced in [F43](#f43-detection-alignment-follow-up).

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
- Re-deriving when masks are added or change: today the user removes all areas and imports again (addressed by **Refresh from masks** in [F46](#f46-prepared-import-layout-intermediate-cleanup-and-data-quality-mask-handling)).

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

### Completed steps

1. ~~Agree the rules and add them to DEVELOPER.md~~ (done 2026-12-02: [Entry points to the engine](DEVELOPER.md#entry-points-to-the-engine)).
2. ~~Make detection one operation~~ (done 2026-12-02): `DetectionOperation` runs preparation, masks, the quality check, Auto-Tune, detection and the report with `DetectionPolicies` or deciders and records each stage's outcome. The window's **Detect Moving Targets**, iterative detection passes and the Java API call it. The CLI goes through the Java API. The CLI takes `--on-quality-warning`, `--on-mask-error` and `--on-auto-tune-error` ([F42](#f42-the-same-capabilities-and-policies-in-the-api-and-the-cli)). Policies are typed request options with recorded stage outcomes, and every entry point applies the grow-sigma limit after Auto-Tune.
3. ~~Do the same for iterative detection and for standalone quality control and Auto-Tune~~ (done 2026-12-02): `AutoTuneStage` is the one Auto-Tune (the detection operation, the window's **Auto-Tune**, iterative detection); iterative detection uses the operation's `prepareFolder` (raw-colour refusal, conversion, data-quality masks) and `checkQuality`, and its passes run the operation; standalone quality control was already one service, `QualityControlService`.
4. ~~Decide which workspace operations become public API~~ (decided 2026-12-02: command-line-only for now, recorded in DEVELOPER.md).

**Decisions (made, 2026-12-02)**, with "Lets complete F41 and F42 first so that we have a clean design behind" before F39 and F40:

- **Workspace operations stay command-line-only for now** (prepare, solve, identify, objects, link, recover, export, board), documented as such with the reason under rule 8: the workspace layout is their contract. A public Java API is added per operation when a program needs it.
- **Iterative detection** moves onto the shared operation (same stages, policies and outcomes) and stays a window feature; API and command-line entries come when there is a use for them.
- **The window's standalone Auto-Tune** uses the shared Auto-Tune stage (candidate pool, tuner, grow-sigma limit, outcome); its live view and its choice to apply the result stay as the window's presentation around it.
- **Reuse in `spacepixels-cli detect`** compares the report's recorded settings (effective profile values, Auto-Tune level, compute mode, report kind) and its stage outcomes with the request, not only file times; skipped or partial searches are not reused, and a data-only report does not satisfy an `--html` request.

**To decide:** whether the GUI's live-session values (unsaved edits, the session's sidecars in memory) become an input snapshot passed to the shared pipeline, as proposed; which workspace operations become public API.

## F42. The same capabilities and policies in the API and the CLI

**Request (2026-12-02).** From [F41](#f41-one-way-to-the-engine-for-the-gui-api-and-cli): "We should also align in terms of functionality, what you can do from the API and the CLI."

**Implemented (2026-12-02).** `spacepixels-cli detect` handles workspaces and direct folders through the Java API. Both forms expose explicit quality, mask and Auto-Tune policies, per-run compute, observing-site and visualization options, HTML/data-only/no-report export, and JSON stage outcomes. Direct folders can be converted during detection. Workspace conversion belongs to `prepare`, and detection runs in place. Workspace reports carry a versioned `run.json` for policy-aware reuse. The `batchDetect` launcher was retired. [CLI reference](CLI.md#detect), [Java API](API.md).

## F43. Detection alignment follow-up

**Review (2026-12-02).** The previous workspace policy-reuse, mask outcome and report-coverage cases are covered by the current tests. The findings below cover the current CLI and monochrome import changes.

1. **High — Existing prepared workspaces lose access to their reports.** `PreparedFolders.latest` dropped the former `aligned/` and `spacepixels_prepared_*/aligned/` layouts, including runs inside a conversion folder. With five unsigned 16-bit monochrome frames and a completed legacy manifest, `inventory` showed `prepared: null` and `objects` returned exit 3 asking for detection. The existing report was still on disk. The agent board also uses this lookup. Recognize compatible legacy folders or provide a migration that preserves reports and their paths. [Prepared folder lookup](src/main/java/eu/startales/spacepixels/preparation/PreparedFolders.java#L25), [report discovery](src/main/java/eu/startales/spacepixels/tools/cli/WorkspaceSession.java#L96).

2. **High — Workspace reuse can miss changed detection inputs.** `run.json` fingerprints `frame_*.fit`. The importer reads all supported FITS files with the same extension in the folder. After a five-frame run, adding `extra.fit` returned `already detected` and reused the five-frame report. The same request with `--again` exported a six-frame report. The workspace frame count, reuse fingerprint and detection need the same ordered input list. [Run fingerprint](src/main/java/eu/startales/spacepixels/tools/cli/SessionSteps.java#L668), [FITS discovery](src/main/java/eu/startales/spacepixels/fits/FitsInput.java#L39).

3. **High — Saved mask exclusions bypass `--on-mask-error stop` after a mask changes.** A first run placed a valid mask and saved five derived exclusions. Replacing the mask with one of an unsupported pixel type invalidated report reuse. The fresh run still succeeded under `stop` and reported `no data-quality masks` because saved derived areas short-circuited mask processing. Removing the saved exclusions made the same request stop at `masks` with exit 2. Associate derived areas with the frames, placement and masks that produced them, and revalidate them when those inputs change. Preserve drawn areas during rederivation. [Mask short circuit](src/main/java/eu/startales/spacepixels/detection/DataQualityAreas.java#L65), [mask policy](src/main/java/eu/startales/spacepixels/detection/DetectionOperation.java#L394).

4. **High — Direct detection drops saved exclusions during conversion.** `detect --folder` with its default conversion accepted five aligned float FITS frames with a drawn exclusion in `excluded_areas.json`. Its report lacked the exclusion because detection read the sidecar only beside the new monochrome copies. The same folder change affects other sidecars read beside the prepared frames. Resolve and validate applicable metadata when conversion preserves geometry, and verify that the report uses it. [Frame conversion](src/main/java/eu/startales/spacepixels/detection/DetectionInputPreparation.java#L119), [exclusion lookup](src/main/java/eu/startales/spacepixels/detection/ExcludedAreas.java#L157), [report metadata](src/main/java/eu/startales/spacepixels/report/ReportRunContext.java#L24).

5. **Medium — An interrupted preparation can be accepted as complete.** The final `prepared_<timestamp>` directory is created before any frames are moved or copied. Its manifest arrives after the frames, and discovery accepts a missing manifest. A scratch folder with one prepared frame and no manifest was selected by `inventory`, and `prepare` returned `already prepared` with one frame. Publish the completed directory in one step and require a completed manifest for generated folders. [Preparation publication](src/main/java/eu/startales/spacepixels/tools/cli/SessionSteps.java#L164), [completion check](src/main/java/eu/startales/spacepixels/preparation/PreparedFolders.java#L32).

6. **Low — Help and the manuals still describe removed behavior.** Workspace `detect` accepts `--input-preparation convert` and still exits 3 on unprepared input, asking for the separate `prepare` command. The help synopsis also presents direct-folder scaling flags as workspace detection options. The CLI overview advertises the former prepared layouts, and the manual still promises a second `_16bit_color` folder for compressed RGB import. Make option scope explicit, reject explicit conversion and scaling options where they cannot take effect, and update the layout and import examples. [Workspace detection](src/main/java/eu/startales/spacepixels/tools/cli/SessionSteps.java#L484), [CLI overview](CLI.md#L37), [manual](MANUAL.md#L64).

**Verification.** The first five findings were reproduced with synthetic FITS fixtures. Gradle `test installDist` passed (1,210 tests reported, six skipped), and the installed Windows CLI launcher answered `help detect`. This review used synthetic data and headless tests.

**Follow-up resolution (2026-12-02):**
- Fixed #2 (`RunRecord.inputsFingerprint` and workspace frame count now cover all image files `FitsInput.list` reads, not just `frame_*.fit`).
- Fixed #5 (`publishPrepared` stages into `_preparing_<timestamp>` and renames atomically to `prepared_<timestamp>` once frames and `preparation.json` are in place; `PreparedFolders.latest` requires a `COMPLETED` `preparation.json` for `prepared_*` folders).
- Fixed #6 (workspace `detect` rejects `--input-preparation`, `--negative-values` and `--outliers` with exit code 2 when `--folder` is omitted; updated `Help`, `CLI.md` and `MANUAL.md`).
- Closed #1 (intentional break for unreleased CLI workspaces — no backwards compatibility needed), #3 (saved-derived short-circuit avoids re-warping large mask sets on every run), and #4 (SpacePixels never creates `excluded_areas.json` or sky sidecars on unconverted inputs; `dq_masks/` walks up parent folders).

## F44. Own registration when Siril fails in crowded fields

**Request (2026-12-03).** "Please add a feature request to register the frames ourselves if Siril fails with that limit."

**Observed.** The DECam A1j session of 7 May 2021 is a single CCD in a field about 13° from the Galactic plane, toward the bulge: 183 exposures of 120 s over 7.5 hours. Siril's two-pass registration found its maximum of 2000 stars in every frame ("The number of stars has capped, readapting threshold and filtering"), and then star matching failed: none of its five reference trials aligned half the frames, and only 16 of 183 frames were kept. The night was partly cloudy (archive zero points 24.9–31.3 mag), but the cloud is not the cause. With only the 84 clearest frames, Siril still kept 16 to 17. Siril did no better with a higher star threshold (`setfindstar -sigma=4`) and fewer matching stars (`register -maxstars=500`). Consecutive clear frames, a few arcseconds apart, also failed. Preparation still ended as `prepared` with the decision "Proceed Anyway". Detection then ran on 16 frames, two from early in the night and the rest about five hours later.

**Why it fails (measured 2026-12-03 on the 84 clear frames).** Siril does not reject a frame for having too many stars. It keeps the 2000 brightest ("Limiting to 2000 brightest stars"), and these lists are good. Siril's own `findstar -maxstars=2000` kept 1946–1951 of the true 2000 brightest in each frame. A frame shared 1800–1950 of its stars with the reference whether it registered or not. The rejections come from star matching: "Cannot perform star matching: try #3", or twice "Not enough star pairs". When matching succeeds it is decisive: 1000–1370 pairs, all inliers, scale 1.000, rotation under 0.01°.

What separates the two groups is the order of the very brightest stars. The 15 registered frames shared a median 45 % of their 20 brightest stars and 73 % of their 60 brightest with the reference. The 68 failed frames shared 10 % and 14 %, though 79 % of their 200 brightest. They also had wider stars: median FWHM 6.6 px against 5.7 px for the registered frames and 5.8 px for the reference. Siril's triangle matching starts from the brightest stars. A crowded chip has many stars near saturation, and which of them pass the fit, and in what order, changes with the seeing, so the triangles do not correspond.

The number of stars decides whether this happens. With the same frames cut to 1024 × 1024 (285–685 stars each, same star density), all 84 registered. With 2046 × 2400 cuts (most frames at 2000 stars), 17 registered; with 2046 × 3200 cuts, 11. A selection box (`boxselect`) is ignored by script registration, single-pass or two-pass.

**Decision (made, 2026-12-03).** The maintainer asked: "How can we identify that we fall into this Siril issue with good certainty? Because there may also be legit reasons for Siril failing." They agreed to the rule below: "Yes sounds good, this should also work for the GUI when we use Siril."

- **Siril's log only decides whether to try the fallback; our own match decides whether to accept a frame.** Log messages can change between Siril versions, and a share-of-frames threshold such as "more than half left out" cannot tell crowding from cloud. On the full A1j night, cloud alone would drop about half the frames. A crowded field that loses only a fifth of its frames would never reach that threshold.
- **Every entry point.** The fallback is part of the shared preparation stage ([F41](#f41-one-way-to-the-engine-for-the-gui-api-and-cli) rule 1). The GUI's Siril alignment, the API and `spacepixels-cli prepare` get it alike.

**The rule:**

1. **Trigger.** Siril left out at least one frame with a star-matching reason: "Cannot perform star matching" or "Not enough star pairs". Reasons such as too few stars found are not a trigger. Siril's star limit being reached ("The number of stars has capped", "Found 2000 … stars") supports the diagnosis but is not required. Only the left-out frames are matched again, which costs seconds per frame.
2. **Accept a frame only on an unambiguous fit.** All of these must hold:
   - many matched stars, for example at least 100 and at least a quarter of the frame's stars;
   - small residuals, for example an RMS of 0.3 px or less;
   - a transform consistent with the session: scale within 1 %, and rotation and scale close to those of the frames Siril registered.

   On A1j, the frames Siril failed matched 1800–1950 of their 2000 brightest stars. The one bad clear frame matched 13. Cloud, trailing or a different field cannot produce hundreds of consistent matches, so frames dropped for those reasons stay dropped.
3. **Agree with Siril first.** Our matcher is also run on a few frames Siril registered. Its transforms must agree with Siril's within about 0.1 px. If they do not, the fallback is not used for that session, and the outcome says why.
4. **Frame quality stays separate.** Registration only places a frame. Quality control and the [Transparency Check](MANUAL.md#transparency-check) decide whether a cloudy or trailed frame is used, as they do for frames Siril registers.
5. **Never silent.** `preparation.json`, the GUI, the report and the CLI JSON list each recovered frame with Siril's reason and the match statistics (matched stars, RMS, transform), and record the registration engine.

**Proposals for the implementation (not decided):**

1. **Matching.** Detect stars with JTransient's star extraction. Find the offset (and rotation) by voting over pairs of bright, unsaturated, well-spread stars, then refine with a least-squares similarity or affine fit over all matches. Unlike Siril's triangles, this does not depend on the order of the brightest stars. In a Python check on A1j, offset voting found the shift for 82 of the 83 clear frames. Resample onto the reference frame's grid with the interpolation Siril uses (`seqapplyreg -interp=linear`). Scope: frames of one session, scale near 1, small rotation. A meridian flip (180°) and wide-field distortion beyond an affine fit are declined and reported, not solved.
2. **Alternatives.**
   - Siril on a central crop with fewer than 2000 stars, which registered every A1j frame, with its transforms applied to the full frames. Cheaper, but it relies on reading Siril's sequence file and fails where even a crop is too crowded.
   - Registration from the frames' own WCS, for archive data whose frames all carry one. Crowding does not matter, and the plate solve and plate correction afterwards check it.
3. **Same output and checks as Siril.** The same `prepared_<timestamp>` layout and `preparation.json`, the same registration quality check (JTransient [registration quality](../JTransient/FEATURE-REQUESTS.md#pt-5-registration-quality-and-shared-jitter-tolerances)) and frame rejection. The engine part belongs in JTransient beside the registration quality check, and the preparation stage in SpacePixels calls it.
4. **Test data.**
   - A1j, at full length and with the clear frames only.
   - The reference datasets that Siril registers: forcing the fallback must give transforms within a few hundredths of a pixel of Siril's.
   - A cloudy session (DECam 23–24 May 2023): frames dropped for cloud must stay dropped or fail quality control.
   - A non-crowded DECam session.

**Open questions:** the exact acceptance limits (matched stars, RMS), to be set from the test data; whether WCS-based registration should also be offered when Siril succeeds, since it is faster for archive data.

**Status (2026-12-04): implemented** (see [F46](#f46-prepared-import-layout-intermediate-cleanup-and-data-quality-mask-handling) for the shared preparation it runs in).

- JTransient's `StarRegistration` (offset voting with a pair-vote rotation, then affine and homography least squares) agrees with Siril on the frames Siril registered:
  - A1j: 0.061 px median of each frame's largest difference at the corners and centre (worst 0.125 px).
  - B1m: 0.080 px (worst 0.118 px).
- `preparation.SirilMatchingFallback` runs after Siril in every monochrome preparation, in the window and the CLI.
  - It reads the images Siril's log skipped for "Cannot perform star matching" or "Not enough star pairs" and registers them on Siril's reference (the image whose registration is the identity).
  - It accepts a frame with at least 100 matched stars and 25 % of the stars, a residual of at most 0.3 px and a scale within 0.5 % of 1.
  - It resamples the frame bilinearly into Siril's own `r_` file and adds the homography to Siril's registration, so the writer, the manifest (`registeredBySpacePixels`) and the masks treat it as Siril's.
  - Each frame tried is named in the preparation details.
- **A1j, Siril's own 84-frame sequence:** Siril registered 16; the fallback registered 67 of the other 68 in 44 s. The one left out (image 63) matched no shift.
- While wiring it in, the registration of calibrated lights is now read from `pp_lights_.seq`, which their registration writes; before, `lights_.seq` was read, and calibrated preparations had no `sourceToAligned`.
- Checked end to end through `spacepixels-cli prepare` on the full A1j session (2026-12-04): Siril registered 16 frames and the fallback the other 68; all 84 are within 0.12 px of each other. The detection comparison of the two aligners is under [F46](#f46-prepared-import-layout-intermediate-cleanup-and-data-quality-mask-handling).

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

1. **A failed JPL field search ends the whole fetch.** When `sb_ident.api` fails (HTTP 500/400, or the 5-minute timeout, up to 10 minutes with one retry), [SolarSystemClient](src/main/java/eu/startales/spacepixels/solarsystem/SolarSystemClient.java#L273-L286) records the failure and returns without asking SkyBoT or Horizons. This is deliberate ("Without the main search the result would be incomplete"). For a search for new objects, incomplete predictions turn known objects into "no known match", the route to a false discovery. On 2026-12-03 it left two DECam sessions (2025-10-26 g and r) with no predictions at all: one HTTP 500 and one 300 s timeout. SkyBoT fails too: on the A1j session the same day, it "answered without a list of objects" while JPL worked.
2. **The JPL field searches dominate the time, not Horizons.** `identify` over 17 DECam sessions on 2026-12-03 took about 90 minutes, 5–17 minutes per session. Each session asked Horizons for only 0–10 objects: B1i S19 took about 17 minutes with 3 Horizons requests. The time went into `sb_ident`: the field search and the 5° near-Earth-object sweep without a magnitude limit (**Identify all**, [KnownObjectIdentification](src/main/java/eu/startales/spacepixels/mpc/KnownObjectIdentification.java#L102-L120)), plus any silent timeout and retry. The log does not show which of the two searches is slow, because the fetch steps record no elapsed time.
3. **Neighbouring sessions repeat the same searches.** Sessions from the same night and exposures, such as the 8 DECam B1i CCDs of 28 August 2022, each send their own `sb_ident` searches for adjacent fields. Their Horizons requests are often for the same bodies. A run over all of a mosaic's CCDs, about 60 for DECam, would repeat them 60 times. The Fair Use Policy asks clients to cache and reuse results.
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

The DECam `identify` measurement with step times is still to be repeated. The stage as proposed:

1. **Stage 1: identification, serialisation, retries and timing.**
   - **One User-Agent for every SpacePixels HTTP client:** `SpacePixels/<version> (+https://github.com/ppissias/SpacePixels)`, with the version from `BuildInfo.version("spacepixels")`. The form follows HTTP's `product/version (comment)` syntax (RFC 9110), and the repository URL is the contact information. A personal e-mail address is not added. The repository must stay public so the contact works. It covers `SolarSystemClient`, `ReportLookupUpstreamClient`, `SkyCatalogueClient`, `MpcItfCatalog`, `AdesValidation`, `MpcTestSubmission` and the release check. Keep `-from=SpacePixels` on all SkyBoT URLs.
   - **One request at a time to JPL SSD** across the process: one shared gate for `SolarSystemClient`, `ReportLookupProxyServer` and the station checks. Separate SpacePixels processes are not covered. Document that, and consider a lock file only if overlapping processes turn out to matter.
   - **A shared `HttpClient`**, for connection reuse.
   - **Backoff on Horizons and the report's lookups:** a wait and a second try on HTTP 500/503 and timeouts, with growing waits, as the field search already does. Honour `Retry-After` if JPL ever sends it. Never retry in a tight loop.
   - **Elapsed time per fetch step** in `fetchSteps` and the CLI JSON, so slow searches are measured, not guessed. Then repeat the DECam `identify` measurement before choosing among the stages below.
2. **Stage 2: SkyBoT as the fallback, with partial predictions marked.**
   - **When JPL's field search fails, ask SkyBoT, and still refine its objects with Horizons.** This gives nearly the full result: only the 5° near-Earth-object sweep is lost. The reverse also holds: when SkyBoT fails, JPL's result is kept as now.
   - **Mark such predictions as partial** in `fetchSteps`, `problems`, `source` and the session's predictions file, and name what is missing: the near-Earth-object sweep, or JPL's or SkyBoT's list. `identify`, `objects`, the report and the agent board must respect it. No object of such a session is classed as new on that basis. The next `solve` or `identify` asks the failed service again.
   - SkyBoT can run at the same time as `sb_ident`, since they are different hosts and organisations, with one request in flight per host. The gain is small, because SkyBoT answers in seconds. The fallback is the important part.
   - Check live whether SkyBoT accepts geographic coordinates for `-observer`; its documentation describes only location codes. Until then, sites without an IAU code keep the geocentre fallback for SkyBoT.
   - Evaluate SkyBoT's `Err (arcsec)` field (a 1σ uncertainty from ASTORB, unlike Horizons' 3σ) for diagnostics, or as a conservative tolerance when Horizons is unavailable. Never mix 1σ and 3σ in the report.
3. **Stage 3: share and reuse results.**
   - **Group sessions of the same night (first).** In a workspace run (`solve`, `identify`), sessions with overlapping times whose fields lie close together, such as the CCDs of one mosaic exposure, share one `sb_ident` search over their combined footprint. Each session keeps the objects that cross its own field. For DECam B1i that is 8 times fewer field searches; for an all-CCD night, about 60 times fewer.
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
- The DECam workspace as the speed benchmark: `identify` over all sessions before and after Stages 1 and 3, with elapsed time per step.
- For Stage 4: scan time and peak memory on the full catalogue, and positions and magnitudes compared with Horizons on a current session and on a multi-year archive session.

**Open questions:**

- Whether the SkyBoT fallback is automatic (recorded in `problems` and `fetchSteps`), as proposed, or a policy, and whether a "SkyBoT first" fast mode is wanted.
- Whether the repository URL is the wanted contact in the User-Agent, or a project contact page or address.
- How close in time and on the sky sessions must be to share a field search.
- For Stage 4, MPC or JPL elements, and the epoch gap beyond which local predictions defer to SkyBoT and JPL.

## F46. Prepared import layout, intermediate cleanup and data-quality mask handling

**Request (2026-12-04).** Align GUI import and `spacepixels-cli prepare` for datasets with data-quality masks (`dq_masks/`, currently DECam Community Pipeline masks and ready for future formats using the same folder structure), both when a dataset needs format conversion and alignment (for example 32-bit FITS) and when an already-16-bit dataset needs no conversion.

**Decisions (made, 2026-12-04):**

- "After import, the GUI should ask if we would like to remove all intermediate files if conversion took place. and in case we click yes, it should only keep the final 16-bit files."
- "The final directory with the 16 bit images, should be directly inside the source folder if a conversion was applied."
- "1. Directly in the original folder. It should ask about the cleanup."
- "2. There should be a button refresh from masks in the preview frame near the area where we can specify the exclusion mask."
- "3. Yes it's a good idea, for consistency." (CLI `prepare` also derives `excluded_areas.json` right after publishing the prepared folder.)
- "4. I don't have a format in mind, this is future work." (Additional mask formats remain deferred under [F37](#f37-data-quality-masks-and-a-session-exclusion-mask).)

**Decisions, second round (2026-12-04).**

- **One preparation implementation for the GUI and the CLI**, following DEVELOPER.md principle 5 and entry-point rule 1. The pixel conversion is already shared (`FitsPreparation.standardizeFile`, which `FitsPreparationParityTest` pins). The steps around it are not:
  - The GUI uses `FitsBatchService` with `_uncompressed/` and `_16bit_converted/`, a separate decompression step, and nesting.
  - The CLI uses `DetectionInputPreparation` with `_spacepixels_prepared_mono16_<ts>/` and decompresses and converts in one step.
  - Both will use one shared preparation operation. The GUI's prompts become deciders.
- **The CLI's folder conventions** are used everywhere. Intermediates go directly in `<source>/`. Siril's run folder is `<source>/spacepixels_prepared_<ts>/`. The final folder is `<source>/prepared_<ts>/`, published through staging.
- **Cleanup.** The CLI keeps automatic cleanup, with `--keep-intermediates` to keep the folders. The GUI asks, and explains which folders are intermediate.
- **Whether to align.** The CLI no longer aligns unconditionally. It uses the same check as the GUI, which must measure every frame, not a sample; the sampled check can miss shifts, which is why the CLI always aligned.
- **SpacePixels' own alignment.** It is used when Siril is not installed, and as the [F44](#f44-own-registration-when-siril-fails-in-crowded-fields) fallback when Siril fails, in the GUI and in the CLI. It is verified against Siril on several datasets, comparing transforms and detection results.
- **Siril first** when it is installed; SpacePixels' own alignment is the fallback. Raw colour (Bayer) frames are handled by Siril only.

**Status (2026-12-04).**

- **Done: one preparation for the window and the CLI** (`preparation.SessionPreparation`). The window's own conversions (`FitsBatchService` decompress/convert and the importer's format prompts) are removed.
  - Working folders go directly in `<source>/`. The final folder is `<source>/prepared_<timestamp>/`, or `<source>` itself when nothing changed. A conversion without alignment is published there too (`frame_NNNNNN.fit` in frame order, `preparation.json` with `"aligned": false`), which resolves review issue 2.
  - Siril's `preparation.log` moves into the final folder.
  - The window asks about the remaining working folders, with their sizes, and offers the earlier prepared folder when a prepared source is imported again.
  - `RESTORED_KEYS` includes `EXPNUM`, `DETPOS`, `CCDNUM` and `FWHM`.
  - Checked on six real DECam frames through both entry points.
- **Done: the masks.**
  - `excluded_areas.json` records `masksApplied`. Every change of the areas keeps it, and Remove all keeps it in a file with no areas. `DataQualityAreas.apply` skips once it is set (or when derived areas exist, for older files), so neither import nor `detect` brings removed areas back.
  - Masks that cannot be placed yet do not set it.
  - Preview Frame's **Refresh from masks** (shown only when a `dq_masks` folder is reachable) derives the areas again off the event thread, replacing the derived ones and keeping drawn ones.
  - `spacepixels-cli prepare` applies the masks and reports them under `masks`. An unreadable mask is reported there, and `detect --on-mask-error stop` stays the strict choice.
  - Plate solving does not apply masks by itself; the message points to Refresh from masks.
  - Checked on six real DECam frames: 6 of 6 masks were placed through the registration.
- **Done: star registration and the alignment check of every frame.**
  - JTransient's `StarRegistration` (9d8f28d) votes the rotation with star pairs and the shift with star offsets, then fits an affine map and a homography.
    - On two DECam sessions registered by Siril it agrees with Siril to 0.06–0.08 px (median of each frame's largest difference at its corners and centre; worst 0.125 px).
    - It registers all 83 frames of the crowded A1j field, where Siril registered 16.
  - `preparation.AlignmentCheck` registers every frame on the one quality control keeps with the most stars in the middle third of the session (quality control as detection runs it, with default settings); frames off by more than 1 px anywhere are not aligned. `SessionPreparation` asks the one alignment question for the window and the CLI: **Align with Siril**, **Import As Is** or **Cancel**. The CLI aligns, or fails without Siril.
    - The importer's sampled check keeps only its hot-pixel warning; detection's pre-flight still samples the shift.
    - Ready, aligned frames are used in place with a `preparation.json`, so the CLI finds them as prepared.
  - Measured:
    - Klangwolke-2 aligned (0.20 px, 33 frames of 61 MP in 22 s); Integral aligned (0.23 px).
    - Apophis: 1 of 15 frames is off by 1.1 px. m5-reg: 10 of 36 frames are off by up to 1.6 px. Both are now asked about.
- **Done: SpacePixels' own alignment when Siril is not available** (`preparation.StarAlignment`).
  - Monochrome frames are registered on the same reference and resampled bilinearly, as the Siril recipe does (`-interp=linear`). The result is written as Siril's registered floats and published by the same `PreparedSequenceWriter`. The run folder, manifest (`engine: SPACEPIXELS`, `sourceToAligned` per frame) and log are as for Siril.
  - A frame is accepted with min(100, a quarter of the stars) matches (at least 8), 25 % of the stars and a residual of at most 0.5 px. That is wider than F44's 0.3 px, which was set for DECam: amateur frames measured 0.27–0.35 px.
  - The window offers **Align with SpacePixels** when Siril is not configured; the CLI uses it without `--siril`.
  - Measured on 20 B1m frames: 20 of 20 aligned in 15 s. The aligned frames agree with each other to 0.066 px median (worst 0.098 px), Siril's to 0.081 px (0.144 px). Background levels are identical; the noise differs frame by frame with each frame's sub-pixel shift, as for any bilinear resampling.
- **Done: the F44 fallback.** See [F44](#f44-own-registration-when-siril-fails-in-crowded-fields).
- **Done: the detection comparison (2026-12-04).** All 115 B1m frames, aligned by SpacePixels in about 2 minutes, against the golden Siril-aligned frames, both detected with the golden run's settings:
  - The same 16 frames were rejected.
  - All 9 moving targets were found on both: 563 against 554 points, including the four catalogue asteroids.
  - The 17 strongest faint movers are the same, with scores within 0.6. The differences are near the score threshold (8–9), three each way.
- **Done: the window's questions in a GUI test** (`PreparationDialogsMechanicsTest`): conversion, **Align with SpacePixels**, the masks placed through the alignment, **Remove Working Folders** or **Keep Them**, Remove all then **Refresh from masks**, and **Import As Is**. Frames that are already 16-bit leave no working folder after SpacePixels' alignment, so the window does not ask about one.

**Current gaps this fixes:**

1. **Nested folders lose `dq_masks/` in the GUI.** GUI import chains each redirect inside the previous folder (`<source>/_16bit_converted/spacepixels_prepared_<ts>/aligned/`), placing `<source>/dq_masks/` at level 3 — the hard limit of [DataQualityAreas.maskFolders](src/main/java/eu/startales/spacepixels/detection/DataQualityAreas.java#L134-L142). One extra step (`.fz` decompression, XISF conversion, mixed exposure group, or a shared `dq_masks/` above `<source>/`) reaches depth 4–5 and silently misses the masks. Intermediate folders are also left behind on disk.
2. **"Just once" re-triggers in two unconverted-folder cases.** [DataQualityAreas.apply](src/main/java/eu/startales/spacepixels/detection/DataQualityAreas.java#L65-L68) skips only when `existing.derivedCount() > 0`. If the user deletes or edits all derived mask areas in Preview Frame (`ExcludedAreas.replacing` turns edited boxes into drawn ones), or if masks match cleanly with zero derived areas, the next import re-derives all mask areas again.
3. **No in-app refresh.** Preview Frame's **Excluded areas** panel ([ExcludedAreasSection](src/main/java/eu/startales/spacepixels/gui/ExcludedAreasSection.java)) has no way to re-derive from `dq_masks/` without deleting all areas and re-importing.
4. **CLI `prepare` stops before masks.** `spacepixels-cli prepare` ([SessionSteps.prepare](src/main/java/eu/startales/spacepixels/tools/cli/SessionSteps.java#L59-L157)) publishes `<source>/prepared_<timestamp>/` with `preparation.json`, leaving `DataQualityAreas.apply` to `detect` instead of writing `excluded_areas.json` immediately as the GUI does at import.
5. **Passive header survival through Siril.** [PreparedSequenceWriter.RESTORED_KEYS](src/main/java/eu/startales/spacepixels/preparation/PreparedSequenceWriter.java#L32-L41) does not explicitly restore `EXPNUM`, `DETPOS`, `CCDNUM` and `FWHM`, relying on Siril passing those cards through.

### Proposed design

1. **Final prepared directory directly inside the source folder (GUI import).**
   - Anchor every conversion/alignment step started from GUI import to the original `<source>/` folder instead of nesting under the previous intermediate directory.
   - When **Align with Siril** runs during import, publish the final aligned unsigned 16-bit monochrome frames and `preparation.json` atomically into `<source>/prepared_<timestamp>/` (sharing the layout and publication helper of [SessionSteps.publishPrepared](src/main/java/eu/startales/spacepixels/tools/cli/SessionSteps.java#L166)), so the folder is immediately compatible with `spacepixels-cli` and `<source>/dq_masks/` is always one level up.
   - When only conversion or decompression runs without Siril (for example already-aligned 32-bit FITS, `.fz`, or XISF), place the final 16-bit directory directly inside `<source>/` as well, never nested inside an earlier `_uncompressed/` or `exposure_*s/` folder.
   - Add `EXPNUM`, `DETPOS`, `CCDNUM` and `FWHM` to `PreparedSequenceWriter.RESTORED_KEYS` so mask matching and saturation widening do not depend on Siril's header pass-through.
2. **Post-import intermediate cleanup prompt (GUI).**
   - Record the pre-existing direct subdirectories of `<source>/` before import begins, and track every intermediate working/conversion directory created during the import chain (such as `_uncompressed/`, `_16bit_converted/`, `exposure_*s/`, and Siril's temporary `spacepixels_prepared_*` run folder once published into `prepared_<timestamp>/`).
   - Only after the final 16-bit directory has been published, imported and had data-quality masks applied, if one or more intermediate directories were created, ask the user whether to delete those intermediate directories and keep only the original source files and the final 16-bit directory.
   - Apply the same safety guards as [SessionSteps.cleanupIntermediates](src/main/java/eu/startales/spacepixels/tools/cli/SessionSteps.java#L209): never delete `<source>/`, original source files, pre-existing folders, anything outside `<source>/`, or the final imported 16-bit directory. If the user chooses **No**, or if import fails or is cancelled, leave all files untouched (except unfinished staging folders).
3. **True once-only mask derivation for converted and unconverted datasets.**
   - Persist an explicit provenance flag in `excluded_areas.json` (for example `"masksApplied": true`) whenever `DataQualityAreas.apply` completes on a folder — even when the masks produced zero derived rectangles, and preserved if the user later removes or edits derived areas in Preview Frame (`ExcludedAreas.save` keeps the minimal file with `masksApplied: true` rather than deleting it, while keeping `areas` empty).
   - `DataQualityAreas.apply` skips whenever `masksApplied` is true (or `derivedCount() > 0` for older `excluded_areas.json` files written before this flag existed). On a dataset that needs no conversion, importing it creates the derived exclusion areas on the first import only; subsequent imports respect user edits/deletions and do not re-scan the masks.
   - When masks are found but cannot be placed yet (no `preparation.json` and no plate solution), do **not** set `masksApplied`; keep the existing guidance message so masks can still be applied once a plate solution is written (either automatically after `WriteWcsTask` or via **Refresh from masks**).
4. **Refresh from masks button in Preview Frame.**
   - Add a **Refresh from masks** button to Preview Frame's **Excluded areas** section ([ExcludedAreasSection](src/main/java/eu/startales/spacepixels/gui/ExcludedAreasSection.java)), next to **Draw areas** and **Remove all**.
   - Enabled when a session is open and no job is running (`editable`); runs `DataQualityAreas` off the EDT (forced refresh ignoring `masksApplied`) so reading FITS masks never blocks Swing, replaces previously derived (`mask`) areas while keeping all user-drawn areas, saves `excluded_areas.json` with `masksApplied: true`, updates the session and viewers, and reports what was excluded (or why no masks were found or could not be placed).
5. **CLI `prepare` parity.**
   - At the end of `spacepixels-cli prepare`, right after `publishPrepared` publishes `<source>/prepared_<timestamp>/`, run `DataQualityAreas.apply` on the prepared folder and include the mask summary in the `prepare` JSON output.
   - `spacepixels-cli detect` continues calling `DataQualityAreas.apply`, which immediately skips because `masksApplied` is already recorded. `spacepixels-cli inventory` and GUI sessions opening a CLI-prepared folder see the derived `excluded_areas.json` immediately after `prepare`.
6. **Future general mask formats.**
   - New mask formats remain future work under [F37](#f37-data-quality-masks-and-a-session-exclusion-mask); keep the mask-application contract cleanly separated from format parsing so future formats automatically inherit the once-only persistence, GUI import flow, Preview refresh and CLI `prepare` parity.

**Verification.**

- Unit tests covering:
  - Chained conversions + Siril alignment publishing the final 16-bit directory directly inside `<source>/` and locating `<source>/dq_masks/`.
  - Intermediate cleanup removing only tracked newly created intermediate directories (never original files, pre-existing folders, or the final imported folder; untouched on decline or failure).
  - Once-only `masksApplied` persistence in `excluded_areas.json`: skipped on re-import after derived areas exist, after the user deletes or edits all derived areas, and when masks produce zero derived areas; backward compatibility with older `excluded_areas.json` files without `masksApplied`.
  - Forced refresh replacing only derived areas while preserving user-drawn areas.
  - `PreparedSequenceWriter` preserving `EXPNUM`, `DETPOS`, `CCDNUM` and `FWHM`.
  - `spacepixels-cli prepare` writing `excluded_areas.json` immediately and `spacepixels-cli detect` reusing it without re-deriving.
- GUI mechanics tests for the post-import cleanup prompt and Preview Frame's **Refresh from masks** button.
- Real-data check on a scratch copy of a 32-bit DECam session with `dq_masks/` (GUI import with cleanup, Preview refresh, and CLI `prepare`).

**Review (2026-12-04): issues to settle before implementation.**

1. **`masksApplied` must survive every change of the areas, including Remove all.** In the code, Preview Frame's **Remove all** builds `ExcludedAreas.none(width, height)` ([ExcludedAreasSection](src/main/java/eu/startales/spacepixels/gui/ExcludedAreasSection.java#L73)). `with`, `without`, `replacing` and `withDerived` each build a new object, and `DataQualityAreas.apply` falls back to `none` when the saved size does not fit. Unless the flag survives every one of these, Remove all saves an empty `excluded_areas.json`, which deletes the file. That is the most likely way a user rejects the derived areas, and the next `spacepixels-cli detect` then derives them again. `DetectionOperation.prepareFolder` calls `DataQualityAreas.apply` on every CLI or API run. GUI detection (`Request.forSession`) does not, so in the GUI gap 2 shows only on re-import.
   - Carry the flag through all of these operations. Make Remove all clear the areas but keep the flag.
   - Add a test: remove all, then run `detect`, and the masks are not derived again.
   - With the flag saved, `ExcludedAreas.load` returns a non-null value with no areas. Check that callers do not take a non-null value to mean there are areas: [SessionMetadataStore](src/main/java/eu/startales/spacepixels/session/SessionMetadataStore.java#L56), [LinkSteps](src/main/java/eu/startales/spacepixels/tools/cli/LinkSteps.java#L300), [WorkspaceSession](src/main/java/eu/startales/spacepixels/tools/cli/WorkspaceSession.java#L164), the Preview overlay and the report.
2. **When there is no Siril step, the final folder is invisible to the CLI.** The CLI finds a session's prepared frames only through [PreparedFolders.latest](src/main/java/eu/startales/spacepixels/preparation/PreparedFolders.java#L25): a `prepared_*` folder with a COMPLETED `preparation.json` and `frame_*.fit` files, or else ready frames in the source folder itself. [WorkspaceSession.isOutputFolder](src/main/java/eu/startales/spacepixels/tools/cli/WorkspaceSession.java#L69) also skips every `_`-prefixed folder. So `<source>/_16bit_converted/` from a GUI import with only conversion or decompression is never found by `inventory` or `detect`. The proposal's list of intermediates also names `_16bit_converted/`, which in this case is the final folder; the "never the final folder" guard saves it, but the naming should not depend on that. Decide one of two things:
   - Publish such results as `prepared_<timestamp>/` as well, with a `preparation.json` that records "converted, not aligned" and no registration, so the masks are placed through the plate solutions.
   - Or state that GUI folders made by conversion alone are for the GUI only.

**Open points to confirm before implementation:**

- **Originals always kept on cleanup:** confirm that "only keep the final 16-bit files" refers to removing SpacePixels-created intermediate directories (such as `_uncompressed/`, `_16bit_converted/`, `exposure_*s/` and Siril working folders) while always keeping the original source files in `<source>/` untouched — and that when only a single conversion step ran (no Siril, no extra intermediate folder), there are no intermediates to ask about deleting.
- **Auto-apply after GUI plate solving:** whether writing a WCS header (`WriteWcsTask`) on an already-16-bit session whose masks could not be placed at import should automatically derive masks right away, or wait for the user to click **Refresh from masks**.
- **Mask read error in `spacepixels-cli prepare`:** whether an unreadable mask during `prepare` should warn and leave strict stopping to `detect --on-mask-error stop`, or fail `prepare` directly.
- **Button visibility when no `dq_masks/` exists:** whether **Refresh from masks** should stay hidden/disabled unless a `dq_masks/` folder is reachable, or stay visible and explain when none is found.

## F48. Excluding frames, and finding frames with many false detections

**Why.** Since the quality-control change of 2026-12-04 ([JTransient QC review](../JTransient/RELEASE_NOTES.md)), quality control keeps more frames, as it should. A few of them have a glow, haze halo or banding of their own: Orion frames 1, 62, 63 and 64 broke into 12 to 107 false single-frame streaks each, because the faint-streak search measures the smoothed frame against one sky level for the whole frame. Flattening the frames would remove the false streaks, but the maintainer decided not to change the input data. Instead the frames are found, shown to the user, and the user decides whether to leave them out.

**Decision (made, 2026-12-04).** "I do not want to modify the input data, the source files, by equalizing them." Detect such frames, flag them before detection (quality control) and after it (a warning and a board with the evidence, in the window and on the command line), and let the user exclude frames and run again. Manual check boxes on each frame exclude it; quality control run from the window leaves excluded frames out; the board's rerun excludes the marked frames; the exclusions persist when the frames are imported again.

**What was implemented.**

- **Frame exclusion.** The frame table has a **Use** column; unticking it, or **Exclude Frame** / **Exclude Selected Frames** in the right-click menu, leaves frames out. The list is saved as `excluded_frames.json` (file names) in the frames' folder, so reopening or importing the same folder, in the window or from the command line, keeps it. Excluded frames stay in the list, greyed, with their numbers. Quality control, detection, iterative detection, Auto-Tune, the star-mask stack and manual inspection pass them to the engine marked as excluded (JTransient `ImageFrame.excluded`): they are listed as rejected with the reason "Excluded by the user", their measurements are still shown, and they do not count towards the session's quality limits or the area every frame covers. Frame numbers, saved overlays and Auto-Tune matching therefore do not change. A changed exclusion makes quality-control results stale, as a changed excluded area does. The files are never changed.
- **Before detection: uneven sky.** Quality control measures each frame's sky structure (JTransient): the 99th percentile of the difference between the frame's 64-pixel tile levels and the session's median tile map, in units of the frame's pixel noise. Above max(2, 2.5 × the kept frames' median) the frame is flagged as having an uneven sky. A flag only: nothing is rejected for it. It shows in the Quality column ("Would keep · uneven sky"), in Quality details and in the report's frame-quality table and `report-data.json` (`skyStructure`).
- **After detection: the frame check.** Each kept frame's single-frame detections (single-frame streaks and anomalies) are counted; detections on one straight line (at least 6 within 3 px, standing apart from the rest) count as one event, so a satellite or aircraft trail does not flag its frame. A frame is flagged above max(10, 5 × the median, median + 10 robust standard deviations). The run then writes `frame-check.board.json` beside its report: one panel per flagged frame, with a picture of the frame less the median stack, smoothed, its detections circled and trails drawn, and a note with the counts and the sky structure. The board's marks are **Exclude** and **Keep**.
- **Window.** After such a run, the completion message names the frames and offers **Review Frames…**, which opens the board. **Exclude Marked Frames and Run Again** excludes the frames marked Exclude in the open session and starts Detect Moving Targets; **Exclude Marked Frames** only excludes them. For a session that is not open, the board saves the exclusions beside its frames.
- **Command line.** `detect` logs the flagged frames and the command to exclude them, and records `frameCheck` (flagged frames, the usual count, the limit, the board and the command) in its JSON. `spacepixels-cli exclude` excludes frames by number or file name, or those marked Exclude on a frame-check board (`--board`), takes them back (`--include`, `--clear`) and lists them. Nothing is excluded automatically.

**Measured on the reference datasets (2026-12-04).** The 27 reference sessions and the two gradient sessions, run with their saved settings: every report is identical to before apart from m101-reg, whose time-limited faint-mover speed limit varies from run to run as before (the same candidate). The frame check flagged Orion frames 1, 62, 63 and 64 (85, 12, 107 and 61 detections, the session's usual 0) and m81-reg frame 20 (12 detections spread over the frame), and wrote their boards; the wide gradient session's two satellite trails (22 and 17 pieces in frames 94 and 95) count as one event each and flag nothing. The uneven-sky flag marked 13 of about 1,400 kept frames: Orion 1, 62, 63 and 64 (all four problem frames) and 49 and 71, and mild sky features in Apophis 1, dc-large 51 and 52 (twilight onset), dc-light-2 61 and m5-reg 10, 15 and 17 (an edge patch of about 3.5 noise; these are m5's busiest frames, with 5 and 4 detections against 1 to 3).

**Limits.** A new preparation into another `prepared_<timestamp>` folder is a new session and starts with no exclusions, as excluded areas do; so does a direct `detect --folder` run that converts the frames into a new copy.

## F49. Closing the CLI orbit-refinement and MPC export loop

**Why.** A review of the end-to-end CLI asteroid-search workflow (`init → prepare → solve → detect → identify → itf → link → orbit / coverage / recover → board → export`, 2026-12-05) found that the discovery, identification, linking and board-review stages work well together, but the last mile—turning recovered or user-pinpointed observations into a refined orbit and a linked MPC ADES submission—still has gaps where measurements cannot flow into downstream commands.

### Proposed changes

1. **Feed recovered and board-clicked positions into `orbit`, `coverage`, `board`, and `export` (High impact).**
   - Today [LinkSteps.observations](src/main/java/eu/startales/spacepixels/tools/cli/LinkSteps.java#L130-L152) and [StampSteps.export](src/main/java/eu/startales/spacepixels/tools/cli/StampSteps.java#L94-L123) accept only `session/report#id` keys from detection reports. Positions found by `recover` or clicked by the user in the Board window (`<name>.review.json` → `positions`) cannot be passed back into `orbit` to tighten the orbit, into `coverage` or `board` to shrink the uncertainty ellipse on other nights, or into `export` to include a recovered night in the `.psv` file—even though [CLI.md](CLI.md#recover) and [MANUAL.md](MANUAL.md) anticipate using them to improve the orbit.
   - In addition, `recover` currently returns a single middle-frame position ([LinkSteps.java](src/main/java/eu/startales/spacepixels/tools/cli/LinkSteps.java#L290-L299)); measuring 2–3 sub-stacks along a recovered night (as `FaintMoverSubStacks` does) would produce a proper tracklet suitable for MPC submission rather than an isolated single-point observation.
   - Allow `orbit`, `coverage`, `board`, and `export` to consume extra measured observations (for example from a board review panel via `--review <board> --panel <id>`, or from a saved recovery/observations sidecar).

2. **Share one `trkSub` across linked nights in `export` (High impact).**
   - Today [StampSteps.export](src/main/java/eu/startales/spacepixels/tools/cli/StampSteps.java#L100-L121) calls [MpcExport.tracklet](src/main/java/eu/startales/spacepixels/mpc/MpcExport.java#L40-L50) independently with `++sequence` for every key, so exporting a multi-night unknown link (`spacepixels-cli export night1/...#T2 night2/...#T9 night3/...#T6 --out candidates.psv`) assigns three different `trkSub` identifiers—turning one linked discovery candidate into separate unlinked tracklets in the ADES file.
   - Add an explicit option on `export` (for example `--trksub <id>` or `--same-object`) so all exported observations of a linked unknown object share one `trkSub`.

3. **Persist CLI faint-mover sub-stack measurements beside the report (Medium impact).**
   - Today `objects --measure-faint-movers` ([ObjectSteps.java](src/main/java/eu/startales/spacepixels/tools/cli/ObjectSteps.java#L277-L283)) and `export` ([StampSteps.java](src/main/java/eu/startales/spacepixels/tools/cli/StampSteps.java#L110-L116)) run `FaintMoverSubStacks.measure(...)` in memory without saving the result to `SavedMeasurements`. Subsequent `link`, `orbit`, `coverage`, and `board` calls still read `night.observations(o)` ([NightLinks.java](src/main/java/eu/startales/spacepixels/mpc/NightLinks.java#L87-L95)) and fall back to the unmeasured linear fitted path (`"positions": "fitted path"`), and `export` has to re-measure the frames.
   - Persist CLI sub-stack measurements to `SavedMeasurements` (the same sidecar the GUI writes and `NightLinks.open` already reads), so every downstream command immediately uses measured astrometry.

4. **Pre-export safeguards and optional GUI link persistence (Low impact).**
   - **Pre-export `identify` / `itf` check:** warn in `export`'s `problems` (or report status) when an exported unknown object comes from a report where `identify` has not been run (or had partial predictions), reducing the risk of submitting a faint known object as a discovery.
   - **Bridge CLI links to `linked_nights.json`:** optionally allow confirmed multi-night links from the CLI to be saved into [NightLinks](src/main/java/eu/startales/spacepixels/mpc/NightLinks.java#L43) (`linked_nights.json`) so opening any linked session in SpacePixels' Asteroids & Comets window shows the same links.

### Decision points

- **How extra observations are passed and stored (item 1):** whether `orbit`, `coverage`, `board`, and `export` should read clicked positions directly from a board review (`--review <board> --panel <id>`), from a dedicated saved recovery/observations file per object, or both—and whether `recover` should measure 2–3 sub-stacks along the recovered night by default or on request.
- **Multi-object vs single-object `export` syntax (item 2):** whether `--trksub <id>` (one linked object per `export` call, or one explicit ID) is sufficient, or whether `export` should support multiple grouped objects in a single `.psv` file.
- **Side-effect policy for `objects --measure-faint-movers` (item 3):** whether `objects --measure-faint-movers` (and `export`) should always save sub-stack measurements to `SavedMeasurements`, or only when asked, so read-only queries stay side-effect-free unless requested.
- **Scope of item 4:** whether to include the `identify` freshness warning in `export` and `linked_nights.json` persistence in this request or defer them.

## F50. CLI efficiency, external request reduction, and correctness fixes

**Why.** A static code review of `spacepixels-cli` (`tools/cli/`) and its shared callees (2026-12-05) identified avoidable external network requests to JPL/SkyBoT, significant wasted CPU and FITS disk I/O across batch workspaces, and several correctness edge cases.

### 1. Avoidable external network requests

1. **Deduplicate `identify` queries per session across multiple covering reports (High impact).**
   - In [ObjectSteps.identify](src/main/java/eu/startales/spacepixels/tools/cli/ObjectSteps.java#L156-L176), when `ObjectSteps.select(session, null)` returns multiple covering reports (such as separate `point` and `trailed` reports), `new SolarSystemClient().fetchNear(...)` runs inside `for (File folder : selection.reports())`, repeating the unlimited-magnitude JPL SB-Ident field search, NEO search, and SkyBoT cone search for the same session and epoch.
   - Collect the union of unidentified object sky places across the session's selected reports, run `fetchNear` once per session, and apply the result to each report.
2. **Avoid redundant JPL Horizons calls and repeated `identify` runs across workspaces (High impact).**
   - [ObjectSteps.identify](src/main/java/eu/startales/spacepixels/tools/cli/ObjectSteps.java#L174-L184) and [SolarSystemClient.fetch](src/main/java/eu/startales/spacepixels/solarsystem/SolarSystemClient.java#L362-L409) query JPL Horizons for every known body within 1′ of any non-Known finding without checking whether `SolarSystemStore.load(prepared)` already has Horizons positions for that designation.
   - Unlike `solve` and `detect`, `identify` stores no completion record: re-running `spacepixels-cli identify --workspace <dir>` after a transient failure or newly added session re-queries JPL/SkyBoT on every previously identified session that still has any unknown (`!= Known`) object.

### 2. Wasted computation and FITS disk I/O

3. **Use header-only metadata instead of `FitsImportService.readFiles()` in read-only CLI steps (High impact).**
   - [FitsImportService.readFiles](src/main/java/eu/startales/spacepixels/fits/FitsImportService.java#L47-L52) runs `FrameCalibrationInspector.inspect(metadata).withoutAlignment()` ([FitsImportService.java](src/main/java/eu/startales/spacepixels/fits/FitsImportService.java#L85-L105)), loading full pixel arrays of sample frames, detecting hot pixels, extracting stars, and matching stars across frames—then discarding the alignment verdict and logging any warning.
   - Read-only CLI steps call `readFiles()` solely for FITS headers: `solve` ([SessionSteps.java](src/main/java/eu/startales/spacepixels/tools/cli/SessionSteps.java#L149), called twice when solving), `identify` / `objects --measure-faint-movers` / `itf` ([ObjectSteps.java](src/main/java/eu/startales/spacepixels/tools/cli/ObjectSteps.java#L373-L377), where `itf` also re-reads headers inside `NightLinks.open`), `coverage` / `recover` / `board` ([LinkSteps.java](src/main/java/eu/startales/spacepixels/tools/cli/LinkSteps.java#L227), across every session in the workspace), and `stamps` / `export` ([StampSteps.java](src/main/java/eu/startales/spacepixels/tools/cli/StampSteps.java#L47), where `export` calls it inside the per-key loop at [L112](src/main/java/eu/startales/spacepixels/tools/cli/StampSteps.java#L112)).
   - Switch these callers to `FitsImportService.readMetadata(prepared)` (already used by [ExcludeSteps.java](src/main/java/eu/startales/spacepixels/tools/cli/ExcludeSteps.java#L93)) and reuse already-opened frame metadata where available.
4. **Stop fitting one-night orbits for the entire report inside `LinkSteps.observations()` (High impact).**
   - [LinkSteps.observations](src/main/java/eu/startales/spacepixels/tools/cli/LinkSteps.java#L130-L152) calls [NightLinker.candidates](src/main/java/eu/startales/spacepixels/mpc/NightLinker.java#L67-L89) inside the `for (String key : keys)` loop, running `OrbitDetermination.fit(...)` for every object in the report and discarding all orbits and other objects just to extract one key's observations.
   - Look up `night.object(id)` directly (using `night.observations(o)` or `NightLinker.fittedPath`) without fitting any one-night orbits, and open each report folder at most once.
5. **Restrict `link --control` to pairs involving the control session (High impact).**
   - [LinkSteps.link](src/main/java/eu/startales/spacepixels/tools/cli/LinkSteps.java#L84-L91) calls `NightLinker.link(mirrored, gates)` over the whole workspace—fitting joint orbits for all non-control session pairs—and then filters them out. Because [NightLinker.mutuallyBest](src/main/java/eu/startales/spacepixels/mpc/NightLinker.java#L165-L174) keys per `(candidate, targetSession/targetReport)`, pairs not involving `control` cannot affect the control results.
6. **Pre-filter and reorder cheap gates in `NightLinker` (Medium impact).**
   - In [NightLinker.candidates](src/main/java/eu/startales/spacepixels/mpc/NightLinker.java#L70-L87), skip fitting one-night orbits for objects slower than `minimumArcsecPerHour` (1″/h), which `gate()` always rejects.
   - In [NightLinker.gate](src/main/java/eu/startales/spacepixels/mpc/NightLinker.java#L128-L150), precompute `rate(...)` once per candidate instead of inside the O(N²) loop, and check the cheap speed and position-angle gates (lines 149–150) before propagating orbits with `RecoveryEphemeris.direction(...)` (lines 142–145).
7. **Read each FITS frame once across all objects in `stamps` (Medium impact).**
   - [StampSteps.stamps](src/main/java/eu/startales/spacepixels/tools/cli/StampSteps.java#L50-L85) and [Cutouts](src/main/java/eu/startales/spacepixels/board/Cutouts.java#L26-L71) read full-frame FITS kernels per object (`K × (N + 3)` full-frame reads for `K` objects over `N` frames, including re-reading the first/middle/last frames inside `Cutouts.stack`). Reading each frame once and slicing tiles for all requested objects cuts disk I/O by roughly `K×`.
8. **Reduce redundant propagation and workspace/header scans (Medium/Low impact).**
   - [LinkSteps.path](src/main/java/eu/startales/spacepixels/tools/cli/LinkSteps.java#L232-L246): compute full recovery-sample uncertainty ellipses only for frames that need them (rather than every frame on a 60–100 frame path) and avoid calling `wcs.skyToPixel` twice on the same nominal direction.
   - [Workspace.sessions](src/main/java/eu/startales/spacepixels/tools/cli/Workspace.java#L153-L198): cache the session list on the `Workspace` instance so lookups inside loops ([LinkSteps.java](src/main/java/eu/startales/spacepixels/tools/cli/LinkSteps.java#L135), [StampSteps.java](src/main/java/eu/startales/spacepixels/tools/cli/StampSteps.java#L104)) do not re-scan every subfolder and re-open every session's first FITS header.
   - [WorkspaceSession.products](src/main/java/eu/startales/spacepixels/tools/cli/WorkspaceSession.java#L186-L190): check the middle frame (`frames[frames.length / 2]`, where `solve` writes WCS at [SessionSteps.java](src/main/java/eu/startales/spacepixels/tools/cli/SessionSteps.java#L151)) first before scanning from frame 0.
   - [SessionSteps.upToDate](src/main/java/eu/startales/spacepixels/tools/cli/SessionSteps.java#L520-L524): iterate reports newest-first and check cheap `recorded.satisfies(requested, policies)` before parsing full `report-data.json` in `searchCompleted`.
   - [BoardSteps.read](src/main/java/eu/startales/spacepixels/tools/cli/BoardSteps.java#L318): cache prepared folders and frame dimensions per `(session, frame)` instead of re-resolving and re-opening FITS files for every cut-out.

### 3. Correctness issues and edge cases

9. **RA 0°/360° wraparound bug in `NightLinker.mirrored()`.**
   - [NightLinker.mirrored](src/main/java/eu/startales/spacepixels/mpc/NightLinker.java#L212-L221) averages raw `raDegrees` linearly and adds `dra` without modular wrapping, putting `ra0 ≈ 180°` (opposite side of the sky) whenever a session straddles RA = 0°/360°. Use circular mean (or unwrap around the first candidate) and normalize resulting RA to `[0, 360)`.
10. **`LinkSteps.path()` omits edge frames despite its documented uncertainty margin.**
    - [LinkSteps.coverage](src/main/java/eu/startales/spacepixels/tools/cli/LinkSteps.java#L185-L186) states frames are included *"with a margin of the uncertainty"*, but [LinkSteps.path](src/main/java/eu/startales/spacepixels/tools/cli/LinkSteps.java#L238-L244) strictly rejects frames whose nominal pixel falls outside `[0, width) × [0, height)`. An object whose nominal prediction lies just off-chip while its uncertainty ellipse overlaps the frame is skipped by `coverage`, `recover`, and `board`.
11. **`inventory` `next` step disagrees with `solve` on failed or incomplete sky products.**
    - [WorkspaceSession.describe](src/main/java/eu/startales/spacepixels/tools/cli/WorkspaceSession.java#L173-L174) checks only `!= null` for `skyCatalogue` and `solarSystem` and does not check `plateCorrection`, whereas [SessionSteps.solve](src/main/java/eu/startales/spacepixels/tools/cli/SessionSteps.java#L198) re-runs when `sky_catalogue.json` has 0 stars, `plate_correction.json` is missing, or `solar_system.json` has `source: ""` (saved failed fetch).
12. **`SpacePixelsCli.each()` misreports exit code `5` (`PARTIAL`) when all runnable sessions fail and a duplicate was skipped.**
    - [SpacePixelsCli.each](src/main/java/eu/startales/spacepixels/tools/cli/SpacePixelsCli.java#L297-L310) compares `failed == sessions.size()`, counting skipped duplicates in the denominator so 1 duplicate + 1 failure returns `PARTIAL` ("some succeeded") when 0 succeeded.
13. **CLI argument parsing returns exit code `1` (`INTERNAL`) or silently misses trimmed/duplicate list values.**
    - [SpacePixelsCli.java](src/main/java/eu/startales/spacepixels/tools/cli/SpacePixelsCli.java#L90), [L148](src/main/java/eu/startales/spacepixels/tools/cli/SpacePixelsCli.java#L148), [L167-L195](src/main/java/eu/startales/spacepixels/tools/cli/SpacePixelsCli.java#L167-L195), [L241-L244](src/main/java/eu/startales/spacepixels/tools/cli/SpacePixelsCli.java#L241-L244): `Set.of(a.option("ids").split(","))` throws `IllegalArgumentException` (exit 1) on duplicate IDs and does not `.strip()` around commas (same missing `.strip()` in `--at` and `--sessions`); invalid numbers/timestamps return exit 1 instead of exit 2 (`INVALID_INPUT`); `stamps --size` lacks `Board.MIN_SIZE..MAX_SIZE` validation.
14. **`exclude` JSON `fromBoard` includes `--frames` when both options are given.**
    - [ExcludeSteps.exclude](src/main/java/eu/startales/spacepixels/tools/cli/ExcludeSteps.java#L60-L75) outputs the combined `names` list under `fromBoard` instead of tracking board-derived frame names separately.

### Decision points

- **`identify` skip/resume policy (item 2):** whether `identify` should record a per-report/session completion stamp (skipped on re-run unless `--again` is passed, matching `detect`) or always re-query JPL/SkyBoT when invoked explicitly (since new designations appear over time) while still skipping Horizons requests for objects already present in `solar_system.json`.
- **Uncertainty margin in `LinkSteps.path()` (item 10):** whether to widen the frame inclusion check by the prediction uncertainty (as the Javadoc describes, capped to a reasonable pixel margin so huge ellipses do not pull in distant sessions) or update the Javadoc to document strict nominal-position inclusion.

### Independent CLI review (2026-12-05)

**Comments on F50**

- **1–2. Group identification requests by compatible queries.** The field search can be shared across covering reports with the same field, observer and observing span. Each report supplies its own time span and midpoint, so historic reports made with different frame sets need separate queries or an explicit common epoch at which all finding positions are recomputed. Keep per-report IDs and results. Reuse a body's refined samples only when its designation, observer and time coverage match. `orbitSolution` distinguishes a Horizons refinement from a straight-line fallback. The current merge skips an existing designation even when the new fetch improves its samples, and the CLI saves only when the body count grows. Persist valid upgrades so retries can reuse them. Keep explicit `identify` refreshable and allow resume only for a matching, complete fetch. The field, NEO, SkyBoT and Horizons steps can succeed independently. [Search epoch](src/main/java/eu/startales/spacepixels/mpc/KnownObjectIdentification.java#L102) · [Prediction merge](src/main/java/eu/startales/spacepixels/solarsystem/SolarSystemObjects.java#L362) · [Save decision](src/main/java/eu/startales/spacepixels/tools/cli/ObjectSteps.java#L183)
- **3, 7–8. Separate metadata from pixel work.** The prepared-folder metadata reader keeps frame validation and sorting. Also use it for the board and recovery astrometry in `LinkedObjects.place`, which currently inspects sample pixels for each measured place. Open a session's metadata and reduction once for those places. In `stamps`, resolve a report's frame numbers through its recorded file names before batching reads. Indexing the current folder's sorted list can show the wrong exposure after a frame is added or removed. Keep tile memory bounded when processing many objects. Check detection run records newest-first and compare settings before opening report data. [Metadata reader](src/main/java/eu/startales/spacepixels/fits/FitsImportService.java#L40) · [Place reduction](src/main/java/eu/startales/spacepixels/tools/cli/LinkedObjects.java#L325) · [Stamp frame lookup](src/main/java/eu/startales/spacepixels/tools/cli/StampSteps.java#L74) · [Run lookup](src/main/java/eu/startales/spacepixels/tools/cli/SessionSteps.java#L517)
- **4–6, 9. Keep the observations, candidate counts and control population consistent.** The direct lookup in item 4 should share the candidate's observation selection, including stationary-residual rejection and the in-progress rule for choosing clear saved sub-stacks or fitted positions. The control-only pair filter is safe with the current ranking per candidate and opposing report. Apply the rate cutoff before fitting while keeping the candidate counts and the control's centre based on the same population. Recompute mirrored rates from the mirrored observations because the eastward rate depends on declination. Test the control on a field spanning RA 0° and compare the gated and accepted pair lists before and after the optimisation. [Observation selection](src/main/java/eu/startales/spacepixels/mpc/NightLinker.java#L69) · [Ranking](src/main/java/eu/startales/spacepixels/mpc/NightLinker.java#L194) · [Mirroring and rate](src/main/java/eu/startales/spacepixels/mpc/NightLinker.java#L238)
- **8, 10. Document nominal coverage and decide edge recovery separately.** The path helper explicitly uses the nominal position and already skips uncertainty propagation for off-chip frames. The coverage Javadoc still promises a margin. Keep nominal coverage as the default and fix that comment. If edge recovery is wanted, test that the search has usable pixels around a trial position and that the board can display the resulting centre. On qualifying frames, reuse the projected nominal position and calculate only the ellipse needed by the path. [Coverage and path](src/main/java/eu/startales/spacepixels/tools/cli/LinkSteps.java#L220)
- **11–14. Share the sky-product readiness check between inventory and solve.** Only successful session entries should yield `PARTIAL` alongside failures. This applies to every skip reason, including small sessions and missing reports, as well as duplicate sessions. Reject non-finite numeric values and validate object keys before string slicing. An `orbit` key of the form `session/report` currently returns exit 1. Keep explicit frame names and board-derived names separate in the exclusion output, and combine them only for the exclusion update. [Product summary](src/main/java/eu/startales/spacepixels/tools/cli/WorkspaceSession.java#L184) · [Batch exit status](src/main/java/eu/startales/spacepixels/tools/cli/SpacePixelsCli.java#L307) · [Key parsing](src/main/java/eu/startales/spacepixels/tools/cli/LinkSteps.java#L148) · [Exclusion output](src/main/java/eu/startales/spacepixels/tools/cli/ExcludeSteps.java#L60)

**Additional findings**

1. **High — recovery can predict from the wrong observatory.** `coverage`, `recover` and `board` pass the first fitted observation's site into every session's topocentric prediction. With FITS headers from different sites, parallax can move a nearby object's predicted position beyond the search radius or off the detector. Resolve the observer from the target session's FITS metadata with the workspace fallback, as the astrometric reduction does. Test a fitted night and a target night at different sites. [Coverage](src/main/java/eu/startales/spacepixels/tools/cli/LinkSteps.java#L224) · [Recovery](src/main/java/eu/startales/spacepixels/tools/cli/LinkSteps.java#L300) · [Board](src/main/java/eu/startales/spacepixels/tools/cli/BoardSteps.java#L83) · [Site resolution](src/main/java/eu/startales/spacepixels/fits/ObservingSite.java#L38)
2. **High — recovery uses frames the user excluded.** The path iterates every prepared frame and the search loads pixel-area exclusions only. A frame left out because of cloud, glow or banding can still enter the recovery stack, its controls and the automatic astrometric measurements. Apply the saved frame exclusions to the recovery inputs while retaining the original frame indices. If coverage lists all geometric crossings, also report how many frames were usable. [Path and recovery inputs](src/main/java/eu/startales/spacepixels/tools/cli/LinkSteps.java#L260) · [Search masks](src/main/java/eu/startales/spacepixels/tools/cli/LinkSteps.java#L407) · [Saved frame exclusions](src/main/java/eu/startales/spacepixels/detection/FrameExclusions.java#L139)
3. **High — the duplicate heuristic can silently drop a distinct visit.** Two synthetic sessions shared their first exposure and detector, then had a different second exposure each. `inventory` marked the second session as a duplicate and `detect` skipped it. Use the first exposure to find possible duplicates, and verify equal exposure sets or a true subset before skipping. Keep ambiguous sessions visible and runnable. [First-exposure identity](src/main/java/eu/startales/spacepixels/tools/cli/WorkspaceSession.java#L45) · [Duplicate rule](src/main/java/eu/startales/spacepixels/tools/cli/Workspace.java#L174)
4. **High — solve can accept stale known-object predictions.** The reuse check only looks at a failed source marker and magnitude depth. Changing the workspace observer for frames without a FITS site, or changing the field or time span in place, can leave `solve` reporting `existing` for incompatible predictions. Include field, time coverage and effective observer in readiness. The current store has a field/span predicate, and observer compatibility needs a machine-readable identity without exposing coordinates in CLI output. [Reuse check](src/main/java/eu/startales/spacepixels/tools/cli/SessionSteps.java#L224) · [Field/span check](src/main/java/eu/startales/spacepixels/solarsystem/SolarSystemStore.java#L79) · [Observer resolution](src/main/java/eu/startales/spacepixels/solarsystem/SolarSystemQuery.java#L64)
5. **Medium — default report selection can bring back detections from before an exclusion.** The selector independently picks a completed report for each search mode without comparing its inputs against the current session. After excluding a frame and rerunning only the point search, a completed older trailed report can still feed `objects`, `identify` and `link`. Check detection-input compatibility before selecting covering reports, and make stale and unverified legacy coverage visible. Explicit report selection can still support historical review. [Report selection](src/main/java/eu/startales/spacepixels/tools/cli/ObjectSteps.java#L74) · [Detection input fingerprint](src/main/java/eu/startales/spacepixels/tools/cli/SessionSteps.java#L595)
6. **Medium — some input errors break the JSON contract.** An unknown option or a missing option value returns exit 2 with empty stdout. The parser also accepts values on switches by presence, so `--help=false` prints help. Route parse and option errors through the JSON result used by command execution. Reject values on switches and preserve plain-text output for explicit help. [Output contract](CLI.md#output-and-exit-codes) · [Early error handling](src/main/java/eu/startales/spacepixels/tools/cli/SpacePixelsCli.java#L47) · [Option parser](src/main/java/eu/startales/spacepixels/tools/cli/SpacePixelsCli.java#L434)
7. **Medium — report selection parses each report's data twice before opening the selected reports.** It uses the full summary to get the search mode from `detection_config.json`, then reads the same large `report-data.json` again for search status. Read the search mode directly and limit report-data reads to reports still needed to resolve completed or partial coverage. Apply the selected category before fitting one-night orbits in `link`, which currently filters out repeated tracks and faint movers after their fits. [Selector](src/main/java/eu/startales/spacepixels/tools/cli/ObjectSteps.java#L74) · [Summary](src/main/java/eu/startales/spacepixels/tools/cli/ReportSummary.java#L19) · [Candidate filtering](src/main/java/eu/startales/spacepixels/tools/cli/LinkSteps.java#L35)

**Verification.** Offline CLI probes reproduced the distinct-session skip, F50 item 12 (exit 5 with a failure and a skip), the malformed orbit key (exit 1), and the parser's empty or plain-text stdout cases. Other findings are from source review. No live service requests, timing measurements or scientific regression runs were performed.

### Practicality review of the additional findings (2026-12-05)

Assessment of whether each of the seven additional findings occurs in normal use, is an edge case, or requires manually altering/curating data:

- **Summary:** Findings **2**, **5**, **6** and **7** can occur in normal use without touching any data files (2, 5 and 6 are real bugs worth fixing; 7 is routine performance waste). Findings **1**, **3** and **4** are overstated as "High" for typical single-observatory workflows: **1** is a multi-site edge case, **3** mostly requires manually curating overlapping folders (with narrow multi-CCD / legacy-header / preview-subset caveats), and **4** splits between one legitimate site-correction scenario on headerless frames and one in-place data-editing edge case.

1. **Wrong observatory in recovery — Edge case (multi-site workspaces only; not normal single-site use).**
   - In a normal single-observatory workspace (all sessions from one telescope or survey), every session resolves to the same site, so passing `joint.getFirst().site()` in [LinkSteps.coverage](src/main/java/eu/startales/spacepixels/tools/cli/LinkSteps.java#L236), [LinkSteps.recover](src/main/java/eu/startales/spacepixels/tools/cli/LinkSteps.java#L314) and [BoardSteps.follow](src/main/java/eu/startales/spacepixels/tools/cli/BoardSteps.java#L90) never causes a problem.
   - It can happen legitimately (without messing with data) only if a user mixes sessions from different observatories carrying their own FITS site headers in one workspace — which `OrbitDetermination.fitSited` and `LinkedObjects.place` already support — and matters mainly for close NEOs (for main-belt asteroids, cross-continent parallax is only ~4–8″, typically within `recover`'s 5″–60″ search radius). **Severity: Low/Medium**, though resolving the site per target session inside `LinkSteps.path` is a trivial consistency fix.
2. **Recovery uses excluded frames — Real normal-use bug.**
   - Happens directly in the normal [F48](#f48-excluding-frames-and-finding-frames-with-many-false-detections) workflow (`detect` → `exclude` or GUI **Use** checkbox → `recover` / `board` / `coverage`) without altering any FITS files. [LinkSteps.path](src/main/java/eu/startales/spacepixels/tools/cli/LinkSteps.java#L269-L293) and [LinkSteps.search](src/main/java/eu/startales/spacepixels/tools/cli/LinkSteps.java#L416-L424) honor `excluded_areas.json` but never load `excluded_frames.json`.
   - Although `PathSearch` weights and clips frames, `Cutouts.stack` (used for `board` stacked cut-outs and `recover` sub-stack astrometry via `LinkedObjects.measure`) is a plain mean, and on short visits where `recover` is most useful, 1–2 excluded cloudy/glowing frames directly degrade both the stack and measurements. **Severity: Medium–High; worth fixing.**
3. **Duplicate heuristic dropping a distinct visit — Edge case (synthetic scenario requires curating overlapping folders).**
   - Under normal single-camera use with ISO-8601 `DATE-OBS` (and DECam's `DETPOS`/`CCDNUM`), two genuinely distinct visits cannot share the exact same first exposure timestamp and detector; the tested scenario (same exposure 1, different exposure 2) requires manually copying an exposure into two session folders. Skips are also reported in JSON (`duplicateOf` / `skipped`), not silent.
   - Narrow real-world caveats without messing with data: (a) non-DECam multi-CCD mosaics whose detector header is not `DETPOS`/`CCDNUM` (e.g. ZTF `CCDID`/`QID`, MegaCam `EXTNAME`) when two chips of the same exposure sit in one workspace, (b) legacy date-only `DATE-OBS` + `TIME-OBS` visits on the same night, or (c) preparing a small preview subset before adding the full unprepared session ([Workspace.markDuplicates](src/main/java/eu/startales/spacepixels/tools/cli/Workspace.java#L179-L181) prefers `prepared() != null` over image count). **Severity: Low** for normal use; inexpensive to tighten.
4. **`solve` accepting stale known-object predictions — Split: one realistic normal-use scenario, one data-editing edge case.**
   - **Normal use (uncommon):** running `solve` on frames *without* FITS site headers (common for amateur data) under a wrong/default workspace site, correcting the site with `init --site`/`--latitude`/`--longitude` (documented in `CLI.md`), and re-running `solve`. [SessionSteps.solve](src/main/java/eu/startales/spacepixels/tools/cli/SessionSteps.java#L224-L245) reports `existing` and keeps the wrong-site predictions. Does not affect frames with FITS site headers (such as DECam).
   - **Requires altering data in place:** changing the field or time span inside an already-prepared folder requires manually adding or replacing FITS files in place (note `solve` similarly omits field/key checks on `sky_catalogue.json` and `plate_correction.json`, whereas the GUI's [SessionMetadataStore.load](src/main/java/eu/startales/spacepixels/session/SessionMetadataStore.java#L40-L46) validates them). **Severity: Medium**; calling `SolarSystemStore.matches` plus a non-coordinate observer fingerprint is a clean fix.
5. **Default report selection returning pre-exclusion detections — Real normal-use bug (when mixing search modes).**
   - Occurs directly through standard CLI commands without touching data: run `detect --search both` (or separate `point` and `trailed`), exclude bad frames (`exclude`) or update excluded areas, then re-run `detect` with a narrower mode (such as the default `point` or `off`). [ObjectSteps.select](src/main/java/eu/startales/spacepixels/tools/cli/ObjectSteps.java#L75-L109) picks the new report for tracks/point but keeps the older pre-exclusion report for `trailed`, mixing pre- and post-exclusion detections in `objects`, `identify`, `itf` and `link`.
   - Does not occur when the user always runs and re-runs the same single search mode (e.g. always `point`, or always `both`). **Severity: Medium; worth fixing.**
6. **Input errors breaking the JSON contract / `--flag=false` — Real normal-use CLI bug.**
   - Pure CLI behavior, no data tampering: mistyping an option name or omitting a value exits 2 with empty stdout ([SpacePixelsCli.execute](src/main/java/eu/startales/spacepixels/tools/cli/SpacePixelsCli.java#L49-L67)), breaking scripts and AI agents that expect the documented JSON error object. Passing `--clear=false` or `--again=false` is silently treated as true ([SpacePixelsCli.Arguments](src/main/java/eu/startales/spacepixels/tools/cli/SpacePixelsCli.java#L448-L484)), which for `--clear=false` would unexpectedly clear saved exclusions or linked-object places. **Severity: Medium; worth fixing.**
7. **Double parsing of `report-data.json` and wasted orbit fits in `link` — Real normal-use performance waste.**
   - Happens unconditionally on every normal `objects`, `identify`, `itf` and `link` call ([ObjectSteps.select](src/main/java/eu/startales/spacepixels/tools/cli/ObjectSteps.java#L87-L90) parses `report-data.json` inside `ReportSummary.of(report)` solely to read `search` from `detection_config.json`, then parses `report-data.json` again on the next line). The redundant orbit fits in [LinkSteps.candidates](src/main/java/eu/startales/spacepixels/tools/cli/LinkSteps.java#L43-L48) occur in normal use whenever a session has separate covering reports (e.g. `point` + `trailed`). **No correctness risk; low-effort efficiency win alongside F50's other I/O fixes.**

### Current-code verification and combined implementation outline (2026-12-06)

**Result.** The six F50 correctness findings selected for the next implementation pass, together with F49 item 2, are already resolved in the current code. The earlier proposal to implement them was based on the historical review text above; no further behavioral fix is needed for these seven items.

| Finding | Current implementation and verification |
| --- | --- |
| F50 item 9: mirroring across RA 0°/360° | `NightLinker.mirrored` unwraps right ascension around the first object, normalizes results to `[0, 360)`, and derives rates from wrapped RA. `NightLinkerTest.controlMirrorsAFieldAcrossRaZero` covers the seam. |
| F50 item 12: all failed plus a skipped duplicate returns `PARTIAL` | `SpacePixelsCli.each` counts runnable sessions separately from skipped ones and returns `PARTIAL` only when failures and successes are mixed. `SpacePixelsCliTest.failuresAndBadOptionsGiveTheirOwnExitCodes` covers the all-failed case. |
| F50 additional finding 2: recovery uses excluded frames | `LinkSteps.path` loads `FrameExclusions`, omits excluded files while retaining the remaining files' metadata, and exposes `framesExcluded`. The same path supplies recovery searches and sub-stack measurements. This is source-verified; there is no direct recovery-exclusion regression test yet. |
| F50 additional finding 4: stale predictions after an observer change | `SessionSteps.savedElsewhere` requires both field/time coverage and `SolarSystemStore.sameObserver`. `SolarSystemClientTest.savedPredictionsKnowTheirObserver` covers observer identity; an end-to-end `solve` observer-change test is still absent. |
| F50 additional finding 5: stale reports after exclusions and mixed search modes | `ObjectSteps.select` compares recorded report inputs, omits incompatible faint-mover coverage, and reports stale or unverifiable legacy results in notes. `SpacePixelsCliTest.coverageReportSelectionHandlesOffPartialAndNamedReports` includes the exact exclusion followed by point-only rerun scenario. |
| F50 additional finding 6: malformed error JSON and values on switches | Parse failures use the JSON error result, and `Arguments.parse` rejects forms such as `--clear=false` and `--help=false`. `SpacePixelsCliTest.unknownOptionsAreRefused` covers these cases. |
| F49 item 2: linked nights receive different `trkSub` values | `export --one-object` sends all selected nights through `LinkedExport.object`, which combines an unidentified object into one tracklet under the earliest unsubmitted night's ID. `LinkedExportTest.anUnidentifiedObjectsNightsShareTheEarliestTrackletId` covers two nights, and `SpacePixelsCliTest.bothReportSupersedesSeparateReportsAndHandlesFtInStampsAndExport` checks one `trkSub` through the CLI. The proposed `--trksub`/`--same-object` syntax is obsolete; `--one-object` is the implemented interface. |

Focused tests passed on 2026-12-06: `SpacePixelsCliTest`, `NightLinkerTest`, `SolarSystemClientTest`, and `LinkedExportTest`.

**Suggested remaining sequence.**

1. **Close the two regression-coverage gaps first.** Add a recovery test proving excluded frames contribute neither pixels nor measurements while original frame numbering remains intact. Add a `solve` test that changes the effective observer on frames without a FITS site and confirms that predictions are fetched again rather than reported as `existing`. These tests protect existing fixes; they are not prerequisites for another correction.
2. **Re-audit F50's efficiency items before scheduling them.** This verification did not re-check every performance finding. For those still present, make separate behavior-preserving changes: deduplicate compatible `identify` queries while retaining explicit refresh and per-report results; use metadata-only FITS reads where pixel data is unnecessary; resolve recorded frame names before batched stamp reads; avoid repeated report-data parsing and filter link candidates before orbit fits. Preserve observation selection, uncertainty/control semantics, bounded memory, and explicit historical-report access.
3. **Reassess F49 items 1, 3 and 4 independently.** Their observation-flow storage and side-effect decisions remain design questions for this outline, not reasons to reopen the completed shared-tracklet work. Confirm their current behavior first, then agree where recovered observations live and whether measurement commands save them by default before implementation.
