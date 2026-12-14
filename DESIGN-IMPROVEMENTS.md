# Design improvements

This file lists design, refactoring and code-quality work for SpacePixels: changes to how the code is organised, not to what the application does. New or changed functionality is in [FEATURE-REQUESTS.md](FEATURE-REQUESTS.md). The current design is described in [DEVELOPER.md](DEVELOPER.md) and [HIGH_LEVEL_DESIGN.md](HIGH_LEVEL_DESIGN.md).

Every item here is a proposal until the maintainer decides on it. When an item is completed or closed, remove it from this file and append it to [docs/archive/design-improvements-completed.md](docs/archive/design-improvements-completed.md); describe implemented behaviour in DEVELOPER.md or HIGH_LEVEL_DESIGN.md, and use git history for the proposal and its reviews.

**How to use issue reviews.** Before implementing an item, evaluate its review comments against the current code. Record which comments are accepted, adjusted or rejected, why, and the relevant verification with the change. Reviews are input, not authorization to implement a proposal or automatic proof of a current bug. Recheck references and caller counts as other work lands.

## Pending work

| ID | Change | Priority | Size |
|---|---|---|---|
| [SP-21 / SP-22](#sp-21--sp-22-deferred-dependency-upgrades) | Deferred dependency upgrades (`nom-tam-fits` 1.23.1, Gson 2.15.0) | Low | Small each |
| [JT-04](#shared-logging-review-jt-04) | Shared logging review across all three repositories | Medium | Review first |
| [SP-26](#sp-26-review-of-the-sky-catalogue-fallback-services) | Unify sky-catalogue fallback chains (Item 6) | Medium | Small |
| [SP-27](#sp-27-asteroids--comets-window-review) | Asteroids & Comets window: Compute orbit vs "This night only" | Medium | Decide first |
| [SP-28](#sp-28-the-windows-live-session-as-the-input-snapshot) | The window's live session as the input snapshot (open from F41) | Low | Decide first |
| [SP-29](#sp-29-one-evidence-pack-for-the-window-and-the-command-line) | One evidence pack for the window and the command line | Medium | Medium, 3 stages |

Keep dependency maintenance (`SP-21`, `SP-22`) separate from refactorings, according to each item's timing.

Refactorings are intended to preserve behaviour. Changes to accepted inputs, viewer lifetime, settings policy or public contracts need explicit decisions under the [working rules](DEVELOPER.md#working-rules). Check implementation changes with the relevant unit and GUI mechanics tests. Items that touch detection or reports also need byte-identical deterministic `report-data.json`, `detection_config.json` and CSV content on the reference datasets, using the [normalization and comparison method](DEVELOPER.md#real-data-regression).

<a id="sp-21-upgrade-nom-tam-fits-after-the-dither-fix"></a>
<a id="sp-22-upgrade-gson-to-2150"></a>
### SP-21 / SP-22. Deferred dependency upgrades

- **SP-21 — Upgrade `nom-tam-fits` after the dither fix (deferred until upstream release).** Upgrade `nom-tam-fits` from the [current 1.23.0](DEVELOPER.md#dependencies) (SpacePixels and JPlateSolve; JTransient does not depend on it) to 1.23.1 when available, after confirming the fix for the dither sequence at blank and zero pixels (#908). With 1.23.0, dithered floating-point `.fz` frames still differ from cfitsio by about one quantization step in tiles with blank or zero pixels (1 ADU after SpacePixels' 16-bit conversion on a few hundred pixels); integer frames are exact.
  - *Verification:* coordinate across SpacePixels and JPlateSolve, repeat the comparison with cfitsio (through astropy), and run the reference-data regression in DEVELOPER.md; report any changed pixels or detection results before committing.
- **SP-22 — Upgrade Gson to 2.15.0 (deferred to the next dependency update).** Upgrade Gson from the [current 2.14.0](DEVELOPER.md#dependencies) to 2.15.0 across all three repositories, reviewing its change of the default `Map` type to `LinkedHashMap`.
  - *Verification:* round-trip saved settings files to verify values and compatibility, and run the relevant tests and reference-data comparisons from DEVELOPER.md.

### Shared logging review (JT-04)

**Maintainer decision (2026-11-02).** Review logging overall across SpacePixels, JTransient and JPlateSolve. The scope, review deliverables and verification are maintained once in [JT-04](../JTransient/DESIGN-IMPROVEMENTS.md#jt-04-review-logging-across-the-three-repositories).

SpacePixels' part covers GUI/CLI output, `DebugOutput` (which currently sits beside 50+ `java.util.logging` callers and mutates the global root logger), library diagnostic bridges, progress versus logging, subprocess output, error presentation and the owner of verbosity and destinations. Evaluate actual duplication and operational value before choosing changes. Current logging behaviour remains documented in [DEVELOPER.md](DEVELOPER.md).

### SP-26. Review of the sky-catalogue fallback services

**Scope: Item 6 refactoring remaining (rechecked after Gaia DR4, 2026-12-08).** Completed items (Items 1–5, 7–11) are archived in [docs/archive/design-improvements-completed.md](docs/archive/design-improvements-completed.md#sp-26-review-of-the-sky-catalogue-fallback-services-items-15-711).

- **Problem:** In `SkyCatalogueClient`, fallback chains are still written in four different styles across the services:
  - `askSimbad` loops over parallel arrays (`endpoints`, `services`, `places` for IDIA → Harvard → Strasbourg).
  - `fetchVariables` uses three sequential `if (alreadyDown) ... else { try ... catch ... }` blocks (VizieR TAP → Harvard cone → IDIA cone).
  - `fetchStars` branches on DR4 vs DR3 across sequential `skippedOrFailedStars` / `skippedOrFailedConeStars` helpers using two out-parameters (`String[] source`, `Double[] refEpoch`), five `Runnable` progress hooks, and a mutable `lastStars` field as a side-channel return value.
  - `fetchDepth` repeats sequential `if (!remaining.isEmpty())` chains for DR4 and DR3 (`depthFrom` / `depthFromCone`), and `depthQuery` and `starsInBox` duplicate the `halfDec`/`halfRa` box math (while `depthArchiveQuery` uses a circle query).
- **Proposal:** Follow the "few patterns applied consistently" principle: introduce a shared provider/mirror descriptor (service name, source label, endpoint, query/cone strategy and column mapping) and a single fallback loop returning a structured result, eliminating out-parameters, the mutable `lastStars` side channel, and duplicated box-bound math.
- **Verification:** Live probe of each provider, catalogue regression on reference datasets, and unit tests covering DR3/DR4 error and fallback transitions.

### SP-27. Asteroids & Comets window review

**Code review (2026-11-17); Items 2–6 completed (2026-11-19); rechecked 2026-12-08.** Completed items are archived in [docs/archive/design-improvements-completed.md](docs/archive/design-improvements-completed.md#sp-27-asteroids--comets-window-review-items-26). Only the decision below remains open:

- **Compute orbit ignores "This night only" and submitted-night filtering.** The ADES file (`LinkedExport.tracklet`) leaves out linked nights when **This night only** is ticked, leaves out nights already marked submitted or unsendable, and leaves out linked nights for designated/known objects. `AsteroidsCometsWindow.openFindOrb` ignores both `thisNightOnly` and `submitted()` across every orbit path: the default built-in solver (`OrbitDetermination.fitSited`) fits all linked nights regardless of site, and local/online Find_Orb adds every linked night whenever `LinkedExport.siteProblem` is null (dropping all linked nights if any linked night's site differs); `testItfOrbit` includes all linked nights too. The fitted orbit and the exported file can therefore describe different observations. Held open to decide whether the orbit should match the export selection or intentionally keep all linked nights.

### SP-28. The window's live session as the input snapshot

**Open from F41 (2026-12-02).** The [entry-point rules](DEVELOPER.md#entry-points-to-the-engine) give each operation one pipeline that starts from an input snapshot. Today `DetectionOperation.Request` splits `forFolder(File)` from `forSession(FitsFileInformation[], SkySnapshot)`, and `ReportRunContext.capture` branches on whether a live `SkySnapshot` was passed, while quality control and Auto-Tune still pass exclusions separately. Still to decide: whether the window's live-session values (unsaved edits, the session's sidecars held in memory) become that single snapshot passed to the shared pipeline, as F41 proposed. F41's other steps are done.

### SP-29. One evidence pack for the window and the command line

**Decided 2026-12-14.** The maintainer asked to align the two evidence packs under the shared-code principle. Both write through `EvidencePack` and draw with `MotionStacks` and `EvidencePictures`, but each builds an object's contents its own way: the Asteroids & Comets window with `ReportEvidence.object`, from its report and linked nights, and the command line with `EvidenceSteps.object`, from the workspace's object files. Every evidence feature since the window's pack went into the command line only, so the window's pack has no magnitudes, filters or colours, no program and observers, no known-object checks or MPC test records, no notes on sub-stacks left out, and no section for nights found along the orbit; its pictures follow the object's detected positions, the command line's the orbit's path. The window's MPC file also comes from other code than `export` (no magnitudes; a weak sub-stack blocks the file instead of being left out). Only gathering the input needs to differ: the window has one report with its linked nights and the user's ticks; the command line has the object files, with places found along the orbit.

Stages, each committed on its own:

1. **Shared assembly (behaviour unchanged).** Done 2026-12-14: `EvidenceAssembly.object` and `packNotes`; the command line only gathers the input, and the search's progress line is `TargetedSearch.search(session, …, log)`, shared with `recover`. A01 and A07+A10 packs built before and after are identical apart from the folder name (every picture, GIF, ADES file and CSV byte for byte). Moved the assembly of an object's evidence (orbit, nights and their pictures along the orbit, positions with offsets, filters, magnitudes, nights found along the orbit, notes) and the pack's general notes into `mpc.EvidenceAssembly`. Its input is neutral: each session's fitted observations with their sites, which sessions were detected, each night's prepared folder, the observations in the file, programs and observers, magnitudes, the site, the cloud limit and the frame cap. The command line gathers that from the workspace. Check: an evidence pack built before and after is the same apart from its date.
2. **The window uses it.** Done 2026-12-14: `ReportEvidence.input` gathers from the reports, the window passes its own orbit, `MpcContextFile` moved to `mpc` and is found from the report folder, the known-object checks are `EvidenceAssembly.knownObjectChecks`, and a report's session is `EvidenceAssembly.session` (the folder above `prepared_*`). The command line's A01 and A07+A10 packs are unchanged; the window's path on two real detection reports gives the orbit, offsets, program and checks, and on one night the pictures along the positions. The window gathers the same input from its report and linked nights (a linked recovery report is a night found along the orbit), fits the orbit with the same fitter, and reads programs and observers from the workspace's `mpc_context.json` when the report lies in one. The known-object checks read each report's saved checks, so both front ends share them. The window's pack then matches the command line's, except magnitudes until stage 3. The window's Evidence tab keeps following the object's positions, since it has no orbit for a single night.
3. **One export.** The window's MPC file is written by the same rules as `export` (weak sub-stacks left out, magnitudes measured with the whole night), so both packs hold the same file. Decided 2026-12-14: magnitudes are best effort and never stop the file. A position without one goes in with its position only, as `export` does today. A night or object without magnitudes gets a note saying why, never a problem. The reasons include:
   - no checked plate solution;
   - no saved Gaia DR3 catalogue;
   - too few comparison stars;
   - the object too faint, or only one reportable position that night;
   - the colour rule;
   - a failed measurement.

   Measuring takes seconds per night, so the window shows the file at once and adds the magnitudes when they are measured. The measuring starts as soon as the file is shown (decided 2026-12-14), on a worker, and runs again when the file changes. While it runs, a moving indicator next to the file says *Measuring magnitudes…*: an indeterminate progress bar like the one Identify all shows. **Save**, **Copy** and the pack wait for it to finish, or say that they would go out without magnitudes.

