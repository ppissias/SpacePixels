package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.detection.FaintMoverMotionPictures;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.ImageIcon;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingWorker;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;

/**
 * The Faint movers page's pictures of the speeds searched, on the session's middle frame: the fastest motion over the
 * first frames and over the whole session, and the slowest over the whole session. The frame is read in the
 * background once per session and the pictures redrawn when a speed changes; nothing is done while the page is hidden.
 */
final class FaintMoverMotionView extends JPanel {
    /** The point search's fastest motion. */
    static final Color POINT = new Color(255, 160, 40);
    /** The trailed search's fastest motion. */
    static final Color TRAILED = new Color(235, 95, 235);
    /** The slowest motion. */
    static final Color SLOWEST = new Color(80, 200, 255);

    /** A fastest motion: which search, its speed in frame pixels per minute, where it comes from, and its colour. */
    record Fastest(String search, double pixelsPerMinute, String source, Color colour) { }

    /**
     * What the pictures show: the frames' middle times in minutes from the first, the span and the median exposure
     * in minutes, the star width in pixels (assumed or measured), the arcseconds per pixel (NaN without WCS), the
     * fastest motions, and the slowest motion's distance over the session in pixels; {@code unavailable} replaces the
     * pictures with a reason.
     */
    record Inputs(String unavailable, double[] midMinutes, double spanMinutes, double exposureMinutes, double starWidth,
                  boolean starWidthAssumed, double arcsecPerPixel, List<Fastest> fastest, double slowestPixels,
                  String slowestSource) {
        static Inputs unavailable(String reason) {
            return new Inputs(reason, new double[0], Double.NaN, Double.NaN, Double.NaN, true, Double.NaN, List.of(), Double.NaN, "");
        }
    }

    private final int size = UiStyle.space(180);
    private final WrappingHelpLabel status = new WrappingHelpLabel("", 560).fillParentWidth();
    private final JPanel cells = new JPanel(new WrapLayout(FlowLayout.LEFT, UiStyle.space(12), UiStyle.space(6)));
    private final Cell frames = new Cell("Fastest, first " + FaintMoverMotionPictures.FRAMES_SHOWN + " frames");
    private final Cell session = new Cell("Fastest, whole session");
    private final Cell slowest = new Cell("Slowest, whole session");

    private File pendingFrame;
    private Inputs pendingInputs;
    private File skyFrame;
    private FaintMoverMotionPictures.Sky sky;
    private SwingWorker<FaintMoverMotionPictures.Sky, Void> reading;
    private SwingWorker<List<FaintMoverMotionPictures.Picture>, Void> drawing;

