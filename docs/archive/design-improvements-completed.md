# Completed Design Improvements Archive

Historic record of completed items moved out of [DESIGN-IMPROVEMENTS.md](../../DESIGN-IMPROVEMENTS.md). Earlier October 2026 completed items remain in git history (`git show 0490239^:docs/archive/design-improvements-completed-2026-10.md`).

---

## SP-26. Review of the sky-catalogue fallback services (Items 1–5, 7–11)

**Completed (2026-11-11).**

- **Items 1–5:** Truncated cone search `OVERFLOW` handled as a partial step; server-side column selection and `V < 2` filtering on mirrors; tangent-plane polygon containment near celestial poles (`SkyField`); failed copies recorded in fetch summary without flagging a complete catalogue incomplete; unresponsive copies skipped for later questions in the same attempt.
- **Items 7–10:** Cleaned planned-step bookkeeping at front of `pending`; standardized service names (`Gaia via VizieR`); exact HTTP status reporting and parse failure cause logging; updated manual documentation for fallback depth rows and query behaviour.
- **Item 11:** Retained observing site in saved JPL addresses for reproducibility.

---

## SP-27. Asteroids & Comets window review (Items 2–6)

**Completed (2026-11-19).**

- **A designation drops the other nights without saying so:** Updated `AsteroidsCometsWindow` so the object table's *Observations* column explicitly distinguishes linked nights included in the ADES file (`· +N nights`) from linked nights omitted due to an MPC designation, known name, *This night only*, or submitted status (`· N linked nights (not in file)`), and Export Ready notes state `(this night only; N linked nights are not in this file)`.
- **A failed station check forgets an earlier disagreement:** Tracked `checkedStationCode` in `AsteroidsCometsWindow` so a failed JPL Horizons lookup keeps an earlier disagreement blocking export for the same observatory code until a subsequent check agrees (or the code changes). Export stays allowed when never checked, with an explicit note in the Export Ready area (Option A).
- **MPChecker is given code 500 when no observatory code is set:** `MpcExport.mpcheckerValues` now rejects blank or malformed observatory codes instead of silently substituting `500`. Clicking *Check with MPChecker* with no configured code prompts the user with an explanation of `500` (geocentric) and options to either use `500` explicitly or enter a 3- or 4-character MPC observatory code.
- **Faint-mover measurements, observation ticks, and light curves last only while the window is open:** Added `mpc.SavedMeasurements` (`mpc_measurements.json` written atomically beside the report) so faint-mover sub-stacks, changed observation ticks, and measured light curves are restored when reopening the window and picked up across linked nights.
- **Closing the window leaves Find_Orb running:** Tracked `findOrbWorker` (and `stationWorker`) in `AsteroidsCometsWindow` and cancelled them with interruption in `dispose()`, terminating the external Find_Orb process cleanly.

---

## SP-29. One evidence pack for the window and the command line

**Completed (2026-12-14).** Stage 1 d1a60b5, stage 2 c645d18 + ec04f06, stage 3 in the commit that moved this item here.

**Decided 2026-12-14.** The maintainer asked to align the two evidence packs under the shared-code principle. Both write through `EvidencePack` and draw with `MotionStacks` and `EvidencePictures`, but each builds an object's contents its own way: the Asteroids & Comets window with `ReportEvidence.object`, from its report and linked nights, and the command line with `EvidenceSteps.object`, from the workspace's object files. Every evidence feature since the window's pack went into the command line only, so the window's pack has no magnitudes, filters or colours, no program and observers, no known-object checks or MPC test records, no notes on sub-stacks left out, and no section for nights found along the orbit; its pictures follow the object's detected positions, the command line's the orbit's path. The window's MPC file also comes from other code than `export` (no magnitudes; a weak sub-stack blocks the file instead of being left out). Only gathering the input needs to differ: the window has one report with its linked nights and the user's ticks; the command line has the object files, with places found along the orbit.

Stages, each committed on its own:

1. **Shared assembly (behaviour unchanged).** Done 2026-12-14: `EvidenceAssembly.object` and `packNotes`; the command line only gathers the input, and the search's progress line is `TargetedSearch.search(session, …, log)`, shared with `recover`. A01 and A07+A10 packs built before and after are identical apart from the folder name (every picture, GIF, ADES file and CSV byte for byte). Moved the assembly of an object's evidence (orbit, nights and their pictures along the orbit, positions with offsets, filters, magnitudes, nights found along the orbit, notes) and the pack's general notes into `mpc.EvidenceAssembly`. Its input is neutral: each session's fitted observations with their sites, which sessions were detected, each night's prepared folder, the observations in the file, programs and observers, magnitudes, the site, the cloud limit and the frame cap. The command line gathers that from the workspace. Check: an evidence pack built before and after is the same apart from its date.
2. **The window uses it.** Done 2026-12-14: `ReportEvidence.input` gathers from the reports, the window passes its own orbit, `MpcContextFile` moved to `mpc` and is found from the report folder, the known-object checks are `EvidenceAssembly.knownObjectChecks`, and a report's session is `EvidenceAssembly.session` (the folder above `prepared_*`). The command line's A01 and A07+A10 packs are unchanged; the window's path on two real detection reports gives the orbit, offsets, program and checks, and on one night the pictures along the positions. The window gathers the same input from its report and linked nights (a linked recovery report is a night found along the orbit), fits the orbit with the same fitter, and reads programs and observers from the workspace's `mpc_context.json` when the report lies in one. The known-object checks read each report's saved checks, so both front ends share them. The window's pack then matches the command line's, except magnitudes until stage 3. The window's Evidence tab keeps following the object's positions, since it has no orbit for a single night.
3. **One export.** Done 2026-12-14: the weak-sub-stack rule is `LinkedExport.clearOnly` (with `reportable`, `leftOutNote`, `noneClearProblem`) and the magnitudes are `mpc.ExportMagnitudes`, used by `export` and the window; the window measures on a worker with a moving bar and keeps each night's measurement while it is open. Both DECam exports are byte-identical before and after (ADES files and command output); the window, opened unseen on a scratch copy of the 3 Nov session, gives A07's file with the weak sub-stack left out and the same lines and magnitudes as `export`. The window's MPC file is written by the same rules as `export` (weak sub-stacks left out, magnitudes measured with the whole night), so both packs hold the same file. Decided 2026-12-14: magnitudes are best effort and never stop the file. A position without one goes in with its position only, as `export` does today. A night or object without magnitudes gets a note saying why, never a problem. The reasons include:
   - no checked plate solution;
   - no saved Gaia DR3 catalogue;
   - too few comparison stars;
   - the object too faint, or only one reportable position that night;
   - the colour rule;
   - a failed measurement.

   Measuring takes seconds per night, so the window shows the file at once and adds the magnitudes when they are measured. The measuring starts as soon as the file is shown (decided 2026-12-14), on a worker, and runs again when the file changes. While it runs, a moving indicator next to the file says *Measuring magnitudes…*: an indeterminate progress bar like the one Identify all shows. **Save**, **Copy** and the pack wait for it to finish, or say that they would go out without magnitudes.
