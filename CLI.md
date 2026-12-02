# SpacePixels command line

`spacepixels-cli` runs SpacePixels without the window — on a single observing-session folder or over a multi-session workspace — for a person working in a terminal, a script, or an AI agent. It handles single-folder detection (with automatic format conversion), full single-session workspaces, and multi-session batch searches for asteroids in survey data such as the calibrated DECam frames of the NOIRLab archive.

Each command does one step for every session (or the sessions you name), with the same services the window and the [Java API](API.md) use: the import and **Align with Siril**, plate solving, the Gaia catalogue and plate correction, the known asteroids and comets, the data-quality masks and detection. Every command:

- asks no questions: every choice the window would ask about is an option or a documented default;
- prints one JSON document to standard output (UTF-8), and its progress to standard error;
- skips work that is already done, so an interrupted run can simply be started again;
- ends with an exit code (below).

The command line is new in 2026.12-01 ([feature request F04](FEATURE-REQUESTS.md#f04-command-line-for-asteroid-searches-by-ai-agents)).

## The workspace

A workspace is either a single session folder holding calibrated frames directly, or a parent folder whose subfolders each hold one **session** (the calibrated frames of one detector over one night or one block of a night). Single-folder detection (`detect --folder <dir>`) also runs directly on any aligned folder without creating a workspace.

```
survey/                               the workspace (init survey)
  spacepixels_workspace.json          its settings, written by init
  2022-08-28_B1i_VR_S13/              a session: calibrated frames (.fits, .fits.fz, .fit, .xisf)
    c4d_220828_071440_ooi_VR_v1_S13.fits.fz
    ...
    dq_masks/                         optional: each frame's data-quality mask
  2022-08-24_B1m_VR_S29 aligned/      a session already prepared by SpacePixels (frame_*.fit)
```

What SpacePixels assumes:

- **Frames are calibrated.** There is no bias, dark or flat step; use the window's **Prepare Frames** for that.
- **Supported formats.** XISF (mono or RGB, int or float), compressed FITS (`.fits.fz`, 16-bit or 32-bit, mono or colour), 32-bit FITS, signed/scaled 16-bit FITS, 16-bit RGB colour FITS and unsigned 16-bit monochrome FITS are automatically converted to unsigned 16-bit monochrome when needed, as in the window. Raw undebayered Bayer colour frames (`BAYERPAT`) are refused; prepare them first with **Prepare Frames**.
- **Frames are aligned by `prepare`** with Siril. A folder that already holds aligned frames written by SpacePixels (`frame_*.fit`) is used as it is.
- **Data-quality masks**, when there are any, are in a `dq_masks` folder inside the session (or up to three folders above the prepared frames). See [Excluded areas](MANUAL.md#excluded-areas).
- **Two sessions with the same first exposure and detector hold the same frames** (a raw folder and its aligned copy, a preview subset). The prepared one counts, else the one with the most images; the others are listed as duplicates and skipped.
- Folders whose names start with `_`, `spacepixels_prepared_` or `detections_`, and `dq_masks`, are never sessions.

Prepared frames, reports and the other products are written where the window writes them: `_16bit_converted/spacepixels_prepared_<time>/aligned` (or `spacepixels_prepared_<time>/aligned` / `_spacepixels_prepared_mono16_*/spacepixels_prepared_<time>/aligned`, or `aligned/`) inside the session, and the catalogue, predictions and reports beside those frames.

## Settings

`init` writes `spacepixels_workspace.json` in the workspace:

| Setting | Default | Meaning |
|---|---|---|
| `observatoryCode`, `latitude`, `longitude`, `altitude` | the site selected in your SpacePixels settings | The observing site, for the known-object predictions. Output names the observatory code only, never the coordinates. |
| `profile` | your saved detection profile (`spacepixels_detection_profile.json` in your home folder) | The detection profile `detect` uses. |
| `minimumFrames` | 6 | Sessions with fewer frames are not detected on (Auto-Tune needs frames left after quality control), and are prepared only when named. |
| `exclude` | none | Session folder names to leave out; edit the file to set it. |

Other settings come from your SpacePixels settings, read but never changed: the Siril path, the plate solvers and the Astrometry.net key, the catalogue depth.

## Commands

The commands after `init` find the workspace in the current folder or a folder above it, or in the folder given with `--workspace <folder>`. Session names are the subfolder names; without names, a command works on every session. `spacepixels-cli help <command>` prints a command's options.

### `init`

```
spacepixels-cli init <folder> [--site <IAU code>] [--latitude <deg>] [--longitude <deg>] [--altitude <m>]
                              [--profile <detection profile .json>] [--min-frames <n>]
```

Makes `<folder>` a workspace and lists its sessions, as `inventory` does. When `<folder>` holds image files directly, it becomes a single-session workspace; otherwise each subfolder with images is a session. Running it again changes only the settings given.

### `inventory`

```
spacepixels-cli inventory [--workspace <folder>]
```

Lists every session: its images (time span, exposure, filter, instrument, detector, field centre), its data-quality masks, where it was prepared and how many frames that kept, its products and their provenance (plate solution, catalogue depth, plate correction, known-object predictions with their depth and date), its excluded areas (drawn and derived from masks), its detection reports with their counts, and `next`: the step it needs (`prepare`, `solve`, `detect`, `done`, or `none: …` with the reason). An excerpt:

```json
{
  "name": "2022-08-28_B1i_VR_S13",
  "images": 65,
  "start": "2022-08-28T07:14:40.709650",
  "exposureSeconds": 120.0,
  "detector": "S13",
  "fieldCentre": { "decDegrees": -2.1976, "raDegrees": 356.5406 },
  "dataQualityMasks": 65,
  "prepared": "_16bit_converted/spacepixels_prepared_20261129_222243/aligned",
  "frames": 65,
  "products": {
    "plateSolution": true,
    "skyCatalogue": { "starMagnitudeLimit": 18.0, "fetchedAtUtc": "2026-11-29T20:25:48.038131Z", "stars": 29 },
    "plateCorrection": { "enabled": false, "beforeMedianPx": 0.4166611554570589 },
    "solarSystem": { "magnitudeLimit": 25.0, "fetchedAtUtc": "2026-11-29T20:27:30.777978300Z",
                     "source": "JPL SB-Ident API 1.1, IMCCE SkyBoT, JPL Horizons API 1.2", "bodies": 10 }
  },
  "excludedAreas": { "drawn": 0, "percentOfFrame": 7.9386, "derived": 19 },
  "reports": [
    { "report": "detections_20261130_112249", "search": "point",
      "counts": { "inputFrames": 65, "rejectedFrames": 6, "findings": 730, "faintMovers": 91 } }
  ],
  "next": "done"
}
```

### `prepare`

```
spacepixels-cli prepare [<session>...] [--siril <siril-cli>] [--negative-values offset|clip]
                        [--outliers stop|clip|preserve] [--workspace <folder>]
```

Converts each session's supported frames (XISF, compressed `.fits.fz`, 32-bit FITS, signed/scaled 16-bit and RGB colour FITS) to unsigned 16-bit monochrome FITS when needed and aligns them with Siril, as the window's import does when **Align with Siril** is chosen. Survey frames are always aligned: the import's sampled check can miss a shift. Raw Bayer colour frames are refused. `--negative-values offset|clip` (default: `offset`) and `--outliers stop|clip|preserve` (default: `stop`) control pixel scaling during conversion, matching the Java API. The output lists every decision taken and any frames Siril's registration left out. Siril's path comes from your settings unless `--siril` gives it. Sessions already prepared are left as they are; sessions with fewer images than the minimum are prepared only when named.

```json
{
  "name": "vk2",
  "status": "prepared",
  "prepared": "_16bit_converted/spacepixels_prepared_20261130_112436/aligned",
  "frames": 8,
  "decisions": [
    "Combined FITS Preparation: yes",
    "Pixel Values Below Zero: Add an Offset (Recommended)",
    "Success: yes",
    "Dataset Quality Warning: Align with Siril",
    "Aligned with Siril: 8 frames"
  ]
}
```

### `solve`

```
spacepixels-cli solve [<session>...] [--solver <solver,solver,...>] [--workspace <folder>]
```

For each prepared session: plate solves one frame, fetches the Gaia catalogue and measures how deep the frames reach, fits the plate correction to the Gaia stars, and fetches the known asteroids and comets for the workspace's site to that depth. A step whose product exists is skipped, except predictions shallower than the frames reach, which are fetched again. A session that `prepare` left out for having fewer images than the workspace's minimum is skipped too, unless it is named. When JPL's field search does not answer, the known-object list would be incomplete: the saved predictions are kept, `solarSystem` says `failed: …` and the session fails with exit code 4, so running `solve` again later fetches them. Problems with the other services (the near-Earth object search, SkyBoT, Horizons) are listed in `solarSystemProblems`; what they answered is kept.

`--solver` names the plate solver: `astrometry-net` (the online service, with the key in your settings; the default), `local` (a server on your computer that offers the Astrometry.net API, at the address in your settings) or `astap` (ASTAP, at the path in your settings). Several, comma-separated, are tried in that order until one solves the frame: `--solver astap,astrometry-net` tries ASTAP first and the online service when ASTAP fails. When more than one was tried, `solverAttempts` lists each one's outcome, for example `"local: failed: could not connect to the solver"`, `"astap: failed: no solution found"`, `"astrometry-net: solved"`; when none solves it, the session fails with exit code 4 and `"plateSolution": "failed with local, astap"`.

```json
{
  "name": "vk2",
  "steps": {
    "plateSolution": "solved frame_000005.fit with astrometry-net in 17 s",
    "skyCatalogue": "fetched: 41 stars · 0 deep-sky · 3 variables",
    "plateCorrection": "fitted, not needed: 0.40 → 0.09 px",
    "solarSystem": "fetched to V 24.0: 0 objects"
  },
  "status": "solved"
}
```

### `detect`

```
spacepixels-cli detect [<session>...] [--folder <dir>] [--profile <file>] [--search off|point|trailed|both]
                       [--auto-tune low|medium|high|maximum|off] [--report html|data|none] [--html] [--data-only]
                       [--again] [--on-quality-warning warn|stop] [--on-mask-error warn|stop]
                       [--on-auto-tune-error stop|use-profile] [--input-preparation convert|strict]
                       [--negative-values offset|clip] [--outliers stop|clip|preserve] [--gpu auto|gpu|cpu]
                       [--gpu-device <id>] [--max-category-items <n>] [--visualization <file>] [--site <IAU code>]
                       [--latitude <deg>] [--longitude <deg>] [--altitude <m>] [--workspace <folder>]
```

Runs detection through the shared detection operation (conversion, data-quality masks, sampled calibration/alignment check, Auto-Tune, detection and report):

- **Single folder without a workspace (`--folder <dir>`):** runs directly on one already-aligned folder with no `spacepixels_workspace.json` required or written. Uses `--profile <file>`, else your saved profile (`spacepixels_detection_profile.json`), else the built-in defaults. Works on any supported aligned images (not only `frame_*.fit`), with no workspace minimum-frame skip.
- **Workspace sessions (without `--folder`):** runs on each prepared session with at least the workspace's minimum of frames, using the workspace's profile (or `--profile <file>` for this run).

Defaults (the same in single-folder and workspace runs):

- `--auto-tune`: `maximum` (`low|medium|high|maximum|off`).
- `--on-auto-tune-error`: `stop` (`stop|use-profile`). With `stop`, a failed Auto-Tune fails the run; with `use-profile`, detection runs once with the profile as given and records the reason.
- `--on-quality-warning`: `warn` (`warn|stop`). `warn` records a sampled calibration or alignment warning in `warning` and goes on; `stop` ends the run before Auto-Tune and detection.
- `--on-mask-error`: `warn` (`warn|stop`). `warn` records an unreadable data-quality mask and detects without its areas; `stop` ends the run. Absence of masks is no error.
- `--report`: `html` (`html|data|none`; `--html` is `--report html`, `--data-only` is `--report data`). `data` writes only `report-data.json` and `detection_config.json`; `none` writes no report (`report` and `reportFile` are null).
- `--search`: follows the profile (`point` for a new profile); explicit `off`, `point`, `trailed`, or `both` (`both` runs the point search and then the short-trail search in one run and report).
- `--input-preparation`: `convert` (`convert|strict`). With `convert`, folders that are already unsigned 16-bit monochrome FITS run in place (including saved sidecars), while XISF, compressed `.fits.fz`, 32-bit FITS, signed/scaled 16-bit FITS and 16-bit RGB colour FITS are converted to unsigned 16-bit monochrome first. With `strict`, non-mono16 inputs fail.
- `--negative-values`: `offset` (`offset|clip`) adds a common offset to keep negative converted values, or sets them to zero.
- `--outliers`: `stop` (`stop|clip|preserve`) refuses values outside conversion headroom with a diagnostic, clips extremes, or preserves all finite values at reduced precision.

Saved sidecars in the detected folder (`sky_catalogue.json`, `plate_correction.json`, `solar_system.json`, `excluded_areas.json` — for example fetched from the GUI or `solve`) are picked up automatically.

Options for this run only, over your SpacePixels settings and the workspace's site: `--gpu auto|gpu|cpu` and `--gpu-device <id>` choose the compute for the faint-mover search, `--max-category-items <n>` limits the cards per finding category in an HTML report (0: all), `--visualization <file>` reads the rendering choices from a saved visualization file (`spacepixels_visualization.json`: stretch, animation speed, crop padding, report style sheet, enhanced stack), and `--site`, `--latitude`, `--longitude` and `--altitude` give the observing site where the frames do not.

Each run lists its `stages` in order (`preparation`, `masks`, `quality-warning`, `auto-tune`, `detection`, `report`), each with a `status` (`completed`, `skipped`, `warned`, `fallback`) and, except for a plain completion, a `message`. A run that a policy stopped has the status `stopped`, the `stage` that stopped it and its `problem`, with exit code 2.

When quality control finds frames that lost more than 1 mag of starlight against the session's clearest frames (clouds or haze), the run has a `transparencyWarning`; the frames are kept (see [the report's Transparency Check](MANUAL.md#transparency-check)).

Each session's report is saved as soon as its run finishes. Running `detect` again resumes: a run is skipped when the session already has a report that can stand for the request. That report must be newer than everything detection reads (the profile file, and the session's excluded areas, sky catalogue, plate correction and known-object predictions; for the predictions, when they were fetched, so objects that `identify` adds do not count). It must have been written by a run that asked for the same: each run leaves `run.json` beside its report with the search, the Auto-Tune level, a fingerprint of the profile's settings, the compute mode and device, and the report kind. A data-only report does not stand for `--report html`, an HTML one stands for both, and `--report none` always runs. And its requested faint-mover search(es) must have completed (for `both`, both point and trailed): a skipped or partial search runs again. Reports written before `run.json` existed are not reused. Up-to-date runs are listed in `upToDate` with their report and the status `already detected`. `--again` runs detection again.

```json
{
  "name": "vk2",
  "dataQualityMasks": "Data-quality masks were found for 8 of 8 frames and placed through the alignment's registration. Excluded from detection: the chip edges (left 22, right 31, bottom 45, top 27 pixels, ...) and 7 saturated stars and bleed trails, ...",
  "status": "detected",
  "runs": [
    {
      "search": "point",
      "autoTune": "maximum",
      "report": "detections_20261130_112949",
      "counts": { "inputFrames": 8, "rejectedFrames": 2, "excludedAreas": 11, "findings": 35, "faintMovers": 0 },
      "findingsByCategory": { "Single-frame streak": 7, "Single-frame anomaly": 28 },
      "stages": [
        { "stage": "preparation", "status": "completed" },
        { "stage": "masks", "status": "completed", "message": "Data-quality masks were found for 8 of 8 frames ..." },
        { "stage": "quality-warning", "status": "completed" },
        { "stage": "auto-tune", "status": "completed" },
        { "stage": "detection", "status": "completed" },
        { "stage": "report", "status": "completed" }
      ]
    }
  ]
}
```

### `objects`

```
spacepixels-cli objects [<session>...] [--report <detections folder>] [--ids <id,id,...>] [--measure-faint-movers]
                        [--workspace <folder>]
```

Lists the objects of each session's latest point report and its short-trail report (only the short-trail faint movers of the latter, since it repeats the point report's tracks), or of the report named. For each: kind, known-object status and names, frames, rate and direction, the faint-mover score, observations reduced against the Gaia-checked plate solution as the Asteroids & Comets window reduces them, and artefact flags:

- `satellite-trail line`: a short-trail faint mover sharing its direction (within 4°) with at least three others within 80 px across its line, that is, pieces of one trail;
- `stationary`: a faint mover whose signal stacks better without motion than with it;
- `edge`: within 25 px of the frame border.

Tracks are measured frame by frame. A faint mover's path is fitted, not measured: its observations are the sub-stacks measured in the window, if any, or are measured now with `--measure-faint-movers` (three sub-stacks along the path, read from the frames, so choose the objects with `--ids`).

```json
{ "report": "detections_20261130_112249", "id": "FM17", "kind": "faint mover", "status": "check", "frames": 59,
  "speedArcsecPerHour": 6.8, "score": 12.4801, "observationSource": "sub-stacks", "flags": [],
  "observations": [ { "time": "2022-08-28T07:39:10.728Z", "raDegrees": 356.5406816, "decDegrees": -2.177378,
                      "raSigmaArcsec": 0.0901, "decSigmaArcsec": 0.0901, "frame": 10, "x": 749.7726, "y": 2068.1529, "notes": "K" }, ... ] }
```

### `identify`

```
spacepixels-cli identify [<session>...] [--report <detections folder>] [--workspace <folder>]
```

**Identify all**, as in the Asteroids & Comets window, for the latest report of each search (or the one named). The predictions `solve` fetches stop at a magnitude limit, because every object in the field gets its own JPL Horizons request; an object fainter than that limit, or designated after the predictions were fetched, would look new. `identify` asks JPL and SkyBoT, **without a magnitude limit**, for every known object near the objects that are not Known yet (within 1′ at the middle of the session), so it asks few objects in any field. It then compares every object with the session's predictions with those added, by the report's rules, and marks **Possible** an object that no prediction confirms but that has a known object within 1′ whose motion agrees.

The changes are saved beside the report as later identifications (`later_identifications.json`), which `objects`, `link` and `export` read; the report's own files are not changed. The objects found are added to the session's predictions; that does not make the reports out of date for `detect`. Run `identify` again later: objects designated since are found then. Without session names, sessions without a report are skipped.

For each report: `objectsAskedAbout` (objects not Known), `knownObjectsNearby` (known objects JPL and SkyBoT listed near them, at any brightness), `addedToPredictions`, `changed` (each object's `id`, `from` and `to` status, `names` and `note`), `withoutKnownNearby` (objects with no known object within 1′ whose motion agrees), and `nearby` (for each object with known objects within 1′: name, V magnitude, offset and whether the motion agrees). When JPL's field search does not answer, nothing is changed and the session fails with exit code 4.

### `itf`

```
spacepixels-cli itf [<session>...] [--report <detections folder>] [--refresh] [--workspace <folder>]
```

Looks every object of the sessions' reports up in the MPC's Isolated Tracklet File, in one scan of the archive, as **Check MPC ITF…** does: tracklets of the same night within 30″ (with similar rate and direction), and tracklets of nights up to 15 days away near the object's straight-line path. Uses the copy SpacePixels keeps in your home folder, downloading it (about 130 MB) when it is missing or with `--refresh`; `itfSnapshot` gives its date.

```json
{ "session": "2022-08-28_B1i_VR_S13", "report": "detections_20261130_112249", "id": "T6",
  "sameNight": [ { "tracklet": "Iv9j1Q3", "observatory": "W84", "observations": 4, "deltaDays": 0.0, "offsetArcsec": 0.0316, ... } ],
  "nearbyNights": [ ... ] }
```

### `link`

```
spacepixels-cli link [<session>...] [--max-days <d>] [--max-rms <arcsec>] [--control <session>] [--all-pairs]
                     [--workspace <folder>]
```

Follows the objects of the sessions' latest reports across nights, all against all. Each object's one-night orbit (SpacePixels' built-in solver) is predicted to the time of every object of the other sessions. A pair is fitted together when the nights are at most `--max-days` apart (10), the prediction is within 0.5′ plus 0.35′ per day (for objects slower than 15″/h, a straight-line prediction counts too, since a one-night orbit of a distant object is nearly unconstrained), the rates agree within 6″/h or 35 %, and the directions within 25° (for objects moving 2″/h or more). Objects slower than 1″/h are not linked: over one night they cannot be told from fixed residuals, and on the DECam test data such pairs linked as often in the control as without it. Links whose joint fit has an RMS within `--max-rms` (0.35″) and that are each side's best are kept, and links sharing an object form groups across several nights. Faint movers without measured positions use three positions along their fitted path (`"positions": "fitted path"`); faint movers flagged stationary are left out.

`--control <session>` repeats the linking with that session's objects moved to the opposite side of its field (each mirrored about the session's mean position, keeping its motion): the links that remain are chance alignments. `--all-pairs` adds every gated pair with its joint RMS. The limits were measured on DECam survey data at 0.26″ per pixel; other telescopes may need others.

A group from the 2022 DECam test data, with the control on one session:

```json
"groups": [ { "nights": ["2022-08-23", "2022-08-24", "2022-08-28"], "known": false, "names": [],
              "members": [ { "key": "2022-08-23_B1m_VR_S29/detections_20261130_083551#T2", "kind": "track", "status": "no-known-match" },
                           { "key": "2022-08-24_B1m_VR_S29 aligned/detections_20261126_211115#T9", ... },
                           { "key": "2022-08-28_B1i_VR_S24/detections_20261130_113455#T6", ... } ] }, ... ],
"control": { "session": "2022-08-28_B1i_VR_S13", "linksWithItsObjects": 7, "chanceLinks": 0, "chance": [] }
```

### `orbit`

```
spacepixels-cli orbit <session/report#id>... [--at <time,time,...>] [--workspace <folder>]
```

Fits one orbit to the named objects together (their keys as `link` and `objects` give them) and predicts it at the UTC times given (ISO 8601) for the workspace's site, with the motion and the uncertainty ellipse.

```json
"orbit": { "epoch": "2022-08-25T19:20:15.966Z", "aAu": 3.1453, "e": 0.0973, "iDegrees": 8.0673, "rmsArcsec": 0.0477 },
"predictions": [ { "time": "2022-08-26T07:00:00Z", "raDegrees": 356.707568, "decDegrees": -1.837065, "motionArcsecPerHour": 26.178,
                   "positionAngleDegrees": 261.5983, "uncertainty": { "semiMajorArcmin": 0.0141, "semiMinorArcmin": 0.012, "paDegrees": 109.3291 } } ]
```

### `coverage`

```
spacepixels-cli coverage <session/report#id>... [--sessions <name,name,...>] [--workspace <folder>]
```

Fits one orbit to the named objects and says in which frames of the sessions (all, or those named) it falls: how many frames, and the pixel position at the first and last of them. Sessions it misses are not listed.

### `recover`

```
spacepixels-cli recover <session/report#id>... --session <name> [--radius <arcsec>] [--workspace <folder>]
```

Looks for the named objects in one session along their joint orbit, for a session where they were not detected, for example a short visit of three frames. The object's path is predicted in every frame, and JTransient's [path search](../JTransient/ALGORITHM.md#22-path-search), the faint-mover search narrowed to that one path, looks along it: the frames are prepared exactly as for the faint-mover search (when the frames' transparency varies more than the profile's `faintMoverCloudSpread`, the static sky scaled to each frame's transparency, so clouds leave no faint stars behind; each frame's local background and noise; star cores; the excluded areas and a 25 px border masked; a filter of the star width), and the path is stacked at every whole-pixel offset within the radius (the prediction's uncertainty plus 3″, between 5″ and 60″, unless `--radius` gives it). The score is the stack over the noise of the same path stacked across the region, with no frame counting more than the path's typical frame plus three frame noises, so a residual in one frame cannot make a detection. The same search runs at up to four control places 400 px away on the same frames.

The output gives the signal-to-noise (`snr`), the controls' (`controlSnr`), the offset from the prediction, and the position found (pixel, sky position and time of the middle frame), which can be added to the object's observations. `verdict` is `found` at 5 or more and at least 2 above every control, `possible` at 4 or more and 1 above, else `not found`; the path must lie in at least three frames. The controls measure what noise reaches over the offsets tried: on 53 searches in DECam sessions the highest control was 3.1 (median), 2 to 5 in most, and up to 12 with a 50″ radius. On the 2022 DECam test data, T9 was found on a 3-frame visit (8.8, controls up to 2.8, 0.3″ from the prediction), the orbit of T2, T9 and T6 found it on another 3-frame visit that the earlier version had missed (15.9, controls up to 3.2), and the known 754106 was found on 23 May 2023 through cloud (82, controls up to 3.6). A bright object scores lower than its signal-to-noise in a single frame suggests, since each frame is clipped at 5 noise units, as in the faint-mover search.

```json
{ "session": "2022-08-27_B1i_VR_S24", "framesOnPath": 3, "searchRadiusArcsec": 5.0, "uncertaintySemiMajorArcsec": 0.8517,
  "starWidthPixels": 4.6187, "snr": 8.778, "offsetArcsec": 0.263, "controlSnr": [2.837, 2.8478, 1.9667], "verdict": "found",
  "position": { "frame": "frame_000002.fit", "time": "2022-08-27T09:58:01.865Z", "x": 1006.7107, "y": 3935.8645,
                "raDegrees": 356.518015, "decDegrees": -1.866604 } }
```

### `stamps`

```
spacepixels-cli stamps [<session>...] --ids <id,id,...> [--report <detections folder>] [--size <pixels>]
                       [--workspace <folder>]
```

Writes a PNG per object into the prepared session's `stamps` folder: cut-outs of `--size` pixels (64) around the object in the first, middle and last frames of its path, and the mean of all its frames shifted along the path, which shows a faint mover. Each tile is stretched from 2σ below to 8σ above its median, with the frames' first row at the bottom, as FITS stores it.

### `export`

```
spacepixels-cli export <session/report#id>... --out <file.psv> [--all-observations] [--workspace <folder>]
```

Writes the objects' observations as an MPC ADES PSV file: six observations spread over each object's arc, as the Asteroids & Comets window chooses them, or all with `--all-observations`. Faint movers are measured in sub-stacks when the window has not measured them. A known numbered or provisionally designated object is named so; any other gets a tracklet ID unique within its night. The submitter, observers, measurers and telescope come from your SpacePixels settings; `problems` lists what the MPC's checks would reject (for example a missing submitter), and the file is written as it is.

### `board`

```
spacepixels-cli board <name> [--title <text>] [--remove <panel>] [--workspace <folder>]
spacepixels-cli board <name> <session/report#id>... --panel <id> [--sessions <name,name,...>] [--frames <n>]
                      [--size <pixels>] [--no-stack] [--title <text>] [--note <text>] [--workspace <folder>]
spacepixels-cli board <name> --panel <id> --picture <png or jpeg> [--title <text>] [--note <text>] [--workspace <folder>]
```

Writes and reads an [agent board](#agent-boards): `boards/<name>.board.json` in the workspace, or the file given (a path, or a name ending in `.board.json`).

- **With objects**, adds a blink panel, or replaces the panel with the same `--panel` id, that follows the objects along their joint orbit. The orbit is the one `coverage` fits. In every session where it falls in the frames (all sessions, or those in `--sessions`), `--frames` cut-outs (3) are spread over those frames and centred on the prediction. Sessions are ordered by time, and the labels say where the object was detected and where it is predicted, with the uncertainty. After each session's cut-outs comes a stacked one: up to 40 of the session's frames on the path, averaged along the orbit, where a faint mover too faint for one frame shows. `--no-stack` leaves the stacks out. The size is 64 px, or larger when the prediction is uncertain, unless `--size` gives it. The panel's note gives the orbit, unless `--note` gives one.
- **With `--picture`**, adds a picture panel (PNG or JPEG), for example a plot or a sheet of `stamps`.
- **Otherwise**, lists the board's panels with the user's marks and comments, whether a panel changed after it was marked, the marks of removed panels, and what cannot be shown (a missing session, frame or picture, a centre outside its frame). The exit code is 2 when something cannot be shown. `--remove` takes a panel off, and its mark stays in the review file; `--title` sets the board's title.

```json
{ "board": ".../boards/candidates-2026-12-01.board.json", "title": "DECam candidates", "marked": 1, "unmarked": 1,
  "panels": [ { "id": "2022-T9", "title": "T9 over four nights", "kind": "blink", "cutouts": 12, "mark": "real",
                "comment": "stays centred on all four nights", "markedAtUtc": "2026-12-01T14:02:31Z", "changedSinceMarked": false },
              { "id": "2024-FM19", "title": "FM19 + FM16", "kind": "blink", "cutouts": 9 } ],
  "marksOfRemovedPanels": [], "problems": [] }
```

## Agent boards

A board is how an agent shows its results to the user in SpacePixels, and how the user's verdicts get back to the agent ([feature request F38](FEATURE-REQUESTS.md#f38-agent-board-the-agent-shows-results-and-the-user-reviews-them)). The agent writes the board file, with `board` or directly. The user opens it from **Agent ▾ → Open board…** in the main window, with no session open, and marks each panel. The marks are saved in a separate review file, so the agent never overwrites the user's marks and the user never changes the agent's panels. The window reads the board again whenever its file changes, so panels appear while the agent works.

### The board file

`<name>.board.json`, UTF-8 JSON:

```json
{
  "version": 1,
  "title": "DECam candidates, 2026-12-01",
  "workspace": null,
  "panels": [
    { "id": "2022-T9", "title": "T9 over four nights", "note": "Linked on 23, 24 and 28 Aug; found again on 27 Aug at SNR 35.",
      "blink": { "size": 64, "frameMillis": 500,
                 "cutouts": [ { "session": "2022-08-23_B1m_VR_S29", "frame": "frame_000004.fit", "x": 1021.4, "y": 3502.7,
                                "label": "23 Aug · detected as T2" },
                              { "session": "2022-08-27_B1i_VR_S24", "frame": 2, "x": 1006.7, "y": 3936.9, "size": 96 } ] } },
    { "id": "lightcurve", "title": "T9 brightness", "picture": "t9_lightcurve.png" }
  ]
}
```

| Field | Meaning |
|---|---|
| `version` | 1. |
| `title` | The board's title. |
| `workspace` | Optional: the folder session names are relative to (absolute, or relative to the board's folder). When absent: the nearest folder above the board with `spacepixels_workspace.json`, else the board's folder. |
| `panels` | In the order the user reviews them. Each has a unique `id` (marks refer to it), a `title`, the agent's `note`, and either `picture` or `blink`. |
| `picture` | A PNG or JPEG file, absolute or relative to the board's folder. |
| `blink.cutouts` | Squares cut from frames, shown one after another. `session` is a session folder name in the workspace or a path; its frames are the session's prepared frames (`frame_*.fit`), as `prepare` writes them. `frame` is a number (1 is the first frame in name order, as reports number them) or a file name. `x`, `y` are the centre in that frame's pixels, as reports, `coverage` and `recover` give positions. `size` is in pixels (16 to 512). `label` is shown with the cut-out. |
| `cutouts[].stack` | Optional: a list of `{ "frame", "x", "y" }` in the same session. The cut-out is then the mean of those frames, each cut centred on its own position after subtracting its median, so an object moving along those positions adds up while the stars smear out. `frame`, `x` and `y` of the cut-out give the reference the centre ticks follow. |
| `blink.size`, `blink.frameMillis` | The cut-outs' size when they give none (64), and how long each is shown (500 ms, 50 to 10000). |

Every cut-out, single or stacked, has the same fixed stretch, from 2σ below to 8σ above its own median (σ from the median absolute deviation), with the frame's first row at the bottom, as FITS stores it; `stamps` uses the same. Nothing is resampled: cut-outs of frames with different pixel scales show different sky areas. Cut-outs are enlarged by whole factors, so pixels stay square. The window marks the centre with two ticks that leave it clear, and can show every cut-out side by side.

### The review file

`<name>.review.json` beside the board, written only by the Board window:

```json
{
  "version": 1,
  "board": "candidates-2026-12-01.board.json",
  "marks": {
    "2022-T9": { "mark": "real", "comment": "stays centred on all four nights", "markedAtUtc": "2026-12-01T14:02:31.120Z",
                 "panelTitle": "T9 over four nights", "panelFingerprint": "5d41a0c2" }
  }
}
```

`mark` is `real`, `artefact`, `unsure`, or null when the user only commented. `panelFingerprint` is the CRC-32 of the panel's JSON when it was marked. If the agent changes the panel later, the mark is shown as out of date, and `board` reports `changedSinceMarked`. A mark stays when its panel is removed. In the window, the keys 1, 2 and 3 mark a panel, 0 clears the mark, N goes to the next unmarked panel, Up and Down move between panels, Left and Right step through the cut-outs, and Space plays or pauses.

## Output and exit codes

Every document has `schemaVersion` (1), `command`, `version`, and `exitCode`; commands on sessions add `workspace`, `site` and one entry per session in `sessions`, with `status` and, when a session failed, `problem` and its own `exitCode`. A failure before any session is worked on gives `problem` at the top.

| Code | Meaning |
|---|---|
| 0 | Done: every session succeeded or was skipped for a stated reason. |
| 1 | An unexpected error; `problem` says what. |
| 2 | Invalid input: an unknown command, option, value or session name. |
| 3 | A setting or an earlier step is needed: no workspace, no Siril, a session not prepared yet. |
| 4 | An external service or tool failed: Siril, the plate solver, the catalogue or the predictions. |
| 5 | Some sessions failed and others succeeded; each entry says which. |

## A whole search

```
spacepixels-cli init survey
spacepixels-cli prepare --workspace survey
spacepixels-cli solve --workspace survey
spacepixels-cli detect --workspace survey
spacepixels-cli inventory --workspace survey
spacepixels-cli link --workspace survey --control <one session>
spacepixels-cli itf --workspace survey
spacepixels-cli objects <session> --ids <id,...> --measure-faint-movers --workspace survey
spacepixels-cli coverage <session/report#id>... --workspace survey
spacepixels-cli stamps <session> --ids <id,...> --workspace survey
spacepixels-cli board candidates <session/report#id>... --panel <id> --workspace survey
spacepixels-cli board candidates --workspace survey
spacepixels-cli export <session/report#id>... --out candidates.psv --workspace survey
```

`link` finds the objects seen on several nights; `itf` says which of them the MPC already has as unidentified tracklets, and the status says which are known asteroids; `coverage` shows where a linked object's orbit falls in other sessions, for example a short visit where it was too faint to be detected on its own; `stamps` gives pictures to judge a candidate by eye; `board` puts the candidates in front of the user as blinks that follow each orbit, and reads back the user's verdicts; `export` writes the observations to report.

Run one command at a time per workspace: detection uses a lot of memory, and two commands writing the same session would compete. The launcher's memory limit is set like the batch detection launcher's.
