package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.board.Board;
import eu.startales.spacepixels.board.BoardFrames;
import eu.startales.spacepixels.board.BoardReview;
import eu.startales.spacepixels.board.BoardText;
import eu.startales.spacepixels.board.Cutouts;

import javax.imageio.ImageIO;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JEditorPane;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSlider;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.JToggleButton;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingWorker;
import javax.swing.Timer;
import javax.swing.UIManager;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.JTextComponent;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.KeyboardFocusManager;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.prefs.Preferences;

/**
 * The Board window (F38): shows an agent board's panels, a picture or a blink each with the agent's note, and saves
 * the user's marks (real, artefact, unsure, or the board's own, such as exclude and keep on a frame check) and comments to the review file beside the board. The board is read
 * again when its file changes, so panels appear while the agent works; the review file is only ever written here.
 * A blink opens as an overview of its cut-outs, grouped by session; choosing one shows it alone, to zoom, pan and
 * click on the object. Nothing plays by itself: the user steps through the cut-outs.
 * Keys: 1 real, 2 artefact, 3 unsure, 0 clear, N next unmarked, Up/Down panels, Left/Right cut-outs, O overview,
 * + and - zoom, F fit.
 * Opened from the Agent menu with no session needed.
 */
final class BoardWindow extends JFrame {
    private static final String RECENT_KEY = "agent.recentBoards";
    /** The cut-outs' stretch, remembered between sessions: black σ, white σ and strength, comma-separated. */
    private static final String STRETCH_KEY = "board.stretch";
    /** Panels whose cut-outs are kept for going back; each keeps its pixels so that it can be stretched again. */
    private static final int KEPT_PANELS = 12;
    private static final int RECENT_LIMIT = 8;
    private static final Map<File, BoardWindow> OPEN = new HashMap<>();
    /** Mark colours, lighter on a dark theme so they stay readable. */
    private static final Color REAL = shade(0x2e7d32, 0x81c784), ARTEFACT = shade(0xc62828, 0xef9a9a), UNSURE = shade(0xb26a00, 0xffcc80);
    /** Centre marks on the grey cut-outs: a place measured, and the orbit's prediction. */
    private static final Color MEASURED = new Color(0x4fc3f7), PREDICTION = new Color(0xffb74d);
    /** The ring around a place the user gave. */
    private static final Color PLACE = new Color(0x81c784);
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final File file;
    private final File reviewFile;
    private Board board;
    private BoardReview review = new BoardReview();
    private long seenModified = -1, seenLength = -1;

    private final JLabel heading = new JLabel();
    private final JLabel status = new JLabel();
    private final JLabel counts = new JLabel();
    private final DefaultListModel<Board.Panel> panels = new DefaultListModel<>();
    private final JList<Board.Panel> list = new JList<>(panels);
    private final JLabel panelTitle = new JLabel();
    /** The panel's summary and the agent's note. */
    private final JEditorPane note = new JEditorPane("text/html", "");
    private JScrollPane noteScroll;
    /** The summary above, the cut-outs below. */
    private final JSplitPane summarySplit = new JSplitPane(JSplitPane.VERTICAL_SPLIT);
    private final Viewer viewer = new Viewer();
    /** The cut-out shown: its status, then what it shows and asks, its label and the user's place. */
    private final JLabel cutoutStatus = new JLabel(" ");
    private final JTextArea detail = new JTextArea();
    private final JButton overviewButton = new JButton("Show overview");
    private final JButton openReportButton = new JButton("Open report");
    private final JButton openMpcButton = new JButton("Asteroids & Comets…");
    private final JButton previous = new JButton("◀");
    private final JLabel which = new JLabel(" ");
    private final JButton next = new JButton("▶");
    private final JButton zoomOut = new JButton("−");
    private final JButton zoomFit = new JButton("Fit");
    private final JButton zoomIn = new JButton("+");
    private final JCheckBox centreMarks = new JCheckBox("Centre marks", true);
    /** The white points the slider offers, in σ: finer near the sky, coarser for compressing bright stars. */
    private static final double[] WHITE_POINTS = {1, 1.5, 2, 3, 4, 5, 6, 8, 10, 12, 15, 20, 25, 30, 40, 50, 60, 80, 100, 120, 150,
            200, 250, 300, 400, 500, 600, 800, 1000, 1500, 2000, 3000, 5000, 10000};
    /** Black point in half σ (0 to 20 σ), white point as an index of {@link #WHITE_POINTS}, and the asinh strength. */
    private final JSlider black = new JSlider(0, 40, 4);
    private final JSlider white = new JSlider(0, WHITE_POINTS.length - 1, 7);
    private final JSlider strength = new JSlider(0, 100, Cutouts.Stretch.FIXED.strength());
    private final JLabel blackValue = new JLabel(), whiteValue = new JLabel(), strengthValue = new JLabel();
    /** Whether the blink shows all its cut-outs at once; a panel opens so. */
    private boolean overview = true;
    /** The cut-outs worth showing, by index: not those whose prediction could be anywhere. */
    private List<Integer> visible = List.of();
    private final JPanel stretchRow = new JPanel(new FlowLayout(FlowLayout.LEFT, UiStyle.space(6), 0));
    /** How the cut-outs are drawn; changed only on the EDT. */
    private Cutouts.Stretch stretch = Cutouts.Stretch.FIXED;
    private final JToggleButton realButton = new JToggleButton("Real (1)");
    private final JToggleButton artefactButton = new JToggleButton("Artefact (2)");
    private final JToggleButton unsureButton = new JToggleButton("Unsure (3)");
    private final ButtonGroup markGroup = new ButtonGroup();
    /** The three mark buttons in key order; a board with fewer marks hides the rest. */
    private final List<JToggleButton> markButtons = List.of(realButton, artefactButton, unsureButton);
    /** The marks of the board shown, in key order. */
    private List<String> boardMarks = BoardReview.MARKS;
    /** Frame-check boards only: excludes the frames marked Exclude, and runs detection again. */
    private final JButton excludeAndRun = new JButton("Exclude Marked Frames and Run Again");
    private final JButton excludeOnly = new JButton("Exclude Marked Frames");
    private final JPanel frameActions = new JPanel(new FlowLayout(FlowLayout.LEFT, UiStyle.space(6), 0));

    /**
     * What the main window does with a frame-check board's decision: excludes the frames in the session of that
     * folder and, when asked, runs detection again. Returns what to tell the user, or null when the folder is not the
     * open session (the board then saves the exclusions itself).
     */
    interface FrameCheckHandler {
        String exclude(File folder, List<String> fileNames, boolean runAgain);
    }

    /**
     * Opens a report in Asteroids &amp; Comets from a board panel (F38), without changing the main window's session.
     */
    interface ReportOpenHandler {
        void openAsteroidsComets(Component parent, File reportFolder, String objectId);
    }

    /** A board panel's resolved detection report folder and optional object identifier (e.g. {@code T9}). */
    record ReportTarget(File reportFolder, String objectId, String session) { }

    private static FrameCheckHandler frameCheckHandler;
    private static ReportOpenHandler reportOpenHandler;

    /** Sets where frame-check decisions go; the main window sets itself. EDT. */
    static void setFrameCheckHandler(FrameCheckHandler handler) {
        frameCheckHandler = handler;
    }

    /** Sets how board panels open Asteroids &amp; Comets; the main window sets itself. EDT. */
    static void setReportOpenHandler(ReportOpenHandler handler) {
        reportOpenHandler = handler;
    }
    private final JTextField comment = new JTextField();
    private final JLabel saved = new JLabel(" ");
    private final JLabel outOfDate = new JLabel(" ");

