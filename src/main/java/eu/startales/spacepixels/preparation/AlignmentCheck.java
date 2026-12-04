package eu.startales.spacepixels.preparation;

import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsInput;
import io.github.ppissias.jtransient.config.DetectionConfig;
import io.github.ppissias.jtransient.core.StarRegistration;
import io.github.ppissias.jtransient.execution.CancellationScope;
import nom.tam.fits.BasicHDU;
import nom.tam.fits.Fits;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;

/**
 * Whether a session's frames need aligning, from every frame: each is registered by its stars on the frame nearest the
 * middle ({@link StarRegistration}), and the frames are aligned when no frame lands more than {@link #MAX_OFFSET_PX}
 * away from where it is, anywhere in the frame (corners and centre). This is the check the window's import and the
 * command line's prepare both use to decide whether to align; detection's sampled pre-flight check is separate.
 *
 * <p>A frame with fewer than {@link #MIN_STARS} stars (blank, clouded or tiny) cannot be checked and is not asked
 * about, as before. A frame with stars that matches the reference unconvincingly makes the alignment unchecked: the
 * frames may still be misaligned, so the caller asks (the window) or aligns (the command line).</p>
 */
public final class AlignmentCheck {
    /** Largest offset, anywhere in a frame, of aligned frames, in pixels. */
    public static final double MAX_OFFSET_PX = 1.0;
    /** Fewest stars for a frame to be checked. */
    static final int MIN_STARS = 8;
    /** A match counts with at least this share of the stars (of the frame with fewer) and this residual. */
    static final double MIN_SHARE = 0.5;
    static final double MAX_RMS_PX = 1.0;

    private AlignmentCheck() { }

    /** The verdict. */
    public enum Verdict {
        /** Every checked frame within {@link #MAX_OFFSET_PX}; also when no frame had enough stars to check. */
        ALIGNED,
        /** At least one frame is off by more than {@link #MAX_OFFSET_PX}. */
        MISALIGNED,
        /** No frame is measured off, but a frame with stars could not be matched to the reference. */
        UNCHECKED
    }

    /** One frame: whether it was checked, its largest offset from the reference in pixels, the stars that agreed. */
    public record Frame(String name, int stars, boolean checked, double offsetPx, int matches, double rmsPx) { }

    /** The check: its verdict, every frame (the reference with offset 0) and the reference's index. */
    public record Result(Verdict verdict, List<Frame> frames, int reference) {
        /** The largest offset among the checked frames. */
        public double largestOffsetPx() {
            return frames.stream().filter(Frame::checked).mapToDouble(Frame::offsetPx).max().orElse(0);
        }

        /** How many frames are off by more than {@link #MAX_OFFSET_PX}. */
        public long misalignedFrames() {
            return frames.stream().filter(f -> f.checked() && f.offsetPx() > MAX_OFFSET_PX).count();
        }

        /** How many frames with stars could not be matched. */
        public long unmatchedFrames() {
            return frames.stream().filter(f -> !f.checked() && f.stars() >= MIN_STARS).count();
        }

        /** Plain text for logs and the command line's decisions. */
        public String summary() {
            return switch (verdict) {
                case ALIGNED -> String.format(Locale.ROOT, "Frames aligned: every frame within %.1f px of frame %d (largest %.2f px)",
                        MAX_OFFSET_PX, reference + 1, largestOffsetPx());
                case MISALIGNED -> String.format(Locale.ROOT, "Frames not aligned: %d of %d frames are off by more than %.1f px "
                        + "(largest %.1f px)", misalignedFrames(), frames.size(), MAX_OFFSET_PX, largestOffsetPx());
                case UNCHECKED -> String.format(Locale.ROOT, "Alignment not checked: the stars of %d of %d frames could not be "
                        + "matched to frame %d", unmatchedFrames(), frames.size(), reference + 1);
            };
        }

        /** The window's question title. */
        public String title() {
            return verdict == Verdict.UNCHECKED ? "Alignment Not Checked" : "Frames Not Aligned";
        }

        /** The window's question, with what {@code aligner} (the alignment choice offered, or null) does. */
        public String dialogText(String aligner) {
            StringBuilder text = new StringBuilder("<html><body style='width: 430px;'>");
            if (verdict == Verdict.MISALIGNED) {
                text.append(String.format(Locale.ROOT, "<p><b>The frames are not aligned.</b> Registered by their stars on "
                                + "frame %d, %d of %d frames are off by more than %.1f px, up to %.1f px.</p>", reference + 1,
                        misalignedFrames(), frames.size(), MAX_OFFSET_PX, largestOffsetPx()));
            } else {
                text.append(String.format(Locale.ROOT, "<p><b>Alignment could not be checked.</b> The stars of %d of %d frames "
                        + "could not be matched to frame %d.</p>", unmatchedFrames(), frames.size(), reference + 1));
            }
            text.append("<p style='margin-top: 6px;'>On frames that are not aligned, detection finds the stars' residuals "
                    + "instead of moving objects.</p>");
            if (aligner != null) {
                text.append("<p style='margin-top: 6px;'><b>").append(aligner).append("</b> writes aligned copies to a new "
                        + "folder and imports them. The original images are kept.");
                if (aligner.endsWith("SpacePixels")) text.append(" Siril is not configured; SpacePixels aligns the frames on "
                        + "their stars itself.");
                text.append("</p>");
            }
            return text.append("</body></html>").toString();
        }
    }

