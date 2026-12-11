package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.fits.WcsCoordinateTransformer;
import eu.startales.spacepixels.mpc.FindOrb;
import eu.startales.spacepixels.mpc.MpcItfCatalog;
import eu.startales.spacepixels.mpc.RecoveryEphemeris;
import javax.swing.*;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The Follow-up planner's Plan table tab: a copyable observing plan for a snapshot of the selected object's fitted orbit, recovery ensemble, camera FOV,
 * observing constraints and MPC ITF evidence.
 */
final class RecoveryPlanner {
    private static final double ASSUMED_FWHM_ARCSEC = 2.5;
    private static final double MIN_DARK_ALTITUDE_DEG = 15.0;

    /** Session sensor geometry and seeing used for FOV mosaic planning and untrailed exposure guidance. */
    record CameraContext(double fovWidthArcmin, double fovHeightArcmin, double fwhmArcsec) {
        boolean hasFov() {
            return Double.isFinite(fovWidthArcmin) && fovWidthArcmin > 0
                    && Double.isFinite(fovHeightArcmin) && fovHeightArcmin > 0;
        }

        double narrowSideArcmin() {
            return Math.min(fovWidthArcmin, fovHeightArcmin);
        }

        boolean hasFwhm() {
            return Double.isFinite(fwhmArcsec) && fwhmArcsec > 0;
        }
    }

    private RecoveryPlanner() { }

    /** Builds the plan controls without camera FOV/seeing context (convenience for callers and tests). */
    static JPanel panel(String id, FindOrb.Orbit orbit, List<FindOrb.Orbit> samples, int nights, long lastTime,
                        ObservingSite site, MpcItfCatalog.FindingMatches itf, Instant snapshot,
                        java.util.function.Consumer<String> savePlan) {
        return panel(id, orbit, samples, nights, lastTime, site, itf, snapshot, null, savePlan);
    }

    /** Builds the plan controls for the captured fit and updates the copyable pointings on UTC/cadence edits. */
    static JPanel panel(String id, FindOrb.Orbit orbit, List<FindOrb.Orbit> samples, int nights, long lastTime,
                        ObservingSite site, MpcItfCatalog.FindingMatches itf, Instant snapshot,
                        CameraContext camera, java.util.function.Consumer<String> savePlan) {
        return panel(id, orbit, samples, nights, lastTime, site, itf, snapshot, camera, null, savePlan);
    }

