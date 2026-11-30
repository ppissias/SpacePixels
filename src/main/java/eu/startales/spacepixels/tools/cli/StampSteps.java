package eu.startales.spacepixels.tools.cli;

import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.fits.FitsInput;
import eu.startales.spacepixels.mpc.AdesPsv;
import eu.startales.spacepixels.mpc.FaintMoverSubStacks;
import eu.startales.spacepixels.mpc.MpcExport;
import eu.startales.spacepixels.mpc.MpcObservation;
import eu.startales.spacepixels.mpc.NightLinks;
import eu.startales.spacepixels.mpc.ReportedObjects;
import nom.tam.fits.Fits;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The {@code stamps} and {@code export} commands: pictures of chosen objects, and their observations as an MPC ADES
 * file.
 */
final class StampSteps {
    /** Stateless. */
    private StampSteps() { }

    /**
     * Writes one PNG per object into the prepared session's {@code stamps} folder: cut-outs of {@code size} pixels from
     * the first, middle and last frames of its path, and the mean of all its frames shifted along the path (which
     * shows a faint mover). Each tile is stretched from 2σ below to 8σ above its median and drawn with the frames'
     * first row at the bottom, as FITS stores it (the sky's orientation is the frames').
     */
    static Map<String, Object> stamps(WorkspaceSession session, String report, Set<String> ids, int size, PrintStream log) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("name", session.name());
        if (ids.isEmpty()) return SessionSteps.fail(entry, CliException.INVALID_INPUT, "Name the objects with --ids.");
        try {
            List<File> reports = ObjectSteps.reports(session, report);
            if (reports.isEmpty()) return SessionSteps.fail(entry, CliException.NEEDS_OPTION, "No detection report: run 'detect' first.");
            FitsFileInformation[] files;
            try (FitsImportService importer = new FitsImportService(session.prepared(), null)) { files = importer.readFiles(); }
            List<Map<String, Object>> written = new ArrayList<>();
            File folder = new File(session.prepared(), "stamps");
            for (File r : reports) {
                ReportedObjects.Report rep = ReportedObjects.load(r);
                boolean trailedOnly = reports.size() > 1 && "trailed".equals(ReportSummary.of(r).get("search"));
                for (ReportedObjects.ReportedObject o : rep.objects()) {
                    if (!ids.contains(o.id()) || o.positions().isEmpty() || (trailedOnly && !o.trailed())) continue;
                    log.println(session.name() + ": picture of " + o.id());
                    BufferedImage image = picture(o, files, size);
                    Files.createDirectories(folder.toPath());
                    File png = new File(folder, r.getName() + "_" + o.id() + ".png");
                    ImageIO.write(image, "png", png);
                    written.add(Map.of("report", r.getName(), "id", o.id(), "file", png.getPath()));
                }
            }
            entry.put("status", "written");
            entry.put("pictures", written);
            return entry;
        } catch (Exception failure) {
            return SessionSteps.fail(entry, CliException.INTERNAL, "Pictures failed: " + failure.getMessage());
        }
    }

    private static BufferedImage picture(ReportedObjects.ReportedObject o, FitsFileInformation[] files, int size) throws Exception {
        List<ReportedObjects.Position> path = o.positions();
        int half = size / 2;
        float[][] stack = new float[size][size];
        float[][][] tiles = new float[3][][];
        int[] picks = {0, path.size() / 2, path.size() - 1};
        for (int k = 0; k < path.size(); k++) {
            ReportedObjects.Position p = path.get(k);
            float[][] cut = cut(files[p.frameNumber() - 1], (int) Math.round(p.x()), (int) Math.round(p.y()), half, size);
            float median = median(cut);
            for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) stack[y][x] += (cut[y][x] - median) / path.size();
            for (int t = 0; t < 3; t++) if (picks[t] == k) tiles[t] = cut;
        }
        BufferedImage image = new BufferedImage(4 * size + 3 * 4, size, BufferedImage.TYPE_BYTE_GRAY);
        for (int t = 0; t < 4; t++) draw(image, t == 3 ? stack : tiles[t], t * (size + 4));
        return image;
    }

    /** A size×size cut-out centred on (cx, cy) in unsigned 16-bit values; outside the frame is NaN. */
    private static float[][] cut(FitsFileInformation file, int cx, int cy, int half, int size) throws Exception {
        float[][] out = new float[size][size];
        for (float[] row : out) Arrays.fill(row, Float.NaN);
        try (Fits fits = new Fits(new File(file.getFilePath()))) {
            Object kernel = FitsInput.getImageHDU(fits).getKernel();
            if (!(kernel instanceof short[][] pixels)) return out;
            for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) {
                int fx = cx - half + x, fy = cy - half + y;
                if (fy >= 0 && fy < pixels.length && fx >= 0 && fx < pixels[fy].length) out[y][x] = pixels[fy][fx] + 32768;
            }
        }
        return out;
    }

    /** The median of a tile's values that are inside the frame. */
    private static float median(float[][] tile) {
        List<Float> list = new ArrayList<>();
        for (float[] row : tile) for (float v : row) if (!Float.isNaN(v)) list.add(v);
        if (list.isEmpty()) return 0;
        list.sort(Float::compare);
        return list.get(list.size() / 2);
    }

    /** Draws a tile at column {@code x0}, stretched from 2σ below to 8σ above its median, with the first row at the bottom. */
    private static void draw(BufferedImage image, float[][] tile, int x0) {
        if (tile == null) return;
        float median = median(tile);
        List<Float> deviations = new ArrayList<>();
        for (float[] row : tile) for (float v : row) if (!Float.isNaN(v)) deviations.add(Math.abs(v - median));
        deviations.sort(Float::compare);
        float sigma = deviations.isEmpty() ? 1 : Math.max(1e-3f, 1.4826f * deviations.get(deviations.size() / 2));
        int size = tile.length;
        for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) {
            float v = tile[y][x];
            int grey = Float.isNaN(v) ? 0 : (int) Math.max(0, Math.min(255, Math.round((v - median + 2 * sigma) / (10 * sigma) * 255)));
            image.getRaster().setSample(x0 + x, size - 1 - y, 0, grey);
        }
    }

    /**
     * Writes the named objects' observations as an MPC ADES PSV file: tracks' measured positions, faint movers'
     * sub-stacks (measured now when the window has not), the window's spread selection unless every observation is
     * asked for. Known numbered or provisionally designated objects are named so, others by a tracklet ID. The
     * submission details come from the SpacePixels settings and the workspace's site; the checker's problems are
     * listed, and the file is written as it is.
     */
    static Map<String, Object> export(Workspace workspace, List<String> keys, File out, boolean allObservations, PrintStream log) throws Exception {
        if (keys.isEmpty()) throw new CliException(CliException.INVALID_INPUT, "Name the objects as session/report#id.");
        var s = workspace.settings();
        List<AdesPsv.Tracklet> tracklets = new ArrayList<>();
        Map<String, Object> result = new LinkedHashMap<>();
        List<Map<String, Object>> objects = new ArrayList<>();
        int sequence = 0;
        for (String key : keys) {
            int slash = key.indexOf('/'), hash = key.indexOf('#');
            if (slash < 0 || hash < slash) throw new CliException(CliException.INVALID_INPUT, "Not an object key (session/report#id): " + key);
            WorkspaceSession session = workspace.sessions(List.of(key.substring(0, slash))).getFirst();
            File folder = new File(session.prepared(), key.substring(slash + 1, hash));
            NightLinks.Night night = NightLinks.open(folder, s.latitude, s.longitude, s.altitude);
            ReportedObjects.ReportedObject o = night.object(key.substring(hash + 1));
            if (o == null) throw new CliException(CliException.INVALID_INPUT, "No object " + key + ".");
            List<MpcObservation> observations = night.observations(o);
            if (observations.isEmpty() && o.faintMover() && night.reduction().reduction() != null) {
                FitsFileInformation[] files;
                try (FitsImportService importer = new FitsImportService(session.prepared(), null)) { files = importer.readFiles(); }
                log.println(key + ": measuring in sub-stacks");
                var measured = FaintMoverSubStacks.measure(night.report(), o, files, night.reduction().reduction(), () -> false);
                observations = measured == null ? List.of() : measured.observations();
            }
            if (observations.isEmpty()) throw new CliException(CliException.NEEDS_OPTION, key + " has no observations to export.");
            List<MpcObservation> chosen = allObservations ? observations : NightLinks.defaultSelection(observations);
            long start = night.report().frames().stream().mapToLong(ReportedObjects.Frame::timestampMillis).filter(t -> t > 0).min().orElse(0);
            AdesPsv.Tracklet tracklet = MpcExport.tracklet(o, chosen, start, ++sequence);
            tracklets.add(tracklet);
            objects.add(Map.of("key", key, "observations", chosen.size(), "named", MpcExport.describe(tracklet, o.id())));
        }
        AdesPsv.Context context = MpcExport.context(workspace.config());
        List<String> problems = AdesPsv.problems(context, tracklets);
        Files.writeString(out.toPath(), AdesPsv.write(context, tracklets), StandardCharsets.UTF_8);
        result.put("file", out.getPath());
        result.put("objects", objects);
        result.put("problems", problems);
        return result;
    }
}
