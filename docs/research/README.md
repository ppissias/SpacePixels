# Investigation evidence

Application report investigations:

- [DECam evidence-pack scientific validation (2026-12-14)](2026-12-14-decam-evidence-validation.md): retired F57 validation of the nine DECam candidates (checks 1–7, `PlateCorrectionFitter` overfitting fix and refit, before/after comparison against the 12 Dec 2026 baseline, and evidence-pack additions).
- [Field inventory, faint-mover identification and display scale (2026-11-05)](2026-11-05-report-review.md): Klangwolke-2's 11-versus-nine catalogue discrepancy, query depth and report presentation.

The coordinated slow-mover collection is maintained with the detection engine:

- [JTransient investigation archive](https://github.com/ppissias/JTransient/tree/main/docs/research/slow-movers): eleven dated studies, protocols, conclusions, numerical case tables, figures, provenance and byte hashes.
- [SM-F7 complementary proposals](https://github.com/ppissias/JTransient/tree/main/docs/research/slow-movers/10-complementary-proposals): the current-verifier comparison, targeted full-upstream confirmation, maximum-stack context, resource coverage and filter assessment.
- [Native Klangwolke-2 application](https://github.com/ppissias/JTransient/tree/main/docs/research/slow-movers/11-klangwolke-native): full-field real-data D/T4/union comparison, original pixels/coadds and exact baseline checks; no additional detection.
- [Delivered code changes and validation](https://github.com/ppissias/JTransient/blob/main/docs/research/slow-movers/CODE-HISTORY.md): engine/application commits and the boundary between delivered code and research-only alternatives.
- [Current algorithm](https://github.com/ppissias/JTransient/blob/main/ALGORITHM.md) and [pending decisions](https://github.com/ppissias/JTransient/blob/main/FEATURE-REQUESTS.md): authoritative current behavior and scientific work.

In a sibling checkout, the [local archive](../../../JTransient/docs/research/slow-movers/README.md) provides the same evidence. The collection covers SM-F1/SM-F2/SM-F3/SM-F6/SM-F7. SpacePixels presentation/reporting behavior remains in [MANUAL.md](../../MANUAL.md) and [DEVELOPER.md](../../DEVELOPER.md).

The November 3–5 investigation round closed with its filters and defaults retained. Original observing-site metadata, raw observation caches and executable diagnostic harnesses remain external.

## Faint-mover star mask

The November 21–22 investigation closed with the local-background star mask from JTransient 1.1.1 restored in 1.1.2. The archive records the decision to accept the loss of the blind FM10 detection in Klangwolke-2, along with the Andromeda and Austral Kiwi results, the FM10 pixel and mask review, and the alternatives tested. [Investigation and decision](https://github.com/ppissias/JTransient/tree/main/docs/research/slow-movers/12-faint-mover-star-mask) · [Sibling checkout](../../../JTransient/docs/research/slow-movers/12-faint-mover-star-mask/README.md)
