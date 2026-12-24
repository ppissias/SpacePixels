# SpacePixels command line

`spacepixels-cli` runs SpacePixels without the window — on a single observing-session folder or over a multi-session workspace — for a person working in a terminal, a script, or an AI agent. It handles single-folder detection (with automatic format conversion), full single-session workspaces, and multi-session batch searches across nights.

Each command does one step for every session (or the sessions you name), with the same services the window and the [Java API](API.md) use: the import and **Align with Siril**, plate solving, the Gaia catalogue and plate correction, the known asteroids and comets, the data-quality masks and detection. Every command:

- asks no questions: every choice the window would ask about is an option or a documented default;
- prints one JSON document to standard output (UTF-8), and its progress to standard error (`help` and `context --text` print text);
- skips work that is already done, so an interrupted run can simply be started again;
- ends with an exit code (below).

The command line is new in 2026.12-01 ([feature request F04](FEATURE-REQUESTS.md#f04-command-line-for-asteroid-searches-by-ai-agents)). An AI agent the user starts on a session with [`context`](#context) finds what it needs to know in [For agents](#for-agents).

### Arguments from a file

An argument `@<file>` is replaced by the file's lines, one argument per line: `spacepixels-cli @board-args.txt`. The file is UTF-8 text; blank lines are skipped, and lines are otherwise taken as written, without quoting and without reading further `@` files. `@@text` gives an argument that starts with `@`. Files and ordinary arguments can be mixed: `spacepixels-cli board candidates @panel.txt --workspace <folder>`.

On Windows, put any argument that contains `"` in such a file. The installer's `spacepixels-cli.exe` splits an argument at its quotes and joins the arguments after it. The archive's `spacepixels-cli.bat` passes them on, but with an odd number of `"`, `cmd` can take `&`, `|`, `<` or `>` in the text as its own instructions. A `--note` or `--title` with arcseconds (`0.048"`) is the usual case.

## The workspace

A workspace is either a single session folder holding calibrated frames directly, or a parent folder whose subfolders each hold one **session** (the calibrated frames of one detector over one night or one block of a night). Single-folder detection (`detect --folder <dir>`) also runs directly on any aligned folder without creating a workspace.

```
sessions/                             the workspace (init sessions)
  spacepixels_workspace.json          its settings, written by init
  2026-08-28_field_A/                 a session: calibrated frames (.fits, .fits.fz, .fit, .xisf)
    light_0001.fits.fz
    ...
    dq_masks/                         optional: each frame's data-quality mask
  2026-08-24_field_A_aligned/         a session already prepared by SpacePixels (frame_*.fit)
```

What SpacePixels assumes:

- **Frames are calibrated.** There is no bias, dark or flat step; use the window's **Prepare Frames** for that.
- **Supported formats.** XISF (mono or RGB, int or float), compressed FITS (`.fits.fz`, 16-bit or 32-bit, mono or colour), 32-bit FITS, signed/scaled 16-bit FITS, 16-bit RGB colour FITS and unsigned 16-bit monochrome FITS are automatically converted to unsigned 16-bit monochrome when needed, as in the window. Raw undebayered Bayer colour frames (`BAYERPAT`) are refused; prepare them first with **Prepare Frames**.
- **Frames are aligned by `prepare`** with Siril. A folder that already holds aligned frames written by SpacePixels (`frame_*.fit`) is used as it is.
- **Data-quality masks**, when there are any, are in a `dq_masks` folder inside the session (or up to three folders above the prepared frames). See [Excluded areas](MANUAL.md#excluded-areas).
- **Two sessions with the same first exposure and detector may hold the same frames** (a raw folder and its aligned copy, a preview subset). The prepared one counts, else the one with the most images; another is listed as a duplicate and skipped when every one of its exposures (time and detector) is among the kept one's. A session with an exposure of its own stays a session.
- Folders whose names start with `_`, `prepared_`, `spacepixels_prepared_` or `detections_`, and `dq_masks`, are never sessions.

Prepared frames (`frame_*.fit`) and `preparation.json` are written into `prepared_<timestamp>` directly inside the session folder (intermediate conversion and Siril working folders are removed unless `prepare --keep-intermediates` is passed), with the sky catalogue, plate correction, predictions, excluded areas and detection reports stored beside them. Sessions that already directly hold aligned unsigned 16-bit monochrome `frame_*.fit` files are used in place.

## Settings

`init` writes `spacepixels_workspace.json` in the workspace:

| Setting | Default | Meaning |
|---|---|---|
| `observatoryCode`, `latitude`, `longitude`, `altitude` | the site selected in your SpacePixels settings | The observing site, for the known-object predictions. Output names the observatory code only, never the coordinates. |
| `profile` | your saved detection profile (`spacepixels_detection_profile.json` in your home folder) | The detection profile `detect` uses. |
| `minimumFrames` | 6 | Sessions with fewer frames are not detected on (Auto-Tune needs frames left after quality control), and are prepared only when named. |
| `exclude` | none | Session folder names to leave out; edit the file to set it. |

Other settings come from your SpacePixels settings, read but never changed: the Siril path, the plate solvers and the Astrometry.net key, the catalogue depth, and optional ESA Gaia Archive credentials (`esaGaiaUsername` / `esaGaiaPassword`).

## Commands

The commands after `init` find the workspace in the current folder or a folder above it, or in the folder given with `--workspace <folder>`. Session names are the subfolder names; without names, a command works on every session. `spacepixels-cli help <command>` prints a command's options.

### `init`

```
spacepixels-cli init <folder> [--site <IAU code>] [--latitude <deg>] [--longitude <deg>] [--altitude <m>]
                              [--profile <detection profile .json>] [--min-frames <n>]
```

Makes `<folder>` a workspace and lists its sessions, as `inventory` does. When `<folder>` holds image files directly, it becomes a single-session workspace; otherwise each subfolder with images is a session. Running it again changes only the settings given. The site comes from your SpacePixels settings unless given; when an IAU `--site <IAU code>` is given without coordinates that belong to it (a new workspace for another observatory, or a changed code), that code's own place is looked up from JPL Horizons, or from a saved observing site of your settings with the same code when the service cannot be reached. Another site's coordinates are never copied to a code; the workspace's `spacepixels_workspace.json` keeps them and your `spacepixels_app.json` is never changed.

### `inventory`

```
spacepixels-cli inventory [--workspace <folder>]
```

Lists every session: its images (time span, exposure, filter, instrument, detector, field centre), its data-quality masks, where it was prepared and how many frames that kept, its products and their provenance (plate solution, catalogue depth, plate correction, known-object predictions with their depth and date), its excluded areas (drawn and derived from masks), the frames the user excluded (`excludedFrames`, when any), its detection reports with their counts, and `next`: the step it needs (`prepare`, `solve`, `detect`, `done`, or `none: …` with the reason). An excerpt:

```json
{
  "name": "2026-08-28_field_A",
  "images": 65,
  "start": "2026-08-28T07:14:40.000000",
  "exposureSeconds": 120.0,
  "detector": "CCD1",
  "fieldCentre": { "decDegrees": 12.5000, "raDegrees": 180.2500 },
  "dataQualityMasks": 65,
  "prepared": "prepared_20261129_222243",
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
spacepixels-cli prepare [<session>...] [--siril <siril-cli>] [--align siril|spacepixels] [--negative-values offset|clip]
                        [--outliers stop|clip|preserve] [--keep-intermediates] [--workspace <folder>]
```

Converts each session's supported frames (XISF, compressed `.fits.fz`, 32-bit FITS, signed/scaled 16-bit and RGB colour FITS) to unsigned 16-bit monochrome FITS when needed, aligns them with Siril, and places the final aligned unsigned 16-bit monochrome frames (`frame_*.fit`) together with `preparation.json` and Siril's `preparation.log` in a `prepared_<timestamp>` folder directly inside the session folder. It is the same preparation, with the same folders, as the window's import. Intermediate conversion and Siril working folders are removed once complete unless `--keep-intermediates` is passed. Every frame's alignment is checked first (each frame registered by its stars on a reference frame from the middle of the session; aligned when none is off by more than 1 px anywhere). A frame whose stars could not be matched but that quality control rejects anyway (with default settings, for example smeared by a tracking error) is named in the decisions and does not count. Frames that are not aligned, or whose stars could not be matched, are aligned with Siril, or, without Siril, by SpacePixels itself on the stars (monochrome frames; raw colour frames need Siril). `--align spacepixels` uses SpacePixels' alignment even when Siril is available; `--align siril` insists on Siril and fails without it. Aligned sessions need neither. Ready, aligned frames are used in place, with a `preparation.json` recording the check. Raw Bayer colour frames are refused. `--negative-values offset|clip` (default: `offset`) and `--outliers stop|clip|preserve` (default: `stop`) control pixel scaling during conversion, matching the Java API. The output lists every decision taken, any frames Siril's registration left out, and, under `masks`, what the frames' data-quality masks excluded (applied once, as at the window's import). Siril's path comes from your settings unless `--siril` gives it. Sessions already prepared (holding a completed `prepared_<timestamp>` folder, frames used in place with a completed `preparation.json`, or directly holding unsigned 16-bit monochrome `frame_*.fit` frames) are left as they are; sessions with fewer images than the minimum are prepared only when named.

```json
{
  "name": "2026-08-28_field_A",
  "status": "prepared",
  "prepared": "prepared_20261130_112436",
  "frames": 8,
  "decisions": [
    "Converted to 16-bit monochrome: _spacepixels_prepared_mono16_20261130_112400",
    "Aligned with Siril: 8 frames",
    "Removed 2 intermediate preparation folders"
  ]
}
```

### `solve`

```
spacepixels-cli solve [<session>...] [--solver <solver,solver,...>] [--gaia dr3|dr4] [--workspace <folder>]
```

For each prepared session: plate solves one frame, fetches the Gaia catalogue and measures how deep the frames reach, fits the plate correction to the Gaia stars, and fetches the known asteroids and comets for the workspace's site to that depth. A step whose product exists is skipped, except predictions shallower than the frames reach, or made for another field, time span or site (for example after the workspace's site was corrected for frames without one in their headers), which are fetched again, and a catalogue or plate correction whose Gaia release differs from an explicit `--gaia` request. `--gaia` chooses `dr3` (default, epoch J2016.0; required for MPC ADES export) or `dr4` (opt-in, epoch J2017.5). Switching a session's Gaia release fetches the requested release from same-release providers only (ESA Gaia Archive and ARI Heidelberg for DR4) and refits its plate correction; if all providers for the requested release fail, any previous usable catalogue is kept and reported. A session that `prepare` left out for having fewer images than the workspace's minimum is skipped too, unless it is named. When JPL's field search does not answer, the known-object list would be incomplete: the saved predictions are kept, `solarSystem` says `failed: …` and the session fails with exit code 4, so running `solve` again later fetches them. Problems with the other services (the near-Earth object search, SkyBoT, Horizons) are listed in `solarSystemProblems`; what they answered is kept. `skyCatalogueSeconds` and `solarSystemSeconds` give the seconds each fetch question took, keyed `service: question` (for example `"JPL SB-Ident: Field search": 212.3`), including waits and repeated requests; `JPL Horizons: Positions` is the total for all objects.

`--solver` names the plate solver: `astrometry-net` (the online service, with the key in your settings; the default), `local` (a server on your computer that offers the Astrometry.net API, at the address in your settings) or `astap` (ASTAP, at the path in your settings). Several, comma-separated, are tried in that order until one solves the frame: `--solver astap,astrometry-net` tries ASTAP first and the online service when ASTAP fails. When more than one was tried, `solverAttempts` lists each one's outcome, for example `"local: failed: could not connect to the solver"`, `"astap: failed: no solution found"`, `"astrometry-net: solved"`; when none solves it, the session fails with exit code 4 and `"plateSolution": "failed with local, astap"`.

```json
{
  "name": "2026-08-28_field_A",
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
- **Workspace sessions (without `--folder`):** runs in place on each prepared unsigned 16-bit monochrome session (`prepared_<timestamp>` or unsigned 16-bit monochrome `frame_*.fit` directly in the session folder; run `prepare` first if not prepared) with at least the workspace's minimum of frames, using the workspace's profile (or `--profile <file>` for this run). All saved sidecars and reports live inside that single prepared folder.

Defaults (the same in single-folder and workspace runs):

- `--auto-tune`: `maximum` (`low|medium|high|maximum|off`).
- `--on-auto-tune-error`: `stop` (`stop|use-profile`). With `stop`, a failed Auto-Tune fails the run; with `use-profile`, detection runs once with the profile as given and records the reason.
- `--on-quality-warning`: `warn` (`warn|stop`). `warn` records a sampled calibration or alignment warning in `warning` and goes on; `stop` ends the run before Auto-Tune and detection.
- `--on-mask-error`: `warn` (`warn|stop`). `warn` records an unreadable or unplaceable data-quality mask as a `warned` `masks` stage and detects without its areas; `stop` stops the run at the `masks` stage (exit code 2). Absence of masks is no error (`skipped`).
- `--report`: `html` (`html|data|none`; `--html` is `--report html`, `--data-only` is `--report data`). `data` writes only `report-data.json` and `detection_config.json`; `none` writes no report (`report` and `reportFile` are null).
- `--search`: follows the profile (`point` for a new profile); explicit `off`, `point`, `trailed`, or `both` (`both` runs the point search and then the short-trail search in one run and report).
- `--input-preparation` (`--folder` only): `convert` (`convert|strict`). With `convert`, folders that are already unsigned 16-bit monochrome FITS run in place (including saved sidecars), while XISF, compressed `.fits.fz`, 32-bit FITS, signed/scaled 16-bit FITS and 16-bit RGB colour FITS are converted to unsigned 16-bit monochrome first. With `strict`, non-mono16 inputs fail.
- `--negative-values` (`--folder` only): `offset` (`offset|clip`) adds a common offset to keep negative converted values, or sets them to zero.
- `--outliers` (`--folder` only): `stop` (`stop|clip|preserve`) refuses values outside conversion headroom with a diagnostic, clips extremes, or preserves all finite values at reduced precision.
  (Passing `--input-preparation`, `--negative-values` or `--outliers` to workspace `detect` without `--folder` fails with exit code 2; use `prepare` for workspace sessions.)

Saved sidecars in the detected folder (`sky_catalogue.json`, `plate_correction.json`, `solar_system.json`, `excluded_areas.json` — for example fetched from the GUI or `solve`) are picked up automatically.

Options for this run only, over your SpacePixels settings and the workspace's site: `--gpu auto|gpu|cpu` and `--gpu-device <id>` choose the compute for the faint-mover search, `--max-category-items <n>` limits the cards per finding category in an HTML report (0: all), `--visualization <file>` reads the rendering choices from a saved visualization file (`spacepixels_visualization.json`: stretch, animation speed, crop padding, report style sheet, enhanced stack), and `--site`, `--latitude`, `--longitude` and `--altitude` give the observing site where the frames do not.

Each run lists its `stages` in order (`preparation`, `masks`, `quality-warning`, `auto-tune`, `detection`, `report`), each with a `status` (`completed`, `skipped`, `warned`, `fallback`) and, except for a plain completion, a `message`. A run that a policy stopped has the status `stopped`, the `stage` that stopped it and its `problem`, with exit code 2.

When quality control finds frames that lost more than 1 mag of starlight against the session's clearest frames (clouds or haze), the run has a `transparencyWarning`; the frames are kept (see [the report's Transparency Check](MANUAL.md#transparency-check)).

When kept frames produced far more single-frame detections than the session's usual (more than 10, more than 5 times the median and more than the median plus 10 robust standard deviations; detections along one straight line, a trail, count once), the run has a `frameCheck` and the log names the frames. Such frames usually have a glow, haze or banding of their own. Nothing is excluded: the run writes `frame-check.board.json` beside its report, with one panel per frame (the frame less the median stack, its detections circled), for the user to mark Exclude or Keep in SpacePixels; then [`exclude --board`](#exclude) leaves the marked frames out, and `detect` runs again.

```json
"frameCheck": { "usualPerFrame": 2.0, "limit": 12.0,
  "flagged": [ { "frame": 63, "file": "Light_063.fit", "detections": 107, "events": 107, "skyStructure": 3.41, "unevenSky": true } ],
  "board": ".../detections_20261204_182205/frame-check.board.json",
  "excludeCommand": "spacepixels-cli exclude --folder \".../frames\" --board \".../frame-check.board.json\"" }
```

Each session's report is saved as soon as its run finishes. Running `detect` again resumes: a run is skipped when the session already has a report that can stand for the request. Each run leaves a version-2 `run.json` beside its report recording the search, Auto-Tune level and candidate-frame limit, fingerprints of the profile settings, compute mode/device, visualization/report options (`--max-category-items`, `--visualization`), observing site, and fast metadata fingerprints of the frames, `dq_masks/`, `preparation.json`, excluded areas and frames, sky catalogue, plate correction, and when known-object predictions were fetched (so objects added later by `identify` do not invalidate reports), plus the policy-governed outcomes (`qualityWarned`, `maskWarned`, `autoTuneFallback`). A report is reused only when all settings and input fingerprints match, its report kind is at least as full (`data` is satisfied by `data` or `html`, `html` only by `html`, and `--report none` always runs), its requested faint-mover search(es) completed, and its recorded outcomes satisfy the requested policies (a clean run satisfies `stop`, whereas a warned quality/mask run or Auto-Tune fallback will not be reused under `stop`). Reports without a version-2 `run.json` are run again once. Up-to-date runs are listed in `upToDate` with their report and the status `already detected`. `--again` runs detection again.

```json
{
  "name": "2026-08-28_field_A",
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

Lists the objects of each session's latest covering reports (or of the single report named with `--report`). Without `--report`, ordinary tracks (`T#`), point faint movers (`FM#`) and trailed faint movers (`FT#`) are resolved independently across reports, preferring completed faint-mover searches over partial ones so a later `off`, single-mode or partial run never hides completed findings of another kind. Tracks come from the latest report. An older report's faint movers are taken only when it was detected from the same frames, frames left out and excluded areas as the latest one, so a search from before a frame was excluded cannot bring back what that frame produced; `reportNotes` (also in `identify` and `link`) names a report left out this way, and one too old to record what it was detected from, which is used. For each: kind, known-object status and names, frames, rate and direction, the faint-mover score, observations reduced against the Gaia-checked plate solution as the Asteroids & Comets window reduces them, and artefact flags:

- `satellite-trail line`: a short-trail faint mover sharing its direction (within 4°) with at least three others within 80 px across its line, that is, pieces of one trail;
- `stationary`: a faint mover whose signal stacks better without motion than with it;
- `edge`: within 25 px of the frame border;
- `weak signal`: not an artefact flag but a note: a faint mover scoring below 10 with no known-object match is close to the detection limit, so confirm it on another night before reporting. It blocks nothing.

Tracks are measured frame by frame. A faint mover's path is fitted, not measured: its observations are the saved sub-stacks, if any, or are measured now with `--measure-faint-movers` (three sub-stacks along the path, read from the frames, so choose the objects with `--ids`). A measurement made now is saved beside the report (`mpc_measurements.json`), as the Asteroids & Comets window saves its own (`observationSource` is then `sub-stacks, saved`), so `link`, `orbit`, `coverage`, `board` and `export` use the measured places from then on instead of the fitted path, and the window shows them. Saved sub-stacks are never replaced: to measure again, measure in the window. `export` saves a measurement it makes in the same way. Close the object's report in the window first: the window keeps the measurements it opened with and would write them back.

```json
{ "report": "detections_20261130_112249", "id": "FM17", "kind": "faint mover", "status": "check", "frames": 59,
  "speedArcsecPerHour": 6.8, "score": 12.4801, "observationSource": "sub-stacks", "flags": [],
  "observations": [ { "time": "2026-08-28T07:39:10.728Z", "raDegrees": 180.2512000, "decDegrees": 12.481000,
                      "raSigmaArcsec": 0.0901, "decSigmaArcsec": 0.0901, "frame": 10, "x": 749.7726, "y": 2068.1529, "notes": "K" }, ... ] }
```

### `identify`

```
spacepixels-cli identify [<session>...] [--report <detections or recovery folder>] [--object <name>] [--again] [--workspace <folder>]
```

**Identify all**, as in the Asteroids & Comets window, for the latest report of each search (or the one named). The predictions `solve` fetches stop at a magnitude limit, because every object in the field gets its own JPL Horizons request; an object fainter than that limit, or designated after the predictions were fetched, would look new. `identify` asks JPL and SkyBoT, **without a magnitude limit**, for every known object near the objects that are not Known yet (within 1′ at the middle of the session), so it asks few objects in any field. It then compares every object with the session's predictions with those added, by the report's rules, and marks **Possible** an object that no prediction confirms but that has a known object within 1′ whose motion agrees.

The changes are saved beside the report as later identifications (`later_identifications.json`), which `objects`, `link` and `export` read; the report's own files are not changed. The objects found are added to the session's predictions; that does not make the reports out of date for `detect`. Run `identify` again later: objects designated since are found then. Each run is recorded beside the report (`identification_checks.json`: check coverage, exact checked objects, query inputs, partial warnings, and the nearby known-object matches), so `export` can tell an object that was never checked and opening the report in **Asteroids & Comets** restores the match details offline. Without session names, sessions without a report are skipped.

With `--report recovery_<time>`, a night kept in the Follow-up planner's **Search a session** tab, `identify` asks instead about the known objects within 1′ of the find, as that tab does after keeping it. The answer is recorded in the recovery report, which the export reads: `known` words it, `exportable` says whether the night can now be exported, and `notExportedBecause` says why not. A known object that moves as the find does blocks the export, unless it is the object the recovery is linked to, as identified. The find is then looked up in the MPC's Isolated Tracklet File, as [`itf`](#itf) does for detected objects, and `itf` words the answer: a matching tracklet of the same night blocks the export, because someone has reported it already. When the tracklet file could not be fetched, `itfProblem` says why, the known-object answer is kept, and the exit code is 5 (partial).

With `--object <name>`, a linked object kept in `objects/<name>.object.json`, `identify` runs the same two checks, the 1′ no-magnitude-limit JPL and SkyBoT check and the Isolated Tracklet File check, for every confirmed recovered visit and writes the outcome back into `objects/<name>.object.json` so [`export`](#export) can verify it under the same rules as `recovery_<time>` reports. Visits that already have a completed clean check are kept (`status: "existing"`) unless `--again` is passed. Each visit in `visits` reports `knownObjectsChecked`, `known`, `itf`, `itfCheckedUtc`, `exportable`, and (when blocked) `notExportedBecause`.

Both checks compare motions, and a visit measured at a single place (`object --measure`, one click on a board) does not show one. It gets the motion of the object's orbit there, fitted to all its nights (`motionFrom: "orbit"`). Object files written by version 2026.12-02 or earlier hold a motion of 0″/h for such a visit, so its known-object check could not find an object that moves: `identify --object` corrects the motion and makes both checks again. When no orbit passes through the place, the motion stays unknown: any known object within 1′ then counts as a possible match and blocks the export, and tracklets are compared by position only (20″).

JPL and SkyBoT are asked once per session, about the objects of all its reports together. Their field searches are always asked, since objects designated since are found that way; an object whose JPL Horizons positions the session's predictions already hold (for the same site and span) keeps them instead of being asked again. For the session: `fetchSeconds` (the seconds each question took, as in `solve`) and `problems`. For each report: `objectsAskedAbout` (objects not Known), `knownObjectsNearby` (the known objects, at any brightness, within 1′ of them), `addedToPredictions`, `changed` (each object's `id`, `from` and `to` status, `names` and `note`), `withoutKnownNearby` (objects with no known object within 1′ whose motion agrees), and `nearby` (for each object with known objects within 1′: name, V magnitude, offset and whether the motion agrees). When JPL's field search does not answer, nothing is changed and the session fails with exit code 4.

### `offsets`

```
spacepixels-cli offsets [<session>...] [--report <detections folder>] [--sub-stacks] [--workspace <folder>]
```

Checks how right the positions are on the sky, which an orbit fit cannot show: its residuals only say that the positions agree with one another. For every Known object of the sessions' latest reports (or of the report named) whose saved predictions hold a JPL Horizons orbit, each reported position is compared with where Horizons puts the object at that time from the workspace's site. Both are astrometric positions (ICRF), as in the ADES file. A track's positions are its frame-by-frame positions, reduced as `export` reduces them; a faint mover's are its saved sub-stacks. With `--sub-stacks`, each known track, and each known faint mover without saved sub-stacks, is also measured in three sub-stacks along its motion; only clear sub-stacks count. This reads the frames one at a time and keeps only cut-outs. Nothing is written.

For each object: `name`, Horizons' `orbit`, `prediction3SigmaArcsec`, the mean offset, and `offsets`, each with its `time`, how it was `measured` (`frame` or `sub-stack`), and the offset (observed minus computed) in RA·cos(Dec) and Dec in arcseconds. An object whose Horizons 3-sigma uncertainty exceeds 1″ tests its orbit more than the astrometry: it is listed with a note but left out of the summaries. `skipped` names the Known objects without a Horizons orbit in the predictions, or that cannot be reduced. Each session's `summary`, and the `summary` over all sessions named, give, for `singleFrames` and `subStacks` apart, the number of positions and objects, the mean and the RMS on each axis, the median total offset, the `outliers` (more than 5 robust standard deviations and 0.3″ from the median), and the mean and RMS `withoutOutliers`. Name the sessions of one camera and filter together, so that the summary describes one kind of data.

### `itf`

```
spacepixels-cli itf [<session>...] [--report <detections or recovery folder>] [--object <name>] [--again] [--refresh]
                    [--workspace <folder>]
```

Looks every object of the sessions' reports up in the MPC's Isolated Tracklet File, in one scan of the archive, as **Check MPC ITF…** does: tracklets of the same night within 30″ (with similar rate and direction), and tracklets of nights up to 15 days away near the object's straight-line path. Uses the copy SpacePixels keeps in your home folder, downloading it (about 130 MB) when it is missing or with `--refresh`; `itfSnapshot` gives its date. Both the check coverage and the matched tracklets (including their observations for **Test orbit with ITF…**) are saved beside each report in `identification_checks.json`, so opening the report in **Asteroids & Comets** restores them offline.

With `--report recovery_<time>` or `--object <name>`, `itf` makes only the tracklet check of [`identify`](#identify) for a night kept in the Follow-up planner, or for a linked object's confirmed recovered visits, for example after `--refresh` fetched a newer file. `--object` leaves visits that were checked before unless `--again` or `--refresh` is given.

```json
{ "session": "2026-08-28_field_A", "report": "detections_20261130_112249", "id": "T6",
  "sameNight": [ { "tracklet": "Trk0001", "observatory": "500", "observations": 4, "deltaDays": 0.0, "offsetArcsec": 0.0316, ... } ],
  "nearbyNights": [ ... ] }
```

### `link`

```
spacepixels-cli link [<session>...] [--max-days <d>] [--max-rms <arcsec>] [--control <session>] [--all-pairs]
                     [--workspace <folder>]
```

Follows the objects of the sessions' latest reports across nights, all against all. Each object's one-night orbit (SpacePixels' built-in solver) is predicted to the time of every object of the other sessions. A pair is fitted together when the nights are at most `--max-days` apart (10), the prediction is within 0.5′ plus 0.35′ per day (for objects slower than 15″/h, a straight-line prediction counts too, since a one-night orbit of a distant object is nearly unconstrained), the rates agree within 6″/h or 35 %, and the directions within 25° (for objects moving 2″/h or more). Objects slower than 1″/h are not linked: over one night they cannot be told reliably from fixed residuals and produce mostly chance links. Links whose joint fit has an RMS within `--max-rms` (0.35″) and that are each side's best are kept, and links sharing an object form consistent `groups` across several nights — at most one candidate per report or session, with groups spanning three or more nights also fitted jointly against `--max-rms`. Connected components containing competing detections from the same report or session, or failing the combined multi-night orbit check, are kept out of `groups` and reported explicitly under `conflicts` with their `reason`, `conflictingReports`, `members` and pairwise `links` evidence. A faint mover's saved sub-stacks are its positions only when every one is clear (signal-to-noise 5 or more, centroid within 1 FWHM of the fitted path); otherwise, and when it was not measured, it uses three positions along its fitted path (`"positions": "fitted path"`), since one centroid drawn to a star residual or a neighbour bends its one-night orbit enough to lose a real link. The same holds for `orbit`, `coverage`, `recover` and `board`. Faint movers flagged stationary are left out.

`--control <session>` repeats the linking with that session's objects moved to the opposite side of its field (each mirrored about the session's mean position, keeping its motion): the links that remain are chance alignments. `--all-pairs` adds every gated pair with its joint RMS. The default limits are tuned for sub-arcsecond pixel scales; other telescopes or cadences may need different values.

An example multi-night group, with the chance-link control on one session:

```json
"groups": [ { "nights": ["2026-08-23", "2026-08-24", "2026-08-28"], "known": false, "names": [],
              "members": [ { "key": "2026-08-23_field_A/detections_20261130_083551#T2", "kind": "track", "status": "no-known-match" },
                           { "key": "2026-08-24_field_A_aligned/detections_20261126_211115#T9", ... },
                           { "key": "2026-08-28_field_A/detections_20261130_113455#T6", ... } ] }, ... ],
"control": { "session": "2026-08-28_field_A", "linksWithItsObjects": 7, "chanceLinks": 0, "chance": [] }
```

### `object`

```
spacepixels-cli object <name> [<session/report#id>...] [--board <name> --panel <id>] [--measure <session>@<ra>,<dec>]...
                       [--link-reports] [--clear] [--workspace <folder>]
```

Keeps a linked object as `objects/<name>.object.json` in the workspace: the detections that make it (`detections`, keys as `link` and `objects` give them) and its measured places on nights where it was not detected (`places`). `orbit`, `coverage`, `recover` and `board` take it with `--object <name>` and fit its orbit to the places as well as the detections, each weighted by its uncertainty, so a recovered short visit lengthens the arc.

- Keys named are added to the detections. One linked object can hold at most one detection per report (`session/report`); attempting to save two competing detections from the same report fails with exit code 2.
- `--board` with `--panel` takes in a board panel made by `board` with objects: its objects as detections; in each session without a detection, the places you clicked in its cut-outs in the Board window and, in sessions you did not click, where the path search found the object, measured with the same centroid a click uses in up to three sub-stacks of the frames of the panel's stack along the orbit (or of its cut-outs). The search's place is a whole pixel, so a centroid is kept within half a pixel on each axis plus three of its own errors; further away it has slid onto a neighbouring source. When no sub-stack shows the object clearly, the search's place is taken (for orbit refinement only; never exported). A possible find is taken only when you click it, and a click on a night with a detection is left to the detection. A place you click on a panel marked **Real** for a session the path search did not search (for example a `--no-search` panel), whose centroid is clear at signal-to-noise 5 or more, counts as `found` (otherwise its verdict is `not searched`, which cannot be exported). Visit-level recovery evidence (`visits`: verdict, clear sub-stack count, sky position, motion, and the known-object and tracklet checks) is recorded alongside `places` for [`identify --object`](#identify) and [`export`](#export). Taking the same panel in again replaces the places and visits taken from it before; `skipped` says what was left out and why.
- `--measure <session>@<ra>,<dec>` (repeatable, coordinates in degrees) measures a place given directly on the sky, for single- or two-frame recoveries where the object's position is known but the automated path search cannot run (it needs at least three frames) or the prediction is too uncertain. The session's plate solution and Gaia plate correction map the position to a pixel of the session's middle frame, and the source there is measured with the same windowed centroid a board click uses; only a clear centroid at signal-to-noise 5 or more within two star widths is accepted (otherwise the command fails with exit code 2 and nothing is saved). It becomes a `measured` place (`source: "measured"`, `from: "measure"`) and a confirmed (`found`) recovery visit, replacing places and visits measured at a coordinate in that session; [`identify --object`](#identify) then checks the known objects and the tracklets of that night. No board, cut-out or orbit prediction is used for the place, and the search and cut-out uncertainty limits are unchanged; the visit's motion, which one place does not show, is the object's orbit's.
- `--link-reports` writes symmetric multi-night links (`linked_nights.json`) beside each of the object's detection reports (anchoring on the earliest detection), so the Asteroids & Comets window shows the same linked nights when you open any of those reports. Output lists `linkedReports` and any `linkNotes` (recovered/clicked `places` on sessions without a detection report stay in `objects/<name>.object.json`).
- `--clear` empties the object before the rest.
- Without changes, lists the object.

A recovered session is measured in up to three sub-stacks of consecutive frames along the path, as `recover` does; the search's own place is taken only when none shows the object clearly. Each place is reduced like a detection: through the session's plate solution and Gaia plate correction, at the mid-exposure of its frame (the middle frame for a sub-stack, whose whole-pixel alignment is undone), with an uncertainty from the star width and the signal-to-noise; a click without a clear source counts as signal-to-noise 1, and a search place whose centroid could not be measured adds the whole-pixel rounding of the search. The uncertainty counts the random errors only: places on different nights can also differ by a few tenths of an arcsecond, which `orbit` shows as their residuals.

```json
{ "object": "A01", "file": ".../objects/A01.object.json",
  "detections": ["2022-08-24_field_S29/detections_20261202_202749#T9", "2022-08-28_field_S24/detections_20261203_035748#T6"],
  "places": [ { "source": "recovered", "from": "candidates.board.json#A01", "session": "2022-08-22_field_S30",
                "frame": "frame_000002.fit", "stack": true, "x": 417.6689, "y": 77.7644, "centroid": true, "snr": 29.5001,
                "time": "2022-08-22T04:58:05.770Z", "raDegrees": 357.352666, "decDegrees": -1.744713, "uncertaintyArcsec": 0.0364 } ],
  "changed": true, "skipped": [] }
```

### `orbit`

```
spacepixels-cli orbit [<session/report#id>...] [--object <name>] [--at <time,time,...>] [--workspace <folder>]
```

Fits one orbit to the named objects together (each observation fitted at its own observing site; keys as `link` and `objects` give them) and predicts it at the UTC times given (ISO 8601) for the workspace's site (or geocentrically when the workspace has no site coordinates), with `forecastSite` (IAU code, `workspace site`, or `geocentric` — never raw coordinates), motion and the uncertainty ellipse. `--object` adds a linked object's detections and places (see [`object`](#object)); the output then lists each place with its uncertainty and how far it lies from the orbit (`places`, `residualArcsec`). `coverage`, `recover` and `board` take `--object` in the same way.

```json
"orbit": { "epoch": "2026-08-25T19:20:15.966Z", "aAu": 3.1453, "e": 0.0973, "iDegrees": 8.0673, "rmsArcsec": 0.0477 },
"forecastSite": "IAU code W84",
"predictions": [ { "time": "2026-08-26T07:00:00Z", "raDegrees": 180.412500, "decDegrees": 12.615000, "motionArcsecPerHour": 26.178,
                   "positionAngleDegrees": 261.5983, "uncertainty": { "semiMajorArcmin": 0.0141, "semiMinorArcmin": 0.012, "paDegrees": 109.3291 } } ]
```

### `coverage`

```
spacepixels-cli coverage [<session/report#id>...] [--object <name>] [--sessions <name,name,...>] [--workspace <folder>]
```

Fits one orbit to the named objects and says in which frames of the sessions (all, or those named) it falls: how many frames, and the pixel position at the first and last of them. A frame counts when the predicted position lies on it, without a margin for the uncertainty: a cut-out centred off the frame shows nothing. Positions are predicted for each session's own site (its frames' headers, else the workspace's site). Frames you excluded (see [`exclude`](#exclude)) do not count: `framesExcluded` says how many of the frames it falls in were excluded, and `recover` and `board` do not use them either. Sessions it misses are not listed. A frame where the prediction cannot be computed (it comes out as no number) counts as missed. Default search eligibility is decided by the same recovery planner `recover` uses: `prediction` is `searchable` only when the default targeted search can run (at least three usable frames, uncertainty ensemble present, uncertainty up to 3′, within the motion limit and searched area on the frames); otherwise `refusal` gives the planner's reason while preserving `framesInside`, `framesExcluded`, `first`, `last` and any finite `uncertaintyArcsec`, with `prediction` set to `lookable` (beyond 3′ but its circle still fits in the largest cut-out), `too uncertain` (beyond a cut-out) or `not searchable` (fewer than three usable frames, unavailable uncertainty ensemble, too many motions, or off-frame search area).

### `recover`

```
spacepixels-cli recover [<session/report#id>...] [--object <name>] --session <name> [--radius <arcsec> | --whole-ellipse]
                        [--save] [--workspace <folder>]
```

Looks for the named objects in one session along their joint orbit, for a session where they were not detected, for example a short visit of three frames. The object's path is predicted in every frame, and JTransient's [path search](../JTransient/ALGORITHM.md#22-path-search), the faint-mover search narrowed to that one path, looks along it: the frames are prepared exactly as for the faint-mover search (when the frames' transparency varies more than the profile's `faintMoverCloudSpread`, the static sky scaled to each frame's transparency, so clouds leave no faint stars behind; each frame's local background and noise; star cores; the excluded areas and a 25 px border masked; a filter of the star width), and the path is stacked at every whole-pixel offset within the searched area: the prediction's 3σ uncertainty ellipse at the middle frame on the path (from the fit's ensemble of possible orbits), its semi-axes widened by 3″ and at least 5″. A prediction uncertain by more than 3′ is not searched (`verdict` says so): run `detect` on the session and link the object found instead. `--whole-ellipse` searches it anyway, over the whole ellipse with the same motions, cut where the position in the middle frame would leave the frames (`beyondSearchLimit` is then true); with more places tried, the noise peaks are higher, so only a brighter object stands out. `--radius` searches a circle of that radius around the prediction instead, at any uncertainty, following the nominal motion only. `offsets` gives the number of places tried, over all motions. When the possible orbits drift apart by more than half a star width over the session (a long session, or two visits hours apart, after a short arc), the search follows several motions, at most 20 (`motions`), each over the part of the ellipse its orbits lie in; a session needing more is not searched. The score is the stack over the noise of the same path stacked across the region, with no frame counting more than the path's typical frame plus three frame noises, so a residual in one frame cannot make a detection. The same search, with the same area and motions, runs at up to four control places on the same frames, beside the searched region: across the ellipse's long axis first, then along it, at least 400 px away, where the moved region stays inside the frames.

The output gives the signal-to-noise (`snr`), the controls' (`controlSnr`), the offset from the prediction, and the position found (pixel, sky position and time of the middle frame). Where found or possibly found, the object is measured there in up to three sub-stacks of consecutive frames along the path (of up to 40 frames spread over it), each reduced like a detection at its middle frame (`measurements`); a sub-stack is listed when the centroid shows the object clearly within half a pixel on each axis, plus three of its own errors, of where the search put it, as [`object`](#object) takes a board's recovered places. `verdict` is `found` at 5 or more and at least 2 above every control, `possible` at 4 or more and 1 above, else `not found`; when no control place fits beside the searched region (a region filling the frames), the best other peak of the same search, at least three star widths from the place found, stands in for them, provided the region holds at least six times the places near the find (`controls` then says `elsewhere in the searched region`); without either it says `none` and the verdict is at most `possible`; the path must lie in at least three frames. The controls measure the background noise peak over the offsets and motions tried, which grows with the searched area. A bright object scores lower than its signal-to-noise in a single frame suggests, since each frame is clipped at 5 noise units, as in the faint-mover search.

`--save` (with `--object <name>`) saves a clearly `found` result into `objects/<name>.object.json` instead of only reporting it: the measured places along the motion as `recovered` places (`from: "recover"`) and a `found` recovery visit with the path's sky position and motion for [`identify --object`](#identify), replacing places and visits saved by `recover` for that session before. Any other verdict fails with exit code 2 without saving; the output carries `saved` and `savedPlaces`.

```json
{ "session": "2026-08-27_field_A", "framesOnPath": 3, "searchArea": { "semiMajorArcsec": 11.2595, "semiMinorArcsec": 5.0, "paDegrees": 73.1449 },
  "motions": 1, "uncertaintySemiMajorArcsec": 8.2787,
  "starWidthPixels": 4.6187, "snr": 8.778, "offsetArcsec": 0.263, "controlSnr": [2.837, 2.8478, 1.9667], "verdict": "found",
  "position": { "frame": "frame_000002.fit", "time": "2026-08-27T09:58:01.865Z", "x": 1006.7107, "y": 3935.8645,
                "raDegrees": 180.340015, "decDegrees": 12.582604 } }
```

### `stamps`

```
spacepixels-cli stamps [<session>...] --ids <id,id,...> [--report <detections folder>] [--size <pixels>]
                       [--workspace <folder>]
```

Writes a PNG per object into the prepared session's `stamps` folder: cut-outs of `--size` pixels (64) around the object in the first, middle and last frames of its path, and the mean of all its frames shifted along the path, which shows a faint mover. Each tile is stretched from 2σ below to 8σ above its median, with the frames' first row at the bottom, as FITS stores it.

### `export`

```
spacepixels-cli export [<session/report#id>...] --out <file.psv> [--one-object] [--object <name,...>]
                       [--all-observations] [--no-magnitudes] [--check-schema] [--test-mpc <e-mail>] [--workspace <folder>]
```

Writes the objects' observations as an MPC ADES PSV file: the observations ticked in the Asteroids & Comets window, else six spread over each object's arc as the window chooses them, or all with `--all-observations`. Faint movers are measured in sub-stacks when the window has not measured them. A faint mover's sub-stack that does not show it clearly (signal-to-noise below 5, or none measured) never goes into the file, ticked or not, and not with `--all-observations` either, because the MPC asks not to report marginal detections: `subStacksLeftOut` lists each with its time, signal-to-noise and reason, and `notes` says the same. When none of the sub-stacks chosen for an object is clear, `problems` says so. A known numbered or provisionally designated object is named so; any other gets its tracklet ID, the same the window gives it. A designation you entered under **At the MPC** in the window names the object, and a night marked submitted there is noted.

With `--one-object` the keys are the nights of one object, as for `orbit` and `coverage`, and they go into the file by the window's rule: an unidentified object's nights go into one tracklet under the earliest night's tracklet ID, because the MPC links the nights of one object by a temporary designation only within one submission; nights marked submitted are left out. A night recovered in the Follow-up planner's **Search a session** tab (a `recovery_…` report) is exported only when at least two sub-stacks show the object at a signal-to-noise of 5, and the known objects near the find were checked in that tab with none moving as it does, other than the object itself as identified. Otherwise it is left out, and `notes` says why. An object with a designation from the MPC, or identified on one of its nights, is reported by that name, each night on its own. Without `--one-object` each key is an object of its own; `notes` says when one is linked to other nights in the window.

`--object <name>` exports a linked object (see [`object`](#object)): its detections as the nights of one object, as `--one-object` does, and its recovered visits on other nights under the same export eligibility rules as `recovery_…` reports. A recovered visit's places go into the file only when they come from a confirmed recovery (`found`) at the same observing site, with at least two clear measured centroids of signal-to-noise 5 or more, a completed known-object check (`spacepixels-cli identify --object <name>`) with no agreeing unrelated known object within 1′, and no matching tracklet of that night in the MPC's Isolated Tracklet File. A visit not checked against that file goes in, and `problems` names it. Legacy places without recorded visit evidence, user clicks without a confirmed check, whole-pixel fallbacks, single clear centroids, and unchecked or conflicting visits stay usable for `orbit`, `coverage` and `board`, and are omitted from the ADES file with an explicit reason in `placesLeftOut`. A place on a stack is noted `K`.

Several linked objects, `--object A01,A03,B02`, go into one file, each as `--object` would export it alone, with one header; keys on the command line go with a single `--object` only.

Places from a board stay out where they would repeat others: a stack, when two or more single frames of the same visit go in (it is made of those frames), and a second position of the same time. `placesLeftOut` gives the reason.

Every uncertainty in the file has 0.1″ added in quadrature to the measured one, which counts only the centroid and the plate fit (see [Reporting to the MPC](MANUAL.md#reporting-to-the-minor-planet-center)).

The submitter, observers, measurers and telescope come from your SpacePixels settings, which describe your own telescope. For frames others took, such as archive data, put `mpc_context.json` in the workspace folder: its telescope, mode and comment replace the settings', and its observers are chosen by session, the first group whose pattern (`*` for any text) matches the session's name; a session no group matches keeps the settings' observers. The submitter and measurers stay yours. When the sessions have different observers, the file holds one observation block per set, each with its own context, and an object keeps one tracklet ID across them; `blocks` lists each block's observers and observations.

```json
{ "telescope": { "design": "Reflector", "aperture": 4.0, "detector": "CCD" },
  "observers": [ { "sessions": ["2026-08-22_*", "2026-08-24_*"], "names": ["A. Observer"], "program": "2026A-0001" },
                 { "sessions": ["2026-08-2*"], "names": ["B. Observer", "C. Observer"] } ] }
```

A group's optional `program`, the observing program the frames belong to, is not part of the ADES file; [`evidence`](#evidence) shows it for each night.

`notes` says how the objects were named and grouped, `problems` lists what the MPC's checks would reject (for example a missing submitter), and the file is written as it is. `problems` also names an object that goes to the MPC as a new one (not Known, no designation from the MPC) when `identify` or `itf` (or **Identify all…** or **Check MPC ITF…** in the window) has not covered it, or when the last `identify` could not ask about every known object: a faint known object below the report's magnitude limit, or a tracklet others already reported, could otherwise be sent as a discovery. The window's MPC file has the same warnings among its notes.

```json
{ "file": "candidates.psv",
  "objects": [ { "key": "night1/detections_1#T9", "keys": ["night1/detections_1#T9", "night2/detections_2#T6"],
                 "observations": 12, "named": "T9 · S082100 · 12 observations over 98.12 h" } ],
  "notes": ["night1/detections_1#T9: 2 nights in one tracklet, S082100. The MPC gives the nights of one unidentified object one designation only within one submission."],
  "problems": [] }
```

Each observation gets a magnitude in Gaia G (ADES `mag`, `rmsMag`, `band` G and `photCat` Gaia3), which the MPC asks for, above all with archival astrometry. It is measured on the frames the position came from (its own frame, or a sub-stack's frames), with the same aperture as the unsaturated Gaia DR3 stars of those frames, and taken at the Sun's colour with a colour term fitted to the stars. When the saved catalogue has too few unsaturated stars, as on a large telescope, Gaia stars to G 20 are fetched for it. A stack's frames that stand far out (a cosmic ray, a star left behind) are left out. An object's magnitudes on a session are measured together with all its reportable positions of that night, ticked or not (a faint mover's clear sub-stacks, a track's frames, a linked object's clear places): its motion, the comparison stars and the median of the frames around its path come from them, so a magnitude does not change when another position is left out of the file. A night with a single reportable position has no motion to measure along, and gets no magnitude. An object whose r − i, from its r and i magnitudes at most 20 minutes apart, lies more than three of its uncertainties outside the colours of asteroids (+0.10 to +0.25) keeps none of its magnitudes: `magnitudesLeftOut` gives the object, its colour and the reason, and `notes` says the same (the evidence pack's notes too). An observation too faint (signal-to-noise below 3) or without enough comparison stars has none. `magnitudes` lists, per object and session, the filter of the session's frames (FITS `FILTER`), how many were measured and how many positions they were measured with (`measuredWith`), the comparison stars, the colour term, and the values with their `times`. `--no-magnitudes` leaves them out.

`--check-schema` checks the file against the official ADES submission schema, fetched once from the IAU's ADES repository into your home folder as the window does, and adds `schema` (`valid` and the schema's `problems`). `--test-mpc <e-mail>` also sends a file that passes to the MPC's test service, which checks it as a real submission would be checked and never processes it; the e-mail address goes with it. `mpcTest` gives the HTTP `status`, the `submissionId` the MPC answered with and its `reply`; with `--object`, the test is kept in each object's file, and [`evidence`](#evidence) lists it. The command never sends anything to the real MPC service: submitting stays your step.

### `evidence`

```
spacepixels-cli evidence --object <name,...> --out <folder> [--title <text>] [--subtitle <text>] [--by <text>]
                         [--about <file.txt>] [--reproduce <file.txt>] [--offsets <[label=]file.json>]...
                         [--frames <n>] [--ffmpeg <program>] [--browser <program>] [--find-orb <program>]
                         [--no-video] [--no-pdf] [--no-find-orb] [--check-schema] [--test-mpc <e-mail>]
                         [--workspace <folder>]
```

Writes an evidence pack of linked objects (see [`object`](#object)) into the folder: what the people whose data the objects were found in, or anyone checking a report, need to judge them. Every file's name starts with the folder's name:

- `<folder>_summary.html`, a page with everything in it (the pictures inside it), and `<folder>_summary.pdf`, the same printed by Edge or Chrome without a window when one is installed (or named with `--browser`). Without one the PDF is left out and `leftOut` says so; open the HTML page and print it. It lists the objects with their orbits and the largest offset of a reported position from the orbit; how they were found and measured; the checks; then, for each object, every night with its program and observers (from `mpc_context.json`), detector and filter, the frames used, how the object was found (`detected` by the night's own search, or `found along the orbit` predicted from the other nights), its signal-to-noise ratio in the stack along the motion and its motion; the object on each night; its reported positions with their offsets from the orbit and, where measured, their magnitudes, each with the filter it was measured through; a per-position provenance table (filter, that position's own centroid signal-to-noise, single frame or sub-stack, and the original FITS file names with header `DATE-OBS`); and its evidence picture. Magnitudes through different filters are not mixed: the summary gives an object's median per filter, and its colour (for example `r − i`) from magnitudes in two filters at most 20 minutes apart, also listed under `colours` in the output. Sub-stack positions left out of the ADES file as marginal detections (see [`export`](#export)) are named in the summary's notes and listed under `subStacksLeftOut`. For each night found along the orbit, the object's section shows how it holds up without itself: the path predicted from the detected nights alone is searched again as [`recover`](#recover) does (the frames, places tried, uncertainty, signal-to-noise and offset of the place found, and every control place's signal-to-noise), a picture of the frames stacked along the motion at the place found beside each control place (`images/<object>/<object>_<date>_search.png`; every stack drawn from its own sky level with the noise of the first), and the night's reported positions against the orbit fitted to everything but that night, with the prediction's 3σ uncertainty there. The output lists the same under `objects[].foundAlongOrbit`.
- `<folder>_astrometry_ADES.psv`, the file `export --object <name,...>` writes, and `<folder>_positions.csv`, its positions with the program, the observers, each one's offset from the orbit (RA times cos Dec, and Dec, in arcseconds), the filter of its frames (`filter`), its Gaia G magnitude (`mag_G`, `rms_mag`; empty when none was measured), that position's own signal-to-noise (`snr`), frame count (`frame_count`) and source FITS files with `DATE-OBS` (`fits_files`). The summary shows each object's median G per filter and every position's magnitude with its filter, and its notes say how many positions have one. Nights are counted from the reported positions: positions more than eight hours apart start a new night, so two visits of one night (in two filters, say) count once, and the object's heading says so (*2 nights (3 visits)*); `objects[].nights` lists them.
- `images/<object>/`: `<object>_evidence.png`, every night's frames three ways (stacked on the stars, where a moving object smears out or disappears; stacked along the motion, where it is a point and the stars trail; and along the motion with the night's static sky subtracted, where only the object is left); `<object>_nights.png`, the object on each night; `<object>_orbit_3d.png`, `<object>_orbit_top.png` and `<object>_orbit_edge.png`, three headless views of the fitted 3D orbit (angled 3D perspective, north ecliptic pole top-down, and edge-on inclination view, rendered with the same 3D orbit renderer as the desktop **3D Orbit** window, including the uncertainty sample cloud and, when Find_Orb is installed via `--find-orb`, application settings or PATH, a dashed violet Find_Orb overlay and orbital-elements comparison table; omit Find_Orb with `--no-find-orb`); `<object>_substack_<n>_<time>.png`, one labelled picture per reported sub-stack (UTC time, centroid S/N, frame count and filter), stacked along the motion from that sub-stack's own frames; and an animated GIF per night (for visits with at least two frames), whose steps each stack about a third of the frames along the motion, stars removed, in one fixed window of sky, so the object moves between the marks while the field stays still.
- `video/<object>.mp4`, every night's animation in turn at 1920×1080, when ffmpeg is on the PATH or named with `--ffmpeg`; otherwise `leftOut` says why there is none. `--no-video` leaves the videos out, `--no-pdf` the PDF.
- `REPRODUCE.txt`, `<folder>_checksums.sha256`, `settings/` and (when sessions include clean `manifest.csv` files) `manifests/`: `REPRODUCE.txt` is a plain-text step-by-step reproduction guide starting with the workspace directory layout (original frames, `dq_masks/` and optional `mpc_context.json`), original archive frames (including optional dataset-specific download notes from `--reproduce <file.txt>` and any copied `manifests/<session>_manifest.csv`), per-session 16-bit FITS conversion and alignment (`preparation.json` / FITS scaling headers), Gaia plate correction, `dq_masks/` excluded areas, copy-pasteable `spacepixels-cli` commands (`init` through `evidence`), external tools and checksum verification. `<folder>_checksums.sha256` records SHA-256 checksums of the exported files (ADES, positions CSV, `REPRODUCE.txt`, HTML/PDF summaries, saved settings/configs and manifests), `settings/` holds each detected session's `detection_config.json` plus any filtered workspace `mpc_context.json` and pack text notes (`about.txt`, `reproduce_notes.txt`), and the summary's **Reproducibility** section records the SpacePixels version and git commit, JTransient version, a pointer to `REPRODUCE.txt`, key detection parameters per session and file checksums.
- `README.txt`, and two zips: `<folder>_datapack.zip` with everything, and `<folder>_summary_and_astrometry.zip` with the summary, the ADES file, the positions, `REPRODUCE.txt`, the checksums and the README, small enough for an e-mail.

The pictures follow the orbit fitted to the object's detections and places, through each session's plate solution, on up to `--frames` frames a night (40, spread evenly). Each frame is shifted by whole pixels; each stack leaves out every pixel's highest and lowest value from five frames on, so cosmic-ray hits do not show, and shows the cores of bright stars, which do not subtract cleanly, as background. The static sky is each pixel's median over the frames; when the object moves less than four star widths over them, or there are fewer than three, that median would hold the object too, so the third picture is left out with the reason, and the animation shows the frames as they are. A path longer than 800 pixels gets no animation. Pictures are 101 pixels across, with two ticks beside the object, a scale bar, and north and east.

The checks come from what the workspace holds: the known-object checks of each detection's report (`identify`) and of the object's recovered visits (`identify --object`), each naming the nights it does not cover — stating services (JPL SB-Ident, IMCCE SkyBoT, JPL Horizons), dates, search radius (60″), magnitude limit (none), result and any nearby non-agreeing object or incomplete-service problem; the Isolated Tracklet File checks of the same nights (`itf` and `identify --object`, stating `itf.txt.gz`, search radii, no magnitude limit, check date, snapshot timestamp and result); the latest MPC test of each object (`export --test-mpc`); and an absolute-astrometry table of known asteroids against JPL Horizons (O − C) per dataset, read from one or more `--offsets <[label=]file.json>` files written by [`offsets`](#offsets) (or computed directly from the detected sessions' saved Horizons predictions when `--offsets` is omitted). `--check-schema` and `--test-mpc` work as for `export`, on the pack's ADES file. `--title`, `--subtitle` and `--by` (default: the submitter in your settings) head the summary; `--about` adds paragraphs about the data from a text file, separated by blank lines; `--reproduce` adds plain-text dataset download/acquisition notes at the top of `REPRODUCE.txt`.

```json
{ "schema": { "valid": true, "problems": [] },
  "folder": "packs/program1",
  "datapack": "packs/program1/program1_datapack.zip",
  "summaryAndAstrometry": "packs/program1/program1_summary_and_astrometry.zip",
  "objects": [ { "object": "A03", "nights": ["2026-08-24", "2026-08-28"], "positions": 9 } ],
  "leftOut": ["Videos: ffmpeg was not found (put it on the PATH or name it with --ffmpeg)."] }
```

### `exclude`

```
spacepixels-cli exclude [<session>] [--folder <dir>] [--frames <n or file,...>] [--board <frame-check board>]
                        [--include] [--clear] [--workspace <folder>]
```

Leaves frames out of quality control, detection and Auto-Tune, as unticking **Use** in the window does ([manual](MANUAL.md#excluding-frames)). The frames stay in the session with their numbers and are listed as rejected with the reason "Excluded by the user"; they do not count towards the session's quality limits. The files are not changed. The list is saved as `excluded_frames.json` beside the frames: a workspace session's prepared frames, or the folder of `--folder`. Later runs, from the command line or the window, keep it, and a workspace `detect` runs again once it changes.

- `--frames` names frames by number, as reports give them (1 is the first frame in time order), or by file name, comma-separated.
- `--board` excludes the frames marked **Exclude** on a frame-check board (`frame-check.board.json`, which `detect` writes beside its report). The board names its frames' folder, so `--folder` is not needed.
- `--include` takes the named frames back; `--clear` takes every frame back.
- Without `--frames`, `--board` or `--clear`, lists the excluded frames.

```json
{ "folder": ".../frames", "frames": 92, "changed": true, "fromBoard": ["Light_063.fit"],
  "excluded": [ { "frame": 63, "file": "Light_063.fit" } ] }
```

A direct `detect --folder` run that converts the frames into a new copy does not see exclusions saved in the original folder.

### `board`

```
spacepixels-cli board <name> [--title <text>] [--remove <panel>] [--workspace <folder>]
spacepixels-cli board <name> [<session/report#id>...] [--object <name>] --panel <id> [--sessions <name,name,...>] [--frames <n>]
                      [--size <pixels>] [--no-stack] [--no-search] [--title <text>] [--note <text>] [--workspace <folder>]
spacepixels-cli board <name> --panel <id> --picture <png or jpeg> [--title <text>] [--note <text>] [--workspace <folder>]
```

Writes and reads an [agent board](#agent-boards): `boards/<name>.board.json` in the workspace, or the file given (a path, or a name ending in `.board.json`).

- **With objects**, adds a blink panel, or replaces the panel with the same `--panel` id, that follows the objects along their joint orbit. The orbit is the one `coverage` fits. In every session where it falls in the frames (all sessions, or those in `--sessions`), `--frames` cut-outs (3) are spread over those frames and centred on the prediction. Sessions are ordered by time, and the labels say where the object was detected and where it is predicted, with the uncertainty. A session where the prediction is `too uncertain` (see [`coverage`](#coverage)) gets no cut-out; the panel lists it, and the output names it in `tooUncertain`. After each session's cut-outs comes a stacked one: up to 40 of the session's frames on the path, averaged along the orbit, where a faint mover too faint for one frame shows. `--no-stack` leaves the stacks out. A session where none of the objects was detected is searched along the path, as `recover` does, when the prediction is certain to 3′; where it is not found, the cut-outs show the prediction with its uncertainty ellipse, and say when the searched region is larger than the cut-out; `--no-search` leaves the predictions. A `lookable` prediction is shown without a search. Where the object is found or possibly found, that session's cut-outs and stack are centred on the place found and keep the prediction (`position`, `predicted`); elsewhere they stay on the prediction with its uncertainty, and the label says whether the search did not find it or why it did not search. The size is 64 px, or larger when the prediction is uncertain or the place found is far from it, unless `--size` gives it. The panel records the joint orbit (`orbit`) and what happened in each session (`sessions`: the original detection, which is the first object named, the other detections, the searches' results and the sessions too uncertain to show), and the window writes its summary from them; the note is only `--note`'s. The output lists each search with its verdict, signal-to-noise, the controls' and the offset from the prediction (`searches`).
- **With `--picture`**, adds a picture panel (PNG or JPEG), for example a plot or a sheet of `stamps`.
- **Otherwise**, lists the board's panels with the user's marks and comments, whether a panel changed after it was marked, the marks of removed panels, and what cannot be shown (a missing session, frame or picture, a centre outside its frame). The exit code is 2 when something cannot be shown. `--remove` takes a panel off, and its mark stays in the review file; `--title` sets the board's title.

```json
{ "board": ".../boards/candidates-2026-12-01.board.json", "title": "Candidate review", "marked": 1, "unmarked": 1,
  "panels": [ { "id": "cand-T9", "title": "T9 over four nights", "kind": "blink", "cutouts": 12, "mark": "real",
                "comment": "stays centred on all four nights", "markedAtUtc": "2026-12-01T14:02:31Z", "changedSinceMarked": false },
              { "id": "cand-FM19", "title": "FM19 + FM16", "kind": "blink", "cutouts": 9 } ],
  "marksOfRemovedPanels": [], "problems": [] }
```

### `quality`

```
spacepixels-cli quality [<session>...] [--folder <dir>] [--profile <file>] [--workspace <folder>]
```

Runs standalone per-frame quality control (`QualityControlService`) without detection or stacking, honouring saved `excluded_areas.json` and `excluded_frames.json`. With `--folder <dir>`, runs directly on one aligned unsigned 16-bit monochrome folder without a workspace (cannot be combined with `--workspace` or session names); otherwise runs on the named workspace sessions (or all prepared sessions). Returns kept/rejected counts, `tooFewFrames`, session limits (`thresholds`), the 4 × 4-zone `registrationCheck`, and per-frame measurements (background median/noise, FWHM, elongation, star counts, `skyStructure`, `unevenSky`, padding registration fit and rejection reason).

### `tune`

```
spacepixels-cli tune [<session>...] [--folder <dir>] [--profile <file>] [--level low|medium|high|maximum]
                     [--max-frames <n>] [--out <profile.json>] [--workspace <folder>]
```

Runs calibrated Auto-Tune (`AutoTuneStage`) without running detection, honouring saved excluded areas and excluded frames. Returns measured star width, jitter, crop/pool counts, the trade-off and tuned settings for all four levels (`low`, `medium`, `high`, `maximum`), and the chosen `settings` for `--level` (default: `medium`). `--max-frames` overrides the candidate-frame cap; `--out <profile.json>` writes the tuned profile atomically (allowed only for a single session or `--folder`).

### `profile`

```
spacepixels-cli profile [get|set|defaults] [<name> [<value>]] [--file <profile.json>] [--all] [--out <profile.json>]
```

Reads, validates or updates a detection profile JSON file without requiring a workspace, using SpacePixels' setting definitions and JTransient's `DetectionConfigRules`:

- `profile` or `profile get [<name>]`: lists visible settings (with field `id`, GUI `title`, `type`, `value`, `default`, `changed`, `unit`, `stage`, `domain`, `expert` and `description`) from `--file`, else your saved `spacepixels_detection_profile.json`, else built-in defaults, plus any validation advisories (`issues`). `<name>` matches by field ID or GUI title; `--all` also includes hidden engine fields.
- `profile set <name> <value>` or `profile set <name>=<value>...`: parses and validates changes through `DetectionConfigRules`, writes the updated profile to `--out` (else `--file`, else your saved profile), and returns `changed` and any advisory `issues`. Also accepts `autoTuneMaxCandidateFrames`, `variableStarMaxCandidateCards` and `variableStarSortOrder`.
- `profile defaults [--out <profile.json>]`: lists built-in defaults and optionally writes a fresh default profile to `--out`.

### `sky`

```
spacepixels-cli sky [<session>] [--folder <dir>] [--frame <n or file>] [--at <x,y[;x,y...]>] [--sky <ra,dec[;ra,dec...]>]
                    [--radius <arcsec>] [--workspace <folder>]
```

Converts pixel (`--at x,y`) and/or sky (`--sky ra,dec`, ICRS degrees; semicolon-separated for multiple positions) on one frame (by 1-based number or file name; default: the middle frame) through the session's Gaia-corrected plate solution, and inspects what lies within `--radius` (default `15` arcseconds) in the saved session sidecars:

- frame-border distance and `excluded_areas.json` overlap/nearest rectangle;
- nearby Gaia stars from `sky_catalogue.json` (moved to the frame's mid-exposure by proper motion), with designation, `g`, `bpRp`, and sky/pixel offset;
- nearby AAVSO VSX variable stars and SIMBAD deep-sky objects (including extended DSOs whose radius covers the query point);
- nearby predicted solar-system bodies from `solar_system.json` interpolated at the frame's mid-exposure.

Without a plate solution, `--at` still reports pixel border distance and excluded-area overlap; `--sky` requires a plate solution (exit code 3).

### `sources`

```
spacepixels-cli sources [<session>] [--folder <dir>] [--frame <n or file> | --stack] [--profile <file>]
                        [--around <x,y>] [--radius <pixels>] [--limit <n>] [--workspace <folder>]
```

Extracts sources from one unsigned 16-bit monochrome frame (default: the middle frame) using JTransient's `SourceExtractor`, or builds the session's median stack (`--stack`) and extracts master stars via `MasterReferenceAnalyzer`, honouring saved excluded areas and excluded frames.

- With `--around <x,y>` and optional `--radius` (default `100` px), filters to sources within that radius and sorts nearest first. Without `--around`, sorts brightest first (`totalFlux` descending) and caps output at `--limit` (default `200`; `0` for all), reporting `totalExtracted`, `matchingRegion` (when filtered) and `returned`.
- Each source reports pixel position, sky `raDegrees`/`decDegrees` (when WCS is present), `totalFlux`, `peakSigma`, `integratedSigma`, `peakAdu` (and `saturated: true` at ≥ 65000 ADU), `pixelCount`, `fwhm`, `elongation`, `axisRatio`, extents, `fillFactor`, `angleDegrees`, `isStreak`, and nearest `gaiaMatch` when `sky_catalogue.json` and WCS are available.

### `transients`

```
spacepixels-cli transients <folder> [--output <dir>] [--exclude <excluded_areas.json>] [--screen-only]
                           [--clock-offset <+HH:MM|-HH:MM>] [--again] [--siril <siril-cli>]
                           [--keep-raw-cache] [--save-converted-frames] [--no-sensitivity]
                           [--save-candidates | --reuse-auto-tune | --regenerate-report]
                           [--auto-tune off|low|medium|high|maximum]
                           [--auto-tune-point-target <events/hour>]
                           [--streaks on|off] [--streak-sigma <sigma>]
                           [--streak-tracks on|off] [--streak-track-sigma <sigma>]
                           [--dotted-trails on|off] [--dotted-trail-sigma <sigma>]
                           [--dotted-trail-min-dots <n>] [--dot-chance-test on|off]
                           [--point-flashes on|off] [--point-flash-sigma <sigma>]
                           [--min-streak-length <px>] [--max-events-per-frame <n>]
```

Runs **Meteor Watch**, as the window calls it: analyses one folder of fixed-camera (tripod) frames in camera pixel coordinates, without registration, master stacks or a workspace. The [manual](MANUAL.md#meteor-watch) explains it for users. JPEG, PNG, BMP, GIF and TIFF files are read through Java's image readers; monochrome values come from the frame's luma. Camera RAW files (CR2, CR3, NEF, NRW, ARW, DNG, ORF, RW2, PEF, RAF, SRW) are decoded when Siril is configured (`--siril <siril-cli>` or the saved Siril path), otherwise listed as skipped with the configuration reason. RAW frames are copied in private batches of 25 under the output folder, decoded by Siril to 16-bit raw colour mosaic FITS, reduced in Java to half-size monochrome by the exact 2x2 super-pixel mean (ROWORDER respected; X-Trans refused clearly) and cached under `raw_cache/` (deleted after the report unless `--keep-raw-cache` is given; free space for the cache and one FITS batch is checked first). With `--save-converted-frames` the decoded frames go instead into a `prepared_<date>_<time>` folder inside `<folder>` (one `<RAW name>.fits` per file: a 16-bit FITS file that other programs open, two bytes per half-size pixel, about 9 MB for an 18-megapixel camera, with the frame's time, exposure and RAW file name in the header; and `fixed_camera_frames.json` recording each RAW file's size and modification time), updated after every batch so a cancelled run keeps its finished batches; a later run adds to the newest such folder. Every run on `<folder>`, with or without the option and even without Siril, uses the saved frame of each RAW file whose size and modification time are unchanged, decodes only the rest, and names the folder in the report's RAW decoder line; delete the folder to free the space. Choosing the saved-frames folder itself as `<folder>` is refused with a pointer to the folder that holds it; times come from the RAW's own EXIF (TIFF tags and CR3 CMT1/CMT2 merged; NEF/DNG sizes from the raw SubIFD). RAW header sizes are approximate (CR3 headers can be 12 x 10-11 pixels smaller than the half-size decoded frame): they are used for estimates and for detecting mixed frame sets, and mixed frame sizes or file types as well as excluded-area sizes are checked exactly on the decoded frames after conversion. A folder holding frames of more than one pixel size or file type is refused with a message naming the sets and suggesting the largest set; move or remove the other frames to run the command (the window offers to run only on the largest set). Frames whose decode fails or whose values exceed the signed 16-bit range are skipped with a reason; a batch that yields no readable frame fails the run. Frames are only read and never changed.

Uncompressed FITS files (`.fit`, `.fits`, `.fts`) are read directly at full resolution. Use one monochrome image or three RGB planes per exposure, with 16-bit or 32-bit integers or 32-bit or 64-bit floating point. The command uses the standard FITS observation time reader (`DATE-OBS` and optional `TIME-OBS`, then alternative time cards when absent) and `EXPTIME` or `EXPOSURE` in seconds. Use `--clock-offset` only for a camera that wrote local time. File time is the fallback. The FITS reader respects `ROWORDER=TOP-DOWN` and otherwise reads bottom row first. The `fitsScale` entry in `transients.json` records the common multiplier, offset and floating-point unit convention. XISF is unsupported in fixed-camera mode.

- A streaming **screening** pass learns per-frame sky and noise, condition flags (`SKY_LEVEL_HIGH`, `NOISE_HIGH`, `STAR_COUNT_DROP`), segment breaks, a sky-normalised temporal median, static and occupancy foreground masks, hot pixels, local star shape and the projective star-motion model with its rate-ratio check.
- A streaming **detection** pass computes the sky-normalised rolling-median residual, extracts Gaussian-smoothed sources, applies the star-presence test (neighbour smoothed residual at the predicted position, plus absence at the same camera position), rejects diffuse cloud patches by width and sharpness, and reports `STREAK`, `STREAK_TRACK`, `DOTTED_TRAIL` and `POINT_FLASH` events. Fragments of an aircraft trail (dotted pieces, streak pieces and dots on one line or curve) are merged within a frame and across consecutive frames into one event; `frames` lists every frame of a merged or multi-frame event. More than 50 events in one frame caps that frame and records it.
- Output goes to a new `transients_<date>_<time>` folder inside `<folder>`, or into `--output <dir>`. The folder holds `transient_report.html` with `transient_report.css` and `transient_report.js`, `frame_view.html` (the page that shows a full-size frame with its events), `transients.json`, `star_motion.png`, `masks.png`, `events_map.png`, `reference_frame.jpg` (the frame under the map), full-size viewable frame copies and thumbnails under `frames/`, and before/event/after cut-outs under `events/`. The frame copies, cut-outs and `reference_frame.jpg` carry no marks; the report draws the outlines over them on mouse-over. `events_map.png` has the outlines in the picture.
- `--screen-only` stops after screening and writes only the screening report and JSON (no events).
- `--exclude <excluded_areas.json>` reads rectangles in the existing excluded areas format (`width`, `height`, `areas: [{x, y, width, height}]`), requires them to match the frame size (for RAW, the decoded frame size, checked after conversion). The areas drawn in the window are in `fixed_camera_excluded_areas.json` in `<folder>`; the command uses them only when you pass that file. It applies the rectangles exactly without dilation and lists them in the report and JSON.
- Every fresh run also writes `suggested_excluded_areas.json` beside the report (same format; empty `areas` in a screen-only run). Its boxes cover the places where false alarms (events of the negated residual other than point flashes, outside cloud patches) keep coming back: they return there in more 5-minute windows than chance gives anywhere in the frame, and in at least three windows apart from the busiest quarter of an hour, so a passing cloud gives none. Only boxes that take out at least two reported findings are listed. Each area also has `findings`, the event IDs it would take out of this report, and `clearTrails`, the IDs of the night's highlights that it would hide; `--exclude` ignores both. The suggestions are never applied automatically. Nothing is searched in an excluded area, so review them before passing the file to `--exclude`. The report has a Suggested exclusions section with the same rectangles.
- `--clock-offset +HH:MM` gives the camera clock offset east of UTC; times from the camera clock are then shown in UTC (with `Z`) in the report and JSON. Without it, times are shown as recorded. File-modification fallback times are already system time.
- `--again` reruns into an `--output` folder that already holds a complete `transients.json`; otherwise such a folder is skipped with `status: "skipped"`. An interrupted run leaves no complete JSON, so rerunning starts again and replaces its own generated files.
- Detection kinds and thresholds are configurable per kind: `--streaks on|off` with `--streak-sigma <sigma>` (default on, 6 sigma); `--streak-tracks on|off` with `--streak-track-sigma <sigma>` (default on, 6 sigma); `--dotted-trails on|off` with `--dotted-trail-sigma <sigma>` (default on, 6 sigma); and `--point-flashes on|off` with `--point-flash-sigma <sigma>` (default off, 15 sigma when on). `--min-streak-length <px>` sets the minimum reported length of single-frame streaks and streak tracks (default 15 px). `--dotted-trail-min-dots <n>` (3 to 100, default 3) is the fewest dots in a dotted trail, whether the dots are found on one line or joined from dots up to 55 px apart; more dots leave fewer chance lines through stray dots on crowded frames. `--dot-chance-test on|off` (default off) leaves out dotted trails, and dots joining a track, that the frame's stray dots would make by chance: the frame's point candidates around each one are counted, and it is kept only when that many dots scattered at random would make one like it less than once in a hundred frames, so the more stray dots around, the more dots a trail needs. A frame with more events than `--max-events-per-frame <n>` (default 50) reports none of them and is listed with the `TOO_MANY_EVENTS` flag, with or without Auto-Tune: a safety net for broken frames (cloud, twilight, passing lights, a knocked tripod). It counts the streaks, dotted trails and point flashes (when on) found in the frame above their thresholds, with streaks at least the minimum length, and a streak track once in each frame it crosses; dots that only join a track do not count, and with Auto-Tune the thresholds are Auto-Tune's. The chosen values are recorded in `transients.json` under `settings` and in the report's general information.
- `--auto-tune off|low|medium|high|maximum` (default off). In a full run Auto-Tune works after detection, from the whole-night broad lists (every kind enabled at 6 sigma) of real events and negated-residual null events on clean frames (without poor-condition flags). Null targets in events/hour are low 0.25, medium 1.0, high 3.0 and maximum 10.0 per kind; point flashes use the level target or `--auto-tune-point-target <events/hour>`. A profile can verify its target only when clean exposure is at least 3 divided by its target in hours. Each kind tests the grid 6, 8, 10, 12, 15, 18, 22 and 30 sigma: at a threshold with k null events in T clean hours it moves up only when P(N >= k | target x T) < 0.05 (Poisson) and k is at least 3, otherwise keeps that threshold. With less clean exposure the same rule can only raise a threshold: when the null events clearly exceed the target, the kind moves up and the notes say the clean exposure was short but the excess clear; otherwise the notes say there is not enough clean data to verify the target, give clean/required hours and the rate at 6 sigma, and keep the configured threshold, which a short run never lowers; k, T, expected count and P are recorded in the notes for every kind and profile, along with each clean-frame STREAK null event at 6 sigma (frame, peak sigma, place, foreground-mask fraction within 10 px). Real broad events are filtered by chosen thresholds, kind switches and minimum length, and then by `--max-events-per-frame`: a frame with more filtered events than the limit reports none, and a multi-frame event is kept while it reaches a frame under the limit; up to three clean sample blocks are re-run at the chosen thresholds and actual versus filtered counts are recorded because results are not strictly nested. Explicit `-sigma` options override Auto-Tune. A screen-only run uses the block-sampling Auto-Tune (three clean blocks, rolling-median null frames, verification and injection). Sensitivity measurement is on by default for a full run, with or without Auto-Tune: when Auto-Tune is off it still selects up to three clean sample blocks and measures at the configured thresholds; `--no-sensitivity` skips it and the report and JSON say sensitivity not measured. In a screen-only run sensitivity is measured only when Auto-Tune runs. Injection measures 50 synthetic meteors, two-frame tracks and point flashes per brightness at 4, 6, 8, 12, 16 and 24 sky-noise sigma only inside the detectable clean area (inside the 25 px border, outside foreground/hot/excluded masks; its frame share is reported). Each injection gets its own time slot at least 3 frames away from any other injection of any kind, with random position, angle and length from a fixed seed, repeated over the clean sample blocks until 50 per kind and brightness are placed. An injection is recovered when an event line covers at least 50 % of its injected segment within 2 px perpendicular and the category is right: a single-frame `STREAK` for a meteor, a multi-frame `STREAK_TRACK` containing both injected frames for a satellite, or `POINT_FLASH` for a point flash. The report and JSON give recovered/injected counts and fractions with exact binomial 90 % confidence intervals, separate counts for found but merged with a real object, found as the wrong kind and missed, and the 50 % and 90 % recovery brightness per type. Broad null events are listed in the notes with frame, kind, peak sigma, position and reason.
- The detector checks short streaks and dotted trails against the motion of the stars in neighbouring exposures. Two matching exposures can remove a pattern before tracking. A newly bright continuous line is protected. The report's **Detected pixels** control shows the grouped pixels in red in each event cutout and on the frame page. Source extraction uses the lowest enabled threshold (6 σ for the broad pass). There is no separate growth threshold.
- `--reuse-auto-tune` still accepts the thresholds of an earlier version for a fresh detection pass. Candidates saved by an earlier detector cannot regenerate a report: run Auto-Tune with `--save-candidates` again first.
- Auto-Tune saves the latest calibration beside the input frames in `fixed_camera_auto_tune.json`. A full tuned run with `--save-candidates` also saves the broad 6 σ pass in `fixed_camera_candidates.json.gz`. A screen-only run saves only a sampled calibration. The window reads and writes the same two files: its **Run Auto-Tune** does what `--auto-tune` with `--save-candidates` does, without the report, and its **Detect** what `--regenerate-report` does, or a new detection with the same thresholds when it has to search again.
- `--reuse-auto-tune` runs detection with the saved thresholds. `--regenerate-report` uses the saved candidates and skips screening and detection. Both skip Auto-Tune and sensitivity measurement, use the last actual thresholds by default and accept `--auto-tune high` or another saved profile. Explicit sigma options take precedence. Regeneration requires thresholds of at least 6 σ for enabled kinds. The pictures still need the frames, including a RAW decoder or saved conversions for RAW inputs.
- Keep the same frames, exclusions, minimum length, dot settings and point-flash target. Changed inputs or calibration settings require a fresh run. The event kinds and per-frame limit can change. Each example below creates a separate report.

```text
spacepixels-cli transients <folder> --auto-tune medium --save-candidates
spacepixels-cli transients <folder> --regenerate-report --auto-tune high
spacepixels-cli transients <folder> --reuse-auto-tune --streak-sigma 5
```

- Events touching a poor-condition frame are kept but reported separately from the main counts. Flags are `SKY_LEVEL_HIGH`, `NOISE_HIGH` and `STAR_COUNT_DROP` from screening, `SKY_ABOVE_NIGHT` (sky above 1.25 times the clean-night median), `STARS_BELOW_NIGHT` (star count below 0.60 times it), `CLOUD_PATCH` (part of the frame changed: one of 8 x 6 tiles departed from its own ±15-minute running sky level, after removing the change the whole frame shares, by 8 robust sigmas or more; JTransient `CloudPatches`) and `NULL_RATE_HIGH` (at least 3 distinct places of active negated-residual streak or streak-track null events in a centred ±2.5-minute window; dotted trails and point flashes do not count, because noise specks line up into faint dotted trails by chance even under a clear sky; computed during the detection pass from the same rolling-median residual and masks; every frame in a qualifying window is flagged). A `CLOUD_PATCH` frame stays clean: only an event whose line crosses one of its cloud tiles is a poor-condition event, the tiles are listed as `cloudTiles` rectangles (x, y, width, height) with the frame in `flaggedFrames`, and Auto-Tune leaves null events crossing them out of its rates (the notes give their number). Their own counts are in `poorConditions` and the report's Poor conditions section, they are marked `poorConditions: true` in event JSON and drawn in amber dashes with a `poor` label in the event map and frame views. Poor-condition frames are counted on the conditions timeline. Frames with sustained elevated sky or star loss compared with the night median are kept out of Auto-Tune sampling and noted; cloud-bank residue is rejected as a dirty Auto-Tune block when its broad 6 sigma null rate exceeds 40 non-point events per hour.
- Supported EXIF tags are `DateTimeOriginal`/`DateTimeDigitized`/`DateTime` with `SubSecTimeOriginal` and `ExposureTime`; for ordinary images without EXIF the file modification time is used and reported as the time source.

The service behind the command (`TransientsService` in `eu.startales.spacepixels.transients`) is internal to SpacePixels for now; the command and the window's **Meteor Watch ▾ → Analyse frames…** both call the same service.

Reused runs identify the source in `savedCalibration` in the report JSON and on stdout. The report JSON then also has `savedAutoTune`, the same measurements as `autoTune` with the time of that run in `ranAt`; `autoTune` appears only when the run itself tuned. A storage failure after report writing adds `storageWarning` on stdout. The command's stdout document adds `status` (`complete`, `screen-only` or `skipped`), `folder`, `outputFolder`, `reportFile`, `jsonFile`, `screenOnly`, `frames`, `counts` (main counts by event kind plus `total`), `events`, `poorConditions` (`frames`, `counts`, `events`), `suggestedExcludedAreas` (path of the suggestion file) and `suggestedExclusionCount`, and, when Auto-Tune ran, `autoTune` (`level`, `pointTargetPerHour`, `chosenThresholds`, `measuredNullRates`, `sampledHours`, `sampledFrames`, `poorConditionSharePercent`), plus `durationMillis` for a fresh run.

`transients.json` (schemaVersion 1) contains:

- `complete`, `screenOnly`, `generatedAt`, `version`, `folder`, `outputFolder`, `reportFile`, `jsonFile`, `clockOffsetSeconds`;
- `settings`: the fixed-camera settings used, including `streaksEnabled`, `streakSigma`, `streakTracksEnabled`, `streakTrackSigma`, `dottedTrailsEnabled`, `dottedTrailSigma`, `pointFlashesEnabled`, `pointFlashSigma` and `minStreakLengthPx`;
- `frames`: `count`, `width`, `height`, `formats`, `rawDecoder` (when RAW was decoded), `skippedFiles`, `timeSpan` (`start`, `end`, `seconds`), `timeSources`, `cadence` (`medianSeconds`, `minSeconds`, `maxSeconds`), `gaps` (`afterFrame`, `afterFile`, `gapSeconds`), `exposedFraction` and `exposedPercent`;
- `screening`: `segments`, each with `firstFrame`, `lastFrame`, `width`, `height`, `motion` (`focalLengthPx`, `centerX`, `centerY`, `poleAlphaRad`, `poleBetaRad`, `projection` (`rectilinear`, or `radial` for a fisheye or distorted lens), `radialK3` (radial only), `fitRmsPx`, `fitMedianPx`, `fitMatches`, `measuredRateRatio`, `timeCheckMessage`, or null), `starShape` (3 × 3 `majorFwhmGrid`, `minorFwhmGrid`, `elongationGrid`, `samples`) and mask summaries (`hotPixelCount`, `hotPixels` as `[x,y]` pairs, `foregroundFraction`, `foregroundPercent`); `conditionCounts`, `flaggedFrames` and `cappedFrames`;
- `excludedAreas`: `{x, y, width, height}` rectangles;
- `suggestedExcludedAreas`: name of the suggestion file (`suggested_excluded_areas.json`), and `persistentPlaces`: the suggested places with `x`, `y`, `nullEvents`, `spanMinutes`, `windows`, `rectangle` (`[x, y, width, height]`), `findings` and `clearTrails` (event IDs); suggestions only, never applied;
- `counts`: main event counts by kind, `singleFrameStreaks` (kind `STREAK`, meteor candidates), `multiFrameTracks` (kind `STREAK_TRACK`, satellite candidates), `singleFrameDottedTrails`, `multiFrameDottedTrails`, and `total`; poor-condition events are excluded here;
- `poorConditions`: `frames` (screening-flagged poor-condition frames), `sharePercent`, and `counts` with the same keys as `counts` for events touching those frames (kept, not dropped);
- `autoTune` (when Auto-Tune ran or sensitivity was measured at fixed thresholds): `level` (null for fixed thresholds), `sensitivityMeasured`, `pointTargetPerHour`, `totalFrames`, `poorConditionFrames`, `poorConditionSharePercent`, `sampledFrames`, `sampledHours`, `rejectedDirtyBlocks`, `blocks` (`startFrame`, `endFrame`, `frameCount`, `hours`), `chosenThresholds`, `estimatedNullRatesPerHour`, `measuredNullRatesPerHour`, `measuredNullCounts`, `profiles` (each level's `thresholds`, `estimatedNullRatesPerHour`, `targetsPerHour`), `sensitivity` (`meteor`, `satellite`, `point_flash`, each with `injected`, `recovered`, `recoveredFraction`, `confidenceInterval90` (`[low, high]` per amplitude sigma), `mergedWithReal`, `wrongKind` and `missed`, or null when sensitivity is off), `recovery50Sigma`/`recovery90Sigma` (or null) and `notes`;
- `screeningImages`: `starMotion`, `masks`, `eventsMap`, `referenceFrame`;
- `eventFrames`: every frame with an event, with `frame`, `file`, `time`, `timeSource`, `width`, `height` and `events`. Each event has `id` (E1…), `kind`, `category` (`single-frame-streak`, `multi-frame-track`, `aircraft-trail` or `point-flash`), `poorConditions` (boolean; true when the event touches a flagged poor-condition frame), `frameCount`, `matches` (signs it fits, not a forced label), `frames` (indices; a track or merged trail appears on each of its frames), `primaryFrame`, `file`, `time`, `timeSource`, `x`, `y`, `start`/`end` (`x`,`y`), `lengthPx`, `angleRadians`, `angleDegrees`, `peakSnr`, `dottedSpacingPx`, `sourceCount`, `starShaped`, `reason`, `colour` (`red`,`green`,`blue` at the brightest point, or null) and `images` (`before`, `event`, `after`, `frameView`, `frameThumbnail`, the index `frame` of the frame they show, which is the middle one of an event across several frames, and `cutout`, the cut-outs' place in it as `x`, `y`, `width`, `height`).

When there are detections, **Night highlights** leads with likely crossings, grouping compatible fragments and including strong events from poor conditions. **Blink** compares the selected observation with adjacent frames. The JSON adds `highlights` with the cover ID and member IDs, plus `review` and per-frame `observations` on each event. Observations include their endpoints, peak and any available `evidence`; its `newLight` is the share of the trail's light that is in neither neighbouring frame once the stars' motion is allowed for (1: all of it is new; near 0: a star pattern). The time and file refer to the first frame and `images.frame` identifies the exposure shown. An unsuccessful link can still yield individual streaks or dotted trails that pass their own thresholds. Local foreground alarms are omitted from the whole-night sky threshold estimate.

The overview gives counts and a table of all events, then a map of the night on which each kind can be switched on and off (poor-condition events are off at first). Sections for the main single-frame streaks (meteor candidates), multi-frame tracks (possible satellites), dotted trails (possible aircraft) and point flashes follow, with a card per event: before/event/after cut-outs, what it matches and why, time, frame, position, length, direction, brightness, colour, the whole frame, and links to the full-size viewable copy and the original file. Folded sections come last: the poor-condition events with their own counts, the screening (conditions and flagged frames, segments, star motion, masks, excluded areas), the suggested exclusions (unapplied boxes where false alarms keep coming back, with what each would take out), Auto-Tune or the sensitivity at fixed thresholds when either ran (chosen thresholds, verification null rates, profiles, injected sensitivity or "Sensitivity not measured", sampled clean blocks and notes), and the run information (detection kinds, thresholds, minimum streak length, Auto-Tune level and whether sensitivity was measured). Tables scroll in their own box.

### `context`

```
spacepixels-cli context [<session>] [--folder <dir>] [--report <detections folder>] [--text] [--workspace <folder>]
```

Writes the prompt that starts the user's own AI agent on a session: the same text as **Agent ▾ → Copy prompt for an agent…** in the window ([manual](MANUAL.md#command-line)). The user pastes it into the agent and types a question under it. It points to files rather than copying them, since the agent reads them itself:

- this SpacePixels: its version, where the running copy is (executable, jar or development classes), the full path of this command line, and the local documentation files' full paths with what each document is for. A released installation finds its launcher and `docs` folder beside the running jar; a development build inside a checkout names its project folder, the built launcher under `build/install/SpacePixels/bin` when present (otherwise the Gradle wrapper and the `spacepixelsCli` task), and the checkout's documents, with JTransient's `ALGORITHM.md` from the sibling checkout. A document not found locally is linked on GitHub at this version's tag;
- the session: its frames, its workspace and session name (or how to make a workspace), the files saved with the frames, and the latest report (or the one named with `--report`) with its `report-data.json`, `detection_config.json` and `detection_report.html`;
- a summary of that report: when and by which versions it was made, the frames kept and rejected, the findings per kind, the faint-mover searches, the transparency check, and the run's settings that differ from the defaults (at most 15);
- how results come back: answers in the agent's own chat, the [boards](#agent-boards) function for any blink, image or other evidence and the user's feedback (it is made for this purpose), and the agent's own files in an `_agent` folder;
- a closing "My question:".

It sets the agent no rules: the user's own agent settings decide what it may do, and [For agents](#for-agents) gives the facts they need. The site is named by its observatory code only. In a workspace of several sessions with none named, the prompt lists each session with its prepared frames and latest report instead. `--folder` names a session's frames, or the folder holding its `prepared_` folder, without a workspace, as the window's session is; a workspace above the frames is named when they are one of its sessions. The result has `program` (the running executable, jar or development classes folder), `workspace`, `site`, `session`, `frames`, `report`, `commandLine` and `docs` (the installation's docs folder, or the project folder for a development build), and the text in `prompt`. `--text` prints the prompt alone instead, ready to paste; a failure still prints the JSON document with its `problem`. `context` only reads.

## For agents

The user starts an agent on a session with [`context`](#context) or **Agent ▾ → Copy prompt for an agent…** in the window, and asks it questions. The agent may run this command line, its own tools and its own programs; the user's own agent settings decide what it may do without asking. This section gives the facts those settings need: a general-purpose agent cannot tell from a command's name that it changes what the window shows.

**What each command changes.**

| Command | What it changes |
|---|---|
| `inventory`, `link`, `orbit`, `coverage`, `offsets`, `quality`, `sky`, `sources`, `context` | Nothing: they only read. |
| `objects` | Nothing. With `--measure-faint-movers`, it saves the measured sub-stacks beside the report (`mpc_measurements.json`), and later commands and the window use them. |
| `board` | Listing a board changes nothing. Adding a panel writes the board file (`boards/<name>.board.json`, or the file named); `--remove` and `--title` change it. The user's marks are in the review file, which only the window writes. |
| `exclude` | Listing changes nothing. `--frames`, `--board` and `--clear` change the session's `excluded_frames.json`, which the window and later runs use; `--include` and `--clear` take frames back. |
| `profile` | `get`, and `defaults` without `--out`, change nothing. `set` writes `--out`, else `--file`, else the user's saved profile, which the window and later runs use. |
| `tune` | Nothing. `--out` writes a profile file. |
| `stamps` | Adds pictures to the prepared session's `stamps` folder. |
| `detect` | Adds a report folder (`detections_<time>`) beside the frames; earlier reports stay. A `--folder` run that converts its frames writes the converted copy first. |
| `prepare` | Adds the prepared frames (`prepared_<time>`) to the session; the original frames stay. |
| `solve` | Saves the plate solution, the sky catalogue, the plate correction and the known-object predictions with the prepared frames. |
| `identify`, `itf` | Save their results beside each report (`later_identifications.json`, `identification_checks.json`). `identify` also adds the objects it finds to the session's known-object predictions, and `identify --object` and `itf --object` write into the object's file, or with `--report recovery_<time>` into the recovery report. |
| `object`, `recover` | `object <name>` alone lists the object. With detections, `--board`, `--measure` or `--clear` it writes the object's file (`objects/<name>.object.json`), and `--link-reports` writes the reports' `linked_nights.json`. `recover` writes the object's file only with `--save`. |
| `export` | Writes `--out`, and saves a faint mover's sub-stack measurement beside its report as `objects --measure-faint-movers` does. `--test-mpc` sends the file to the MPC's test service and records the test in the object's file. |
| `evidence` | Writes the pack into `--out`, and saves faint movers' sub-stack measurements as `export` does; `--test-mpc` works as for `export`. |
| `init` | Writes `spacepixels_workspace.json`. |
| `transients` | Writes its report in the output folder. Auto-Tune replaces the saved calibration beside the frames. Optional candidate and converted RAW files also go in the source folder. |

**What goes online.** `solve` asks the plate solver (the online Astrometry.net service by default, which receives one frame), the Gaia archive and JPL; `identify` asks JPL and IMCCE's SkyBoT; `itf` downloads the MPC's Isolated Tracklet File, and so does `identify` with `--object` or `--report recovery_<time>` when there is no copy; `offsets` asks JPL Horizons; `init --site` looks the code up at JPL Horizons; `export --test-mpc` and `evidence --test-mpc` send observations to the MPC's test service. Known-object predictions are made for the workspace's site, so those requests carry its position.

**The window.** It reads a report when it opens it, and does not follow changes made while it is open. Close a report in the **Asteroids & Comets** window before changing it from the command line: the window keeps the measurements it opened with and would write them back.

**The agent's own files.** A folder named `_agent` in the workspace (or beside the session's frames) holds them well: a folder whose name starts with `_` is never taken for a session.

**Showing results.** The agent answers in its own chat. To show pictures or blinks of frames, or to ask the user something they answer by looking (a mark of up to three words of the agent's choosing per panel, a comment, a clicked position), it writes a [board](#agent-boards); the user opens it from **Agent ▾ → Open board…**, and `board <name>` reads the marks back.

## Agent boards

A board is how an agent shows its results to the user in SpacePixels, and how the user's verdicts get back to the agent ([feature request F38](FEATURE-REQUESTS.md#f38-agent-board-the-agent-shows-results-and-the-user-reviews-them)). The agent writes the board file, with `board` or directly. The user opens it from **Agent ▾ → Open board…** in the main window, with no session open, and marks each panel. On panels linked to detection reports (`objects`), **Open report** opens the HTML report in the browser and **Asteroids & Comets…** opens that report directly in the Asteroids & Comets window (pre-selecting the object) without changing the main window's session. The marks are saved in a separate review file, so the agent never overwrites the user's marks and the user never changes the agent's panels. The window reads the board again whenever its file changes, so panels appear while the agent works.

### The board file

`<name>.board.json`, UTF-8 JSON:

```json
{
  "version": 1,
  "title": "Candidate review, 2026-12-01",
  "workspace": null,
  "panels": [
    { "id": "cand-T9", "title": "T9 over four nights", "note": "Linked on 23, 24 and 28 Aug; found again on 27 Aug at SNR 35.",
      "blink": { "size": 64, "frameMillis": 500,
                 "cutouts": [ { "session": "2026-08-23_field_A", "frame": "frame_000004.fit", "x": 1021.4, "y": 3502.7,
                                "label": "23 Aug · detected as T2" },
                              { "session": "2026-08-27_field_A", "frame": 2, "x": 1006.7, "y": 3936.9, "size": 96,
                                "position": "recovered", "predicted": { "x": 1006.2, "y": 3937.7 }, "uncertaintyPixels": 31.6 } ] } },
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
| `cutouts[].position` | Optional: where the centre comes from. `detected`: the object was detected in this session (or the orbit fits its detections there). `recovered`: found near the prediction by a search along the path, as `recover` does; `possible`: possibly found. `predicted`: only the orbit's prediction. The window draws a detected or found place with solid ticks and a prediction with dashed amber ticks and a circle of its uncertainty. Absent: drawn as detected. |
| `cutouts[].predicted` | Optional, with `recovered` or `possible`: `{ "x", "y" }`, where the orbit predicted the object in the frame; the window marks it too. |
| `cutouts[].uncertaintyPixels` | Optional: the prediction's uncertainty, the semi-major axis of its error ellipse, in the frame's pixels. A prediction whose uncertainty is larger than the largest cut-out holds (248 px) is not shown. |
| `cutouts[].time` | Optional: the frame's middle time (ISO 8601, UTC), for the window's captions. |
| `panels[].objects` | Optional: the objects the blink follows (`session/report#id`), as `board` writes them, so the panel can be made again. The first is the original detection: the one the panel was made for. |
| `panels[].orbit` | Optional: the joint orbit, `{ "a", "e", "i", "rmsArcsec", "observations", "places", "arcDays" }` (AU, degrees, arcseconds; how many observations it is fitted to, how many of them are measured places, and the days they span). |
| `panels[].sessions` | Optional: what happened in each session the orbit falls in, in time order: `{ "session", "result", "objects", "time", "snr", "controlSnr", "offsetArcsec", "uncertaintyArcsec" }`. `result` is `original` (the session of the first object), `detected` (another of the objects), `found` or `possible` (by the path search), `not found`, `not searched` (the prediction is too uncertain for the search, or `--no-search`), or `too uncertain` (no cut-out). `objects` are the detections there; `snr`, the highest control's `controlSnr` and `offsetArcsec` come from the search; `uncertaintyArcsec` is the prediction's. The window's summary and the cut-outs' statuses come from it. |
| `cutouts[].stack` | Optional: a list of `{ "frame", "x", "y" }` in the same session. The cut-out is then the mean of those frames, each cut centred on its own position after subtracting its median, so an object moving along those positions adds up while the stars smear out. `frame`, `x` and `y` of the cut-out give the reference the centre ticks follow. |
| `marks` | Optional: the marks the user chooses from, one to three words in the order of the keys 1 to 3. Without it: `real`, `artefact`, `unsure`. A frame-check board has `exclude` and `keep`. |
| `frameCheck` | Optional: `{ "folder": ..., "report": ... }`, the folder of a session's frames that the board asks about, absolute or relative to the board's folder. Its panels name their `frame` (a file name); the Board window then offers **Exclude Marked Frames and Run Again**, and `exclude --board` excludes the frames marked `exclude`. |
| `blink.size` | The cut-outs' size when they give none (64). `blink.frameMillis` (50 to 10000) is still accepted but no longer used: the window does not play blinks, the user steps through them. |

Every cut-out, single or stacked, is stretched from its own median and σ (from the median absolute deviation), by default from 2σ below to 8σ above the median in a straight line, with the frame's first row at the bottom, as FITS stores it; `stamps` uses the same default. In the window the user can change the black and white points (in σ) and add an asinh curve; every cut-out still uses its own sky, so a blink stays comparable. Nothing is resampled: cut-outs of frames with different pixel scales show different sky areas. Cut-outs are enlarged by whole factors, so pixels stay square. The window marks the centre with two ticks that leave it clear (solid from the left and above where the object was detected or found, dashed from the right and below at a prediction). It opens a blink as an overview, its cut-outs grouped by consecutive `session`, and shows one cut-out alone, zoomable, when the user picks it. It gives each cut-out a status from its session's entry in `sessions`, else from `position` and `objects`: the session of the first of `objects` is the original detection, other sessions of `objects` are also detected, `recovered` is found by search, `possible` possibly found, and `predicted` a prediction (not found, or not searched, as its `label` says). Above the cut-outs it shows a summary: the original detection, the detections linked to it, the joint orbit, a line for each other session with what happened there, and the question the verdict answers, then the agent's `note`. A cut-out without `position` in a panel without `objects` gets no status, and its `label` alone says what it shows.

### The review file

`<name>.review.json` beside the board, written only by the Board window:

```json
{
  "version": 1,
  "board": "candidates-2026-12-01.board.json",
  "marks": {
    "cand-T9": { "mark": "real", "comment": "stays centred on all four nights", "markedAtUtc": "2026-12-01T14:02:31.120Z",
                 "panelTitle": "T9 over four nights", "panelFingerprint": "5d41a0c2",
                 "positions": [ { "cutout": 3, "session": "2026-08-27_field_A", "frame": "frame_000002.fit", "stack": false,
                                  "x": 1006.71, "y": 3935.86, "centroid": true, "snr": 12.4,
                                  "measuredAtUtc": "2026-12-01T14:03:10.402Z" } ] }
  }
}
```

`mark` is one of the board's marks (`real`, `artefact`, `unsure` unless the board names its own), or null when the user only commented. `panelFingerprint` is the CRC-32 of the panel's JSON when it was marked. If the agent changes the panel later, the mark is shown as out of date, and `board` reports `changedSinceMarked`. A mark stays when its panel is removed.

`positions` are where the user found the object, one per cut-out (`cutout` counts the panel's cut-outs from 1), in the frame's pixels. The user clicks on the object in the window, and the window measures the source there: the windowed centroid that JTransient's sub-stack astrometry uses, started at the click, with the frame's FWHM card (4 px without one) and the local sky from a ring around the click. The centroid is kept (`centroid` true, with its signal-to-noise `snr`) when its signal-to-noise is at least 3 and it settles within 2 FWHM of the click; otherwise the click itself is kept (`centroid` false). On a stacked cut-out (`stack`), the place is in its reference frame, the cut-out's `frame`, whose path position the stack is centred on. `board` lists the positions with each panel. A right-click on the cut-out takes its place away. In the window, the keys 1, 2 and 3 mark a panel, 0 clears the mark, N goes to the next unmarked panel, Up and Down move between panels, Left and Right show the cut-outs one at a time, O the overview, + and - zoom, and F fits the cut-out to the window. A click places the object only on a cut-out shown alone; in the overview it opens that cut-out.

## Output and exit codes

Every document has `schemaVersion` (1), `command`, `version`, and `exitCode`; commands on sessions add `workspace`, `site` and one entry per session in `sessions`, with `status` and, when a session failed, `problem` and its own `exitCode`. A failure before any session is worked on gives `problem` at the top. So does a command line that cannot be read (an unknown option, an option without its value, or a value given to a switch such as `--clear=false`), with exit code 2. `help` and `--help` print plain text.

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
spacepixels-cli init sessions
spacepixels-cli prepare --workspace sessions
spacepixels-cli solve --workspace sessions
spacepixels-cli detect --workspace sessions
spacepixels-cli inventory --workspace sessions
spacepixels-cli link --workspace sessions --control <one session>
spacepixels-cli itf --workspace sessions
spacepixels-cli objects <session> --ids <id,...> --measure-faint-movers --workspace sessions
spacepixels-cli coverage <session/report#id>... --workspace sessions
spacepixels-cli stamps <session> --ids <id,...> --workspace sessions
spacepixels-cli board candidates <session/report#id>... --panel <id> --workspace sessions
spacepixels-cli board candidates --workspace sessions
spacepixels-cli object <name> --board candidates --panel <id> --workspace sessions
spacepixels-cli orbit --object <name> --workspace sessions
spacepixels-cli export <session/report#id>... --one-object --out candidate.psv --workspace sessions
spacepixels-cli evidence --object <name> --out pack --check-schema --workspace sessions
```

`link` finds the objects seen on several nights; `itf` says which of them the MPC already has as unidentified tracklets, and the status says which are known asteroids; `coverage` shows where a linked object's orbit falls in other sessions, for example a short visit where it was too faint to be detected on its own; `stamps` gives pictures to judge a candidate by eye; `board` puts the candidates in front of the user as blinks that follow each orbit, and reads back the user's verdicts; `object` keeps a candidate with the places found or clicked on the board, which `orbit --object` fits; `export --one-object` writes one linked object's nights to report, in one tracklet; `evidence` puts the report, the pictures and the checks together for others to judge.

Run one command at a time per workspace: detection uses a lot of memory, and two commands writing the same session would compete. With the Gradle task, set a fixed JVM heap with `-PcliMaxHeap=8g` (see [README.md](README.md#headless-command-line-spacepixels-cli)).
