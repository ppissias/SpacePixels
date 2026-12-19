# Feature requests

New or changed functionality for SpacePixels: what the application does, as opposed to how its code is organised. Design and refactoring work is in [DESIGN-IMPROVEMENTS.md](DESIGN-IMPROVEMENTS.md). Detection and photometry algorithm proposals belong to JTransient's [feature requests](../JTransient/FEATURE-REQUESTS.md), and solver features to JPlateSolve's [feature requests](../JPlateSolve/FEATURE-REQUESTS.md).

A request is a proposal until the maintainer decides on it. A settled choice is marked **Decision (made)** and kept in the maintainer's words, followed by what that choice resolves. Points that are still open stay listed as decision points. Remove requests when implemented or closed; describe implemented behaviour in [MANUAL.md](MANUAL.md) and the developer documentation, and use git history for the proposal and its reviews.

| ID | Request | Status |
|---|---|---|
| [F04](#f04-command-line-for-asteroid-searches-by-ai-agents) | Command line for asteroid searches by AI agents | Stages 1–3 (22 commands, incl. `object --link-reports`, `quality`, `tune`, `profile`, `sky`, `sources`) implemented (2026-12-09); `picture`, `masks`, lock file, extra `objects` flags and `--progress json` deferred until needed |
| [F09](#f09-consolidated-super-report-for-iterative-runs) | Consolidated "super report" for iterative runs | Retained for future work; matching and evidence-selection policy to be proposed |
| [F23](#f23-fixed-camera-and-all-sky-sequence-analysis) | Fixed-camera and all-sky sequence analysis | In progress (2026-12-19): a `transients` command and report for frames from a fixed camera; meteors, aircraft, satellites and other transients; FITS, XISF and what Java reads, no camera raw; a screening pass learns the hot pixels, star motion and star shape, then a detection pass with a rolling background; sample nights found |
| [F24](#f24-calibrated-magnitudes-for-variable-stars) | Calibrated magnitudes for variable stars | Reviewed 2026-11-03; estimated-G scope proposed, implementation deferred |
| [F34](#f34-moving-object-light-curves-and-rotation-periods) | Moving-object light curves and rotation periods | Light curves shipped (F33 stage 5 + JTransient MP-1); rotation-period search remains open (F33 retired) |
| [F35](#f35-raw-colour-frames-in-the-viewers) | Raw colour frames in the viewers | Left for later (2026-11-24); the rest of the Bayer-metadata request is implemented |
| [F37](#f37-data-quality-masks-and-a-session-exclusion-mask) | Data-quality masks and a session exclusion mask | DECam masks and **Refresh from masks** implemented; mask downloads and other formats remain |
| [F38](#f38-agent-board-the-agent-shows-results-and-the-user-reviews-them) | Agent board: the agent shows results and the user reviews them | Steps 1–2 and Board drill-down into HTML report & standalone Asteroids & Comets implemented (2026-12-09); later steps deferred |
| [F40](#f40-sessions-with-changing-transparency-and-seeing) | Sessions with changing transparency and seeing | Report & Asteroids & Comets frame evening-out implemented (2026-12-07); main-window blink, cloudy tracks, seeing-adaptive mask and main-window chip remain |
| [F45](#f45-faster-and-more-resilient-solar-system-predictions) | Faster and more resilient solar-system predictions | Stage 1 and within-session Horizons reuse implemented (2026-12-03, 2026-12-05); stages 2–4 remain |
| [F58](#f58-mpc-itf-check-for-recovered-and-added-nights) | MPC ITF check for recovered and added nights | Investigated and all decisions made (2026-12-18); ready to implement |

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

**Decision (made, 2026-12-19):** the maintainer's answers to the open questions:
- Camera: "I would not like to have a specific camera or lens in mind it should be generic."
- Formats: "I'm terms of format, I would like to have all standard formats including Nikon and canon raw files." (Raw files were dropped later the same day; see below.)
- Timestamps: "I do not know the answer. We can assume something when this information is missing."
- Coordinates: "Yes camera pixels are more than enough!"
- Purpose: "The main purpose of the feature is to identify streaks , meteors and anything transients."
- Mode: "It would be a special mode, separate from the current analysis and report path, a parallel processing / detection path. It can of course reuse JTransient and SpacePixels and JPlatesolve facilities to detect object."

**Decision (made, 2026-12-19):** on reading raw files: "We exclude native libraries, so it should be all Java. It should be all Java libraries, and I'm not sure if there are any Java libraries available for reading Canon and Nikon RAW files."

**Decision (made, 2026-12-19):** "we actually skip supporting RAW formats for Canon, Nikon and other cameras. So we can record that decision because there is no reliable way to do it in Java. So it would need to read one of the standard formats like the ones we support or TIFF".

**Decision (made, 2026-12-19):** on telling stars from transients: "It needs to not to make assumptions that everything will move in a straight line, but the broader assumption should be that it moves the way it actually should move if you have a white field [wide field] which appears to be also circular or as part of an ellipse." "We try to understand the motion of the stars, and that somehow is learned a bit in the background, and we flag things that are going differently." "the average elongation of the stars should be kind of understood, and it should filter out like typical elongations in that area with the same direction, so that's almost certainly a star."

**Decision (made, 2026-12-19):** "We should definitely read JPEG, PNG, and whatever Java can easily read, and also TIFF for sure. And of course also fits like we do now, fits and XIF [XISF] images." "I think there should be like a first round, like it should screen, like it should first go through all the files to like learn the background and the movement of the stars, and then it should do like the regular pass to detect any kind of transients. Mostly this could be for meteor hunting, but it could be like also planes and other kind of transients."

**Decision (made, 2026-12-19):** "I think we should also record aircraft, satellites and other transients, because in the end it would be, I don't think it would be a significant burden in the whole like feature." "still we could have these classifications, like already try to think and see what matches." "we are mature enough to start the implementation, and then I think we should start indeed just as part of like testing to command line, like, and then it produces a report." The report shows "some general information, then the detections", with an overlay showing where each detection is in the image, "and then the image is just opened in a new tab, and the user can do whatever they want with the image. And it could also produce, I mean, of course, like a JSON file with all the files that contain like detections." "We should also think about think and identify hot pixels. That should be easy because everything is fixed. So this should be like learned as part of the background."

**Decision (made, 2026-12-19):** "there should be perhaps a rolling median for the background, because indeed, as time changes, like the background will change. It will be perhaps more bright, more dark, and also maybe if we have some buildings, this would also perhaps slowly change overnight." "I think we have enough to start experimenting."

**What these decisions resolve.**
- **Generic camera.** Nothing is entered per camera or lens. The scale, the star motion, the star shape, the cadence, the noise, the foreground and the hot pixels are measured from the frames. No plate solution is needed.
- **Formats.** The formats SpacePixels reads now (FITS, tile-compressed FITS, XISF) and every format Java reads without an extra library: TIFF, JPEG, PNG, BMP and GIF. Camera raw files are not read: no maintained raw decoder is written in Java. [jrawio](https://github.com/tidalwave-it/jrawio-src) (Apache-2.0) is dormant, targets Java 1.5, has only pre-release versions and predates Canon CR3; [java-raw](https://github.com/qrux/java-raw) has no licence and its author calls it "very broken"; LibRaw and its Java bindings are native code. Users convert raw files to TIFF or FITS with their own software first, as the 2016 sample night was converted to calibrated TIFF by a stacking program.
- **Camera pixels.** Each result is a frame number, the time as recorded, and positions in camera pixels. Sky coordinates, SatChecker identification and meteor-shower association move to the second version.
- **A separate mode.** It has its own entry (a window and a CLI command), its own output folder and its own night report. Frames never go through import, preparation, alignment, quality control, Auto-Tune or the session report, and the aligned pipeline is unchanged. Shared code is called, not copied: JTransient's source extraction, streak shape classification and streak linking; SpacePixels' frame readers, report styling and viewers. JPlateSolve is not needed in the first version; a solved frame could later give the pixel scale and the pole.
- **Purpose.** Meteors, aircraft, satellites and any other transient are all recorded, and each event says which of them it matches: streaks in one frame, streaks that continue across frames, dotted trails and point-like transients, flashes included. No isolated bright event is assumed to be astronomical.
- **Two passes.** A screening pass reads every frame first to learn how the background changes, the motion of the stars, their usual shape in each part of the frame and the conditions through the night; a detection pass then reads the frames again and flags whatever moves or looks differently. Star paths are not assumed to be straight. See [learned star motion and shape](#learned-star-motion-and-star-shape).

**Application and engine ownership.** SpacePixels owns the chronological file inventory, reading, batching, progress, cancel and resume, and the night report; JTransient owns detection and the science. The two meet through an explicit streaming contract (below).

**Questions to investigate.** Compare fixed batches of 50 or 100 frames with time-based windows and adaptive segmentation driven by sky brightness, clouds and stellar motion. Assess overlaps and state needed to avoid losing or double-counting events at boundaries. Explore robust temporal backgrounds in camera coordinates, moving-star suppression, sensor defects, lens distortion and horizon masks, intermittent clouds, per-window tuning and cross-window event association. Distinguish single-frame meteor evidence, multi-frame satellite evidence and point-like flashes.

### F23 sample data (2026-12-19)

The `00_features` folder of the test data has no fixed-camera sequence: its unaligned sets are tracked Seestar sessions (the pointing stays the same from the first frame to the last). The maintainer's tripod meteor sessions from 2012 to 2017 are on the development machine; `LOCAL-ENVIRONMENT.txt` gives their location. They are untracked DSLR and phone sequences, read only, never modified:

| Session | Camera and lens | Frames | Files SpacePixels can read | Exposure | What it adds |
|---|---|---|---|---|---|
| Perseids 2017 | Canon EOS 100D, 18 mm f/3.5 | 1,458, every 17.0 s, no gap | JPEG, 1920 × 1280, from the camera | 15 s, ISO 1600 | The maintainer kept 27 frames with events, alone or in runs of up to five consecutive frames. Two of them show dotted aircraft trails and short straight streaks. A roof and lit trees fill the edges. |
| Perseids 2016, 15–16 Aug | Canon EOS 100D, 18 mm on an equatorial mount | 475 of 515 | Calibrated TIFF, 16-bit RGB, 2604 × 1738, made by DeepSkyStacker from the CR2 files; no time inside, only in the file names | 20 s, ISO 800 | Tracked at a custom non-sidereal rate (measured 0.48–0.49× sidereal per camera second); not a fixed-camera sample. Times from file names only |
| Perseids 2016, 13 Aug | Canon EOS 100D, 18 mm | 100 | CR2 only (the TIFFs there are brightened or resized copies) | 20 s, ISO 800 | Needs converting first |
| Perseids 2012 | Canon EOS 20D, 18 mm f/3.5 | 121 | CR2 only | 20 s, ISO 400 | Needs converting first; the file names start with a noise value, so name order is not time order |
| Perseids 2015 | Phone, 4.4 mm f/1.8 | 70 | JPEG, 5312 × 2988 | 4–15 s, ISO 200–800 | A phone camera with changing settings |

The sessions show why times cannot be trusted as given. The capture program wrote a time into each raw file's name, and it is 53 minutes to 2 h 15 min later than the camera's recorded time: a steady 54 minutes in 2012, 55–59 minutes on 13 August 2016, and from 53 to 135 minutes, changing during the night, on 15–16 August 2016. Neither time says which zone it uses.

### F23 analysis (2026-11-02, sample setup added 2026-12-19)

**Star motion rules out batches of a fixed number of frames.** In a fixed camera the stars drift at about 15″/s × cos δ. With a star width (FWHM) of 2 px, or 2.5 px for the 50 mm lens:

| Setup | Scale | Drift of one FWHM at δ = 0 | Star trail in a 10 s exposure | Drift over 50 × 10 s |
|---|---|---|---|---|
| All-sky fisheye, 1.55 mm lens, 2.4 µm pixels | 319″/px | 42 s | 0.5 px | 24 px |
| 14 mm lens, 5.9 µm pixels | 87″/px | 12 s | 1.7 px | 87 px |
| 18 mm lens, 4.3 µm pixels (the sample DSLR at full resolution) | 49″/px | 7 s | 3.0 px | 152 px |
| 50 mm lens, 4.3 µm pixels | 18″/px | 3 s | 8.5 px | 424 px |

A median of a batch keeps the stars only while they move less than about half a FWHM: about two 10 s frames for the all-sky camera. Otherwise the stars drop out of the median, escape the star mask and become sidereal-rate "tracks". Warping the frames onto a common sky frame would allow batches, but then the horizon, trees and hot pixels move instead and must be masked in camera coordinates first. Fisheye distortion would also have to be modelled to about 0.1–0.2 px over tens to hundreds of pixels.

In the fixed-camera sample, at the celestial equator, a star moves about 1.7 px during one exposure and 1.9 px between frames in the 2017 JPEG night (133″/px). The 18 mm lens sees about 63° × 45° on this camera, so the motion changes in size and direction across the frame: one shift for the whole frame, as SeleneWatch uses at video rates, does not fit. (The 2016 TIFF night was shot on an equatorial mount tracking at a custom non-sidereal rate, not on a fixed camera; see the decision below. Earlier fixed-camera estimates for it, 3.0 px per exposure, 4.3 px between frames and a 71% exposure share, do not apply.)

### F23 proposed design (revised 2026-12-19)

**Input.** The user picks a folder. Frames are read where they are, one at a time, and are never copied or converted on disk.
- FITS, tile-compressed FITS and XISF use the existing readers; TIFF (8 and 16 bit, monochrome or RGB), JPEG, PNG, BMP and GIF use Java's own image reading, with no new library.
- A colour frame becomes its luminance for detection. The colour of each event is measured from the original pixels for the report (an aircraft's red and green lights, a meteor's colour).
- **8-bit stretched files** (most phone and all-sky output) are less sensitive and their noise is not linear. Thresholds come from the measured noise, so they still hold, and the report says that the input was 8-bit and stretched.
- **Mixed folders are accepted.** A change of exposure, ISO or gain, or of frame size, starts a new segment instead of being refused as import refuses it.

**Times.** When information is missing, SpacePixels assumes it and says so:
1. Source: the FITS `DATE-OBS`, else the EXIF original time in a TIFF or JPEG (with its sub-seconds and offset when present), else a date and time in the file name, else the file's modification time. The report names the source of every frame's time.
2. A time marks the start of the exposure unless the file says otherwise. Without a recorded offset, it is the camera's local time in an unknown zone: it is shown as recorded and never labelled UTC.
3. Frames are ordered by time. Without times, frames are ordered by name, with numbers compared as numbers.
4. Detection uses only the order and the intervals between frames. A gap longer than 1.5 times the usual interval ends a streak's continuation. Absolute times only label the results.
5. When two sources disagree, as in the samples, the image's own metadata is used and the difference is reported.
6. The stars are a clock: the sky turns 15.04″ per second, so the measured rotation between two frames gives the time between them. A recorded interval that disagrees with it is reported, and the measured one is used.

**Two passes.**
- **Screening pass.** Reads every frame once, at reduced resolution where that is enough, and records each frame's time, settings, sky level, noise and star count, and the positions and shapes of its bright stars. From these it fits the star motion over each whole segment (long arcs fix the pole and the focal length best), learns the star shape in each region, chooses the background window, builds the hot-pixel map and the foreground mask, splits the night into segments and checks the recorded times against the stars. Robust fitting keeps aircraft and meteors out of the fit. Its results are saved in the output folder with a short screening report: frames, time span, cadence and gaps, the conditions timeline, the segments and why, the learned pole and star paths drawn on a frame, the foreground mask and the time check. The user sees whether the night is usable before detection starts.
- **Detection pass.** Reads the frames again in time order, subtracts the rolling background, extracts sources, applies the star test with the screening results and reports the events. It can be run again with other settings without repeating the screening, as long as the frames have not changed.

<a id="learned-star-motion-and-star-shape"></a>

**Learned star motion.** The sky turns as one rigid body about the celestial pole at a known rate. For a lens without distortion this has two consequences, whatever the pointing and the focal length:
- each star moves along a conic in the image: a circle when the camera points at the pole, otherwise an arc of an ellipse, a parabola or a hyperbola, and a straight line only for stars on the celestial equator;
- the motion between any two frames is one projective transformation (a homography), fixed by about five numbers (the focal length in pixels, the image centre and the direction of the pole) and the time between the frames.

So the motion of every star in the whole night follows from a few numbers learned from the stars themselves, plus a smooth correction for lens distortion (wide-angle and fisheye lenses) and for refraction near the horizon, learned the same way. In the screening pass, bright stars are matched between consecutive frames (they move only a few pixels) and the model is fitted over each whole segment, following slow changes such as a tripod settling. Where it predicts the stars badly, the residuals say so; when the stars stop agreeing with it (a bumped tripod), a new segment starts.

**Learned star shape.** During an exposure every star moves along a short piece of its path, so each star is a short trail whose length and direction depend on where it is in the frame; the optics add their own shape, especially in the corners, and bright stars are larger. SpacePixels learns the usual star shape in each region of the frame (length, width and direction, by brightness) from the stars themselves in the screening pass, as it changes through the night (focus and dew). The motion model predicts the trail; the learned shape says what the stars really look like there.

**What counts as a star.** A source is a star when both hold:
1. its shape matches the usual star shape in that region, and
2. there is light at its predicted positions in the neighbouring frames.

Shape alone is not enough: a short meteor or a slow satellite can move in the stars' direction with a star-like length. Presence alone is not enough either: a faint star can drop below the detection threshold in one frame. So the neighbouring frames are measured at the predicted position with a lower threshold than the one that finds candidates, and a star whose predicted position is behind the foreground or outside the frame is not expected there.

**What is flagged.** Everything that fails the star test, described by how it differs:
- longer than the local star trail, or in another direction: a streak (S); continuing in the next frames at a steady rate: a streak track (ST); made of evenly spaced dots: a dotted trail;
- star-shaped but missing at its predicted positions in the neighbouring frames: a point transient (A). Sharper than a star means a cosmic ray or hot pixel;
- moving from frame to frame at another rate or in another direction than the sky: a moving object;
- fixed in camera coordinates while the sky moves: hot pixels, foreground lights, and geostationary satellites.

**Rolling background.** For each frame, the median of the frames within a few minutes before and after it, in camera coordinates: a time window, not a frame count, shorter where the sky changes fast (twilight, moonrise). It follows the sky getting brighter or darker and the slow changes of the foreground through the night (lit buildings, moonlight on trees), and it holds only what does not move with the sky: sky glow, light pollution, the foreground and hot pixels. The stars have moved on: in the 2017 night they move about 1.9 px a frame at the celestial equator, so a star covers a given pixel in one or two of the 21 frames of ±3 minutes. Near the pole, where the stars hardly move, they stay in it, which does no harm. A window never spans a segment boundary, and a sudden change (a light switched on) starts a new segment. The screening pass chooses the window for each segment and builds the hot-pixel map and the foreground mask (roofs, trees, horizon) from these medians; the detection pass computes the rolling median as it reads, keeping only the window's frames in memory, and subtracts it before sources are extracted.

**Pixel-level check (to measure).** A streak too faint to be extracted as a source can still show in a difference image: the neighbouring frames moved onto the frame by the learned motion, and their median subtracted. The first test measures whether this finds anything the source test misses, before it is built.

**Segments by conditions.** The screening pass records each frame's sky level, noise, star count (a drop means cloud), star width and any change of exposure, ISO, gain or size. It splits the night at twilight, clouds, moonrise, setting changes and a bumped tripod. Each segment has its own learned motion, star shape and background.

**Boundaries.** At segment edges and on resume, open streak chains are carried over and the frames needed for the star test are read again. The screening results are saved, so a resumed or repeated detection pass starts from them.

**Detection.** On each frame minus its rolling background, reuse JTransient's source extraction, streak classification and streak linking, in camera coordinates. Streaks are linked only between neighbouring frames, because long paths curve.

**What is reported.** Each event says what was measured: its frames, length, direction, rate, brightness along the streak and in the frames before and after, and how it failed the star test. It is not presented as an identification. The kinds, with the report's existing letters where they fit:
- **S, single-frame streak:** a streak that does not continue in the neighbouring frames. Meteors look like this, and so does a satellite that flares within one frame.
- **ST, streak track:** a streak that continues end to end across consecutive frames at a steady rate. Satellites look like this.
- **Dotted trail:** a streak made of evenly spaced dots, as from an aircraft's blinking lights.
- **A, point transient:** point-like light in one frame. Its sharpness is compared with the local star shape, because a cosmic ray or hot pixel is sharper than a star, and it is checked against the hot-pixel map and any streak path.

Each event also says what it matches (meteor, satellite, aircraft, a point flash), with the signs that fit and those that do not; see [the first version](#f23-first-version-ready-to-implement-2026-12-19).

**Thresholds.** Set from the measured noise, with false alarms per hour measured on negated frames minus their background (the null test used for the faint-streak gate). The calibrated Auto-Tune works on aligned stacks and does not carry over.

**Contract.** JTransient gets two entry points, one per pass. Each accepts monochrome frames one at a time in time order and says when each frame can be released. Screening returns the sky model (for each segment: the learned motion, the star shape by region, the background window, the hot-pixel map and the foreground mask), the conditions timeline and the time check; detection takes the sky model, computes the rolling background as it reads, and returns the events and timings. Results must not depend on how the application reads the frames. SpacePixels does the inventory (formats, times, gaps), read-ahead, progress, cancel and resume (the screening saved once, detection saved per segment), the screening report and the night report: a conditions timeline, the learned motion (the pole and the star paths drawn on a frame), the events with cut-outs from the frames before, during and after, and a map of all events on one frame.

**Cost estimate, to be confirmed by a prototype.** Extraction took 1.36 s per 61-megapixel frame on a wide-field test session, so about 0.15 s for a 6.4-megapixel frame. Every frame is read twice: a 3,000-frame night of 16-bit 6.4-megapixel frames (39 GB) takes about 1–5 minutes per pass to read, depending on the disk. Matching the stars and the star test cost little next to that; the rolling background (a running median over the window's frames) and the optional pixel-level check are the unknowns. A 16-bit 6.4-megapixel frame is about 13 MB. Memory stays bounded whatever the length of the night: about 0.3 GB for 21 frames of 6.4 megapixels, about 1 GB at 24 megapixels, plus working buffers.

**Validation.** The 2017 JPEG night is the reference sample (the 27 kept frames, labelled by what each shows, are the first known events). The 2016 TIFF night is used only for checks that do not depend on the sky's motion, such as cloud and transparency flags, or not at all; do not tune for it. Add nights that are clear, partly cloudy and moonlit, with twilight edges and with heavy air traffic. Inject synthetic streaks and flashes into real frames, including streaks along the stars' direction with a star-like length, to measure recovery by brightness, length and rate. Use negated frames and a cloudy night as negative controls. Measure how well the learned motion predicts the stars across the frame, false alarms per clear hour, events across segment edges and resumes, throughput and peak memory.

### F23 first version (ready to implement, 2026-12-19)

**Settled by the maintainer's decisions.**
- **A command-line run that writes a report.** The window comes later and calls the same service.
- **All kinds are recorded:** meteors, aircraft, satellites and other transients.
- **Hot pixels** are learned in the screening pass, as part of the background, and left out of detection.
- **The background is a rolling median** that follows the sky and the foreground through the night.
- **The report** gives the general information first, then the detections. Each detection shows where it is in the image, with an overlay, and links to the image, which opens in a new tab.
- **A JSON file** lists every file with detections, and the detections in it.

**Decision (made, 2026-12-19):** custom-rate tracking is out of scope: "it's a very special case. We shouldn't work on solving these kind of cases." The typical use is a fixed camera: "the typical use case now is like we just point and shoot every 5 seconds." Supporting sequences tracked at the sidereal rate (stars fixed, foreground moving) is "perhaps something to consider" later; it is not part of the first version. The 2017 JPEG night is the reference sample; the 2016 TIFF night is a tracked night and is not used for motion-dependent validation or tuning.

**Proposed for the first version** (confirm or change when implementation starts):
1. **The command.** `spacepixels-cli transients <folder>`, with `--output <dir>`, `--exclude <excluded_areas.json>` and `--screen-only`; it follows the CLI's [output and exit-code conventions](CLI.md#output-and-exit-codes) and needs no workspace. (`sky` is already a command.)
2. **Where results go.** A new `transients_<date>_<time>` folder next to the frames, as `detections_<date>_<time>` is now, or the `--output` folder. Frames are never written or changed. Runs on the sample nights write to a scratch folder.
3. **What each event matches.** Each event lists the kinds whose signs it shows, with the measurements, instead of one forced label:
   - **meteor:** one frame, nothing at its place before or after, straight or nearly so, brightness changing along the streak, often cut off by the frame edge or the foreground;
   - **satellite:** continues end to end across consecutive frames along a smooth path at a steady rate, steady in brightness or flaring;
   - **aircraft:** a dotted, blinking trail, usually across several frames and slower; red, green and white lights in colour frames;
   - **point flash:** star-shaped light in one frame, missing from its neighbours; a cosmic ray or hot pixel is told apart by its sharpness and the hot-pixel map;
   - **other:** fails the star test without matching any of these.
   Light over much of the frame at once (lightning, headlights on cloud, a torch) is a condition in the timeline, not an event.
4. **The report** (`transient_report.html`, in the style of the SpacePixels reports):
   - **General information.** The folder, frames and formats, the time span and where the times came from, the cadence and gaps, and how much of the night was exposed: 15 s every 17 s is 88% in the 2017 night, and a meteor between exposures is missed. Also the segments and conditions timeline, the learned pole and star paths on a frame, the hot pixels and the foreground mask, the excluded areas, and the counts by kind.
   - **Detections.** One entry per event: cut-outs from the frame before, the frame itself and the frame after, with the event outlined; what it matches and why; time, frame, position, length, direction, brightness and colour; and a small picture of the whole frame with the event marked.
   - **The image link.** Browsers show JPEG and PNG but not TIFF, FITS or XISF. For every frame with an event, the report writes a full-size viewable copy, stretched for display and with the overlay, and the event links to it; the original file is linked as well.
   - **A map of all events** on one frame.
5. **The JSON file** (`transients.json`). The run's settings and versions and the screening summary, then every frame that has an event: its file, its time and where the time came from, and its events, each with its kinds and evidence, pixel positions and end points, length, direction, brightness, colour and frames. The schema goes in CLI.md.
6. **Hot pixels in detail.** Pixels that stand above their surroundings in the rolling background throughout a segment are hot. A pixel that lights up at the same camera position in many frames, while the sky moves, is a warm pixel and joins them. Both are listed in the screening report.
7. **Excluded areas.** Rectangles in the existing `excluded_areas.json` format, for lights or trees the learned foreground mask misses.
8. **Too many events in one frame** (twilight, cloud, passing headlights) are capped and the frame is marked as a condition, instead of filling the report.
9. **Times.** An optional `--clock-offset` states the camera clock's zone or error, so meteor times can be given in UTC. Without it, times stay as recorded.
10. **EXIF.** Java's own metadata reading first, and metadata-extractor (Apache-2.0, pure Java) only if it falls short.
11. **Tests and documentation.** Unit tests with injected events. The 2017 night, with its 27 kept frames labelled, joins the reference datasets with a baseline once the first version runs. CLI.md, MANUAL.md and README.md describe the command.

### F23 scratch test results (2026-12-19)

**Scope.** A scratch prototype in Python on the two sample nights, not product code: reduced-resolution screening and star counts, the projective star-motion fit, local star shape, rolling-median background, hot-pixel and foreground maps, a source extractor and star test (shape plus matched-flux neighbour presence), injected meteors and point flashes, negated-frame null tests, the motion-aligned pixel-level difference, and timing and memory. The sample folders were read only; no repository code was changed.

**Decision (made, 2026-12-19):** fallback direction: "if this like starts to be too complicated, perhaps I would propose to focus on detecting streaks. So and the streak would be either a satellite or a meteor." ... "if you see like it's not going well and it looks like we're following like a path where it doesn't look promising, we can focus on the primary goal ... the reduced scope, which is detecting streaks." The full scope stays for now. A streak-only first version (meteors and satellites, single-frame streaks and streak tracks) is the fallback if the full scope proves too complicated or the measurements are not promising. The first version is ordered streak-first: screening; single-frame streak grouping and satellite linking across frames; the CLI, report and JSON for streaks end to end on the 2017 night; then dotted trails; then point flashes and cosmic rays.

**2017 JPEG night.** 1,458 JPEG frames, 1920 x 1280, 15.0-15.4 s exposures, ISO 1600. Camera times 22:33:44 to 05:25:02 (411.3 min), interval median 16.94 s (16.53-17.85 s), no gaps above 1.5x median; 27 kept frames. Reduced screening took 50 ms/frame; dark-period star counts 600-850; the response drops at 23:55-00:02 and from about 04:04 (212 frames below 0.75, twilight); sky median 36-53 ADU dark, 247 near dawn; JPEG noise 1.9-2.0 ADU.
- Star motion: focal length 1570.2 px, image centre (983.9, 617.5), pole direction (2.6072, 0.0061 rad); lens distortion negligible. Fit on 4,329 matches: RMS 0.144 px, median 0.092, p90 0.200. Held-out validation on 4,358 matches: RMS 0.165, median 0.096, p90 0.202, p99 0.342. Centre third RMS 0.098 / median 0.068 px; corners 0.126-0.348 / 0.104-0.147; radial rings 0.097-0.258. Early/mid/late epoch fits stable (f 1590/1565/1574 px, RMS 0.139/0.178/0.146). Long-baseline residuals: k=1 0.235/0.093 px (RMS/median), k=5 0.198/0.139, k=10 0.266/0.223, k=30 0.674/0.591, k=60 1.279/1.153. Time check on 10 pairs (about 168 s): measured/recorded interval 0.9950-1.0014 (mean 0.9975, std 0.0022).
- Star shape (moving stars, early/mid/late): FWHM major median 2.0-2.5 px (centre 1.9-2.2, edges up to 2.6-2.7), minor 1.45-2.0, elongation 1.2-1.44; predicted trail 0.83-1.3 px. The major-axis direction against the motion direction has median deviation 30-50 deg (p75 about 60 deg), so the elongation is optics/sampling rather than trailing; its spatial pattern is stable through the night (left 14-28 deg, right 54-74 deg from motion).
- Rolling background: smoothed residual noise 0.94 ADU (spatial high-pass) falling to 0.64/0.74/0.77/0.82 for 5/9/11/15-frame medians; unsmoothed residual 2.1-2.4 ADU. Star signal retained (median ratio): 5 frames 0.667 (p10 0.204), 9 frames 0.944 (0.537), 15 frames 0.986 (0.866); slowest stars 0.72 at 9 frames, 0.95 at 15. Predicted-star coverage at 4/6 sigma: raw 99.7%; 5 frames 83.5/78.2%; 9 frames 94.2/91.3%; 11 frames 95.9/94.3%; 15 frames 97.3/96.3%. Residual peaks at 6 sigma per frame: raw 1,804, 9 frames 1,596, 15 frames 1,721 (mostly real faint stars, which the star test removes).
- Hot pixels and foreground: whole-night median gave 70 hot (above 8 sigma = 8 ADU) and 238 warm (4-8 sigma) isolated sky spikes; median excess 18 ADU, maximum 47; the rolling background absorbs them (background excess median 14 ADU). A simple median-versus-spatial-median foreground mask covered 6.05% of the frame (21.55% after 15 px dilation) but missed dark foliage interiors and moving branches: crops show wind-blown leaves inside the mask's sky, and negated-frame null events (9 in 10 frames) were all at the bottom foliage while sky null events were zero. Real-frame false events were moving foliage or defocused close objects; one unkept frame showed a genuine long streak.
- Star test (6 sigma source threshold, shape limits learned per region and brightness, matched-flux presence): clean frames gave 0-1 star false events per frame; at 5 sigma 2-8 per frame from near-threshold faint stars; at 7-8 sigma about 0. In kept frames the events stand out: a 28-source streak spanning x 338-615, y 679-878 (max 74 sigma, presence ratios 0.00-0.05); a long streak on the left (x 42-292, y 465-646); a dotted trail of 6 round star-like presence-failing sources at x 209-239, y 730-831, SNR 44-52, spacing 15-17 px; streaks and dotted chains in consecutive frames (351-353, 494, 542-546, 683-686). False sources were bright-star blends/optical outliers failing shape only (elongation 1.73-1.89 against limits 1.49-1.81) and a fixed camera-coordinate source skipped by the presence test at the foreground edge.
- Injected meteors: recovery against injection-only smoothed peak SNR at a 6 sigma threshold: 0% below 4 sigma; 11-33% at 4-5; 33-59% at 5-6 (42% on clean sky); about 29% at 6-7; 93-94% at 7-8; 100% at 8 sigma and above. Clean high-SNR misses (>=7 sigma) were 2 of 118 (about 2%), both shape-passing short streaks that accidentally passed neighbour presence. Short streaks (6-25 px) along the stars' direction behaved like cross-direction ones once detected; no along-motion blind spot. Point flashes of star-like width: 0% at 5.6 sigma and below, 18% at 7-8 sigma, 92% at 10-15 sigma, 100% above 15 sigma. A sharp 0.5 px PSF is strongly penalised by 1.3 px smoothing (amplitude 40 gave only 6.2 sigma injection-only; 3 of 12 flagged), so sharpness must be tested on the unsmoothed frame.
- Pixel-level check: median of 6 motion-aligned neighbours, 0.36-0.45 s/frame in Python. Smoothed noise 0.68-0.73 ADU against 0.78-0.81 for the plain residual; star residuals fell from p50 22 sigma to p50 2.5-2.8, p90 5.1-5.3, p99 8.7-9.0, max 9.6-13.3; 21-22% of stars remained above 4 sigma; unmasked hot pixels remained at p50 1.5, p90 4, max 12-20 sigma. Peaks above 5 sigma per frame fell from 2,300-2,800 to 69-105; negated aligned peaks above 5/6 sigma were 3-9 and 1-4 per frame. Null line score (mean of 15 samples/sigma): plain residual p99.9 3.9-8.4 (max 5.9-9.1); aligned p99.9 1.18-1.32 (max 1.18-1.46), a 5-6x clutter reduction. Injected streak line score 0.78 x amplitude in ADU (amplitude 1 -> 0.78, 2 -> 1.54, 4 -> 3.07, 6 -> 4.60) over baseline 0.3-0.6: matched lines can see 2-2.5 ADU streaks (smoothed peak 1.4-1.6 sigma) above null p99.9 about 1.3, while source extraction needs 10-12 ADU (peak about 7 sigma), about 4-5x fainter for a known line.
- Throughput and memory (Python prototype): 0.52 s/frame steady state on JPEG (read of the 21-frame window plus median 615 ms; 9/11/15-frame medians 164/210/308 ms); working set 336 MB, peak 373 MB.

**2016 TIFF night (tracked at a custom non-sidereal rate; not the reference sample).** 475 TIFF frames, 2604 x 1738, 16-bit RGB (27 MB each), read in 0.17-0.22 s cold and 0.04-0.05 s warm. 475 of 515 raw files (40 missing). File-name times span 22:33:15-05:53:51 (440.6 min), interval median 54.6 s (32.9-93.0 s), 9 gaps above 1.5x median. Camera EXIF times read from the raw originals (diagnostic only; the TIFFs carry no time) span 372.9 min, intervals median 27.7 s, mean 47.2 s, with frequent 51-55 s gaps and gaps up to 211 s; paired by exact file name (not by order). File write times follow the file names (about 54-57 s between files); camera EXIF intervals do not. Star speed correlates with camera EXIF intervals (coefficient of variation 0.17) and not with file-name intervals (0.67).
- Motion (tracked night; not a fixed-camera reference): per-pair projective fits with free rotation give 0.10 px median residual for every pair (including gaps; fitted rotation 0.42-0.68 of sidereal x EXIF interval). Across the night the star field rotates at about 0.49 x sidereal per camera EXIF second: image shift 1.0-1.3 px and image rotation 0.75-0.94 mrad per 26-27 s interval. With the focal length anchored from the validated 2017 lens fit scaled to 2604/1920 (2130 px; 18 mm half-resolution estimate about 2100 px), the image shift and rotation are both about half of the sidereal prediction. Pole-bias test: fitting one pair with sidereal time and a free pole gave best RMS 0.53-0.57 px (fixed 2100 px) against 0.14 px with free rotation; convergence-point geometry and the shift/rotation ratio place the boresight at declination 52-59 deg, consistent with the Perseid pointing; stacked star profiles along and across the motion are equal (FWHM 7.59/7.63 px), so there is no trail along the motion. A global fit with one time scale gave f=2320 px, centre (1213, 892), pole (2.6306, -0.4236 rad), scale 0.481 per EXIF second; held-out validation n=4,991 RMS 0.264 px, median 0.159, p90 0.351, p99 0.574; centre third 0.270/0.155; top-left 0.219/0.166, bottom-left 0.211/0.160, top-right 0.659/0.251; radial 0-0.4 0.266/0.152, 0.4-0.8 0.218/0.153, 0.8-1.2 0.324/0.172; long-gap pairs had 0.7-1.5 px median residuals under one global scale. The maintainer confirmed on 2026-12-19 that this night was shot on an equatorial mount tracking at a custom non-sidereal rate, which explains the measured 0.49x; the decision above puts it out of scope. The numbers stand as evidence that the star clock measures and reports such a mismatch, and as motion-independent checks (cloud and transparency flags, hot pixels, foreground). The screening report should state plainly when the rate is far from sidereal x recorded times, for example "star motion is 0.49x what a fixed camera would show: tracked mount or wrong times", and detection needs no tuning for it.
- Conditions and foreground: sky-only median fell from 2,888 to 990 ADU over the night; noise 130-194 ADU. On every fifth frame, 18 of 95 (19%) had sky above 1.1x the local baseline, 5 of 95 above 1.25x, maximum 1.37x. One bright frame (sky 2,675 against 2,000 ADU) left a +570 ADU sky residual and about 10,000 fake sources in a plain rolling median, while dark frames in the same window had negative patches. Static foliage covered 40.8% of the frame (45.1% after 20 px dilation); wind-blown foliage inside the sky region gave 57% wide detections at 22:51, 48% at 23:26, 39% at 00:03, 17% at 00:41, 7% at 01:19 and 0.7% or less from 02:18. True stars are narrow (width median 1.1 px); keeping width 0.7-1.45 reduced affine residuals from about 1 px to 0.10-0.14 px for the motion fit only.
- Star shape (clean frame, unsaturated narrow stars): FWHM major median 2.44 px, minor 1.62, elongation 1.41; median angle to motion 44 deg (random); centre 1.68/1.21, edges 2.4-3.2.
- Rolling background (5/9/15 frames): smoothed noise 37.2/43.0/40.0 ADU, unsmoothed 136/162/142; star retention median 0.637 (p10 0.218) / 0.869 (0.605) / 0.976 (0.905). At the true 26.7 s cadence a +/-3 minute window is about 15 frames and retains 98% of star signal. Hot pixels: 34 sky spikes above 5 sigma, only 1 above 8 sigma; median excess 412 ADU, maximum 1,624; the 9-frame residual at hot pixels was -3.6 sigma (calibrated TIFFs are largely clean).
- Star test and null (prototype only; not tuned to this tracked night): on 6 clean frames the negated residual gave 0 events (at most 3 sources per frame). Real frames gave 6-174 events per frame, almost all near-threshold faint stars failing the prototype's ratio-style presence test (one frame: 60 events, all below 8 sigma and all presence failures; another: 160 presence failures), so the 2016 threshold and presence rule need the significance test proposed below. Injected meteors: 94% recovered at 6-8 sigma injection-only peak, 100% at 8 sigma and above; amplitudes of 11 and 16 x smoothed noise gave 5-6 of 6 and 6 of 6 for lengths 25-180 px, with no direction bias; low-SNR hits included chance matches to existing false events.
- Pixel-level check: aligned difference 0.91 s/frame; noise 42.3 against 54.5 ADU; star residuals p50 4.05, p90 11.8, p99 46.8, max 61 sigma against 28.5/104.6 for the plain residual; 50% of stars stayed above 4 sigma (0.26 px motion residuals and a bright field). Null line p99.9 4.3-5.5 sigma, max 4.5-5.7, against 9.1-18.5 and 9.5-43.6; injected line score 0.71 x amplitude in smoothed-noise units, so only about 1.5x gain over the source threshold until star residuals are masked or the warp improved.
- Throughput and memory: 15-frame float32 median stack 0.30 s/frame; 15 float32 frames are about 270 MB plus the stack; TIFF reading dominates (about 90 s for the 475 frames).

**Proposed design changes from the scratch test (2026-12-19).**
1. **Sky normalisation before the rolling median.** Subtract each frame's own coarse sky (a mesh median about 64 px) before it enters the rolling median, or scale each window frame to the target frame's sky level, so a bright or cloudy frame cannot leave a large sky residual. The screening pass flags frames whose sky level or noise departs from the running median (start at 1.1x, measure); flagged frames are left out of other frames' windows and marked in the conditions timeline. Keep the cap on events per frame.
2. **Moving foreground mask.** The screening pass adds a mask of pixels whose temporal variance after background subtraction stays well above the sky's, per segment; combine it with the static foreground mask, fill holes and dilate. Events inside the mask are reported as foreground or dropped with a count, never as sky transients. The star-width filter is for the motion fit only, not for defining the mask.
3. **Presence as a significance test.** A source is missing from a neighbouring frame only if (flux here - flux at the predicted position there) exceeds k times the uncertainty of that difference; require this in at least 2 of the +/-1 to +/-3 neighbours. Near-threshold stars then pass as stars. A source present in its neighbours with consistent flux is a star, and stays one unless it is grossly longer than the local star trail (start at 3x), which stops shape-only flags from blends and outliers. Deblending can wait.
4. **Grouping.** Join collinear sources in one frame into one streak event; join evenly spaced collinear dots into one dotted-trail event, recording the dot spacing; use JTransient's existing streak linking for chains across frames.
5. **Cosmic rays and hot pixels.** Test sharpness on the unsmoothed frame against the local star shape; exclude hot and warm pixels from the screening map before detection.
6. **Pixel-level check.** Keep it out of the first version and record it in F23 as measured, for version 2: 5-6x less clutter on the 2017 night (4-5x fainter streaks for a known line) and only about 1.5x on the 2016 night without star-residual masking.
7. **Time scale and tracked nights.** Learn the rotation rate only after the pole and focal length are anchored on whole-segment arcs; measure the stars' rate against sidereal x the recorded times and state plainly when it is far off (for example, "star motion is 0.49x what a fixed camera would show: tracked mount or wrong times"). Report both numbers and never silently correct recorded times. Custom-rate tracking is out of scope; do not spend detection tuning on it.
8. **Frame every ~5 s and a bounded window.** Plan for a frame every ~5 s, where a +/-3 minute window holds about 73 frames. Bound the frames used per window (about 21-25, spread evenly over the time window) to keep memory and time per frame low. On the 2017 night the +/-3 minute window has 21 frames (17 s spacing): smoothed residual noise 0.803 ADU, star retention 0.998 (p10 0.949), predicted-star coverage 100% at 4 and 6 sigma. Subsampling that same window to 11, 7 and 5 frames gave noise 0.794/0.869/0.887 ADU, retention 1.000/0.999/0.996 and coverage 100%; a 5 s-cadence window thinned evenly to 21-25 frames has about the same spacing, so the cap costs little and keeps the window near 0.3 GB at 6.4 megapixels.

### F23 first JTransient version (2026-12-19)

**Implemented.** The `io.github.ppissias.jtransient.fixedcamera` package now holds the streaming screening pass (`CameraScreening`, `CameraSettings`, `CameraFrame`, `SegmentModel`, `MotionModel`, `StarShapeModel`) and detection pass (`CameraDetector`, `CameraEvent` kinds `STREAK`, `STREAK_TRACK`, `DOTTED_TRAIL`, `POINT_FLASH`). Screening learns sky/noise conditions, segment breaks, a decimated temporal median, static and occupancy foreground masks, a hot-pixel map, local star shape and the projective star-motion model with the rate-ratio check. Detection computes the sky-normalised rolling-median residual, smooths it (1.3 px), extracts sources above 6 smoothed sigma with local-maximum splitting (line-like components kept whole), applies a smoothed-residual presence test in the +/-1..3 neighbours plus a same-position absence test, rejects diffuse cloud patches by minor width and sharpness, groups collinear elongated sources into streaks and regular collinear dots into dotted trails, and chains streaks across consecutive frames. Eleven unit tests cover screening, motion recovery, foreground and hot pixels, injected meteors, dotted trails, point flashes, sharp cosmic rays, two-frame satellite tracks, near-threshold recovery (7-8 sigma meteor, >15 sigma flash, sub-threshold none) and the event cap. The full JTransient `check` (including architecture verification) passed on 2026-12-19.

**Reuse trade-off.** Core `SourceExtractor` was tried first on the same fixed-camera residuals. On one real residual frame it returned 3,139 objects with default grow 2.75 sigma, a largest blob of 7,038 pixels, 61 objects above 6 px FWHM (largest 112.9 px) and raw-residual sigma 1.98; with grow raised to 6 sigma it still returned 2,379 objects with a largest blob of 5,585 pixels. It has no pixel-mask input, no pre-smoothing or local-maximum splitting, no minor FWHM or unsmoothed sharpness field, and its raw-residual noise and FWHM definitions do not match the screening star-shape model; the cloud-rejection and near-threshold gates need those. `StreakLinker`/`StreakConsolidator` are package-private, batch `DetectedObject`/`Track`/`DetectionConfig` passes: their 7-sigma single-streak gate alone would drop 4 of 41 real single-frame streak candidates in a 100-frame test, they assume moving streaks and lose the dotted/flash kinds and evidence strings, and they are not streaming. `CameraSourceExtractor` and the small same-frame grouping and consecutive-frame linking in `CameraDetector` therefore stay in `fixedcamera`; the measured reasons are recorded in their class headers. **Decision point for the maintainer:** keep separate extractor and linker implementations for the fixed-camera mode, or extend the core `SourceExtractor`, `StreakLinker` and `StreakConsolidator` later to accept masked or smoothed residual input and camera-coordinate events without changing the core pipeline's behaviour.

**Real-data check (fixed-camera JPEG sequence, first 45/100-frame subsets).** Motion fit gives f about 1,620-1,640 px, RMS 0.07 px and rate ratio 0.994-0.995. On a 100-frame subset containing guarded frames, the detector recovers the known meteor streak (about 354 px long, peak 75 sigma), dotted trails (spacing 17.4 px on the known 6-dot trail) and left-side streak fragments, with about 1.3 events per frame over the whole subset including the known events. Matched-flux difference with noise-only sigma was tried as the presence significance test and flagged 225 of 2,417 extracted stars on one real frame because neighbour flux scatter has a heavier tail than the smoothed noise; the implemented rule instead requires the neighbour smoothed residual at the predicted position to exceed 0.25 times the candidate peak (at least 1 sigma) and requires same-position absence. Thin cloud patches remain the main false-alarm source: on two cloudy 45-frame stretches, diffuse-blob rejection brought the counts down from hundreds per frame to roughly 1-4 per frame, while clear late frames gave 0-1 per frame; the sky/noise condition flags do not catch patchy clouds because the global sky median is unchanged. The 2016 tracked night was used only for motion-independent checks earlier and is not used for tuning.

**Follow-up after review (2026-12-19).** Motion long baselines are now times (5, 15 and 30 minutes, each capped at the segment span) instead of frame counts, so a 5 s cadence anchors the same arcs as a 17 s one. The detector buffer keeps pending targets, past grid frames at a fixed time grid (total window / 21) and the last few presence neighbours; on a simulated 5 s cadence of 6000 x 4000 short frames the peak is 49 retained frames (2.35 GB) instead of 73. Full-night screening exposed two sky-change problems: reservoir frames are now normalized by scalar sky for the static median and hot pixels, and occupancy foreground subtracts each frame's 64-pixel tile sky, so twilight gradients no longer mark the sky as foreground (full 2017 night foreground 19.9%, 13,659 motion matches). Subsample comparison of the 2017 night, every frame (1,458) vs every third frame (486), old 85/169 s frame baselines vs new 300/900/1800 s time baselines (f px, centre x/y, pole alpha/beta rad, fit RMS px, rate ratio): full/short 1616.71 / 991.33 / 624.75 / 2.61700 / 0.01554 / 0.0913 / 0.99453; third/short 1614.66 / 989.46 / 622.59 / 2.61681 / 0.01275 / 0.1244 / 0.99414; full/long 1604.83 / 958.07 / 623.78 / 2.63049 / 0.01454 / 0.0914 / 0.99061; third/long 1602.85 / 953.98 / 624.54 / 2.63180 / 0.01493 / 0.1252 / 0.99016. Both baseline choices are consistent between every-frame and every-third-frame subsamples; long baselines move f/cx/alpha by a modest systematic amount and leave the consecutive-pair residual essentially unchanged.

**SpacePixels first version (2026-12-19).** `spacepixels-cli transients <folder>` runs without a workspace: options `--output`, `--exclude`, `--screen-only`, `--clock-offset` and `--again`; it writes `transient_report.html`, `transients.json`, `transient_report.css`, `star_motion.png`, `masks.png`, `events_map.png`, full-size viewable frame copies and thumbnails, and before/event/after cut-outs. The service streams each frame twice (screening then detection), reads JPEG EXIF time/subseconds/exposure with Java only, keeps only event frames and neighbours for pictures, and reuses a completed `--output` folder unless `--again` is given. The command reads Java ImageIO formats (JPEG, PNG, BMP, GIF, TIFF); FITS/XISF input and the window integration are still to do. Unit tests cover EXIF/inventory, injected meteor/dotted-trail/point-flash recovery, report and JSON references, excluded areas, screen-only, clock offset, reuse, CLI conventions and CLI.md/help synchronisation; the full SpacePixels test suite passed with the local JTransient checkout.

On a 100-frame real fixed-camera subset around the kept frames the command finished in 80.5 s (146 events: 43 streaks, 2 streak tracks, 22 dotted trails, 79 point flashes) and recovered the known meteor streak (354 px, 75 sigma), the 8-dot dotted trail (spacing 17.4 px) and a 5-frame streak track; every HTML link resolved to a written picture or the original frame. Motion fit on the subset: f 1610 px, centre (961, 626), pole (2.6309, 0.0157) rad, RMS 0.072 px, rate ratio 0.990; foreground 23.0%. False alarms remain on cloudy stretches (diffuse cloud patches are rejected by width and sharpness but elongated cloud wisps and near-threshold noise points still pass); the full 2017 night run and its false-alarm baseline are next.

### F23 next steps

1. A scratch spike of the two passes on the 2017 JPEG night, then the 2016 TIFF night: screen the night (star motion, local star shape, background, segments, the time check), measure how well the learned motion predicts the stars across the frame, then measure the star test on the kept events and injected ones, meteors first, whether the pixel-level check adds anything, false alarms per hour, throughput and memory. (Done; see [F23 scratch test results](#f23-scratch-test-results-2026-12-19).)
2. Write the input and output contract here and in JTransient, for agreement.
3. First version, as above: the screening and detection passes in camera coordinates in JTransient; the `transients` command, inventory, streaming reads, cancel and resume, the report and the JSON file in SpacePixels.
4. Second version: sky coordinates for every frame from the learned pole and an alt/az calibration; SatChecker identification; meteor shower association; several cameras.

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
