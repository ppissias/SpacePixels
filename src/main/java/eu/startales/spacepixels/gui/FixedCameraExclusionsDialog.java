/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.detection.ExcludedAreas;
import eu.startales.spacepixels.transients.TransientExcludedAreas;
import eu.startales.spacepixels.transients.TransientSampleFrames;
import eu.startales.spacepixels.transients.TransientSuggestions;
import io.github.ppissias.jtransient.engine.ExcludedArea;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSlider;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Insets;
import java.awt.Point;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Draws the excluded areas of a fixed-camera run on one of its frames: a drag marks a rectangle, and rectangles may
 * overlap. The areas are saved as {@value #FILE_NAME} beside the frames, in the format of a report's suggested areas,
 * and the file is handed to the fixed-camera window. The areas a report suggests are offered on the same picture, to be
 * left out or ignored one by one or all together; nothing is left out by itself. Frames are read and decoded off the
 * event thread, one at a time; everything else runs on it.
 */
class FixedCameraExclusionsDialog extends JDialog {
    /** The drawn areas' file in the source folder; the reports' suggestions have another name and are never replaced. */
    static final String FILE_NAME = "fixed_camera_excluded_areas.json";
    private static final Color PROBLEM = new Color(0xE57373);
    private static final String TITLE = "Draw excluded areas";

    private final File folder;
    private final String sirilPath;
    private final Consumer<File> chosen;
    private final ExecutorService reader = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "fixed-camera-sample-frame");
        thread.setDaemon(true);
        return thread;
    });
    /** The frames open now; used on the reader's thread only. */
    private TransientSampleFrames open;
    /** The number of the newest load, so that an earlier one that ends later is not shown. */
    private int loadNumber;

    final FrameView view = new FrameView();
    final JSlider slider = new JSlider(0, 0, 0);
    final JButton previous = new JButton("Previous");
    final JButton next = new JButton("Next");
    final JButton openImage = new JButton("Open image…");
    final JButton removeAll = new JButton("Remove all");
    final JButton save = new JButton("Save and use");
    final JButton cancel = new JButton("Cancel");
    final JLabel frameLabel = new JLabel(" ");
    final JLabel summary = new JLabel(" ");
    final WrappingHelpLabel note = new WrappingHelpLabel(" ", 260);
    private final JLabel cursor = new JLabel(" ");
    private final JPanel list = new JPanel();
    /** The frame the slider was last set to by a loaded picture, so that setting it does not load the frame again. */
    private boolean settingSlider;

    /** The areas in the size of the frames; empty with size 0 x 0 until the first picture is shown. */
    private ExcludedAreas areas = ExcludedAreas.none(0, 0);
    /** A file with areas; those of the first one for the size of the first picture are taken over. */
    private record Loaded(File file, TransientExcludedAreas areas) {
        /** A file may leave its size out; its areas are then for these frames. */
        boolean fits(int width, int height) {
            return (areas.width == 0 || areas.width == width) && (areas.height == 0 || areas.height == height);
        }
    }

    private final List<Loaded> waiting = new ArrayList<>();
    /** Why a file's areas are not shown, or null. */
    private String areasProblem;
    private File loadedFrom;
    private boolean changed;

    /** One area of the report's suggestions: open until it is left out or ignored. */
    private static final class Offer {
        final ExcludedArea area;
        final String effect;
        boolean ignored, accepted;

        Offer(ExcludedArea area, String effect) {
            this.area = area;
            this.effect = effect;
        }
    }

    /** The suggestions of a report, or null when there are none; taken over with the first picture's size. */
    private final TransientSuggestions suggestions;
    private final List<Offer> offers = new ArrayList<>();
    /** The suggestions still open, in the order they are drawn and listed. */
    private List<Offer> openOffers = List.of();
    final JButton acceptAll = new JButton("Accept all");
    final JLabel offersTitle = new JLabel(" ");
    private final JPanel offerList = new JPanel();
    private final JPanel offerBox = new JPanel();

    /** A window without suggestions; see the other constructor. */
    FixedCameraExclusionsDialog(Window owner, File source, File current, String sirilPath, Consumer<File> chosen) {
        this(owner, source, current, sirilPath, chosen, null);
    }

    /**
     * @param owner the fixed-camera window
     * @param source the source folder, or null when none is chosen yet: an image is then opened by hand
     * @param current the exclusions file in use, whose areas are shown for editing; for null, or when its areas are for
     *                frames of another size, those saved in the source folder are shown
     * @param sirilPath the Siril executable that decodes camera RAW frames, or blank
     * @param chosen receives the saved file, or null when no area is left
     * @param suggestions the areas a report suggests, offered on the picture, or null
     */
    FixedCameraExclusionsDialog(Window owner, File source, File current, String sirilPath, Consumer<File> chosen,
                                TransientSuggestions suggestions) {
        super(owner, TITLE, ModalityType.APPLICATION_MODAL);
        this.suggestions = suggestions;
        this.folder = source;
        this.sirilPath = sirilPath;
        this.chosen = chosen;
        AppIcon.apply(this);
        buildContent();
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) { cancelDrawing(); }
        });
        getRootPane().registerKeyboardAction(e -> cancelDrawing(), KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        ViewerSupport.bindZoomKeys(getRootPane(), view);
        readAreas(current);
        refresh();
        if (source != null && source.isDirectory()) openFrames(source);
        else view.setPlaceholder("Open an image from the camera to draw on it.");
        pack();
        WindowSizing.install(this, 900, 560);
        setLocationRelativeTo(owner);
    }

    private void buildContent() {
        view.setPreferredSize(new Dimension(UiStyle.space(900), UiStyle.space(600)));
        view.setCursorListener(pixel -> showCursor(pixel));
        slider.setEnabled(false);
        slider.setToolTipText("Choose the frame to draw on. The areas are left out in every frame.");
        slider.getAccessibleContext().setAccessibleName("Frame to draw on");
        slider.addChangeListener(e -> {
            if (!settingSlider && !slider.getValueIsAdjusting()) loadFrame(slider.getValue());
        });
        previous.addActionListener(e -> slider.setValue(slider.getValue() - 1));
        next.addActionListener(e -> slider.setValue(slider.getValue() + 1));
        previous.setEnabled(false);
        next.setEnabled(false);
        openImage.setToolTipText("Draw on another image from the same camera, of the same size as the frames.");
        openImage.addActionListener(e -> {
            JFileChooser chooser = WindowSizing.fileChooser(folder);
            chooser.setDialogTitle("Open an image to draw on");
            if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) openFrames(chooser.getSelectedFile());
        });
        JPanel controls = new JPanel(new WrapLayout(FlowLayout.LEFT, UiStyle.space(8), UiStyle.space(4)));
        for (JComponent c : new JComponent[]{previous, slider, next, openImage, ViewerSupport.zoomControl(view), frameLabel}) {
            controls.add(c);
        }

        removeAll.setToolTipText("Remove every area.");
        removeAll.addActionListener(e -> change(areas.cleared()));
        summary.setForeground(UiStyle.helpColor());
        note.setForeground(PROBLEM);
        note.setVisible(false);
        list.setLayout(new BoxLayout(list, BoxLayout.Y_AXIS));
        WrappingHelpLabel help = new WrappingHelpLabel("Drag on the image to mark an area that is left out of the search "
                + "in every frame, such as trees, a roof or a lamp. Areas may overlap. Drag an edge or a corner to resize one."
                + "<br><br>Right-click an area to remove it. The wheel zooms and a right-drag moves the image.", 260);
        buildOffers();
        JPanel top = new JPanel();
        top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
        for (JComponent c : new JComponent[]{help, note, offerBox, summary, removeAll}) {
            c.setAlignmentX(Component.LEFT_ALIGNMENT);
            top.add(c);
            top.add(Box.createVerticalStrut(UiStyle.space(8)));
        }
        JPanel listTop = new JPanel(new BorderLayout());
        listTop.add(list, BorderLayout.NORTH);
        JScrollPane scroll = new JScrollPane(listTop);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getVerticalScrollBar().setUnitIncrement(UiStyle.space(16));
        JPanel side = new JPanel(new BorderLayout(0, UiStyle.space(4)));
        side.setBorder(BorderFactory.createEmptyBorder(UiStyle.space(8), UiStyle.space(12), UiStyle.space(8), UiStyle.space(12)));
        side.setPreferredSize(new Dimension(UiStyle.space(300), UiStyle.space(200)));
        side.add(top, BorderLayout.NORTH);
        side.add(scroll, BorderLayout.CENTER);

        save.setToolTipText("Save the areas beside the frames and use them for the next run.");
        save.addActionListener(e -> saveAndUse());
        cancel.addActionListener(e -> cancelDrawing());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, UiStyle.space(8), 0));
        buttons.add(cancel);
        buttons.add(save);
        JPanel bottom = new JPanel(new BorderLayout());
        bottom.setBorder(BorderFactory.createEmptyBorder(UiStyle.space(8), UiStyle.space(12), UiStyle.space(8), UiStyle.space(4)));
        bottom.add(cursor, BorderLayout.CENTER);
        bottom.add(buttons, BorderLayout.EAST);

        JPanel content = new JPanel(new BorderLayout());
        content.add(WindowSizing.viewerControls(controls), BorderLayout.NORTH);
        content.add(view, BorderLayout.CENTER);
        content.add(side, BorderLayout.EAST);
        content.add(bottom, BorderLayout.SOUTH);
        setContentPane(content);
    }

    /** The part of the side panel that lists a report's suggestions; hidden while none is open. */
    private void buildOffers() {
        offerBox.setLayout(new BoxLayout(offerBox, BoxLayout.Y_AXIS));
        offersTitle.setFont(UiStyle.sectionFont());
        offersTitle.setForeground(OverlayStyle.SUGGESTED_LINE);
        WrappingHelpLabel text = new WrappingHelpLabel("False alarms keep coming back in the dashed boxes. Click a box to leave it "
                + "out. Nothing is searched there afterwards, so check what it hides.", 260);
        acceptAll.setToolTipText("Leave out every suggested area.");
        acceptAll.addActionListener(e -> accept(openOffers));
        offerList.setLayout(new BoxLayout(offerList, BoxLayout.Y_AXIS));
        for (JComponent c : new JComponent[]{offersTitle, text, offerList, acceptAll}) {
            c.setAlignmentX(Component.LEFT_ALIGNMENT);
            offerBox.add(c);
            offerBox.add(Box.createVerticalStrut(UiStyle.space(6)));
        }
        offerBox.setVisible(false);
    }

    /** Offers the report's suggestions that no area covers yet, when they are for frames of this size. */
    private void takeSuggestions(int width, int height) {
        if (suggestions == null || suggestions.width() != width || suggestions.height() != height) return;
        for (TransientSuggestions.Area suggested : suggestions.areas()) {
            // The constructor clips the rectangle to the frame.
            for (ExcludedArea area : new ExcludedAreas(width, height,
                    ExcludedAreas.fromRectangles(List.of(suggested.rectangle()))).areas()) {
                offers.add(new Offer(area, suggested.effect()));
            }
        }
    }

    /** Whether one of the areas covers this one. */
    private boolean covered(ExcludedArea a) {
        return areas.areas().stream().anyMatch(b -> b.x() <= a.x() && b.y() <= a.y()
                && b.x() + b.width() >= a.x() + a.width() && b.y() + b.height() >= a.y() + a.height());
    }

    private void accept(List<Offer> accepted) {
        ExcludedAreas now = areas;
        for (Offer offer : accepted) {
            offer.accepted = true;
            now = now.with(offer.area);
        }
        change(now);
    }

    /** Whether a suggestion still waits for an answer. An accepted one may be resized; removed again, it comes back. */
    private boolean isOpen(Offer offer) {
        return !offer.ignored && !covered(offer.area) && !(offer.accepted && areas.areas().stream().anyMatch(a ->
                a.x() < offer.area.x() + offer.area.width() && offer.area.x() < a.x() + a.width()
                        && a.y() < offer.area.y() + offer.area.height() && offer.area.y() < a.y() + a.height()));
    }

    /** Lists the open suggestions and offers them on the picture. */
    private void refreshOffers() {
        openOffers = offers.stream().filter(this::isOpen).toList();
        view.setSuggestedAreas(openOffers.stream().map(offer -> new FrameView.SuggestedArea(offer.area, offer.effect)).toList());
        offerBox.setVisible(!openOffers.isEmpty());
        offersTitle.setText("Suggested areas (" + openOffers.size() + ")");
        offerList.removeAll();
        for (Offer offer : openOffers) {
            JButton use = new JButton("Leave out");
            use.addActionListener(e -> accept(List.of(offer)));
            JButton ignore = new JButton("Ignore");
            ignore.addActionListener(e -> {
                offer.ignored = true;
                refresh();
            });
            JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, UiStyle.space(4), 0));
            for (JButton b : new JButton[]{use, ignore}) {
                b.setMargin(new Insets(0, UiStyle.space(6), 0, UiStyle.space(6)));
                b.getAccessibleContext().setAccessibleName(b.getText() + " the area " + place(offer.area));
                buttons.add(b);
            }
            JPanel row = new JPanel(new BorderLayout());
            row.setAlignmentX(Component.LEFT_ALIGNMENT);
            JLabel text = new JLabel(offer.effect);
            text.setToolTipText(place(offer.area));
            row.add(text, BorderLayout.NORTH);
            row.add(buttons, BorderLayout.WEST);
            row.setBorder(BorderFactory.createEmptyBorder(UiStyle.space(2), 0, UiStyle.space(4), 0));
            offerList.add(row);
        }
        offerBox.revalidate();
        offerBox.repaint();
    }

    private static String place(ExcludedArea area) {
        return String.format(Locale.ROOT, "x %d–%d, y %d–%d", area.x(), area.x() + area.width() - 1,
                area.y(), area.y() + area.height() - 1);
    }

    /** Reads the areas in use and an earlier drawing for the folder, to go on from the first that fits the frames. */
    private void readAreas(File current) {
        File own = folder == null ? null : new File(folder, FILE_NAME);
        for (File file : new File[]{current, own}) {
            if (file == null || !file.isFile() || file == own && own.equals(current)) continue;
            try {
                waiting.add(new Loaded(file, TransientExcludedAreas.read(file)));
            } catch (IOException | IllegalArgumentException unreadable) {
                if (areasProblem == null) {
                    areasProblem = "The areas of " + file.getName() + " could not be read: " + unreadable.getMessage();
                    showNote(areasProblem);
                }
            }
        }
    }

    /** Opens a folder's frames, or one image, and shows the one to start with. */
    final void openFrames(File source) {
        int number = startLoad("Reading the frames…");
        reader.execute(() -> {
            try {
                TransientSampleFrames frames = TransientSampleFrames.open(source, sirilPath);
                if (open != null) open.close();
                open = frames;
                int first = frames.first();
                announceDecoding(number, first);
                load(number, first);
            } catch (IOException | RuntimeException failure) {
                failed(number, failure);
            }
        });
    }

    private void loadFrame(int index) {
        int number = startLoad("Reading the frame…");
        reader.execute(() -> {
            if (open == null) return;
            try {
                announceDecoding(number, index);
                load(number, index);
            } catch (IOException | RuntimeException failure) {
                failed(number, failure);
            }
        });
    }

    private int startLoad(String text) {
        frameLabel.setText(text);
        view.setPlaceholder(text);
        return ++loadNumber;
    }

    /** On the reader's thread: says that Siril is decoding, as that takes a few seconds. */
    private void announceDecoding(int number, int index) {
        if (!open.needsDecoding(index)) return;
        SwingUtilities.invokeLater(() -> {
            if (number != loadNumber) return;
            frameLabel.setText("Siril is decoding a camera RAW frame…");
            view.setPlaceholder("Siril is decoding a camera RAW frame…");
        });
    }

    /** On the reader's thread: loads a frame and shows it, unless another was asked for meanwhile. */
    private void load(int number, int index) throws IOException {
        TransientSampleFrames frames = open;
        BufferedImage picture = frames.load(index);
        int count = frames.size();
        String label = "Frame " + index + " (" + (index + 1) + " of " + count + ") · " + frames.time(index) + " · "
                + frames.fileName(index);
        SwingUtilities.invokeLater(() -> {
            if (number == loadNumber) show(picture, index, count, label);
        });
    }

    private void failed(int number, Exception failure) {
        SwingUtilities.invokeLater(() -> {
            if (number != loadNumber) return;
            frameLabel.setText(" ");
            view.setPlaceholder("No frame to show. Open an image from the camera to draw on it.");
            showNote("The frame could not be shown: "
                    + (failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage()));
        });
    }

    private void show(BufferedImage picture, int index, int count, String label) {
        int width = picture.getWidth(), height = picture.getHeight();
        if (areas.width() > 0 && !areas.fits(width, height)) {
            frameLabel.setText(" ");
            showNote("That image is " + width + " × " + height + " px, and the frames are " + areas.width() + " × "
                    + areas.height() + " px. Areas drawn on it would not match the frames.");
            return;
        }
        showNote(null);
        if (areas.width() == 0) takeWaitingAreas(width, height);
        settingSlider = true;
        slider.setMaximum(count - 1);
        slider.setValue(index);
        settingSlider = false;
        slider.setEnabled(count > 1);
        previous.setEnabled(index > 0);
        next.setEnabled(index < count - 1);
        frameLabel.setText(label);
        view.showPicture(picture);
        view.setExcludedAreaEditing(new FrameView.ExcludedAreaEditing() {
            @Override public void drawn(ExcludedArea area) { change(areas.with(area)); }

            @Override public void removeAt(int at) { if (at >= 0 && at < areas.areas().size()) change(areas.without(at)); }

            @Override public boolean resizes() { return true; }

            @Override public void resized(int at, ExcludedArea area) { change(areas.replacing(at, area)); }

            @Override public void suggestionClicked(int at) { if (at < openOffers.size()) accept(List.of(openOffers.get(at))); }
        });
        refresh();
    }

    /** The first picture gives the frame size; the areas read before are taken over when they are for that size. */
    private void takeWaitingAreas(int width, int height) {
        areas = ExcludedAreas.none(width, height);
        takeSuggestions(width, height);
        for (Loaded loaded : waiting) {
            if (loaded.fits(width, height)) {
                areas = new ExcludedAreas(width, height, ExcludedAreas.fromRectangles(loaded.areas.rectangles));
                loadedFrom = loaded.file;
                break;
            }
            if (areasProblem == null) {
                areasProblem = "The areas of " + loaded.file.getName() + " are for " + loaded.areas.width + " × "
                        + loaded.areas.height + " px frames, so they are not shown on these frames of " + width + " × "
                        + height + " px.";
            }
        }
        waiting.clear();
        if (areasProblem != null) showNote(areasProblem);
    }

    private void change(ExcludedAreas now) {
        areas = now;
        changed = true;
        refresh();
    }

    /** The areas drawn so far. */
    ExcludedAreas areas() {
        return areas;
    }

    private void refresh() {
        List<ExcludedArea> all = areas.areas();
        view.setExcludedAreas(all);
        refreshOffers();
        summary.setText(all.isEmpty() ? "No excluded areas." : String.format(Locale.ROOT, "%d %s · %.1f %% of the frame",
                all.size(), all.size() == 1 ? "area" : "areas", 100 * areas.fraction()));
        removeAll.setEnabled(!all.isEmpty());
        save.setEnabled(areas.width() > 0);
        list.removeAll();
        for (int i = 0; i < all.size(); i++) {
            ExcludedArea area = all.get(i);
            int index = i;
            JPanel row = new JPanel(new BorderLayout(UiStyle.space(6), 0));
            row.setAlignmentX(Component.LEFT_ALIGNMENT);
            JButton remove = new JButton("✕");
            remove.setToolTipText("Remove this area.");
            remove.getAccessibleContext().setAccessibleName("Remove area " + (i + 1));
            remove.setMargin(new Insets(0, UiStyle.space(4), 0, UiStyle.space(4)));
            remove.addActionListener(e -> change(areas.without(index)));
            row.add(new JLabel(place(area)), BorderLayout.CENTER);
            row.add(remove, BorderLayout.EAST);
            row.setBorder(BorderFactory.createEmptyBorder(UiStyle.space(1), 0, UiStyle.space(1), UiStyle.space(4)));
            list.add(row);
        }
        list.revalidate();
        list.repaint();
    }

    private void showNote(String text) {
        note.setVisible(text != null);
        note.setHtml(text == null ? " " : text.replace("&", "&amp;").replace("<", "&lt;"));
    }

    private void showCursor(Point pixel) {
        cursor.setText(pixel == null ? " " : "x " + pixel.x + ", y " + pixel.y);
    }

    /** Saves the areas and hands their file over; without areas the run uses no exclusions file. */
    final void saveAndUse() {
        File target = folder == null ? null : new File(folder, FILE_NAME);
        boolean own = target != null && target.equals(loadedFrom);
        if (areas.isEmpty()) {
            // An earlier drawing is emptied too, or it would come back the next time this window is opened.
            if (own && changed && !write(target)) return;
            finish(null);
            return;
        }
        if (!changed && loadedFrom != null) {
            finish(loadedFrom);
            return;
        }
        if (target == null) target = askTarget(null);
        else if (!own && FixedCameraTransientsConfig.ownAreas(folder) != null && !confirmReplace(target)) target = askTarget(folder);
        while (target != null && !write(target)) target = askTarget(folder);
        if (target != null) finish(target);
    }

    private boolean write(File target) {
        try {
            TransientExcludedAreas.write(target, areas.width(), areas.height(), ExcludedAreas.rectangles(areas.areas()));
            return true;
        } catch (IOException failure) {
            JOptionPane.showMessageDialog(this, UiStyle.htmlWrappedTo(420, "The areas could not be saved in "
                    + target.getParent().replace("&", "&amp;").replace("<", "&lt;") + ". Choose another place for them."),
                    TITLE, JOptionPane.WARNING_MESSAGE);
            return false;
        }
    }

    /** Asks before an earlier drawing that is not the one shown is replaced. */
    boolean confirmReplace(File target) {
        return JOptionPane.showConfirmDialog(this, UiStyle.htmlWrappedTo(420, "The folder already has areas drawn earlier, in "
                + target.getName() + ". Replace them? Choose No to save under another name."), TITLE,
                JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE) == JOptionPane.YES_OPTION;
    }

    /** Asks for the file to save to, or returns null when the user cancels. */
    File askTarget(File start) {
        JFileChooser chooser = WindowSizing.fileChooser(start);
        chooser.setDialogTitle("Save the excluded areas");
        chooser.setSelectedFile(new File(start, FILE_NAME));
        while (chooser.showSaveDialog(this) == JFileChooser.APPROVE_OPTION) {
            File file = chooser.getSelectedFile();
            if (!file.getName().toLowerCase(Locale.ROOT).endsWith(".json")) file = new File(file.getParentFile(), file.getName() + ".json");
            if (!file.exists() || JOptionPane.showConfirmDialog(this, "Replace " + file.getName() + "?", TITLE,
                    JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION) return file;
        }
        return null;
    }

    /** Whether an area was accepted, drawn, resized or removed in this window. */
    final boolean areasChanged() {
        return changed;
    }

    /** Closes without saving, after asking when areas were changed. */
    private void cancelDrawing() {
        if (changed && JOptionPane.showConfirmDialog(this, "Close without saving the changed areas?", TITLE,
                JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;
        dispose();
    }

    private void finish(File file) {
        dispose();
        chosen.accept(file);
    }

    /** Also ends the reader, which deletes the frames it decoded. */
    @Override
    public void dispose() {
        loadNumber++;
        if (!reader.isShutdown()) {
            reader.execute(() -> {
                if (open != null) open.close();
            });
            reader.shutdown();
        }
        super.dispose();
    }
}
