package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.mpc.FindOrb;
import eu.startales.spacepixels.mpc.MpcItfCatalog;
import eu.startales.spacepixels.mpc.RecoveryEphemeris;
import javax.swing.*;
import java.awt.*;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;

/** Modal, copyable observing plan for a snapshot of the selected object's orbit and identification evidence. */
final class RecoveryPlanner {
    private RecoveryPlanner() { }

    /** Opens on the EDT with the first pointing one day after the latest observation used for the plan. */
    static void open(Component owner, String id, FindOrb.Orbit orbit, List<FindOrb.Orbit> samples,
                     int nights, long lastTime, ObservingSite site, MpcItfCatalog.FindingMatches itf, Instant snapshot,
                     java.util.function.Consumer<String> savePlan) {
        JOptionPane.showMessageDialog(owner, panel(id, orbit, samples, nights, lastTime, site, itf, snapshot, savePlan),
                "Plan recovery · " + id, JOptionPane.PLAIN_MESSAGE);
    }

    /** Builds the plan controls for the captured fit and updates the copyable pointings on UTC edits. */
    static JPanel panel(String id, FindOrb.Orbit orbit, List<FindOrb.Orbit> samples, int nights, long lastTime,
                        ObservingSite site, MpcItfCatalog.FindingMatches itf, Instant snapshot,
                        java.util.function.Consumer<String> savePlan) {
        JTextField start = new JTextField(Instant.ofEpochMilli(lastTime).plus(1, ChronoUnit.DAYS)
                .truncatedTo(ChronoUnit.SECONDS).toString(), 23);
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT));
        controls.add(new JLabel("Start UTC"));
        controls.add(start);
        JButton calculate = new JButton("Update plan");
        controls.add(calculate);
        JButton save = new JButton("Save plan…");
        controls.add(save);
        JTextArea output = new JTextArea(17, 86);
        output.setEditable(false);
        output.setFont(new Font(Font.MONOSPACED, Font.PLAIN, output.getFont().getSize()));
        Runnable refresh = () -> {
            try {
                save.setEnabled(false);
                Instant time = Instant.parse(start.getText().trim());
                StringBuilder s = new StringBuilder(id).append("  ·  ").append(nights).append(" fitted night(s)  ·  ")
                        .append(site == null ? "Geocentric (observing site unavailable)" : "Report observing site: " + site.source())
                        .append("\nLatest observation: ").append(Instant.ofEpochMilli(lastTime))
                        .append("\n\nUTC                    RA J2000°  Dec J2000°   ″/min    PA°    Alt°   Sample radius\n");
                for (int i = 0; i < 3; i++) {
                    Instant utc = time.plusSeconds(i * 1800L);
                    utc.toEpochMilli();
                    var p = RecoveryEphemeris.predict(orbit, samples, utc, site);
                    if (p == null) {
                        s.append(utc).append("  Orbit cannot be propagated.\n");
                        continue;
                    }
                    String radius = p.radius() == null ? "unavailable" : String.format(Locale.ROOT,
                            "%.2f′ (%d/%d samples)", p.radius(), p.usableSamples(), samples.size());
                    s.append(String.format(Locale.ROOT, "%-21s %10.5f %10.5f %7.2f %6.1f %7s   %s%n",
                            utc, p.direction().ra(), p.direction().dec(), p.motion(), p.pa(),
                            p.altitude() == null ? "—" : String.format(Locale.ROOT, "%.1f", p.altitude()), radius));
                }
                s.append("\nUse for short-term recovery. Two-body predictions can diverge near a close encounter.\n")
                        .append("The radius encloses the displayed fit samples around the nominal pointing.\n")
                        .append("A short arc can leave plausible positions beyond this radius.\n\nMPC ITF: ");
                if (itf == null) {
                    s.append("No check available for this object. Use Check MPC ITF… in Identify.");
                } else {
                    s.append("snapshot ").append(snapshot == null ? "(undated)" : snapshot.toString());
                    if (!itf.hasSameNight() && !itf.hasNearbyNights()) s.append(" · no candidates in the search window");
                    for (var m : itf.sameNight()) s.append("\nSame night · ").append(MpcItfCatalog.describeMatch(m));
                    for (var m : itf.nearbyNights()) s.append("\nNearby night · ").append(MpcItfCatalog.describeMatch(m));
                }
                s.append("\nITF candidates are leads. Only your selected and linked observations enter this fit.");
                output.setText(s.toString());
                save.setEnabled(true);
            } catch (java.time.DateTimeException | ArithmeticException invalid) {
                output.setText("Enter a UTC instant such as 2026-11-30T21:30:00Z.");
            }
            output.setCaretPosition(0);
        };
        calculate.addActionListener(e -> refresh.run());
        save.addActionListener(e -> {
            refresh.run();
            if (save.isEnabled()) savePlan.accept(output.getText());
        });
        start.addActionListener(e -> refresh.run());
        JPanel panel = new JPanel(new BorderLayout());
        panel.add(controls, BorderLayout.NORTH);
        panel.add(new JScrollPane(output), BorderLayout.CENTER);
        refresh.run();
        return panel;
    }
}