    FaintMoverMotionView() {
        setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
        setOpaque(false);
        setAlignmentX(Component.LEFT_ALIGNMENT);
        setBorder(BorderFactory.createEmptyBorder(UiStyle.space(8), 0, UiStyle.space(8), 0));
        JLabel title = new JLabel("Motion on the sky");
        title.setFont(UiStyle.sectionFont());
        title.setAlignmentX(Component.LEFT_ALIGNMENT);
        add(title);
        WrappingHelpLabel intro = new WrappingHelpLabel("The speeds above drawn on the session's middle frame. "
                + "The first and last pictures run through empty sky between stars, so they can be compared with the stars "
                + "around them; the direction is arbitrary. The whole-session path may cross stars.", 560).fillParentWidth();
        add(intro);
        cells.setOpaque(false);
        cells.setAlignmentX(Component.LEFT_ALIGNMENT);
        cells.add(frames);
        cells.add(session);
        cells.add(slowest);
        add(cells);
        status.setAlignmentX(Component.LEFT_ALIGNMENT);
        add(status);
        addHierarchyListener(event -> {
            if ((event.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0 && isShowing() && pendingInputs != null) {
                update(pendingFrame, pendingInputs);
            }
        });
    }

    /** One picture with its heading and caption. */
    private final class Cell extends JPanel {
        final JLabel picture = new JLabel();
        final WrappingHelpLabel caption = new WrappingHelpLabel("", 180);

        Cell(String heading) {
            setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
            setOpaque(false);
            JLabel head = new JLabel(heading);
            head.setFont(UiStyle.bodyFont().deriveFont(java.awt.Font.BOLD));
            head.setAlignmentX(Component.LEFT_ALIGNMENT);
            add(head);
            picture.setAlignmentX(Component.LEFT_ALIGNMENT);
            picture.setPreferredSize(new java.awt.Dimension(size, size));
            picture.setMinimumSize(picture.getPreferredSize());
            picture.setBorder(BorderFactory.createLineBorder(UiStyle.helpColor()));
            picture.getAccessibleContext().setAccessibleName(heading);
            add(picture);
            caption.wrapAt(size);
            caption.setVerticalAlignment(JLabel.TOP);
            add(caption);
            add(javax.swing.Box.createVerticalGlue());
        }

        /** As tall as the tallest of the three, so the pictures line up at the top when they share a row. */
        @Override public java.awt.Dimension getPreferredSize() {
            java.awt.Dimension own = super.getPreferredSize();
            int height = own.height;
            for (Cell cell : new Cell[]{frames, session, slowest}) {
                if (cell != null && cell != this) height = Math.max(height, cell.naturalHeight());
            }
            return new java.awt.Dimension(own.width, height);
        }

        int naturalHeight() {
            return super.getPreferredSize().height;
        }

        void show(FaintMoverMotionPictures.Picture result, String text) {
            picture.setIcon(result == null ? null : new ImageIcon(result.image()));
            picture.setText(result == null ? "Not available" : null);
            picture.setHorizontalAlignment(JLabel.CENTER);
            caption.setHtml(text);
            picture.getAccessibleContext().setAccessibleDescription(text.replaceAll("<[^>]*>", " "));
        }
    }

    /** Shows the speeds on {@code frame}, reading it first when it is not the frame shown; EDT. */
    void update(File frame, Inputs inputs) {
        pendingFrame = frame;
        pendingInputs = inputs;
        if (!isShowing()) return;
        if (inputs.unavailable() != null || frame == null) {
            cells.setVisible(false);
            status.setHtml(inputs.unavailable() != null ? inputs.unavailable() : "Import frames to see the motion on the sky.");
            return;
        }
        cells.setVisible(true);
        if (!frame.equals(skyFrame)) {
            if (reading != null) reading.cancel(true);
            skyFrame = frame;
            sky = null;
            status.setHtml("Reading " + frame.getName() + "…");
            SwingWorker<FaintMoverMotionPictures.Sky, Void> worker = new SwingWorker<>() {
                @Override protected FaintMoverMotionPictures.Sky doInBackground() throws Exception {
                    return FaintMoverMotionPictures.read(frame);
                }

                @Override protected void done() {
                    if (reading != this || isCancelled()) return;
                    reading = null;
                    try {
                        sky = get();
                        draw();
                    } catch (InterruptedException | ExecutionException failure) {
                        Throwable cause = failure.getCause() == null ? failure : failure.getCause();
                        status.setHtml("Cannot read " + frame.getName() + ": " + escape(String.valueOf(cause.getMessage())));
                    }
                }
            };
            reading = worker;
            worker.execute();
        } else if (sky != null) {
            draw();
        }
    }

    /** Drops the frame read for the last session. */
    void forgetFrame() {
        if (reading != null) reading.cancel(true);
        if (drawing != null) drawing.cancel(true);
        reading = null;
        drawing = null;
        sky = null;
        skyFrame = null;
    }

    /** Draws the three pictures in the background, replacing the shown ones only when all are ready. */
    private void draw() {
        Inputs inputs = pendingInputs;
        FaintMoverMotionPictures.Sky frameSky = sky;
        if (inputs == null || frameSky == null) return;
        if (drawing != null) drawing.cancel(true);
        double starWidth = inputs.starWidth();
        boolean timed = inputs.midMinutes().length >= 2 && Double.isFinite(inputs.spanMinutes()) && inputs.spanMinutes() > 0;
        List<FaintMoverMotionPictures.Motion> fastest = new ArrayList<>();
        for (Fastest f : inputs.fastest()) fastest.add(new FaintMoverMotionPictures.Motion(f.pixelsPerMinute(), f.colour()));
        boolean anyFastest = !fastest.isEmpty() && fastest.stream().allMatch(m -> Double.isFinite(m.pixelsPerMinute()) && m.pixelsPerMinute() > 0);
        FaintMoverMotionPictures.Layout framesLayout = timed && anyFastest
                ? FaintMoverMotionPictures.frames(fastest, inputs.midMinutes(), inputs.exposureMinutes(), starWidth) : null;
        FaintMoverMotionPictures.Layout sessionLayout = timed && anyFastest
                ? FaintMoverMotionPictures.session(fastest, inputs.spanMinutes(), starWidth) : null;
        FaintMoverMotionPictures.Layout slowestLayout = Double.isFinite(inputs.slowestPixels()) && inputs.slowestPixels() > 0
                ? FaintMoverMotionPictures.slowest(inputs.slowestPixels(), SLOWEST, starWidth) : null;
        SwingWorker<List<FaintMoverMotionPictures.Picture>, Void> worker = new SwingWorker<>() {
            @Override protected List<FaintMoverMotionPictures.Picture> doInBackground() {
                List<FaintMoverMotionPictures.Picture> pictures = new ArrayList<>();
                for (var layout : java.util.Arrays.asList(framesLayout, sessionLayout, slowestLayout)) {
                    pictures.add(layout == null || isCancelled() ? null : FaintMoverMotionPictures.draw(frameSky, layout, size, this::isCancelled));
                }
                return pictures;
            }

            @Override protected void done() {
                if (drawing != this || isCancelled()) return;
                drawing = null;
                try {
                    List<FaintMoverMotionPictures.Picture> pictures = get();
                    frames.show(pictures.get(0), framesCaption(inputs, pictures.get(0), timed));
                    session.show(pictures.get(1), sessionCaption(inputs, pictures.get(1), frameSky, timed));
                    slowest.show(pictures.get(2), slowestCaption(inputs, pictures.get(2), timed));
                    status.setHtml(inputs.starWidthAssumed()
                            ? String.format(Locale.ROOT, "Star width assumed %.1f px until Auto-Tune or a run measures it.", starWidth) : "");
                    revalidate();
                    repaint();
                } catch (InterruptedException | ExecutionException failure) {
                    Throwable cause = failure.getCause() == null ? failure : failure.getCause();
                    status.setHtml("Cannot draw the motion: " + escape(String.valueOf(cause.getMessage())));
                }
            }
        };
        drawing = worker;
        worker.execute();
    }

    // ------------------------------------------------------------------------------------------------------------
    // Captions
    // ------------------------------------------------------------------------------------------------------------

    static String framesCaption(Inputs inputs, FaintMoverMotionPictures.Picture picture, boolean timed) {
        if (!timed) return "Frame times are needed to show the motion between frames.";
        if (picture == null) return "No fastest motion to show.";
        StringBuilder text = new StringBuilder();
        boolean exposures = Double.isFinite(inputs.exposureMinutes()) && inputs.exposureMinutes() > 0;
        int n = Math.min(FaintMoverMotionPictures.FRAMES_SHOWN, inputs.midMinutes().length);
        double step = n > 1 ? (inputs.midMinutes()[n - 1] - inputs.midMinutes()[0]) / (n - 1) : Double.NaN;
        for (Fastest f : inputs.fastest()) {
            text.append(swatch(f.colour())).append(' ').append(f.search()).append(": ");
            if (exposures) {
                double trail = f.pixelsPerMinute() * inputs.exposureMinutes();
                text.append(distance(trail, inputs.arcsecPerPixel()))
                        .append(String.format(Locale.ROOT, ", %.1f star widths, per exposure; ", trail / inputs.starWidth()));
            }
            text.append(distance(f.pixelsPerMinute() * step, inputs.arcsecPerPixel())).append(" between frames");
            text.append(" (").append(f.source()).append(")<br>");
        }
        if (!exposures) text.append("No exposure times: each frame is drawn as a point.<br>");
        return text.append(notes(picture)).toString();
    }

    static String sessionCaption(Inputs inputs, FaintMoverMotionPictures.Picture picture, FaintMoverMotionPictures.Sky sky, boolean timed) {
        if (!timed) return "Frame times are needed to show the motion over the session.";
        if (picture == null) return "No fastest motion to show.";
        StringBuilder text = new StringBuilder();
        double longer = Math.max(sky.width(), sky.height());
        for (Fastest f : inputs.fastest()) {
            double pixels = f.pixelsPerMinute() * inputs.spanMinutes();
            text.append(swatch(f.colour())).append(' ').append(f.search()).append(": ")
                    .append(distance(pixels, inputs.arcsecPerPixel()))
                    .append(String.format(Locale.ROOT, ", %.0f %% of the frame's longer side", 100 * pixels / longer));
            if (picture.placement().offFrame()) {
                double minutes = Math.hypot(sky.width(), sky.height()) / f.pixelsPerMinute();
                text.append(", crossing the frame in ").append(duration(minutes));
            }
            text.append("<br>");
        }
        text.append("Over ").append(duration(inputs.spanMinutes())).append('.');
        if (picture.placement().offFrame()) text.append(" Longer than the frame: the path runs off it.");
        return text.append("<br>").append(scaleText(picture)).toString();
    }

    static String slowestCaption(Inputs inputs, FaintMoverMotionPictures.Picture picture, boolean timed) {
        if (picture == null) return "No slowest motion to show.";
        double pixels = inputs.slowestPixels();
        return swatch(SLOWEST) + " " + distance(pixels, inputs.arcsecPerPixel())
                + String.format(Locale.ROOT, ", %.1f star widths, ", pixels / inputs.starWidth())
                + (timed ? "over " + duration(inputs.spanMinutes()) : "over the session")
                + " (" + inputs.slowestSource() + "). The circles are the object's disc at the first and the last frame. "
                + "Slower movers stay too close to their own place to stand out from the static sky.<br>" + notes(picture);
    }

    private static String notes(FaintMoverMotionPictures.Picture picture) {
        String clear = picture.placement().clear() ? "" : "No star-free place found: the path crosses stars. ";
        return clear + scaleText(picture);
    }

    /** "Shown at 4:1" for an enlarged picture, "1:6" for a reduced one. */
    static String scaleText(FaintMoverMotionPictures.Picture picture) {
        double scale = picture.scale();
        String ratio = scale >= 1 ? trim(scale) + ":1" : "1:" + trim(1 / scale);
        return "Shown at " + ratio + ".";
    }

    private static String trim(double value) {
        return value >= 9.95 ? String.format(Locale.ROOT, "%.0f", value) : String.format(Locale.ROOT, "%.1f", value).replaceAll("\\.0$", "");
    }

    /** A distance in pixels, with arcseconds when the frame has a WCS. */
    static String distance(double pixels, double arcsecPerPixel) {
        String px = pixels >= 100 ? String.format(Locale.ROOT, "%.0f px", pixels) : String.format(Locale.ROOT, "%.1f px", pixels);
        if (!Double.isFinite(arcsecPerPixel)) return px;
        double arcsec = pixels * arcsecPerPixel;
        String angle = arcsec >= 3600 ? String.format(Locale.ROOT, "%.2f°", arcsec / 3600)
                : arcsec >= 100 ? String.format(Locale.ROOT, "%.0f″", arcsec) : String.format(Locale.ROOT, "%.1f″", arcsec);
        return angle + " (" + px + ")";
    }

    /** A duration in hours and minutes, minutes, or seconds. */
    static String duration(double minutes) {
        if (!Double.isFinite(minutes)) return "the session";
        if (minutes < 1) return String.format(Locale.ROOT, "%.0f s", minutes * 60);
        if (minutes < 90) return String.format(Locale.ROOT, "%.0f min", minutes);
        long total = Math.round(minutes);
        return String.format(Locale.ROOT, "%d h %02d min", total / 60, total % 60);
    }

    private static String swatch(Color colour) {
        return String.format(Locale.ROOT, "<font color='#%02x%02x%02x'>■</font>", colour.getRed(), colour.getGreen(), colour.getBlue());
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
