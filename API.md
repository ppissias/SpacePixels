# SpacePixels Java API

This guide describes the supported SpacePixels Java API. Consult [release notes](RELEASE_NOTES.md) when upgrading an existing integration. The supported API runs the standard pipeline synchronously in another JVM application; it does not expose the desktop UI, iterative detection or the Siril calibration/registration workflow.


[Dependency](#dependency) · [First example](#example-basic-pipeline-run-with-report-export) · [Input preparation](#input-preparation-modes) · [Results](#result-object-overview) · [Errors](#error-handling)

## Dependency

Choose a version that has actually been published to Maven Central; a desktop release or local build does not establish Maven availability. Use the JTransient and JPlateSolve dependencies declared by the selected SpacePixels artifact; do not replace them with arbitrary older JARs. Add Maven Central to your repositories and replace `<version>` with the published SpacePixels version:

```groovy
repositories { mavenCentral() }
dependencies {
    implementation 'eu.startales.spacepixels:spacepixels:<version>'
}
```

`spacepixels` is the only Maven publication: the public API plus the headless configuration, session, FITS/preparation, processing, catalogue and reporting implementation/resources it needs. It also includes the `SpacePixelsCli` and `ArtificialStarInjector` command-line entrypoints, usable with a dependency-resolved Java classpath. Matching sources and Javadocs cover the same headless code. It contains no SpacePixels GUI, jobs/tasks, GUI icons or FlatLaf dependency.

JTransient is an `api` dependency because its configuration and result types appear in the supported API. FITS, Gson and JPlateSolve are `implementation` dependencies: consumers receive them transitively at runtime, but they are not exposed on the compile classpath. The supported detection API does not expose plate-solver types.

The desktop application is built separately by `run`/`installDist`, using an unpublished desktop companion JAR and GUI-only dependencies. A Maven API JAR is not a standalone desktop application or a shaded dependency bundle. Headless AWT image/report rendering still requires the JDK's `java.desktop` module; run servers with `-Djava.awt.headless=true` rather than removing that module. Java 21 is the compilation baseline.

`gradlew.bat apiConsumerTest` compiles and runs a separate Java project against the packaged API and dependency JARs. It exercises preparation, detection, Auto-Tune, report generation and the command-line tools, and checks that report resources and transitive dependencies are included without GUI dependencies. See [PUBLISHING.md](PUBLISHING.md) for publishing and packaging checks.

## What the API does

The API runs the standard SpacePixels detection pipeline on a directory of aligned FITS files, or an XISF-only directory when input preparation is enabled, and returns:

- the original and prepared input directories
- validated FITS metadata
- the base and effective detection configuration
- optional Auto-Tune telemetry
- the raw JTransient `PipelineResult`; its `tooFewFrames` is true when quality control kept fewer than three frames and the engine stopped there
- optional HTML report/export paths

When `generateReport(true)` is enabled, SpacePixels writes the report into a new
`detections_<timestamp>` directory under the directory that was actually processed.
That means:

- with `FAIL_IF_NOT_READY`, the report is written next to the original input files
- with `AUTO_PREPARE_TO_16BIT_MONO`, the report is written under the prepared working directory if input preparation created one

Library consumers should use `getExportDirectory()` and `getReportFile()` rather than guessing the output path.

`reportDataOnly(true)` writes only `report-data.json` and `detection_config.json` into that directory, without the HTML page, pictures, animations, light curves, enhanced stack or CSV files; `getReportFile()` then returns `report-data.json`. The data file is the same one the full report writes. It is meant for measuring detection changes quickly.

Inside the export directory, `detection_report.html`, `report.css`, `report.js`, `report-custom.css`, `report-data.json` and `detection_config.json` are at the top. Pictures are in subfolders: `field`, `diagnostics`, `unclassified_frames` and one folder per finding category (`moving_targets`, `streak_tracks`, `single_streaks`, `anomalies`, `slow_movers`, `local_rescue`, `local_activity`, `variable_stars`, `camera_fixed`, `common_motion`), each created only when it receives a file. The photometry CSV files (`photometry_stars.csv`, `photometry_lightcurves.csv`, `photometry_frames.csv`) are in `variable_stars`; reports before this version wrote them at the top. Unless `VisualizationSettings.withEnhancedStack(false)` is set, the report also writes the enhanced stack of the kept frames as `enhanced_stack/enhanced_stack.fits`: a 32-bit floating-point image in the frames' ADU, NaN where no frame has data, with a new header (target and instrument cards, start and end, `NCOMBINE`, `EXPTOTAL`, the plate solution as read, no observing site). It needs about 4 bytes of disk per pixel. The report's pictures of the whole field show it; `PipelineResult.masterStackData` and the detection are unchanged.

The report directory also contains `report-data.json` (schema version 1): generation time, application/engine versions, included groups, rejected frame numbers and findings. A finding has a report-local `id`, `category`, HTML `anchor`, pixel position, optional sky position, observed `frames`, optional variable-star `starId`/`tier`, and, for a streak finding with detections from JTransient's faint-streak search, their number `faintSearchDetections` (absent otherwise; added without changing the schema version, since no existing field changed). The search is on by default; `DetectionConfig.enableFaintStreakSearch` switches it off, and profiles saved without the field get it on. Frame numbers in this file are one-based. Empty frame lists on maximum-stack candidates mean per-frame evidence is unavailable; they do not mean zero support. IDs are not persistent identities across reports or iterations. Input paths are not included. Photometry CSV exports include detection report labels and identification columns.

F21 adds an optional `streakObservations` map, keyed by ST ID, without changing existing schema-version-1 fields. Each version-1 observation captures precise export-time fragment coordinates, principal footprint axes where available, per-fragment pixel scale, one-based exposure/frame associations and UTC Julian start/end times, nominal WCS and correction-applied provenance, coordinate declarations and assumptions. It also includes the observing location needed for a reproducible topocentric comparison. **This extends the earlier JSON privacy contract:** observing-site coordinates can now appear in this map, as they already could in the HTML lookup URLs. Remove observing-site metadata from both artifacts before publishing them. Old reports lacking the map remain readable and retain their original lookup behavior. See [Satellite motion comparison](docs/features/satellite-motion-comparison.md) for units, limits and uncertainty conventions.

Report cards, maps, CSV labels and viewer overlays share category-owned identity rules. Track grouping retains engine order for multi-frame tracks and frame/file/position order for single-frame streaks. Variable IDs follow exported candidate order, not presentation sorting or card limits; candidates without a card link to the variable table.

When the run left rectangles out of detection, `excludedAreas` lists them as `x`, `y`, `width` and `height` in frame pixels; the key is absent otherwise.

`registrationCheck` gives JTransient's quality-control registration check (`FrameQualityResult.RegistrationCheck`): `available`, or `available: false` with a `reason`; otherwise `fwhmPixels` (the unit), `framesMeasured`, `referenceStars`, `framesRejected` (for a jump), `largestKeptJumpFwhm`, `creepLimitFwhm`, `overallCreepFwhm` and `overallFlagged` for the whole frame, `zones` (4) and `zoneCreep`, one entry per zone row by row from the top left with `row`, `column`, the zone's `x`, `y`, `width` and `height` in frame pixels, its reference `stars`, `creepFwhm` (absent with too few stars) and `flagged`. The key is absent when quality control did not run the check.

`transparencyCheck` gives JTransient's quality-control transparency check (`PipelineTelemetry.transparencyCheck`): `available`, or `available: false` with a `reason`; otherwise `referenceStars`, `framesMeasured`, `lossLimitMagnitudes` (1.0), `framesFlagged`, `largestLossMagnitudes`, and `frames`, one entry per kept frame in time order with its one-based `frame` number, `lossMagnitudes` against the clearest frames (absent with `tooFewStars`) and `flagged`. The check only warns; flagged frames are kept. The key is absent when quality control did not run the check.

`starWidth` gives the session's star width for the faint searches and the registration check (JTransient's `PipelineTelemetry.starWidth`): `fwhmPixels` (a Gaussian FWHM), `source` (`SETTING` when the profile's `starFwhmPixels` is positive, as after Auto-Tune; `MEASURED` on the kept frames; `ASSUMED` when no star could be measured), and the `frames` and `stars` measured. The key is absent when quality control did not run.

Viewer restoration adds `inputFrames` (ordered file basenames, dimensions, start UTC milliseconds and exposure milliseconds), measured `findings[].positions` (one-based frame number and pixel x/y), and `variableMarkers` (captured names, confidence and hover descriptions) within schema version 1. No absolute input paths or pixels are added. New frame provenance must match before restoring. Older reports remain readable, with explicitly labelled reference markers where measured paths are unavailable. `SavedReportOverlays` reads completed exports on a worker; an unusable report never makes image import fail. The Java `DetectionOverlays` record now has a fourth `FindingOverlay findings` component: direct constructor callers must provide it, or null when unavailable. Existing track, variable and faint-mover components retain their meanings.

## Example: basic pipeline run with report export

```java
import eu.startales.spacepixels.api.DefaultSpacePixelsPipelineApi;
import eu.startales.spacepixels.api.InputPreparationMode;
import eu.startales.spacepixels.api.SpacePixelsPipelineApi;
import eu.startales.spacepixels.api.SpacePixelsPipelineRequest;
import eu.startales.spacepixels.api.SpacePixelsPipelineResult;
import io.github.ppissias.jtransient.config.DetectionConfig;

import java.io.File;

DetectionConfig config = new DetectionConfig();

SpacePixelsPipelineApi api = new DefaultSpacePixelsPipelineApi();
SpacePixelsPipelineResult result = api.run(
        SpacePixelsPipelineRequest.builder(new File("C:/astro/sequence"))
                .detectionConfig(config)
                .inputPreparationMode(InputPreparationMode.FAIL_IF_NOT_READY)
                .generateReport(true)
                .build());

System.out.println("Prepared input directory: " + result.getPreparedInputDirectory());
System.out.println("Report file: " + result.getReportFile());
System.out.println("Track count: " + result.getPipelineResult().tracks.size());
```

Use this mode when your input directory is already detection-ready and you want the standard HTML report on disk.

## Official API surface

The official supported API is the [`eu.startales.spacepixels.api`](src/main/java/eu/startales/spacepixels/api) package.

Supported public types:

- `SpacePixelsPipelineApi`
- `DefaultSpacePixelsPipelineApi`
- `SpacePixelsPipelineRequest`
- `SpacePixelsPipelineResult`
- `SpacePixelsPipelineException`
- `SpacePixelsProgressListener`
- `InputPreparationMode`
- `NegativeValueHandling`

Other `eu.startales.spacepixels.*` packages should be treated as internal implementation details and may change between releases. The current public request/result model also exposes the following types. Their use here is part of the request/result contract; it does not make every other type in their packages a supported API:

- `io.github.ppissias.jtransient.config.DetectionConfig`
- `io.github.ppissias.jtransient.engine.AutoTuneProfile`
- `io.github.ppissias.jtransient.engine.PipelineResult`
- `eu.startales.spacepixels.fits.FitsFileInformation`
- `eu.startales.spacepixels.config.DetectionRunOptions`
- `eu.startales.spacepixels.config.VisualizationSettings`
- `eu.startales.spacepixels.config.VariableStarReportOptions`
- `eu.startales.spacepixels.fits.ImageScaling.OutlierHandling` (conversion policy); `ImageScaling.OutlierException` and its summary provide refusal diagnostics

### Frame metadata (`FitsFileInformation`)

`eu.startales.spacepixels.fits.FitsFileInformation` represents immutable metadata for an imported frame:

- **Immutability:** `FitsFileInformation` is `final` and deeply immutable. `getFitsHeader()` returns an unmodifiable map.
- **Construction:** Use `new FitsFileInformation(filePath, fileName, monochrome, sizeWidth, sizeHeight, fitsHeader)` to construct frame descriptors. The constructor freezes the header map into an unmodifiable map (preserving null commentary card values) and normalises ISO-8601 observation timestamps at construction time.
- **Copy with updated header:** Use `fileInfo.withFitsHeader(updatedHeaderMap)` to produce an updated descriptor (for example when applying a newly computed WCS solution) without mutating existing descriptors.
- **Container protection:** Array getters in results (`result.getFilesInformation()`) clone the array container to protect ordering, while individual descriptors remain shared and immutable.

## Run options and isolation

`SpacePixelsPipelineRequest.Builder.runOptions(DetectionRunOptions)` supplies the observing-site fallback, the immutable `VisualizationSettings` and the Auto-Tune candidate-frame limit. The `autoTuneMaxCandidateFrames` and `variableStarReportOptions` setters override those values when called afterwards.

`VisualizationSettings` (package `eu.startales.spacepixels.config`) holds every choice about how report pictures are drawn: the display stretch, the GIF speed, crop sizes and target circles, the detection marker sizes, the most animated detections, the variable-star presentation, and whether the report builds the enhanced stack (`isEnhancedStack()`, on by default). None of them changes a detection result. Start from `VisualizationSettings.defaults()` and replace values with its `with…` methods, for example `VisualizationSettings.defaults().withAutoStretchWhiteSigma(30.0).withGifBlinkSpeedMs(200)`, then pass the value to `DetectionRunOptions.withVisualization(..)`. `DetectionRunOptions.capture(AppConfig, int)` takes only the observing site from the `AppConfig` and uses the built-in visualization settings. Site latitude/longitude strings keep the application's decimal-degree/cardinal syntax. Optional `siteAltitude` is a decimal string in metres above the WGS84 ellipsoid. The six-argument `DetectionRunOptions(code, latitude, longitude, altitude, visualization, tuningLimit)` constructor captures it; the existing five-argument constructor remains available and leaves altitude unset. `AppConfig.siteAltitude` and `DetectionRunOptions.capture` carry the same value. Valid FITS elevations take priority, otherwise configured altitude is used, with 0 m when unset or invalid. FITS site coordinates still take priority. Invalid or absent configured coordinates retain the existing no-site behavior.

The request defaults to `FAIL_IF_NOT_READY`, `ADD_OFFSET`, outlier policy `REQUIRE_DECISION`, report generation enabled, Auto-Tune disabled and calibration/alignment warnings recorded without rejection.

API requests use built-in rendering defaults and no configured observing site unless supplied explicitly. They do not load user-home preferences or modify desktop rendering/tuning defaults. The batch CLI reads the saved visualization preferences once at startup and passes them in its run options. Callers needing a particular site or presentation should supply run options.

After input preparation, each run captures FITS metadata, the active plate correction, the matching saved catalogue and the saved excluded areas (`excluded_areas.json`, when its frame size matches) before pixel loading/detection; a requested Auto-Tune measures without the same areas. Report export uses that captured context. Later settings edits or catalogue/correction-file replacements affect subsequent runs.

## Input preparation modes

**Preparation converts file representation; it does not calibrate or star-register images.** Supply aligned, linear exposures in either mode. Detection needs at least three frames retained by quality control; Auto-Tune needs at least four input frames.

All imported images must use the same extension (case-insensitive), so FITS and XISF files cannot
be mixed. FITS frames must also share their BITPIX storage type, `BZERO`/`BSCALE` sample scaling,
mono/RGB layout, dimensions and compression state. XISF frames must share their dimensions, channel
count, colour space and sample format. These checks run before automatic FITS or XISF conversion,
so conversion cannot hide a mixed sequence. Compressed suffixes such as `.fit.fz` and `.fits.fz`
are treated as different extensions.

Timing must be consistent: every frame must have a parseable observation timestamp, or none may
have one. Timed sequences sort by timestamp, with filename as a tie breaker; untimed sequences
sort by filename. Malformed timestamps count as unavailable.

Exposure times (`EXPTIME`, or `EXPOSURE`) must match as well. Exposures within 2 % of each other (at
least 0.1 s) count as the same, because many cameras record the measured exposure (60.0, 60.1 and
60.2 s in one sequence). A sequence with several exposure times, or with only some frames carrying
one, fails with a `SpacePixelsPipelineException` whose message lists the groups and names the odd
frames; its cause, `MixedExposureException`, has the groups as `getGroups()`, largest first. The API
does not pick a group. The SpacePixels window offers to copy the largest group into a subfolder
such as `_exposure_60s` and import that.

FITS normalization applies the original `BSCALE` and `BZERO` in double precision and stores the
result as unsigned 16-bit (`BZERO` 32768, `BSCALE` 1). Signed 16-bit frames (`BZERO` 0) and frames
with other scaling count as not detection-ready, because read as they are their pixels would be at
the wrong brightness level. The API closes its import executor on both success and failure.

Unsigned 16-bit storage cannot hold values below zero, which signed or floating-point frames that
were bias- or dark-subtracted without a pedestal contain. `SpacePixelsPipelineRequest.Builder.negativeValueHandling(NegativeValueHandling)` chooses what
`AUTO_PREPARE_TO_16BIT_MONO` does with them:

- `ADD_OFFSET` (default, recommended): the same offset is added to every pixel of every
  frame so the lowest retained value becomes 0. Normal negative values and the sky noise are kept. The zero fill that
  registration leaves at the frame edges stays at 0, so the detection still recognises it, and the
  converted files record the pedestal in output ADU in the `SPOFFSET` keyword, which the report subtracts for the sky
  brightness.
- `CLIP_TO_ZERO`: values below zero become 0. Where the sky is close to zero this cuts off the low
  side of the noise; when more than half of each frame is at 0, every frame counts as a failed
  registration and the run fails.

### Conversion headroom and outliers

FITS physical values are decoded using `BZERO`/`BSCALE`; floating-point FITS use a nominal `[0,1]` scale and integers use ADU. When the median of every floating-point frame (not counting exact zeros) exceeds the upper headroom of 1.5, those frames hold ADU, as professional pipelines write them, and are scaled like integers; `summary().floatsInAdu()` reports that reading and output headers record it as `SPPFADU`. XISF declared bounds are interpreted before the same scaling policy is applied (missing floating bounds currently default to `[0,1]`). Conversion uses one linear transform for the whole sequence, including a common offset for retained negatives. It preserves the nominal level spacing while the actual range fits in 16 bits, and reduces the multiplier only when necessary. No individual-frame normalization or nonlinear stretch is applied. Existing ready mono16 inputs are not converted again.

The accepted normalized headroom is `[-0.5,1.5]`. The optional request input `outlierHandling(ImageScaling.OutlierHandling)` applies to `AUTO_PREPARE_TO_16BIT_MONO`:

| Policy | Behaviour outside the accepted range |
|---|---|
| `REQUIRE_DECISION` **(default)** | Rejects conversion before writing the converted sequence. No GUI is opened and no clipping or precision reduction for extremes is silently selected. |
| `CLIP_EXTREMES` | Explicitly clips only values outside the headroom, then plans one common transform. The separate negative-value policy still applies to ordinary negative values. |
| `PRESERVE_ALL` | Keeps every finite sample and expands the common range as necessary, accepting reduced 16-bit precision. |

Nonfinite samples are rejected under every policy. A default refusal arrives as a `SpacePixelsPipelineException` with an `ImageScaling.OutlierException` cause; `summary()` exposes the observed range, counts and per-frame diagnostics. Callers can inspect it and submit a new request with an explicit policy. Output headers record the transform, clipping selection and outlier counts. A subsequent conversion creates a separate output directory and preserves previous results.

```java
import eu.startales.spacepixels.fits.ImageScaling;

var request = SpacePixelsPipelineRequest.builder(inputDirectory)
    .inputPreparationMode(InputPreparationMode.AUTO_PREPARE_TO_16BIT_MONO)
    .outlierHandling(ImageScaling.OutlierHandling.PRESERVE_ALL) // explicit precision trade-off
    .build();
```

`InputPreparationMode` controls how strictly the API treats the input directory:

- `FAIL_IF_NOT_READY`
  Use this when the directory is already an uncompressed 16-bit monochrome FITS sequence stored as
  unsigned values (`BZERO` 32768, `BSCALE` 1). Anything else is refused with a message.
- `AUTO_PREPARE_TO_16BIT_MONO`
  Use this when the input may be an XISF-only directory, color FITS, or supported FITS data that is not already 16-bit monochrome, and you want SpacePixels to normalize it into a new detection-ready directory first.

In either mode, raw colour exposures are refused with `SpacePixelsPipelineException` before anything is converted. A raw colour exposure is a FITS image with one plane whose header names a Bayer pattern (`BAYERPAT`). `BAYERPAT = 'NONE'`, which some capture programs write for a monochrome camera, names none. The message names the pattern. Calibrate, debayer and register such frames first, for example with the desktop application's Prepare Frames, and run on the prepared folder.

## Data-quality masks

When the frames have data-quality masks (DECam Community Pipeline `ood` files in a `dq_masks` folder next to the frames or up to three folders above them), `run` derives the session's excluded areas from them before detection, as the desktop import does, and logs what was excluded. It does nothing when the session already has derived areas (`skipped`). A mask that cannot be read or cannot be placed (no alignment registration and no plate solution) is recorded as a `warned` `masks` stage and the run detects without its areas; `DetectionPolicies.OnMaskError.STOP` stops the run at the `masks` stage instead (see [Run policies](#run-policies)). See the [manual](MANUAL.md#excluded-areas).

## Run policies

`SpacePixelsPipelineRequest.Builder.policies(DetectionPolicies)` says in advance what the run does where it could stop or choose. The API never asks; the window asks some of these questions with dialogs instead, and `spacepixels-cli detect` takes them as options (`--on-quality-warning`, `--on-mask-error`, `--on-auto-tune-error`).

| Policy | Values (default first) | What it decides |
|---|---|---|
| `onQualityWarning` | `WARN`, `STOP` | A sampled calibration or alignment warning: record it and go on, or stop before Auto-Tune and detection. `.failIfUncalibratedOrMisaligned(true)` sets `STOP`. |
| `onMaskError` | `WARN`, `STOP` | A data-quality mask that cannot be read or placed: record it as `warned` and detect without its areas, or stop before Auto-Tune and detection. |
| `onAutoTuneError` | `STOP`, `USE_PROFILE` | A failed Auto-Tune: fail the run, or detect once with the configuration as given and record the fallback with its reason. Any other failure always fails the run. |

A run stopped by a policy throws `SpacePixelsPipelineException` with the policy's reason as its message, `getStoppedStage()` returning the lower-case hyphenated stage name (such as `"masks"` or `"quality-warning"`), and the original stop cause preserved.

The API, `spacepixels-cli` and the window all run the same detection operation; only how they give these choices differs ([DEVELOPER.md](DEVELOPER.md#entry-points-to-the-engine)).

## Sampled calibration and alignment warnings

The prepared sequence is checked for sharp sensor defects and coherent star displacement before Auto-Tune or detection. The default request policy keeps processing and records any warning in `SpacePixelsPipelineResult.getCalibrationWarning()` (`null` when none was found); `hasCalibrationWarning()` tests its presence. The batch command prints this warning as well as the report location.

Use `.failIfUncalibratedOrMisaligned(true)` on the request builder, or the `STOP` [quality policy](#run-policies), to reject a flagged sequence with `SpacePixelsPipelineException` before tuning, detection or report export. The default is to warn. An unreadable sample fails inspection; cancellation remains cancellation. No desktop dialog is created by the API.

The inspector samples the first, middle and last frames and compares every pair. It requires a coherent displacement of at least three optical stars (and half of the reference stars) before reporting a registration shift; dimming or missing stars alone are not a measured displacement. Bad columns and the flat cores of saturated stars are not used as stars. When the stars of a pair cannot be matched and both frames carry a plate solution, the shift is taken from the two solutions. When a sampled frame that has stars matches none of the others, alignment could not be checked: this is not a calibration warning and does not fail `.failIfUncalibratedOrMisaligned(true)`; the desktop import asks whether to align with Siril. A clean result means no sampled warning was found, not that every frame is certified calibrated and aligned. The check does not edit input pixels, engine settings or findings.

## Example: auto-prepare inputs and return raw results only

```java
import eu.startales.spacepixels.api.DefaultSpacePixelsPipelineApi;
import eu.startales.spacepixels.api.InputPreparationMode;
import eu.startales.spacepixels.api.SpacePixelsPipelineRequest;
import eu.startales.spacepixels.api.SpacePixelsPipelineResult;
import io.github.ppissias.jtransient.config.DetectionConfig;

import java.io.File;

SpacePixelsPipelineResult result = new DefaultSpacePixelsPipelineApi().run(
        SpacePixelsPipelineRequest.builder(new File("C:/astro/color-or-xisf-sequence"))
                .detectionConfig(new DetectionConfig())
                .inputPreparationMode(InputPreparationMode.AUTO_PREPARE_TO_16BIT_MONO)
                .generateReport(false)
                .build());

System.out.println("Input was prepared: " + result.isInputWasPrepared());
System.out.println("Prepared directory: " + result.getPreparedInputDirectory());
System.out.println("Files validated: " + result.getFilesInformation().length);
System.out.println("Report generated: " + (result.getReportFile() != null));
```

Use this mode when you want SpacePixels to normalize the data first and you only need the in-memory pipeline output.

## Example: Auto-Tune with progress updates

```java
import eu.startales.spacepixels.api.DefaultSpacePixelsPipelineApi;
import eu.startales.spacepixels.api.InputPreparationMode;
import eu.startales.spacepixels.api.SpacePixelsPipelineRequest;
import eu.startales.spacepixels.api.SpacePixelsPipelineResult;
import io.github.ppissias.jtransient.config.DetectionConfig;
import io.github.ppissias.jtransient.engine.AutoTuneProfile;

import java.io.File;

SpacePixelsPipelineResult result = new DefaultSpacePixelsPipelineApi().run(
        SpacePixelsPipelineRequest.builder(new File("C:/astro/sequence"))
                .detectionConfig(new DetectionConfig())
                .inputPreparationMode(InputPreparationMode.FAIL_IF_NOT_READY)
                .autoTuneProfile(AutoTuneProfile.MEDIUM)
                .autoTuneMaxCandidateFrames(12)
                .progressListener((percentage, message) ->
                        System.out.println(percentage + "% " + message))
                .generateReport(true)
                .build());

System.out.println("Auto-Tune applied: " + result.isAutoTuneApplied());
System.out.println("Auto-Tune profile used: " + result.getAutoTuneProfileUsed());
System.out.println("Telemetry report available: " + (result.getAutoTuneTelemetryReport() != null));
```

Use this when you want SpacePixels to optimize the effective detection configuration before running the standard pipeline.

Profiles: `LOW`, `MEDIUM`, `HIGH` and `MAXIMUM` (as sensitive as possible; on large sensors it leaves many candidates, so it is meant for small sensors or targeted searches). Auto-Tune measures false detections and sensitivity on the session and picks the most sensitive settings within the profile's budget.

`run(...)` blocks until processing and any requested export finish. Progress callbacks are not dispatched to a GUI event thread; keep them quick and marshal UI updates yourself. Progress is a phase indicator, not an estimate of remaining time. Callbacks receive percentages from 0 to 100: input preparation up to 15%, Auto-Tune 15-35% when enabled, and the detection pipeline up to 90% when a report is requested or 100% otherwise. Report generation occupies 90-100%.

## Result object overview

`SpacePixelsPipelineResult` gives access to:

- `getOriginalInputDirectory()`
- `getPreparedInputDirectory()`
- `isInputWasPrepared()`
- `getFilesInformation()`
- `getBaseConfig()`
- `getEffectiveConfig()`
- `isAutoTuneApplied()`
- `getAutoTuneProfileUsed()`
- `getAutoTuneTelemetryReport()`
- `getPipelineResult()`
- `getExportDirectory()`
- `getReportFile()`
- `getCalibrationWarning()`
- `hasCalibrationWarning()`
- `getStageOutcomes()` and `getStageOutcome(stage)`: what each stage did, in order, as `PipelineStageOutcome` (`stage`: `preparation`, `masks`, `quality-warning`, `auto-tune`, `detection`, `report`; `status`: `completed`, `skipped`, `warned`, `fallback` or `declined`; `message`: the reason or summary, null for a plain completion). An Auto-Tune that failed under `USE_PROFILE` is a `fallback` with its reason.

The raw result's `slowMoverAnalysis.candidates` entries include `diagnostics.motionEvidence`: copied supported centroid positions, original sequence identities/capture times, descriptive timed drift/RMS/correlation and explicit availability. These do not confirm motion or change candidate selection. `SlowMoverTrackMatcher.match(candidate.object, candidate.diagnostics.motionEvidence, track)` measures a possible post-tracking correspondence using spatial screening and actual common frames; it neither merges findings nor establishes identity. See [JTransient's API contract](../JTransient/PIPELINE.md#jtransientenginerunpipeline) and [algorithm reference](../JTransient/ALGORITHM.md#temporal-review-and-track-correspondence). Generated slow-mover cards link their original-frame position CSVs; report finding identities remain unchanged.

Reports optionally add `knownSolarSystem` (saved prediction provenance, sampled coverage, measured multi-frame track comparisons and a diagnostic clock suggestion) and `rescueAssociations` (possible report-only continuations with measured residuals). These are additive schema-version-1 fields. Their frame numbers are one-based; rates use px/min and suggested clock offsets use seconds to add to stored capture times. `knownSolarSystem.identifications` gives each moving-object track and faint mover a `status` (`known`, `check`, `no-known-match` or `not-compared`), the agreeing `names`, a `note`, its `frames`, `arcHours`, `speedArcsecPerHour` and `positionAngleDegrees`, and for a known one the O−C per frame (`offsets`, arcseconds, RA scaled by cos Dec) with `meanRaArcsec`, `meanDecArcsec` and `rmsArcsec`; for a faint mover these use its fitted positions. Each measured position of a finding (`findings[].positions[]`) also carries the detection's `fwhm` in pixels and its `snr` (integrated sigma) when measured; reports written before 2026.11-03 leave them out. `knownSolarSystem.siteProblem` says why the run's observing site cannot have seen the field, or is absent. Neither model confirms identity, merges engine findings or changes timestamps. Missing ephemeris errors and ambiguity remain explicit. The request/result Java signatures are unchanged.

The HTML known-object table shows only bodies with `inFieldFrames > 0` at the sampled exposure midpoints. `knownSolarSystem.bodies` retains the full saved inventory, including off-field border objects and their comparison evidence; consumers must use the coverage fields when selecting in-field entries.

The known-object summary additionally records `fieldDiagonalPixels`; each body has an optional JPL `informationUrl`, optional `maximumEphemerisThreeSigmaPixels` over the sampled exposure midpoints, and `ephemerisUncertaintyTooBroad`. A supplied uncertainty at least as large as the field diagonal leaves the object visible but disables ordinary-track and clock comparisons for that body. Nominal-time position/rate agreements supply possible-identification names on track cards; shifted-time-only comparisons do not. These remain report-only additions within schema version 1.

Typical usage patterns:

- inspect `getPipelineResult()` for downstream integration with JTransient-level results
- inspect `getEffectiveConfig()` to see the final config actually used
- inspect `getPreparedInputDirectory()` when `AUTO_PREPARE_TO_16BIT_MONO` is enabled
- inspect `getReportFile()` when `generateReport(true)` is enabled

JTransient's raw `PipelineResult` exposes slow-mover candidates as maximum-stack morphology footprints, not confirmed tracks. `slowMoverAnalysis.maximumStackData` is the shared maximum stack, and `slowMoverAnalysis.medianMask` is the exact mask of independently extracted median-stack source pixels. Candidate overlap is the fraction of candidate raw pixels inside that mask.

Each slow-mover candidate's diagnostics include `frameSupportPercentage` (usable frames with localized signal inside its footprint) and `stationaryLikelihoodPercentage` (supported positions clustered near one location), plus supported/usable frame counts and availability flags. Check `frameSupportAvailable` and `stationaryLikelihoodAvailable` before displaying a percentage: a numeric frame-support value can exist even when too few frames make it unavailable. Stationary likelihood is a heuristic, not a calibrated probability or motion confirmation. `DetectionConfig.slowMoverMinFrameSupport` defaults to `40.0` and `slowMoverMaxStationaryLikelihood` to `60.0`: a candidate is rejected when its frame support is below 40 % or its stationary likelihood is above 60 %. Each gate applies only when its value is available, and `0.0` and `100.0` turn the gates off; `PipelineTelemetry.SlowMoverTelemetry` also exposes effective thresholds, rejection counts, and accepted-candidate score lists.

## Detection diagnostics

With `DetectionConfig.enableFaintMoverSearch=true`, the raw result exposes `faintMoverCandidates` and `telemetry.faintMoverSearchTelemetry` (null when the stage is off). The other controls are `faintMoverMinDisplacementFwhm`, `faintMoverAutoMaxSpeed` (on by default), `faintMoverMaxSpeedPixelsPerMinute`, `faintMoverMinScore`, `enableFaintMoverFrameLimit` (on by default), `faintMoverCloudSpread` (0.22: the frames' transparency spread above which the search allows for clouds), and `faintMoverMaxSeconds` (shared across CPU and GPU); Auto-Tune preserves them. With `faintMoverAutoMaxSpeed`, the engine chooses the fastest motion during the run, for the window, the batch tool and the API alike: 2 star widths per exposure, lowered for the motion limit of the compute path in use, for memory and for the time limit, which never lowers it below `faintMoverMaxSpeedPixelsPerMinute` ([JTransient's configuration](../JTransient/CONFIG.md#faintmoverautomaxspeed-default-true)). The star width these use is `starFwhmPixels`, which Auto-Tune sets, or 0 to measure it on the kept frames; an API run with an Auto-Tune profile uses the tuned width. `DetectionRunOptions` exposes `gpuMode` (`AUTO`, `GPU`, `CPU`, defaulting to `CPU` in headless/legacy constructors and captured from `AppConfig` for desktop/CLI runs) and `gpuDeviceId`, translated by `ComputeOptionsMapper` into JTransient `ComputeOptions`. See [Faint movers](MANUAL.md#faint-movers-experimental) for experimental limits and interpretation, and [JTransient's algorithm](../JTransient/ALGORITHM.md#faint-mover-search) for the search itself.

The additive `FaintMoverCandidate.diagnostics` contract supplies bounded, owned review cutouts, rounded scoring-path samples and centre-mask tests, with `unavailableReason` when resource limits omit the evidence. Treat these arrays as read-only and processed signals as non-photometric. `diagnostics.followsPath` marks a path too long for one fixed rectangle (`FaintMoverDiagnostics.fixedRectangleFits`): each `Frame` then has its own `FOLLOWING_SIDE`-pixel cutout at its `x`, `y`. The report JSON adds finite `review` metadata, asset links and `pathSamples`, without pixel arrays; its `review.followsPath` and `review.frameOrigins` give the same geometry for the report's cutouts; the FM CSV appends `scoring_sample_x`, `scoring_sample_y`, `centre_unmasked` and `processed_residual_signal`. Existing score, identity, fitted-coordinate and catalogue-comparison fields retain their definitions. No detection setting, threshold or discovery-probability interpretation is added.

Faint-mover report data is additive within schema version 1: `faintMoverSearch` records `status` (`skipped`, `truncated` or `completed`), optional `skippedReason`, original one-based `frameNumbers`, domain, coverage, check counts, phase timings (`prepMs`, `coarseMs`, `refineMs`), point-like exposure metrics (`exposureMinutes`, `pointLikeMaxSpeedPixelsPerMinute`, `trailFwhmAtMaxSpeed`), the star width's `fwhmSource`, the range of the frames' transparency the residuals were scaled and weighted by (`transparencyMin`, `transparencyMax`; `null` when the stack has too few stars), their spread (`transparencySpread`) and whether the search allowed for clouds (`cloudCorrection`, above `faintMoverCloudSpread`), the fastest motion's choice (`autoMaxSpeed`; `maxSpeedLimit`: `SETTING`, `NO_EXPOSURE_TIMES`, `POINT_LIKE`, `MOTION_LIMIT`, `MEMORY` or `TIME_LIMIT`; `speedBeforeTimeLimitPixelsPerMinute`; `estimatedSeconds` and `sampleMs` from the timed sample), active limits (`maxMotionsApplied`, `timeLimitSecondsApplied`), and compute provenance (`coarsePath`, `coarseDevice`, `coarseDriver`, `openclVersion`, `coarseReason`, `gpuSelfTest`, `gpuBenchmarkSpeedup`, `cpuFallbackTiles`; non-finite doubles serialize as `null`). `faintMovers` contains FM identities, reference UTC milliseconds, pixel position and velocity in px/min, empirical scores, optional WCS motion/coordinates, `fittedPositions`, all compatible `catalogueComparisons` and cutout/blink links. `catalogueComparisonAvailable` distinguishes absent coverage from an available comparison without a match; search metadata records fetch availability/partial failures, source, retrieval time, interval and magnitude limit. `includedGroups.faintMovers` records report-only inclusion. These fields are absent with the stage off. The short-trail search has the same fields under its own keys: `trailedFaintMoverSearch`, `trailedFaintMovers` with **FT** identities, `includedGroups.trailedFaintMovers`, and its files in `trailed_faint_movers/` (`trailed_faint_movers.csv`). A run with both searches (`DetectionConfig.faintMoverMode` 3) has both sets; a trail-only run has only the trailed keys. Reports made before this version kept a trail-only run's candidates as FM under `faintMovers`, with `faintMoverSearch.trailScoring` true. `PipelineResult.trailedFaintMoverCandidates` and `PipelineTelemetry.trailedFaintMoverSearchTelemetry` hold them in the API. Missing/non-finite half or camera evidence is omitted rather than serialized as NaN/infinity; `firstHalfAvailable`, `secondHalfAvailable` and `cameraComparisonAvailable` distinguish it explicitly. Fitted coordinates are model evaluations, not individual detections. The CSV uses empty cells for unavailable values and original frame numbers. Saved solar-system predictions and WCS are captured at run admission; no catalogue result can seed the detector.

The search domain also includes optional `pixelScaleArcsecPerPixel`, `minSpeedArcsecPerMinute` and `maxSpeedArcsecPerMinute`: field-centre WCS equivalents of the actual engine pixel rates. Each compatible catalogue comparison retains the reference `positionResidualPixels` and adds `frames`, `rmsPixels`, `maximumPixels`, the position/rate screens and per-epoch `residuals` over all searched fitted positions. These are fitted-path comparisons, not independent centroid measurements or identity confirmation.

The raw pipeline result also exposes `telemetry.stageTimeMs`, an ordered map from `PipelineTelemetry.Stage` to elapsed wall-clock milliseconds for completed major phases. Disabled phases are absent. `telemetry.processingTimeMs` covers the complete engine run, including photometry, and excludes application image loading, Auto-Tune and report export. Parallel phases measure elapsed time rather than summed worker CPU time. `telemetry.trackerTelemetry.faintStreakFragmentTimeMs` is already included in tracking; -1 means the pass did not run. When photometry ran, `telemetry.photometryTelemetry.framesExcludedSpatial` counts its spatial-residual frame exclusions. The generated report shows these timings under Diagnostics and the spatial count in its photometry diagnostics.

Common-motion filtering precedes optional local rescue and activity clustering and has its own switch. Its groups are retained in `residualTransientAnalysis.commonMotionGroups` even with residual analysis disabled. Their observations remain in `allTransients` but are removed from `unclassifiedTransients`; local rescue candidates still reference observations in that latter list.

## Error handling

`SpacePixelsPipelineApi.run(...)` throws `SpacePixelsPipelineException` when input preparation, validation, Auto-Tune, pipeline execution, or report generation fails.

Request construction snapshots an explicitly supplied `DetectionConfig` with JTransient's `DetectionConfigRules.Operation.CONFIGURATION`. Non-finite numbers, including hidden/disabled settings, throw `DetectionConfigRules.InvalidConfigurationException` from `build()`, before `run`; its `issues()` contain rule, stage and field identifiers. Profile loading uses the same validation and wraps this exception as an `IOException` cause. Profiles and sentinels are not silently aligned or rejected.

Call `DetectionConfigRules.validate(config, operation[, timing])` for advisory issues, or explicitly request `align` and inspect its adjustments before building a request. Engine execution validates only the captured operation's read set; GUI spinner ranges are not extra API restrictions. SpacePixels uses detached `tune` results, including unsuccessful tuning fallbacks. Configuration warnings are available from the shared validator. See JTransient's [configuration contract](https://github.com/ppissias/JTransient/blob/main/PIPELINE.md#configuration-snapshots-and-shared-rules).

Example: 

```java
try {
    SpacePixelsPipelineResult result = new DefaultSpacePixelsPipelineApi().run(request);
    // consume result
} catch (eu.startales.spacepixels.api.SpacePixelsPipelineException e) {
    System.err.println("SpacePixels pipeline failed: " + e.getMessage());
    e.printStackTrace();
}
```

## Notes for API consumers

- The API is designed for aligned astronomical image sequences.
- Best results come from calibrated inputs with a consistent frame size.
- `FAIL_IF_NOT_READY` is stricter and is best for automated production workflows.
- `AUTO_PREPARE_TO_16BIT_MONO` is more forgiving and is best when input format may vary.
- Config getters and FITS metadata array getters return defensive copies. Individual `FitsFileInformation` elements are immutable. `getPipelineResult()` returns the raw engine result, not a deep defensive copy.
- The API is quiet by default; problems are thrown or logged as `java.util.logging` warnings. Engine/tuner diagnostics capture `spacepixels.debug` per run through a scoped sink; an explicit caller `DiagnosticContext` policy takes precedence. No shared engine/tuner debug flags or mutable tuning defaults are changed.
- The public API artifact is headless and contains no GUI classes.
- Auto-Tune uses independent per-operation options. Use the engine/solver versions selected for this SpacePixels release; arbitrary older replacement JARs are not supported.


### Variable-star report presentation

`SpacePixelsPipelineRequest.Builder.variableStarReportOptions(...)` accepts immutable SpacePixels presentation choices, independently of `DetectionConfig`:

```java
.variableStarReportOptions(new eu.startales.spacepixels.config.VariableStarReportOptions(
        60, eu.startales.spacepixels.config.VariableStarReportOptions.SortOrder.SHORTEST_PERIOD))
```

The default is 40 detailed cards and `OBSERVED_CHANGES`. Other orders are `LARGEST_VARIATION` and `SIGNIFICANCE`; high confidence always comes before possible. The valid card range is 1–1,000. Known periods come from the saved session catalogue; this does not enable period estimation. IDs and measured CSV values are independent of presentation order, and every candidate remains in the table/maps/CSV exports.

The batch CLI reads `variableStarMaxCandidateCards` and `variableStarSortOrder` from the flat SpacePixels detection profile. Profiles that omit these fields use the defaults. These are application fields, not JTransient detection settings. For example:

```json
{
  "variableStarMaxCandidateCards": 60,
  "variableStarSortOrder": "SHORTEST_PERIOD"
}
```

### Limiting report items per category

In high-density or noisy sessions with many candidate detections, exporting detailed cards, multi-frame animations and cutouts for thousands of items can result in very large reports and lengthy export times. `SpacePixelsPipelineRequest.Builder.maxCategoryItems(int)` caps the number of detailed cards and visualizations exported per finding category:

```java
.maxCategoryItems(50)
```

The default is `0` (unlimited). When a category contains more findings than the limit, only the first `maxCategoryItems` cards and visualizations are exported, along with an explanatory note in the category section. All findings remain recorded in `report-data.json`, CSV exports, overview metrics, diagnostics tables and full-field maps.

The batch CLI takes the same per-run options as `spacepixels-cli detect`: `--report html|data|none` (`--data-only` is `--report data`), `--max-category-items <number>`, `--gpu auto|gpu|cpu`, `--gpu-device <id>`, `--visualization <file>` (instead of the saved `spacepixels_visualization.json`), the site options `--site`, `--latitude`, `--longitude` and `--altitude`, and the [run policies](#run-policies) `--on-quality-warning warn|stop`, `--on-mask-error warn|stop` and `--on-auto-tune-error stop|use-profile` (defaults: warn, warn, stop). For an aligned folder that is not yet 16-bit monochrome, `--input-preparation convert` converts it first, with `--negative-values offset|clip` and `--outliers stop|clip|preserve` mapped to `negativeValueHandling` and `outlierHandling` (defaults: strict, offset, stop). `--json` prints a summary instead of the report path: the folders, the report, the warning and each stage's outcome. An unknown option or value ends the command with exit code 2. It prints a warning for an unreadable mask and for an Auto-Tune fallback:

```
spacepixels-cli.bat detect --folder "C:\astro\sequence" --profile "config\default_detection_profile.json" --max-category-items 50 --gpu=auto
```
