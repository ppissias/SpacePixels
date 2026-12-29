# High-Level Design

This document describes the implemented design. Pending design work is in [DESIGN-IMPROVEMENTS.md](DESIGN-IMPROVEMENTS.md), and pending functionality in [FEATURE-REQUESTS.md](FEATURE-REQUESTS.md).

Purpose:
- Describe the current SpacePixels architecture at subsystem and facade level.
- Record the main runtime flows for GUI, API, CLI, reporting, and plate solving.
- Keep stable design context separate from user-facing behavior in `MANUAL.md` and from proposed work.

Related documents:
- User workflows and operational behavior: [MANUAL.md](MANUAL.md)
- Public embedding surface: [API.md](API.md)
- The developer guide, with the principles, working rules and patterns: [DEVELOPER.md](DEVELOPER.md)
- Pending design work: [DESIGN-IMPROVEMENTS.md](DESIGN-IMPROVEMENTS.md); pending functionality: [FEATURE-REQUESTS.md](FEATURE-REQUESTS.md)
- JTransient algorithm, pipeline, config, and Auto-Tune details live in the JTransient project docs.

## Contents

- [1. System Summary](#1-system-summary)
- [2. External Dependencies](#2-external-dependencies)
- [3. Package Boundaries](#3-package-boundaries)
- [4. Main Facades](#4-main-facades)
- [5. Runtime Flows](#5-runtime-flows)
- [6. Main Data Contracts](#6-main-data-contracts)
- [7. Persistence and Outputs](#7-persistence-and-outputs)
- [8. Threading and Progress Model](#8-threading-and-progress-model)
- [9. Design Constraints](#9-design-constraints)
- [10. Current Design Debt and Refactor Boundaries](#10-current-design-debt-and-refactor-boundaries)
- [11. Implementation notes by area](#11-implementation-notes-by-area)

## 1. System Summary

SpacePixels is one Gradle project with headless `main` and application-only `desktop` source sets, with three entry surfaces:

- Swing desktop application: `eu.startales.spacepixels.gui.ApplicationWindow`
- Public Java embedding API: `eu.startales.spacepixels.api`
- Command-line tools: `eu.startales.spacepixels.tools`

SpacePixels owns:

- FITS/XISF import and preparation
- external observing-session calibration/registration through Siril
- GUI workflow orchestration
- persisted application and detection settings
- plate-solving integration and WCS header updates
- report generation and exported visual assets
- public API and batch CLI wrapping

SpacePixels delegates:

- core transient extraction, frame rejection, tracking, slow-mover analysis, anomaly rescue, residual analysis, and Auto-Tune to JTransient
- local/online plate solving primitives to JPlateSolve
- FITS parsing and writing to nom-tam-fits

The central architectural rule is that JTransient remains the detector and SpacePixels remains the application, preparation, visualization, and integration layer.

## 2. External Dependencies

Primary runtime dependencies:

- `io.github.ppissias.jtransient:jtransient`
  - detection engine, configuration object, Auto-Tune, pipeline result model
- `io.github.ppissias.jplatesolve:jplatesolve`
  - ASTAP and Astrometry.net solving integration
- `gov.nasa.gsfc.heasarc:nom-tam-fits`
  - FITS read/write and compressed FITS support
- `com.google.code.gson:gson`
  - JSON configuration and report lookup payloads
- `com.formdev:flatlaf`
  - Swing look and feel

## 3. Package Boundaries

### `eu.startales.spacepixels.api`

Supported public API for external JVM consumers.

Public contract:

- `SpacePixelsPipelineApi`
- `DefaultSpacePixelsPipelineApi`
- `SpacePixelsPipelineRequest`
- `SpacePixelsPipelineResult`
- `SpacePixelsPipelineException`
- `SpacePixelsProgressListener`
- `InputPreparationMode`
- `NegativeValueHandling`

Everything outside this package is internal unless explicitly exposed through the API result/request types.

### `eu.startales.spacepixels.config`

Persistence models and JSON IO for application-level and detection-level settings.

Owns:

- `AppConfig`
- `SpacePixelsAppConfigIO`
- `SpacePixelsDetectionProfile`
- `SpacePixelsDetectionProfileIO`
- `VisualizationSettings` (the immutable value of every rendering choice: display stretch, report animation and crops, detection markers, variable-star presentation; built-in defaults)
- `SpacePixelsVisualizationPreferences` (the saved form of the visualization page's values)
- `SpacePixelsVisualizationPreferencesIO`
- `SpacePixelsSettingsFiles` (Save on the detection settings tab)
- `DetectionSettingsPresentation` (application titles/messages for shared JTransient issues and adjustments)

The detection profile wraps JTransient `DetectionConfig` plus SpacePixels' Auto-Tune candidate-frame limit and variable-star card presentation options. Visualization preferences are intentionally separate because they do not affect detection results.

### `eu.startales.spacepixels.jobs`

The job coordinator, with no Swing or `gui` dependency. A `Job` runs on a worker and returns a `JobOutcome`: completed with its result, declined or cancelled by the user, or failed with a reason.

`JobCoordinator` behaves as follows:
- **Admission:** it admits one job at a time, on the UI thread, before the worker starts. It refuses a job while another runs, or while other work holds the window (the blink window, while a blink plays).
- **The window's lock:** its listener, in `MainApplicationPanel`, locks the window and shows the progress dialog on admission, and unlocks the window when the job ends.
- **Progress:** it reaches the window only while the job is current.
- **Outcome:** it is delivered exactly once, on the UI thread, after the unlock.
- **Shutdown:** `workCompletion()` snapshots the admitted worker's actual completion independently of EDT outcome delivery. Closing requests cancellation and joins that completion on the shutdown thread before draining storage or committing restart. Noncancellable file writes finish before exit.
- **Detection products:** a finished detection's overlays are not part of the outcome. `DetectionTask` keeps the `DetectionOverlays` that `StandardDetectionPipelineService` hands over when the engine returns (`detectedOverlays()`, null when the job ended before that). At the outcome, before showing it, the window gives them to the job's session if that session is still the current one (`MainApplicationPanel.showDetectionOverlays`): after a written, declined or unwritable report, and after a cancel while the report was being written. A detection that stops before it finishes leaves the last run's overlays.
- **Cancel:** the progress dialog's Cancel (or closing it) calls `cancel()`.
  - The job's next progress report throws `JobCancelledException`. Detection, iterative detection, Auto-Tune, Manual Transient Inspection and the Test Star Mask task also bind `context.isCancelled()` to JTransient's `CancellationScope`, so computation can stop between progress reports. The job's own cleanup runs as it leaves; the outcome is `Cancelled`, also when an engine `CancellationException` is wrapped.
  - Progress at 100% never throws, so finished work is kept.
  - Plate solving uses JPlateSolve 1.0.1's `PlateSolveOperation`: Cancel requests a stop, and `PlateSolveTask` joins completion after process/HTTP and sidecar cleanup before releasing coordinator admission. Phase text and elapsed seconds are shown with indeterminate progress. The WCS write and Blink cannot be cancelled (`JobKind.cancellable()`); their dialog shows no Cancel.
  - The dialog offers to exit SpacePixels if a cancelled job has not stopped after 15 seconds.
  - `JobCancelledException` is a `java.util.concurrent.CancellationException`, so services in `util` recognise a cancel with `util.Cancellation.isCancellation(...)` (which looks through wrapping exceptions, as when the engine's worker threads carry it) without depending on `jobs`.
  - A cancelled detection removes the `detections_` folder it was writing. A cancelled iterative run removes the pass it was writing and writes the index of the finished passes with a note, or removes its folder when none finished. In that case it also removes the `_spacepixels_prepared_mono16_` copy its preparation converted (`PreparedDirectory.getCreatedDirectory`), never the reused XISF folder; a copy an index links to stays. A conversion that is stopped part-way removes its partial copy. `detection.OutputFolders` creates every run's folder new (a number is added when two runs start in the same second), so only the run's own output is removed.
  - JTransient stops queued work and waits for running task bodies and cleanup before propagating cancellation or worker failure. Engines are closed after the operation returns. Calibrated Auto-Tune now propagates cancellation directly; `AutoTuneTask` no longer needs to infer cancellation from a failed tuning result.
- **Live view:** for Auto-Tune, detection and iterative runs the progress dialog shows a picture of the work under way, and during detection, what it has found so far.
  - `MainApplicationPanel` gives each such task a sink from `ProcessingProgressDialog.previewSink()` (`DetectionTask.showingPreviews`, `IterativeDetectionTask.showingPreviews`). The task binds it to its thread with `detection.RunPreviewScope`, as it binds cancellation. The scope closes on the thread that opened it; headless and API runs open no scope. Report writers offer pictures through that thread's scope, so moving them to another thread would require an explicit handover of the sink.
  - The producers call `RunPreviewScope.offer(stageChange, maker)`. They are the loading loop of `StandardDetectionPipelineService` (each frame), the same service around the engine call (a caption-only "picture from loading" update, then the master stack) and `TrackVisualizationRenderer`'s PNG/GIF writers (report pictures; shape and mask diagrams are skipped). `IterativeDetectionPipelineService` clears the picture at each pass and before its Auto-Tune.
  - The sink answers `wantsPreview` before any picture is made: only while the view is shown, at most every 3 s, including stage changes. Without a scope (API, CLI, headless runs) no picture is made. A picture that cannot be made is skipped and never fails the run.
  - `AutoTuneTask.showingPreviews` binds the same `detection.RunPreviewScope`. Candidate-pool scoring and loading reuse the current frame. `AutoTunerRunner` installs `AutoTuneLiveView` only for a scoped sink, passing the admitted visualization settings for standalone and iterative tuning. JTransient's optional `AutoTuneObserver` reserves a slot before building `AutoTuneSnapshot` annotations; callbacks run on the tuning thread or its joined workers. They borrow pixels and masks for the callback only. SpacePixels renders detached RGB thumbnails synchronously off the EDT, with a central 384-pixel detail for regional images. The observer displays actual trial masks, injection matches and noise-control survivors; local counts are provisional, not a best-so-far ranking. The noise control is `2 * master - frame`. No source extraction is repeated for display, no buffers are retained and no additional renderer lifecycle or queue is needed. Phase changes drop pending pictures and the shared clock still applies.
  - `util.PreviewThumbnails` makes detached thumbnails, at most 420 px on the long side. A frame or stack is block-averaged and stretched with `DisplayImageRenderer`'s levels (the report's automatic stretch, with the run's sigmas), taken from a sample of about 250,000 pixels; report pictures are scaled copies. The pipeline's pixels and the report are not changed.
  - The dialog keeps only the shown picture and at most the newest pending one, drops a finished job's late pictures by generation, wraps its status and caption text in a reserved two-line height that only grows during a job, uses `UiStyle` spacing and help colour, makes Hide/Show picture an `AccessibleControls` link, and saves the choice as the Java preference `progressDialog.liveView` (node `/eu/startales/spacepixels/gui`) through `session.ApplicationStorage`.
  - During the engine call, `detection.LiveFindings` is JTransient's `PipelineStageObserver`. `StandardDetectionPipelineService` creates it only when this thread has a sink (`LiveFindings.forCurrentRun`), so API, CLI and headless runs pass no observer. On the engine thread it copies positions, frame numbers, counts and light-curve points only while the sink wants a picture; one daemon worker renders them. In-progress snapshots show the current frame with source or photometry markers, or a candidate star crop beside its light curve. Photometry samples cycle through stars as work advances. Stage-completion pictures show the median reference, a slow-mover crop, the star mask (or a track/anomaly when the mask is unavailable), a local-rescue candidate, or a variable-star candidate and its curve. Each event selects one picture; there is no repeating slideshow. Candidate captions say "provisional" and give the counts so far, and a stage without findings says so. `report.LiveFindingPictures` crops and stretches as the report does. The frames are read where SpacePixels loaded them; the reference, maximum stack and mask are borrowed because the engine documents them as final. The worker stops when the engine returns, before the report.
  - A `RunPreview` can carry several slides; the dialog shows them in turn every 3 s (stopped while the picture is hidden) until the next preview replaces them. `RunPreviewScope.labelled` puts "Pass n of m" before every caption of an iterative pass.
- **Failure messages:** a failed job's dialog (`gui.FailureDialog`) has Copy details, which copies the message, the versions (`util.BuildInfo`) and the stack trace.
- **The last report:** `report.SessionReports.latest(...)` finds the newest finished report beside the frames when a session is imported (in the import job); a completed detection replaces it. The Main tab's Detect group offers it as **Open last report**.
- **Failures:** an exception or `Error` becomes a failure. Running out of memory leaves the worker for the application's uncaught-exception handler. The handler marks it in `JobFailures`, and every other running job then stops at its next progress report while SpacePixels closes.

Each `JobHandle` carries its explicit `ProcessingSession`, which has a UUID and owns its frame array, selection, catalogue/correction, tuning state, the master-stack cache, last report, the last detection run's overlays (`DetectionOverlays`, set on the EDT and refused once closed), and the services that work on its frames: its `PlateSolveService` and the `FitsBatchService` of its folder. `SessionOwner` guards handover and callback admission independently of Swing. Only a successful import replaces the current session; stale callbacks and stale imports cannot modify its replacement. A session whose close fails, for example a plate-solve client that cannot confirm its shutdown within 10 s, is logged, so neither the handover nor closing the window stops; `ProcessingSession.close` closes its solver and forgets its frames in a `finally` block, also when the solver's close fails. The window loads `ApplicationSettings` once and builds each session's `PlateSolveService` on that live `AppConfig`, so unsaved preferences survive imports and reach the next solve; an import never reads them. Import returns a fresh frame array and keeps no metadata cache. The session copies that array and returns copies from `getFiles`; each `FitsFileInformation` is immutable, and `ProcessingSession.replaceFrameHeader` replaces a frame's descriptor on WCS writes while admitted runs keep their snapshots. Detection and inspection jobs copy their admitted arrays instead of reading frames on the worker. The other jobs receive the session's services or immutable inputs when they are created: Convert to Mono and Batch Stretch its `FitsBatchService`, plate solving and the WCS write its `PlateSolveService`, and the Image Stretch previews a stateless `FitsVisualizationRenderer`. Job admission compares the captured `ProcessingSession` with the current one.

### `eu.startales.spacepixels.session`

`QualityControlSnapshot` holds detached all-frame quality measurements, exact engine limits and captured input/settings identities. `ProcessingSession` owns the last completed snapshot; the table retains a read-only reference and marks it stale when detection settings, the session's excluded areas or quality-relevant metadata change. `QualityControlTask` delegates to `QualityControlService` and the engine's quality-only API on workers. Two-pass file loading bounds image memory and verifies stable file attributes. No automatic frame removal or new quality policy is introduced.

The imported dataset and its handover, without Swing dependencies. `ProcessingSession` owns the session identity,
state and metadata-save completion lifetime; `SessionOwner` installs a candidate only for the expected current
session. `SkyCatalogueModel` shares catalogue/correction changes with viewers. `ApplicationStorage` is owned by the
window rather than an imported session: one worker orders settings writes, session writes and import metadata
reads, and it drains accepted work when the application closes.

### `eu.startales.spacepixels.gui`

Swing UI shell, panels, dialogs, viewers, and UI-side workflow control.

Main classes:

- `ApplicationWindow`
- `MainApplicationPanel`
- `ConfigurationPanel`
- `StretchPanel` (display stretch, remembered in Java preferences; whole-frame preview with two linked `FrameView`s and 16-bit original/stretched `StretchHistogram` views with summary statistics)
- `StretchPreviewRenderer` (renders the `StretchPanel` previews one request at a time and shows a result only while its request is the newest; a change of frame or stretch, closing the editor or another import makes a render under way stale)
- `DetectionConfigurationPanel`
- `StretchSamplePanel` (the stretch preview under Auto Stretch Black and White Sigma: crops around the last run's tracks, or picked from a frame before a run, with the share of each drawn black and white), and `SpinnerSlider` (the sliders of those two settings, kept in step with their fields)
- `DecimalSpinnerModel` (the model of every decimal spinner: its arrows step in decimal, so 19.2 up by 0.1 is 19.3)
- `AutoTuneOverviewPanel`
- `SettingsNavigator`, `SettingRow`
- `CheckedNumberEditor` (the editor of every number setting: only text that is one complete number within the setting's range becomes its value; other text stays in the field, outlined. It shows every decimal of its value, so committing the shown text never rounds it. Its text listener is not told of the moment in which Swing empties the field to write the value again, so a button that is off for invalid text keeps its click when the field loses the focus)
- `WrapLayout`
- `WindowPlacement`
- `StarMaskExplorerFrame`
- `DetectionSequenceFrame`
- `TransientInspectionFrame`
- `ProcessingProgressDialog`
- `SessionListener` (how `ApplicationWindow` tells the main panel, Image Stretch and Detection Settings that a new session was imported)

The GUI layer currently combines view and controller behavior in several panels. That is an accepted current state and a refactor boundary.

`PreparationWindow` is a separate application-owned modeless window, opened by **Prepare Frames…** on Main. `PreparationPanel` owns only form values, Siril installation checks and inspection requests; processing runs through the same coordinator as detection. It returns an immutable selection to `ApplicationWindow`, which admits `FramePreparationTask` and optionally chains the existing guarded import. Successful installation of the new session closes the preparation window and shows an import confirmation; failures leave it available. Closing/cancellation invalidates pending follow-ups. Live script output reaches a bounded progress-dialog log through job-identity-guarded detail callbacks.

### `eu.startales.spacepixels.preparation`

Headless internal integration with external preprocessing tools. `PreparationInputs` inventories explicit roles and offers bounded, unambiguous folder suggestions. `FramePreparationService` creates private copies, corrects supported legacy FITS metadata, generates tool instructions and accounts for every requested light. `PreparationProcess` owns native process trees and disk logs, including cancellation and timeout cleanup. `PreparedSequenceWriter` validates the retained cohort and restores acquisition metadata without shifting source identities across registration exclusions. `ImageScaling` owns the common FITS/Siril/XISF scaling and explicit outlier policy; `FitsPixelConverter` owns decoding, RGB reduction, padding preservation and quantization. Dated preparation folders use the report naming helper, and the manifest accounts for both retained and excluded inputs. The completed manifest links every output to its source. Acquisition metadata is preserved, while source WCS is removed after registration and requires a new solve. Detailed implementation contracts are in [Preparation integrations](docs/features/preparation-integrations.md).

### `eu.startales.spacepixels.tasks`

Background runnables launched by the GUI.

Tasks are the boundary between Swing actions and longer-running work. Each is a job under the `JobCoordinator`:
- **What a job returns:** its result. The window then opens what follows: the imported session, the report question, the inspection view, the Star Mask Explorer, the offer to import the mono folder, the offer to write the WCS solution (which starts `WriteWcsTask`), the tuned settings on the Overview, or the blink window.
- **Blink:** while a blink plays, the blink window holds the main window's lock until it closes.
- **Import:** an import that loads no frames, for example because a conversion was declined, keeps the open session.

Main tasks:

- `FitsImportTask`
- `BatchConvertMonoTask`
- `BatchStretchTask`
- `BlinkImagesTask`
- `DetectionTask`
- `IterativeDetectionTask`
- `ManualTransientInspectionTask`
- `PlateSolveTask`
- `AutoTuneTask`
- `StarMaskStackTask`
- `WriteWcsTask`
- `GeneratePreviewsTask`, which renders the Image Stretch previews and 16-bit valid-pixel histogram of one frame and returns them to `StretchPreviewRenderer`; the sequence viewers load frames through `SequenceViewerFrame` and `BlinkSequence`

### `eu.startales.spacepixels.tools`

Command-line utilities.

Current tools:

- `SpacePixelsCli`
  - headless single-folder and workspace CLI (preparation, solving, detection with Auto-Tune, linking, boards and export)
- `ArtificialStarInjector`
  - synthetic moving-star injection for testing and validation

### Domain packages: `fits`, `detection`, `platesolve`, `skycatalog`, `report`, `util`

Processing services organized by domain.

Important classes by package:

- `fits`: `FitsImportService`, `FitsInput`, `FitsPreparation`, `FitsBatchService`, `FitsPixelConverter`, `FitsVisualizationRenderer`, `DisplayImageRenderer`, `DisplayStretch`, `StretchAlgorithm`, `BlinkSequence`, `ExposureGroup`, `WcsCoordinateTransformer`, `WcsSolutionResolver`, `XisfImageConverter`. `DisplayStretch` owns the 16-bit preset stretch tables (`stretchedValues` and 8-bit `lookupTable` from full-frame histograms), shared by `FitsVisualizationRenderer` (Batch Stretch, reduced editor previews and full-size rendering) and the sequence viewers. `DisplayImageRenderer` computes automatic stretch levels from the valid pixels' sky median and robust sky noise (`1.4826 * MAD`), excluding out-of-frame padding and registration fill (`stored <= DataArea.FILL_THRESHOLD`) and keeping invalid pixels black, with a shared square-root tone curve (`sqrtToneCurve`) and shared multi-frame animation levels (`sharedDisplayLevels`).
- `detection`: `DetectionInputPreparation`, `StandardDetectionPipelineService`, `IterativeDetectionPipelineService`, `DetectionPipelineSupport`, `AutoTuneCandidatePoolBuilder`, `AutoTunerRunner`, `TrackOverlay`, `VariableStarOverlay`, `RunPreview`, `PreviewThumbnails`, `OutputFolders`
- `platesolve`: `PlateSolveService`, `PlateSolutionCorrection`, `AstrometryNetAccount`
- `skycatalog`: `SkyCatalogueClient`, `SkyCatalogueStore`, `FetchStep`, `PlateCorrectionFitter`, `SkySnapshot`
- `solarsystem`: `SolarSystemClient`, `SolarSystemQuery`, `SolarSystemObjects`, `SolarSystemStore`, `JplSbIdentUrlBuilder` (the JPL Small-Body Identification URLs of both the field search and the report's lookups)
- `report`: `ReportExporter`, `ReportRequest`, `ReportData`, `FindingCategory`, the section writers, and lookup proxy/builders in `report.lookup` (`ReportLookupProxyServer`, `SatCheckerUrlBuilder`, `SkyViewerHtmlBuilder`)
- `util`: `StagedFile`, `Statistics`, `SkyMath`, `BuildInfo`, `Cancellation`, `DebugOutput`

Callers use these services directly; there is no forwarding facade. All headless domain sources have no Swing/GUI dependencies; headless AWT image rendering remains permitted. Shared HDU discovery and directory listing are separate helpers. Each `FitsImportService` owns its bounded pool for one import attempt, and its caller closes it. Classes across GUI, session, FITS and reporting packages log non-fatal problems through their own `java.util.logging.Logger` instances (`WARNING` or `SEVERE`) and send optional diagnostic output through `DebugOutput`.

WCS publication edits the physical image header, including compressed-image metadata, and streams all remaining FITS bytes unchanged into a staged copy. Complete-HDU, logical-header and byte-range verification precede replacement. Other extensions and compressed payloads retain their exact stored bytes. Whole-file compressed streams require decompression before an in-place WCS update.

Compressed 32-bit and signed/scaled 16-bit import selects combined preparation using the actual decompressed image HDU metadata. The existing batch standardizer reads compressed pixels through `FitsPreparation`, writes final unsigned mono/color copies directly and preserves the shared sequence-wide offset/zero-padding policy. Already-standard unsigned 16-bit compressed input retains decompression-only behavior. GUI decisions stay in `FitsImportInteraction`; strict headless import continues to refuse non-ready input.

The window explicitly injects `gui.GuiFitsImportInteraction` through `FitsImportTask` into `FitsImportService` and its exposure-group decision (`FitsImportService.offerToImportLargestExposureGroup`). An importer without interaction validates strictly and never creates dialogs. `MainApplicationPanel` injects `gui.GuiDetectionReportPrompt` callbacks into normal/iterative jobs; only this GUI adapter builds the report-size question on the EDT. The threshold remains 50, and iterative callbacks use each pass's subset/WCS and effective config. Accepted choices replace only the summary's `ReportInclusion`, consumed by export, not the measurements/config. Default task constructors are noninteractive threshold guards; explicit null report callbacks permit export without asking. A declined import preserves the current session. These boundaries are protected by recursive dependency tests and dialog/job tests.

The build publishes only `eu.startales.spacepixels:spacepixels`: the headless API/config/session/domain implementation, CLI tools and reporting resources, with matching sources/Javadocs. There is no separate core project or desktop Maven publication. An unpublished `desktopJar` owns GUI/jobs/tasks and GUI icons; `run` and distributions combine it with the API and desktop-only FlatLaf. CLI launchers need only the API/runtime graph. Package names and source paths stay stable through complementary source sets. Binary/source/Javadoc and dependency-metadata checks plus an isolated Maven-resolved consumer protect this boundary. JTransient is compile/API-scoped for exposed DTOs; JPlateSolve/FITS/Gson remain runtime-transitive implementation dependencies. Headless graphics still require `java.desktop`. See [the developer guide](DEVELOPER.md#build-and-run) and [publishing](PUBLISHING.md).

### `eu.startales.spacepixels.report` (and `eu.startales.spacepixels.report.lookup`)

Report export, report-side rendering, WCS-aware report context, and live report lookup support.

Main facade:

- `ReportExporter.export(ReportRequest)`

Supporting groups:

- document and model:
  - `ReportRequest` (owned small input snapshots; shared image buffers and engine result)
  - `DetectionReportContext` (complete factory-built inputs and report model)
  - `DetectionReportSummary`
  - `ReportData` (stable finding identities and JSON/CSV exports)
  - `AtomicReportFile`
  - `ReportFiles` (the report folder layout: entry points at the top, pictures in `field`, `diagnostics` and one folder per `FindingCategory`)
  - `EnhancedStack` and `EnhancedStackFile` (the noise-weighted, clipped mean of the kept frames for the pictures of the whole field, and its 32-bit FITS file)
  - `DetectionReportDocumentWriter`
  - `ReportClientScriptWriter`
- section writers:
  - `SessionPictureSectionWriter` (enhanced or median stack, data area, detections and catalogue layers)
  - `NightEquipmentSectionWriter`
  - `PipelineDiagnosticsSectionWriter`
  - `TargetVisualizationSectionWriter`
  - `DeepStackReportSectionWriter`
  - `ResidualReviewSectionWriter` (local rescue and activity clusters with the results; camera-fixed and common-motion groups in the collapsed Likely Artifacts group)
  - `GlobalMapsSectionWriter`
  - `PhotometryReportSectionWriter` (variable-star photometry: readiness, noise model, per-frame diagnostics, candidate light curves, CSV exports, VSX lookup buttons)
  - `CatalogueComparisonWriter` and the embedded `catalogue-comparison.js` (read-only catalogue comparison notes for saved/live matches, separate from detection confidence; see [catalogue comparison technical note](docs/features/catalogue-comparison.md))
- rendering helpers:
  - `TrackVisualizationRenderer`
  - `PhotometrySvgChart`
  - `TrackCropGeometry`
  - `GifSequenceWriter`
- astrometry and lookup:
  - `DetectionReportAstrometry`
  - `AstrometryContextFactory`
  - `SolarSystemQueryTargetFactory`
  - `SatCheckerQueryTargetFactory`
  - URL and HTML builders
  - `ReportLookupProxyServer`
  - report lookup cache and upstream client classes

### `eu.startales.spacepixels.transients` (fixed-camera mode)

Fixed-camera (tripod/all-sky) analysis, called **Meteor Watch** in the window, is a **separate mode**, not part of the session pipeline: it needs no workspace, no FITS preparation, no plate solving and no registration, and it works in camera pixel coordinates. It has its own request/result types (`TransientRequest`, `TransientRunResult`), inventory (`TransientInventory`, `TransientFrameInfo`, `TransientFrameProbe`, `ExifReader`), entry point (`TransientsService.run`, also called by the window through the same service), picture and JSON writer (`TransientReportWriter`), report pages (`TransientReportPage`) and JTransient package `io.github.ppissias.jtransient.fixedcamera`.

**Pipeline.** `TransientsService.run` inventories frames in time order from EXIF, FITS observation headers or file time, optionally decodes camera RAW through Siril (`TransientRawSupport`), runs `CameraScreening` (sky/noise, condition flags, segments, foreground/hot-pixel masks, local star shape, star-motion fit and rate check), adds night-baseline condition flags (`SKY_ABOVE_NIGHT`, `STARS_BELOW_NIGHT`), then runs `CameraDetector` on the rolling-median residual. A second `CameraDetector` receives each target frame's negated residual through `PersistentPlaces`/`CameraDetector.ResidualListener` on a bounded queue to find null events; `CameraScreening` also records 8 x 6 tile sky levels and star counts and, when it finishes, marks `CLOUD_PATCH` tiles (`FrameCondition.cloudTiles`); `TransientConditions.isPoorEvent` treats an event as poor when it touches a poor frame or its line crosses a cloud tile of one of its frames, and Auto-Tune leaves null events crossing cloud tiles out. `TransientConditions` groups streak and streak-track null events into places (dotted trails and point flashes do not count; line geometry: 10 px perpendicular/along-line margin, at least 25 % along-line overlap), counts distinct places in a centred ±2.5-minute window, and flags every frame in a window with at least 3 distinct places as `NULL_RATE_HIGH`. Events touching any poor-condition frame (screening flags, night-baseline flags or `NULL_RATE_HIGH`) are kept but reported separately as poor-condition events. `TransientReportWriter` writes `transient_report.html`, `transients.json`, images, frame copies and `suggested_excluded_areas.json`; `suggested_excluded_areas.json` lists places where null events keep coming back (see *Suggesting exclusions* below). Suggestions are never applied automatically and never change flags; applying a box can hide its cloud flag or remove a real event, so each names the highlights it would hide. Cancel/error cleanup deletes `<output>/raw_cache` in a finally block; the GUI additionally removes only a timestamped output folder it created (exact recorded direct child named `transients_<date>_<time>` under the source or chosen output folder).

**Original FITS frames.** `TransientFits` probes headers through `FitsInput` and `FitsFileInformation`. A streaming `ImageScaling.Scan` over the selected frames sets a common linear transform that preserves the full range. `FitsPixelConverter` applies FITS storage scaling and averages channels in physical units before rounding. The fixed-camera detector compares signed shorts and uses sky ratios, so its input is nonnegative. Values already in 0–32767 retain their scale. Negative values require a shared offset and a wider range requires a shared reduction. The original pixel dimensions are preserved. Each pass loads one frame at a time. Saved calibration includes the transform so quick reports skip the range scan. A single exclusion preview can measure its display range locally. The source frame type distinguishes original FITS data from the private RAW cache.

**RAW through Siril.** With `--siril` or the saved `AppConfig.sirilExecutablePath`, `TransientRawSupport` uses a fresh private `siril.cfg`, min Siril 1.4.0, private copies in batches of about 25 under the output's `raw_work`, and a generated `load`/`save` script; it reads the 16-bit FITS mosaic in Java (`nom-tam-fits`), refuses X-Trans and signed-16 values outside 32767/-32768, makes a 2×2 super-pixel half-size mono cache in `raw_cache` (`TransientRawSupport.writeFrame`: 16-bit FITS without `BZERO`, bottom row stored first with `ROWORDER = 'BOTTOM-UP'`, `DATE-OBS`, `EXPTIME`, `SPORIGIN` and `HISTORY` cards, written in one step), skips bad frames with a reason (a batch with none readable fails), logs cache MB, checks free disk for cache plus one FITS batch, and deletes the cache unless `--keep-raw-cache`. **Saved conversions:** with `TransientRequest.saveConvertedFrames` (the window's **Keep the converted frames**, on by default there, the CLI's `--save-converted-frames`), `TransientPreparedFrames.Writer` puts the decoded frames in a `prepared_<date>_<time>` folder inside the source folder instead (`<RAW name>.fits`, same format; manifest format 2, so folders of the earlier `.mono16` frames are left alone and their RAW files decoded again), adding to the newest such folder, and rewrites its manifest `fixed_camera_frames.json` (kind, format, reduction, and per RAW file its size, modification time, frame size and decoder) after each batch, so a cancelled run keeps its finished batches; a new folder that received nothing is removed. Every run calls `TransientPreparedFrames.find`, which takes for each RAW file the newest saved frame whose RAW size and time still match and whose frame file has the exact length; `TransientInventory.scan` keeps such a RAW file even without Siril and points its `pixelFile` at the saved frame, which keeps the header size for the early mixed-size check and takes the exact size after it. `TransientRawSupport.needsDecoding` (pixel file still the RAW file) selects the frames Siril decodes and the work the progress plan counts. Session preparation's `prepared_` folders (with `preparation.json` and `frame_*.fit`) and these folders never read each other, and a saved-frames folder chosen as the source is refused with the folder to choose. RAW times come from the RAW's own EXIF (`DateTimeOriginal`/`SubSecTimeOriginal`, TIFF-based RAW and CR3 ISO-BMFF CMT1/CMT2 merged, with CMT2's IFD0 parsed as the EXIF IFD itself), never Siril's `DATE-OBS`. `ExifReader` reads full-size dimensions from the raw SubIFD (`NewSubfileType` bit 0 clear, largest area) for TIFF-based RAW such as NEF/DNG, then EXIF PixelX/Y or IFD0; inventory no longer requires header dimensions to admit a RAW frame because the decoded FITS gives the exact half-size. Header sizes are approximate and used only for estimates, preflight and mixed-size detection: after decoding, `TransientsService` refuses mixed decoded sizes clearly (and also refuses clearly mixed header sizes before decoding); the exact excluded-areas size check applies to decoded sizes after conversion, while the dialog warns instead of rejecting a RAW header mismatch and keeps the exact check for JPEG/PNG/TIFF. CR2 was validated on a full night (and a second night converted and screened); Nikon NEF and Canon CR3 were sample-checked with 11 files across models and crop modes (all decoded, correct times/exposures; NEF header half-sizes matched decoded sizes, CR3 headers were 12 x 10–11 pixels smaller). No full-night NEF or CR3 run yet.

**Star selection and motion.** `CameraScreening` spreads the capped star selection over an 8×8 spatial grid when bright peaks exceed the cap, so foreground foliage/hot pixels cannot starve open-sky stars; the motion fit's typical width uses stars outside foreground/hot masks; the track linker requires a lower bound on along-track offset (0.45 of the rate-expected displacement). Reported limits: 2012 RAW night 4,148 matches/RMS 0.072 px; 2017 night 13,402 matches/RMS 0.088 px.

**Auto-Tune and sensitivity.** `FixedCameraAutoTune` samples up to three clean blocks (41 frames each), computes negated-residual null pixels with the detector rolling-window rules, runs a broad 6σ null pass, chooses per-kind thresholds for Low/Medium/High/Maximum null targets (0.25/1/3/10 per hour; point flashes use the level target or `--auto-tune-point-target`) by the Poisson rule (move up only when P(N≥k | target×T)<0.05 and k≥3; thresholds grid 6,8,10,12,15,18,22,30σ; with less clean time than 3/target hours `raiseOnEvidence` applies the rule only to raise a kind above its configured threshold), verifies them on the null blocks, runs a sample re-run, and records chosen thresholds, profiles, measured null rates/counts and notes. In a full run it works from the night's broad lists instead, and `TransientsService` filters the real broad events by the result and then applies the requested per-frame limit (`FixedCameraAutoTune.capFrames`): the broad pass has no per-frame limit, so a frame crowded with broad point flashes that the chosen thresholds drop keeps its other events, and a frame with more than `maxEventsPerFrame` filtered events reports none and joins the capped frames, as in detection without Auto-Tune; a multi-frame event is kept while it reaches a frame under the limit. Sensitivity measurement is independent and on by default (`--no-sensitivity` skips it): 50 objects per kind (meteor, satellite track, point flash) and brightness (4,6,8,12,16,24 sky-noiseσ), each in its own time slot at least 3 frames from any other injected frame, random position/angle/length from a fixed seed inside the detectable clean area, across passes over the clean blocks; recovery requires an event line covering at least 50 % of the injected segment within 2 px perpendicular with the right category (single-frame `STREAK`, multi-frame `STREAK_TRACK` containing both injected frames, `POINT_FLASH`), and failures are split into merged with a real object, wrong kind and missed. The report/JSON show recovered/injected, exact Clopper–Pearson 90 % binomial intervals, failure counts and 50 %/90 % recovery brightness. With Auto-Tune off and sensitivity on, `measureSensitivityFixed` selects the same clean blocks and measures at the configured fixed thresholds (`level: null` in JSON). Sensitivity blocks are admitted against live free heap after one `System.gc()` retry: estimated bytes are `(frames + frames/2) × W × H × 2`, leaving a reserve of max(384 MiB, 25 % free); excess blocks are dropped (noting "Sensitivity measured with N of M clean blocks to fit the available heap (all M need about X GB; Y GB free, Z GB kept in reserve)"), and if none fits sensitivity is skipped with the note "Sensitivity not measured: all M clean blocks need about X GB; Y GB free, Z GB kept in reserve". Measured on the 1,458-frame 1920×1280 night: under `-Xmx1500m` all 3 clean blocks fit and the run peaked at 1342–1445 MB; under `-Xmx1200m` 2 of 3 blocks fit with the note "Sensitivity measured with 2 of 3 clean blocks to fit the available heap (all 3 need about 0.90 GB; 1.25 GB free, 0.40 GB kept in reserve)." and peak 1046 MB, without running out of memory. Auto-Tune/sensitivity is report-only: injection never alters thresholds or main detection.

**Saved fixed-camera runs.** `FixedCameraStore` stages a versioned `fixed_camera_auto_tune.json` in the input folder after a successful calibration. The folder worker compares names, sizes, modification times, exclusions and the settings used for the broad pass. The service rechecks these and the ordered frame times, exposures, dimensions and selected run ID before reuse. Stale results stay inspectable. A full tuned run can also store `TransientCandidates` in a compressed archive. The run ID prevents mixing a summary and unrelated archive. The archive keeps screening conditions, segment models with packed masks, suggested foreground exclusions and the unfiltered observations. The same selection, cap and report code handles a new broad pass and a replay. Replaying requires the source frames for report images. A threshold-only rerun can detect below the archive floor. Reuse never publishes old measurements as fresh results: they stay in `TransientRunResult.savedAutoTune`, and the report and the JSON (`savedAutoTune`) name the run they come from. `Storage.TUNE_ONLY` is Auto-Tune as a step of its own: it stops after the calibration, saves both files and creates no output folder; RAW files without a saved conversion are decoded in an `auto_tune_<time>` folder of the input folder that is removed at the end, and an input folder that cannot be written to is refused before any work. The saved summary also holds the run's duration and, for each profile, the number of events per kind that its report would list (`profileEvents`, counted with the report's own selection and frame limit).

**Observed spans and highlights.** JTransient retains sorted pixel indices per observation, without image intensities. `TransientReportPage` encodes adjacent pixels in each row as SVG runs for the selected cutout and zoomable frame. The comparison cutouts share only the outline. The saved format's version rises whenever the detector's candidates change (version 3: the fisheye and distorted lens model, the smaller foreground mask, long trails measured along their length and the check for star patterns). Thresholds of earlier versions remain reusable for detection but candidate replay requires the current version. `FixedCameraTuneView` shows the last run, the events and expected false alarms of each profile, and takes one category or a full profile into the editable thresholds. Both fixed thresholds and the broad Auto-Tune pass use `CameraEvent.appendSelected` to recover eligible parts of a failed link. The final null counts use that same rule. Local foreground alarms do not count as disturbed sky or set the whole-night thresholds. Cloud tiles are checked against the observed piece of each frame. `TransientHighlights` ranks the pictures by contrast, length and peak, checking for recurring peaks and persistent edges. A span shorter than 25 pixels needs evidence of continuation and a quiet background to lead a card. Long continuous lines can cross recurring stars. A linked path can absorb single-frame extensions for display. Two paths need the same frames and separate, collinear pieces in every exposure to share a card. Event numbers, full paths on the map and per-kind counts remain independent of this presentation. Blink reuses the saved cut-outs.

**Report pages.** The pictures `TransientReportWriter` saves carry no marks, so an outline never hides an event. `TransientReportPage` lays `EventOutline` over them as SVG, shown on mouse-over or always, and writes one `frame_view.html` that shows any saved frame named in its address. `EventOutline` keeps the outline a margin away from the event; `TransientImageRenderer` draws the same shape into the live pictures and `events_map.png`, and `transient-report.js` repeats its rules for the zoomed frame. The pages use the detection report's theme, style, toolbar and image view through `SharedReportPage`, and add only `transient-report.css` and `transient-report.js`.

**Drawing exclusions.** `FixedCameraExclusionsDialog` draws rectangles on a `FrameView`, as Preview Frame does, over a frame from `TransientSampleFrames`. That class gives the frames a run would use in the run's own size and order, takes RAW frames from the saved ones or decodes a single one into a temporary folder, and is used from one background thread. `TransientExcludedAreas.write` saves the areas as `fixed_camera_excluded_areas.json`, apart from a session's `excluded_areas.json` and a report's suggestions. The areas belong to the source folder. When its text changes, `FixedCameraTransientsDialog.followSource` clears the exclusions field and the folder worker fills it from `FixedCameraTransientsConfig.ownAreas`. The preference `fixedCamera.exclude` counts only for the folder in `fixedCamera.excludeSource`. `TransientSuggestions.ofNewestReport` offers a report's suggestions only when its `transients.json` names the source folder, or when it was made beside its frames and still stands there.

**Suggesting exclusions.** `TransientSuggestedAreas` divides the frame into cells and takes those where null events come back in more 5-minute windows than chance gives anywhere in the frame, and not only during one quarter of an hour. The rate expected by chance comes from the share of cells without any null event, which a few busy places barely change. Touching cells become a box, or several when one would be mostly quiet. `useful` keeps the boxes that take findings out of the report and lists the highlights each would hide. `TransientSuggestions` reads them back from the newest report, and the drawing window offers them as dashed boxes; only an accepted box becomes an exclusion.

**GUI.** The trailing **Meteor Watch ▾** menu opens `FixedCameraTransientsDialog` without a session. The folder validation (RAW count, header sizes, first-frame probe, readable-frame scan and exclusions file) runs on a background worker when the source, exclusions or Siril field changes; the dialog shows "Checking frames…" with both buttons disabled, drops stale results with a generation counter, and settings changes reuse the last folder result. **Run Auto-Tune** starts a `Storage.TUNE_ONLY` run from the default thresholds and opens the dialog again with the results. **Detect** replays the saved candidates when they fit the folder and the settings, and otherwise detects again with the same thresholds; the dialog says which and why. The thresholds of a folder's Auto-Tune are put in the fields when the folder is chosen, and the user's own are kept aside, given back for another folder and are the only ones written to the preferences. For Detect it builds a `FixedCameraTransientsConfig` and `TransientRequest`, creates a fresh timestamped output folder (inside the source or a chosen output folder), shows a free-heap preflight scaled by the first frame's pixel count from `TransientFrameProbe` (preflight figures: 1295 MB with sensitivity and 996 MB without at 1920×1280; verification runs with the heap-retry admission peaked at 1342–1445 MB using 3 clean blocks under `-Xmx1500m`, and trimmed to 2 of 3 blocks peaking at 1046 MB under `-Xmx1200m`; see measurements below), and runs through the same `JobCoordinator` and `ProcessingProgressDialog` as other jobs as `JobKind.FIXED_CAMERA_TRANSIENTS` with Cancel, locking SpacePixels. On cancel/failure `FixedCameraOutputCleanup` removes only the exact created timestamped folder; the dialog reopens with the state (`Choices`). After a report, `showFinished` asks what to do next, and asks again when the review of the suggested areas ends without new ones. Pictures of the running work come from `TransientLivePictures` (see [Fixed-camera transients flow](#fixed-camera-transients-flow)).

**Measured limits and scope.** Full analysis has been measured on frames up to about 4.5 megapixels: a 1920×1280 JPEG night, all-sky FITS nights of 1422×1411, and half-size Canon CR2 nights of 1752×1168 and 2604×1738 (515 frames: 27 minutes on 32 cores with Siril decoding, Auto-Tune Medium and sensitivity, 4.2 GB of heap at most). **Larger frames, e.g. 20+ MP nights, are untested for analysis time and memory.** Camera RAW: CR2 was validated on full nights; Nikon NEF and Canon CR3 were sample-checked with 11 files across models and crop modes (correct EXIF times/exposures, all decoded with Siril 1.4.4; header half-sizes matched decoded NEF sizes and were 12×10–11 px smaller for CR3), with no full-night NEF or CR3 run yet. HEIC via Siril is not read; tracked mounts are not supported (the rate check reports the mismatch and custom-rate tracking is out of scope); real satellite trains (for example Starlink) are an open linking risk because the track linker's upper along-line tolerance is 5× expected + 30 px; the JTransient 1.1.6 publication prerequisite is recorded in the follow-up request. Open follow-ups are in `FEATURE-REQUESTS.md` F60.

## 4. Main Facades

### `ApplicationWindow`

Desktop composition root.

Owns:

- main Swing frame and tab composition (resizable; size and position from `WindowPlacement`: screen-based default, restored from Java preferences, saved on close)
- `MainApplicationPanel`
- `ConfigurationPanel`
- `StretchPanel`
- `DetectionConfigurationPanel`
- `BlinkFrame`
- the `JobCoordinator` and the session listeners
- the shared `ApplicationStorage` queue and its background shutdown drain
- the current `ProcessingSession` (through `SessionOwner`), built from each completed import with a `PlateSolveService` on the window's settings
- `ReportLookupProxyServer` lifecycle

Responsibilities:

- start the application
- wire the four top-level tabs, passing each panel its collaborators (session access, jobs, frame list, settings readout) rather than the window
- launch import (the Import Aligned Frames… button in the Main tab or a folder dropped on the window; there is no menu bar), and show the "new version" notice in the Main tab's status bar
- enable tabs after successful import
- install the session an import job returns, and tell the panels through their `SessionListener`s
- stop the report lookup proxy on window close

### `MainApplicationPanel`

Primary GUI workflow facade.

Owns:

- a workflow strip of four `WorkflowStep`s (1 Prepare, 2 Astrometry, 3 Inspect, 4 Detect) laid out by `WrapLayout`; each has a status under its heading, and they share one height and one status height so their controls line up
- the one highlighted next step, chosen by `CommandAvailability.emphasis` from the same facts as the commands
- FITS metadata table, with a toolbar above it (the quality-control buttons, frame, verdict and selection counts), a right-click menu for the frame actions and a double click for Preview Frame; before any import, `DropZonePanel` takes the table's place
- command captions that name what the selection means for them, keeping the room of their widest caption (`SteadyWidthButton`)
- plate solve controls
- blink controls
- batch conversion and stretch controls
- single-frame preview and manual transient inspection actions
- standard and iterative detection launch actions
- tooltips that explain why a button is disabled, and keyboard shortcuts
- progress state and modal progress dialog

Launches most GUI background tasks.

**Commands.** Every workflow button is a command: Import, Convert to Mono, Plate Solve, Fetch Sky Catalogue, Blink, Preview Frame, Manual Transient Inspection, Auto-Tune, Detect Moving Targets and Detect Iteratively on Main, and Batch Stretch on Image Stretch. Several have more than one entry point: a shortcut (Ctrl+D, Ctrl+T, Ctrl+P, Ctrl+B), the table's right-click menu, the Overview's buttons, Ctrl+D on the Detection Settings tab, or a folder dropped on the window.
- **One action per command.** Each command is one `CommandAction` (a Swing `Action`) that all its entry points use, so they show the same caption and tooltip, are enabled together, and run the same code.
- **One rule set.** `CommandAvailability` decides from facts, never from other controls:
  - the frames, whether they are monochrome, and how many are solved;
  - the selection, and the selected frame's solution;
  - a job or blink holding the window;
  - a sky fetch running.

  It gives a reason for each unavailable command, which the tooltip shows.
- **Refreshing.** `refreshCommands()` runs with every workflow refresh (import, selection, table changes, sky fetch), and when the window locks or unlocks. The Image Stretch button uses the same action and availability checks through explicit constructor injection.
- **Running.** An action checks availability again when it runs, so a late shortcut or drop does nothing.
- **Commands that stop their own work.** While a blink loads or plays, Blink reads **Stop Blinking** and stays available to stop it. While the sky catalogue is fetched, its command reads **Cancel Sky Catalogue**.
- **The lock.** While a job runs or a blink plays, `lockUI` disables the panel's other controls (the table, the solver choice) and closes the session tabs. `unlockUI` enables them again and opens the session tabs only when there is a session. Nothing is saved and restored, so a second lock cannot leave controls disabled.
- **Tabs by panel.** Tabs are addressed by their panel (`ApplicationWindow.setSessionTabsEnabled`, `setSelectedComponent`), not by position.

### `DetectionConfigurationPanel`

Detection settings, Auto-Tune, preview, and persistence facade.

Owns:

- UI binding for JTransient `DetectionConfig`
- `SpacePixelsDetectionProfile` load/save
- `SpacePixelsVisualizationPreferences` load/save
- the live `VisualizationSettings` (the visualization page and the variable-star report presentation), which each Detect and Detect Iteratively job captures when it is created; Preview Frame and Manual Transient Inspection read its marker sizes when they paint
- current Auto-Tune candidate-frame limit, which each Detect and Auto-Tune job captures when it is created
- the Overview page (`AutoTuneOverviewPanel`) and the page navigation (`SettingsNavigator`)
- the saved value of every setting row (`SettingRow`) and of the Overview core settings, taken after loading and after each Save; changes are marked against it
- the Overview's Preview Frame button, which opens the Main tab's Preview Frame (`DetectionSequenceFrame`)
- the detached per-frame trial input specifications used by Preview Frame (`perFrameDetectionSettings()`), and the copy of the settings in use it detects each frame with (`settingsInUse()`)
- Auto-Tune launch through `AutoTuneTask`
- applying every edit to the session right away, the unsaved-changes indicator, and Revert to the last saved state
- binding paired controls to JTransient rule IDs, consuming `LEGACY_GUI` alignment while applying an edit, and explaining the returned changes in the footer
- **Review rules…**, configuration-only diagnostics and explicit `REVIEWED_CONSISTENCY` alignment for the additional policies, including hidden quality grow
- `checkedSettings(...)`, the one step behind Save and every run: Detect Moving Targets, Detect Iteratively, Manual Transient Inspection, Preview Frame, Auto-Tune and Test Star Mask

`checkedSettings` returns a copy of the session `DetectionConfig` (hidden settings included), so editing the tab while a run works cannot change that run. It returns null instead while an applicable editor holds invalid text or shared validation reports an error. Invalid editor text is focused through `SettingsNavigator.reveal`; backend errors are explained in the footer. Advisory issues do not block Save or execution. A setting whose feature is switched off is hidden and unused, so its editor text does not stop a run; persisted numeric configuration still must be finite. Profile loading and API/iterative request construction use the same engine validator. The engine captures and validates its own operation-scoped snapshot, so callers outside SpacePixels receive the same structured errors without Swing dependencies.

Design notes:

- detection fields and visualization fields are intentionally stored in separate JSON files even though the same panel edits both.
- the settings spinners stay owned by `DetectionConfigurationPanel`; `AutoTuneOverviewPanel` only lays out the core ones and talks back through a small `Host` interface.
- the visualization settings are one immutable `VisualizationSettings` value, replaced with each edit; a run keeps the value it captured, and no renderer reads a global preference.

### `AutoTuneOverviewPanel`

The Overview page of Detection Settings.

Owns:

- the profile choice and the run button
- the profile table, built from `AutoTunerResult.calibration` (one calibrated run covers all profiles; `CalibratedAutoTuner.configFor(...)` applies a chosen row)
- the expected false detections for the imported session (measured rate × megapixels × frames)
- the eight core fields: detection sigma/grow/min pixels, master sigma/grow/min pixels, mask overlap and jitter; the tuner supplies all eight
- markers showing which displayed values still equal the applied tune
- the settings summary shown in the main window's Detect group

A tune result belongs to the imported session and is cleared when another dataset is imported.

### `StarMaskExplorerFrame`

The Star Mask Explorer, opened from the Overview.

- `StarMaskStackTask` loads the frames (with `SessionFrameLoader`, shared with Manual Transient Inspection) and calls `JTransientEngine.generateMasterStackWithDetails(...)`, so the stack comes from the pipeline's own frame selection.
- `DetectionConfigurationPanel` keeps the stack for the session. The key is the imported files plus every setting except the star mask values.
- For trial values the frame calls `MasterReferenceAnalyzer.analyzeFromMasterStack(...)` and `MasterVetoMask.build(...)`, the same code as the pipeline, in a background worker. It shows the mask as a one-bit overlay on `FrameView`.

### `SettingsNavigator` and `SettingRow`

`SettingsNavigator` replaces the settings tabs with:

- a grouped page list and the pages themselves (a `CardLayout`);
- a search box and a "show only unsaved changes" filter that work across all pages;
- a "Show expert settings" switch. Expert sections are hidden while it is off, but search and the unsaved-changes filter still find them, and each page says how many expert settings it hides.

Expert sections are found from the header labels that `DetectionConfigurationPanel` marks with a client property.

`SettingRow` is one setting on a page: its input, its setting ID and expert visibility (passed directly when the row is built), its saved value and a `Reset` button. It marks itself when its value differs from the saved configuration and tells the navigator to refresh the filters and counts.

### `FitsImportService`

Reads one folder's frames for one import attempt. The caller owns it and closes it, which stops its bounded metadata pool.

Owns or coordinates:

- sequence metadata loading through `readFiles()`, which returns a fresh caller-owned array and keeps nothing
- GUI import-time FITS validation and prompting, through an explicit `FitsImportInteraction`
- decompression and 32-bit/color conversion through `FitsBatchService`, and the redirect to the converted folder (`RedirectImportException`, handled by the import task's loop)
- the offer to import the largest exposure group

Without interaction, readiness is checked before sequence consistency, preserving the API/CLI error order; interactive import checks consistency before offering preparation. `FitsImportTask` converts XISF input with `XisfImageConverter` before it reads the folder.

The other services have their own owners. A desktop `ProcessingSession` owns its `PlateSolveService` and the `FitsBatchService` of its folder; `FitsVisualizationRenderer` keeps no state. Detection runs `StandardDetectionPipelineService` directly: `DetectionTask` on frames admitted from `ProcessingSession.getFiles()`, each iterative pass, and `DefaultSpacePixelsPipelineApi`. Headless callers read the metadata once and keep the returned array.

### `StandardDetectionPipelineService`

Standard JTransient run orchestrator. It keeps no state: each run receives its frames, settings, options and sky data, and returns its results, so its callers create one where they run it.

Responsibilities:

- load validated FITS frames into JTransient `ImageFrame` objects
- preserve raw frame arrays needed by report export
- create an effective config through `DetectionPipelineSupport`
- call `JTransientEngine.runPipeline(...)`; when it keeps fewer than three frames, the engine stops after quality control and marks the result `tooFewFrames`, which the report presents as it is
- hand the run's `DetectionOverlays` (tracks and variable-star candidates, no image buffers) to the caller as soon as the engine returns, before the report decision; Detect Moving Targets keeps them, iterative passes pass no receiver, and the API does not ask for them
- optionally run the UI detection-count safety prompt (`DetectionSafetyPrompt`, given a `DetectionSummary`) before report generation
- export the standard report through `ReportExporter.export(ReportRequest)`

### `IterativeDetectionPipelineService`

Iterative large-dataset/slow-target workflow orchestrator.

Responsibilities:

- validate/prepare a directory independently of the GUI session using the shared input services
- use `IterativeDetectionPlan` for Start/Increase/Maximum sizes, exact final maximum and endpoint-preserving time/index sampling
- optionally run calibrated Auto-Tune once with a bounded candidate pool, then freeze the resulting settings
- call `StandardDetectionPipelineService.run(...)` for each subset, with its own master, ordinary analyses/readiness, local frame indices and subset export metadata
- release each pass's private processing state and pixel buffers before starting the next
- publish lightweight outcomes and counts through `IterativeDetectionIndex`, with separate input manifests on disk and links to ordinary per-pass reports

`IterativeDetectionDialog` runs its directory scan off the EDT, previews the pass sizes and explains manual tuning through normal import and Preview Frame. `IterativeDetectionRequest` captures unsaved validated settings, application/site values, export options and the source/plan. The job is admitted even without a GUI session; its completion does not change an existing session's frames, selection, catalogue, overlays or last-report reference.

### `DefaultSpacePixelsPipelineApi`

Public headless pipeline facade.

Responsibilities:

- optionally normalize input through `DetectionInputPreparation`
- validate metadata with the headless import path
- optionally run SpacePixels Auto-Tune candidate-pool selection plus JTransient Auto-Tune
- run the standard pipeline without Swing
- optionally export the HTML report
- return original/prepared directories, configs, metadata, raw `PipelineResult`, telemetry, and report paths

Design constraint:

- Auto-Tune has no shared state, so API calls can run concurrently in one JVM, memory permitting.

### `ReportExporter` and the report context

`ReportExporter.export(ReportRequest)` owns normal report orchestration. A request snapshots configuration,
frame metadata and the frame-list container; the large image buffers and engine result are shared by ownership.
The context factory normalizes optional outputs and initializes its final model and fields before any section uses
them. Each export owns its progress counter. Section fixtures use this same construction path, so finding identities
and quality-filtered frame choices always come from the prepared model.

`ReportMaps` draws the map and mask pictures. `ReportFormat` formats report text. `IterativeDetectionIndex` writes the iterative index.

Responsibilities:

- generate PNG/GIF assets into the report's folders (`ReportFiles`), keeping only the HTML, `report-data.json` and `detection_config.json` at the top
- build the enhanced stack of the kept frames for the pictures of the whole field, and save it as a FITS file without the observing site
- build global maps, masks, crops, shape maps, and diagnostic imagery
- coordinate section writers
- generate standard `detection_report.html`
- build `ReportData`: report-local finding IDs/anchors, included variables and common-motion groups, and one shared quality-filtered frame selection
- export versioned `report-data.json` without input paths or observing-site coordinates
- publish HTML, JSON and CSV text artifacts through `AtomicReportFile` (built on `StagedFile`), checking write errors before replacing final files
- write `report.js` beside the page from testable resources such as `report-lookups.js`, `report-toolbar.js` (also used by the fixed-camera report through `SharedReportPage`) and `report-interactions.js`, and `report.css` from the style resources (`ReportAssets`); the page keeps its data as JSON blocks; GIF exports include PNG posters for pause/reduced-motion controls
- build the page styles from resources: `report-theme.css` defines the named colour roles (`--sp-page`, `--sp-text`, `--sp-accent` and so on) for the dark theme, the default, and the light theme (`:root[data-theme='light']`), and the text sizes; `ReportThemeRoles` adds a role per finding type made from its `FindingCategory` colour, darkened for the light page. The report's sheets and those of the iterative pages use the roles, with text sizes in `rem`. Section writers' inline styles use the same roles. The styles and scripts are files beside the page, so a report is a folder: the page with its data, `report.css`, `report.js` and its pictures. A small script in the page head applies the theme and text size the browser remembers. Each page then links `report-custom.css` in its folder, the user's own rules: a copy of the **Report Style File** setting, or a file holding only a comment

`ReportData` describes report presentation; it never changes the JTransient result. `DetectionReportContext` uses the catalogue and WCS captured once by `ReportRunContext` at run admission, including their valid absence. The run's `VisualizationSettings` applies throughout image rendering. Long moving/streak GIFs stream images one at a time. Motion/lookup calculations use exposure midpoint times, while observing-span duration remains a separate metric. Detection-quality rejections are shared by all inspection animations.

The HTML places the results first. After the variable stars, a collapsed Likely Artifacts group holds the camera-fixed groups and then the common-motion groups, in pipeline order; local rescue candidates stay with the results. Diagnostics also starts collapsed, and links into a collapsed group open it. The HTML links maps to object cards, separates measured variable candidates from catalogue layers, and exposes navigation, filters and animation controls. Photometry exports append report labels and sky/catalogue identification columns. Lookup responses are validated before normalization; only successful responses are cached, refresh bypasses saved results, and save failures remain visible.

Consumes:

- JTransient `PipelineResult`
- raw frame arrays or on-demand frame access
- `FitsFileInformation[]`
- effective `DetectionConfig`
- `AppConfig`

### `DetectionReportAstrometry`

Report-side astrometry facade.

Responsibilities:

- derive report astrometry context from FITS metadata and app config
- transform pixel detections into sky coordinates when WCS exists
- build JPL/SatChecker/Sky Viewer links
- generate report-ready identification markup

### `ReportLookupProxyServer`

Optional localhost helper for live report enrichment.

Responsibilities:

- listen on loopback port `47831`
- proxy trusted JPL, SatChecker and AAVSO VSX lookup requests for static HTML reports. VSX is asked of the CDS VizieR TAP service, then the Harvard and IDIA VizieR copies when that service does not answer
- normalize and cache JSON lookup responses
- persist lookup responses back into report-side cache data

Linked streak tracks also export immutable `StreakTrackObservation` snapshots in `report-data.json` and the HTML. They retain exact export-time sky coordinates, frame exposure intervals, principal footprint axes, pixel scale, observing context and WCS provenance; they never consult the subsequently imported session. This is an additive field in schema version 1. Existing report fields and old candidate lookup/cache formats remain readable.

`SatelliteComparisonHandler` accepts a bounded snapshot at `/api/report/compare-satellite-track`, with two comparison slots, cancellation and an overall deadline. `SatCheckerTrackLookup` discovers candidates over actual exposures and follows them by NORAD catalogue number through the explicitly allowed ephemeris endpoint. It preserves original responses and orbital-data source/epoch, and reports failed searches, coverage gaps and request/sample limits separately from empty results. A SHA-256 identity of canonical observation JSON binds cached evidence to its measurements; successful comparisons and their inputs reopen offline through the existing report/sidecar cache.

`SatelliteTrackComparison` calculates finite great-circle exposure-path distances without assigning a centroid its frame midpoint as a measured instant. It summarizes per exposure before combining exposures, keeps perpendicular and beyond-end disagreement separate, and presents direction and speed evidence without an identity probability or an automatic acceptance threshold. Curvature estimates and angular step limits trigger bounded denser sampling; unresolved resolution is provisional. UTC Julian dates approximate the provider's UT1 input, unknown observer heights remain declared, and unsupported reference frames abstain. The report overlay uses a tangent plane only for display. See [Satellite motion comparison](docs/features/satellite-motion-comparison.md) for the scientific contract and validation boundaries.

The report remains a static disk artifact; this server only supports live enrichment when the desktop app is running.

## 5. Runtime Flows

### Desktop Import Flow

```text
ApplicationWindow
-> FitsImportTask
-> XisfImageConverter.prepareDirectoryForFitsImport(...)
-> FitsImportService(importDirectory, interaction).readFiles(), closed before the task goes on
-> JobOutcome (Completed with the frames, the last report and the saved session data; Declined, Cancelled or Failed)
-> ApplicationWindow builds the ProcessingSession, with a PlateSolveService on its settings
-> ApplicationWindow.installSession(...) and the SessionListeners
```

A declined, cancelled or failed import keeps the open session.

GUI import may prompt for:

- compressed FITS decompression
- XISF-to-FITS conversion
- signed/scaled 16-bit or 32-bit to unsigned-16-bit standardization
- treatment of negative converted pixels: one sequence-wide offset (recommended) or clipping to zero
- importing the largest exposure group into a working subdirectory when exposure times differ
- color-to-mono conversion through the main UI
- raw colour exposures (`BayerMosaic`), asked before any other question: prepare instead, import as monochrome anyway, or cancel. `GuiFitsImportInteraction` remembers the answer across redirects of the same import. "Prepare" ends the import with nothing loaded, and `ApplicationWindow` then opens the preparation window, which inspects that folder as the lights.

The API refuses raw colour exposures before any conversion, in either preparation mode (`DefaultSpacePixelsPipelineApi.run`); `SpacePixelsCli` reports that refusal. Iterative detection reads its prepared copy without that check, so a session imported as monochrome anyway can still run.

`FitsInput` supplies the same sequence inspection, readiness facts and copied header metadata to interactive import, strict headless loading and automatic API preparation. Interactive and strict imports use the existing bounded import pool; automatic preparation inspects serially. `FitsInput` checks those facts before conversion: uniform dimensions, channel layout/sample type, all-or-none usable timestamps, and one exposure group. FITS also compares `BZERO`/`BSCALE` and compression. `XisfImageConverter.validateSequence` performs the corresponding pre-conversion XISF checks. Exposure durations may differ within 2% (at least 0.1 s); missing durations form a separate group. The GUI can copy the largest exposure group to a working subdirectory; headless runs reject the mixed sequence.

`FitsPreparation.standardizeFile` owns normalization, optional colour output, luminance extraction and staged FITS writes for both `FitsBatchService` and `DetectionInputPreparation`. GUI conversions preserve their `_16bit_converted`, `_16bit_mono` and `_16bit_color` folders and suffixes; automatic preparation preserves its `_spacepixels_prepared_mono16_*` layout. Interaction and negative-value policy remain with the caller. Compressed input that is already unsigned 16-bit is only decompressed (to `_uncompressed`); other compressed input is converted in one step, as described for the `util` package above.

The engine receives unsigned-16-bit-equivalent pixels (`BZERO` 32768, `BSCALE` 1), represented in signed Java shorts. A conversion offset is shared across frames and recorded in `SPOFFSET`, while row-end zero padding stays zero. The GUI path is interactive and may redirect the active import directory to a generated working directory.

### Headless/API Input Flow

```text
DefaultSpacePixelsPipelineApi
-> DetectionOperation.run(...), whose prepareFolder(...) calls
   -> DetectionInputPreparation.prepareInputDirectory(...)
   -> FitsImportService(preparedDirectory, null).readFiles(), closed at once
```

`FAIL_IF_NOT_READY` keeps the original directory and requires detection-ready files.

`AUTO_PREPARE_TO_16BIT_MONO` can create a new detection-ready FITS directory from supported FITS or XISF inputs.

### Standard Detection Flow

```text
DetectionTask (GUI) / DefaultSpacePixelsPipelineApi (API, CLI) / StandardDetectionPipelineService.run(...) (iterative passes)
-> DetectionOperation.run(...): preparation and masks (folder input), quality warning, optional Auto-Tune
-> StandardDetectionPipelineService.runDetectionPipeline(...)
   -> DetectionPipelineSupport.createEffectiveDetectionConfig(...)
   -> JTransientEngine.runPipeline(...)
-> PipelineResult (PipelineExecutionData), DetectionOverlays to the caller
-> the report decision (DetectionSafetyPrompt in the GUI)
-> ReportExporter
```

The effective config is a clone of the caller config. JTransient builds the slow-mover maximum stack from quality-filtered frames.

### Auto-Tune Flow

```text
DetectionConfigurationPanel (AutoTuneTask), DefaultSpacePixelsPipelineApi or SpacePixelsCli
-> AutoTuneCandidatePoolBuilder
-> AutoTunerRunner.run(..., profile, ...)
   -> CalibratedAutoTuner.tune(...)
-> AutoTunerResult.optimizedConfig, summary, telemetryReport
-> standard pipeline effective config
```

SpacePixels owns candidate-pool preparation:

- the full input list: the imported sequence in the GUI, and the dataset given to the API or batch
- when that list is longer than `autoTuneMaxCandidateFrames`, the engine's quality control runs over the whole list (`QualityControlService`, without the excluded areas), its rejected frames are left out, and the pool is a deterministic mix of best-quality, median-quality and evenly spaced kept frames; the tuner is then told not to select again (`CandidatePool.qualityControlled`)
- otherwise the pool is the whole list, and the tuner itself leaves out the frames a detection run would reject

JTransient owns the actual tuning search and validation. `AutoTunerRunner` passes the profile (`LOW`, `MEDIUM`, `HIGH`, `MAXIMUM`; the earlier names remain parsing aliases) and opens the engine diagnostics.

### Iterative Detection Flow

```text
MainApplicationPanel
-> IterativeDetectionDialog and IterativeDetectionRequest
-> IterativeDetectionTask
-> IterativeDetectionPipelineService
-> shared input preparation/validation and IterativeDetectionPlan
-> optional one-time Auto-Tune
-> repeated StandardDetectionPipelineService.run(...) on subset metadata
-> per-pass reports
-> IterativeDetectionIndex (index.html, run-data.json, per-pass input manifests)
```

Each pass builds its own master and preserves the normal configured analyses, including variable-star analysis when ready. Settings stay fixed between passes, and only selected input files change. Report counts and frames refer to the subset. A failed or report-declined pass is recorded and later passes continue; cancellation retains completed reports and marks remaining passes. The index links separate per-pass results; it does not consolidate findings across passes.

### Plate Solving and WCS Flow

```text
MainApplicationPanel
-> PlateSolveTask, with the session's PlateSolveService
-> PlateSolveService.startSolve(...)
-> JPlateSolve
-> (the user agrees to write the solution) WriteWcsTask, with the same service
-> PlateSolveService.updateFitsHeaderWithWCS(...)
-> WCS-aware viewers and reports
```

An online solve logs in with the account chosen on the Astrometry Config tab. It uploads a temporary copy made by `util.FitsUploadCopy`, named `spacepixels-solve-*.fits`, deleted when the operation completes or fails to start. In every header of that copy the site and observer cards (`FitsUploadCopy.PRIVATE_KEYWORDS`) are blanked, and `CHECKSUM` too where a card was blanked. Pixels and all other cards, the pointing hints included, are copied byte for byte. The anonymous login is one account shared by every anonymous user. `PlateSolveService` keeps one Astrometry.net client for the account in use, made at the first online solve. It replaces (and closes) the client when the key changes, and `ProcessingSession.close` closes it with the session. **Check** (`AstrometryNetAccount.checkLogin`) needs no imported session: it logs in with a short-lived client on a `SwingWorker`, uploads nothing, is cancelled when the panel closes, and ignores its answer if the account changed meanwhile. `PlateSolveTask` words a failed online solve through `AstrometryNetAccount.failureMessage`: a lost connection, a time-out, an unknown key for the account in use, and any other refused login with Astrometry.net's own reason.

A local solve (`PlateSolveService.Solver.LOCAL_SOLVER`) goes to a solver that offers the Astrometry.net web API at the address on the Astrometry Config tab, such as Watney Astrometry's solver API. `AstrometryNetAccount.localSolver` makes the typed address usable (`http://` when no scheme is given, a final `/`, a final `api` removed) or rejects it; the main window offers the option only while it is usable. The same JPlateSolve client is made with that address and the solver's key, kept for that address and key (`AstrometryNetAccount.LocalSolver`), and closed with the session. The upload is the same site-free copy. After a successful local solve, `PlateSolveTask` calls `PlateSolveService.keepLocalSolverSolution`: the WCS file is fetched at once into a temporary file, which the result names as a `file:` link, because a local solver keeps jobs only for a while (Watney ten minutes by default) and a local address means nothing in a header later. The header's `SOURCE` says *local solver (Astrometry.net API)*, no `WCS_LINK` is written, the links to the solver's own pages are dropped, and `cleanupSolveArtifacts` deletes the file. A solve without a readable WCS file fails, because Watney reports no pixel scale in its calibration. Failures and the progress text name the local solver (`AstrometryNetAccount.localFailureMessage`, `PlateSolveTask.localWording`).

`PlateSolveService` reads the separate `SPHRA`, `SPHDEC`, `SPHSCALE`, `SPHRAD` preparation hints on its worker and passes immutable `SolveHints` to either backend. Siril-prepared images remain unsolved until a fresh solution is accepted. ASTAP converts RA degrees to hours and Dec to south-pole distance, with an estimated image height; Astrometry.net receives centre/radius and a factor-two pixel-scale interval. Without usable hints both paths retain blind behavior. JPlateSolve does not infer constraints from arbitrary FITS pointing cards. Connection, upload and login/poll request limits remain under one total deadline, and ASTAP generates no annotated JPEG. Rejection dialogs omit absent warning text and retain a useful reason when the backend supplies none.

Writing a solution into a frame changes the user's own file:
- **Safe replacement:** `PlateSolveService` writes the updated frame to a temporary file beside it. It reads the copy back to check the image size and that all of its data is present, and only then replaces the original in one step. A failure leaves the original unchanged.
- **Off the Swing thread:** the write rewrites the whole frame, so it runs as a job (`WriteWcsTask`), with the window locked and an indeterminate progress dialog. The solver's temporary files are removed after it either way.
- **The table and viewers:** `ProcessingSession.replaceFrameHeader` replaces the frame's immutable `FitsFileInformation` in the session and selection on the Swing thread once the write is done, and `MainApplicationPanel` updates the table and any open viewers.
- **Input metadata (`FitsFileInformation`):** immutable descriptor with an unmodifiable header map and construction-time normalised observation timestamp; `withFitsHeader` creates an updated copy when a WCS solution is written.

Report export later resolves WCS through:

```text
ReportExporter
-> DetectionReportAstrometry
-> WcsSolutionResolver
-> WcsCoordinateTransformer
```

### Inspection and Preview Flow

Detection sequence viewer:

```text
MainApplicationPanel
-> DetectionSequenceFrame (a SequenceViewerFrame; prepares one frame at a time on a SwingWorker)
-> JTransient SourceExtractor.extractSources(...)
-> detection markers drawn by FrameView
```

The Overview's Preview Frame button opens the same window. Its Detection Sigma, Grow Sigma and Min Detection Pixels fields are independent trial values; changing them detects the shown frame again. **Save to settings** merges only explicitly edited fields into the current settings page, and **Revert** restores the saved values.

Manual transient inspection:

```text
MainApplicationPanel
-> ManualTransientInspectionTask
-> SessionFrameLoader (shared with the Star Mask Explorer)
-> JTransient transient filtering path
-> TransientInspectionFrame
```

**The last run's tracks.** Blink, Preview Frame and Manual Transient Inspection draw the tracks of the session's last Detect Moving Targets run from the same `TrackOverlay` (`ProcessingSession.getTrackOverlay()`). The run hands it over when the engine returns, and the window stores it in the session when the job ends, whatever became of the report (see the jobs section). `SequenceViewerFrame.setTrackOverlay` gives the sequence viewers Blink's **Moving object tracks** (T) and **Streak tracks** (Shift+T) rows in the side panel's `FindingsSection`: each is disabled with a reason when no track of its kind in that run is in the window's frames, and `FrameView` draws the positions the run measured, by file name. Nothing is detected again, and changed settings do not change the overlay. Preview Frame and Manual Transient Inspection take all the overlays when they open and again when a run's overlays reach the session (`SequenceViewerFrame.setLastRun`, from `MainApplicationPanel.showDetectionOverlays`), so a run that ends while one is open shows its findings. Closing a viewer clears the frame view, which drops the overlay; the overlay itself holds no listeners.

**Viewer layers.** Which overlay layers are drawn and labelled is one `ViewerLayerState`, owned by the application's `ViewerRegistry`, passed to each viewer it creates and saved under `gui/viewerLayers`. Each viewer keeps its own listener (the state holds listeners weakly) and hands `FrameView` an immutable `ViewerLayerState.Snapshot`, which exports copy. `ViewerLayer` lists the layers; Report findings and Catalog annotations are groups, with Other findings a group inside Report findings. A child draws, and its switches are enabled, only while every group above it is on (`Snapshot.shows`, `ViewerLayerState.offGroup`); it keeps its own choices meanwhile. `FrameView` draws a finding vivid where it was measured in the frame shown and faint in the other frames of the run. Each finding's faint rings are one shape without those that nearly coincide, so a group measured in almost one place stays one faint ring. References have no frame and look the same on all of them. `OverlayStyle` holds the colours, strokes and shapes, used both by `FrameView` and by the swatches of the side panel's `LayerRow`s. Findings use their `FindingCategory` colours, catalogue marks one off-white, except a known variable whose published period is at most twice the observing span (`PeriodWithinSession`), which is the same diamond in orange. The Known variables row's info icon states the count and the span. Inline `Faintest` sliders under Known stars, Known variables and Known asteroids & comets, plus the `Change` slider under Known variables (`VariableSessionVariation`, estimated maximum session magnitude change), persist in `ViewerAnnotationPreferences`; when the `Change` slider is hidden (no exposure times or no variable reaching 0.02 mag), the effective preferences leave `minVariableChange` inactive so marks are not trapped hidden, and when `Change` filtering is active `FrameView` thins variables by largest expected change first. The side panel (`ViewerSidePanel`) holds `FindingsSection`, the Catalog annotations section of `SkyAnnotations` and the Display stretch section of `StretchControls`; the Catalog annotations switch decides whether `SkyAnnotations` hands the view any marks.

### Report Export Flow

On import, `SavedReportOverlays` reads compatible completed exports on the worker and supplies the new session's initial `DetectionOverlays`. New schema-version-1 metadata adds ordered basename/dimension/timing identities, measured per-frame finding positions and captured variable hover descriptions. Existing exports can supply explicit reference positions where full geometry was never saved. Preview and Blink share the restored layers and default visibility; a later completed run replaces them. `FindingOverlay` supplies single-frame, stack/reference, rescue/activity and artifact categories in addition to the dedicated track, variable and fitted-mover models. Invalid report data is an overlay-availability problem, not a failed image import.

```text
PipelineResult + raw frames + metadata + config + app config
-> ReportExporter
-> DetectionReportContext / DetectionReportSummary
-> section writers
-> renderers and GIF writer
-> detection_report.html plus assets
```

Report categories are driven by JTransient result data:

- moving-object tracks
- streak tracks
- anomalies
- slow-mover candidates
- camera-fixed groups (`FC`), removed from point detections and `allTransients` before linking
- variable-star candidates and photometric readiness
- common-motion groups, filtered from unclassified observations before optional residual analysis
- residual local rescue candidates
- residual local activity clusters
- diagnostic transients, masks, drift, and telemetry

Same-frame groups of rescued anomalies are offered to confirmed-streak consolidation; an unmerged group remains separate anomalies. There is no suspected-streak result category.

`AnomalySectionWriter` presents these as unconfirmed single-frame events: exposure timing and coordinates, plain-language detection reasons, a static before/event/after comparison and a shareable GIF. Both views use the same event-derived display stretch and nearest kept neighbours; labels sit outside the sky crops. Raw measurements, footprints and mask overlap are collapsed under Detection details. Anomaly SatChecker queries use the event position and the whole exposure, with metadata fallback from the FITS frame. They reuse the report's live lookup and cache/sidecar flow and present satellite results as possible associations without changing detection classifications; they have no linked track for a motion comparison.

An anomaly is marked as likely part of a moving-object track when all of these hold:

- The track has no detection in the anomaly's frame, and that frame lies within the track's frames or just before or after them.
- The track's predicted position lies within `predictionTolerance` of the anomaly. The prediction interpolates between the neighbouring detections at the exposure midpoints, or uses frame order without timestamps. Next to the track it extends the first or last step.
- The anomaly passes the linker's profile check (`maxFwhmRatio`, `maxSurfaceBrightnessRatio`) against the track's nearest detection.

The card gets a title badge and a note, both linking to the track card. `DeepStackReportSectionWriter` marks a slow-mover candidate the same way when the detections of a reported track lie on its smear. These marks change only the presentation: the findings keep their categories, numbers and JSON entries.

Camera-fixed filtering (`enableCameraFixedRejection`) uses registrations inferred from fill edges. At least three frames must map detections within 2 px of the same camera position while their registered-frame positions spread at least 4 px. Unusable registrations are excluded. `ReportInclusion.cameraFixed` controls presentation, independently of the engine filter.

Common-motion filtering has its own switch and runs before local rescue and activity clustering. It assigns each observation once, preserves ambiguous associations for review, and removes accepted groups from the residual input while retaining them in the report. The residual-analysis switch controls only local rescue and clustering.

`PipelineTelemetry.stageTimeMs` provides ordered, non-overlapping major-phase wall-clock durations, and `processingTimeMs` includes the full engine run through photometry. `TrackerTelemetry.faintStreakFragmentTimeMs` is a substep already included in tracking (-1 when not run). `PipelineDiagnosticsSectionWriter` displays these durations under Diagnostics. `PhotometryTelemetry.framesExcludedSpatial` supplies the spatial-exclusion summary and diagnostic count. Engine timing excludes application image loading, Auto-Tune and report export.

### Sky catalogue and plate correction

- `SkyCatalogueClient` queries SIMBAD, VSX and Gaia for the solved field. The four SIMBAD queries are independent, so a later failure keeps the objects already parsed. SIMBAD is asked at Strasbourg, then Harvard, then IDIA. Variable stars are asked of VizieR, then the Harvard and IDIA cone-search copies. Gaia stars and the four faint field-depth patches are asked of VizieR, then the ESA archive, then ARI Heidelberg. A failure is recorded on its own when a later copy answers. The four faint depth patches share one step, and a patch that fails keeps the patches already fetched. `SkyCatalogueStore` persists results in `sky_catalogue.json`, including `fetchSteps` beside the problem sentences; restore requires a matching field. An older file has only those sentences. Catalogue errors are retained as problems, which the status warning and the report still read. A session-owned `gui.SkyCatalogueController` runs fetch and correction fitting on one executor, with a future and identity per request. It owns the progress timer and publishes results, status and the steps finished so far on the EDT only while both the request and session remain current. The main window opens one modeless `gui.FetchSummaryDialog` from a small indicator beside the Astrometry status; the status line itself stays the solved-frame and correction summary, and replacing the session closes the dialog. A session shutdown callback cancels work and releases the executor, timer and view listener without a dependency from `session` to `gui`. Completed catalogue results remain in use independently of fitting and save failures. A save failure adds a step and keeps the existing problem sentence.
- Each session owns its own `session.SkyCatalogueModel`; `SkyAnnotations` binds to that model explicitly. Every viewer closes on handover (a fresh start) and at exit, through `ViewerRegistry`; disposed windows are unregistered and their workers and listeners released. Existing field/solution guards remain. `FrameView` clips and thins marks to manage density.
- **Known asteroids and comets** (Fetch Asteroids and Comets) are predictions from JPL, kept apart from the catalogue's contents and from detections. `SolarSystemQuery.of` takes the header plate solution, the observing span (first exposure start to last exposure end) and the observer: the FITS header site (`fits.ObservingSite.fromHeaders`), which describes the frames, else the IAU code, else the Astrometry Config site. The report's JPL links follow the same order; SkyBoT accepts only codes and keeps the configured one. `SolarSystemClient` asks the JPL Small-Body Identification API, numerical pass only, at the middle of the span: all objects to the configured depth (`mag-required=false`, or comets are left out), in the frame outline widened by 1° per day of half-span, and near-Earth objects 5° around it. An IMCCE SkyBoT cone search over the same widened field (with the IAU code, else the geocentre) adds the objects only SkyBoT lists, matched to JPL's by designation (`designationKey`); a SkyBoT failure is a problem and the fetch continues. `ObservingSite.horizonProblem` records a problem when the field is below the site's horizon during the session. The search picks its candidates by two-body propagation of current orbits, which for a near-Earth object with a close approach in between can be degrees off (4.4° for one such object in a test session, beyond the search's own error estimate), so the wide near-Earth search is also what makes older frames complete. Objects whose straight-line path at the field-search rates passes over the frame then get a JPL Horizons observer table (astrometric RA/Dec, V or a comet's total magnitude, 3-sigma RA/Dec uncertainty) every 10 minutes over the padded span, every 2 minutes above 1000″/h; comets use `CAP;NOFRAG`. When Horizons fails, or beyond 300 objects, the field search's position and rates are kept as straight-line motion without an uncertainty. The Horizons summary step succeeded only when at least one asked object received positions; every asked object failing makes that step failed, and each failed object keeps its own step saying it uses the straight-line path. `fetchSteps` is saved beside the problem sentences. A saved SB-Ident or Horizons address is the request that was sent, including the observing site. `SolarSystemObjects.positionAt` interpolates cubically: hourly Horizons samples reproduce a 1-minute ephemeris to milliarcseconds over a night. The file `solar_system.json` holds the samples, the query's span, depth, an observer description that names where the site came from, and the API versions. The saved JPL address in the fetch steps includes the site coordinates. Import restores the file only for the same field and a span that covers the frames. A session-owned `gui.SolarSystemController` runs the fetch like the catalogue controller, and `SkyCatalogueModel` carries the predictions to the viewers, whose catalogue listeners hear of both. `SkyAnnotations` computes their marks per frame, at the middle of the exposure, with the session path, the motion during the exposure and the uncertainty ellipse in pixels; catalogue marks stay cached per plate solution. For MPC observations (F33), `mpc.AstrometricReduction` takes a detection's centroid through the header solution and that frame's `PlateSolutionCorrection`, which ties the positions to Gaia DR3; it refuses a solution whose correction was not fitted, and its random error per axis combines FWHM / (2.355 x SNR) with the fit's median star distance / 1.1774. `mpc.AdesPsv` writes ADES PSV with the default column widths and lists what would make a submission unacceptable; `SolarSystemClient.station` reads an observatory code's station from Horizons, and `AdesPsv.stationProblem` flags one more than 5 km from the observing site. In the report, `KnownSolarSystemReport` turns the comparisons into one `Identification` per track and faint mover (known, check, no known match, not compared) with the O−C in arcseconds through the run's WCS, and repeats the horizon check for the run's site. Real-data check (2026-11-02): on a wide-field test session three known asteroids fell 0.05–0.09 px from the detected tracks' first points with the plate correction (4.5–11 px with the header solution alone); on another session a near-Earth asteroid fell 0.55 px from its track.
- `WcsCoordinateTransformer` handles TAN-SIP distortion. `PlateCorrectionFitter` matches isolated Gaia/extracted stars, fits a global displacement of order 1–3 plus per-frame terms, and uses held-out frames to choose the lowest order within 3% of the best. It skips already-good header solutions (90% within 0.5 px) or solutions already within 3% of the best fit.
- A correction is saved in `plate_correction.json`. A new fit starts enabled when median error falls by more than 1 px and the 90th-percentile error also falls. The main status shows the improvement. An optional `userEnabled` records an explicit viewer choice and preserves it across compatible refits; import restores the saved state. `WcsSolutionResolver.resolve` applies only a compatible correction with the same header-solution identity and dimensions. A concrete frame uses its per-frame correction; report-wide resolution uses the global part.
- `SessionCatalogue` supplies field-matched report context. Saved and live VSX matches enrich reports without changing engine confidence. Unmatched candidates may show a SIMBAD proper name or Gaia DR3 designation from the session catalogue within at most 5 arcsec, including source and separation, without counting as VSX identifications. Gaia matches retain the existing proper-motion correction. Gaia source IDs are stored as optional strings to preserve all digits; older catalogues without them remain readable and prompt a re-fetch for names. `VariableStarMapWriter` uses the same VSX-first/general-star naming policy for its field maps, preserving V IDs in metadata and hover text. Full-size curves are compact translucent sparklines with observed delta magnitude, no axes, and gaps for unusable measurements. The table keeps this fallback during unsuccessful VSX lookups and gives positive VSX results precedence. The detailed comparison rules, provenance exceptions and validation are in [catalogue comparison](docs/features/catalogue-comparison.md).

- `PhotometryReportSectionWriter` separates the cached in-report VSX lookup from **Research this star** browser links. Coordinate searches target general Gaia DR3 (`I/355/gaiadr3`, without the downloaded magnitude limit), unrestricted VizieR catalogues and SIMBAD. They need a plate solution but no saved catalogue or running proxy; no extra data is fetched or cached during export. Cards show the search radius, and a shared collapsible follow-up note distinguishes candidate confidence and positional associations from confirmed variability or novelty. Measurements, classifications and Known As values are unchanged by external searches.

- `VariableStarReportOptions` stores the card limit (default 40) and presentation order in the SpacePixels profile, separately from JTransient configuration. GUI, API requests and batch profiles pass immutable choices in the run's `VisualizationSettings`. `VariableStarPresentation` prepares one order/card selection while retaining the original engine-order V identities. Table/cards and report navigation use the chosen order; maps, comparison payloads, CSVs and live viewer overlays retain the same identities. Unknown catalogue periods sort after known ones within a tier. `ReportData` uses actual selected-card anchors and records the presentation options in JSON. No engine setting or global rendering default is introduced.

`KnownSolarSystemReport` captures saved prediction provenance and sampled path coverage, then compares ordinary tracks on at least three actual exposure midpoints with explicit position/rate evidence and uncertainty limits. New Horizons caches include fourteen-hour sampling padding for clock review while field discovery and selection retain their original observing-span margin. Old caches remain readable. The common-clock suggestion uses only independent, unambiguous comparisons and checked sampled positions; it never changes timestamps. `RescueTrackAssociations` adds reciprocal possible-continuation links and measurements without merging engine findings. Both are buffer-free additions to report JSON and static HTML; see the [manual](MANUAL.md#known-asteroids-and-comets).

### Shared frame viewers

Blink, Preview Frame and Manual Transient Inspection share `FrameView`, `StretchControls` and `ViewerSupport`. `SequenceViewerFrame` prepares one frame at a time on a `SwingWorker`, rejects obsolete worker results, and releases listeners on disposal. `BlinkSequence` holds 16-bit frames, histograms and half-size display copies. Stretch controls share their models with the main stretch panel and must detach on disposal. `BlinkGifExport` freezes the included loop, timing, stretch and a private `FrameView` snapshot at admission. Its worker streams cropped frames through staged publication, asking the EDT to render the same viewport and enabled overlays in display-device pixels. Selection guides are a separate mouse layer. Cancellation waits for the encoder to stop; close/reload invalidates later UI delivery. Detection overlays use the last standard-run results, including variable-star positions when available. Preview Frame prepares each frame with `DetectionConfigurationPanel.settingsInUse()`, a copy taken on the EDT just before (`SequenceViewerFrame.preparing`). It takes detached specifications for Detection Sigma, Grow Sigma and Min Detection Pixels (`perFrameDetectionSettings()`), and TrialSettingsControls detects the shown frame again 300 ms after a trial edit. The same controls serve Star Mask Explorer: checked text, Enter/Escape, Revert and selective Save to settings. Save to settings uses current settings and normal pair rules, and changes no saved baseline. Trial pair alignment does not mark untouched fields edited. ViewerRegistry pauses every trial window during application jobs; closing stops delayed work and reopening Preview Frame reloads current values. Window keys bound through `ViewerSupport.bind` do not fire while a text field has the focus.

The shared **Stretch display** button model selects stretched or full-range linear display, defaults to on, and is saved as `stretch.enabled` in the existing Java preferences node. Off disables the stretch controls while retaining their values; viewers use `DisplayStretch.linearLookupTable`, preserving RGB channels even when Extreme is selected. Preview requests capture this flag so obsolete stretched results cannot replace a newer linear request. The secondary **Export stretched copies…** action in the editor confirms the chosen algorithm/parameters, frame count and destination independently of the display flag, then writes the whole dataset to `_stretched`. It needs an imported idle session, with no separate enable flag. **Convert to Mono** writes only linear `_mono` copies and has no stretch parameters or automatic stretch operation.

After a successful colour import, the desktop offers monochrome conversion as a separate job, then reuses the existing optional import prompt for its completed mono output. The offer is queued after session installation and the import outcome; closure, session replacement or an occupied job slot suppresses stale follow-up. Declining leaves the imported colour session in place. Headless import does not show this GUI prompt.

Settings rows apply valid edits to the loaded config in place so hidden fields survive. Core fields live on Overview; basic fields are visible by default; expert sections disclose through the navigator, search or unsaved-changes filter. Strictness presets set the five frame-outlier limits together and show Custom for other combinations. Unknown JSON keys are ignored by Gson, and key-set differences trigger the backed-up migration offer. No edge/void fields remain; single-frame preview, tuning-pool and correction extraction use `DataArea.ofFrame`.

### Report diagnostics

`DataAreaPresentation` draws the kept-frame intersection on the Overview picture and explains where sky/star measurements are made. `StarShape`, `NightEquipment` and `FieldDepth` measure diagnostics during export; these calculations currently sit in the reporting layer.

`NightEquipment` measures isolated stars across kept frames for seeing, relative transparency, field shape/brightness maps, and sky estimates. It accounts for `SPOFFSET`, uses PIERSIDE to orient minority-side frames, and requires catalogue/linearity support for calibrated sky estimates. Optical interpretations remain diagnostic hints. `FieldDepth` compares Gaia stars with detections in catalogue depth patches, using the run's thresholds and cut-out data areas; crowded or inadequately recovered patches are excluded. These measurements do not change engine detections.

### Fixed-camera transients flow

1. **GUI:** menu **Meteor Watch ▾ → Analyse frames…** → `FixedCameraTransientsDialog` validates the folder/exclusions/Siril RAW note, checks free heap from the first frame's pixel size, creates a new `transients_<date>_<time>` folder for **Detect** (none for **Run Auto-Tune**), and submits a `Job` as `JobKind.FIXED_CAMERA_TRANSIENTS` to `JobCoordinator` (null session; `MainApplicationPanel` locks the window and drives `ProcessingProgressDialog` with Cancel and its live view). The job opens a `CancellationScope` on `context::isCancelled` and a `RunPreviewScope` on the dialog's sink, and passes a `TransientProgress` whose percentage covers the whole run: `TransientsService.plan` gives each stage (RAW decoding, screening, detection, Auto-Tune, sensitivity, report) a share in proportion to its expected work in detection-frame times, and each stage reports how far through itself it is. Controls carry tooltips and ⓘ icons show fuller explanations. A mixed folder (more than one pixel size or file type, grouped by `TransientFrameProbe.frameSets`) suggests the largest set; ticking **Use only the largest set** passes the smaller sets' file names in `TransientRequest.excludedFileNames`, so the run skips them without moving files. **CLI:** `spacepixels-cli transients` parses the same options into `TransientRequest` and calls `TransientsService.run` directly; progress goes to the log (`TransientProgress.lines`, the same lines without percentages).
7. **Cancel and pictures:** the detection pass and the null-condition thread each open a scope on one `WorkerPool` (with `limitWork` for the frame's rows), so `CameraDetector` spreads each frame's rolling median over the cores; after a cancelled or failed pass the null-condition thread is awaited before the pool closes. The token reaches the screening and detection loops, the Siril batch (`PreparationProcess` stops and joins the Siril process tree), the null-condition thread (which opens the same scope and is interrupted if the pass ends early) and the sensitivity threads. `TransientLivePictures` answers the live view's request about every three seconds with a picture drawn on the background picture thread: a decoded or screened frame reduced to 420 px, the detection frame with the events the detector returned since the last picture outlined (`DetectionView` keeps only frames the detector still holds), Auto-Tune's sample re-run frames, and a full-scale cut-out of one injected object per sensitivity pass ringed green (found), amber (another kind or merged) or red (missed); `TransientReportWriter` offers each event's cut-out as it saves it. Frame pictures use the full frame's stretch levels, as the report's event map does. Without a live view, as on the command line, no picture is made.
2. **Inventory/RAW:** `TransientInventory` orders frames by EXIF and leaves out `excludedFileNames`, listing them with a reason in `skippedFiles`; if a RAW decoder is configured, `TransientRawSupport` converts private copies in batches and fills the half-size mono cache; failed RAW frames are skipped with reasons. Mixed header sizes or types are reported before conversion with a largest-set suggestion: the window may exclude the other sets and run on the largest, while the service refuses them; mixed decoded sets are refused after conversion. Excluded areas and mixed sets are checked on the exact decoded sizes (RAW header sizes are approximate for estimates and the dialog pre-check).
3. **Screening:** `CameraScreening` produces conditions, segments, masks, star shape and motion model; `TransientConditions.withNightFlags` adds night-baseline flags.
4. **Detection + null pass:** `CameraDetector` produces main events; a concurrent `CameraDetector` on the negated residual (via `ResidualListener` and a bounded queue, skipping already-poor frames) produces null events; `TransientConditions` sets `NULL_RATE_HIGH` over whole windows, and `TransientSuggestedAreas` computes suggestion boxes that are never applied by themselves.
5. **Auto-Tune/sensitivity:** `FixedCameraAutoTune.tuneFromNight` (or `tune` in a screen-only run) chooses and verifies thresholds, optionally runs the isolated random injection measurement, and `filterEvents` applies the chosen thresholds. With Auto-Tune off and sensitivity on, `measureSensitivityFixed` selects clean blocks and measures at fixed thresholds. Sensitivity block memory is admitted against live heap (GC retry once, trim blocks, or skip with note).
6. **Report/cleanup:** `TransientReportWriter` writes HTML/JSON/images/suggestions; `TransientsService` deletes `raw_cache` in a finally block. On success the GUI prompts to open the report; on cancel/failure `FixedCameraOutputCleanup` removes only the created timestamped folder and reopens the dialog.

## 6. Main Data Contracts

### Input metadata

`FitsFileInformation` is SpacePixels' per-file metadata record. It carries:

- file path and display name
- image format and color-space facts
- dimensions and bit-depth facts
- observation timestamp and diagnostics
- exposure duration
- location and solved state metadata

This is the bridge between FITS import, GUI table display, JTransient `ImageFrame` construction, WCS/report logic, and API results.

### Detection configuration

JTransient `DetectionConfig` is the engine configuration contract.

SpacePixels wraps it in `SpacePixelsDetectionProfile` to add:

- `autoTuneMaxCandidateFrames`
- `variableStarMaxCandidateCards` and `variableStarSortOrder` (report presentation, not detection gates)

Visualization preferences are separate and must not be treated as detection inputs.

### Pipeline result

JTransient `PipelineResult` is the raw detection result contract.

SpacePixels uses it for:

- report generation
- detection-count safety summaries
- API return values
- iterative pass summaries

SpacePixels should not reinterpret `PipelineResult` by duplicating engine logic. It should aggregate, render, and expose it.

### Effective config

Pipeline runs return or export the effective config actually used. This may differ from the base config because:

- Auto-Tune may produce an optimized clone.
- SpacePixels may apply runtime-safe adjustments before engine execution.

## 7. Persistence and Outputs

User-level JSON files under `user.home`:

- `spacepixels_app.json`
  - ASTAP and Siril paths and observer/astrometry metadata
  - the Astrometry.net account: anonymous (JPlateSolve's guest key) or the observer's own API key, stored in plain text and kept while Anonymous is chosen
- `spacepixels_detection_profile.json`
  - JTransient `DetectionConfig`, `autoTuneMaxCandidateFrames` and variable-star card presentation options
- `spacepixels_jtransient.json`
  - legacy detection-profile filename read for compatibility
- `spacepixels_visualization.json`
  - report and visualization preferences
- `spacepixels_appearance.json`
  - desktop theme, interface scale and optional custom style file

Generated working directories:

- observing-session preparation run folders, with `aligned/`, optional `reference/`, logs and a manifest
- XISF conversion output
- decompressed FITS output
- prepared mono-16 FITS output for API auto-preparation
- 32-bit-to-16-bit conversion output
- mono conversion output
- stretch output

Detection report output:

- `detections_YYYYMMDD_HHMMSS/detection_report.html`
- image and GIF assets beside the report
- effective settings in `detection_config.json`, stable finding data in `report-data.json` and CSV exports
- session catalogue/correction files (`sky_catalogue.json`, `plate_correction.json`) and the asteroid and comet predictions (`solar_system.json`, used by the viewers and report comparisons) in the imported dataset folder, guarded by field and plate-solution identity; a GUI run takes them from the session when it is admitted (`SkySnapshot`), a headless run reads them once at its start
- the excluded areas (`excluded_areas.json`, rectangles drawn in Preview Frame that detection leaves out of every frame) in the same folder, guarded by frame size; the session owns them (`ProcessingSession.setExcludedAreas`), a run captures them with the other session data (`ReportRunContext.excludedAreas`) and passes them to `JTransientEngine.runPipeline`; quality control, Auto-Tune (`ExcludedAreas.forRun`, the same rule as a run; the saved run records them), the star-mask stack (its cache key names them) and Manual Transient Inspection capture them at admission, and Preview Frame reads them for each frame it prepares. Some areas may be derived from the frames' data-quality masks (`DataQualityAreas`, saved with `"source": "data-quality masks"`; `ExcludedAreas.withDerived` replaces only those). The window's import (`FitsImportTask`) and the API's `run` derive them after reading the frames and before the session's metadata is loaded, once per session: masks in a `dq_masks` folder up to three levels above are matched by `EXPNUM`/`DETPOS` and placed through the registration Siril preparation recorded (`preparation.json` `frames[].sourceToAligned`, read from Siril's sequence file by `SirilRegistration`) or else through each mask's WCS and the session's (corrected) plate solution. The chip-edge band plus 8 px and the saturated values (Community Pipeline codes 3 and 4) widened by the frames' FWHM are joined over the frames and turned into four edge strips and merged bounding boxes
- iterative root directory containing per-pass report directories, `index.html`, versioned `run-data.json`, per-pass `<count>_inputs.json` and optional `auto_tune.txt`; manifests use filenames rather than private absolute paths and do not store observing-site coordinates

Replacing files:

- The settings files, the session files, report text files, plate-solved frames and the converted FITS copies are written through `util.StagedFile`. (Report images, which go into a new folder per run, and plate-solver downloads are written directly.) The new contents are written to a temporary file in the same folder (`.<name>.<number>.tmp`) and moved over the target in one step only once complete. The previous file is never deleted first, and a failed write or move removes the temporary file and leaves the previous file as it was.
- Without an atomic move (not expected for a file in the same folder), the previous file is renamed aside and put back if the new one cannot take its place.
- Save on the detection settings tab writes both settings files completely before replacing either. The two files are independent, so if the second replacement fails the new profile stays saved; the error names the file that was not saved, and the tab keeps showing unsaved changes.

## 8. Threading and Progress Model

Desktop:

- **Every long job** runs under `JobCoordinator`:
  - admission and locking happen on the EDT before the worker starts;
  - progress and the single outcome come back on the EDT.
- **Previews:** the frame viewers and the Image Stretch previews render on `SwingWorker`s; the newest request wins.
- **Sky catalogue:** the fetch and the plate-solution check run on their own thread. Their results are dropped when another session has been imported meanwhile.
- **Asteroids and comets:** the JPL fetch runs on its own thread, owned by the session like the catalogue's, with the same guards.
- **One application I/O queue:** the window owns `session.ApplicationStorage`, whose single worker serializes application-default saves, detection-profile/visualization saves, migration, window placement, session metadata writes and import metadata reads. A reimport reads after earlier accepted writes. Closing stops admission immediately; accepted work drains off the EDT with the existing timeout/retry dialog before exit. Settings failures are tracked by target and cleared only by a successful retry of that target. Session write failures retain the existing warning at shutdown, even after a later successful write.
- **Session metadata:** import prepares saved catalogue/correction/Auto-Tune data before EDT handover, retaining field and frame guards. `ProcessingSession` owns save-completion lifetime using its existing closed flag; it logs/records failures and delivers completion on the UI executor only while open, including completions queued before close. `SkyCatalogueModel` receives its correction writer from that owner; catalogue and Auto-Tune callers use the owner's save methods. There is no separate `SessionPersistence` lifecycle. A correction switch takes effect immediately and a GUI run captures the in-memory catalogue/correction at admission without waiting for saves. Failed edits remain in use for the session with a visible unsaved explanation. Replacing the session suppresses callbacks but does not discard its queued writes.
- **Application preferences:** UI handlers capture snapshots before submission to the same queue; only successful EDT completion updates the corresponding saved baseline. Editing during a write does not change its contents or become falsely marked saved. Failures preserve edits and partial-write explanations. A slow session write can delay a settings save and vice versa, while the window remains responsive. Initial preference/profile reads remain in startup initialization. File formats and names are unchanged.
- **ASTAP checks:** `AstapInstallationCheck` performs executable/directory inspection and the Browse selection's help launch off the EDT. It permits one active check and only the newest pending request; obsolete completions cannot replace a newer selection, and closure cancels/detaches the UI callback. It does not start a foreground detection job or lock the workspace.

Headless/API:

- progress is reported through `SpacePixelsProgressListener`
- pipeline progress is scaled across preparation, Auto-Tune, engine execution, and report export phases, and only moves forward

Progress ranges:

- JTransient `runPipeline(...)` reports 0-100%: extraction up to 40%, frame rejection 42%, master stack 45-49%, track linking 50-90%, common-motion filtering and optional residual analysis 92%, photometry 93-99%
- the standard pipeline shows frame loading at 0-20% and the engine at 20-100% of the detection run; the GUI shows the detection run as 0-90% and report export as 90-99%, then 100% when done
- the report reports each step and each item of its slow steps (`ReportProgress`: tracks and anomalies, unclassified-transient cutouts, likely-artifact cards); the shares follow the time each step took on a 33-frame 61-megapixel session
- the API shows input preparation up to 15%, Auto-Tune 15-35%, the detection run up to 90% and report export 90-100%
- the iterative pipeline reserves 0-10% for preparation and, when requested, 10-30% for one-time tuning; the passes share the remaining progress range and use the ordinary detection/export progress internally

JTransient:

- the engine performs parallel extraction internally
- SpacePixels treats engine lifecycle as run/shutdown scoped per pipeline pass

## 9. Design Constraints

- Keep `eu.startales.spacepixels.api` small and stable.
- Treat non-API packages as internal implementation details.
- Keep JTransient algorithm details in JTransient; do not fork detector behavior into SpacePixels.
- Keep report generation as rendering and aggregation over `PipelineResult`.
- Add backend capabilities as focused services with explicit owners; do not reintroduce a forwarding facade.
- Keep detection config and visualization preferences separate.
- Keep GUI-only prompting out of headless/API paths.
- Keep `jobs` and `tasks` free of Swing and the `gui` package; `DependencyRulesTest` checks this.
- Replace files through `StagedFile`; never delete a user's file before its replacement is complete.
- Start every GUI run and save from `DetectionConfigurationPanel.checkedSettings(...)`; never hand a task the panel's live `DetectionConfig`.
- Keep Auto-Tune configuration and diagnostics scoped to each operation; do not introduce shared mutable tuning defaults. The current runner uses the calibrated tuner without mutating a global sample-size setting.

## 10. Current Design Debt and Refactor Boundaries

Accepted current debt:

- `DetectionConfigurationPanel` and `MainApplicationPanel` still combine Swing view logic and workflow control.

The iterative index is owned by `IterativeDetectionIndex`; map pictures and text formatting live in `ReportMaps` and `ReportFormat`.

Preferred refactor direction:

- extract behavior into focused services first
- avoid changing user workflows while moving internals
- preserve `SpacePixelsPipelineApi` request/result semantics
- preserve report output shape unless the change is explicitly user-facing
- update `MANUAL.md`, `API.md`, and this document when architectural behavior changes

Use this document for:

- stable facade inventory
- subsystem ownership
- runtime flow reference
- integration boundaries

Use [DESIGN-IMPROVEMENTS.md](DESIGN-IMPROVEMENTS.md) for pending design and refactoring work, with its priorities and order, and [FEATURE-REQUESTS.md](FEATURE-REQUESTS.md) for pending functionality.

## 11. Implementation notes by area

Detail on single features and classes, by area. The [developer guide](DEVELOPER.md) keeps the rules, the patterns and the flows a change must respect; these notes record how the individual parts currently work.

### Follow-up planning and linked visits

`FollowUpPlanner` owns the shared pointing cursor and `RecoveryPlanner` owns the independently editable plan start and cadence. The plan table and its file writers consume the same prediction rows. The selected row supplies the exposure and mosaic details and the default instant for a one-time export.

`SessionSearchPanel` reads prepared FITS and optional report evidence on its search worker. When a report is selected, `TargetedSearch` uses that report's ordered input frame list. It can reuse WCS from the prepared session. `SessionReportEvidence` borrows the astrometric reduction from `NightLinks.open`. It shares `RecoveryTrackMatch` with the ordinary link dialog. Report matches are suggestions and saved catalogue results give context. Keeping a targeted recovery retains its separate export checks: the known objects near the find and the MPC's Isolated Tracklet File (`ItfPlaceCheck`, kept in the recovery report and in each visit of a linked object's file). `RecoveryReport.exportBlock` decides from them, and `LinkedExport.checkWarnings` words what was not checked, for the window's file and the command line's alike.

The report window keeps the selected measurements submitted to each fit, including the other visits. The planner's latest time comes from that set. `NightLinks` persists reciprocal report/object references. Removing a visit resolves the group first and reconnects only surviving parts that would otherwise be detached. The write restores files already changed when a later write fails. The window refits after link edits and refreshes the planner from the resulting fit. The planner withholds the prediction when a refit is required. `SavedOrbits` keeps each object's last fit beside the report (`orbits.json`) with a fingerprint of the observations and sites it used; the window shows it again only while a new fit would use the same ones. `PlannerSetup` lists the planner's sites (the saved sites of Astrometry Config, this report's and the linked nights' sites merged by place) and camera fields (this report's and the linked nights' from their plate solutions), picks the opening ones and decides what is kept: a saved site other than the one in use, or a typed site or field, in the application settings (`followUpSite`, `followUpCamera`) for every object. The planning site never enters the fit, which uses each night's own site. `RecoveryTrackMatch` ranks candidate tracks by agreement and then by their distance in standard deviations of the 3σ ellipse; several agreeing tracks are reported as ambiguous. Pointing exports list every mosaic field (`RecoveryEphemeris.EXPORT_PANELS_PER_SIDE`), and `FollowUpForecast.singleFieldReach` gives the planner's last single-field night.

### Input, preparation and plate solving

`FitsInput` owns discovery, image-HDU selection, format/readiness inspection and sequence validation. Its `Input` facts come from one inspection per file, on the importer's optional owned executor. Strict headless loading checks readiness before cohort consistency; interactive import preserves its sequence checks before conversion offers. `FitsPreparation` writes prepared copies through `FitsPixelConverter`; `XisfImageConverter` remains separate. These are static helpers; `FitsImportService` and `FitsBatchService` retain their instance-owned work.

`ImageScaling` owns one sequence-wide linear scaling policy for ordinary FITS conversion, Siril preparation and XISF import. Format readers supply physical samples and their storage type; the scan decides once per sequence whether floating-point samples are `[0,1]` values or ADU (every floating-point frame's median above the headroom). `FitsPixelConverter` owns decoding, registration-fill preservation, RGB reduction and 16-bit quantization. Out-of-headroom samples require an explicit clipping or full-range decision; headless callers reject them by default. `PreparedSequenceWriter` owns source association, metadata and publication. Registration exclusions are recorded without shifting remaining source identities. `RunDirectories` gives reports and preparation runs the same dated, collision-safe naming.

`PlateSolveService` edits the selected physical image header in a staged copy, including a tile-compressed image extension. It preserves every other stored byte, verifies all extensions and the saved logical image metadata, then publishes. It refuses whole-file compressed streams until decompressed.

`WcsCoordinateTransformer` reads TAN, TAN-SIP and TPV. TPV applies the PV polynomial through degree seven, including radial terms, after the linear pixel-to-plane transform and inverts it iteratively for sky-to-pixel coordinates. Nominal header export preserves the projection and coefficients. `FitsFileInformation.isWcsSolved()` uses the same transformer acceptance as coordinate consumers, so incomplete or unsupported headers are not shown as solved.

Siril preparation removes the original WCS but `PlateSolveHints` retains its image-centre RA/Dec, local geometric-mean pixel scale and a registration search margin in `SPHRA`, `SPHDEC`, `SPHSCALE`, `SPHRAD`. A retained solved input supplies fallback hints to unsolved exposures in the overlapping registered sequence. These cards never establish solved status. `PlateSolveService` reads them on its worker and supplies immutable JPlateSolve `SolveHints` to either backend; absent or invalid hints preserve blind behavior. Import offers one Siril realignment attempt when sampled misalignment is found in at least three single-plane frames and the admitted CLI path resolves. It uses the existing private-copy preparation recipe, redirects import to completed output, and rechecks quality before session replacement; it does not claim to fix calibration defects. Raw colour frames are prepared as colour, with the files' pattern and the row order from the files or the camera's Seestar preset; without either, the offer is not made.

`FrameCalibrationInspector` reads the first/middle/last frame without changing pixels. Its sharp-spike criterion (above sky + 10 sigma, four-neighbour excess sum below 0.25 of the peak) warns at at least 5 spikes/MP and 30 spikes in a sample. Alignment is measured for every pair of samples: the 32 brightest reference stars of one frame (no bad columns or flat saturated cores) are looked for among up to 128 stars of the other, and half must agree on one displacement. Without that evidence the pair uses the two frames' own WCS. A sample with stars that no pair measured makes the result unchecked (`AlignmentEvidence.NONE`), which is not a warning; only import acts on it, with its own question.

Alignment uses spaced optical-peak centroids, requiring at least three matches and half of the smaller star set to support one translation above 2.5 pixels. Missing or dimmer stars do not become artificial offsets. Floating samples keep their physical noise scale; only known unsigned-integer samples use integer histogram bins. Pixel-row and matching checks observe `CancellationScope`; unreadable samples fail rather than returning a clean verdict.

Interactive import can decline before session replacement. Both desktop detection workflows supply `PreFlightSafetyPrompt` before tuning/passes; cancellation is the default, with an explicit override. Headless imports log warnings; the public API exposes warning-only or fail-fast policy. Benchmark tests require the explicit `spacepixels.testdata.root` property and never fall back to a machine-specific path.

### Jobs, controllers and the preparation window

Stretched-copy export is an explicit whole-dataset action in the modeless Image Stretch editor, sharing the normal command/job lock. Its confirmation captures the function/parameters and displays the frame count and destination before admission. Convert to Mono writes linear copies only. Successful colour import offers conversion, followed by the existing optional import of the mono output; these follow-ups check the session and shutdown state before starting another job.

**Observing-session preparation** opens in one application-owned `PreparationWindow`, launched by **Prepare Frames…** above ordinary import. Its panel captures the Siril recipe; `FramePreparationTask` uses the shared job slot and `FramePreparationService` works only on private input copies. Installation checks and input inspection run outside the EDT and discard stale completions; opening the window checks an already configured Siril path automatically. Live script output reaches a bounded progress-dialog log through guarded job detail callbacks, alongside elapsed time. The process owner waits for owned descendants on completion/cancellation; application shutdown also joins preparation cleanup. Successful products are independent of later import outcomes. The optional guarded import closes the preparation window and confirms the new dataset only after successful session installation; failures keep the window available. Pending follow-ups are suppressed after closure or a session change. See [Preparation implementation](docs/features/preparation-integrations.md) for the current contracts and metadata handling.

Camera presets are desktop shortcuts into the existing captured Bayer settings. Metadata remains the default. A camera model determines the file row order only for the Seestar presets, whose files name their pattern but never their row order; those presets keep the files' pattern and offsets. Advanced Bayer controls retain their values when collapsed.

`fits.BayerMosaic` is the one reader of the Bayer cards (`BAYERPAT`, `ROWORDER`, `XBAYROFF`, `YBAYROFF`, and the camera names in `CREATOR` and `INSTRUME`). A raw colour mosaic is one image plane whose header names a pattern (`NONE`, which some capture programs write for a monochrome camera, names none); a three-plane image never is one. Monochrome preparation (`FramePreparationService.validateSensor`) uses the same rule through `BayerMosaic.namesMosaic`. The reader serves the preparation inventory (`PreparationCohort.lightsBayer`), desktop import, the API refusal, and the Convert to Mono and Batch Stretch commands. After Inspect, the preparation window selects Colour (Bayer CFA) when every kept FITS light is a mosaic, and the Seestar preset its cards name. Values filled this way follow the next inspection; the observer's own choices are never replaced. The readiness summary shows each Bayer value with its source (the files, a preset, or Custom), and a warning when a choice overrides the files. It blocks Monochrome for mosaics, and a pattern taken from the files when FITS lights lack or disagree on it. `PreparationRequest.cameraPreset` names a preset that supplied choices; the prepared frames record the interpretation and its sources as `HISTORY` cards (`PreparationRequest.interpretationHistory`). The writer adds its `HISTORY` cards to the written header, because `FitsPixelConverter.createFitsFromData` copies only the first card of each key.

Preparation light-frame exposure validation shares ordinary import's exposure-group tolerance and checks the whole range. Calibration exposure checks remain strict; accepted measured variations do not rewrite the per-frame metadata.

The catalogue controller owns its progress timer and delivers model changes and status on the EDT. Delivery checks the request identity and the current session even after cancellation, replacement or shutdown. The session owns a non-blocking shutdown callback, with no dependency on the GUI; closing it cancels work, shuts down the executor, stops the timer and detaches the view. A catalogue completed before its correction remains available and saves independently of the fit outcome. Each fetch publishes its finished steps as they complete. The main window opens one modeless summary of those steps from a small indicator beside the Astrometry status; replacing the session closes that window.

Siril executable selections belong to `AppConfig` and its `copy()`, persisted through the existing application settings queue. Recipe, input-role, sensor/CFA and working-file retention selections are request values recorded in the local preparation manifest, not detection settings or Gradle properties. Working copies/intermediates are removed by default after owned processes stop, including on failure/cancellation; retaining them is an explicit request option. Final products and run records remain, and incomplete output is never automatically imported.

### Standalone quality control

Standalone frame QC runs as a cancellable `QualityControlTask` under Inspect. It captures all imported metadata, the detection profile and the session's excluded areas, then `QualityControlService` reads independent FITS handles through JTransient's two-pass quality-only loader. File attributes are checked across reads; no source files, detection products or settings are written. All quality policy remains in the engine. `ProcessingSession` owns the small immutable `QualityControlSnapshot`; the table maps original input identities and compares the captured profile/cohort before showing current verdicts. Settings changes make old readouts stale, and so do changes to the excluded areas: the snapshot's settings key names them (`QualityControlSnapshot.withExcludedAreas`), and the window recomputes its active key when they change. WCS-only descriptor replacement preserves them. Session/job guards admit only completed current-session results; cancellation/failure leaves the previous snapshot intact.

### Settings pages

`AppConfig.siteAltitude` stores an optional metre-valued default above the WGS84 ellipsoid. `DetectionRunOptions` captures altitude for ordinary and iterative runs; its original five-argument constructor remains available with an unset altitude. `ObservingSite` prefers valid FITS elevation cards, including `OBSGEO-H`, then the configured height, then 0 m. The settings editor validates finite decimal values, applies valid edits on the EDT, and includes altitude in Save, Revert and Fill Site from FITS Header. The two-line main fetch readout includes configured altitude in rounded metres and preserves its full value in the tooltip.

Named observing sites live in `AppConfig.observingSites` with the chosen name in `AppConfig.observingSite`. `ObservingSites` keeps the chosen site and the four fields in use (`observatoryCode`, `siteLat`, `siteLong`, `siteAltitude`) in step, so every other reader keeps reading those fields; `ApplicationSettings` calls `ObservingSites.ensure` on load, which turns a configuration from before named sites into one site called *My site* without changing the site in use. `SolarSystemQuery.observer` adds the site's name to the observer description saved in `solar_system.json`, and `FetchSettingsPanel` shows a *Saved:* line with the depths, site and fetch times of the session's sky catalogue and predictions, marked where the next fetch would go deeper or use another site.

`FetchSettingsPanel` presents the live Gaia G limit, solar-system V limit and configured site defaults beside the main fetch commands. `ConfigurationPanel` notifies it through the window's explicit EDT callback after valid edits or a refresh; no saved settings are reread. Its Edit settings link selects Astrometry Config. The two-line solar-system readout rounds coordinates for display and retains full values in its tooltip, which identifies them as defaults because the JPL observer resolver prefers FITS-header coordinates, then a compatible observatory code, then the configured site.

Variable-star numeric rows are limited to score threshold, minimum amplitude/frames/time span/persistence, maximum measured stars, minimum SNR and local comparison radius. The four linearity thresholds and six other candidate-gate thresholds have no GUI bindings; their engine fields, defaults, validation and profile keys remain unchanged. Hidden custom values survive unrelated edits, Save, Revert and reload; Load Defaults restores engine defaults. The hidden Limited amplitude floor is adjusted only through the explicit reviewed-consistency policy, preserving existing behavior.

`WrappingControlsPanel` uses `WrapLayout` and re-measures enclosing layouts after width changes, so wrapped viewer rows receive their full height. `WidthTrackingPanel` shares viewport-width tracking between settings, Astrometry, the workflow strip and the star-mask sidebar. It reveals focused descendants without changing focus ownership and detaches its focus listener when removed. The workflow scroll area reserves table space; the sidebar retains natural content height. The Auto-Tune table scrolls locally rather than imposing its full column width on the page.

Detailed settings rows share one `SettingsRowPanel.ControlColumn` per form. It fits the widest input/unit group and its natural Reset size, reserving that size even while Reset is hidden. Reset sits beside its input rather than at the far edge of the column. `SpinnerSlider.create` links a slider to its number model; `SettingsRowPanel.setAccessory` places it below the number field and fits it into the existing column width, so visualization sliders do not widen every category page. The navigator reserves the vertical scrollbar on detailed pages so viewport widths agree. The Overview retains its own layout. Measurements follow the active fonts and display scale on the EDT.

A form in a dialog groups its options in `SettingsGroup` titled rectangles, as `FixedCameraTransientsDialog` does: path rows whose field takes the width beside its buttons, and number rows with the standard field width, a unit and an optional slider. Groups stop growing at the width a path needs, and pairs of groups stack when the window is narrow. A slider may cover only the usual values of a wide range (`SpinnerSlider.create` with a low and a high value); the field keeps the whole range.

The Faint Movers page uses below-control accessories for units and estimates. Both speed controls display arcsec/min with a usable WCS; without WCS they use px/min, and without timing the minimum uses FWHM/session. Profiles retain canonical minimum FWHM displacement and maximum px/min. `FaintMoverRuntimeEstimate.importedSession` supplies metadata timing for the minimum conversion and resource estimate. The speed controls convert units with the star size the session's last run or restored report measured (`FaintMoverOverlay.starSizePixels`), or an explicitly assumed seeing width, so that no setting changes how another is stored; the speed preview and the estimates use the settings' `starFwhmPixels` first, when Auto-Tune has set it. With **Automatic fastest motion** (`DetectionConfig.faintMoverAutoMaxSpeed`) the page only previews the speed: JTransient chooses it during the run (motion limit of the compute path in use, memory, a timed sample against the time limit), the same for the window, `SpacePixelsCli` and the API, and the report states it from the telemetry (`StarWidthPresentation`). The window passes the settings unchanged; no SpacePixels code resolves the speed. The estimate gives a time for each search speed through `FaintMoverSearch.coarseSearchShape`, so the binning and frame-grouping rules stay in JTransient. The GUI minimum is two FWHM/session; context changes preserve saved values outside the displayed bounds for correction, and inactive controls do not block other settings. Converted controls retain exact canonical values when their rounded display has not changed; saved-value comparisons use the same context on the EDT. Reports derive final rates from engine telemetry and the captured WCS.

`StretchSamplePanel`, under Auto Stretch Black and White Sigma on the Report Visualization page, shows up to three crops stretched with the two values and the share of each drawn black and white. Its crops come from the session's last run (`TrackOverlay`, a frame shared by tracks where it can) or, before a run, from tiles of the middle frame without registration fill (quiet sky, the most stars that stand out from their surroundings, the most pixels at the 99.99th percentile). A worker reads them once per session and run, only while the page is on screen; the window tells the panel when a run's tracks arrive (`lastRunChanged`). Its two settings have sliders (`SpinnerSlider`, one notch per step of the spinner): dragging sets the value as it moves, and a number typed into the field moves the slider and the preview before it is committed. A change of the values re-stretches the crops on the EDT. The preview hides with its two rows when a search or the unsaved-changes filter hides them.

### Viewers, live view and appearance

The experimental faint-mover search has its own typed definitions in `FaintMoversSettings`. The settings page converts speed units using image WCS and displays minutes while keeping the engine/profile values in px/min and seconds. `FaintMoverRuntimeEstimate` uses metadata and the settings' or last run's star size; it does not decide which frames the engine searches or the speed it searches to. **Search speed** is an integer engine field shown as a list of labelled choices (`addTypedChoice`): the list holds the stored values and a renderer shows their names. Auto-Tune retains these controls.

`DetectionOverlays` includes a detached `FaintMoverOverlay`: primitive fitted path values and full file identities with exposure midpoints, without cutouts or image buffers. JTransient's `searchedFrameIndices` are original input sequence indices; overlays and report blinks must use those identities, never infer the search session again or renumber kept frames. Preview Frame and Blink offer an independent visibility switch. Session/job identity checks govern delivery like the existing track layer.

Auto-Tune shares the detection progress dialog's live view, including the saved Hide/Show preference and the strict three-second picture gate. `AutoTuneTask` opens `RunPreviewScope`; candidate scoring/loading offer already-read frames. `AutoTunerRunner` installs `AutoTuneLiveView` only when a sink exists, also before iterative passes. JTransient's optional `AutoTuneObserver` supplies lazily requested, read-only borrowed images, masks and annotations during registration, reference preparation and the trial search. SpacePixels synchronously renders a detached thumbnail on the job or joined engine worker, never the EDT; regional pictures copy only a central 384-pixel detail. No borrowed buffers reach the UI or survive a callback, and there is no extra rendering queue or repeating slideshow. Callbacks reuse extracted sources and masks without changing calibration counters or selection. Phase changes discard pending pictures without bypassing the clock. Hidden and headless runs make no pictures; preview failures do not fail calibration.

Desktop appearance is owned by `gui.AppearanceSettings`, `AppearanceTheme` and `AppearancePanel`, independently of engine, application and report settings. `main` reads the checked `spacepixels_appearance.json` and optional UTF-8 FlatLaf properties file before entering the EDT. The EDT installs an instance-owned FlatLaf definition and the saved zoom factor before constructing any windows. The Appearance tab is available without a session; Save captures its controls and uses `ApplicationStorage` under the Appearance target, with `StagedFile` replacement. Changes apply after restart, so existing windows never keep a mixture of old and new fonts or colours. Restore Defaults changes only the form until Save. Unreadable overrides preserve the selected built-in theme and size; malformed preferences use defaults with a warning and are not automatically rewritten. Essential invalid custom UI defaults fall back to the built-in theme.

`UiStyle` supplies body/heading typography, readable help/link colours and a separate foreground for the permanently dark image canvas. Enabled explanatory text uses the help colour instead of the disabled-control colour. Image-viewer annotations, histogram text and chart axes follow the base font; their note backdrops use font metrics. The distributed `config/appearance-example.properties` shows optional overrides. Appearance changes remain in the desktop source set.

After a successful appearance save, the user can choose Restart now or Later. `ApplicationWindow` owns the restart request and timer: existing work finishes, new job admissions pause, and a worker prepares `ApplicationRestart` before session shutdown. Preparation failure keeps the current window usable. Shutdown drains `ApplicationStorage` before committing the helper. The small helper JVM waits for the old process to exit before launching the same runtime, JVM options, classpath, home, arguments and working directory, avoiding overlapping application heaps. An uncommitted helper never relaunches the application.

`WindowSizing` installs per-window minimum sizes from logical baselines and measured content, including wrapped controls and current font metrics. It bounds those limits and initial placement to the usable monitor. Viewer toolbars and long dialog forms retain scroll access if enlarged controls exceed the available display; `WidthTrackingPanel` reveals focused controls on Tab. Standard file choosers use the same protected dialog sizing. The Appearance editors use their native preferred widths.

`StretchEditorWindow` hosts the one shared `StretchPanel` outside the main tabs, reusing the window from Main or viewer links. Its independent frame cursor leaves the Main selection unchanged. `StretchHistogram` renders both the original linear and stretched 16-bit histograms and statistics (excluding registration fill) in `StretchPanel` and `StretchControls`. Closing the editor releases previews; the viewer registry disposes it on a session change or shutdown.

`TransientInspectionDetector` owns that window's cache, keyed by the kept frame and a serialized snapshot of the complete `DetectionConfig`. Each cache miss creates and closes its own engine on the preparation worker. Closing the window clears the cache without waiting for computation or closing a running engine; the cancelled worker finishes its engine cleanup. Cache locks cover only lookups and updates, and a late result cannot repopulate a closed cache. Re-detection borrows the original star mask, including its original jitter footprint.

`FitsImportTask` also reads the newest compatible completed report through `SavedReportOverlays` on its worker, including compatible iterative passes. The result carries detached `DetectionOverlays`; `ApplicationWindow` installs them into the new session before opening viewers. New exports include ordered portable frame identities, measured finding positions and captured variable hover text. Older exports use explicit reference markers where measured geometry is missing; malformed/incompatible reports do not reject images, and cancellation propagates. `FindingOverlay` adds the other report categories beside tracks, variables and fitted movers; available layers start visible. No imported overlay retains image buffers or reruns detection. The main Astrometry Apply checkbox uses the same `SkyCatalogueModel.setCorrectionEnabled` path and listeners as viewer correction controls.

Faint-mover report review pixels have separate ownership: JTransient copies bounded residual/support evidence from resident search tiles; SpacePixels never reconstructs the scientific residual model. `FaintMoverPresentation` projects finite, buffer-free summary/sample metadata from the captured run. Its cutouts take the engine's shape: one fixed rectangle, or, for a path too long for it, a square per frame that follows the path (the engine's own squares when its residuals are available, so source and residual stay aligned). `FaintMoverReviewWriter` exports bounded native source intensities and engine residuals in little-endian binary/base64 classic-script assets, loaded lazily by `faint-mover-review.js` so `file://` reports need no fetch or server. The browser shares the report animation clock and applies common display levels per candidate. No report review buffer is added to the desktop session or fitted-path overlays.

`BlinkGifExport` owns region selection and one streamed GIF worker. Admission captures the included frame order, playback speed, stretch, viewport and overlay state. An independent `FrameView` paints each selected device-pixel crop on the EDT; the worker computes stretch tables and encodes one frame at a time. Closing or reloading cancels its staged output, and session identity guards later UI updates. The selection layer does not change ordinary pan gestures or appear in the export.

### Report details

Night & Equipment optics tooltips describe measured local grid-cell values. Their captions distinguish the largest available local distortion from shared stretch, the average outer-field radial/tangential stretch, and the fitted centre offset and radial coma component. Coma percentages use the same session reference star size in the maps and summaries. A weak or statistically unresolved fitted pattern does not imply locally round or symmetric stars. These are presentation summaries over unchanged `NightEquipment` measurements.

`FindingCategory.FAINT_MOVER` supplies the FM identity, inclusion, summary, colour and map contract. `FaintMoverPresentation` projects engine candidates into finite report evidence and fitted positions; optional unavailable values are omitted from JSON and have availability flags where needed. `FaintMoverSectionWriter` streams source-frame crops with shared display levels and writes score-unit cutouts and CSV. Fits are never represented as per-frame detections. `ReportRunContext` validates the saved solar-system prediction field and detaches its mutable lists at admission. Catalogue comparisons use the captured WCS, position within two FWHM and mean motion within 0.1 px/min over the searched interval, retaining ambiguity and the fetch limit. They never enter the engine inputs.

FM cards use the ordinary moving-track identification builder at their fitted reference position and epoch, with independent lookup slots and sidecars. The saved comparison names link to JPL object details without confirming identity. Faint-mover review starts at Fit (the original panel-filling scale); Native pixels maps each source, residual and score pixel to one CSS pixel. The review asset records the score-cutout dimensions separately from the source crop.

Full-field SVG and PNG annotations use `ReportMaps.ANNOTATION_OPACITY`; backgrounds retain their original intensity mapping. Variable-candidate maps use the same opacity and smaller labels. `KnownSolarSystemReport` limits the HTML field inventory to bodies with at least one in-field exposure midpoint, but retains every body and all comparison evidence in JSON and the clock review. See the [report review investigation](docs/research/2026-11-05-report-review.md) for the motivating field-border discrepancy.

Windows report path checks are advisory and independent of the registry's long-path setting. Desktop detection estimates the full asset path before admission, including iterative pass directories, and allows cancellation. Export counts actual written picture and other file paths at or above 260 characters and adds a notice near the top of the completed HTML. Completion also explains that moving the complete report folder to a shorter path preserves its relative asset links. These checks do not apply on other operating systems and never change scientific results or output naming.

Moving-object clean Wide downloads crop twice the narrow source field, with a minimum of 400 source pixels per side when available and dimensions bounded by the input frame. The complete field is then scaled proportionally to at most 1000 output pixels per side. This separates sky coverage from output resolution, so the size limit cannot crop the ends of a long track. Narrow downloads and the annotated animations keep their existing geometry.

Variable-star brightest/faintest cutouts use each crop's median as its local sky, with one shared span from the brightest crop's maximum minus its sky. A frame's `PhotometryFrameStat.skyMedian` summarizes the field; local gradients can leave unequal cutout backgrounds when that field-wide statistic is used directly. The faintest crop's sky-subtracted signal is multiplied by `10^(0.4 * (Z_faint - Z_bright))`, using the ensemble magnitude zero points, before the existing square-root display curve. Nonfinite zero points leave the flux scale unchanged and the caption says the correction is unavailable. This is display-only: source pixels, photometry, light curves, CSVs and findings are not modified.

Streak-track satellite comparisons capture the export's own `StreakTrackObservation` in the JSON and HTML. The proxy discovers over actual exposures, follows NORAD identities, compares finite spherical exposure paths and saves the observations, raw provider responses and measured evidence together. Cache identity includes the complete observation snapshot. Network cancellation, coverage and sampling limits remain distinct from a successful empty search. Comparisons report numeric evidence and coordinate/timing assumptions, without changing engine classification or assigning an identity probability. See [Satellite motion comparison](docs/features/satellite-motion-comparison.md).

The direct Stellarium command sequence has one 10-second deadline and shares an abort signal across its requests. A timeout aborts outstanding work and prevents later commands from being sent; the button is restored even if the transport settles late. Opaque responses are reported as sent but unconfirmed, not as a completed slew. Readable replies must have a successful HTTP status and the `ok` command acknowledgement before the report confirms acceptance.

`ReportTrackMotion` copies actual centroids and exposure midpoints for report comparisons; ambiguous frame identities, clocks and unavailable exposure lengths disable comparison. `RescueTrackAssociations` links separate rescue frames to the measured ordinary track by interpolation inside its supported span, with positional/displacement evidence and all plausible associations retained. `KnownSolarSystemReport` captures the admitted saved predictions, sampled path coverage and multi-frame position/rate comparisons. Its empirical pixel floor is labelled separately from supplied ephemeris 3-sigma RSS; it is not a complete uncertainty model. The common-clock diagnostic requires independent, unambiguous comparisons and rechecks shifted positions within saved samples. Both models are additive in report JSON and leave scientific products and identities untouched.

`KnownSolarSystemReport` builds JPL SBDB information links from captured object designations and supplies nominal-time possible-identification notes to ordinary track cards. Numeric evidence is expandable in the inventory table; every competing association stays visible. Supplied ephemeris uncertainty at least as large as the frame diagonal is explicitly non-discriminating: the inventory retains its maximum sampled scale and disables ordinary-track/clock comparisons instead of allowing a huge error radius to match unrelated tracks. Trial-time-only comparisons never label a nominal track identity. No catalogue value enters engine detection.

Horizons requests retain the current sampling cadence over the observing span plus fourteen hours on each side for clock review. Discovery and the final field-crossing check retain their original ten-minute motion margin, preventing the extended cache from changing the field selection. Query span, depth and cache compatibility retain their previous meanings; old caches still load, but can lack the extended clock coverage. Straight-line fallbacks do not invent ephemeris uncertainty.

Faint-search work notices are throttled across joined tile workers; `LiveSnapshot` carries only active-tile corners and trial-path endpoints after the shared observer gate accepts a picture. `LiveFindings` coalesces these snapshots on its existing worker, copies at most a 544-pixel-square source crop, and guards delivery with the phase identity. No residual replay, score image or new session image cache is needed. Overall engine progress stays in its faint-search share while messages expose phase-local estimated work and completed tiles; skipped, complete and time-limited outcomes remain distinct.

OpenCL acceleration for the faint-mover coarse pass stays isolated inside JTransient (`gpu` behind `compute`); `DependencyRulesTest` verifies SpacePixels never imports `org.jocl.*` directly. `AppConfig` persists `gpuMode` (`AUTO`, `GPU`, `CPU`) and `gpuDeviceId`; `DetectionRunOptions` captures them for desktop and `--gpu` CLI runs while headless defaults stay deterministic `CPU`. `ComputeOptionsMapper` maps them to JTransient `ComputeOptions` using `user.home/spacepixels_opencl_cache`. `ConfigurationPanel` probes OpenCL devices and runs **Test GPU** off the EDT via `GpuDiagnostics` `SwingWorker`s, preserves unavailable saved device IDs, and notifies `DetectionConfigurationPanel` so `FaintMoverRuntimeEstimate` applies active GPU motion limits (`400,000`), shared `faintMoverMaxSeconds`, and cached speedups. `FaintMoverSectionWriter` and `FaintMoverPresentation` expose compute path, device/driver, self-test, fallback tile counts, limits, and phase timings cleanly without non-finite JSON numbers.
