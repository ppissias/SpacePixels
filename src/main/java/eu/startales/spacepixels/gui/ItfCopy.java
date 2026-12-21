package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.mpc.MpcItfCatalog;

import javax.swing.JOptionPane;
import java.awt.Component;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

/**
 * The cached copy of the MPC's Isolated Tracklet File (ITF) as the windows use it: asks before the ~130 MB file is
 * downloaded or updated, and fetches it with its progress in words. <b>Check MPC ITF</b> and the check of a night kept
 * in the Follow-up planner share it.
 */
final class ItfCopy {
    /** A copy older than this is worth asking about before a check that otherwise runs by itself. */
    static final Duration OLD = Duration.ofDays(7);
    private static final long PROGRESS_NANOS = 150_000_000L;

    /** What the user chose: check with the copy there is, fetch the newest one first, or not to check. */
    enum Choice { CACHED, DOWNLOAD, DECLINED }

    private ItfCopy() { }

    /** Whether a check that runs by itself asks first: there is no copy, or it is older than {@link #OLD}. */
    static boolean worthAsking(MpcItfCatalog.CacheStatus copy, Instant now) {
        return !copy.exists() || copy.lastModified() == null || copy.lastModified().isBefore(now.minus(OLD));
    }

    /** Asks whether to use the copy there is or to fetch a newer one ({@code decline} names the button that does neither). */
    static Choice ask(Component parent, String decline) {
        MpcItfCatalog.CacheStatus cache = MpcItfCatalog.cacheStatus(home());
        if (!cache.exists()) {
            Object[] options = {"Download & check", decline};
            int choice = JOptionPane.showOptionDialog(parent,
                    "The Minor Planet Center Isolated Tracklet File (ITF) is a public ~130 MB gzipped archive\n"
                            + "(itf.txt.gz) of all unlinked tracklets submitted worldwide; the MPC has no online\n"
                            + "cone-search API for it.\n\n"
                            + "Download and cache it locally at:\n" + cache.file() + "\n\n"
                            + "Once cached, checking takes a few seconds offline (same night and ±"
                            + MpcItfCatalog.DEFAULT_NEARBY_DAYS + " days).",
                    "Download MPC Isolated Tracklet File",
                    JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE, null, options, options[0]);
            return choice == 0 ? Choice.DOWNLOAD : Choice.DECLINED;
        }
        String cachedDate = cache.lastModified() == null ? "unknown date"
                : cache.lastModified().atZone(ZoneOffset.UTC).toLocalDate().toString();
        String cachedSize = String.format(Locale.US, "%.1f MB", cache.sizeBytes() / (1024.0 * 1024.0));
        Object[] options = {"Use cached", "Update & check", decline};
        int choice = JOptionPane.showOptionDialog(parent,
                "Cached MPC Isolated Tracklet File found (" + cachedSize + ", snapshot " + cachedDate + " UTC).\n\n"
                        + "Use the cached copy (offline, ~2–4 s), or check the MPC for a newer daily snapshot first?",
                "Check MPC Isolated Tracklet File",
                JOptionPane.YES_NO_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE, null, options, options[0]);
        return choice == 0 ? Choice.CACHED : choice == 1 ? Choice.DOWNLOAD : Choice.DECLINED;
    }

    /** As {@link #ask}, for a check that runs by itself: uses a copy that is not old without asking. */
    static Choice askWhenOld(Component parent, String decline) {
        return worthAsking(MpcItfCatalog.cacheStatus(home()), Instant.now()) ? ask(parent, decline) : Choice.CACHED;
    }

    /** The copy to search, fetched first when that was chosen; {@code progress} is told how far it is. Off the event thread. */
    static Path get(Choice choice, Consumer<String> progress) throws IOException, InterruptedException {
        if (choice != Choice.DOWNLOAD) return MpcItfCatalog.cacheFile(home());
        long[] last = {0L};
        MpcItfCatalog.DownloadResult result = MpcItfCatalog.download(home(), false, (read, total) -> {
            long now = System.nanoTime();
            if (now - last[0] < PROGRESS_NANOS && (total <= 0 || read < total)) return;
            last[0] = now;
            double megabytes = read / (1024.0 * 1024.0);
            progress.accept(total > 0 ? String.format(Locale.US, "Downloading MPC ITF… %.1f / %.1f MB (%d%%)", megabytes,
                    total / (1024.0 * 1024.0), (int) Math.min(100, (read * 100L) / total))
                    : String.format(Locale.US, "Downloading MPC ITF… %.1f MB", megabytes));
        });
        progress.accept(result.updated() ? "MPC ITF downloaded. Scanning tracklets…" : "MPC ITF is already up to date. Scanning tracklets…");
        return result.file();
    }

    /** The progress of a scan in words, a few times a second. */
    static LongConsumer scanning(Consumer<String> progress) {
        long[] last = {0L};
        return lines -> {
            long now = System.nanoTime();
            if (now - last[0] < PROGRESS_NANOS) return;
            last[0] = now;
            progress.accept(String.format(Locale.US, "Scanning MPC ITF… %.1fM lines", lines / 1_000_000.0));
        };
    }

    private static Path home() {
        return Path.of(System.getProperty("user.home"));
    }
}