    /**
     * {@link #panel(String, FindOrb.Orbit, List, int, long, ObservingSite, MpcItfCatalog.FindingMatches, Instant,
     * CameraContext, java.util.function.Consumer)} starting at {@code startUtc}, or one day after the latest
     * observation when it is null.
     */
    static PlanPanel panel(String id, FindOrb.Orbit orbit, List<FindOrb.Orbit> samples, int nights, long lastTime,
                        ObservingSite site, MpcItfCatalog.FindingMatches itf, Instant snapshot,
                        CameraContext camera, Instant startUtc, java.util.function.Consumer<String> savePlan) {
        Instant referenceUtc = Instant.ofEpochMilli(lastTime);
        JTextField start = new JTextField((startUtc != null ? startUtc : referenceUtc.plus(1, ChronoUnit.DAYS))
                .truncatedTo(ChronoUnit.SECONDS).toString(), 22);
        JComboBox<Integer> stepMinutes = new JComboBox<>(new Integer[]{15, 30, 60});
        stepMinutes.setSelectedItem(30);
        JComboBox<Integer> rowCount = new JComboBox<>(new Integer[]{3, 6, 12});
        rowCount.setSelectedItem(3);
        JButton nextDark = new JButton("Next dark");
        nextDark.setEnabled(site != null);
        nextDark.setToolTipText(site == null
                ? "Requires an observing site (FITS headers or Astrometry Config) to compute twilight and target altitude"
                : "Find the next astronomical dark window (Sun ≤ −18°, target ≥ 15° altitude) from the entered UTC");
        JButton calculate = new JButton("Update plan");
        JButton copy = new JButton("Copy plan");
        JButton save = new JButton("Save plan…");
        JButton export = new JButton("Export…");
        if (savePlan == null) {
            save.setVisible(false);
            save.setEnabled(false);
        }

        JPanel controls = new WrappingControlsPanel(UiStyle.space(6), UiStyle.space(4));
        controls.add(new JLabel("Start UTC"));
        controls.add(start);
        controls.add(new JLabel("Step (min)"));
        controls.add(stepMinutes);
        controls.add(new JLabel("Rows"));
        controls.add(rowCount);
        controls.add(nextDark);
        controls.add(calculate);
        controls.add(copy);
        controls.add(save);
        controls.add(export);

        JTextArea output = new JTextArea(24, 126);
        output.setEditable(false);
        output.setFont(new Font(Font.MONOSPACED, Font.PLAIN, output.getFont().getSize()));

        List<RecoveryPlanExport.Row> rows = new ArrayList<>();
        Runnable refresh = () -> {
            try {
                save.setEnabled(false);
                copy.setEnabled(false);
                export.setEnabled(false);
                rows.clear();
                Instant time = Instant.parse(start.getText().trim());
                int step = (Integer) stepMinutes.getSelectedItem();
                int count = (Integer) rowCount.getSelectedItem();
                rows.addAll(predictRows(orbit, samples, referenceUtc, time, step, count, site));
                String planText = buildPlanText(id, nights, referenceUtc, site, itf, snapshot, camera, rows,
                        samples == null ? 0 : samples.size());
                output.setText(planText);
                save.setEnabled(savePlan != null);
                copy.setEnabled(true);
                export.setEnabled(rows.stream().anyMatch(row -> row.point() != null));
            } catch (java.time.DateTimeException | ArithmeticException invalid) {
                output.setText("Enter a UTC instant such as 2026-11-30T21:30:00Z.");
            }
            output.setCaretPosition(0);
        };

        nextDark.addActionListener(e -> {
            if (site == null) return;
            Instant searchBase;
            try {
                searchBase = Instant.parse(start.getText().trim());
            } catch (java.time.DateTimeException ignored) {
                searchBase = referenceUtc.plus(12, ChronoUnit.HOURS);
            }
            Instant dark = RecoveryEphemeris.nextDarkWindow(orbit, searchBase, site, MIN_DARK_ALTITUDE_DEG);
            if (dark == null) {
                output.setText("No dark window found within 36 hours of " + searchBase
                        + " with target altitude ≥ " + (int) MIN_DARK_ALTITUDE_DEG + "°.");
                save.setEnabled(false);
                copy.setEnabled(false);
                export.setEnabled(false);
                return;
            }
            start.setText(dark.truncatedTo(ChronoUnit.SECONDS).toString());
            refresh.run();
        });
        calculate.addActionListener(e -> refresh.run());
        stepMinutes.addActionListener(e -> refresh.run());
        rowCount.addActionListener(e -> refresh.run());
        copy.addActionListener(e -> {
            refresh.run();
            if (!copy.isEnabled()) return;
            try {
                Toolkit.getDefaultToolkit().getSystemClipboard()
                        .setContents(new StringSelection(output.getText()), null);
                copy.setText("Copied");
                Timer reset = new Timer(1500, ev -> copy.setText("Copy plan"));
                reset.setRepeats(false);
                reset.start();
            } catch (HeadlessException | IllegalStateException ignored) {
                // Clipboard unavailable in headless/restricted environment.
            }
        });
        save.addActionListener(e -> {
            if (savePlan == null) return;
            refresh.run();
            if (save.isEnabled()) savePlan.accept(output.getText());
        });
        export.addActionListener(e -> {
            refresh.run();
            if (export.isEnabled()) RecoveryPlanExportDialog.show(output, id, site, camera, List.copyOf(rows));
        });
        start.addActionListener(e -> refresh.run());

        PlanPanel panel = new PlanPanel(start, refresh);
        panel.add(controls, BorderLayout.NORTH);
        panel.add(new JScrollPane(output), BorderLayout.CENTER);
        refresh.run();
        return panel;
    }

    /** The plan's panel; its start can be moved without rebuilding it, so the chosen step and rows stay. */
    static final class PlanPanel extends JPanel {
        private final JTextField start;
        private final Runnable refresh;

        private PlanPanel(JTextField start, Runnable refresh) {
            super(new BorderLayout());
            this.start = start;
            this.refresh = refresh;
        }

        /** Starts the plan at another time and recomputes it. */
        void startAt(Instant time) {
            String text = time.truncatedTo(ChronoUnit.SECONDS).toString();
            if (text.equals(start.getText().trim())) return;
            start.setText(text);
            refresh.run();
        }
    }

    /** Formats the complete monospaced recovery pointing plan, FOV mosaic, exposure guide, and ITF notes. */
    static String buildPlanText(String id, FindOrb.Orbit orbit, List<FindOrb.Orbit> samples, int nights,
                                Instant referenceUtc, Instant startUtc, int stepMinutes, int rowCount,
                                ObservingSite site, MpcItfCatalog.FindingMatches itf, Instant snapshot,
                                CameraContext camera) {
        return buildPlanText(id, nights, referenceUtc, site, itf, snapshot, camera,
                predictRows(orbit, samples, referenceUtc, startUtc, stepMinutes, rowCount, site),
                samples == null ? 0 : samples.size());
    }

