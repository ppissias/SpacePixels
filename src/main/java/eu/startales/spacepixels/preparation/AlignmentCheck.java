package eu.startales.spacepixels.preparation;

import eu.startales.spacepixels.fits.FitsFileInformation;
import eu.startales.spacepixels.fits.FitsInput;
import io.github.ppissias.jtransient.config.DetectionConfig;
import io.github.ppissias.jtransient.core.StarRegistration;
import io.github.ppissias.jtransient.execution.CancellationScope;
import io.github.ppissias.jtransient.quality.FrameQualityAnalyzer;
import io.github.ppissias.jtransient.quality.SessionEvaluator;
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
 * Whether a session's frames need aligning, from every frame: each is registered by its stars on the reference, the
 * frame quality control keeps with the most stars in the middle third of the session ({@link #reference},
 * {@link StarRegistration}), and the frames are aligned when no frame lands more than {@link #MAX_OFFSET_PX}
 * away from where it is, anywhere in the frame (corners and centre). This is the check the window's import and the
 * command line's prepare both use to decide whether to align; detection's sampled pre-flight check is separate.
 *
 * <p>A frame with fewer than {@link #MIN_STARS} stars (blank, clouded or tiny) cannot be checked and is not asked
 * about, as before. A frame with stars that matches the reference unconvincingly makes the alignment unchecked: the
 * frames may still be misaligned, so the caller asks (the window) or aligns (the command line). The exception is an
 * unmatched frame that quality control rejects (with default settings, as for the reference), typically one whose
 * stars a tracking error or wind smeared: detection leaves it out anyway, so it is named in the summary
 * ({@link Frame#leftOutBy}) instead of making the alignment unchecked. Quality control's registration check still
 * watches the frames it keeps.</p>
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

    /**
     * One frame: whether it was checked, its largest offset from the reference in pixels, the stars that agreed.
     * {@code leftOutBy} is quality control's reason when the frame could not be matched and quality control rejects it
     * (then it does not make the alignment unchecked); null otherwise.
     */
    public record Frame(String name, int stars, boolean checked, double offsetPx, int matches, double rmsPx, String leftOutBy) {
        /** A frame quality control's verdict does not concern. */
        Frame(String name, int stars, boolean checked, double offsetPx, int matches, double rmsPx) {
            this(name, stars, checked, offsetPx, matches, rmsPx, null);
        }
    }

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

        /** How many frames with stars could not be matched, apart from those quality control leaves out. */
        public long unmatchedFrames() {
            return frames.stream().filter(f -> !f.checked() && f.stars() >= MIN_STARS && f.leftOutBy() == null).count();
        }

        /** The frame numbers (from 1) that could not be matched and that quality control leaves out. */
        public List<Integer> leftOutFrames() {
            List<Integer> numbers = new ArrayList<>();
            for (int i = 0; i < frames.size(); i++) if (frames.get(i).leftOutBy() != null) numbers.add(i + 1);
            return numbers;
        }

        /** Plain text for logs and the command line's decisions. */
        public String summary() {
            String verdictText = switch (verdict) {
                case ALIGNED -> String.format(Locale.ROOT, "Frames aligned: every frame within %.1f px of frame %d (largest %.2f px)",
                        MAX_OFFSET_PX, reference + 1, largestOffsetPx());
                case MISALIGNED -> String.format(Locale.ROOT, "Frames not aligned: %d of %d frames are off by more than %.1f px "
                        + "(largest %.1f px)", misalignedFrames(), frames.size(), MAX_OFFSET_PX, largestOffsetPx());
                case UNCHECKED -> String.format(Locale.ROOT, "Alignment not checked: the stars of %d of %d frames could not be "
                        + "matched to frame %d", unmatchedFrames(), frames.size(), reference + 1);
            };
            String leftOut = leftOutText();
            return leftOut == null ? verdictText : verdictText + "; " + leftOut;
        }

        /**
         * The frames that could not be matched but that quality control leaves out, with its reason when there is one
         * frame, for example "frame 13 could not be matched; quality control leaves it out: Bright-star eccentricity
         * spiked (Tracking error/Wind)"; null when there are none.
         */
        String leftOutText() {
            List<Integer> numbers = leftOutFrames();
            if (numbers.isEmpty()) return null;
            if (numbers.size() == 1) {
                return "frame " + numbers.get(0) + " could not be matched; quality control leaves it out: "
                        + frames.get(numbers.get(0) - 1).leftOutBy();
            }
            return "frames " + numbers.stream().map(String::valueOf).collect(java.util.stream.Collectors.joining(", "))
                    + " could not be matched; quality control leaves them out";
        }

        /** The window's question title. */
        public String title() {
            return verdict == Verdict.UNCHECKED ? "Alignment Not Checked" : "Frames Not Aligned";
        }

        /**
         * The window's question, with what the alignment choices offered ({@code aligners}: Siril's, SpacePixels' own,
         * both, or none) do.
         */
        public String dialogText(List<String> aligners) {
            StringBuilder text = new StringBuilder("<html><body style='width: 430px;'>");
            if (verdict == Verdict.MISALIGNED) {
                text.append(String.format(Locale.ROOT, "<p><b>The frames are not aligned.</b> Registered by their stars on "
                                + "frame %d, %d of %d frames are off by more than %.1f px, up to %.1f px.</p>", reference + 1,
                        misalignedFrames(), frames.size(), MAX_OFFSET_PX, largestOffsetPx()));
            } else {
                text.append(String.format(Locale.ROOT, "<p><b>Alignment could not be checked.</b> The stars of %d of %d frames "
                        + "could not be matched to frame %d.</p>", unmatchedFrames(), frames.size(), reference + 1));
            }
            String leftOut = leftOutText();
            if (leftOut != null) {
                text.append("<p style='margin-top: 6px;'>")
                        .append(Character.toUpperCase(leftOut.charAt(0))).append(leftOut.substring(1)).append(".</p>");
            }
            text.append("<p style='margin-top: 6px;'>On frames that are not aligned, detection finds the stars' residuals "
                    + "instead of moving objects.</p>");
            if (aligners.size() == 1) {
                text.append("<p style='margin-top: 6px;'><b>").append(aligners.get(0)).append("</b> writes aligned copies to a new "
                        + "folder and imports them. The original images are kept.");
                if (aligners.get(0).endsWith("SpacePixels")) text.append(" Siril is not configured; SpacePixels aligns the frames on "
                        + "their stars itself.");
                text.append("</p>");
            } else if (aligners.size() > 1) {
                text.append("<p style='margin-top: 6px;'><b>").append(aligners.get(0)).append("</b> or <b>").append(aligners.get(1))
                        .append("</b> writes aligned copies to a new folder and imports them. The original images are kept. "
                                + "SpacePixels aligns the frames on their stars itself, without Siril.</p>");
            }
            return text.append("</body></html>").toString();
        }
    }

    /**
     * Checks {@code files} (detection-ready frames). Stars are found on up to four frames at a time, as memory allows;
     * {@code progress} hears the percentage done.
     */
    public static Result check(FitsFileInformation[] files, IntConsumer progress) throws Exception {
        Measured measured = findStars(files, progress == null ? null : percent -> progress.accept(percent * 80 / 100));
        return check(files, measured, progress);
    }

    /** Checks {@code files} with their {@code measured} stars and quality; {@code progress} hears 80 to 100 %. */
    static Result check(FitsFileInformation[] files, Measured measured, IntConsumer progress) {
        int n = files.length;
        StarRegistration.Stars[] stars = measured.stars();
        int reference = measured.reference();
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
            // An unmatched frame that quality control rejects is left out by detection anyway: named, not asked about.
            String leftOutBy = !accepted && measured.rejected()[i] ? measured.reasons()[i] : null;
            frames.add(new Frame(files[i].getFileName(), stars[i].size(), accepted, offset, match.matches(), match.rmsPx(), leftOutBy));
            if (!accepted && leftOutBy == null) unchecked = true;
            else if (offset > MAX_OFFSET_PX) misaligned = true;
            if (progress != null) progress.accept(80 + (i + 1) * 20 / n);
        }
        Verdict verdict = misaligned ? Verdict.MISALIGNED : unchecked ? Verdict.UNCHECKED : Verdict.ALIGNED;
        return new Result(verdict, List.copyOf(frames), reference);
    }

    /**
     * Every frame's stars (for registration, at most {@link StarRegistration#find}'s limit), its star count as quality
     * control counts them (no limit) and whether quality control rejects it, with its reason, as detection's quality
     * control does with default settings ({@link FrameQualityAnalyzer}, {@link SessionEvaluator}).
     */
    record Measured(StarRegistration.Stars[] stars, int[] starCounts, boolean[] rejected, String[] reasons) {
        /** The reference frame ({@link AlignmentCheck#reference}). */
        int reference() {
            return AlignmentCheck.reference(stars, starCounts, rejected);
        }
    }

    /**
     * The reference: among the middle third of the frames, the one quality control keeps with the most stars (nearest
     * the middle on a tie), so a clouded, hazy or blurred frame is not chosen while the drift and field rotation to the
     * first and last frames stay short. When the middle third has no such frame, the kept frame nearest the middle; when
     * quality control keeps none, the frame nearest the middle. Every reference has at least {@link #MIN_STARS} stars
     * to register; -1 when no frame has.
     */
    static int reference(StarRegistration.Stars[] stars, int[] starCounts, boolean[] rejected) {
        int n = stars.length;
        int middle = n / 2, best = -1;
        for (int i = n / 3; i <= n - 1 - n / 3; i++) {
            if (rejected[i] || stars[i].size() < MIN_STARS) continue;
            if (best < 0 || starCounts[i] > starCounts[best]
                    || (starCounts[i] == starCounts[best] && Math.abs(i - middle) < Math.abs(best - middle))) best = i;
        }
        if (best >= 0) return best;
        for (boolean anyFrame : new boolean[]{false, true}) {
            for (int distance = 0; distance <= n; distance++) {
                for (int i : new int[]{middle - distance, middle + distance}) {
                    if (i >= 0 && i < n && stars[i].size() >= MIN_STARS && (anyFrame || !rejected[i])) return i;
                }
            }
        }
        return -1;
    }

    /**
     * The stars and quality of every frame ({@link Measured}), measured on up to four frames at a time as memory
     * allows; {@code progress} hears the percentage done.
     */
    static Measured findStars(FitsFileInformation[] files, IntConsumer progress) throws Exception {
        int n = files.length;
        DetectionConfig config = new DetectionConfig();
        long pixels = (long) files[0].getSizeWidth() * files[0].getSizeHeight();
        Runtime runtime = Runtime.getRuntime();
        long free = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory());
        // A frame and the star finder's working copies take about 16 bytes a pixel.
        int threads = (int) Math.max(1, Math.min(Math.min(4, runtime.availableProcessors()), free / 2 / Math.max(1, pixels * 16)));
        StarRegistration.Stars[] stars = new StarRegistration.Stars[n];
        List<FrameQualityAnalyzer.FrameMetrics> quality = new ArrayList<>(n);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Object[]>> found = new ArrayList<>();
            for (FitsFileInformation file : files) {
                found.add(pool.submit(() -> {
                    short[][] image = read(file);
                    return new Object[]{StarRegistration.find(image, config), FrameQualityAnalyzer.evaluateFrame(image, config)};
                }));
            }
            for (int i = 0; i < n; i++) {
                while (true) {
                    CancellationScope.check();
                    try {
                        Object[] frame = found.get(i).get(200, TimeUnit.MILLISECONDS);
                        stars[i] = (StarRegistration.Stars) frame[0];
                        quality.add((FrameQualityAnalyzer.FrameMetrics) frame[1]);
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
        SessionEvaluator.rejectOutlierFrames(quality, config);
        int[] starCounts = new int[n];
        boolean[] rejected = new boolean[n];
        String[] reasons = new String[n];
        for (int i = 0; i < n; i++) {
            starCounts[i] = quality.get(i).starCount;
            rejected[i] = quality.get(i).isRejected;
            reasons[i] = quality.get(i).rejectionReason;
        }
        return new Measured(stars, starCounts, rejected, reasons);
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
