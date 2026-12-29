package eu.startales.spacepixels.gui;

import java.util.prefs.Preferences;

/**
 * Immutable viewer-only catalogue filters; magnitudes use each catalogue's band (V for asteroids, a comet's total
 * magnitude), 99 means no magnitude limit, and 0 means no minimum variable-star session change.
 */
record ViewerAnnotationPreferences(double faintestStar, double faintestVariable,
                                   double minVariableChange, double faintestSolarSystem) {
    static final double NO_LIMIT = 99;
    static final double NO_CHANGE_LIMIT = 0.0;
    private static final double MAX_CHANGE_LIMIT = 20.0;
    static final ViewerAnnotationPreferences DEFAULT = new ViewerAnnotationPreferences(NO_LIMIT, NO_LIMIT, NO_CHANGE_LIMIT, NO_LIMIT);

    /** Rejects invalid limits rather than allowing a corrupt preference to hide the catalogue. */
    ViewerAnnotationPreferences {
        if (!validMagnitude(faintestStar) || !validMagnitude(faintestVariable) || !validMagnitude(faintestSolarSystem)) {
            throw new IllegalArgumentException("Magnitude limits must be finite and between -10 and 99.");
        }
        if (!validChange(minVariableChange)) {
            throw new IllegalArgumentException("Minimum variable change must be finite and between 0 and 20.");
        }
    }

    /** Returns the shared desktop preference node; callers handle unavailable preference storage. */
    static Preferences storage() {
        return Preferences.userNodeForPackage(ViewerAnnotationPreferences.class).node("catalogueAnnotations");
    }

    /** Reads optional preferences, retaining the previous display behavior for missing or invalid values. */
    static ViewerAnnotationPreferences load(Preferences storage) {
        double stars = storage.getDouble("faintestStar", NO_LIMIT);
        double variables = storage.getDouble("faintestVariable", NO_LIMIT);
        double minChange = storage.getDouble("minVariableChange", NO_CHANGE_LIMIT);
        double solarSystem = storage.getDouble("faintestSolarSystem", NO_LIMIT);
        return new ViewerAnnotationPreferences(
                validMagnitude(stars) ? stars : NO_LIMIT,
                validMagnitude(variables) ? variables : NO_LIMIT,
                validChange(minChange) ? minChange : NO_CHANGE_LIMIT,
                validMagnitude(solarSystem) ? solarSystem : NO_LIMIT);
    }

    /** Saves display choices for subsequently opened viewers without modifying detection or export settings. */
    void save(Preferences storage) {
        storage.putDouble("faintestStar", faintestStar);
        storage.putDouble("faintestVariable", faintestVariable);
        storage.putDouble("minVariableChange", minVariableChange);
        storage.putDouble("faintestSolarSystem", faintestSolarSystem);
    }

    /** These preferences with another magnitude limit for the known stars. */
    ViewerAnnotationPreferences withFaintestStar(double magnitude) {
        return new ViewerAnnotationPreferences(magnitude, faintestVariable, minVariableChange, faintestSolarSystem);
    }

    /** These preferences with another magnitude limit for the known variable stars. */
    ViewerAnnotationPreferences withFaintestVariable(double magnitude) {
        return new ViewerAnnotationPreferences(faintestStar, magnitude, minVariableChange, faintestSolarSystem);
    }

    /** These preferences with another minimum estimated session change for the known variable stars. */
    ViewerAnnotationPreferences withMinVariableChange(double deltaMag) {
        return new ViewerAnnotationPreferences(faintestStar, faintestVariable, deltaMag, faintestSolarSystem);
    }

    /** These preferences with another limit for the asteroids and comets. */
    ViewerAnnotationPreferences withFaintestSolarSystem(double magnitude) {
        return new ViewerAnnotationPreferences(faintestStar, faintestVariable, minVariableChange, magnitude);
    }

    /**
     * Applies independent star, variable and asteroid-and-comet limits; deep-sky objects and unknown magnitudes remain
     * available. When {@link #minVariableChange()} is above zero, variables with unknown session change are hidden.
     */
    boolean includes(SkyMark mark) {
        double limit = switch (mark.kind) {
            case STAR, NAMED_STAR -> faintestStar;
            case VARIABLE -> faintestVariable;
            case SOLAR_SYSTEM -> faintestSolarSystem;
            case DEEP_SKY -> NO_LIMIT;
        };
        if (limit != NO_LIMIT && Double.isFinite(mark.magnitude) && mark.magnitude > limit) {
            return false;
        }
        if (mark.kind == SkyMark.Kind.VARIABLE && minVariableChange > NO_CHANGE_LIMIT) {
            return Double.isFinite(mark.sessionDeltaMag) && mark.sessionDeltaMag >= minVariableChange;
        }
        return true;
    }

    /** Checks the supported astronomical-magnitude range, including the no-limit sentinel. */
    private static boolean validMagnitude(double magnitude) {
        return Double.isFinite(magnitude) && magnitude >= -10 && magnitude <= NO_LIMIT;
    }

    private static boolean validChange(double deltaMag) {
        return Double.isFinite(deltaMag) && deltaMag >= NO_CHANGE_LIMIT && deltaMag <= MAX_CHANGE_LIMIT;
    }
}