    /** Computes the same timestamped predictions for the displayed plan and its exports. */
    private static List<RecoveryPlanExport.Row> predictRows(FindOrb.Orbit orbit, List<FindOrb.Orbit> samples,
            Instant referenceUtc, Instant startUtc, int stepMinutes, int rowCount, ObservingSite site) {
        List<RecoveryPlanExport.Row> rows = new ArrayList<>(rowCount);
        for (int i = 0; i < rowCount; i++) {
            Instant utc = startUtc.plusSeconds(i * stepMinutes * 60L);
            utc.toEpochMilli();
            rows.add(new RecoveryPlanExport.Row(utc, RecoveryEphemeris.predict(orbit, samples, utc, site, referenceUtc)));
        }
        return rows;
    }

    /** Renders the predictions and supporting guidance for the text plan. */
    private static String buildPlanText(String id, int nights, Instant referenceUtc, ObservingSite site,
            MpcItfCatalog.FindingMatches itf, Instant snapshot, CameraContext camera,
            List<RecoveryPlanExport.Row> rows, int sampleTotal) {
        StringBuilder s = new StringBuilder(id).append("  ·  ").append(nights).append(" fitted night(s)  ·  ")
                .append(site == null ? "Geocentric (observing site unavailable)" : "Report observing site: " + site.source())
                .append("\nLatest observation: ").append(referenceUtc);
        if (camera != null && camera.hasFov()) {
            s.append(String.format(Locale.ROOT, "  ·  Camera FOV: %.1f′ × %.1f′",
                    camera.fovWidthArcmin(), camera.fovHeightArcmin()));
            if (camera.hasFwhm()) {
                s.append(String.format(Locale.ROOT, "  ·  FWHM: %.2f″", camera.fwhmArcsec()));
            }
        }
        s.append("\n\nUTC                   RA J2000    Dec J2000      RA°        Dec°     ″/min  PA°    Alt/Az      Sun    Moon        ΔV      LOV 3σ (±a′×±b′ @ PA)\n");

        RecoveryEphemeris.Point firstPoint = null;
        Instant firstUtc = null;
        for (var row : rows) {
            Instant utc = row.utc();
            var p = row.point();
            if (p == null) {
                s.append(utc).append("  Orbit cannot be propagated.\n");
                continue;
            }
            if (firstPoint == null) {
                firstPoint = p;
                firstUtc = utc;
            }
            String raHms = WcsCoordinateTransformer.formatRa(p.direction().ra());
            String decDms = WcsCoordinateTransformer.formatDec(p.direction().dec());
            String altAz = p.altitude() == null ? "—"
                    : String.format(Locale.ROOT, "%+3.0f°/%03.0f°", p.altitude(), p.azimuth());
            String sunText = RecoveryEphemeris.twilightLabel(p.sunAltitude());
            String moonText = String.format(Locale.ROOT, "%3.0f° (%2.0f%%)",
                    p.moonSeparationDeg(), p.moonIlluminationPercent());
            String magText = formatMag(p);
            String lovText = formatLov(p, sampleTotal);
            s.append(String.format(Locale.ROOT,
                    "%-21s %-11s %-12s %9.5f %+9.5f %6.2f %5.1f  %-10s %-5s  %-10s  %-7s %s%n",
                    utc, raHms, decDms, p.direction().ra(), p.direction().dec(), p.motion(), p.pa(),
                    altAz, sunText, moonText, magText, lovText));
        }

        if (firstPoint != null) {
            appendExposureGuide(s, firstPoint, camera);
            appendMosaicSection(s, firstPoint, firstUtc, camera);
        }

        s.append("\nN-body propagation includes Venus, Earth–Moon, Mars, Jupiter and Saturn plus light travel time.\n")
                .append("ΔV is the predicted brightness change relative to the latest observation (positive = fainter, H–G model G = 0.15).\n")
                .append("LOV 3σ encloses the fitted orbit uncertainty ensemble along its major and minor sky axes.\n")
                .append("A short single-night arc can still leave plausible positions beyond this envelope.\n\nMPC ITF: ");
        if (itf == null) {
            s.append("No check available for this object. Use Check MPC ITF… in Identify.");
        } else {
            s.append("snapshot ").append(snapshot == null ? "(undated)" : snapshot.toString());
            if (!itf.hasSameNight() && !itf.hasNearbyNights()) s.append(" · no candidates in the search window");
            for (var m : itf.sameNight()) s.append("\nSame night · ").append(MpcItfCatalog.describeMatch(m));
            for (var m : itf.nearbyNights()) s.append("\nNearby night · ").append(MpcItfCatalog.describeMatch(m));
        }
        s.append("\nITF candidates are leads. Only your selected and linked observations enter this fit.");
        return s.toString();
    }

