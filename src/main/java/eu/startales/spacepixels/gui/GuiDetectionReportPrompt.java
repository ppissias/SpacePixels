package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.detection.DetectionSummary;
import eu.startales.spacepixels.fits.FrameCalibrationInspector;
import eu.startales.spacepixels.report.ReportInclusion;
import eu.startales.spacepixels.report.FindingCategory;
import io.github.ppissias.jtransient.config.DetectionConfig;

import javax.swing.*;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.function.ToIntFunction;
import java.util.logging.Level;
import java.util.logging.Logger;

import static eu.startales.spacepixels.detection.DetectionSummary.offerInReport;

/** Desktop-only report confirmation; workers receive callbacks rather than depending on Swing. */
public final class GuiDetectionReportPrompt {
    private static final Logger LOGGER = Logger.getLogger(GuiDetectionReportPrompt.class.getName());
    private final ToIntFunction<JComponent> confirmation;
    private final ToIntFunction<JComponent> preFlightConfirmation;
    /** The report settings' per-category card limit (zero for none), the start of the anomaly-card choice. */
    private int settingsCardLimit;

    /** Attaches modal report questions to the initiating window; the report settings limit cards to {@code settingsCardLimit} (zero: no limit). */
    public GuiDetectionReportPrompt(Component parent, int settingsCardLimit) {
        this(parent);
        this.settingsCardLimit = Math.max(0, settingsCardLimit);
    }

    /** Attaches modal report questions to the initiating window. */
    public GuiDetectionReportPrompt(Component parent) {
        this(panel -> JOptionPane.showConfirmDialog(parent, panel, "Detection summary",
                JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE),
                panel -> {
                    String[] options = {"Cancel Detection (Recommended)", "Proceed Anyway"};
                    return JOptionPane.showOptionDialog(parent, panel, "Pre-Detection Warning",
                            JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, options, options[0]);
                });
    }

    /** Supplies the modal answer separately so EDT dispatch and choices can be tested without a window. */
    GuiDetectionReportPrompt(ToIntFunction<JComponent> confirmation) {
        this(confirmation, panel -> 0);
    }

    /** Supplies report and quality answers separately; quality option zero or dismissal declines the run. */
    GuiDetectionReportPrompt(ToIntFunction<JComponent> confirmation, ToIntFunction<JComponent> preFlightConfirmation) {
        this.confirmation = java.util.Objects.requireNonNull(confirmation);
        this.preFlightConfirmation = java.util.Objects.requireNonNull(preFlightConfirmation);
    }

    /**
     * Confirms counts above the limit on the EDT and applies accepted report-only choices.
     * Declines on dismissal, interruption or a dialog failure; counts at the limit proceed without UI.
     */
    public boolean confirm(DetectionSummary summary, boolean plateSolved,
                           int limit, String heading, DetectionConfig config) {
        if (Thread.currentThread().isInterrupted()) return false;
        if (summary.totalDetections <= limit) return true;
        FutureTask<ReportInclusion> question = new FutureTask<>(() -> {
            ReportChoice choice = warningPanel(summary, plateSolved, heading, config);
            return confirmation.applyAsInt(choice.panel) == JOptionPane.YES_OPTION ? choice.inclusion() : null;
        });
        if (SwingUtilities.isEventDispatchThread()) question.run(); else SwingUtilities.invokeLater(question);
        try {
            ReportInclusion inclusion = question.get();
            if (inclusion == null) return false;
            summary.includeInReport(inclusion);
            return true;
        } catch (InterruptedException interrupted) {
            question.cancel(false);
            Thread.currentThread().interrupt();
            return false;
        } catch (ExecutionException failure) {
            LOGGER.log(Level.WARNING, "Could not ask whether to generate the report.", failure.getCause());
            return false;
        }
    }

