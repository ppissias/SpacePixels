/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 * author: Petros Pissias <petrospis at gmail.com>
 *
 */
package eu.startales.spacepixels.mpc;

/**
 * How far a predicted position can be used, one rule for the command line and the Follow-up planner. The measure is
 * the semi-major axis of the prediction's 3σ uncertainty ellipse ({@link RecoveryEphemeris.UncertaintyEllipse}), from
 * the fitted orbit's ensemble. The levels answer different questions, so they have different limits:
 * <ul>
 *   <li>{@link Level#SEARCHABLE}: the path search can look for the object in frames already taken (to
 *       {@value #SEARCHABLE_ARCSEC}", 3′; it searches the uncertainty ellipse plus 3", {@link TargetedSearch});</li>
 *   <li>{@link Level#ONE_FIELD}: one pointing of the camera covers it, as {@link RecoveryEphemeris#mosaicPlan} decides;</li>
 *   <li>{@link Level#MOSAIC}: several pointings along the line of variation cover it, to {@value #PLANNING_LIMIT_DEGREES}°;</li>
 *   <li>{@link Level#TOO_UNCERTAIN}: beyond that, where the Follow-up planner stops.</li>
 * </ul>
 * The planner also stops {@value #PLANNING_LIMIT_DAYS} days after the latest observation, since the propagation is
 * meant for short arcs.
 */
public final class PredictionReach {
    /** The largest uncertainty, in arcseconds, that the path search covers. */
    public static final double SEARCHABLE_ARCSEC = 180;
    /** The largest uncertainty, in degrees, worth planning observations for. */
    public static final double PLANNING_LIMIT_DEGREES = 2;
    /** The most days after the latest observation that the planner predicts. */
    public static final int PLANNING_LIMIT_DAYS = 60;

    /** How far a prediction can be used, from the most to the least certain. */
    public enum Level {
        SEARCHABLE("searchable in frames already taken"),
        ONE_FIELD("in one camera field"),
        MOSAIC("needs several camera fields"),
        TOO_UNCERTAIN("too uncertain to plan");

        private final String description;

        Level(String description) {
            this.description = description;
        }

        /** Words for the level, such as "in one camera field". */
        public String description() {
            return description;
        }
    }

    private PredictionReach() { }

    /**
     * The level of a prediction whose 3σ semi-major axis is {@code semiMajorArcmin}, for a camera whose narrower
     * field side is {@code fieldArcmin} (NaN or 0 when unknown: there is then no {@link Level#ONE_FIELD} level).
     */
    public static Level level(double semiMajorArcmin, double fieldArcmin) {
        if (!Double.isFinite(semiMajorArcmin) || semiMajorArcmin > PLANNING_LIMIT_DEGREES * 60) return Level.TOO_UNCERTAIN;
        if (semiMajorArcmin * 60 <= SEARCHABLE_ARCSEC) return Level.SEARCHABLE;
        if (fieldArcmin > 0 && 2 * semiMajorArcmin <= RecoveryEphemeris.SINGLE_FIELD_SHARE * fieldArcmin) return Level.ONE_FIELD;
        return Level.MOSAIC;
    }
}
