package eu.startales.spacepixels.util;

/**
 * Links to SpacePixels' and JTransient's documentation on GitHub, at the tag of this build's version, so a link opens
 * the documentation of the version that is running rather than of the latest development. A build without version
 * metadata links to {@code master}.
 */
public final class ProjectDocs {
    private static final String SPACEPIXELS = "https://github.com/ppissias/SpacePixels/blob/";
    private static final String JTRANSIENT = "https://github.com/ppissias/JTransient/blob/";

    /** Not instantiated. */
    private ProjectDocs() { }

    /**
     * A SpacePixels document, such as {@code MANUAL.md#excluding-frames}, at this version's tag
     * ({@code 2026.12-02}).
     */
    public static String spacePixels(String pathAndAnchor) {
        return SPACEPIXELS + spacePixelsRef(BuildInfo.version("spacepixels")) + "/" + pathAndAnchor;
    }

    /**
     * A JTransient document, such as {@code ALGORITHM.md}, at the tag JTransient carries for this SpacePixels version
     * ({@code spacepixels-2026.12-02}).
     */
    public static String jTransient(String pathAndAnchor) {
        return JTRANSIENT + jTransientRef(BuildInfo.version("spacepixels")) + "/" + pathAndAnchor;
    }

    /** The SpacePixels git reference for {@code version}: the version's tag, or {@code master} without a version. */
    static String spacePixelsRef(String version) {
        return released(version) ? version : "master";
    }

    /** The JTransient git reference for a SpacePixels {@code version}: {@code spacepixels-<version>}, or {@code master}. */
    static String jTransientRef(String version) {
        return released(version) ? "spacepixels-" + version : "master";
    }

    private static boolean released(String version) {
        return version != null && !version.isBlank() && !version.equals("development") && !version.contains("$");
    }
}
