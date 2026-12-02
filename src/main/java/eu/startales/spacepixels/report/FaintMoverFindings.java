/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.report;

import io.github.ppissias.jtransient.core.FaintMoverCandidate;
import io.github.ppissias.jtransient.telemetry.FaintMoverSearchTelemetry;

import java.util.List;

/**
 * One faint-mover search's findings in a report: the point-like search ({@link FindingCategory#FAINT_MOVER},
 * {@code FM#}) or the short-trail search ({@link FindingCategory#TRAILED_FAINT_MOVER}, {@code FT#}). A run with both
 * searches has two, each with its own candidates, searched frames, telemetry and presentation.
 *
 * @param telemetry    what the search did; null when it did not run
 * @param candidates   its candidates included in this report, in engine order
 * @param frames       the searched frames (indices into the run's frames), empty when it skipped itself
 * @param presentation the candidates as the report and its data present them
 */
record FaintMoverFindings(FindingCategory category, FaintMoverSearchTelemetry telemetry, List<FaintMoverCandidate> candidates,
                          List<Integer> frames, List<FaintMoverPresentation.Entry> presentation) {
    /** Whether these are the short-trail search's findings. */
    boolean trailed() {
        return category == FindingCategory.TRAILED_FAINT_MOVER;
    }

    /** The report section's anchor. */
    String sectionId() {
        return trailed() ? "trailed-faint-movers" : "faint-movers";
    }

    /** Whether the search ran in this run. */
    boolean ran() {
        return telemetry != null;
    }
}
