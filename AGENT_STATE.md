# Agent State — features collaboration

<!-- root-toc:start -->
## Contents

- [Completed collaboration](#completed-collaboration)
- [Branch review follow-up (2026-10-26)](#branch-review-follow-up-2026-10-26)
- [Task ledger](#task-ledger)
- [Maintainer decisions](#maintainer-decisions)
<!-- root-toc:end -->

## Completed collaboration

- Goal: Implement features F10, F11, F13, F14, F15, and F16 from [FEATURE-REQUESTS.md](FEATURE-REQUESTS.md) as authorized by the maintainer on 2026-10-25.
- Specs: [FEATURE-REQUESTS.md](FEATURE-REQUESTS.md), [DEVELOPER.md](DEVELOPER.md), [HIGH_LEVEL_DESIGN.md](HIGH_LEVEL_DESIGN.md), and JTransient's [FEATURE-REQUESTS.md](../JTransient/FEATURE-REQUESTS.md).
- Branch: `feature/features-collaboration`
- Feature baseline: `755580dea91f08d2eb3e9da025bc6068ec241001`
- Agents (ordered): B=maintainer-started Agent B; C=maintainer-started Agent C (Agent A is out per maintainer instruction on 2026-10-26).
- Overall: COMPLETE
- Execution: One shared working tree, one committed Owner.
- Restart (2026-10-26): The maintainer asked Agent A to check F16 correctness first, implement necessary corrections, then continue the authorized collaboration. The overnight handoff is explicitly stale and replaced. The 00:50 restriction has expired.
- Active team (2026-10-26 13:56): Maintainer instructed that Agent A is out; no more work is given to Agent A. Collaboration is between Agent B and Agent C only (B reviews C, C reviews B).
- Scope boundary: Features F10, F11, F13, F14, F15, and F16 completed their independent collaboration reviews. The maintainer subsequently assigned Agent A the standalone branch review and the bounded fixes below. JTransient library changes were authorized for F10 (API-1) and F13 (API-2).
- Required checks: `gradlew.bat check`, `apiConsumerTest`; real-dataset and unit tests per feature specification.
- Protocol used during collaboration: [AGENT_COLLABORATION.md](AGENT_COLLABORATION.md) v2.2. The collaboration has ended; no agent handoff remains pending.

## Branch review follow-up (2026-10-26)

- The maintainer authorized fixes for review findings 1–4, then explicitly excluded findings 5–6 (old-phase live previews and display cadence). F10 is unchanged by this follow-up. Commit, push and merge into `master` are authorized after validation.
- F13's kept star mask is now applied directly, including its opening jitter footprint. Companion JTransient commit: `51ca96ba8804627056135e0a1dcb6e2582365926`.
- `TransientInspectionDetector` caches by the complete detection configuration. Every cache miss owns and closes its engine on the worker. Closing the viewer releases its cache immediately and cannot shut down an active engine or accept a late cache update.
- F15 separates the wide source field from output resolution. It crops twice the narrow field where the frame permits, then scales proportionally to at most 1000 pixels per side, retaining the ends of long tracks.
- Validation: SpacePixels `check` (554 tests, 7 skipped), `apiConsumerTest`, JTransient `check` (269 tests), `apiConsumer`, and six GUI mechanics checks passed. A deterministic actual-viewer disposal probe also passed while its re-detection worker was held active, followed by successful cancellation cleanup.
- Real data: all 32 kept frames of a globular-cluster test session have byte-identical opening, normal and trial detections versus the baseline. Changing master jitter now preserves trial detections. A background-clipping edit produces 90 fresh detections instead of reusing 13 cached detections, and restoring settings reuses the opening result.
- The full before/after exports of the wide-field test session keep all 195 findings, the configuration, every CSV, and all PNG/GIF assets unchanged. HTML differs only in explicitly measured generation/timing fields; report-data differs only in generation time. Long horizontal and vertical track GIF regression tests cover the crop correction.

## Task ledger

| ID | Task / spec | Depends on | Status | Evidence / deviations / next action |
| --- | --- | --- | --- | --- |
| F16 | Uncalibrated and misaligned frame detection with user warning | - | DONE | Reviewed `0b30b64f0b13e444d3434ed5aa54ace6dc34c330` from pre-feature base `87b33b8` (prior F16 `755580d`). Import declines unless Proceed Anyway; Detect and Detect Iteratively ask before heavy work; API and CLI record the warning and the API can fail fast. Unreadable samples fail and cancellation is not turned into a clean result. Deviation: the strict spike rule warns at 5/MP and 30 spikes, because the positive reference has 242 spikes (38.12/MP) and the 17 clean references have at most 15 (1.66/MP); the provisional 35/MP and 300-count pair would miss that positive set. Alignment stays above 2.5 px. Reran FrameCalibrationInspectorTest 12 (0 skipped, all 18 datasets), CalibrationSafetyTest 3, GuiDetectionReportPromptTest 10, DefaultSpacePixelsPipelineApiTest 5, BatchDetectionCliTest 3, and apiConsumerTest 10: PASS. GUI mechanics not rerun (they move the mouse); implementer recorded 3. No code change in review. |
| F10 | Live view: pictures of the running phase, one every 3 s | - | DONE | Reviewed `60ade5b2da8fafb675a259b41749289ec7372e67` (base `260aa9412eefa833e2f47658b9b05f5c765a3cb3`) and JTransient `0c5a38c53e74bcab8db9378a2b9a21dca42d5f74` on main. One 3 s clock including stage changes; pending picture dropped on stage start; in-stage snapshots built only after atomic wantsUpdate check in extraction, tracking and photometry; headless/hidden runs build nothing; detection results byte-identical. Reran gradlew check (543 tests, 7 skipped) and apiConsumerTest (10 tests): PASS. No code change in review. |
| F11 | Animation speed control in the report | - | DONE | A approved `34ae97d2964c12ec56b7d35850745291c490965a` from `8c16e58d18c16420d5d32de19d966b184342d1ec` after 2 FIX rounds. Export-owned metadata, streaming GIFs, native bounded sheet pages, lazy playback, global speed/pause/step and reduced-motion fallback verified. Reran check (546 tests, 7 skips), API consumer 10, JS playback 5, memory/buffer/native-marker probes and local-file Chrome controls/page-boundary checks: PASS. Full export of the wide-field test session: all 123 GIFs byte-identical, all CSVs unchanged, findings JSON identical except generation time; 130 added sheet pages with 246 sampled frames pixel-identical. Generated report grows 111,780,746 bytes / 36.36% (excludes an optional prior browser lookup cache). Harness used Auto-Tune pool 30 versus prior 20, affecting that config metadata field only; no tuning ran. |
| F13 | Manual Transient Inspection with trial per-frame settings | - | DONE | Reviewed `e1cacc1be353b92f886b1997ff7fa067cbf5e3e5` (base `4c4dc669fe9d6b9976444b7791a38c7b6103a671`) and JTransient `9ab7cd6c54a4a2daac3ec79a1e514beb9b9a285a` on main. Starting settings match initial pass; trial edits re-detect single frame in background against kept master reference; master reference built once on task execution; trial Apply policy matches viewer standards; master settings changes detected and noted. Reran gradlew check (549 tests, 7 skipped), apiConsumerTest (10 tests), JTransient test suite (TransientInspectionTest PASS), and TaskOutcomesTest: PASS. No code change in review. |
| F14 | Matching backgrounds in the variable-star cutouts | - | DONE | Reviewed `ac3338c1bbc56fb468c84206559d6c878eb577ca` from `f9023e4a93818d73908ff612715268139a24640e`. Each crop uses its own median as the black point, one span from the brightest crop, and the faintest flux is multiplied by `10^(0.4*(Z_faint-Z_bright))`. Missing zero points skip that scale and the caption says so. Deviation: local crop median instead of the field-wide `skyMedian`, because a field sky leaves background gradients; the wide-field test session's 40 pairs go from 75 to 2 grey levels. A variable-star test session produces no variable-star cards in either export, so the named DK Per/Mis V1395 check did not run; images, CSVs and findings there are unchanged and the photometry guard was not relaxed. Reran PhotometryCutoutTest 3 and PhotometryReportSectionWriterTest 5: PASS. No code change in review. |
| F15 | Clean moving-object animations to download, narrow or wide | - | DONE | B reviewed `c0b4cc0f579668016e587cc3b3c600e12b02c06d` from `30fc25e4eab9d9c460187131140de759df91e90a` after A was bypassed. Moving-object cards only. Narrow is the star-centric crop without the circle or frame label. Wide is twice that size, from 400 to 1000 px, and not larger than the frame. Both are written with the report. Streak cards are unchanged. Reran TargetVisualizationSectionWriterTest 2: PASS. Implementer recorded check 550 (7 skipped), consumer 10, and the wide-field test session: 195 findings unchanged, 3 cards with both downloads, clean GIFs +4.87 MB. No code change in review. |

Statuses: TODO, IN_PROGRESS, REVIEW, DONE, DEFERRED. Independent review is required for DONE.

## Maintainer decisions

- F10: One clock, no exceptions (3 s between pictures). Dropped pending on phase change. Engine checked via cheap wantsUpdate() before building snapshots. Byte-identical detection outputs.
- F11: Option 1 (frame sheets + GIFs). One report-wide control always visible at top; pause frame-stepping.
- F13: Re-detect against kept reference. Viewer trial policy (Apply to Settings, per-frame background re-detect, read-only master values).
- F14: Match sky background per cutout; scale faintest cutout by zero-point difference; update caption.
- F15: Moving objects only. Write narrow and wide (2x, 400–1000px) clean GIFs with report.
- F16: Check hot-pixel density and star alignment on import and pre-flight; warn user with cancel recommendation. Thresholds verified on reference benchmarks.
