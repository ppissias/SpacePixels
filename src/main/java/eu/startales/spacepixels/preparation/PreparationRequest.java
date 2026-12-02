package eu.startales.spacepixels.preparation;

import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable observer-selected inputs and interpretation; workers never read live window controls.
 * {@code cameraPreset} names the camera preset that supplied explicit Bayer choices, for provenance only; it is null
 * when the choices came from the files or were set by hand.
 */
public record PreparationRequest(Path executable, Map<PreparationInputs.Role, Path> inputs,
                                 Sensor sensor, Bayer bayer, RowOrder rowOrder, int offsetX, int offsetY,
                                 Path outputParent, boolean referenceStack, boolean keepWorkingFiles,
                                 Set<Path> omittedInputs, String cameraPreset) {
    /**
     * The request **Align with Siril** makes at import, in the window and on the command line: the lights of
     * {@code source} only (no calibration frames), no offsets, output beside them, working files removed.
     */
    public static PreparationRequest importAlignment(Path executable, Path source, Sensor sensor, RowOrder rowOrder, String cameraPreset) {
        return importAlignment(executable, source, source, sensor, rowOrder, cameraPreset);
    }

    /**
     * As {@link #importAlignment(Path, Path, Sensor, RowOrder, String)}, writing the {@code spacepixels_prepared_*}
     * run directory under {@code outputParent} instead of nesting it under a converted lights subfolder.
     */
    public static PreparationRequest importAlignment(Path executable, Path source, Path outputParent,
                                                     Sensor sensor, RowOrder rowOrder, String cameraPreset) {
        return new PreparationRequest(executable, Map.of(PreparationInputs.Role.LIGHTS, source), sensor, Bayer.METADATA,
                rowOrder, 0, 0, outputParent, false, false, Set.of(), cameraPreset);
    }

    /** A request that keeps every inspected image. */
    public PreparationRequest(Path executable, Map<PreparationInputs.Role, Path> inputs,
                              Sensor sensor, Bayer bayer, RowOrder rowOrder, int offsetX, int offsetY,
                              Path outputParent, boolean referenceStack, boolean keepWorkingFiles) {
        this(executable, inputs, sensor, bayer, rowOrder, offsetX, offsetY, outputParent, referenceStack, keepWorkingFiles, Set.of());
    }

    /** A request whose Bayer choices did not come from a camera preset. */
    public PreparationRequest(Path executable, Map<PreparationInputs.Role, Path> inputs,
                              Sensor sensor, Bayer bayer, RowOrder rowOrder, int offsetX, int offsetY,
                              Path outputParent, boolean referenceStack, boolean keepWorkingFiles, Set<Path> omittedInputs) {
        this(executable, inputs, sensor, bayer, rowOrder, offsetX, offsetY, outputParent, referenceStack, keepWorkingFiles,
                omittedInputs, null);
    }

    /** Sensor interpretation is independent of the input file's number of image planes. */
    public enum Sensor {
        MONO("Monochrome"), CFA("Colour (Bayer CFA)"), RGB("Already debayered RGB");
        private final String label;
        /** Defines a visible sensor interpretation. */
        Sensor(String label) { this.label = label; }
        /** The user-facing choice. */
        @Override public String toString() { return label; }
    }

    /** A metadata choice never silently substitutes a default mosaic. */
    public enum Bayer { METADATA, RGGB, BGGR, GRBG, GBRG;
        /** Describes the automatic choice without implying that an unresolved pattern is known. */
        @Override public String toString() { return this == METADATA ? "Resolve from metadata" : name(); }
    }

    /** Stored row order lets the external tool interpret Bayer colours; this is not a cosmetic image flip. */
    public enum RowOrder {
        METADATA("From metadata"), TOP_DOWN("Top-down"), BOTTOM_UP("Bottom-up");
        private final String label;
        /** Defines a row-order choice. */
        RowOrder(String label) { this.label = label; }
        /** The row-order label shown in the form. */
        @Override public String toString() { return label; }
    }

    /** Copies all collections and normalizes paths before the request leaves the EDT. */
    public PreparationRequest {
        executable = Objects.requireNonNull(executable).toAbsolutePath().normalize();
        inputs = Map.copyOf(inputs);
        Objects.requireNonNull(sensor);
        Objects.requireNonNull(bayer);
        Objects.requireNonNull(rowOrder);
        outputParent = Objects.requireNonNull(outputParent).toAbsolutePath().normalize();
        if ((offsetX & ~1) != 0 || (offsetY & ~1) != 0) throw new IllegalArgumentException("Bayer offsets must be 0 or 1 pixel.");
        Set<Path> normalized = new LinkedHashSet<>();
        for (Path path : omittedInputs) normalized.add(Objects.requireNonNull(path).toAbsolutePath().normalize());
        omittedInputs = Set.copyOf(normalized);
        cameraPreset = cameraPreset == null || cameraPreset.isBlank() ? null : cameraPreset.strip();
    }

    /**
     * The Bayer interpretation of a colour mosaic and where each part came from, one short line per part, as the
     * prepared frames record it in {@code HISTORY} cards. The arguments are the resolved pattern, row order and
     * offsets of the converted lights.
     */
    public List<String> interpretationHistory(String pattern, String row, int offsetX, int offsetY) {
        String chosen = " (" + (cameraPreset != null ? cameraPreset + " preset" : "chosen") + ")";
        String files = " (from the files)";
        return List.of(
                "Bayer pattern " + pattern + (bayer == Bayer.METADATA ? files : chosen),
                "Bayer row order " + (row == null ? "unknown" : row.toLowerCase(java.util.Locale.ROOT))
                        + (rowOrder == RowOrder.METADATA ? files : chosen),
                "Bayer offsets " + offsetX + ", " + offsetY + (bayer == Bayer.METADATA ? files : chosen));
    }
}
