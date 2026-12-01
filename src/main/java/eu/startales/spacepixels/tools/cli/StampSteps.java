package eu.startales.spacepixels.tools.cli;

import eu.startales.spacepixels.board.Cutouts;
import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsImportService;
import eu.startales.spacepixels.mpc.AdesPsv;
import eu.startales.spacepixels.mpc.FaintMoverSubStacks;
import eu.startales.spacepixels.mpc.MpcExport;
import eu.startales.spacepixels.mpc.MpcObservation;
import eu.startales.spacepixels.mpc.NightLinks;
import eu.startales.spacepixels.mpc.ReportedObjects;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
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
     * shows a faint mover). Each tile has the fixed stretch of {@link Cutouts} (2σ below to 8σ above its median, the
     * frames' first row at the bottom, as FITS stores it; the sky's orientation is the frames').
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
        List<File> frames = new ArrayList<>();
        List<int[]> centres = new ArrayList<>();
        for (ReportedObjects.Position p : path) {
            frames.add(new File(files[p.frameNumber() - 1].getFilePath()));
            centres.add(new int[]{(int) Math.round(p.x()), (int) Math.round(p.y())});
        }
        float[][][] tiles = new float[4][][];
        int[] picks = {0, path.size() / 2, path.size() - 1};
        for (int t = 0; t < 3; t++) tiles[t] = Cutouts.cut(frames.get(picks[t]), centres.get(picks[t])[0], centres.get(picks[t])[1], size);
        tiles[3] = Cutouts.stack(frames, centres, size);
        BufferedImage image = new BufferedImage(4 * size + 3 * 4, size, BufferedImage.TYPE_BYTE_GRAY);
        for (int t = 0; t < 4; t++) Cutouts.draw(image, tiles[t], t * (size + 4));
        return image;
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