    private static String formatMag(RecoveryEphemeris.Point p) {
        if (p.predictedMagnitude() != null && Double.isFinite(p.predictedMagnitude())) {
            return String.format(Locale.ROOT, "V%.1f", p.predictedMagnitude());
        }
        if (p.deltaMagnitude() != null && Double.isFinite(p.deltaMagnitude())) {
            return String.format(Locale.ROOT, "%+.2f", p.deltaMagnitude());
        }
        return "—";
    }

    private static String formatLov(RecoveryEphemeris.Point p, int sampleTotal) {
        var e = p.ellipse();
        if (e == null) return "unavailable";
        return String.format(Locale.ROOT, "±%.2f′×±%.2f′ @ %03.0f° (%d/%d)",
                e.semiMajorArcmin(), e.semiMinorArcmin(), e.paDegrees(), p.usableSamples(), sampleTotal);
    }

    private static void appendExposureGuide(StringBuilder s, RecoveryEphemeris.Point p, CameraContext camera) {
        double rate = p.motion();
        if (!(rate > 1e-4) || !Double.isFinite(rate)) return;
        boolean measured = camera != null && camera.hasFwhm();
        double fwhm = measured ? camera.fwhmArcsec() : ASSUMED_FWHM_ARCSEC;
        double pointSec = (1.5 * fwhm / rate) * 60.0;
        double trailMinSec = (2.0 * fwhm / rate) * 60.0;
        double trailMaxSec = (6.0 * fwhm / rate) * 60.0;
        s.append(String.format(Locale.ROOT,
                "%nExposure guide (at %.2f″/min, %.1f″ %s FWHM): ≤ %.0f s to stay point-like (≤ 1.5 FWHM); %.0f–%.0f s for short-trail search (2–6 FWHM).%n",
                rate, fwhm, measured ? "measured" : "assumed", pointSec, trailMinSec, trailMaxSec));
    }

    private static void appendMosaicSection(StringBuilder s, RecoveryEphemeris.Point p, Instant utc, CameraContext camera) {
        if (camera == null || !camera.hasFov() || p.ellipse() == null) return;
        var e = p.ellipse();
        var plan = RecoveryEphemeris.mosaicPlan(p.direction(), e, camera.narrowSideArcmin());
        if (plan == null) return;
        if (plan.singleFrame()) {
            s.append(String.format(Locale.ROOT,
                    "FOV check (%s): 3σ LOV (±%.2f′×±%.2f′ @ PA %.0f°) fits in 1 frame (camera %.1f′ × %.1f′).%n",
                    utc, e.semiMajorArcmin(), e.semiMinorArcmin(), e.paDegrees(),
                    camera.fovWidthArcmin(), camera.fovHeightArcmin()));
            return;
        }
        s.append(String.format(Locale.ROOT,
                "FOV check (%s): 3σ LOV spans %.1f′ along PA %.0f° → needs ~%d panel(s) at %.1f′ step (20%% overlap, camera %.1f′ × %.1f′):%n",
                utc, 2.0 * e.semiMajorArcmin(), e.paDegrees(), plan.totalPanels(), plan.stepArcmin(),
                camera.fovWidthArcmin(), camera.fovHeightArcmin()));
        for (var panel : plan.panels()) {
            s.append(String.format(Locale.ROOT, "  %-8s (%+6.1f′)  %-11s %-12s   %9.5f %+9.5f%n",
                    panel.label(), panel.offsetArcmin(),
                    WcsCoordinateTransformer.formatRa(panel.direction().ra()),
                    WcsCoordinateTransformer.formatDec(panel.direction().dec()),
                    panel.direction().ra(), panel.direction().dec()));
        }
        if (plan.totalPanels() > plan.panels().size()) {
            s.append(String.format(Locale.ROOT, "  (%d outer LOV panels omitted; step every %.1f′ along PA %.0f° / %.0f°)%n",
                    plan.totalPanels() - plan.panels().size(), plan.stepArcmin(),
                    e.paDegrees(), (e.paDegrees() + 180.0) % 360.0));
        }
    }
}