    /**
     * Confirms dataset quality warnings on the EDT before detection begins.
     * Offers Cancel Detection (recommended) and Proceed Anyway.
     */
    public boolean confirmPreFlight(FrameCalibrationInspector.InspectionResult inspection) {
        if (Thread.currentThread().isInterrupted()) return false;
        if (inspection == null || !inspection.hasWarning()) return true;
        return confirmPreFlightMessage(() -> new JLabel(inspection.warningDialogText()));
    }

    /** Confirms a Windows report-path warning on the EDT; an absent warning needs no decision. */
    public boolean confirmReportPath(String warning) {
        if (Thread.currentThread().isInterrupted()) return false;
        if (warning == null || warning.isBlank()) return true;
        return confirmPreFlightMessage(() -> wrapped(warning));
    }

    /** Dispatches a pre-run decision to the EDT and declines on dismissal, interruption or failure. */
    private boolean confirmPreFlightMessage(java.util.function.Supplier<JComponent> message) {
        FutureTask<Boolean> question = new FutureTask<>(() -> {
            JPanel panel = new JPanel(new java.awt.BorderLayout());
            panel.add(message.get());
            return preFlightConfirmation.applyAsInt(panel) == 1;
        });
        if (SwingUtilities.isEventDispatchThread()) question.run(); else SwingUtilities.invokeLater(question);
        try {
            return question.get();
        } catch (InterruptedException interrupted) {
            question.cancel(false);
            Thread.currentThread().interrupt();
            return false;
        } catch (ExecutionException failure) {
            LOGGER.log(Level.WARNING, "Pre-flight confirmation failed; declining detection.", failure.getCause());
            return false;
        }
    }