    /** Cut-outs and pictures already made, by panel fingerprint: the most recently shown panels. */
    private final Map<String, List<Shot>> shots = new LinkedHashMap<>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, List<Shot>> eldest) {
            return size() > KEPT_PANELS;
        }
    };
    private final Timer watchTimer = new Timer(1000, e -> reloadIfChanged());
    private final Timer commentTimer = new Timer(700, e -> saveComment());
    private Board.Panel current;
    private int shown;
    private boolean updatingControls;
    private SwingWorker<List<Shot>, Void> loading;

    /**
     * One image of a panel: a cut-out, drawn with the window's stretch, or the picture as it is; its caption and the
     * centre to mark (NaN for none), or a problem. Keeps the cut-out last drawn, for the stretch it was drawn with. EDT.
     */
    private static final class Shot {
        final BoardFrames.Shown cutout;
        final BufferedImage picture;
        final String caption;
        final String problem;
        private Cutouts.Stretch drawnWith;
        private BufferedImage drawn;

        Shot(BoardFrames.Shown cutout, BufferedImage picture, String caption, String problem) {
            this.cutout = cutout;
            this.picture = picture;
            this.caption = caption;
            this.problem = problem;
        }

        /** The image to show, or null when there is none. */
        BufferedImage image(Cutouts.Stretch stretch) {
            if (cutout == null) return picture;
            if (!stretch.equals(drawnWith)) {
                drawn = cutout.image(stretch);
                drawnWith = stretch;
            }
            return drawn;
        }

        double centreX() { return cutout == null ? Double.NaN : cutout.centreX(); }

        double centreY() { return cutout == null ? Double.NaN : cutout.centreY(); }
    }

    /** Opens a board (or brings its open window to the front) and remembers it among the recent boards. */
    static void open(Component parent, File file) {
        File key = file.getAbsoluteFile();
        BoardWindow window = OPEN.get(key);
        if (window == null) {
            window = new BoardWindow(key);
            OPEN.put(key, window);
            window.setLocationRelativeTo(parent);
            window.setVisible(true);
        } else {
            window.setState(NORMAL);
            window.toFront();
        }
        remember(key);
    }

    private BoardWindow(File file) {
        super("Board");
        this.file = file;
        this.reviewFile = Board.reviewFile(file);
        AppIcon.apply(this);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        build();
        Rectangle usable = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        setSize(Math.min(usable.width, UiStyle.space(1180)), Math.min(usable.height, UiStyle.space(820)));
        try {
            review = BoardReview.read(reviewFile);
        } catch (IOException unreadable) {
            saved.setText("Your marks file could not be read (" + unreadable.getMessage() + "); new marks will replace it.");
            saved.setForeground(ARTEFACT);
        }
        reloadIfChanged();
        if (!panels.isEmpty()) list.setSelectedIndex(firstUnmarked(-1) >= 0 ? firstUnmarked(-1) : 0);
        watchTimer.start();
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override public void windowClosed(java.awt.event.WindowEvent e) {
                saveComment();
                watchTimer.stop();
                commentTimer.stop();
                OPEN.remove(BoardWindow.this.file);
            }
        });
    }

    private void build() {
        JPanel root = new JPanel(new BorderLayout(UiStyle.space(8), UiStyle.space(8)));
        root.setBorder(BorderFactory.createEmptyBorder(UiStyle.space(10), UiStyle.space(12), UiStyle.space(10), UiStyle.space(12)));
        setContentPane(root);

        JPanel top = new JPanel();
        top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
        heading.setFont(UiStyle.sectionFont().deriveFont(UiStyle.sectionFont().getSize2D() * 1.2f));
        status.setForeground(UiStyle.helpColor());
        top.add(heading);
        top.add(status);
        root.add(top, BorderLayout.NORTH);

        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setName("boardPanels");
        list.getAccessibleContext().setAccessibleName("Board panels");
        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> l, Object value, int index, boolean selected, boolean focus) {
                JLabel label = (JLabel) super.getListCellRendererComponent(l, value, index, selected, focus);
                Board.Panel p = (Board.Panel) value;
                BoardReview.Mark m = review.marks.get(p.id);
                String mark = m == null || m.mark == null ? "" : m.mark;
                String badge = switch (mark) {
                    case BoardReview.REAL, Board.KEEP -> "✓ ";
                    case BoardReview.ARTEFACT, Board.EXCLUDE -> "✗ ";
                    case BoardReview.UNSURE -> "? ";
                    default -> mark.isEmpty() ? "• " : "◦ ";
                };
                String changed = BoardReview.outOfDate(m, p) ? " (changed)" : "";
                label.setText(badge + (p.title == null || p.title.isBlank() ? p.id : p.title) + changed);
                label.setToolTipText(p.id);
                if (!selected) label.setForeground(color(mark, label.getForeground()));
                label.setBorder(BorderFactory.createEmptyBorder(UiStyle.space(3), UiStyle.space(6), UiStyle.space(3), UiStyle.space(6)));
                return label;
            }
        });
        list.addListSelectionListener(e -> { if (!e.getValueIsAdjusting()) select(list.getSelectedValue()); });
        JPanel left = new JPanel(new BorderLayout(0, UiStyle.space(4)));
        counts.setForeground(UiStyle.helpColor());
        left.add(counts, BorderLayout.NORTH);
        left.add(new JScrollPane(list), BorderLayout.CENTER);
        JButton nextUnmarked = new JButton("Next unmarked (N)");
        nextUnmarked.addActionListener(e -> nextUnmarked());
        left.add(nextUnmarked, BorderLayout.SOUTH);
        left.setMinimumSize(new Dimension(UiStyle.space(220), UiStyle.space(200)));

        // The panel's title and summary above, the cut-outs below: the divider between them moves, and a long summary
        // scrolls.
        JPanel words = new JPanel(new BorderLayout(0, UiStyle.space(4)));
        panelTitle.setFont(UiStyle.sectionFont());
        note.setEditable(false);
        note.setOpaque(false);
        note.putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, Boolean.TRUE);
        note.setFont(UiStyle.bodyFont());
        note.getAccessibleContext().setAccessibleName("Panel summary and the agent's note");
        noteScroll = new JScrollPane(note);
        noteScroll.setBorder(null);
        noteScroll.setOpaque(false);
        noteScroll.getViewport().setOpaque(false);
        words.add(panelTitle, BorderLayout.NORTH);
        words.add(noteScroll, BorderLayout.CENTER);
        words.setMinimumSize(new Dimension(UiStyle.space(200), UiStyle.space(40)));

        JPanel tools = new JPanel(new WrapLayout(FlowLayout.LEFT, UiStyle.space(6), UiStyle.space(2)));
        overviewButton.setToolTipText("Every cut-out of the panel at once, grouped by session (O). Click one to see it alone.");
        previous.setToolTipText("Previous cut-out, shown alone (Left)");
        next.setToolTipText("Next cut-out, shown alone (Right)");
        zoomOut.setToolTipText("Zoom out (-); the mouse wheel zooms around the pointer");
        zoomIn.setToolTipText("Zoom in (+); the mouse wheel zooms around the pointer, and dragging moves the cut-out");
        zoomFit.setToolTipText("Fit the cut-out to the window (F)");
        overviewButton.getAccessibleContext().setAccessibleName("Show overview");
        zoomOut.getAccessibleContext().setAccessibleName("Zoom out");
        zoomIn.getAccessibleContext().setAccessibleName("Zoom in");
        centreMarks.setToolTipText("<html>Ticks pointing at the object, leaving it clear. Solid blue from the left and above: where it was detected or found; "
                + "amber when only possibly found.<br>Dashed amber from the right and below: where its orbit predicts it, with a dashed circle "
                + "for the prediction's uncertainty.</html>");
        overviewButton.addActionListener(e -> showOverview());
        openReportButton.setToolTipText("Open this object's HTML detection report in your browser; the main window is unchanged.");
        openMpcButton.setToolTipText("Open this object's report in Asteroids & Comets without changing the main window's session.");
        openReportButton.addActionListener(e -> openCurrentReport());
        openMpcButton.addActionListener(e -> openCurrentAsteroidsComets());
        previous.addActionListener(e -> step(-1));
        next.addActionListener(e -> step(1));
        zoomOut.addActionListener(e -> viewer.zoomBy(-1, Double.NaN, Double.NaN));
        zoomIn.addActionListener(e -> viewer.zoomBy(1, Double.NaN, Double.NaN));
        zoomFit.addActionListener(e -> viewer.fit());
        centreMarks.addActionListener(e -> { updateDetail(); viewer.repaint(); });
        // Overview and report drill-down above the cut-outs; stepping, zoom and the marks below them.
        tools.add(overviewButton);
        tools.add(openReportButton);
        tools.add(openMpcButton);
        openReportButton.setVisible(false);
        openMpcButton.setVisible(false);
        JPanel steps = new JPanel(new WrapLayout(FlowLayout.LEFT, UiStyle.space(6), UiStyle.space(2)));
        steps.add(previous);
        steps.add(which);
        steps.add(next);
        steps.add(Box.createHorizontalStrut(UiStyle.space(6)));
        steps.add(new JLabel("Zoom:"));
        steps.add(zoomOut);
        steps.add(zoomFit);
        steps.add(zoomIn);
        steps.add(Box.createHorizontalStrut(UiStyle.space(6)));
        steps.add(centreMarks);

        cutoutStatus.setFont(UiStyle.bodyFont().deriveFont(java.awt.Font.BOLD));
        detail.setEditable(false);
        detail.setLineWrap(true);
        detail.setWrapStyleWord(true);
        detail.setOpaque(false);
        detail.setFont(UiStyle.bodyFont());
        detail.setFocusable(false);
        detail.getAccessibleContext().setAccessibleName("What the cut-out shows");
        JPanel cutoutWords = new JPanel(new BorderLayout(0, UiStyle.space(2)));
        cutoutWords.add(cutoutStatus, BorderLayout.NORTH);
        cutoutWords.add(detail, BorderLayout.CENTER);
        JPanel below = new JPanel(new BorderLayout(0, UiStyle.space(4)));
        below.add(steps, BorderLayout.NORTH);
        below.add(cutoutWords, BorderLayout.CENTER);
        buildStretch();
        below.add(stretchRow, BorderLayout.SOUTH);

        JPanel pictures = new JPanel(new BorderLayout(0, UiStyle.space(6)));
        pictures.add(tools, BorderLayout.NORTH);
        pictures.add(viewer, BorderLayout.CENTER);
        pictures.add(below, BorderLayout.SOUTH);
        pictures.setMinimumSize(new Dimension(UiStyle.space(200), UiStyle.space(160)));

        JSplitPane centre = summarySplit;
        centre.setTopComponent(words);
        centre.setBottomComponent(pictures);
        centre.setDividerLocation(UiStyle.space(170));
        centre.setResizeWeight(0);
        centre.setContinuousLayout(true);
        centre.setBorder(null);

        // Without its own minimum, the picture side would need its longest caption, title or the whole toolbar,
        // and the divider could not move: long texts are cut short instead.
        centre.setMinimumSize(new Dimension(UiStyle.space(320), UiStyle.space(200)));
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, centre);
        split.setDividerLocation(UiStyle.space(300));
        split.setContinuousLayout(true);
        split.setBorder(null);
        root.add(split, BorderLayout.CENTER);

        JPanel marks = new JPanel();
        marks.setLayout(new BoxLayout(marks, BoxLayout.Y_AXIS));
        JPanel buttons = new JPanel(new WrapLayout(FlowLayout.LEFT, UiStyle.space(6), UiStyle.space(2)));
        buttons.add(new JLabel("Your verdict:"));
        for (int i = 0; i < markButtons.size(); i++) {
            JToggleButton b = markButtons.get(i);
            markGroup.add(b);
            buttons.add(b);
            int key = i;
            b.addActionListener(e -> markKey(key));
        }
        configureMarks(BoardReview.MARKS);
        JButton clear = new JButton("Clear (0)");
        clear.addActionListener(e -> mark(null));
        buttons.add(clear);
        buttons.add(Box.createHorizontalStrut(UiStyle.space(12)));
        buttons.add(new JLabel("Comment:"));
        comment.setColumns(40);
        comment.getAccessibleContext().setAccessibleName("Comment");
        comment.setToolTipText("Saved as you type. Enter or Esc returns to the panels.");
        comment.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { commentChanged(); }
            @Override public void removeUpdate(DocumentEvent e) { commentChanged(); }
            @Override public void changedUpdate(DocumentEvent e) { commentChanged(); }
        });
        comment.addActionListener(e -> { saveComment(); list.requestFocusInWindow(); });
        comment.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "leave");
        comment.getActionMap().put("leave", action(() -> { saveComment(); list.requestFocusInWindow(); }));
        buttons.add(comment);
        marks.add(buttons);
        JPanel notes = new JPanel(new FlowLayout(FlowLayout.LEFT, UiStyle.space(6), 0));
        saved.setForeground(UiStyle.helpColor());
        outOfDate.setForeground(UNSURE);
        notes.add(saved);
        notes.add(outOfDate);
        marks.add(notes);
        excludeAndRun.setToolTipText("Leave the frames you marked Exclude out of quality control, detection and Auto-Tune, "
                + "and detect again with the current settings. The files are not changed.");
        excludeOnly.setToolTipText("Leave the frames you marked Exclude out of quality control, detection and Auto-Tune, "
                + "without running anything now.");
        excludeAndRun.addActionListener(e -> excludeMarked(true));
        excludeOnly.addActionListener(e -> excludeMarked(false));
        frameActions.add(excludeAndRun);
        frameActions.add(excludeOnly);
        frameActions.setVisible(false);
        marks.add(frameActions);
        commentTimer.setRepeats(false);
        root.add(marks, BorderLayout.SOUTH);

        key("1", () -> markKey(0));
        key("2", () -> markKey(1));
        key("3", () -> markKey(2));
        key("0", () -> mark(null));
        key("N", this::nextUnmarked);
        key("LEFT", () -> step(-1));
        key("RIGHT", () -> step(1));
        // On the panel list they step through the cut-outs too: otherwise the list's scroll pane takes them to scroll
        // sideways before the window sees them.
        for (String stroke : List.of("LEFT", "RIGHT")) {
            list.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke(stroke), "board." + stroke);
            list.getActionMap().put("board." + stroke, getRootPane().getActionMap().get("board." + stroke));
        }
        key("O", this::showOverview);
        key("F", viewer::fit);
        for (String in : List.of("EQUALS", "ADD", "shift EQUALS")) key(in, () -> viewer.zoomBy(1, Double.NaN, Double.NaN));
        for (String out : List.of("MINUS", "SUBTRACT")) key(out, () -> viewer.zoomBy(-1, Double.NaN, Double.NaN));
        key("UP", () -> move(-1));
        key("DOWN", () -> move(1));
    }

    /**
     * The cut-outs' stretch row: black and white points in σ from each cut-out's sky and the asinh strength (0 for a
     * straight line), read from the preferences and saved there as they change.
     */
    private void buildStretch() {
        Cutouts.Stretch remembered = rememberedStretch();
        black.setValue((int) Math.round(remembered.blackSigma() * 2));
        white.setValue(whiteIndex(remembered.whiteSigma()));
        strength.setValue(remembered.strength());
        stretch = currentStretch();
        black.setToolTipText("Black point: σ below each cut-out's sky (its median). Every cut-out is stretched from its own sky, so cut-outs stay comparable.");
        white.setToolTipText("White point: σ above each cut-out's sky. With a strength, raise it (to 100 or more) so stars are compressed instead of cut off.");
        strength.setToolTipText("Asinh strength, as in the viewers' Asinh stretch: 0 is a straight line, higher lifts faint light near the sky.");
        black.getAccessibleContext().setAccessibleName("Black point, sigma below the sky");
        white.getAccessibleContext().setAccessibleName("White point, sigma above the sky");
        strength.getAccessibleContext().setAccessibleName("Asinh strength");
        for (JSlider s : List.of(black, white, strength)) {
            s.setPreferredSize(new Dimension(UiStyle.space(120), s.getPreferredSize().height));
            s.addChangeListener(e -> applyStretch());
        }
        showStretchValues();
        for (JLabel value : List.of(blackValue, whiteValue, strengthValue)) {
            value.setForeground(UiStyle.helpColor());
            // Wide enough for the longest value, so the row does not move while a slider is dragged.
            value.setPreferredSize(new Dimension(value.getFontMetrics(value.getFont()).stringWidth("10000σ") + UiStyle.space(4),
                    value.getPreferredSize().height));
        }
        JButton reset = new JButton("Reset");
        reset.setToolTipText("Back to the fixed stretch: 2σ below to 8σ above the sky, straight.");
        reset.addActionListener(e -> {
            black.setValue((int) Math.round(Cutouts.Stretch.FIXED.blackSigma() * 2));
            white.setValue(whiteIndex(Cutouts.Stretch.FIXED.whiteSigma()));
            strength.setValue(Cutouts.Stretch.FIXED.strength());
        });
        stretchRow.setLayout(new WrapLayout(FlowLayout.LEFT, UiStyle.space(6), UiStyle.space(2)));
        stretchRow.add(new JLabel("Stretch:"));
        stretchRow.add(sliderGroup("black", black, blackValue));
        stretchRow.add(sliderGroup("white", white, whiteValue));
        stretchRow.add(sliderGroup("asinh", strength, strengthValue));
        stretchRow.add(reset);
    }

    /** A slider with its name and value, kept together when the row wraps. */
    private static JPanel sliderGroup(String name, JSlider slider, JLabel value) {
        JPanel group = new JPanel(new FlowLayout(FlowLayout.LEFT, UiStyle.space(4), 0));
        group.add(new JLabel(name));
        group.add(slider);
        group.add(value);
        return group;
    }

    /** The slider position of the white point nearest to this one (in σ, on a logarithmic scale). */
    private static int whiteIndex(double sigma) {
        int best = 0;
        for (int i = 1; i < WHITE_POINTS.length; i++) {
            if (Math.abs(Math.log(WHITE_POINTS[i] / sigma)) < Math.abs(Math.log(WHITE_POINTS[best] / sigma))) best = i;
        }
        return best;
    }

    /** The stretch the sliders give. */
    private Cutouts.Stretch currentStretch() {
        return new Cutouts.Stretch(black.getValue() / 2.0, WHITE_POINTS[white.getValue()], strength.getValue());
    }

    /** Writes the sliders' values beside them. */
    private void showStretchValues() {
        Cutouts.Stretch s = currentStretch();
        blackValue.setText(String.format(java.util.Locale.ROOT, "%.1fσ", s.blackSigma()));
        whiteValue.setText(s.whiteSigma() == Math.rint(s.whiteSigma())
                ? String.format(java.util.Locale.ROOT, "%.0fσ", s.whiteSigma()) : String.format(java.util.Locale.ROOT, "%.1fσ", s.whiteSigma()));
        strengthValue.setText(Integer.toString(s.strength()));
    }

    /** Takes the stretch row's values, redraws and remembers them. */
    private void applyStretch() {
        showStretchValues();
        Cutouts.Stretch chosen = currentStretch();
        if (chosen.equals(stretch)) return;
        stretch = chosen;
        preferences().put(STRETCH_KEY, chosen.blackSigma() + "," + chosen.whiteSigma() + "," + chosen.strength());
        viewer.repaint();
    }

    /** The stretch last chosen, or the fixed stretch when none was or it cannot be read. */
    private static Cutouts.Stretch rememberedStretch() {
        String[] parts = preferences().get(STRETCH_KEY, "").split(",");
        try {
            if (parts.length == 3) {
                double black = Math.max(0, Math.min(20, Double.parseDouble(parts[0])));
                double white = Math.max(1, Math.min(10000, Double.parseDouble(parts[1])));
                int strength = Math.max(0, Math.min(100, Integer.parseInt(parts[2])));
                return new Cutouts.Stretch(black, white, strength);
            }
        } catch (NumberFormatException unreadable) {
            // the fixed stretch
        }
        return Cutouts.Stretch.FIXED;
    }

    /** A window key that does nothing while a text field has the focus. */
    private void key(String stroke, Runnable run) {
        String name = "board." + stroke;
        getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(stroke), name);
        getRootPane().getActionMap().put(name, action(() -> {
            Component owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
            if (!(owner instanceof JTextComponent text) || !text.isEditable()) run.run();
        }));
    }

    private static AbstractAction action(Runnable run) {
        return new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { run.run(); }
        };
    }

    // ---------------------------------------------------------------- the board file

    /** Reads the board again when its file changed; a board that cannot be read leaves the last one shown. */
    private void reloadIfChanged() {
        long modified = file.lastModified(), length = file.length();
        if (modified == seenModified && length == seenLength) return;
        seenModified = modified;
        seenLength = length;
        if (!file.isFile()) {
            status.setText(file.getPath() + " · the board file is missing; waiting for it.");
            status.setForeground(ARTEFACT);
            return;
        }
        Board read;
        try {
            read = Board.read(file);
        } catch (IOException bad) {
            status.setText(file.getPath() + " · the board could not be read (" + bad.getMessage() + ")"
                    + (board == null ? "" : "; showing the last good version") + ".");
            status.setForeground(ARTEFACT);
            return;
        }
        board = read;
        configureMarks(board.marks());
        frameActions.setVisible(board.frameCheck != null);
        String keep = current == null ? null : current.id;
        updatingControls = true;
        panels.clear();
        for (Board.Panel p : board.panels) panels.addElement(p);
        updatingControls = false;
        String title = board.title == null || board.title.isBlank() ? file.getName() : board.title;
        setTitle("Board · " + title);
        heading.setText(title);
        status.setText(file.getPath() + " · read at " + LocalTime.now().format(CLOCK) + ", read again when it changes");
        status.setForeground(UiStyle.helpColor());
        int index = -1;
        for (int i = 0; keep != null && i < panels.size(); i++) if (panels.get(i).id.equals(keep)) index = i;
        if (index >= 0) list.setSelectedIndex(index);
        else if (!panels.isEmpty() && keep != null) list.setSelectedIndex(0);
        else if (panels.isEmpty()) select(null);
        updateCounts();
    }

    private void updateCounts() {
        int marked = 0;
        for (int i = 0; i < panels.size(); i++) {
            BoardReview.Mark m = review.marks.get(panels.get(i).id);
            if (m != null && m.mark != null) marked++;
        }
        counts.setText(panels.size() + " panels · " + marked + " marked");
        list.repaint();
    }

    // ---------------------------------------------------------------- a panel

    private void select(Board.Panel panel) {
        if (current != null && panel != null && current.id.equals(panel.id) && Board.fingerprint(current).equals(Board.fingerprint(panel))) {
            current = panel;
            return;
        }
        saveComment();
        current = panel;
        shown = 0;
        updatingControls = true;
        panelTitle.setText(panel == null ? " " : panel.title == null || panel.title.isBlank() ? panel.id : panel.title);
        note.setText(panel == null ? "" : BoardText.summaryHtml(panel, BoardWindow::css));
        note.setCaretPosition(0);
        javax.swing.SwingUtilities.invokeLater(this::fitSummary);
        BoardReview.Mark m = panel == null ? null : review.marks.get(panel.id);
        showMark(m == null ? null : m.mark);
        comment.setText(m == null || m.comment == null ? "" : m.comment);
        comment.setEnabled(panel != null);
        outOfDate.setText(panel != null && BoardReview.outOfDate(m, panel)
                ? "The agent changed this panel after you marked it." : " ");
        boolean blink = panel != null && panel.blink != null;
        boolean several = blink && panel.blink.cutouts.size() > 1;
        overview = several;
        for (JComponent c : List.of(overviewButton, previous, next)) c.setEnabled(several);
        enable(stretchRow, blink);
        viewer.resetZoom();
        updateTools();
        updatingControls = false;
        load(panel);
    }

    /**
     * Moves the divider so the panel's summary shows whole, up to 45 % of the height (a longer one scrolls), leaving the
     * rest to the cut-outs.
     */
    private void fitSummary() {
        int width = noteScroll.getViewport().getWidth();
        if (width <= 0 || summarySplit.getHeight() <= 0) return;
        note.setSize(width, Short.MAX_VALUE);
        int wanted = panelTitle.getPreferredSize().height + note.getPreferredSize().height + UiStyle.space(12);
        int most = (int) (summarySplit.getHeight() * 0.45);
        summarySplit.setDividerLocation(Math.max(UiStyle.space(60), Math.min(wanted, most)));
    }

    /** Enables or disables a container's controls, and those inside it. */
    private static void enable(java.awt.Container container, boolean enabled) {
        for (Component c : container.getComponents()) {
            c.setEnabled(enabled);
            if (c instanceof java.awt.Container inner) enable(inner, enabled);
        }
    }

    private void showMark(String mark) {
        markGroup.clearSelection();
        int index = mark == null ? -1 : boardMarks.indexOf(mark);
        if (index >= 0) markButtons.get(index).setSelected(true);
    }

    /** Labels the mark buttons with the board's marks, in key order, and hides the buttons it does not use. */
    private void configureMarks(List<String> marks) {
        boardMarks = List.copyOf(marks);
        for (int i = 0; i < markButtons.size(); i++) {
            JToggleButton b = markButtons.get(i);
            boolean used = i < boardMarks.size();
            b.setVisible(used);
            if (!used) continue;
            String word = boardMarks.get(i);
            b.setText(Character.toUpperCase(word.charAt(0)) + word.substring(1) + " (" + (i + 1) + ")");
            b.setForeground(color(word, UIManager.getColor("ToggleButton.foreground")));
        }
    }

    /** Marks the current panel with the board's mark of this key (0 is key 1); nothing for an unused key. */
    private void markKey(int index) {
        if (index < boardMarks.size()) mark(boardMarks.get(index));
    }

    /**
     * Excludes the frames of the panels marked Exclude from the frame-check board's session: through the main
     * window when that session is open there (and runs detection again when asked), else saved beside the frames.
     */
    private void excludeMarked(boolean runAgain) {
        saveComment();
        if (board == null || board.frameCheck == null) return;
        List<String> names = new java.util.ArrayList<>();
        for (Board.Panel p : board.panels) {
            BoardReview.Mark m = review.marks.get(p.id);
            if (p.frame != null && m != null && Board.EXCLUDE.equals(m.mark)) names.add(p.frame);
        }
        if (names.isEmpty()) {
            saved.setText("No panel is marked Exclude: mark the frames to leave out first (key 1).");
            saved.setForeground(UNSURE);
            return;
        }
        File folder = board.frameCheckFolder(file);
        String told = frameCheckHandler == null ? null : frameCheckHandler.exclude(folder, names, runAgain);
        if (told == null) {
            try {
                var exclusions = eu.startales.spacepixels.detection.FrameExclusions.load(folder).with(names, true);
                eu.startales.spacepixels.detection.FrameExclusions.save(folder, exclusions);
                told = (names.size() == 1 ? "1 frame" : names.size() + " frames") + " excluded in " + folder.getName()
                        + ". The session is not open in the main window: open it there and detect again.";
            } catch (IOException failure) {
                told = "The exclusions could not be saved: " + failure.getMessage();
            }
        }
        saved.setText(told);
        saved.setForeground(UiStyle.helpColor());
    }

    /** Makes the panel's images off the event thread (cut-outs read their frames), then shows them. */
    private void load(Board.Panel panel) {
        if (loading != null) loading.cancel(true);
        if (panel == null) { viewer.show(List.of(), "No panels yet."); updateDetail(); return; }
        String key = Board.fingerprint(panel);
        List<Shot> ready = shots.get(key);
        if (ready != null) { showShots(ready); return; }
        viewer.show(List.of(), panel.blink != null ? "Cutting " + panel.blink.cutouts.size() + " cut-outs from their frames…" : "Reading the picture…");
        updateDetail();
        Board snapshot = board;
        loading = new SwingWorker<>() {
            @Override protected List<Shot> doInBackground() {
                return make(snapshot, panel);
            }

            @Override protected void done() {
                if (isCancelled()) return;
                try {
                    List<Shot> made = get();
                    shots.put(key, made);
                    if (current == panel) showShots(made);
                } catch (Exception failure) {
                    viewer.show(List.of(), "The panel could not be shown: " + failure.getMessage());
                }
            }
        };
        loading.execute();
    }

    private List<Shot> make(Board snapshot, Board.Panel panel) {
        List<Shot> made = new ArrayList<>();
        if (panel.picture != null) {
            File picture = new File(panel.picture);
            if (!picture.isAbsolute()) picture = new File(file.getParentFile(), panel.picture);
            try {
                BufferedImage image = ImageIO.read(picture);
                made.add(image == null ? new Shot(null, null, picture.getName(), picture.getName() + " is not a PNG or JPEG picture.")
                        : new Shot(null, image, picture.getName(), null));
            } catch (IOException unreadable) {
                made.add(new Shot(null, null, picture.getName(), "No picture " + picture + "."));
            }
            return made;
        }
        File base = BoardFrames.base(file, snapshot);
        for (Board.Cutout c : panel.blink.cutouts) {
            String label = c.label == null || c.label.isBlank() ? c.session + " · frame " + c.frame : c.label;
            if (!BoardText.shown(c)) {
                made.add(new Shot(null, null, label, "Not shown: the orbit is too uncertain here to point at the object."));
                continue;
            }
            try {
                made.add(new Shot(BoardFrames.show(base, panel.blink, c), null, label, null));
            } catch (Exception failure) {
                made.add(new Shot(null, null, label, failure.getMessage()));
            }
            if (Thread.currentThread().isInterrupted()) break;
        }
        return made;
    }

    private void showShots(List<Shot> made) {
        List<Integer> worth = new ArrayList<>();
        for (int i = 0; i < made.size(); i++) {
            if (current == null || current.blink == null || i >= current.blink.cutouts.size() || BoardText.shown(current.blink.cutouts.get(i))) worth.add(i);
        }
        visible = worth;
        shown = visible.isEmpty() ? 0 : visible.contains(shown) ? shown : visible.getFirst();
        viewer.show(made, visible.isEmpty() ? "No cut-out can show the object: its orbit is too uncertain in every session of this panel." : null);
        updateTools();
        updateDetail();
    }

    /** Shows every cut-out of the blink at once, grouped by session. */
    private void showOverview() {
        if (visible.size() < 2) return;
        overview = true;
        updateTools();
        updateDetail();
        viewer.repaint();
    }

    /** Shows one cut-out alone, leaving the overview. */
    private void showAlone(int index) {
        if (!visible.contains(index)) return;
        overview = false;
        shown = index;
        updateTools();
        updateDetail();
        viewer.repaint();
    }

    /** Whether the overview is showing: a blink of several cut-outs, not one chosen to see alone. */
    private boolean inOverview() {
        return overview && visible.size() > 1;
    }

    /** The toolbar for what is shown: which cut-out, report drill-down, and zoom only for one cut-out or a picture. */
    private void updateTools() {
        int n = visible.size();
        boolean alone = !inOverview() && n > 0;
        overviewButton.setEnabled(n > 1 && !inOverview());
        which.setText(n > 1 ? (inOverview() ? n + " cut-outs" : (visible.indexOf(shown) + 1) + " / " + n) : " ");
        for (JComponent c : List.of(zoomOut, zoomFit, zoomIn)) c.setEnabled(alone);
        ReportTarget target = currentReportTarget();
        openReportButton.setVisible(target != null);
        openMpcButton.setVisible(target != null && target.objectId() != null);
        if (target != null) {
            String suffix = target.objectId() == null ? target.reportFolder().getName()
                    : target.session() + " · " + target.objectId();
            openReportButton.setToolTipText("Open HTML report (" + suffix + ") in your browser; the main window is unchanged.");
            openMpcButton.setToolTipText("Open " + suffix + " in Asteroids & Comets without changing the main window's session.");
        }
    }

    /** The detection report and object for the panel (and, when viewing one cut-out alone, its session if detected there). */
    private ReportTarget currentReportTarget() {
        if (board == null || current == null) return null;
        String preferredSession = null;
        if (!inOverview() && current.blink != null && shown >= 0 && shown < current.blink.cutouts.size()) {
            preferredSession = current.blink.cutouts.get(shown).session;
        }
        return resolveTarget(file, board, current, preferredSession);
    }

    /**
     * Resolves a panel's detection report folder and object ID from {@code panel.objects} (preferring
     * {@code preferredSession} when it matches one of the panel's detected nights, else the original detection) or
     * from {@code board.frameCheck.report}. Returns null when the panel names no report or its session cannot be found.
     */
    static ReportTarget resolveTarget(File boardFile, Board board, Board.Panel panel, String preferredSession) {
        if (board == null || panel == null) return null;
        if (panel.objects != null && !panel.objects.isEmpty()) {
            String chosen = panel.objects.getFirst();
            if (preferredSession != null && !preferredSession.isBlank()) {
                String prefix = preferredSession + "/";
                for (String key : panel.objects) {
                    if (key != null && key.startsWith(prefix)) { chosen = key; break; }
                }
            }
            if (chosen != null) {
                int slash = chosen.indexOf('/'), hash = chosen.indexOf('#');
                if (slash > 0 && hash > slash + 1 && hash < chosen.length() - 1) {
                    String session = chosen.substring(0, slash);
                    String report = chosen.substring(slash + 1, hash);
                    String id = chosen.substring(hash + 1);
                    try {
                        File framesDir = BoardFrames.framesFolder(BoardFrames.base(boardFile, board), session);
                        return new ReportTarget(new File(framesDir, report), id, session);
                    } catch (IOException missing) {
                        return null;
                    }
                }
            }
        }
        if (board.frameCheck != null && board.frameCheck.report != null && !board.frameCheck.report.isBlank()) {
            File folder = board.frameCheckFolder(boardFile);
            if (folder != null) return new ReportTarget(new File(folder, board.frameCheck.report), null, null);
        }
        return null;
    }

    /** Opens the current panel's HTML report in the system browser without disturbing the main window. */
    private void openCurrentReport() {
        ReportTarget target = currentReportTarget();
        if (target == null) return;
        File html = new File(target.reportFolder(), "detection_report.html");
        if (!html.isFile()) {
            saved.setText("No HTML report in " + target.reportFolder().getName() + " (this report may be data-only).");
            saved.setForeground(UNSURE);
            return;
        }
        if (java.awt.Desktop.isDesktopSupported() && java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.BROWSE)) {
            try {
                java.awt.Desktop.getDesktop().browse(html.toURI());
            } catch (IOException ex) {
                saved.setText("Could not open the report: " + ex.getMessage());
                saved.setForeground(ARTEFACT);
            }
        } else {
            saved.setText("Report saved at: " + html.getAbsolutePath());
            saved.setForeground(UiStyle.helpColor());
        }
    }

    /** Opens the current panel's detection report in Asteroids &amp; Comets without changing the main window's session. */
    private void openCurrentAsteroidsComets() {
        ReportTarget target = currentReportTarget();
        if (target == null) return;
        if (!new File(target.reportFolder(), "report-data.json").isFile()) {
            saved.setText("Report data not found in " + target.reportFolder().getName() + ".");
            saved.setForeground(ARTEFACT);
            return;
        }
        if (reportOpenHandler != null) {
            reportOpenHandler.openAsteroidsComets(this, target.reportFolder(), target.objectId());
        } else {
            AsteroidsCometsWindow.openStandalone(this, target.reportFolder(), target.objectId(),
                    eu.startales.spacepixels.config.ApplicationSettings.loadDefault(), null,
                    eu.startales.spacepixels.config.VisualizationSettings.defaults());
        }
    }

    /**
     * The text under the pictures: in the overview, how to use it; for one cut-out, its status, what it shows and
     * asks, its label (with any problem), the user's place and what the centre marks mean.
     */
    private void updateDetail() {
        List<Shot> s = viewer.shots;
        if (s.isEmpty() || current == null || visible.isEmpty()) {
            cutoutStatus.setText(" ");
            detail.setText("");
            return;
        }
        if (inOverview()) {
            cutoutStatus.setText("Overview");
            cutoutStatus.setForeground(UIManager.getColor("Label.foreground"));
            int hidden = s.size() - visible.size();
            detail.setText("Every cut-out of the panel, grouped by session. Click a cut-out, or press Left or Right, to see it alone: "
                    + "there you can zoom, and click on the object to give its place."
                    + (hidden == 0 ? "" : " " + hidden + (hidden == 1 ? " cut-out is" : " cut-outs are")
                    + " not shown: the orbit is too uncertain there to point at the object."));
            return;
        }
        Shot shot = s.get(shown);
        Board.Cutout c = current.blink == null || shown >= current.blink.cutouts.size() ? null : current.blink.cutouts.get(shown);
        BoardText.Status status = c == null ? null : BoardText.status(current, c);
        cutoutStatus.setText(status == null ? (c == null ? " " : "Cut-out " + (visible.indexOf(shown) + 1) + " of " + visible.size()) : status.word);
        cutoutStatus.setForeground(status == null ? UIManager.getColor("Label.foreground") : tone(status.tone));
        StringBuilder text = new StringBuilder();
        String explained = c == null ? "" : BoardText.explain(current, c);
        if (!explained.isEmpty()) text.append(explained).append('\n');
        text.append(shot.caption);
        if (shot.problem != null) text.append(" · ").append(shot.problem);
        text.append(placeText(shown));
        // The question already says what the ticks mean; a blink written by hand gets the legend instead.
        if (explained.isEmpty()) text.append(legend(shot));
        detail.setText(text.toString());
        detail.setCaretPosition(0);
    }

    /** A status's colour for the summary's HTML. */
    private static String css(BoardText.Tone tone) {
        Color c = tone(tone);
        return String.format("#%02x%02x%02x", c.getRed(), c.getGreen(), c.getBlue());
    }

    /** The colour of a status: like a measured place, a possible find, or a prediction. */
    private static Color tone(BoardText.Tone tone) {
        return switch (tone) {
            case MEASURED -> shade(0x0277bd, 0x4fc3f7);
            case POSSIBLE -> shade(0xb26a00, 0xffb74d);
            case PREDICTION -> UiStyle.helpColor();
        };
    }

    /**
     * Gives the object's place in a cut-out of the current panel from a click at {@code imageAt} (image pixels, from
     * the top left), measured as {@link BoardFrames.Shown#measure} does, or with null takes the place away; saves the
     * review and says what was saved.
     */
    private void placeAt(int index, double[] imageAt) {
        if (current == null || current.blink == null || index >= current.blink.cutouts.size()) return;
        Shot shot = viewer.shots.get(index);
        shown = index;
        Board.Cutout c = current.blink.cutouts.get(index);
        String which = "Cut-out " + (index + 1);
        String told;
        if (imageAt == null) {
            if (review.position(current, index + 1) == null) return;
            review.setPosition(current, index + 1, null);
            told = which + ": your place was taken away.";
        } else {
            BoardFrames.Measured m = shot.cutout.measure(imageAt[0], imageAt[1]);
            BoardReview.Position place = new BoardReview.Position();
            place.session = c.session;
            place.frame = c.frame;
            place.stack = c.stack != null && !c.stack.isEmpty();
            place.x = Math.round(m.x() * 100) / 100.0;
            place.y = Math.round(m.y() * 100) / 100.0;
            place.centroid = m.centroid();
            place.snr = Double.isFinite(m.snr()) ? Math.round(m.snr() * 10) / 10.0 : null;
            review.setPosition(current, index + 1, place);
            told = m.centroid()
                    ? String.format(java.util.Locale.ROOT, "%s: the object measured at x %.2f, y %.2f (signal-to-noise %.1f).", which, place.x, place.y, m.snr())
                    : String.format(java.util.Locale.ROOT, "%s: no clear source at your click%s; the click itself is kept, at x %.2f, y %.2f.", which,
                            Double.isFinite(m.snr()) ? String.format(java.util.Locale.ROOT, " (signal-to-noise %.1f)", m.snr()) : "", place.x, place.y);
        }
        if (write()) saved.setText(told + " Saved to " + reviewFile.getName() + ".");
        updateDetail();
        viewer.repaint();
    }

    /** The place the user gave in the cut-out shown, for the text under it; empty when none. */
    private String placeText(int index) {
        BoardReview.Position p = current == null ? null : review.position(current, index + 1);
        if (p == null) return "";
        return String.format(java.util.Locale.ROOT, " · your place: %.2f, %.2f (%s)", p.x, p.y,
                p.centroid ? "centroid" + (p.snr == null ? "" : String.format(java.util.Locale.ROOT, ", SNR %.1f", p.snr)) : "your click");
    }

    /** What the centre marks of a cut-out mean, for the text under it; empty when there is nothing to tell apart. */
    private String legend(Shot shot) {
        if (shot.cutout == null || !centreMarks.isSelected() || shot.cutout.position() == null) return "";
        return switch (shot.cutout.position()) {
            case Board.PREDICTED -> " · dashed ticks: predicted" + (Double.isFinite(shot.cutout.uncertaintyPixels()) ? (Double.isFinite(shot.cutout.uncertaintyMinorPixels()) ? ", ellipse: its uncertainty" : ", circle: its uncertainty") : "");
            case Board.RECOVERED -> " · solid ticks: found, dashed: predicted";
            case Board.POSSIBLE -> " · solid amber ticks: possibly found, dashed: predicted";
            default -> "";
        };
    }

    /** Shows the next or previous cut-out alone; from the overview, the one last shown (the first at first). */
    private void step(int by) {
        int n = visible.size();
        if (n == 0) return;
        int at = Math.max(0, visible.indexOf(shown));
        showAlone(visible.get(inOverview() ? at : Math.floorMod(at + by, n)));
    }

    private void move(int by) {
        if (panels.isEmpty()) return;
        int index = Math.max(0, Math.min(panels.size() - 1, list.getSelectedIndex() + by));
        list.setSelectedIndex(index);
        list.ensureIndexIsVisible(index);
    }

    private int firstUnmarked(int after) {
        for (int k = 1; k <= panels.size(); k++) {
            int i = Math.floorMod(after + k, panels.size());
            BoardReview.Mark m = review.marks.get(panels.get(i).id);
            if (m == null || m.mark == null) return i;
        }
        return -1;
    }

    private void nextUnmarked() {
        int i = firstUnmarked(list.getSelectedIndex());
        if (i < 0) { saved.setText("Every panel is marked."); return; }
        list.setSelectedIndex(i);
        list.ensureIndexIsVisible(i);
    }

    // ---------------------------------------------------------------- marks

    private void mark(String mark) {
        if (current == null) return;
        commentTimer.stop();
        review.set(current, mark, comment.getText(), boardMarks);
        showMark(mark);
        outOfDate.setText(" ");
        write();
    }

    private void commentChanged() {
        if (!updatingControls && current != null) commentTimer.restart();
    }

    private void saveComment() {
        commentTimer.stop();
        if (current == null) return;
        BoardReview.Mark m = review.marks.get(current.id);
        String before = m == null || m.comment == null ? "" : m.comment;
        if (before.equals(comment.getText().strip())) return;
        String kept = m == null || m.mark == null || !boardMarks.contains(m.mark) ? null : m.mark;
        review.set(current, kept, comment.getText(), boardMarks);
        write();
    }

    /** Saves the review and says so (or why it could not); whether it was saved. */
    private boolean write() {
        review.board = file.getName();
        boolean written;
        try {
            review.write(reviewFile);
            saved.setText("Saved to " + reviewFile.getName() + " at " + LocalTime.now().format(CLOCK) + ".");
            saved.setForeground(UiStyle.helpColor());
            written = true;
        } catch (IOException failure) {
            saved.setText("Your mark could not be saved: " + failure.getMessage());
            saved.setForeground(ARTEFACT);
            written = false;
        }
        updateCounts();
        return written;
    }

    private static Color shade(int light, int dark) {
        Color background = UIManager.getColor("Panel.background");
        boolean darkTheme = background != null && (background.getRed() * 299 + background.getGreen() * 587 + background.getBlue() * 114) / 1000 < 128;
        return new Color(darkTheme ? dark : light);
    }

    private static Color color(String mark, Color otherwise) {
        return switch (mark == null ? "" : mark) {
            case BoardReview.REAL, Board.KEEP -> REAL;
            case BoardReview.ARTEFACT, Board.EXCLUDE -> ARTEFACT;
            case BoardReview.UNSURE -> UNSURE;
            default -> otherwise;
        };
    }

    // ---------------------------------------------------------------- the image

    /**
     * Draws a blink's overview, its cut-outs grouped by session under a heading each, or one cut-out (or the picture)
     * alone: fitted, or zoomed by whole factors (pixels stay square and sharp) and moved by dragging. In the overview a
     * click shows that cut-out alone; alone, a click gives the object's place there ({@link #placeAt}) and a right-click
     * takes it away.
     */
    private final class Viewer extends JPanel {
        List<Shot> shots = List.of();
        private String message;
        /** Where each cut-out was last drawn: its index, its image's corner and size on screen, and its scale. */
        private record Placed(int index, int x, int y, int w, int h, double scale) { }
        private final List<Placed> placed = new ArrayList<>();
        /** The zoom of a cut-out shown alone, in screen pixels per image pixel; 0 fits it to the window. */
        private double zoom;
        /** The view's centre, in image pixels from the image's centre. */
        private double panX, panY;
        /** The scale the cut-out alone was last drawn at, which zooming starts from. */
        private double drawnScale = 1;
        /** Where a press started and the view then; a drag once the pointer has moved a few pixels. */
        private java.awt.Point pressedAt;
        private double pressedPanX, pressedPanY;
        private boolean dragged;

        Viewer() {
            setPreferredSize(new Dimension(UiStyle.space(520), UiStyle.space(380)));
            getAccessibleContext().setAccessibleName("Board picture or cut-outs");
            setToolTipText("");
            var mouse = new java.awt.event.MouseAdapter() {
                @Override public void mousePressed(java.awt.event.MouseEvent e) {
                    pressedAt = e.getPoint();
                    pressedPanX = panX;
                    pressedPanY = panY;
                    dragged = false;
                }

                @Override public void mouseDragged(java.awt.event.MouseEvent e) {
                    if (pressedAt == null || inOverview() || shots.isEmpty()) return;
                    int dx = e.getX() - pressedAt.x, dy = e.getY() - pressedAt.y;
                    if (!dragged && Math.hypot(dx, dy) < UiStyle.space(4)) return;
                    dragged = true;
                    if (zoom <= 0) zoom = drawnScale;
                    panX = pressedPanX - dx / drawnScale;
                    panY = pressedPanY - dy / drawnScale;
                    setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.MOVE_CURSOR));
                    repaint();
                }

                @Override public void mouseReleased(java.awt.event.MouseEvent e) {
                    boolean click = pressedAt != null && !dragged;
                    pressedAt = null;
                    dragged = false;
                    pointer(e.getX(), e.getY());
                    if (!click) return;
                    for (Placed p : placed) {
                        if (e.getX() < p.x() || e.getY() < p.y() || e.getX() >= p.x() + p.w() || e.getY() >= p.y() + p.h()) continue;
                        if (inOverview()) { showAlone(p.index()); return; }
                        Shot shot = p.index() < shots.size() ? shots.get(p.index()) : null;
                        if (shot == null || shot.cutout == null) return;
                        placeAt(p.index(), javax.swing.SwingUtilities.isRightMouseButton(e) ? null
                                : new double[]{(e.getX() - p.x()) / p.scale(), (e.getY() - p.y()) / p.scale()});
                        return;
                    }
                }

                @Override public void mouseMoved(java.awt.event.MouseEvent e) {
                    pointer(e.getX(), e.getY());
                }

                @Override public void mouseWheelMoved(java.awt.event.MouseWheelEvent e) {
                    if (e.getWheelRotation() != 0) zoomBy(e.getWheelRotation() < 0 ? 1 : -1, e.getX(), e.getY());
                }
            };
            addMouseListener(mouse);
            addMouseMotionListener(mouse);
            addMouseWheelListener(mouse);
        }

        /** What a click does where the pointer is, as a cursor. */
        private void pointer(int x, int y) {
            Placed over = at(x, y);
            setCursor(java.awt.Cursor.getPredefinedCursor(over == null ? java.awt.Cursor.DEFAULT_CURSOR
                    : inOverview() ? java.awt.Cursor.HAND_CURSOR : java.awt.Cursor.CROSSHAIR_CURSOR));
        }

        private Placed at(int x, int y) {
            for (Placed p : placed) {
                if (x >= p.x() && y >= p.y() && x < p.x() + p.w() && y < p.y() + p.h()
                        && p.index() < shots.size() && shots.get(p.index()).cutout != null) return p;
            }
            return null;
        }

        @Override public String getToolTipText(java.awt.event.MouseEvent e) {
            if (at(e.getX(), e.getY()) == null) return null;
            return inOverview() ? "Click to see this cut-out alone."
                    : "Click on the object to give its place here; right-click takes it away. Drag to move, wheel to zoom.";
        }

        void show(List<Shot> shots, String message) {
            this.shots = shots;
            this.message = message;
            repaint();
        }

        /** Fits the next cut-out shown alone to the window. */
        void resetZoom() {
            zoom = 0;
            panX = panY = 0;
        }

        /** Fits the cut-out shown alone to the window. */
        void fit() {
            resetZoom();
            repaint();
        }

        /**
         * Zooms the cut-out shown alone one step in (direction 1) or out (-1): by whole factors from 1, by halves
         * below, keeping the image point under ({@code atX}, {@code atY}) in place (the view's centre when NaN).
         */
        void zoomBy(int direction, double atX, double atY) {
            if (inOverview() || shots.isEmpty()) return;
            BufferedImage image = shots.get(Math.min(shown, shots.size() - 1)).image(stretch);
            if (image == null) return;
            double from = drawnScale;
            double to = direction > 0
                    ? (from < 1 - 1e-9 ? Math.min(1, from * 2) : Math.floor(from + 1e-9) + 1)
                    : (from > 1 + 1e-9 ? Math.ceil(from - 1e-9) - 1 : from / 2);
            to = Math.max(1.0 / 16, Math.min(64, to));
            if (Math.abs(to - from) < 1e-9) return;
            double cx = getWidth() / 2.0, cy = getHeight() / 2.0;
            double mx = Double.isNaN(atX) ? cx : atX, my = Double.isNaN(atY) ? cy : atY;
            // The image point under the pointer stays there.
            double x0 = cx - (image.getWidth() / 2.0 + panX) * from, y0 = cy - (image.getHeight() / 2.0 + panY) * from;
            double ix = (mx - x0) / from, iy = (my - y0) / from;
            panX = (cx - (mx - ix * to)) / to - image.getWidth() / 2.0;
            panY = (cy - (my - iy * to)) / to - image.getHeight() / 2.0;
            zoom = to;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setColor(UIManager.getColor("Panel.background").darker());
            g2.fillRect(0, 0, getWidth(), getHeight());
            g2.setColor(UiStyle.imageTextColor());
            placed.clear();
            if (shots.isEmpty() || visible.isEmpty()) {
                if (message != null) g2.drawString(message, UiStyle.space(12), UiStyle.space(24));
                g2.dispose();
                return;
            }
            if (inOverview() && current != null && current.blink != null) {
                paintOverview(g2);
            } else {
                int i = Math.min(shown, shots.size() - 1);
                paintAlone(g2, i, shots.get(i));
            }
            g2.dispose();
        }

        /**
         * Every cut-out, each session's under its heading (the session and what was found there). The sessions' blocks
         * fill rows of one or more blocks, in order; the number of blocks per row and of cut-outs per block row are
         * chosen so the cut-outs are as large as the window allows.
         */
        private void paintOverview(Graphics2D g2) {
            // Each session's cut-outs worth showing.
            List<BoardText.Group> groups = new ArrayList<>();
            List<List<Integer>> members = new ArrayList<>();
            for (BoardText.Group group : BoardText.groups(current.blink)) {
                List<Integer> in = new ArrayList<>();
                for (int i = group.from(); i < group.to(); i++) if (visible.contains(i)) in.add(i);
                if (in.isEmpty()) continue;
                groups.add(new BoardText.Group(group.session(), in.getFirst(), in.getFirst() + in.size()));
                members.add(in);
            }
            var metrics = g2.getFontMetrics();
            int pad = UiStyle.space(4), heading = metrics.getHeight() + UiStyle.space(4), caption = metrics.getHeight() + 2;
            int gap = UiStyle.space(10);
            int widest = groups.stream().mapToInt(BoardText.Group::size).max().orElse(1);
            int blocks = 1, columns = 1;
            double best = -1;
            for (int b = 1; b <= groups.size(); b++) {
                // Blocks side by side only where their headings still have room.
                if (b > 1 && (getWidth() - (b - 1) * gap) / b < UiStyle.space(220)) break;
                for (int c = 1; c <= widest; c++) {
                    int blockRows = (groups.size() + b - 1) / b, cellRows = 0;
                    for (int r = 0; r < blockRows; r++) {
                        int most = 0;
                        for (int k = r * b; k < Math.min(groups.size(), (r + 1) * b); k++) most = Math.max(most, (groups.get(k).size() + c - 1) / c);
                        cellRows += most;
                    }
                    double cellW = (getWidth() - (b - 1) * gap) / (double) (b * c);
                    double cellH = (getHeight() - blockRows * heading) / (double) Math.max(1, cellRows);
                    double side = Math.min(cellW - 2 * pad, cellH - 2 * pad - caption);
                    if (side > best + 0.5) { best = side; blocks = b; columns = c; }
                }
            }
            int blockRows = (groups.size() + blocks - 1) / blocks, cellRows = 0;
            int[] rowsOf = new int[blockRows];
            for (int r = 0; r < blockRows; r++) {
                for (int k = r * blocks; k < Math.min(groups.size(), (r + 1) * blocks); k++) {
                    rowsOf[r] = Math.max(rowsOf[r], (groups.get(k).size() + columns - 1) / columns);
                }
                cellRows += rowsOf[r];
            }
            int blockW = (getWidth() - (blocks - 1) * gap) / blocks, cellW = blockW / columns;
            int cellH = Math.max(1, (getHeight() - blockRows * heading) / Math.max(1, cellRows));
            int top = 0;
            for (int r = 0; r < blockRows; r++) {
                for (int k = r * blocks; k < Math.min(groups.size(), (r + 1) * blocks); k++) {
                    BoardText.Group group = groups.get(k);
                    int left = (k - r * blocks) * (blockW + gap);
                    BoardText.Status status = BoardText.status(current, current.blink.cutouts.get(group.from()));
                    g2.setColor(status == null ? UIManager.getColor("Label.foreground") : tone(status.tone));
                    g2.drawString(fit(metrics, BoardText.heading(current, group), blockW - 2 * pad), left + pad, top + metrics.getAscent() + UiStyle.space(2));
                    for (int i = 0; i < group.size(); i++) {
                        int index = members.get(k).get(i);
                        Rectangle cell = new Rectangle(left + (i % columns) * cellW, top + heading + (i / columns) * cellH, cellW, cellH);
                        paintCell(g2, index, shots.get(index), cell, index == shown);
                    }
                }
                top += heading + rowsOf[r] * cellH;
            }
        }

        /** Text shortened with an ellipsis to fit a width. */
        private String fit(java.awt.FontMetrics metrics, String text, int room) {
            if (metrics.stringWidth(text) <= room) return text;
            while (!text.isEmpty() && metrics.stringWidth(text + "…") > room) text = text.substring(0, text.length() - 1);
            return text + "…";
        }

        /**
         * The centre marks: solid ticks from the left and above at a place measured (detected or found; amber when only
         * possibly found), and dashed amber ticks from the right and below at the orbit's prediction, with a dashed
         * circle of its uncertainty. The two sets point from opposite sides, so they stay apart when close.
         */
        private void paintMarks(Graphics2D g2, BoardFrames.Shown s, int x, int y, int w, int h, double scale) {
            Graphics2D g = (Graphics2D) g2.create();
            g.clipRect(x, y, w, h);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            float width = Math.max(1.5f, UiStyle.space(2));
            BasicStroke solid = new BasicStroke(width);
            BasicStroke dashed = new BasicStroke(width, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f,
                    new float[]{UiStyle.space(5), UiStyle.space(3)}, 0f);
            double gap = Math.max(UiStyle.space(8), 3 * scale), len = UiStyle.space(13);
            double cx = x + s.centreX() * scale, cy = y + s.centreY() * scale;
            boolean predictedOnly = Board.PREDICTED.equals(s.position());
            double px = predictedOnly ? cx : x + s.predictedX() * scale, py = predictedOnly ? cy : y + s.predictedY() * scale;
            if (!predictedOnly) {
                g.setColor(Board.POSSIBLE.equals(s.position()) ? PREDICTION : MEASURED);
                g.setStroke(solid);
                g.draw(new Line2D.Double(cx - gap - len, cy, cx - gap, cy));
                g.draw(new Line2D.Double(cx, cy - gap - len, cx, cy - gap));
            }
            if (Double.isFinite(px) && Double.isFinite(py)) {
                g.setColor(PREDICTION);
                g.setStroke(dashed);
                g.draw(new Line2D.Double(px + gap, py, px + gap + len, py));
                g.draw(new Line2D.Double(px, py + gap, px, py + gap + len));
                double r = s.uncertaintyPixels() * scale;
                if (r > gap + len) {
                    double minor = Double.isFinite(s.uncertaintyMinorPixels()) ? s.uncertaintyMinorPixels() * scale : r;
                    // The image's rows run up the frame, so a frame angle towards +y turns the other way on screen.
                    Graphics2D e = (Graphics2D) g.create();
                    e.rotate(-Math.toRadians(s.uncertaintyAngleDegrees()), px, py);
                    e.draw(new Ellipse2D.Double(px - r, py - minor, 2 * r, 2 * minor));
                    e.dispose();
                }
            }
            g.dispose();
        }

        /** The place the user gave in a cut-out: a green ring around it, wider than the object, so the object stays clear. */
        private void paintPlace(Graphics2D g2, BoardFrames.Shown s, BoardReview.Position place, int x, int y, int w, int h, double scale) {
            double[] at = s.toImage(place.x, place.y);
            Graphics2D g = (Graphics2D) g2.create();
            g.clipRect(x, y, w, h);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(PLACE);
            g.setStroke(new BasicStroke(Math.max(1.5f, UiStyle.space(2))));
            double r = Math.max(UiStyle.space(7), 1.5 * s.starWidth() * scale);
            g.draw(new Ellipse2D.Double(x + at[0] * scale - r, y + at[1] * scale - r, 2 * r, 2 * r));
            g.dispose();
        }

        /** One cut-out of the overview in its cell, with its short caption (the time, or the stack) under it. */
        private void paintCell(Graphics2D g2, int index, Shot shot, Rectangle cell, boolean highlighted) {
            int pad = UiStyle.space(4);
            var metrics = g2.getFontMetrics();
            BufferedImage image = shot.image(stretch);
            if (image == null) {
                g2.setColor(ARTEFACT);
                g2.drawString(fit(metrics, shot.problem == null ? "Not available" : shot.problem, cell.width - 2 * pad),
                        cell.x + pad, cell.y + pad + metrics.getAscent());
                return;
            }
            int caption = metrics.getHeight() + 2;
            double fit = Math.min((cell.width - 2.0 * pad) / image.getWidth(), (cell.height - 2.0 * pad - caption) / image.getHeight());
            double scale = fit >= 1 ? Math.floor(fit) : fit;
            int w = (int) Math.round(image.getWidth() * scale), h = (int) Math.round(image.getHeight() * scale);
            int x = cell.x + (cell.width - w) / 2, y = cell.y + pad + Math.max(0, (cell.height - 2 * pad - caption - h) / 2);
            draw(g2, index, shot, image, x, y, w, h, scale);
            if (highlighted) {
                g2.setColor(UIManager.getColor("Component.focusColor") == null ? Color.ORANGE : UIManager.getColor("Component.focusColor"));
                g2.setStroke(new BasicStroke(2));
                g2.drawRect(x - 2, y - 2, w + 3, h + 3);
            }
            Board.Cutout c = current.blink.cutouts.get(index);
            String text = BoardText.caption(c) + (review.position(current, index + 1) != null ? " · your place" : "");
            g2.setColor(UiStyle.imageTextColor());
            String shortened = fit(metrics, text, cell.width - 2 * pad);
            g2.drawString(shortened, cell.x + (cell.width - metrics.stringWidth(shortened)) / 2, y + h + metrics.getAscent() + 2);
        }

        /** The cut-out (or picture) shown alone: fitted, or at the user's zoom around the user's centre. */
        private void paintAlone(Graphics2D g2, int index, Shot shot) {
            int pad = UiStyle.space(6);
            BufferedImage image = shot.image(stretch);
            if (image == null) {
                g2.setColor(ARTEFACT);
                g2.drawString(shot.problem == null ? "Not available" : shot.problem, pad, pad + UiStyle.space(14));
                return;
            }
            double fit = Math.min((getWidth() - 2.0 * pad) / image.getWidth(), (getHeight() - 2.0 * pad) / image.getHeight());
            double scale = zoom > 0 ? zoom : fit >= 1 ? Math.floor(fit) : fit;
            if (zoom <= 0) { panX = 0; panY = 0; }
            drawnScale = scale;
            int w = (int) Math.round(image.getWidth() * scale), h = (int) Math.round(image.getHeight() * scale);
            int x = (int) Math.round(getWidth() / 2.0 - (image.getWidth() / 2.0 + panX) * scale);
            int y = (int) Math.round(getHeight() / 2.0 - (image.getHeight() / 2.0 + panY) * scale);
            draw(g2, index, shot, image, x, y, w, h, scale);
        }

        /** Draws an image at a place and scale, with its centre marks and the user's place, and keeps where it is. */
        private void draw(Graphics2D g2, int index, Shot shot, BufferedImage image, int x, int y, int w, int h, double scale) {
            // Enlarged by a whole factor with sharp pixels (cut-outs stay square), reduced smoothly.
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, scale >= 1
                    ? RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR : RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g2.drawImage(image, x, y, w, h, null);
            if (Double.isNaN(shot.centreX())) return;
            if (centreMarks.isSelected()) paintMarks(g2, shot.cutout, x, y, w, h, scale);
            placed.add(new Placed(index, x, y, w, h, scale));
            BoardReview.Position place = current == null ? null : review.position(current, index + 1);
            if (place != null) paintPlace(g2, shot.cutout, place, x, y, w, h, scale);
        }
    }

    // ---------------------------------------------------------------- recent boards

    private static Preferences preferences() {
        return Preferences.userNodeForPackage(BoardWindow.class);
    }

    /** The recently opened boards that still exist, newest first. */
    static List<File> recentBoards() {
        List<File> out = new ArrayList<>();
        String saved = preferences().get(RECENT_KEY, "");
        for (String line : saved.split("\n")) {
            if (line.isBlank()) continue;
            File f = new File(line);
            if (f.isFile()) out.add(f);
        }
        return out;
    }

    private static void remember(File file) {
        LinkedHashMap<String, Boolean> order = new LinkedHashMap<>();
        order.put(file.getAbsolutePath(), true);
        for (File f : recentBoards()) order.putIfAbsent(f.getAbsolutePath(), true);
        preferences().put(RECENT_KEY, String.join("\n", order.keySet().stream().limit(RECENT_LIMIT).toList()));
    }

    /** Forgets the recent boards. */
    static void clearRecent() {
        preferences().remove(RECENT_KEY);
    }

    /** A board's name for menus: its title, else its file name, with its folder. */
    static String describe(File file) {
        String name = file.getName().endsWith(Board.SUFFIX) ? file.getName().substring(0, file.getName().length() - Board.SUFFIX.length()) : file.getName();
        try {
            Board b = Board.read(file);
            if (b.title != null && !b.title.isBlank()) name = b.title;
        } catch (IOException unreadable) {
            // the file name is enough
        }
        File folder = file.getAbsoluteFile().getParentFile();
        File above = folder == null ? null : folder.getParentFile();
        String where = folder == null ? "" : (above != null && folder.getName().equals("boards") ? above.getName() + "/boards" : folder.getName());
        return name + " — " + where;
    }

}
