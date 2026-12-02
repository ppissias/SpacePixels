/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.api;

/**
 * What one stage of a run did.
 *
 * @param stage   {@code preparation}, {@code masks}, {@code quality-warning}, {@code auto-tune}, {@code detection} or
 *                {@code report}, in the order they run
 * @param status  {@code completed}; {@code skipped} (did not apply: no masks, Auto-Tune off, no report asked for);
 *                {@code warned} (a problem was recorded and the run went on); {@code fallback} (the stage failed and the
 *                run went on without it, as Auto-Tune with {@code USE_PROFILE}); {@code declined}
 * @param message the reason or summary, or null for a plain completion
 */
public record PipelineStageOutcome(String stage, String status, String message) { }