    /** Builds the existing report choices on the EDT without changing detection settings. */
    ReportChoice warningPanel(DetectionSummary summary, boolean plateSolved, String heading, DetectionConfig config) {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setOpaque(false);
        panel.setBorder(BorderFactory.createEmptyBorder(2, 2, 2, 4));

        String title = (heading == null || heading.isBlank() ? "" : heading + " — ")
                + "This run found " + summary.totalDetections + " detections.";
        panel.add(aligned(label(title, true)));
        panel.add(Box.createVerticalStrut(10));

        JPanel grid = new JPanel(new GridBagLayout());
        grid.setOpaque(false);
        grid.setAlignmentX(Component.LEFT_ALIGNMENT);
        boolean anomaliesOn = FindingCategory.ANOMALY.computed(config, summary);
        boolean slowMoversOn = FindingCategory.SLOW_MOVER.computed(config, summary);
        boolean localRescueOn = FindingCategory.LOCAL_RESCUE.computed(config, summary);
        boolean localActivityOn = FindingCategory.LOCAL_ACTIVITY.computed(config, summary);
        boolean commonMotionOn = FindingCategory.COMMON_MOTION.computed(config, summary);
        boolean cameraFixedOn = FindingCategory.CAMERA_FIXED.computed(config, summary);
        boolean variableStarsOn = FindingCategory.VARIABLE_STAR.computed(config, summary);
        OptionalRow[] rows = {
                OptionalRow.category(FindingCategory.MOVING_TARGET, config, summary),
                OptionalRow.category(FindingCategory.STREAK_TRACK, config, summary),
                OptionalRow.category(FindingCategory.SINGLE_STREAK, config, summary),
                OptionalRow.category(FindingCategory.ANOMALY, config, summary),
                OptionalRow.category(FindingCategory.SLOW_MOVER, config, summary),
                OptionalRow.category(FindingCategory.LOCAL_RESCUE, config, summary),
                OptionalRow.category(FindingCategory.LOCAL_ACTIVITY, config, summary),
                OptionalRow.category(FindingCategory.COMMON_MOTION, config, summary),
                OptionalRow.category(FindingCategory.CAMERA_FIXED, config, summary),
                OptionalRow.category(FindingCategory.FAINT_MOVER, config, summary),
                OptionalRow.category(FindingCategory.TRAILED_FAINT_MOVER, config, summary)
        };
        JCheckBox anomaliesBox = null;
        JCheckBox slowMoversBox = null;
        JCheckBox localRescueBox = null;
        JCheckBox localActivityBox = null;
        JCheckBox commonMotionBox = null;
        JCheckBox cameraFixedBox = null;
        JCheckBox faintMoversBox = null;
        JCheckBox trailedFaintMoversBox = null;
        JCheckBox[] boxes = new JCheckBox[rows.length];
        if (offerInReport(anomaliesOn, summary.anomalies)) {
            anomaliesBox = includeBox();
            boxes[3] = anomaliesBox;
        }
        if (offerInReport(slowMoversOn, summary.slowMoverCandidates)) {
            slowMoversBox = includeBox();
            boxes[4] = slowMoversBox;
        }
        if (offerInReport(localRescueOn, summary.localRescueCandidates)) {
            localRescueBox = includeBox();
            boxes[5] = localRescueBox;
        }
        if (offerInReport(localActivityOn, summary.localActivityClusters)) {
            localActivityBox = includeBox();
            boxes[6] = localActivityBox;
        }
        if (offerInReport(commonMotionOn, summary.commonMotionGroups)) {
            commonMotionBox = includeBox();
            boxes[7] = commonMotionBox;
        }
        if (offerInReport(cameraFixedOn, summary.cameraFixedGroups)) {
            cameraFixedBox = includeBox();
            boxes[8] = cameraFixedBox;
        }
        if (offerInReport(FindingCategory.FAINT_MOVER.computed(config, summary), summary.faintMoverCandidates)) {
            faintMoversBox = includeBox();
            boxes[9] = faintMoversBox;
        }
        if (offerInReport(FindingCategory.TRAILED_FAINT_MOVER.computed(config, summary), summary.trailedFaintMoverCandidates)) {
            trailedFaintMoversBox = includeBox();
            boxes[10] = trailedFaintMoversBox;
        }
        JCheckBox variableStarsBox = offerInReport(variableStarsOn, 1) ? includeBox() : null;
        JSpinner anomalyCards = anomaliesBox == null ? null : anomalyCardSpinner(summary.anomalies, settingsCardLimit);
        JComponent anomalyCardChoice = null;
        if (anomalyCards != null) {
            JPanel cards = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 4, 0));
            cards.setOpaque(false);
            JLabel head = new JLabel("cards for the first");
            cards.add(head);
            cards.add(anomalyCards);
            JLabel tail = new JLabel(mosaicNote(summary.anomalies, ((Number) anomalyCards.getValue()).intValue()));
            cards.add(tail);
            anomalyCards.addChangeListener(event -> tail.setText(mosaicNote(summary.anomalies, ((Number) anomalyCards.getValue()).intValue())));
            String tip = "Anomalies are ordered with the most interesting first: integrated sigma weighted by the length "
                    + "of the footprint. Only the cards are limited; the report data and the viewers keep all "
                    + summary.anomalies + ".";
            cards.setToolTipText(tip);
            anomalyCards.setToolTipText(tip);
            JCheckBox box = anomaliesBox;
            box.addItemListener(event -> {
                anomalyCards.setEnabled(box.isSelected());
                head.setEnabled(box.isSelected());
                tail.setEnabled(box.isSelected());
            });
            anomalyCardChoice = cards;
        }

        GridBagConstraints name = new GridBagConstraints();
        name.gridx = 0;
        name.anchor = GridBagConstraints.WEST;
        name.insets = new Insets(2, 0, 2, 18);
        GridBagConstraints value = new GridBagConstraints();
        value.gridx = 1;
        value.anchor = GridBagConstraints.EAST;
        value.insets = new Insets(2, 0, 2, 8);
        GridBagConstraints choice = new GridBagConstraints();
        choice.gridx = 2;
        choice.anchor = GridBagConstraints.WEST;
        choice.insets = new Insets(2, 0, 2, 0);
        Color quiet = UiStyle.helpColor();
        JLabel included = label("", false);
        int row = 0;
        boolean anyChoice = false;
        for (int index = 0; index < rows.length; index++) {
            if (rows[index] == null) {
                continue;
            }
            name.gridy = row;
            value.gridy = row;
            choice.gridy = row;
            boolean zero = rows[index].count == 0;
            JLabel nameLabel = new JLabel(rows[index].label);
            JLabel valueLabel = new JLabel(rows[index].value);
            valueLabel.setFont(valueLabel.getFont().deriveFont(Font.BOLD));
            if (zero && quiet != null) {
                nameLabel.setForeground(quiet);
                valueLabel.setForeground(quiet);
            }
            grid.add(nameLabel, name);
            grid.add(valueLabel, value);
            if (boxes[index] != null) {
                grid.add(boxes[index], choice);
                anyChoice = true;
            }
            if (index == 3 && anomalyCardChoice != null) {
                GridBagConstraints cards = (GridBagConstraints) choice.clone();
                cards.gridx = 3;
                cards.insets = new Insets(2, 8, 2, 0);
                grid.add(anomalyCardChoice, cards);
            }
            row++;
        }
        if (variableStarsOn) {
            name.gridy = row;
            value.gridy = row;
            choice.gridy = row;
            grid.add(new JLabel(FindingCategory.VARIABLE_STAR.summaryLabel()), name);
            grid.add(new JLabel(photometryLine(summary)), value);
            if (variableStarsBox != null) {
                grid.add(variableStarsBox, choice);
                anyChoice = true;
            }
        }
        panel.add(grid);
        JCheckBox[] watched = {anomaliesBox, slowMoversBox, localRescueBox, localActivityBox, commonMotionBox, cameraFixedBox,
                faintMoversBox, trailedFaintMoversBox};
        Runnable refreshIncluded = () -> included.setText(includedLine(summary, watched));
        for (JCheckBox box : watched) {
            if (box != null) {
                box.addItemListener(event -> refreshIncluded.run());
            }
        }
        refreshIncluded.run();
        panel.add(Box.createVerticalStrut(8));
        panel.add(aligned(wrapped("Still unclassified, not counted above: " + summary.unclassifiedDetections
                + ". The inspector lists them.")));
        panel.add(Box.createVerticalStrut(6));
        panel.add(aligned(wrapped("Astrometry: " + (plateSolved
                ? "a plate-solved frame is available, so the report has sky coordinates and online identification."
                : "no plate-solved frame, so the report has no sky coordinates or identification."))));
        panel.add(Box.createVerticalStrut(8));
        panel.add(aligned(wrapped("Largest group: " + summary.largestGroup() + ". "
                + "Image crops, GIFs and the HTML report for this many objects take a long time and a lot of disk. "
                + "Many tracks or anomalies usually mean the Detection Sigma is too low and noise was linked.")));
        if (anyChoice) {
            panel.add(Box.createVerticalStrut(8));
            panel.add(aligned(wrapped("Uncheck a group to leave it out of this report. The detection settings stay as they are.")));
            panel.add(Box.createVerticalStrut(4));
            panel.add(aligned(included));
        }
        panel.add(Box.createVerticalStrut(10));
        panel.add(aligned(label("Generate the report?", true)));
        return new ReportChoice(panel, anomaliesBox, slowMoversBox, localRescueBox, localActivityBox, commonMotionBox,
                cameraFixedBox, variableStarsBox, faintMoversBox, trailedFaintMoversBox, anomalyCards);
    }

    /** What the report's anomaly mosaic will show, after the card count. */
    static String mosaicNote(int anomalies, int cards) {
        int tiles = eu.startales.spacepixels.report.AnomalyOrder.mosaicTiles(anomalies, cards);
        return tiles > 0 ? "· a mosaic shows the first " + tiles : "";
    }

    /**
     * The number of anomaly cards to draw, 0 to {@code anomalies}: it starts at the report settings' limit when that
     * is smaller, else at all of them.
     */
    static JSpinner anomalyCardSpinner(int anomalies, int settingsLimit) {
        int start = settingsLimit > 0 ? Math.min(settingsLimit, anomalies) : anomalies;
        JSpinner spinner = new JSpinner(new SpinnerNumberModel(start, 0, anomalies, 10));
        JSpinner.NumberEditor editor = new JSpinner.NumberEditor(spinner, "0");
        editor.getTextField().setColumns(Math.max(3, Integer.toString(anomalies).length()));
        spinner.setEditor(editor);
        return spinner;
    }

    /** Counts classified results still selected for export; photometry is reported separately. */
    private static String includedLine(DetectionSummary summary, JCheckBox[] boxes) {
        int included = FindingCategory.MOVING_TARGET.count(summary) + FindingCategory.STREAK_TRACK.count(summary)
                + FindingCategory.SINGLE_STREAK.count(summary);
        FindingCategory[] optional = {FindingCategory.ANOMALY, FindingCategory.SLOW_MOVER, FindingCategory.LOCAL_RESCUE,
                FindingCategory.LOCAL_ACTIVITY, FindingCategory.COMMON_MOTION, FindingCategory.CAMERA_FIXED, FindingCategory.FAINT_MOVER,
                FindingCategory.TRAILED_FAINT_MOVER};
        for (int index = 0; index < optional.length; index++) {
            if (boxes[index] == null || boxes[index].isSelected()) included += optional[index].count(summary);
        }
        return "The report will include " + included + " of these detections.";
    }

    /** Summarizes the run's photometry readiness and variable-star counts. */
    private static String photometryLine(DetectionSummary summary) {
        if ("NOT_READY".equals(summary.photometryVerdict)) {
            return "session not ready for photometry";
        }
        return summary.variableStarCandidates + " candidates, " + summary.possibleVariableStars + " possible";
    }

    /** Creates an initially included optional report group. */
    private static JCheckBox includeBox() {
        JCheckBox box = new JCheckBox("In report");
        box.setSelected(true);
        box.setOpaque(false);
        return box;
    }

    /** Creates a dialog label with optional emphasis. */
    private static JLabel label(String text, boolean bold) {
        JLabel result = new JLabel(text);
        if (bold) {
            result.setFont(result.getFont().deriveFont(Font.BOLD));
        }
        return result;
    }

    /** Wrapped plain text whose height is known before the dialog is shown. HTML labels report one line until they are on screen, and the option pane then clips the question and the buttons. */
    private static JComponent wrapped(String text) {
        JTextArea area = new JTextArea(text);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setEditable(false);
        area.setOpaque(false);
        area.setFocusable(false);
        area.setBorder(null);
        Font font = UIManager.getFont("Label.font");
        if (font != null) {
            area.setFont(font);
        }
        Color foreground = UIManager.getColor("Label.foreground");
        if (foreground != null) {
            area.setForeground(foreground);
        }
        int width = 640;
        int height = wrappedHeight(area.getFontMetrics(area.getFont()), text, width);
        area.setPreferredSize(new Dimension(width, height));
        area.setMaximumSize(new Dimension(Integer.MAX_VALUE, height));
        return area;
    }

    /** Line count for a word-wrapped label before the component is on screen. */
    private static int wrappedHeight(java.awt.FontMetrics metrics, String text, int width) {
        int height = 0;
        int lineHeight = metrics.getHeight();
        for (String paragraph : text.split("\n", -1)) {
            if (paragraph.isEmpty()) {
                height += lineHeight;
                continue;
            }
            int lineWidth = 0;
            int lines = 1;
            for (String word : paragraph.split(" ")) {
                int wordWidth = metrics.stringWidth(word + " ");
                if (lineWidth > 0 && lineWidth + wordWidth > width) {
                    lines++;
                    lineWidth = wordWidth;
                } else {
                    lineWidth += wordWidth;
                }
            }
            height += lines * lineHeight;
        }
        return height + metrics.getDescent();
    }

    /** Left-aligns one component in the summary's vertical layout. */
    private static JComponent aligned(JComponent component) {
        component.setAlignmentX(Component.LEFT_ALIGNMENT);
        return component;
    }

    /** One line of the warning. Null when that part of the detection was switched off. */
    private static final class OptionalRow {
        final String label;
        final String value;
        final int count;

        /** Stores one enabled result category and its measured count. */
        private OptionalRow(String label, String value, int count) {
            this.label = label;
            this.value = value;
            this.count = count;
        }

        /** Builds an enabled category row from the same count/label policy as the exported report. */
        static OptionalRow category(FindingCategory category, DetectionConfig config, DetectionSummary summary) {
            int count = category.count(summary);
            return category.computed(config, summary) ? new OptionalRow(category.summaryLabel(), Integer.toString(count), count) : null;
        }
    }

    /** The warning panel and the include boxes, read after the dialog closes. */
    static final class ReportChoice {
        final JComponent panel;
        final JCheckBox anomalies;
        final JCheckBox slowMovers;
        final JCheckBox localRescue;
        final JCheckBox localActivity;
        final JCheckBox commonMotion;
        final JCheckBox cameraFixed;
        final JCheckBox variableStars;
        final JCheckBox faintMovers;
        final JCheckBox trailedFaintMovers;
        /** How many anomaly cards to draw, or null when anomalies are not offered. */
        final JSpinner anomalyCards;

        /** Keeps the displayed controls until the user answers the dialog. */
        ReportChoice(JComponent panel, JCheckBox anomalies, JCheckBox slowMovers, JCheckBox localRescue,
                     JCheckBox localActivity, JCheckBox commonMotion, JCheckBox cameraFixed, JCheckBox variableStars, JCheckBox faintMovers,
                     JSpinner anomalyCards) {
            this(panel, anomalies, slowMovers, localRescue, localActivity, commonMotion, cameraFixed, variableStars, faintMovers,
                    null, anomalyCards);
        }

        /** As the other constructor, with the trailed faint movers' (FT#) box. */
        ReportChoice(JComponent panel, JCheckBox anomalies, JCheckBox slowMovers, JCheckBox localRescue,
                     JCheckBox localActivity, JCheckBox commonMotion, JCheckBox cameraFixed, JCheckBox variableStars, JCheckBox faintMovers,
                     JCheckBox trailedFaintMovers, JSpinner anomalyCards) {
            this.panel = panel;
            this.anomalies = anomalies;
            this.slowMovers = slowMovers;
            this.localRescue = localRescue;
            this.localActivity = localActivity;
            this.commonMotion = commonMotion;
            this.cameraFixed = cameraFixed;
            this.variableStars = variableStars;
            this.faintMovers = faintMovers;
            this.trailedFaintMovers = trailedFaintMovers;
            this.anomalyCards = anomalyCards;
        }

        /** Reads report-only choices; absent controls retain their default inclusion. */
        ReportInclusion inclusion() {
            ReportInclusion inclusion = new ReportInclusion(
                    selected(anomalies),
                    selected(slowMovers),
                    selected(localRescue),
                    selected(localActivity),
                    selected(commonMotion),
                    selected(cameraFixed),
                    selected(variableStars), selected(faintMovers), selected(trailedFaintMovers));
            if (anomalyCards == null) return inclusion;
            try {
                anomalyCards.commitEdit();
            } catch (java.text.ParseException typedNonsense) {
                // The spinner keeps its last valid value.
            }
            return inclusion.withAnomalyCards(((Number) anomalyCards.getValue()).intValue());
        }

        /** Treats an unavailable choice as included for compatibility. */
        private static boolean selected(JCheckBox box) {
            return box == null || box.isSelected();
        }
    }

}
