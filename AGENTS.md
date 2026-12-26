# SpacePixels

SpacePixels looks for things that move or change in a night of astronomical pictures: asteroids, comets, satellites, meteors and variable stars. It prepares the frames, runs the detection, shows the result in a report, and helps to follow an object over several nights and report it to the Minor Planet Center (MPC). A finding is a **candidate** for a person to check, never a confirmed object or a discovery.

This file is the big picture. Keep it in mind for every change. The details are in the documents under [What to read](#what-to-read).

## How it fits together

Three repositories are developed together. **SpacePixels** is the application, **JTransient** decides what is detected, and **JPlateSolve** finds where on the sky a frame points.

```text
frames of one night (FITS, XISF, camera RAW)
  └─ SessionPreparation: aligned by Siril, or by SpacePixels' own star alignment → 16-bit mono FITS
       └─ FitsImportService → ProcessingSession in the window, or a folder for the API and the command line
            ├─ PlateSolveService → JPlateSolve → plate solution in the frame headers
            ├─ SkyCatalogueClient → PlateCorrectionFitter → the corrected position on the sky
            ├─ SolarSystemClient → predicted asteroids and comets
            └─ DetectionOperation: preparation → masks → quality check → Auto-Tune → detection → report
                 ├─ detection: StandardDetectionPipelineService → JTransientEngine.runPipeline → PipelineResult
                 └─ report: ReportExporter → detections_<time>/ with detection_report.html and report-data.json
                      ├─ SavedReportOverlays → findings drawn in Blink and Preview Frame
                      └─ Asteroids & Comets, and the commands identify, itf, link, orbit, recover, evidence, export
                           → mpc package → evidence packs and the file for the MPC

pictures from a camera on a tripod → TransientsService → JTransient's fixedcamera package → transients_<time>/
```

- **Four ways in, one run.** The window (`DetectionTask`), the Java API and `spacepixels-cli detect` all call `DetectionOperation`. Iterative detection prepares and checks the frames once, then runs the same operation for each pass.
- **The engine reads no files and knows no sessions.** It gets pixels, times and a `DetectionConfig`, and returns a `PipelineResult`. The report shows that result and never changes it.
- **The report folder is the interface to everything later.** Asteroids & Comets, the viewers and the follow-up commands read `report-data.json`, also from older versions. What is not in it cannot be used later.
- **A run works on a snapshot.** It takes the frames, settings, catalogue, plate correction and excluded areas when it starts (`SkySnapshot`, `ReportRunContext`), and does not look at the window again.
- **Objects live longer than a report.** Links between nights, recovered nights (`recovery_<time>/`), measurements and MPC records are files beside the reports. The command line also keeps object files in its workspace.
- **Meteor Watch is a separate path.** It has no session, alignment, plate solution or plate correction, and works in camera pixels. It shares the job system, the progress window and the report style, not the detection.

## Check every change against this list

Most rows come from something that was really forgotten, in a feature that otherwise worked. Go through the list before writing code, and again before committing.

| Ask | Why |
| --- | --- |
| **Engine or application:** does it change what is detected? | Then it belongs in JTransient, with a [real-data comparison](DEVELOPER.md#real-data-regression) that the maintainer sees before the commit. |
| **Every way in:** does it work in the window, the API, the command line and iterative detection? | The automatic faint-mover speed first existed only in the window; the others ignored it and still wrote it into their settings file. |
| **Tuning and previews:** do Auto-Tune, Preview Frame, Test Star Mask and Manual Transient Inspection still show what detection will do? | On long sessions, Auto-Tune could once pick frames that quality control rejects. |
| **Position:** does it use the corrected plate solution (`WcsSolutionResolver`), and the current one? | Asteroids & Comets once used the uncorrected header, 5 to 20″ off, and later kept an old correction while it was open. |
| **Every kind of finding:** tracks, streaks, single-frame events, slow, faint and trailed faint movers, variable stars? | `FindingCategory` lists them. Paths of faint movers that left the picture were once kept as positions. |
| **Every origin of a night:** detected, recovered along an orbit, clicked on a board, linked from another session? | The check against other observers' tracklets once covered only detected nights. |
| **Frames left out:** does it handle frames rejected by quality control or excluded by the user, and keep the original frame numbers? | Frame numbers in an inspector were wrong as soon as a frame had been rejected. |
| **Unknown is not zero:** what does it show when a match, a time, a site, a magnitude or a service is missing? | The import reported a shift of 0 pixels when it had matched no stars. Say "not measured" or "not checked". |
| **No silent fallback:** if it takes a slower or simpler way, or skips a step, does it say so? | The faint-mover search moved from the graphics card to the processor without a word, and then covered less. |
| **Input variety:** 32-bit, signed, compressed, XISF, colour, an image outside the first FITS part, no times, no plate solution, file names in any language? | 32-bit frames, images outside the first FITS part and Greek file names have each failed once. See the [input contract](DEVELOPER.md#the-packages). |
| **Unusual nights:** a few frames, a few minutes, few stars, a crowded field, clouds? | A short session once blocked **Save** and **Detect**, and a field with few stars bent the plate correction. |
| **Large sessions:** what does it hold in memory, and for how long? | Frames come through a loader. Do not keep them, or copies of them, for convenience. |
| **Cancel and close:** does Cancel reach its loops, workers and outside programs, and is unfinished output removed? | Cancel did nothing in long Meteor Watch runs, and a finished Siril step once waited up to 24 hours for a leftover helper. |
| **Something changed meanwhile:** another import, a new solution, a new catalogue, a window left open? | A late result belongs to the session that asked for it. Whatever is open must follow the new state or say that it is out of date. |
| **The user's files:** can it change a source frame, saved settings or an earlier output? | Only an accepted plate solution is written into a frame. Files are replaced when complete (`StagedFile`). New runs get new folders. |
| **Where it is saved:** does it belong to the data set, the report or the application? Are older files still read? | Areas to leave out were kept for the whole application and were used on another data set without a word. |
| **Repeatable:** does the same input give the same result? | If a time limit or a timed sample can change the result, the report must say what was chosen. |
| **Online services:** does it follow the [rules for requests](DEVELOPER.md#design-patterns-in-use), and survive a changed or missing answer? | One missing column in an answer from JPL sent asteroid paths off the frame. |
| **Privacy:** can the observer's place, name or folder paths reach a public file, a picture, an upload or a commit? | A Meteor Watch report names its full source folder, which had to be removed by hand before the report was shared. |
| **Output:** are the report, `report-data.json`, the command's JSON, MANUAL, CLI and API documents up to date, and do links from the window still open the right section? | The user and other programs meet the result there. |
| **Simpler:** could it do less, or use what is already there? | See the [principles](DEVELOPER.md#principles). The maintainer wants to hear such proposals. |

## Decisions that stand

The maintainer decided these. Do not propose the opposite again without new facts.

- **JTransient owns detection.** SpacePixels has no detector of its own and does not correct the engine's results. ([Principles](DEVELOPER.md#principles))
- **One implementation for each operation,** and the window, the API and the command line only call it. ([Entry points](DEVELOPER.md#entry-points-to-the-engine))
- **Declined detection ideas stay declined.** Read [JTransient's list](../JTransient/FEATURE-REQUESTS.md#declined) before proposing a change to detection.
- **Source frames are not changed to help detection.** Uneven skies are not flattened. SpacePixels points out problem frames, and the user decides which to leave out.
- **Suggestions are never applied by themselves:** frames with an uneven sky, and areas to leave out in Meteor Watch. ([Uneven sky](MANUAL.md#frame-quality-control), [Meteor Watch](MANUAL.md#meteor-watch))
- **Known asteroids are used to check findings, not to make them.** There is no stacking at the predicted places of known objects.
- **The faint-mover search is on from the start.** A session too short for it gets a note, not an error. ([Faint movers](MANUAL.md#faint-movers-experimental))
- **A graphics card may give slightly different numbers, but must lose no candidate,** and the differences are measured. Speed-ups on the processor must give identical results. ([JT-08](../JTransient/DESIGN-IMPROVEMENTS.md#jt-08-performance-cpugpu-efficiency-and-faint-path-overhead))
- **Hidden detection settings stay hidden.** The maintainer chooses the class of every setting. ([Settings](DEVELOPER.md#settings))
- **Siril aligns first.** SpacePixels' own alignment takes the frames Siril leaves out, or all of them when Siril is missing. Raw colour frames need Siril. ([prepare](CLI.md#prepare))
- **AI agents work through the command line.** There is no MCP server. Boards show candidates to the user, and only the user marks them. ([F38](FEATURE-REQUESTS.md#f38-agent-board-the-agent-shows-results-and-the-user-reviews-them))
- **No follow-up list across reports.** The planner finds the next opportunities for the object at hand and exports them.
- **No code for older library versions.** The three repositories change together. ([Principles](DEVELOPER.md#principles))
- **Libraries go to Maven Central first.** Release packages of SpacePixels are built only against the published libraries.

When the maintainer makes a decision of this kind, add one line here, with a link to the reason if it is written elsewhere.

## What to read

Before changing code, read the [principles](DEVELOPER.md#principles), the [design patterns](DEVELOPER.md#design-patterns-in-use) and the [working rules](DEVELOPER.md#working-rules). For a common addition (a setting, a job, a report section, a viewer layer, a session file), follow [How to add](DEVELOPER.md#how-to-add). Then read what belongs to the area. [HIGH_LEVEL_DESIGN.md](HIGH_LEVEL_DESIGN.md) is long: open the section you need, do not read it from the start.

| Area | Packages | Read |
| --- | --- | --- |
| Detection, quality control, Auto-Tune | JTransient; `detection` | [ALGORITHM.md](../JTransient/ALGORITHM.md) for the stage, [engine invariants](../JTransient/DEVELOPER.md#engine-invariants) |
| Import and preparation | `fits`, `preparation` | [Input flow](HIGH_LEVEL_DESIGN.md#desktop-import-flow), [notes](HIGH_LEVEL_DESIGN.md#input-preparation-and-plate-solving), [preparation](docs/features/preparation-integrations.md) |
| Plate solving, sky catalogue, plate correction | `platesolve`, `skycatalog`, `solarsystem`; JPlateSolve | [WCS flow](HIGH_LEVEL_DESIGN.md#plate-solving-and-wcs-flow), [plate correction](HIGH_LEVEL_DESIGN.md#sky-catalogue-and-plate-correction) |
| Window, jobs, viewers | `gui`, `jobs`, `tasks`, `session` | [How a user action runs](DEVELOPER.md#how-a-user-action-runs), [the session](DEVELOPER.md#the-session), [viewers](DEVELOPER.md#frame-viewers) |
| Settings | `config`, `gui` | [Settings](DEVELOPER.md#settings), [CONFIG.md](../JTransient/CONFIG.md) |
| Report | `report` | [The report](DEVELOPER.md#the-report), [details](HIGH_LEVEL_DESIGN.md#report-details) |
| Asteroids & Comets, orbits, MPC, evidence | `mpc`, `evidence`, `solarsystem` | [Reporting to the MPC](MANUAL.md#reporting-to-the-minor-planet-center), [follow-up notes](HIGH_LEVEL_DESIGN.md#follow-up-planning-and-linked-visits) |
| Command line, agents, boards | `tools.cli`, `board` | [CLI.md](CLI.md) for the command, [entry points](DEVELOPER.md#entry-points-to-the-engine) |
| Java API | `api` | [API.md](API.md) |
| Meteor Watch | `transients`; JTransient's `fixedcamera` | [Design](HIGH_LEVEL_DESIGN.md#eustartalesspacepixelstransients-fixed-camera-mode), [MANUAL](MANUAL.md#meteor-watch), [transients](CLI.md#transients) |

- **Pending work** is in [DESIGN-IMPROVEMENTS.md](DESIGN-IMPROVEMENTS.md) (design and refactoring) and [FEATURE-REQUESTS.md](FEATURE-REQUESTS.md) (functionality). An item there is a proposal, not an instruction to implement it; discuss before changing code, unless the maintainer has decided it.
- **`LOCAL-ENVIRONMENT.txt`** in the repository root, if it exists, holds this machine's paths: tools, test datasets, scratch folders and memory limits. Keep it limited to machine configuration and resource locations; task summaries, experiment results and recovery instructions belong in the task's scratch folder. It is git-ignored and differs per machine. Never commit it, and never copy its paths into tracked files, commit messages or published reports. If it is missing and you need a path, ask the maintainer.

## New features: "How it fits" comes before code

A new feature in [FEATURE-REQUESTS.md](FEATURE-REQUESTS.md) starts with a short section of this name, which the maintainer reads first:

1. What the user gets, in one or two sentences.
2. Where it joins the picture above, and which existing code it uses instead of writing its own.
3. The rows of the list above that matter for it, with an answer to each. One line names the rows that do not apply.
4. What could be left out to keep it simpler.

## Working habits

- **Libraries and callers change together.** A library change updates its SpacePixels callers in the same piece of work.
- **Branches.** For work assigned to an individual agent, work directly on the current branch (normally `master` or `main`); do not create or switch to a separate task or feature branch. Create a new branch only when the maintainer explicitly starts an agent collaboration. The collaborating agents use that shared branch.
- **Progress.** Give a brief progress update at least every minute during ongoing work, and sooner when there is a meaningful finding, problem or change of direction.
- **Scratch work.** Keep diagnostic programs, test outputs and harnesses in a scratch folder outside the repositories.
- **Commits.** Stage only your own changes; leave unrelated working-tree edits alone. Always commit and push your own completed, verified changes following the commit rules in [DEVELOPER.md](DEVELOPER.md#working-rules), unless waiting on a required pre-commit check (such as reporting real-data regression differences) or told otherwise.
- **Documents.** Keep them true in the same change, this file included: update it when the picture, the list or a decision changes.
- **When you are unsure whether something is wanted,** ask rather than guess.

## Code review rules

Report evidence-backed, actionable findings. For each finding, cite the affected code and explain the practical consequence. If you find none, say “No actionable findings” and mention any material limits on what you verified. Apply fixes only when the maintainer asks.
