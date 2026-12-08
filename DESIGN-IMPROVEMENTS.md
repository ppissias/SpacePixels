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
