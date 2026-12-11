package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.fits.ObservingSite;
import eu.startales.spacepixels.util.StagedFile;

import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.Component;
import java.awt.GridLayout;
import java.io.File;
import java.nio.file.Files;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;

/** Lets the observer select an export format, time and destination, then writes the snapshot off the EDT. */
final class RecoveryPlanExportDialog {
    /** A format offered by the planner, with its normal file extension and time selection requirement. */
    private enum Format {
        CSV("Ephemeris CSV", "csv", false),
        DS9("DS9 regions", "reg", true),
        VOTABLE("VOTable", "vot", false),
        POINTINGS("N.I.N.A. / APT pointings (Telescopius CSV)", "csv", true);

        private final String label;
        private final String extension;
        private final boolean singleTime;

        Format(String label, String extension, boolean singleTime) {
            this.label = label;
            this.extension = extension;
            this.singleTime = singleTime;
        }

        @Override public String toString() { return label; }
    }

    private RecoveryPlanExportDialog() { }

    /** Shows export options and saves the predictions captured when the dialog opened. */
    static void show(Component parent, String id, ObservingSite site, RecoveryPlanner.CameraContext camera,
                     List<RecoveryPlanExport.Row> rows, Instant selectedUtc) {
        var usable = rows.stream().filter(row -> row.point() != null).toList();
        JComboBox<Format> formats = new JComboBox<>(Format.values());
        JComboBox<Instant> times = new JComboBox<>(usable.stream().map(RecoveryPlanExport.Row::utc)
                .toArray(Instant[]::new));
        int selectedIndex = usable.stream().map(RecoveryPlanExport.Row::utc).toList().indexOf(selectedUtc);
        if (selectedIndex >= 0) times.setSelectedIndex(selectedIndex);
        JLabel note = new JLabel();
        Runnable describe = () -> {
            Format format = (Format) formats.getSelectedItem();
            times.setEnabled(format.singleTime);
            if (format.singleTime) {
                var row = usable.get(times.getSelectedIndex());
                note.setText(RecoveryPlanExport.pointingCount(row, camera) + " pointing(s) · " + row.utc()
                        + (format == Format.POINTINGS ? " · Fixed sky positions, angle 0°" : ""));
            } else {
                note.setText(rows.size() + " rows · " + rows.getFirst().utc() + " to " + rows.getLast().utc());
            }
        };
        formats.addActionListener(event -> describe.run());
        times.addActionListener(event -> describe.run());
        describe.run();
        JPanel options = new JPanel(new GridLayout(0, 1, 0, 4));
        options.add(new JLabel("Format"));
        options.add(formats);
        options.add(new JLabel("Pointing UTC"));
        options.add(times);
        options.add(note);
        if (JOptionPane.showConfirmDialog(parent, options, "Export follow-up plan",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return;

        Format format = (Format) formats.getSelectedItem();
        var row = usable.get(times.getSelectedIndex());
        String base = id.replaceAll("[^a-zA-Z0-9._-]", "_") + "_"
                + (format.singleTime ? row.utc().toString().replace(':', '-') : "ephemeris")
                + (format == Format.POINTINGS ? "_pointings" : "");
        JFileChooser chooser = WindowSizing.fileChooser(null);
        chooser.setFileFilter(new FileNameExtensionFilter(format.label, format.extension));
        chooser.setSelectedFile(new File(base + "." + format.extension));
        if (chooser.showSaveDialog(parent) != JFileChooser.APPROVE_OPTION) return;
        File selected = chooser.getSelectedFile();
        String suffix = "." + format.extension;
        File target = selected.getName().toLowerCase(Locale.ROOT).endsWith(suffix)
                ? selected : new File(selected.getParentFile(), selected.getName() + suffix);
        if (Files.exists(target.toPath()) && JOptionPane.showConfirmDialog(parent,
                "Replace " + target.getName() + "?", "Export follow-up plan",
                JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.YES_OPTION) return;

        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws Exception {
                String contents = switch (format) {
                    case CSV -> RecoveryPlanExport.csv(id, site, rows);
                    case DS9 -> RecoveryPlanExport.regions(id, site, row, camera);
                    case VOTABLE -> RecoveryPlanExport.votable(id, site, rows);
                    case POINTINGS -> RecoveryPlanExport.pointings(id, row, camera);
                };
                StagedFile.write(target, path -> Files.writeString(path, contents));
                return null;
            }

            @Override
            protected void done() {
                try {
                    get();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException failed) {
                    JOptionPane.showMessageDialog(parent, failed.getCause().getMessage(),
                            "Could not export follow-up plan", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }
}
