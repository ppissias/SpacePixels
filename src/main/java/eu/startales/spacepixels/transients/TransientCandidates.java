/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.transients;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.TypeAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonWriter;
import eu.startales.spacepixels.util.StagedFile;
import io.github.ppissias.jtransient.fixedcamera.CameraEvent;
import io.github.ppissias.jtransient.fixedcamera.CameraScreeningResult;
import io.github.ppissias.jtransient.fixedcamera.FrameCondition;
import io.github.ppissias.jtransient.fixedcamera.SegmentModel;

import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;
import java.util.BitSet;
import java.util.List;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** Broad detections and report inputs from one complete pass. No image intensities or raw negative detections are stored. */
record TransientCandidates(List<FrameCondition> conditions, List<SegmentModel> segments, List<CameraEvent> events,
                           List<TransientConditions.PersistentPlace> places) {
    private static final Gson JSON = new GsonBuilder().serializeSpecialFloatingPointValues()
            .registerTypeAdapter(boolean[].class, new MaskRow().nullSafe()).create();

    /** The run ID binds the two staged files even if one of the writes was interrupted. */
    private record Archive(String id, TransientCandidates candidates) { }

    /** Packs the hot-pixel and foreground masks one row at a time, with a final bit marking the width. */
    private static final class MaskRow extends TypeAdapter<boolean[]> {
        @Override public void write(JsonWriter out, boolean[] row) throws IOException {
            BitSet bits = new BitSet(row.length + 1);
            for (int i = 0; i < row.length; i++) if (row[i]) bits.set(i);
            bits.set(row.length);
            out.value(Base64.getEncoder().encodeToString(bits.toByteArray()));
        }

        @Override public boolean[] read(JsonReader in) throws IOException {
            BitSet bits = BitSet.valueOf(Base64.getDecoder().decode(in.nextString()));
            boolean[] row = new boolean[bits.length() - 1];
            for (int i = 0; i < row.length; i++) row[i] = bits.get(i);
            return row;
        }
    }

    /** Archive next to the calibration, independent of the chosen report output folder. */
    static File file(File folder) {
        return new File(folder, "fixed_camera_candidates.json.gz");
    }

    /** Writes directly to a staged stream to bound memory use. */
    void write(File folder, String id) throws IOException {
        StagedFile.write(file(folder), path -> {
            try (var writer = new BufferedWriter(new OutputStreamWriter(
                    new GZIPOutputStream(Files.newOutputStream(path)), StandardCharsets.UTF_8))) {
                JSON.toJson(new Archive(id, this), writer);
            }
        });
    }

    /** Validates the archive before constructing the per-frame screening lookup tables. */
    static TransientCandidates read(File folder, String id, TransientInventory inventory) {
        try (var reader = new InputStreamReader(new GZIPInputStream(Files.newInputStream(file(folder).toPath())),
                StandardCharsets.UTF_8)) {
            Archive archive = JSON.fromJson(reader, Archive.class);
            TransientCandidates c = archive.candidates;
            int n = inventory.frames.size();
            if (!id.equals(archive.id) || c.conditions.size() != n || c.segments.isEmpty() || c.places == null) {
                throw new IOException("Incomplete archive");
            }
            for (SegmentModel segment : c.segments) {
                if (segment.firstFrameIndex < 0 || segment.lastFrameIndex >= n
                        || segment.width != inventory.frames.getFirst().width
                        || segment.height != inventory.frames.getFirst().height) throw new IOException("Invalid segment");
            }
            for (CameraEvent event : c.events) {
                if (event.firstFrameIndex < 0 || event.lastFrameIndex >= n || event.kind == null
                        || event.observations == null) throw new IOException("Invalid candidate");
            }
            return c;
        } catch (IOException | RuntimeException bad) {
            throw new IllegalArgumentException("Saved candidates are damaged or belong to another run. "
                    + "Run Auto-Tune again with Save candidates.", bad);
        }
    }

    /** Rebuilds the indices without repeating screening. */
    CameraScreeningResult screening() {
        return new CameraScreeningResult(conditions, segments, 0);
    }
}
