package eu.startales.spacepixels.report;

/**
 * The weak-signal note on faint movers (point and trailed): a candidate whose score lies just above the search's
 * minimum is close to the detection limit. The note is informational only: it hides nothing and blocks no export.
 * A candidate that matches a known object carries no note, because the match already confirms it.
 */
public final class WeakSignal {
    /** Scores below this get the note. The point and trailed searches share the score scale and its minimum. */
    public static final double SCORE_BELOW = 10.0;
    /** The short label shown beside a candidate. */
    public static final String LABEL = "Weak signal";
    /** The explanation shown with the label. */
    public static final String EXPLANATION = "Score below 10: close to the detection limit. "
            + "Confirm on another night before reporting.";

    private WeakSignal() { }

    /** Whether a faint mover with this score and no known-object match gets the note. */
    public static boolean applies(Double score, boolean knownMatch) {
        return !knownMatch && score != null && Double.isFinite(score) && score < SCORE_BELOW;
    }
}
