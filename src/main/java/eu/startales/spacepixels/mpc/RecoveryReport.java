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

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.startales.spacepixels.fits.FitsFileInformation;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A night recovered by the targeted search and confirmed by the user, kept as a small report beside the session's
 * frames ({@value #PREFIX}&lt;time&gt;): the session's frames and one track, {@value #OBJECT_ID}, at the places the
 * object was measured, so that linking, refitting and the export read it like any detection report. An existing
 * detection report is not changed.
 *
 * <p>The track's places are the sub-stacks along the motion found whose centroid is clear at a signal-to-noise of
 * {@value #EXPORT_SNR} or more, when at least two are; otherwise the whole stack's place at the middle frame, which
 * refines the orbit but is not exported. The export also needs the known objects in the searched region checked
 * ({@link #exportBlock}).</p>
 */
public final class RecoveryReport {
    /** The folder name's start. */
    public static final String PREFIX = "recovery_";
    /** The recovered object's identifier in the report. */
    public static final String OBJECT_ID = "T1";
    /** The signal-to-noise a sub-stack centroid needs to count for the export. */
    public static final double EXPORT_SNR = 5;
    /** The sub-stacks that must reach {@value #EXPORT_SNR} for the export. */
    public static final int EXPORT_SUB_STACKS = 2;
    /** The rounding of the search's whole-pixel place, added to a whole-stack place's error, pixels. */
    static final double WHOLE_STACK_EXTRA_PIXELS = 0.5;

    private static final String FILE = "report-data.json";
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss").withZone(ZoneOffset.UTC);
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    /** One sub-stack measurement along the motion found: its middle frame, place, whether the centroid is clear, signal-to-noise and star width. */
    public record SubStack(String frame, double x, double y, boolean centroid, double snr, double starWidth) { }

    /** What a recovery report says about itself. */
    public record Info(String object, String verdict, double snr, int clearSubStacks, boolean knownObjectsChecked, String confirmedUtc) {
        /** Why the night cannot be exported, or null when it can. */
        public String exportBlock() {
            if (!TargetedSearch.FOUND.equals(verdict)) return "the recovery was not found clearly";
            if (clearSubStacks < EXPORT_SUB_STACKS) {
                return "the recovery is seen only in the whole stack (fewer than " + EXPORT_SUB_STACKS + " sub-stacks at signal-to-noise "
                        + (int) EXPORT_SNR + "): it refines the orbit but is not exported";
            }
            if (!knownObjectsChecked) return "the recovery has not been checked against the known objects in the searched region";
            return null;
        }
    }

    private RecoveryReport() { }

    /**
     * Writes a confirmed recovery beside the session's frames and gives its folder.
     *
     * @param framesFolder the session's prepared frames
     * @param files        the session's frames, in their order (frame numbers count from 1)
     * @param object       the object recovered, as the user knows it (its report and identifier)
     * @param result       the targeted search's result; it must be {@value TargetedSearch#FOUND}
     * @param measured     the sub-stack measurements along the motion found
     * @param now          when it is written
     */
    public static File write(File framesFolder, FitsFileInformation[] files, String object, TargetedSearch.Result result,
                             List<SubStack> measured, Instant now) throws IOException {
        if (!TargetedSearch.FOUND.equals(result.verdict())) throw new IllegalArgumentException("Only a found recovery is kept.");
        File folder = new File(framesFolder, PREFIX + STAMP.format(now));
        for (int k = 2; folder.exists(); k++) folder = new File(framesFolder, PREFIX + STAMP.format(now) + "_" + k);
        if (!folder.mkdirs()) throw new IOException("The folder " + folder + " cannot be made.");

        List<Map<String, Object>> frames = new ArrayList<>();
        for (FitsFileInformation f : files) {
            Map<String, Object> frame = new LinkedHashMap<>();
            frame.put("fileName", f.getFileName());
            frame.put("width", f.getSizeWidth());
            frame.put("height", f.getSizeHeight());
            frame.put("timestampMillis", f.getObservationTimestamp());
            frame.put("exposureMillis", f.getExposureDurationMillis());
            frames.add(frame);
        }
        List<SubStack> clear = measured.stream().filter(m -> m.centroid() && m.snr() >= EXPORT_SNR).toList();
        List<Map<String, Object>> positions = new ArrayList<>();
        if (clear.size() >= EXPORT_SUB_STACKS) {
            for (SubStack m : clear) positions.add(position(number(files, m.frame()), m.x(), m.y(), m.starWidth(), m.snr()));
        } else {
            // The whole stack's place at the middle frame, its error widened by the search's whole-pixel rounding.
            double[] at = result.at(result.framesOnPath() / 2);
            double width = result.starWidthPixels();
            double sigma = Math.hypot(width / (2.3548 * result.snr()), WHOLE_STACK_EXTRA_PIXELS);
            positions.add(position(result.centre().number(), at[0], at[1], width, width / (2.3548 * sigma)));
        }
        Map<String, Object> finding = new LinkedHashMap<>();
        finding.put("id", OBJECT_ID);
        finding.put("positions", positions);

        Map<String, Object> recovery = new LinkedHashMap<>();
        recovery.put("object", object);
        recovery.put("confirmedUtc", now.toString());
        recovery.put("verdict", result.verdict());
        recovery.put("snr", round(result.snr()));
        recovery.put("controlSnr", result.controlSnr().stream().map(RecoveryReport::round).toList());
        recovery.put("controls", result.controls());
        recovery.put("offsetArcsec", round(result.offsetArcsec()));
        recovery.put("searchArea", Map.of("semiMajorArcsec", round(result.area().semiMajorArcsec()),
                "semiMinorArcsec", round(result.area().semiMinorArcsec()), "paDegrees", round(result.area().paDegrees())));
        recovery.put("motions", result.motions());
        recovery.put("places", result.offsets());
        if (result.beyondLimit()) recovery.put("beyondSearchLimit", true);
        recovery.put("subStacks", measured.stream().map(m -> {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("frame", m.frame());
            s.put("x", round(m.x()));
            s.put("y", round(m.y()));
            s.put("centroid", m.centroid());
            s.put("snr", round(m.snr()));
            return s;
        }).toList());
        recovery.put("clearSubStacks", clear.size());
        recovery.put("knownObjectsChecked", false);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("recovery", recovery);
        data.put("inputFrames", frames);
        data.put("findings", List.of(finding));
        Files.writeString(new File(folder, FILE).toPath(), GSON.toJson(data), StandardCharsets.UTF_8);
        return folder;
    }

    private static Map<String, Object> position(int frameNumber, double x, double y, double fwhm, double snr) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("frameNumber", frameNumber);
        p.put("x", x);
        p.put("y", y);
        p.put("fwhm", fwhm);
        p.put("snr", snr);
        return p;
    }

    private static int number(FitsFileInformation[] files, String name) throws IOException {
        for (int i = 0; i < files.length; i++) if (files[i].getFileName().equals(name)) return i + 1;
        throw new IOException("The frame " + name + " is not among the session's frames.");
    }

    private static double round(double value) {
        return Math.round(value * 1e4) / 1e4;
    }

    /** What a report folder's recovery says, or null when it is not a recovery report (or cannot be read). */
    public static Info load(File reportFolder) {
        if (reportFolder == null) return null;
        File file = new File(reportFolder, FILE);
        if (!file.isFile()) return null;
        try {
            JsonObject data = JsonParser.parseString(Files.readString(file.toPath(), StandardCharsets.UTF_8)).getAsJsonObject();
            if (!data.has("recovery") || !data.get("recovery").isJsonObject()) return null;
            JsonObject r = data.getAsJsonObject("recovery");
            return new Info(r.has("object") ? r.get("object").getAsString() : null, r.get("verdict").getAsString(),
                    r.has("snr") ? r.get("snr").getAsDouble() : Double.NaN, r.has("clearSubStacks") ? r.get("clearSubStacks").getAsInt() : 0,
                    r.has("knownObjectsChecked") && r.get("knownObjectsChecked").getAsBoolean(),
                    r.has("confirmedUtc") ? r.get("confirmedUtc").getAsString() : null);
        } catch (IOException | RuntimeException unreadable) {
            return null;
        }
    }

    /** Why a report folder's night cannot be exported: its recovery's reason; null for a detection report or an exportable recovery. */
    public static String exportBlock(File reportFolder) {
        Info info = load(reportFolder);
        return info == null ? null : info.exportBlock();
    }
}
