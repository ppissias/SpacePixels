/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 * author: Petros Pissias <petrospis at gmail.com>
 *
 */
package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.mpc.FollowUpForecast;
import eu.startales.spacepixels.mpc.PredictionReach;
import eu.startales.spacepixels.mpc.RecoveryEphemeris;
import eu.startales.spacepixels.skycatalog.SkyCatalogue;
import eu.startales.spacepixels.util.SkyMath;

import javax.swing.JComponent;
import javax.swing.UIManager;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * The Follow-up planner's pictures, drawn from one immutable {@link Scene}: the sky from the observer's site
 * ({@link Dome}), a close-up chart around the prediction ({@link Chart}) and the time line under them
 * ({@link Timeline}). They only draw; the planner computes the scene on its worker.
 */
final class FollowUpSkyViews {
    /** The object's colour in both pictures. */
    static final Color OBJECT = new Color(255, 150, 40);
    private static final Color CAMERA = new Color(90, 200, 255);
    private static final Color OBSERVED = new Color(120, 255, 140);
    /** The time line's strip where the targeted search can recover the object, and where only detection can. */
    static final Color SEARCHABLE = new Color(60, 170, 100), DETECTION_ONLY = new Color(220, 150, 50);
    /** The least distance, in pixels, between two hour labels on a path. */
    private static final double LABEL_SPACING = 36;
    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("HH'h'", Locale.ROOT).withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ROOT).withZone(ZoneOffset.UTC);
    static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'", Locale.ROOT).withZone(ZoneOffset.UTC);

    private FollowUpSkyViews() { }

    /** An earlier observation of the object. */
    record Observed(Instant time, double ra, double dec) { }

    /**
     * Everything the pictures show at one time. {@code prediction} is null when the orbit cannot be propagated then;
     * {@code site} is null for geocentric predictions; {@code gaia} holds fetched stars, possibly none.
     */
    record Scene(String id, Instant time, RecoveryEphemeris.Prediction prediction, ObservingSite site,
                 FollowUpForecast.Window night, List<FollowUpForecast.PathPoint> path, RecoveryEphemeris.Direction sun,
                 RecoveryEphemeris.Direction moon, double fieldWidthArcmin, double fieldHeightArcmin, boolean oneNight,
                 List<Observed> observed, List<SkyCatalogue.Star> gaia, double gaiaLimit) {
        RecoveryEphemeris.Point point() {
            return prediction == null ? null : prediction.point();
        }

        RecoveryEphemeris.UncertaintyEllipse ellipse() {
            return point() == null ? null : point().ellipse();
        }

        boolean hasField() {
            return fieldWidthArcmin > 0 && fieldHeightArcmin > 0;
        }

        PredictionReach.Level level() {
            var ellipse = ellipse();
            return ellipse == null ? null
                    : PredictionReach.level(ellipse.semiMajorArcmin(), hasField() ? Math.min(fieldWidthArcmin, fieldHeightArcmin) : Double.NaN);
        }

        double sunAltitude() {
            return site == null ? Double.NaN : horizontal(sun.ra(), sun.dec())[0];
        }

        double[] horizontal(double ra, double dec) {
            return horizontal(ra, dec, time);
        }

        /** Altitude and azimuth of a direction at another time of the night, as the sky has turned by then. */
        double[] horizontal(double ra, double dec, java.time.Instant at) {
            return SkyMath.horizontal(ra, dec, site.latitudeDeg(), site.longitudeDeg(), at.toEpochMilli());
        }
    }

    private static void smooth(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
    }

    /** A star's colour from its B−V (bluish to orange), white when unknown. */
    private static Color starColour(double colourIndex, float alpha) {
        if (!Double.isFinite(colourIndex)) return new Color(1f, 1f, 1f, alpha);
        double t = Math.max(0, Math.min(1, (colourIndex + 0.3) / 2.0));
        float r = (float) (0.75 + 0.25 * t), gr = (float) (0.85 - 0.05 * t), b = (float) (1.0 - 0.45 * t);
        return new Color(r, gr, b, alpha);
    }

    /** The sky's colour for a Sun altitude: day blue through the twilights to night. */
    static Color skyColour(double sunAltitude) {
        if (!Double.isFinite(sunAltitude)) return new Color(8, 10, 20);
        if (sunAltitude > 0) return new Color(70, 115, 170);
        if (sunAltitude > -6) return new Color(45, 70, 115);
        if (sunAltitude > -12) return new Color(25, 38, 70);
        if (sunAltitude > -18) return new Color(14, 20, 40);
        return new Color(6, 8, 18);
    }

    private static void centred(Graphics2D g, String text, double x, double y) {
        FontMetrics metrics = g.getFontMetrics();
        g.drawString(text, (float) (x - metrics.stringWidth(text) / 2.0), (float) (y + metrics.getAscent() / 2.0 - 1));
    }

    private static void caption(Graphics2D g, List<String> lines, int x, int y, Color colour) {
        FontMetrics metrics = g.getFontMetrics();
        int line = metrics.getHeight();
        for (int i = 0; i < lines.size(); i++) {
            g.setColor(new Color(0, 0, 0, 150));
            g.drawString(lines.get(i), x + 1, y + i * line + 1);
            g.setColor(colour);
            g.drawString(lines.get(i), x, y + i * line);
        }
    }

    /** Draws a picture into an image, for tests and saving. */
    static BufferedImage image(JComponent view, int width, int height) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            view.setSize(width, height);
            view.paint(g);
        } finally {
            g.dispose();
        }
        return image;
    }

    /**
     * The sky from the observer's site, as an upward-looking fisheye: the zenith in the middle, the horizon at the edge,
     * north up and east to the left. Bright stars, the Sun and the Moon when up, the object's path across the night with
     * hour marks, and the object with its ensemble.
     */
    static final class Dome extends JComponent {
        private static final double STAR_LIMIT = 5.5;
        private Scene scene;

        Dome() {
            setPreferredSize(new Dimension(620, 620));
            setOpaque(true);
        }

        void show(Scene next) {
            scene = next;
            repaint();
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                smooth(g);
                g.setColor(new Color(20, 22, 26));
                g.fillRect(0, 0, getWidth(), getHeight());
                if (scene == null) return;
                g.setFont(getFont() == null ? new Font(Font.SANS_SERIF, Font.PLAIN, 12) : getFont());
                if (scene.site() == null) {
                    g.setColor(Color.LIGHT_GRAY);
                    centred(g, "Enter an observing site to see the sky from it.", getWidth() / 2.0, getHeight() / 2.0);
                    return;
                }
                draw(g);
            } finally {
                g.dispose();
            }
        }

        private void draw(Graphics2D g) {
            FontMetrics metrics = g.getFontMetrics();
            double margin = metrics.getHeight() * 1.6;
            double radius = Math.max(10, Math.min(getWidth(), getHeight()) / 2.0 - margin);
            double cx = getWidth() / 2.0, cy = getHeight() / 2.0;
            Ellipse2D horizon = new Ellipse2D.Double(cx - radius, cy - radius, 2 * radius, 2 * radius);
            g.setColor(skyColour(scene.sunAltitude()));
            g.fill(horizon);
            Shape oldClip = g.getClip();
            g.clip(horizon);

            g.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10, new float[]{3, 4}, 0));
            g.setColor(new Color(255, 255, 255, 45));
            for (int altitude : new int[]{30, 60}) {
                double r = radius * (90 - altitude) / 90.0;
                g.draw(new Ellipse2D.Double(cx - r, cy - r, 2 * r, 2 * r));
            }
            double low = radius * (90 - FollowUpForecast.MIN_ALTITUDE_DEGREES) / 90.0;
            g.setColor(new Color(255, 120, 90, 70));
            g.draw(new Ellipse2D.Double(cx - low, cy - low, 2 * low, 2 * low));
            g.setStroke(new BasicStroke(1f));

            for (BrightStars.Star star : BrightStars.get().brighterThan(STAR_LIMIT)) {
                double[] h = scene.horizontal(star.ra(), star.dec());
                if (h[0] < 0) continue;
                Point2D p = project(h, cx, cy, radius);
                double size = Math.max(1.2, (STAR_LIMIT + 1 - star.magnitude()) * 0.75);
                g.setColor(starColour(star.colourIndex(), (float) Math.min(1, 0.45 + (STAR_LIMIT - star.magnitude()) * 0.12)));
                g.fill(new Ellipse2D.Double(p.getX() - size / 2, p.getY() - size / 2, size, size));
                if (star.name() != null && star.magnitude() < 1.6) {
                    g.setColor(new Color(200, 210, 230, 150));
                    g.drawString(star.name(), (float) (p.getX() + size), (float) (p.getY() - size));
                }
            }

            double[] sunH = scene.horizontal(scene.sun().ra(), scene.sun().dec());
            if (sunH[0] > -1) {
                Point2D p = project(sunH, cx, cy, radius);
                g.setColor(new Color(255, 230, 120));
                g.fill(new Ellipse2D.Double(p.getX() - 8, p.getY() - 8, 16, 16));
            }
            double[] moonH = scene.horizontal(scene.moon().ra(), scene.moon().dec());
            if (moonH[0] > -1) {
                Point2D p = project(moonH, cx, cy, radius);
                double illumination = scene.point() == null ? 50 : scene.point().moonIlluminationPercent();
                g.setColor(new Color(230, 230, 215, (int) (90 + 1.6 * illumination)));
                g.fill(new Ellipse2D.Double(p.getX() - 7, p.getY() - 7, 14, 14));
                g.setColor(new Color(230, 230, 215));
                g.drawString(String.format(Locale.ROOT, "Moon %.0f %%", illumination), (float) p.getX() + 10, (float) p.getY() + 4);
            }

            drawPath(g, cx, cy, radius);
            drawObject(g, cx, cy, radius);
            g.setClip(oldClip);

            g.setColor(new Color(200, 200, 200));
            g.draw(horizon);
            g.setColor(Color.LIGHT_GRAY);
            double label = radius + metrics.getHeight() * 0.8;
            centred(g, "N", cx, cy - label);
            centred(g, "S", cx, cy + label);
            centred(g, "E", cx - label, cy);
            centred(g, "W", cx + label, cy);

            var site = scene.site();
            String twilight = RecoveryEphemeris.twilightLabel(scene.sunAltitude());
            caption(g, List.of(
                    String.format(Locale.ROOT, "%s · from %.2f° %s, %.2f° %s", TIME.format(scene.time()),
                            Math.abs(site.latitudeDeg()), site.latitudeDeg() >= 0 ? "N" : "S",
                            Math.abs(site.longitudeDeg()), site.longitudeDeg() >= 0 ? "E" : "W"),
                    String.format(Locale.ROOT, "Sun %+.0f° (%s)", scene.sunAltitude(), twilightName(twilight))),
                    metrics.getHeight() / 2, metrics.getAscent() + 2, Color.LIGHT_GRAY);
        }

        private static String twilightName(String label) {
            return switch (label) {
                case "Dark" -> "dark";
                case "Astro" -> "astronomical twilight";
                case "Naut" -> "nautical twilight";
                case "Civil" -> "civil twilight";
                case "Day" -> "day";
                default -> "—";
            };
        }

        private void drawPath(Graphics2D g, double cx, double cy, double radius) {
            if (scene.path() == null || scene.path().isEmpty()) return;
            Path2D line = new Path2D.Double();
            boolean drawing = false;
            Point2D lastLabel = null;
            g.setColor(new Color(OBJECT.getRed(), OBJECT.getGreen(), OBJECT.getBlue(), 170));
            g.setStroke(new BasicStroke(1.5f));
            for (var point : scene.path()) {
                // Each point where it is in the sky at its own time: the path shows the object's way across the night.
                double[] h = scene.horizontal(point.direction().ra(), point.direction().dec(), point.time());
                if (h[0] < 0) {
                    drawing = false;
                    continue;
                }
                Point2D p = project(h, cx, cy, radius);
                if (drawing) line.lineTo(p.getX(), p.getY());
                else line.moveTo(p.getX(), p.getY());
                drawing = true;
                long minutes = point.time().getEpochSecond() / 60;
                if (minutes % 60 == 0) {
                    g.fill(new Ellipse2D.Double(p.getX() - 2.5, p.getY() - 2.5, 5, 5));
                    if (lastLabel == null || lastLabel.distance(p) >= LABEL_SPACING) {
                        g.drawString(HOUR.format(point.time()), (float) p.getX() + 5, (float) p.getY() + 12);
                        lastLabel = p;
                    }
                }
            }
            g.draw(line);
            g.setStroke(new BasicStroke(1f));
        }

        private void drawObject(Graphics2D g, double cx, double cy, double radius) {
            var point = scene.point();
            if (point == null) return;
            double[] h = scene.horizontal(point.direction().ra(), point.direction().dec());
            g.setColor(new Color(OBJECT.getRed(), OBJECT.getGreen(), OBJECT.getBlue(), 110));
            for (var sample : scene.prediction().samples()) {
                double[] s = scene.horizontal(sample.ra(), sample.dec());
                if (s[0] < 0) continue;
                Point2D p = project(s, cx, cy, radius);
                g.fill(new Ellipse2D.Double(p.getX() - 1, p.getY() - 1, 2, 2));
            }
            if (h[0] < 0) return;
            Point2D p = project(h, cx, cy, radius);
            g.setColor(OBJECT);
            g.setStroke(new BasicStroke(2f));
            g.draw(new Ellipse2D.Double(p.getX() - 7, p.getY() - 7, 14, 14));
            g.setStroke(new BasicStroke(1f));
            g.drawString(scene.id(), (float) p.getX() + 10, (float) p.getY() - 8);
        }

        /** Altitude and azimuth to the picture: zenith in the middle, north up, east left. */
        private static Point2D project(double[] horizontal, double cx, double cy, double radius) {
            double r = radius * (90 - horizontal[0]) / 90.0;
            double azimuth = Math.toRadians(horizontal[1]);
            return new Point2D.Double(cx - r * Math.sin(azimuth), cy - r * Math.cos(azimuth));
        }
    }

    /**
     * A chart around the prediction, north up and east left (gnomonic): stars (bundled, and Gaia when fetched), the
     * ensemble's positions, the 3σ ellipse and about a third of it as 1σ, the camera's field and the mosaic's other
     * pointings, the night's path with hour marks, and earlier observations when they are on the chart. The mouse wheel
     * zooms.
     */
    static final class Chart extends JComponent {
        private Scene scene;
        private double zoom = 1;
        private boolean samples = true, history = true, path = true;

        Chart() {
            setPreferredSize(new Dimension(620, 620));
            setOpaque(true);
            addMouseWheelListener(e -> {
                zoom = Math.max(0.05, Math.min(20, zoom * Math.pow(1.15, e.getPreciseWheelRotation())));
                repaint();
            });
        }

        void show(Scene next) {
            scene = next;
            repaint();
        }

        /** Restores the automatic field scale. */
        void fitField() {
            zoom = 1;
            repaint();
        }

        /** Sets the optional chart layers without changing the predicted field. */
        void layers(boolean samples, boolean history, boolean path) {
            this.samples = samples;
            this.history = history;
            this.path = path;
            repaint();
        }

        /** The width of the chart, in degrees, at the current zoom: wide enough for the ellipse and the camera's field. */
        double widthDegrees() {
            if (scene == null) return 1;
            double width = 0.25;
            var ellipse = scene.ellipse();
            if (ellipse != null) width = Math.max(width, 2.5 * ellipse.semiMajorArcmin() / 60);
            if (scene.hasField()) width += 1.5 * Math.max(scene.fieldWidthArcmin(), scene.fieldHeightArcmin()) / 60;
            double aspect = getHeight() > 0 ? Math.max(1, getWidth() / (double) getHeight()) : 1;
            return Math.clamp(width * aspect * zoom, 0.02, 30);
        }

        /** The chart's centre, the predicted position; null without one. */
        RecoveryEphemeris.Direction centre() {
            return scene == null || scene.point() == null ? null : scene.point().direction();
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                smooth(g);
                g.setColor(new Color(6, 8, 14));
                g.fillRect(0, 0, getWidth(), getHeight());
                if (scene == null) return;
                g.setFont(getFont() == null ? new Font(Font.SANS_SERIF, Font.PLAIN, 12) : getFont());
                if (scene.point() == null) {
                    g.setColor(Color.LIGHT_GRAY);
                    centred(g, "The orbit cannot be propagated to this time.", getWidth() / 2.0, getHeight() / 2.0);
                    return;
                }
                draw(g);
            } finally {
                g.dispose();
            }
        }

        private void draw(Graphics2D g) {
            var centre = centre();
            double width = widthDegrees();
            double scale = getWidth() / Math.toRadians(width);
            Projection projection = new Projection(centre.ra(), centre.dec(), scale, getWidth() / 2.0, getHeight() / 2.0);
            double radius = width * Math.hypot(1, getHeight() / (double) Math.max(1, getWidth())) / 2;

            drawGrid(g, projection, width);

            double starLimit = width > 8 ? 7 : width > 3 ? 9 : 12;
            for (BrightStars.Star star : BrightStars.get().near(centre.ra(), centre.dec(), radius, starLimit)) {
                Point2D p = projection.apply(star.ra(), star.dec());
                if (p == null) continue;
                double size = Math.max(1.5, (starLimit + 1.5 - star.magnitude()) * 0.9);
                g.setColor(starColour(star.colourIndex(), 0.9f));
                g.fill(new Ellipse2D.Double(p.getX() - size / 2, p.getY() - size / 2, size, size));
            }
            if (scene.gaia() != null) {
                for (SkyCatalogue.Star star : scene.gaia()) {
                    Point2D p = projection.apply(star.ra, star.dec);
                    if (p == null) continue;
                    double size = Math.max(1.2, (scene.gaiaLimit() + 1.5 - star.g) * 0.7);
                    g.setColor(new Color(1f, 1f, 1f, 0.75f));
                    g.fill(new Ellipse2D.Double(p.getX() - size / 2, p.getY() - size / 2, size, size));
                }
            }

            var mosaic = drawField(g, projection);
            if (path) drawPath(g, projection);
            if (history) drawObserved(g, projection);
            drawUncertainty(g, projection, scale);

            Point2D p = projection.apply(centre.ra(), centre.dec());
            g.setColor(OBJECT);
            g.setStroke(new BasicStroke(2f));
            g.draw(new Line2D.Double(p.getX() - 12, p.getY(), p.getX() - 5, p.getY()));
            g.draw(new Line2D.Double(p.getX() + 5, p.getY(), p.getX() + 12, p.getY()));
            g.draw(new Line2D.Double(p.getX(), p.getY() - 12, p.getX(), p.getY() - 5));
            g.draw(new Line2D.Double(p.getX(), p.getY() + 5, p.getX(), p.getY() + 12));
            g.setStroke(new BasicStroke(1f));
            g.drawString(scene.id(), (float) p.getX() + 14, (float) p.getY() - 10);

            var level = scene.level();
            String stars = scene.gaia() == null || scene.gaia().isEmpty()
                    ? String.format(Locale.ROOT, "stars: bundled to mag %.0f (complete to %.0f)", starLimit, BrightStars.COMPLETE_TO_MAGNITUDE)
                    : String.format(Locale.ROOT, "stars: Gaia to G %.1f and bundled", scene.gaiaLimit());
            List<String> lines = new java.util.ArrayList<>(List.of(
                    String.format(Locale.ROOT, "%s · %s across · %s", TIME.format(scene.time()), angle(width), stars)));
            if (level != null) lines.add("Prediction " + level.description());
            if (mosaic != null && mosaic.totalPanels() > mosaic.panels().size()) {
                lines.add("Showing the middle " + mosaic.panels().size() + " of " + mosaic.totalPanels()
                        + " camera fields (pointing exports list all)");
            }
            lines.add("Cross: prediction   ·   Amber: 3σ uncertainty   ·   Cyan: camera field");
            if (scene.oneNight()) lines.add("One night: the object may lie outside the ellipse");
            caption(g, lines, g.getFontMetrics().getHeight() / 2, g.getFontMetrics().getAscent() + 2, Color.LIGHT_GRAY);
            g.setColor(Color.GRAY);
            g.drawString("N ↑  E ←", getWidth() - g.getFontMetrics().stringWidth("N ↑  E ←") - 8, getHeight() - 8);
        }

        private static String angle(double degrees) {
            if (degrees >= 1) return String.format(Locale.ROOT, "%.1f°", degrees);
            return String.format(Locale.ROOT, "%.0f′", degrees * 60);
        }

        private void drawGrid(Graphics2D g, Projection projection, double width) {
            double[] steps = {1 / 60.0, 2 / 60.0, 5 / 60.0, 10 / 60.0, 15 / 60.0, 0.5, 1, 2, 5, 10};
            double step = steps[steps.length - 1];
            for (double s : steps) {
                if (width / s <= 8) {
                    step = s;
                    break;
                }
            }
            var centre = centre();
            double cosDec = Math.max(0.05, Math.cos(Math.toRadians(centre.dec())));
            double raStep = step / cosDec;
            raStep = Math.min(90, raStep);
            g.setColor(new Color(255, 255, 255, 28));
            double half = width * 0.9;
            for (double dec = Math.floor((centre.dec() - half) / step) * step; dec <= centre.dec() + half; dec += step) {
                if (Math.abs(dec) > 90) continue;
                double fixedDec = dec;
                polyline(g, projection, ra -> new double[]{ra, fixedDec}, centre.ra() - half / cosDec, centre.ra() + half / cosDec);
            }
            for (double ra = Math.floor((centre.ra() - half / cosDec) / raStep) * raStep; ra <= centre.ra() + half / cosDec; ra += raStep) {
                double fixedRa = ra;
                polyline(g, projection, dec -> new double[]{fixedRa, dec}, Math.max(-90, centre.dec() - half), Math.min(90, centre.dec() + half));
            }
        }

        private static void polyline(Graphics2D g, Projection projection, java.util.function.DoubleFunction<double[]> along,
                                     double from, double to) {
            Path2D path = new Path2D.Double();
            boolean drawing = false;
            for (int i = 0; i <= 60; i++) {
                double[] radec = along.apply(from + (to - from) * i / 60.0);
                Point2D p = projection.apply(radec[0], radec[1]);
                if (p == null) {
                    drawing = false;
                    continue;
                }
                if (drawing) path.lineTo(p.getX(), p.getY());
                else path.moveTo(p.getX(), p.getY());
                drawing = true;
            }
            g.draw(path);
        }

        /** Draws the camera footprints and returns their mosaic, if any, for the chart caption. */
        private RecoveryEphemeris.MosaicPlan drawField(Graphics2D g, Projection projection) {
            if (!scene.hasField()) return null;
            var centre = centre();
            var ellipse = scene.ellipse();
            var mosaic = ellipse == null ? null
                    : RecoveryEphemeris.mosaicPlan(centre, ellipse, Math.min(scene.fieldWidthArcmin(), scene.fieldHeightArcmin()));
            List<RecoveryEphemeris.Direction> pointings = new java.util.ArrayList<>();
            if (mosaic == null) pointings.add(centre);
            else for (var panel : mosaic.panels()) pointings.add(panel.direction());
            g.setStroke(new BasicStroke(1.2f));
            for (int i = 0; i < pointings.size(); i++) {
                var pointing = pointings.get(i);
                g.setColor(i == 0 ? CAMERA : new Color(CAMERA.getRed(), CAMERA.getGreen(), CAMERA.getBlue(), 120));
                Path2D frame = new Path2D.Double();
                double[][] corners = {{-1, -1}, {1, -1}, {1, 1}, {-1, 1}};
                int drawn = 0;
                for (int c = 0; c < 4; c++) {
                    double east = corners[c][0] * scene.fieldWidthArcmin() / 2, north = corners[c][1] * scene.fieldHeightArcmin() / 2;
                    var corner = offset(pointing, east, north);
                    Point2D p = projection.apply(corner.ra(), corner.dec());
                    if (p == null) continue;
                    // The first corner in front of the chart starts the outline, whichever it is.
                    if (drawn++ == 0) frame.moveTo(p.getX(), p.getY());
                    else frame.lineTo(p.getX(), p.getY());
                }
                if (drawn < 2) continue;
                frame.closePath();
                g.draw(frame);
                var location = projection.apply(pointing.ra(), pointing.dec());
                if (location != null && mosaic != null && mosaic.totalPanels() > 1 && i > 0) {
                    g.drawString(mosaic.panels().get(i).label(), (float) location.getX() + 8, (float) location.getY() - 8);
                }
            }
            g.setStroke(new BasicStroke(1f));
            return mosaic;
        }

        private void drawPath(Graphics2D g, Projection projection) {
            if (scene.path() == null || scene.path().isEmpty()) return;
            Path2D line = new Path2D.Double();
            boolean drawing = false;
            Point2D lastLabel = null;
            g.setColor(new Color(OBJECT.getRed(), OBJECT.getGreen(), OBJECT.getBlue(), 150));
            for (var point : scene.path()) {
                Point2D p = projection.apply(point.direction().ra(), point.direction().dec());
                if (p == null) {
                    drawing = false;
                    continue;
                }
                if (drawing) line.lineTo(p.getX(), p.getY());
                else line.moveTo(p.getX(), p.getY());
                drawing = true;
                if (point.time().getEpochSecond() / 60 % 60 == 0) {
                    g.fill(new Ellipse2D.Double(p.getX() - 2, p.getY() - 2, 4, 4));
                    if (lastLabel == null || lastLabel.distance(p) >= LABEL_SPACING) {
                        g.drawString(HOUR.format(point.time()), (float) p.getX() + 5, (float) p.getY() + 12);
                        lastLabel = p;
                    }
                }
            }
            g.draw(line);
        }

        private void drawObserved(Graphics2D g, Projection projection) {
            if (scene.observed() == null) return;
            g.setColor(OBSERVED);
            int shown = 0;
            for (Observed observed : scene.observed()) {
                Point2D p = projection.apply(observed.ra(), observed.dec());
                if (p == null || p.getX() < 0 || p.getY() < 0 || p.getX() > getWidth() || p.getY() > getHeight()) continue;
                g.draw(new Line2D.Double(p.getX() - 4, p.getY() - 4, p.getX() + 4, p.getY() + 4));
                g.draw(new Line2D.Double(p.getX() - 4, p.getY() + 4, p.getX() + 4, p.getY() - 4));
                if (shown++ == 0) g.drawString("observed " + DAY.format(observed.time()), (float) p.getX() + 6, (float) p.getY() - 6);
            }
        }

        private void drawUncertainty(Graphics2D g, Projection projection, double scale) {
            var prediction = scene.prediction();
            int alpha = scene.oneNight() ? 90 : 160;
            g.setColor(new Color(OBJECT.getRed(), OBJECT.getGreen(), OBJECT.getBlue(), alpha));
            for (var sample : samples ? prediction.samples() : List.<RecoveryEphemeris.Direction>of()) {
                Point2D p = projection.apply(sample.ra(), sample.dec());
                if (p != null) g.fill(new Ellipse2D.Double(p.getX() - 1.5, p.getY() - 1.5, 3, 3));
            }
            var ellipse = scene.ellipse();
            if (ellipse == null) return;
            var centre = centre();
            g.setStroke(new BasicStroke(1.5f));
            g.draw(ellipsePath(projection, centre, ellipse.semiMajorArcmin(), ellipse.semiMinorArcmin(), ellipse.paDegrees()));
            g.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10, new float[]{4, 3}, 0));
            g.draw(ellipsePath(projection, centre, ellipse.semiMajorArcmin() / 3, ellipse.semiMinorArcmin() / 3, ellipse.paDegrees()));
            g.setStroke(new BasicStroke(1f));
            var tip = offsetAlong(centre, ellipse.semiMajorArcmin(), ellipse.paDegrees());
            Point2D p = projection.apply(tip.ra(), tip.dec());
            if (p != null) g.drawString("3σ", (float) p.getX() + 4, (float) p.getY() - 4);
        }

        private static Path2D ellipsePath(Projection projection, RecoveryEphemeris.Direction centre, double major, double minor, double pa) {
            Path2D path = new Path2D.Double();
            boolean drawing = false;
            double angle = Math.toRadians(pa);
            for (int i = 0; i <= 72; i++) {
                double t = 2 * Math.PI * i / 72;
                double along = major * Math.cos(t), across = minor * Math.sin(t);
                double north = along * Math.cos(angle) - across * Math.sin(angle);
                double east = along * Math.sin(angle) + across * Math.cos(angle);
                var direction = offset(centre, east, north);
                Point2D p = projection.apply(direction.ra(), direction.dec());
                if (p == null) {
                    // Behind the chart's hemisphere: the outline starts again where it comes back.
                    drawing = false;
                    continue;
                }
                if (drawing) path.lineTo(p.getX(), p.getY());
                else path.moveTo(p.getX(), p.getY());
                drawing = true;
            }
            return path;
        }

        private static RecoveryEphemeris.Direction offsetAlong(RecoveryEphemeris.Direction centre, double arcmin, double pa) {
            return RecoveryEphemeris.offsetDirection(centre, arcmin, pa);
        }

        /** A direction offset east and north by arcminutes in the tangent plane. */
        private static RecoveryEphemeris.Direction offset(RecoveryEphemeris.Direction centre, double eastArcmin, double northArcmin) {
            double distance = Math.hypot(eastArcmin, northArcmin);
            if (distance == 0) return centre;
            double pa = Math.toDegrees(Math.atan2(eastArcmin, northArcmin));
            return RecoveryEphemeris.offsetDirection(centre, distance, SkyMath.normalizeDegrees(pa));
        }
    }

    /** The gnomonic projection around a centre: north up, east left, {@code scale} pixels per radian. */
    private record Projection(double ra0, double dec0, double scale, double cx, double cy) {
        Point2D apply(double ra, double dec) {
            double dec0r = Math.toRadians(dec0), decr = Math.toRadians(dec), dra = Math.toRadians(SkyMath.normalizeSignedDegrees(ra - ra0));
            double cos = Math.sin(dec0r) * Math.sin(decr) + Math.cos(dec0r) * Math.cos(decr) * Math.cos(dra);
            if (cos <= 0.05) return null;
            double xi = Math.cos(decr) * Math.sin(dra) / cos;
            double eta = (Math.cos(dec0r) * Math.sin(decr) - Math.sin(dec0r) * Math.cos(decr) * Math.cos(dra)) / cos;
            return new Point2D.Double(cx - xi * scale, cy - eta * scale);
        }
    }

    /**
     * The time line from the latest observation to where the prediction stops being usable: the dark hours with the
     * object up as bands, a mark at each day, and the chosen time. Clicking or dragging chooses a time; the arrow keys
     * step 10 minutes, Page Up and Page Down a day.
     */
    static final class Timeline extends JComponent {
        private Instant start;
        private Instant end;
        private Instant time;
        private FollowUpForecast.Window focus;
        private List<FollowUpForecast.Window> windows = List.of();
        private String note = "";
        private Instant searchable;
        private final Consumer<Instant> chosen;

        Timeline(Consumer<Instant> chosen) {
            this.chosen = chosen;
            setPreferredSize(new Dimension(600, 46));
            setFocusable(true);
            setToolTipText("The time to show: drag, click, or use the arrow keys (10 minutes) and Page Up/Down (a day). "
                    + "Bands mark the dark hours with the object at least 15° up. The strip below: green while frames "
                    + "taken then can be searched for the object (its uncertainty within 3′), amber where only detection finds it.");
            MouseAdapter mouse = new MouseAdapter() {
                @Override public void mousePressed(MouseEvent e) {
                    requestFocusInWindow();
                    choose(e.getX());
                }

                @Override public void mouseDragged(MouseEvent e) {
                    choose(e.getX());
                }
            };
            addMouseListener(mouse);
            addMouseMotionListener(mouse);
            addKeyListener(new KeyAdapter() {
                @Override public void keyPressed(KeyEvent e) {
                    if (time == null) return;
                    Duration step = switch (e.getKeyCode()) {
                        case KeyEvent.VK_LEFT -> Duration.ofMinutes(-10);
                        case KeyEvent.VK_RIGHT -> Duration.ofMinutes(10);
                        case KeyEvent.VK_PAGE_UP -> Duration.ofDays(-1);
                        case KeyEvent.VK_PAGE_DOWN -> Duration.ofDays(1);
                        default -> null;
                    };
                    if (step != null) chosen.accept(clamp(time.plus(step)));
                }
            });
        }

        void span(Instant from, Instant to, List<FollowUpForecast.Window> darkWindows, String endNote) {
            span(from, to, darkWindows, endNote, null);
        }

        /**
         * As {@link #span(Instant, Instant, List, String)}, with the end of the stretch in which the targeted search
         * can recover the object (null for none drawn).
         */
        void span(Instant from, Instant to, List<FollowUpForecast.Window> darkWindows, String endNote, Instant searchableUntil) {
            searchable = searchableUntil;
            start = from;
            end = to;
            windows = darkWindows == null ? List.of() : darkWindows;
            note = endNote == null ? "" : endNote;
            focus = null;
            repaint();
        }

        void time(Instant chosenTime) {
            time = chosenTime;
            if (focus != null && (time.isBefore(focus.start()) || time.isAfter(focus.end()))) focus = null;
            repaint();
        }

        /** Shows one night within the forecast, or restores the full forecast when null. */
        void focusNight(FollowUpForecast.Window night) {
            focus = night == null || start == null ? null : new FollowUpForecast.Window(clamp(night.start()), clamp(night.end()));
            if (focus != null && !focus.start().isBefore(focus.end())) focus = null;
            repaint();
        }

        Instant clamp(Instant candidate) {
            if (start == null) return candidate;
            if (candidate.isBefore(start)) return start;
            if (candidate.isAfter(end)) return end;
            return candidate;
        }

        private void choose(int x) {
            if (start == null) return;
            double f = Math.max(0, Math.min(1, (x - inset()) / (double) Math.max(1, getWidth() - inset() - 12)));
            long millis = Duration.between(viewStart(), viewEnd()).toMillis();
            chosen.accept(viewStart().plusMillis(Math.round(f * millis)));
        }

        private int inset() {
            Font font = getFont() == null ? UIManager.getFont("Label.font") : getFont();
            return getFontMetrics(font).stringWidth("Recovery method") + 16;
        }

        /** The left edge of the displayed range. */
        private Instant viewStart() { return focus == null ? start : focus.start(); }

        /** The right edge of the displayed range. */
        private Instant viewEnd() { return focus == null ? end : focus.end(); }

        private double x(Instant t) {
            double f = Duration.between(viewStart(), t).toMillis() / (double) Math.max(1, Duration.between(viewStart(), viewEnd()).toMillis());
            return inset() + Math.clamp(f, 0, 1) * Math.max(1, getWidth() - inset() - 12);
        }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g = (Graphics2D) graphics.create();
            try {
                smooth(g);
                g.setColor(getBackground());
                g.fillRect(0, 0, getWidth(), getHeight());
                if (start == null) return;
                FontMetrics metrics = g.getFontMetrics();
                int top = 4, bar = metrics.getHeight(), width = Math.max(1, getWidth() - inset() - 12);
                int second = top + bar + 3;
                g.setColor(getForeground());
                g.drawString("Dark windows", 8, top + metrics.getAscent());
                g.drawString("Recovery method", 8, second + metrics.getAscent());
                g.setColor(new Color(120, 140, 170, 60));
                g.fillRect(inset(), top, width, bar);
                g.fillRect(inset(), second, width, bar);
                g.setColor(new Color(40, 70, 150));
                for (var window : windows) {
                    if (!window.end().isAfter(viewStart()) || !window.start().isBefore(viewEnd())) continue;
                    double a = x(window.start()), b = x(window.end());
                    g.fill(new java.awt.geom.Rectangle2D.Double(a, top, Math.max(1, b - a), bar));
                }
                if (searchable != null) {
                    // The two ways of recovery: the targeted search up to 3′, detection beyond.
                    double s = Math.min(x(end), x(searchable));
                    g.setColor(SEARCHABLE);
                    g.fill(new java.awt.geom.Rectangle2D.Double(inset(), second, Math.max(0, s - inset()), bar));
                    g.setColor(DETECTION_ONLY);
                    g.fill(new java.awt.geom.Rectangle2D.Double(s, second, Math.max(0, x(end) - s), bar));
                    String stretch = !searchable.isAfter(start) ? "only if detected: beyond the targeted search's 3′ throughout"
                            : searchable.isBefore(end)
                            ? "targeted search possible until " + TIME.format(searchable) + " · only if detected after"
                            : "targeted search possible throughout";
                    g.setColor(getForeground());
                    g.drawString(stretch, 8, second + bar + 2 * metrics.getHeight());
                }
                g.setColor(getForeground());
                long days = Duration.between(viewStart(), viewEnd()).toDays();
                int every = days > 30 ? 7 : days > 12 ? 2 : 1;
                Duration tick = focus == null ? Duration.ofDays(every) : Duration.ofHours(2);
                Instant day = focus == null ? viewStart().truncatedTo(java.time.temporal.ChronoUnit.DAYS).plus(Duration.ofDays(1))
                        : viewStart().truncatedTo(java.time.temporal.ChronoUnit.HOURS).plus(Duration.ofHours(1));
                for (; day.isBefore(viewEnd()); day = day.plus(tick)) {
                    double xd = x(day);
                    g.draw(new Line2D.Double(xd, second + bar, xd, second + bar + 4));
                    String label = (focus == null ? DAY : HOUR).format(day);
                    if (xd + metrics.stringWidth(label) < getWidth()) {
                        g.drawString(label, (float) xd + 2, second + bar + metrics.getAscent() + 3);
                    }
                }
                if (!note.isEmpty()) {
                    g.drawString(note, 8, second + bar + 3 * metrics.getHeight());
                }
                if (time != null) {
                    double xt = x(time);
                    g.setColor(OBJECT);
                    g.setStroke(new BasicStroke(2f));
                    g.draw(new Line2D.Double(xt, top - 2, xt, second + bar + 2));
                    g.setStroke(new BasicStroke(1f));
                }
                if (isFocusOwner()) {
                    g.setColor(new Color(OBJECT.getRed(), OBJECT.getGreen(), OBJECT.getBlue(), 90));
                    g.drawRect(inset() - 2, top - 2, width + 3, second + bar - top + 3);
                }
            } finally {
                g.dispose();
            }
        }

        @Override public Dimension getPreferredSize() {
            FontMetrics metrics = getFontMetrics(getFont());
            return new Dimension(600, 10 + 5 * metrics.getHeight());
        }
    }
}