    /**
     * Checks {@code files} (detection-ready frames). Stars are found on up to four frames at a time, as memory allows;
     * {@code progress} hears the percentage done.
     */
    public static Result check(FitsFileInformation[] files, IntConsumer progress) throws Exception {
        int n = files.length;
        StarRegistration.Stars[] stars = findStars(files, progress == null ? null : percent -> progress.accept(percent * 80 / 100));
        int reference = reference(stars);
        List<Frame> frames = new ArrayList<>();
        if (reference < 0) {
            for (int i = 0; i < n; i++) frames.add(new Frame(files[i].getFileName(), stars[i].size(), false, 0, 0, Double.NaN));
            return new Result(Verdict.ALIGNED, List.copyOf(frames), Math.max(0, n / 2));
        }
        int width = files[0].getSizeWidth(), height = files[0].getSizeHeight();
        double[] identity = {1, 0, 0, 0, 1, 0, 0, 0, 1};
        boolean misaligned = false, unchecked = false;
        for (int i = 0; i < n; i++) {
            CancellationScope.check();
            if (i == reference) {
                frames.add(new Frame(files[i].getFileName(), stars[i].size(), true, 0, stars[i].size(), 0));
                continue;
            }
            if (stars[i].size() < MIN_STARS) {
                frames.add(new Frame(files[i].getFileName(), stars[i].size(), false, 0, 0, Double.NaN));
                continue;
            }
            StarRegistration.Result match = StarRegistration.register(stars[reference], stars[i]);
            boolean accepted = match.accepted(Math.min(MIN_STARS, Math.min(stars[i].size(), stars[reference].size())),
                    MIN_SHARE, MAX_RMS_PX);
            double offset = accepted ? match.largestDifference(identity, width, height) : 0;
            frames.add(new Frame(files[i].getFileName(), stars[i].size(), accepted, offset, match.matches(), match.rmsPx()));
            if (!accepted) unchecked = true;
            else if (offset > MAX_OFFSET_PX) misaligned = true;
            if (progress != null) progress.accept(80 + (i + 1) * 20 / n);
        }
        Verdict verdict = misaligned ? Verdict.MISALIGNED : unchecked ? Verdict.UNCHECKED : Verdict.ALIGNED;
        return new Result(verdict, List.copyOf(frames), reference);
    }

    /** The frame nearest the middle with at least {@link #MIN_STARS} stars, or -1 when none has that many. */
    static int reference(StarRegistration.Stars[] stars) {
        int n = stars.length;
        for (int distance = 0; distance <= n; distance++) {
            for (int i : new int[]{n / 2 - distance, n / 2 + distance}) {
                if (i >= 0 && i < n && stars[i].size() >= MIN_STARS) return i;
            }
        }
        return -1;
    }

    /**
     * The stars of every frame, found on up to four frames at a time as memory allows; {@code progress} hears the
     * percentage done.
     */
    static StarRegistration.Stars[] findStars(FitsFileInformation[] files, IntConsumer progress) throws Exception {
        int n = files.length;
        DetectionConfig config = new DetectionConfig();
        long pixels = (long) files[0].getSizeWidth() * files[0].getSizeHeight();
        Runtime runtime = Runtime.getRuntime();
        long free = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory());
        // A frame and the star finder's working copies take about 16 bytes a pixel.
        int threads = (int) Math.max(1, Math.min(Math.min(4, runtime.availableProcessors()), free / 2 / Math.max(1, pixels * 16)));
        StarRegistration.Stars[] stars = new StarRegistration.Stars[n];
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<StarRegistration.Stars>> found = new ArrayList<>();
            for (FitsFileInformation file : files) found.add(pool.submit(() -> StarRegistration.find(read(file), config)));
            for (int i = 0; i < n; i++) {
                while (true) {
                    CancellationScope.check();
                    try {
                        stars[i] = found.get(i).get(200, TimeUnit.MILLISECONDS);
                        break;
                    } catch (java.util.concurrent.TimeoutException waiting) {
                        // keep waiting, checking for cancellation
                    } catch (java.util.concurrent.ExecutionException failure) {
                        if (failure.getCause() instanceof Exception exception) throw exception;
                        throw failure;
                    }
                }
                if (progress != null) progress.accept((i + 1) * 100 / n);
            }
        } finally {
            pool.shutdownNow();
        }
        return stars;
    }

    /** A detection-ready frame's pixels. */
    static short[][] read(FitsFileInformation file) throws IOException {
        try (Fits fits = new Fits(new File(file.getFilePath()))) {
            BasicHDU<?> hdu = FitsInput.getImageHDU(fits);
            if (hdu == null || !(hdu.getKernel() instanceof short[][] pixels)) {
                throw new IOException("Not a 16-bit monochrome frame: " + file.getFileName());
            }
            return pixels;
        } catch (nom.tam.fits.FitsException failure) {
            throw new IOException("Cannot read " + file.getFileName() + ": " + failure.getMessage(), failure);
        }
    }
}
