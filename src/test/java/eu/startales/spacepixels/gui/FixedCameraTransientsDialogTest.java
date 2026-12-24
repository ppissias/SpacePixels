/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.transients.FixedCameraStore;
import eu.startales.spacepixels.transients.TransientExcludedAreas;
import eu.startales.spacepixels.transients.TransientRequest;
import eu.startales.spacepixels.transients.TransientSuggestions;
import eu.startales.spacepixels.transients.TransientsService;
import io.github.ppissias.jtransient.engine.AutoTuneProfile;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import javax.imageio.ImageIO;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JFormattedTextField;
import javax.swing.JLabel;
import javax.swing.JSpinner;
import javax.swing.JTextField;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.prefs.Preferences;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** The fixed-camera dialog checks folders off the event thread and refuses stale results. */
public class FixedCameraTransientsDialogTest {
    @Rule
    public final TemporaryFolder temporary = new TemporaryFolder();

    private static void writeJpeg(File file, int width, int height) throws Exception {
        ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY), "jpg", file);
    }

    private static Preferences testPreferences(File source) {
        Preferences prefs = Preferences.userRoot().node("spacepixels-fixed-camera-test-" + UUID.randomUUID());
        prefs.put("fixedCamera.source", source == null ? "" : source.getAbsolutePath());
        prefs.put("fixedCamera.output", "");
        prefs.put("fixedCamera.exclude", "");
        return prefs;
    }

    private static <T> T onEdt(Callable<T> action) throws Exception {
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Exception> failure = new AtomicReference<>();
        SwingUtilities.invokeAndWait(() -> {
            try {
                result.set(action.call());
            } catch (Exception e) {
                failure.set(e);
            }
        });
        if (failure.get() != null) throw failure.get();
        return result.get();
    }

    private static void waitUntil(String what, Callable<Boolean> condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (System.nanoTime() < deadline) {
            if (onEdt(condition)) return;
            Thread.sleep(20);
        }
        throw new AssertionError("Timed out waiting for " + what);
    }

    private static Component findByName(Container root, String name) {
        if (name.equals(root.getName())) return root;
        for (Component child : root.getComponents()) {
            if (name.equals(child.getName())) return child;
            if (child instanceof Container container) {
                Component found = findByName(container, name);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static JCheckBox findCheckBox(Container root, String textPrefix) {
        for (Component child : root.getComponents()) {
            if (child instanceof JCheckBox box && box.getText() != null && box.getText().startsWith(textPrefix)) {
                return box;
            }
            if (child instanceof Container container) {
                JCheckBox found = findCheckBox(container, textPrefix);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static String checkText(FixedCameraTransientsDialog dialog) {
        JLabel label = (JLabel) findByName(dialog.getContentPane(), "fixedCamera.check");
        return label == null ? null : label.getText();
    }

    private static boolean runEnabled(FixedCameraTransientsDialog dialog) {
        JButton button = (JButton) findByName(dialog.getContentPane(), "fixedCamera.run");
        return button != null && button.isEnabled();
    }

    private static void toggleSensitivity(FixedCameraTransientsDialog dialog) throws Exception {
        onEdt(() -> {
            JCheckBox box = findCheckBox(dialog.getContentPane(), "Measure detection sensitivity");
            assertNotNull("sensitivity checkbox", box);
            box.doClick();
            return null;
        });
    }

    private static void close(FixedCameraTransientsDialog[] ref, Preferences prefs) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            if (ref[0] != null) ref[0].dispose();
        });
        try {
            prefs.removeNode();
        } catch (Exception ignored) {
            // Test preferences are best-effort cleanup only.
        }
    }

    /** A probe that can hold named folders open and counts every call. */
    private static final class ControlledProbe
            implements Function<FixedCameraTransientsConfig, FixedCameraTransientsConfig.FolderFacts> {
        final AtomicInteger calls = new AtomicInteger();
        volatile File lastExcludeFile;
        final Map<String, CountDownLatch> started = new ConcurrentHashMap<>();
        final Map<String, CountDownLatch> release = new ConcurrentHashMap<>();

        void block(File folder) {
            String key = folder.getAbsolutePath();
            started.put(key, new CountDownLatch(1));
            release.put(key, new CountDownLatch(1));
        }

        CountDownLatch started(File folder) {
            return started.get(folder.getAbsolutePath());
        }

        void release(File folder) {
            release.get(folder.getAbsolutePath()).countDown();
        }

        @Override
        public FixedCameraTransientsConfig.FolderFacts apply(FixedCameraTransientsConfig config) {
            lastExcludeFile = config.excludeFile;
            calls.incrementAndGet();
            String key = config.sourceFolder == null ? "" : config.sourceFolder.getAbsolutePath();
            CountDownLatch waiting = release.get(key);
            CountDownLatch began = started.get(key);
            if (began != null) began.countDown();
            if (waiting != null) {
                try {
                    if (!waiting.await(5, TimeUnit.SECONDS)) return FixedCameraTransientsConfig.failed("probe timed out");
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return FixedCameraTransientsConfig.failed("probe interrupted");
                }
            }
            return FixedCameraTransientsConfig.probeFolder(config.sourceFolder, config.excludeFile, config.sirilPath);
        }
    }

    @Test
    public void showsCheckingKeepsRunDisabledAndReusesFactsForSettings() throws Exception {
        File folder = temporary.newFolder("valid_frames");
        writeJpeg(new File(folder, "frame_1.jpg"), 32, 24);
        Preferences prefs = testPreferences(folder);
        ControlledProbe probe = new ControlledProbe();
        probe.block(folder);
        FixedCameraTransientsDialog[] ref = new FixedCameraTransientsDialog[1];
        try {
            SwingUtilities.invokeAndWait(() -> ref[0] = new FixedCameraTransientsDialog(null, null, null, null,
                    prefs, probe));
            FixedCameraTransientsDialog dialog = ref[0];
            assertTrue("folder probe should start", probe.started(folder).await(5, TimeUnit.SECONDS));
            assertEquals(1, probe.calls.get());
            String checking = onEdt(() -> checkText(dialog));
            assertNotNull(checking);
            assertTrue(checking, checking.contains("Checking frames"));
            assertFalse("Run stays disabled while checking", onEdt(() -> runEnabled(dialog)));
            assertFalse("so does Auto-Tune", onEdt(() -> findByName(dialog.getContentPane(), "fixedCamera.tune").isEnabled()));

            // A settings change during the check neither starts another probe nor enables Run.
            toggleSensitivity(dialog);
            assertEquals(1, probe.calls.get());
            assertTrue(onEdt(() -> checkText(dialog)).contains("Checking frames"));
            assertFalse(onEdt(() -> runEnabled(dialog)));

            probe.release(folder);
            waitUntil("folder check completes", () -> runEnabled(dialog)
                    && !checkText(dialog).contains("Checking frames"));

            // Settings changes after completion reuse the cached folder facts.
            toggleSensitivity(dialog);
            assertEquals(1, probe.calls.get());
            assertTrue(onEdt(() -> runEnabled(dialog)));
            assertFalse(onEdt(() -> checkText(dialog)).contains("Checking frames"));
        } finally {
            close(ref, prefs);
        }
    }

    /** Opens the window with every setting shown and its folder check finished. */
    private FixedCameraTransientsDialog openWithAllSettings(FixedCameraTransientsDialog[] ref, Preferences prefs)
            throws Exception {
        prefs.putBoolean("fixedCamera.moreOpen", true);
        SwingUtilities.invokeAndWait(() -> ref[0] = new FixedCameraTransientsDialog(null, null, null, null,
                prefs, new ControlledProbe()));
        waitUntil("the folder check", () -> runEnabled(ref[0]));
        return ref[0];
    }

    private File frames(String name) throws Exception {
        File folder = temporary.newFolder(name);
        writeJpeg(new File(folder, "frame_1.jpg"), 32, 24);
        return folder;
    }

    private static final List<String> NUMBERS = List.of("streaksSigma", "tracksSigma", "minLength", "dottedSigma",
            "minDots", "pointsSigma", "pointTarget", "maxEvents");

    private static JSpinner number(FixedCameraTransientsDialog dialog, String name) {
        JSpinner spinner = (JSpinner) findByName(dialog.getContentPane(), "fixedCamera." + name);
        assertNotNull(name, spinner);
        return spinner;
    }

    @Test
    public void numbersKeepTheStandardWidthAndGroupsStopGrowingInAWideWindow() throws Exception {
        Preferences prefs = testPreferences(frames("wide_frames"));
        FixedCameraTransientsDialog[] ref = new FixedCameraTransientsDialog[1];
        try {
            FixedCameraTransientsDialog dialog = openWithAllSettings(ref, prefs);
            for (int width : new int[]{UiStyle.space(700), UiStyle.space(1700)}) {
                onEdt(() -> {
                    dialog.setSize(width, dialog.getHeight());
                    dialog.validate();
                    for (String name : NUMBERS) {
                        JSpinner spinner = number(dialog, name);
                        assertEquals(name, UiStyle.space(UiStyle.NUMBER_INPUT_WIDTH), spinner.getWidth());
                        Component slider = findByName(dialog.getContentPane(), "fixedCamera." + name + ".slider");
                        assertNotNull(name, slider);
                        assertTrue(name + ": the slider is under the number", slider.getY() >= spinner.getY() + spinner.getHeight());
                        assertTrue(name, slider.getWidth() < UiStyle.space(240));
                    }
                    Component source = findByName(dialog.getContentPane(), "fixedCamera.source");
                    assertTrue("a path field has a sensible width: " + source.getWidth(),
                            source.getWidth() > UiStyle.space(280) && source.getWidth() < UiStyle.space(700));
                    return null;
                });
            }
        } finally {
            close(ref, prefs);
        }
    }

    @Test
    public void settingsThatDoNotApplyAreSwitchedOff() throws Exception {
        Preferences prefs = testPreferences(frames("switch_frames"));
        FixedCameraTransientsDialog[] ref = new FixedCameraTransientsDialog[1];
        try {
            FixedCameraTransientsDialog dialog = openWithAllSettings(ref, prefs);
            onEdt(() -> {
                assertTrue(number(dialog, "minDots").isEnabled());
                assertFalse("point flashes are off at first", number(dialog, "pointsSigma").isEnabled());
                assertFalse(number(dialog, "pointTarget").isEnabled());
                findCheckBox(dialog.getContentPane(), "Point flashes").doClick();
                assertTrue(number(dialog, "pointsSigma").isEnabled());
                assertTrue(findByName(dialog.getContentPane(), "fixedCamera.pointsSigma.slider").isEnabled());
                assertTrue(number(dialog, "pointTarget").isEnabled());
                findCheckBox(dialog.getContentPane(), "Dotted trails").doClick();
                assertFalse(number(dialog, "minDots").isEnabled());
                Component chance = findByName(dialog.getContentPane(), "fixedCamera.chanceTest");
                assertTrue("the chance test also serves tracks", chance.isEnabled());
                findCheckBox(dialog.getContentPane(), "Streak tracks").doClick();
                assertFalse(chance.isEnabled());
                assertTrue("streaks still use the length", number(dialog, "minLength").isEnabled());
                return null;
            });
        } finally {
            close(ref, prefs);
        }
    }

    @Test
    public void aTextThatIsNoNumberStopsTheRunAndResetPutsEverythingBack() throws Exception {
        Preferences prefs = testPreferences(frames("number_frames"));
        FixedCameraTransientsDialog[] ref = new FixedCameraTransientsDialog[1];
        try {
            FixedCameraTransientsDialog dialog = openWithAllSettings(ref, prefs);
            JButton reset = onEdt(() -> findButton(dialog.getContentPane(), "Reset to defaults"));
            assertFalse("nothing to reset", onEdt(reset::isEnabled));
            onEdt(() -> {
                JTextField text = ((JSpinner.DefaultEditor) number(dialog, "maxEvents").getEditor()).getTextField();
                text.setText("many");
                assertFalse(runEnabled(dialog));
                assertTrue(checkText(dialog), checkText(dialog).contains("Most events in a frame: enter a whole number"));
                assertTrue("a wrong text can be reset", reset.isEnabled());
                reset.doClick();
                assertEquals("50", text.getText());
                assertTrue(checkText(dialog), runEnabled(dialog));
                text.setText("80");
                assertTrue(checkText(dialog), runEnabled(dialog));
                return null;
            });
            onEdt(() -> {
                number(dialog, "maxEvents").commitEdit();
                number(dialog, "pointTarget").setValue(2.5);
                assertTrue(reset.isEnabled());
                reset.doClick();
                assertEquals(50, number(dialog, "maxEvents").getValue());
                assertEquals(0.0, (Double) number(dialog, "pointTarget").getValue(), 0.0);
                assertFalse(reset.isEnabled());
                return null;
            });
        } finally {
            close(ref, prefs);
        }
    }

    /** Pressing Run takes the focus from the field just typed into, whose number is then committed. */
    @Test
    public void runKeepsItsClickWhenTheNumberJustTypedIsCommitted() throws Exception {
        Preferences prefs = testPreferences(frames("click_frames"));
        FixedCameraTransientsDialog[] ref = new FixedCameraTransientsDialog[1];
        try {
            FixedCameraTransientsDialog dialog = openWithAllSettings(ref, prefs);
            onEdt(() -> {
                JFormattedTextField text = ((JSpinner.DefaultEditor) number(dialog, "maxEvents").getEditor()).getTextField();
                text.setText("30");
                JButton run = (JButton) findByName(dialog.getContentPane(), "fixedCamera.run");
                run.getModel().setArmed(true);
                run.getModel().setPressed(true);
                text.commitEdit();
                text.setValue(text.getValue());
                assertEquals(30, number(dialog, "maxEvents").getValue());
                assertTrue("the press survives", run.getModel().isPressed() && run.getModel().isArmed());
                run.getModel().setArmed(false);
                run.getModel().setPressed(false);
                return null;
            });
        } finally {
            close(ref, prefs);
        }
    }

    private static JButton findButton(Container root, String text) {
        for (Component child : root.getComponents()) {
            if (child instanceof JButton button && text.equals(button.getText())) return button;
            if (child instanceof Container container) {
                JButton found = findButton(container, text);
                if (found != null) return found;
            }
        }
        return null;
    }

    @Test
    public void drawnAreasGoIntoTheFieldAndAreCheckedAgain() throws Exception {
        File folder = temporary.newFolder("drawing_frames");
        writeJpeg(new File(folder, "frame_1.jpg"), 32, 24);
        Preferences prefs = testPreferences(folder);
        ControlledProbe probe = new ControlledProbe();
        FixedCameraTransientsDialog[] ref = new FixedCameraTransientsDialog[1];
        FixedCameraExclusionsDialog[] drawing = new FixedCameraExclusionsDialog[1];
        try {
            SwingUtilities.invokeAndWait(() -> ref[0] = new FixedCameraTransientsDialog(null, null, null, null,
                    prefs, probe));
            FixedCameraTransientsDialog dialog = ref[0];
            assertNotNull(onEdt(() -> findByName(dialog.getContentPane(), "fixedCamera.drawExclusions")));
            waitUntil("first check", () -> runEnabled(dialog));

            File drawn = new File(folder, FixedCameraExclusionsDialog.FILE_NAME);
            // The second time the path stays the same, but the file may hold other areas.
            for (int check = 2; check <= 3; check++) {
                TransientExcludedAreas.write(drawn, 32, 24, List.of(new int[]{0, 0, 8, 8 + check}));
                drawing[0] = onEdt(dialog::exclusionsDrawing);
                waitUntil("the frame", () -> drawing[0].areas().areas().size() == 1);
                onEdt(() -> {
                    drawing[0].saveAndUse();
                    return null;
                });
                assertFalse("Run waits for the new check", onEdt(() -> runEnabled(dialog)));
                int expected = check;
                waitUntil("check " + check, () -> probe.calls.get() == expected && runEnabled(dialog));
            }
            assertEquals(drawn, probe.lastExcludeFile);
        } finally {
            if (drawing[0] != null) SwingUtilities.invokeAndWait(drawing[0]::dispose);
            close(ref, prefs);
        }
    }

    private static JTextField field(FixedCameraTransientsDialog dialog, String name) {
        return (JTextField) findByName(dialog.getContentPane(), "fixedCamera." + name);
    }

    /** Enters a text and waits until the folder has been checked with it. */
    private static void enter(FixedCameraTransientsDialog dialog, String name, String text) throws Exception {
        onEdt(() -> {
            field(dialog, name).setText(text);
            return null;
        });
        waitUntil("the check after " + name + " " + text, () -> runEnabled(dialog));
    }

    /** A folder with one frame of this size, and one excluded area when {@code ownAreas}. */
    private File night(String name, int width, int height, boolean ownAreas) throws Exception {
        File folder = temporary.newFolder(name);
        writeJpeg(new File(folder, "frame_1.jpg"), width, height);
        if (ownAreas) {
            TransientExcludedAreas.write(new File(folder, FixedCameraExclusionsDialog.FILE_NAME), width, height,
                    List.of(new int[]{0, 0, 8, 8}));
        }
        return folder;
    }

    /** The areas saved with a folder come and go with it, whatever file an earlier version remembered. */
    @Test
    public void everySourceFolderHasItsOwnAreas() throws Exception {
        File first = night("first_night", 32, 24, true), second = night("second_night", 64, 48, true);
        File bare = night("bare_night", 32, 24, false);
        File firstAreas = new File(first, FixedCameraExclusionsDialog.FILE_NAME);
        File secondAreas = new File(second, FixedCameraExclusionsDialog.FILE_NAME);
        Preferences prefs = testPreferences(second);
        prefs.put("fixedCamera.exclude", firstAreas.getAbsolutePath());
        ControlledProbe probe = new ControlledProbe();
        FixedCameraTransientsDialog[] ref = new FixedCameraTransientsDialog[1];
        FixedCameraExclusionsDialog[] drawing = new FixedCameraExclusionsDialog[1];
        try {
            SwingUtilities.invokeAndWait(() -> ref[0] = new FixedCameraTransientsDialog(null, null, null, null,
                    prefs, probe));
            FixedCameraTransientsDialog dialog = ref[0];
            waitUntil("first check", () -> runEnabled(dialog));
            assertEquals("not the other night's file", secondAreas.getAbsolutePath(), onEdt(() -> field(dialog, "exclude").getText()));
            assertEquals("the areas are checked", secondAreas, probe.lastExcludeFile);

            enter(dialog, "source", first.getAbsolutePath());
            assertEquals(firstAreas.getAbsolutePath(), onEdt(() -> field(dialog, "exclude").getText()));
            enter(dialog, "source", bare.getAbsolutePath());
            assertEquals("same frame size, but no areas of its own", "", onEdt(() -> field(dialog, "exclude").getText()));
            assertNull(probe.lastExcludeFile);

            // Draw before the check of the new folder has begun: its own areas are shown, not those of the last one.
            enter(dialog, "source", first.getAbsolutePath());
            drawing[0] = onEdt(() -> {
                field(dialog, "source").setText(second.getAbsolutePath());
                return dialog.exclusionsDrawing();
            });
            waitUntil("the frame", () -> drawing[0].areas().width() == 64);
            assertEquals(1, (int) onEdt(() -> drawing[0].areas().areas().size()));
            assertFalse(onEdt(() -> drawing[0].note.isVisible()));
            onEdt(() -> {
                drawing[0].saveAndUse();
                return null;
            });
            waitUntil("the check after drawing", () -> runEnabled(dialog));
            assertEquals(secondAreas.getAbsolutePath(), onEdt(() -> field(dialog, "exclude").getText()));
            assertEquals("remembered with its folder at once", second.getAbsolutePath(), prefs.get("fixedCamera.excludeSource", ""));
        } finally {
            if (drawing[0] != null) SwingUtilities.invokeAndWait(drawing[0]::dispose);
            close(ref, prefs);
        }
    }

    /** Another file is kept for the folder it was chosen for, and clearing the field leaves the whole frame searched. */
    @Test
    public void aFileChosenByHandCountsForItsFolderOnly() throws Exception {
        File folder = night("chosen_night", 32, 24, true), other = night("other_night", 32, 24, false);
        File file = new File(temporary.getRoot(), "reviewed.json");
        TransientExcludedAreas.write(file, 32, 24, List.of(new int[]{4, 4, 6, 6}));
        Preferences prefs = testPreferences(folder);
        prefs.put("fixedCamera.exclude", file.getAbsolutePath());
        prefs.put("fixedCamera.excludeSource", folder.getAbsolutePath());
        FixedCameraTransientsDialog[] ref = new FixedCameraTransientsDialog[1];
        try {
            SwingUtilities.invokeAndWait(() -> ref[0] = new FixedCameraTransientsDialog(null, null, null, null,
                    prefs, new ControlledProbe()));
            FixedCameraTransientsDialog dialog = ref[0];
            waitUntil("first check", () -> runEnabled(dialog));
            assertEquals(file.getAbsolutePath(), onEdt(() -> field(dialog, "exclude").getText()));
            enter(dialog, "exclude", "");
            assertEquals("cleared by hand", "", onEdt(() -> field(dialog, "exclude").getText()));
            enter(dialog, "exclude", file.getAbsolutePath());
            enter(dialog, "source", other.getAbsolutePath());
            assertEquals("", onEdt(() -> field(dialog, "exclude").getText()));

            // Chosen before there is a folder, it is for the folder that comes.
            onEdt(() -> {
                field(dialog, "source").setText("");
                return null;
            });
            waitUntil("the check without a folder", () -> checkText(dialog).contains("Choose an existing source folder"));
            onEdt(() -> {
                field(dialog, "exclude").setText(file.getAbsolutePath());
                return null;
            });
            enter(dialog, "source", other.getAbsolutePath());
            assertEquals(file.getAbsolutePath(), onEdt(() -> field(dialog, "exclude").getText()));
        } finally {
            close(ref, prefs);
        }
    }

    @Test
    public void staleFolderCheckResultIsDropped() throws Exception {
        File first = temporary.newFolder("first_frames");
        writeJpeg(new File(first, "first_1.jpg"), 32, 24);
        File second = temporary.newFolder("second_frames");
        writeJpeg(new File(second, "second_1.jpg"), 32, 24);
        writeJpeg(new File(second, "second_2.jpg"), 16, 12);
        Preferences prefs = testPreferences(first);
        ControlledProbe probe = new ControlledProbe();
        probe.block(first);
        probe.block(second);
        FixedCameraTransientsDialog[] ref = new FixedCameraTransientsDialog[1];
        try {
            SwingUtilities.invokeAndWait(() -> ref[0] = new FixedCameraTransientsDialog(null, null, null, null,
                    prefs, probe));
            FixedCameraTransientsDialog dialog = ref[0];
            assertTrue(probe.started(first).await(5, TimeUnit.SECONDS));

            JTextField source = (JTextField) onEdt(() -> findByName(dialog.getContentPane(), "fixedCamera.source"));
            assertNotNull(source);
            onEdt(() -> {
                source.setText(second.getAbsolutePath());
                return null;
            });
            assertTrue(probe.started(second).await(5, TimeUnit.SECONDS));
            assertTrue(onEdt(() -> checkText(dialog)).contains("Checking frames"));
            assertFalse(onEdt(() -> runEnabled(dialog)));

            // The old folder finishes while the new check is pending: its result must be ignored.
            probe.release(first);
            Thread.sleep(150);
            assertTrue("stale result must not replace the checking state",
                    onEdt(() -> checkText(dialog)).contains("Checking frames"));
            assertFalse(onEdt(() -> runEnabled(dialog)));

            probe.release(second);
            waitUntil("new folder result shown", () -> checkText(dialog).contains("Mixed frame sizes"));
            String error = onEdt(() -> checkText(dialog));
            assertTrue(error, error.contains("second_1.jpg"));
            assertTrue(error, error.contains("second_2.jpg"));
            assertFalse("mixed folder keeps Run disabled", onEdt(() -> runEnabled(dialog)));
            assertEquals(2, probe.calls.get());

            toggleSensitivity(dialog);
            assertEquals("settings reuse the latest folder result", 2, probe.calls.get());
            assertTrue(onEdt(() -> checkText(dialog)).contains("Mixed frame sizes"));
            assertFalse(onEdt(() -> runEnabled(dialog)));
        } finally {
            close(ref, prefs);
        }
    }

    @Test
    public void mixedFolderSuggestsUsingTheLargestSetAndEnablesRunWhenAccepted() throws Exception {
        File folder = temporary.newFolder("mixed_frames");
        writeJpeg(new File(folder, "small.jpg"), 16, 12);
        writeJpeg(new File(folder, "large_1.jpg"), 32, 24);
        writeJpeg(new File(folder, "large_2.jpg"), 32, 24);
        Preferences prefs = testPreferences(folder);
        FixedCameraTransientsDialog[] ref = new FixedCameraTransientsDialog[1];
        try {
            SwingUtilities.invokeAndWait(() -> ref[0] = new FixedCameraTransientsDialog(null, null, null, null,
                    prefs, new ControlledProbe()));
            FixedCameraTransientsDialog dialog = ref[0];
            waitUntil("mixed suggestion shown", () -> checkText(dialog).contains("Mixed frame sizes or types"));
            assertFalse("mixed folder keeps Run disabled until accepted", onEdt(() -> runEnabled(dialog)));
            JCheckBox useLargest = (JCheckBox) onEdt(() -> findByName(dialog.getContentPane(), "fixedCamera.useLargestSet"));
            assertNotNull(useLargest);
            assertTrue("suggestion visible", onEdt(() -> useLargest.isVisible() && useLargest.getParent().isVisible()));
            String text = onEdt(() -> useLargest.getText());
            assertTrue(text, text.contains("2 frames 32x24 JPEG"));
            assertFalse("suggestion is not accepted by default", onEdt(() -> useLargest.isSelected()));

            onEdt(() -> { useLargest.doClick(); return null; });
            waitUntil("Run enabled after accepting the largest set", () -> runEnabled(dialog));
            String accepted = onEdt(() -> checkText(dialog));
            assertTrue(accepted, accepted.contains(
                    "Using only the largest set (2 frames 32x24 JPEG); 1 other frame will be excluded."));
            assertTrue(onEdt(() -> useLargest.isSelected()));
        } finally {
            close(ref, prefs);
        }
    }

    @Test
    public void showsTooltipsAndInfoIcons() throws Exception {
        File folder = temporary.newFolder("tooltip_frames");
        writeJpeg(new File(folder, "frame_1.jpg"), 32, 24);
        Preferences prefs = testPreferences(folder);
        FixedCameraTransientsDialog[] ref = new FixedCameraTransientsDialog[1];
        try {
            SwingUtilities.invokeAndWait(() -> ref[0] = new FixedCameraTransientsDialog(null, null, null, null,
                    prefs, new ControlledProbe()));
            FixedCameraTransientsDialog dialog = ref[0];
            waitUntil("folder check completes", () -> runEnabled(dialog));
            for (String info : List.of("fixedCamera.info.source", "fixedCamera.info.output",
                    "fixedCamera.info.autoTune", "fixedCamera.info.sensitivity", "fixedCamera.info.exclude",
                    "fixedCamera.info.siril", "fixedCamera.info.streaks", "fixedCamera.info.tracks",
                    "fixedCamera.info.dotted", "fixedCamera.info.minDots", "fixedCamera.info.points",
                    "fixedCamera.info.minLength", "fixedCamera.info.pointTarget", "fixedCamera.info.maxEvents")) {
                Component component = onEdt(() -> findByName(dialog.getContentPane(), info));
                assertNotNull(info, component);
                JButton button = (JButton) component;
                assertNotNull(info + " tooltip", button.getToolTipText());
                assertFalse(info + " tooltip", button.getToolTipText().isBlank());
            }
            JTextField source = (JTextField) onEdt(() -> findByName(dialog.getContentPane(), "fixedCamera.source"));
            assertNotNull("source folder tooltip", source.getToolTipText());
            JCheckBox sensitivity = onEdt(() -> findCheckBox(dialog.getContentPane(), "Measure detection sensitivity"));
            assertNotNull(sensitivity);
            assertNotNull("sensitivity tooltip", sensitivity.getToolTipText());
            for (String button : List.of("fixedCamera.tune", "fixedCamera.run")) {
                assertNotNull(button, ((JButton) onEdt(() -> findByName(dialog.getContentPane(), button))).getToolTipText());
            }
            JCheckBox streaks = onEdt(() -> findCheckBox(dialog.getContentPane(), "Streaks"));
            assertNotNull(streaks);
            assertNotNull("Streaks tooltip", streaks.getToolTipText());
        } finally {
            close(ref, prefs);
        }
    }

    /** Opens a dialog on the test preferences and waits for its folder check. */
    private static FixedCameraTransientsDialog openChecked(FixedCameraTransientsDialog[] ref, Preferences prefs)
            throws Exception {
        SwingUtilities.invokeAndWait(() -> ref[0] = new FixedCameraTransientsDialog(null, null, null, null,
                prefs, new ControlledProbe()));
        FixedCameraTransientsDialog dialog = ref[0];
        waitUntil("folder check completes", () -> runEnabled(dialog));
        return dialog;
    }

    private static int spinnerValue(FixedCameraTransientsDialog dialog, String name) throws Exception {
        return onEdt(() -> ((Number) ((JSpinner) findByName(dialog.getContentPane(), name)).getValue()).intValue());
    }

    /**
     * The dots in a dotted trail, the chance test and the most events in a frame are named in the summary and
     * remembered.
     */
    @Test
    public void dotsAndEventLimitAreSummarisedAndRemembered() throws Exception {
        File folder = temporary.newFolder("limit_frames");
        writeJpeg(new File(folder, "frame_1.jpg"), 32, 24);
        Preferences prefs = testPreferences(folder);
        FixedCameraTransientsDialog[] ref = new FixedCameraTransientsDialog[1];
        try {
            FixedCameraTransientsDialog dialog = openChecked(ref, prefs);
            assertEquals(3, spinnerValue(dialog, "fixedCamera.minDots"));
            assertEquals(50, spinnerValue(dialog, "fixedCamera.maxEvents"));
            assertFalse(onEdt(() -> chanceBox(dialog).isSelected()));
            String summary = onEdt(() -> {
                ((JSpinner) findByName(dialog.getContentPane(), "fixedCamera.minDots")).setValue(8);
                ((JSpinner) findByName(dialog.getContentPane(), "fixedCamera.maxEvents")).setValue(20);
                chanceBox(dialog).doClick();
                return ((JLabel) findByName(dialog.getContentPane(), "fixedCamera.custom")).getText();
            });
            assertTrue(summary, summary.contains("dotted 8 dots"));
            assertTrue(summary, summary.contains("at most 20 events a frame"));
            assertTrue(summary, summary.contains("chance test on"));
            onEdt(() -> {
                for (JButton button : buttons(dialog.getRootPane())) if ("Close".equals(button.getText())) button.doClick();
                return null;
            });

            FixedCameraTransientsDialog reopened = openChecked(ref, prefs);
            assertEquals(8, spinnerValue(reopened, "fixedCamera.minDots"));
            assertEquals(20, spinnerValue(reopened, "fixedCamera.maxEvents"));
            assertTrue(onEdt(() -> chanceBox(reopened).isSelected()));
            SwingUtilities.invokeAndWait(() -> reopened.dispose());

            // A remembered value out of range is clamped, and an unreadable one falls back to the default.
            prefs.put("fixedCamera.minDots", "1");
            prefs.put("fixedCamera.maxEvents", "lots");
            FixedCameraTransientsDialog repaired = openChecked(ref, prefs);
            assertEquals(3, spinnerValue(repaired, "fixedCamera.minDots"));
            assertEquals(50, spinnerValue(repaired, "fixedCamera.maxEvents"));
        } finally {
            close(ref, prefs);
        }
    }

    private static JCheckBox chanceBox(FixedCameraTransientsDialog dialog) {
        return (JCheckBox) findByName(dialog.getContentPane(), "fixedCamera.chanceTest");
    }

    private static List<JButton> buttons(Container root) {
        List<JButton> found = new java.util.ArrayList<>();
        for (Component child : root.getComponents()) {
            if (child instanceof JButton button) found.add(button);
            if (child instanceof Container container) found.addAll(buttons(container));
        }
        return found;
    }

    @Test
    public void folderProbeFailureShowsAnErrorAndKeepsRunDisabled() throws Exception {
        File folder = temporary.newFolder("unreadable_frames");
        writeJpeg(new File(folder, "frame_1.jpg"), 32, 24);
        Preferences prefs = testPreferences(folder);
        AtomicInteger calls = new AtomicInteger();
        Function<FixedCameraTransientsConfig, FixedCameraTransientsConfig.FolderFacts> failing = config -> {
            calls.incrementAndGet();
            throw new IllegalStateException("drive offline");
        };
        FixedCameraTransientsDialog[] ref = new FixedCameraTransientsDialog[1];
        try {
            SwingUtilities.invokeAndWait(() -> ref[0] = new FixedCameraTransientsDialog(null, null, null, null,
                    prefs, failing));
            FixedCameraTransientsDialog dialog = ref[0];
            waitUntil("probe error shown", () -> checkText(dialog).contains("Could not check the source folder: drive offline"));
            assertFalse(onEdt(() -> runEnabled(dialog)));
            assertEquals(1, calls.get());
            toggleSensitivity(dialog);
            assertEquals(1, calls.get());
            assertTrue(onEdt(() -> checkText(dialog)).contains("drive offline"));
            assertFalse(onEdt(() -> runEnabled(dialog)));
        } finally {
            close(ref, prefs);
        }
    }

    /** Ten empty frames whose Auto-Tune has run on its own, as the window's button does. */
    private File tunedNight(String name) throws Exception {
        File folder = temporary.newFolder(name);
        for (int i = 0; i < 10; i++) {
            File image = new File(folder, "frame_" + i + ".jpg");
            writeJpeg(image, 240, 160);
            assertTrue(image.setLastModified(1_600_000_000_000L + i * 30_000L));
        }
        runAutoTune(folder);
        return folder;
    }

    private static void runAutoTune(File folder) throws Exception {
        var config = new FixedCameraTransientsConfig(folder, null, null, "", null, true, AutoTuneProfile.MEDIUM, null, false);
        TransientsService.run(config.forAutoTune().toRequest(null, Set.of(), TransientRequest.Storage.TUNE_ONLY, null), null);
    }

    private static String text(FixedCameraTransientsDialog dialog, String name) {
        return ((JLabel) findByName(dialog.getContentPane(), "fixedCamera." + name)).getText();
    }

    /** Writes other thresholds for a profile into the saved results, as a noisier night would give. */
    private static void setProfile(File folder, String profile, double streaks, double points) throws Exception {
        var file = new File(folder, FixedCameraStore.FILE_NAME).toPath();
        var root = com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(file)).getAsJsonObject();
        var sigmas = root.getAsJsonObject("result").getAsJsonObject("profileSigmas").getAsJsonObject(profile);
        sigmas.addProperty("STREAK", streaks);
        sigmas.addProperty("POINT_FLASH", points);
        java.nio.file.Files.writeString(file, root.toString());
    }

    /**
     * Without Auto-Tune the window says so and Detect takes the user's thresholds. Choosing a folder where it has run
     * shows the results with the profile in the box applied; leaving it gives the user's own thresholds back, and those
     * are what is remembered.
     */
    @Test
    public void aFoldersAutoTuneIsShownAppliedAndLeftWithIt() throws Exception {
        File tuned = tunedNight("tuned_night"), bare = night("untuned_night", 240, 160, false);
        setProfile(tuned, "LOW", 12, 18);
        setProfile(tuned, "HIGH", 8, 22);
        Preferences prefs = testPreferences(bare);
        prefs.put("fixedCamera.level", "HIGH");
        prefs.put("fixedCamera.streakSigma", "7.0");
        FixedCameraTransientsDialog[] ref = new FixedCameraTransientsDialog[1];
        try {
            var dialog = openWithAllSettings(ref, prefs);
            var root = dialog.getContentPane();
            onEdt(() -> {
                assertTrue(text(dialog, "lastAutoTune"), text(dialog, "lastAutoTune").contains("has not run yet"));
                assertFalse(findByName(root, "fixedCamera.profileTable").getParent().getParent().getParent().isVisible());
                assertTrue(text(dialog, "detectNote"), text(dialog, "detectNote").contains("Without Auto-Tune"));
                assertEquals("the next step", findByName(root, "fixedCamera.tune"), dialog.getRootPane().getDefaultButton());
                assertEquals(7., number(dialog, "streaksSigma").getValue());
                return null;
            });
            enter(dialog, "source", tuned.getAbsolutePath());
            onEdt(() -> {
                assertTrue(text(dialog, "lastAutoTune"), text(dialog, "lastAutoTune").contains("Auto-Tune ran on "));
                assertTrue(text(dialog, "lastAutoTune"), text(dialog, "lastAutoTune").contains("10 frames"));
                assertEquals("the profile in the box", 8., number(dialog, "streaksSigma").getValue());
                assertEquals(22., number(dialog, "pointsSigma").getValue());
                assertTrue(text(dialog, "detectNote"), text(dialog, "detectNote").contains("High thresholds. The frames have been searched already"));
                assertEquals(findByName(root, "fixedCamera.run"), dialog.getRootPane().getDefaultButton());

                var table = (JTable) findByName(root, "fixedCamera.profileTable");
                assertEquals(4, table.getRowCount());
                assertEquals("\u25cf High", table.getValueAt(2, 0));
                assertEquals(2, table.getSelectedRow());
                assertEquals("a kind that is switched off", "off", table.getValueAt(2, 5));
                assertTrue(table.getValueAt(2, 2).toString(), table.getValueAt(2, 2).toString().contains("above 8 \u03c3"));

                // One kind of another profile, then that whole profile.
                var one = (JButton) findByName(root, "fixedCamera.useKind");
                assertFalse("no kind chosen", one.isEnabled());
                table.changeSelection(0, 2, false, false);
                assertEquals("Use Its Streaks Only", one.getText());
                assertEquals("choosing a cell changes nothing", 8., number(dialog, "streaksSigma").getValue());
                one.doClick();
                assertEquals(12., number(dialog, "streaksSigma").getValue());
                assertEquals(22., number(dialog, "pointsSigma").getValue());
                assertTrue(text(dialog, "detectNote"), text(dialog, "detectNote").contains("with your changes"));
                ((JButton) findByName(root, "fixedCamera.useProfile")).doClick();
                assertEquals(18., number(dialog, "pointsSigma").getValue());
                assertEquals("\u25cf Low", table.getValueAt(0, 0));
                assertFalse("its thresholds are nothing to reset", findButton(root, "Reset to defaults").isEnabled());

                number(dialog, "streaksSigma").setValue(5.);
                assertTrue(text(dialog, "detectNote"), text(dialog, "detectNote").contains("did not look below 6"));
                assertTrue("Detect still runs", runEnabled(dialog));
                findButton(root, "Reset to defaults").doClick();
                assertEquals("back to the profile", 12., number(dialog, "streaksSigma").getValue());
                number(dialog, "minDots").setValue(5);
                assertTrue(text(dialog, "detectNote"), text(dialog, "detectNote").contains("so Detect searches the frames again"));
                assertTrue(text(dialog, "autoTuneProblem"), text(dialog, "autoTuneProblem").contains("Run Auto-Tune again"));
                number(dialog, "minDots").setValue(3);
                return null;
            });
            enter(dialog, "source", bare.getAbsolutePath());
            onEdt(() -> {
                assertEquals("the user's own", 7., number(dialog, "streaksSigma").getValue());
                assertTrue(text(dialog, "lastAutoTune").contains("has not run yet"));
                return null;
            });
            enter(dialog, "source", tuned.getAbsolutePath());
            onEdt(() -> {
                findButton(root, "Close").doClick();
                return null;
            });
            assertEquals("a folder's thresholds are not remembered as the user's", 7., Double.parseDouble(prefs.get("fixedCamera.streakSigma", "")), 0);
        } finally {
            close(ref, prefs);
        }
    }

    /** Areas drawn after Auto-Tune keep its thresholds in use, but the frames have to be searched again. */
    @Test
    public void otherAreasMakeDetectSearchAgainWithTheSameThresholds() throws Exception {
        File tuned = tunedNight("areas_after");
        setProfile(tuned, "MEDIUM", 9, 15);
        Preferences prefs = testPreferences(tuned);
        FixedCameraTransientsDialog[] ref = new FixedCameraTransientsDialog[1];
        try {
            var dialog = openWithAllSettings(ref, prefs);
            onEdt(() -> {
                number(dialog, "tracksSigma").setValue(10.);
                return null;
            });
            File areas = new File(temporary.getRoot(), "areas.json");
            TransientExcludedAreas.write(areas, 240, 160, List.of(new int[]{0, 0, 20, 20}));
            enter(dialog, "exclude", areas.getAbsolutePath());
            onEdt(() -> {
                assertEquals(9., number(dialog, "streaksSigma").getValue());
                assertEquals("the user's change too", 10., number(dialog, "tracksSigma").getValue());
                assertTrue(text(dialog, "detectNote"), text(dialog, "detectNote").contains("The excluded areas changed since Auto-Tune ran, so Detect searches"));
                return null;
            });
        } finally {
            close(ref, prefs);
        }
    }

    /** After a run the window opens with its thresholds, or after Auto-Tune with the new results applied. */
    @Test
    public void theWindowOpensAgainWithTheChoicesOfTheRun() throws Exception {
        File tuned = tunedNight("again_night");
        setProfile(tuned, "MEDIUM", 9, 15);
        Preferences prefs = testPreferences(tuned);
        prefs.put("fixedCamera.streakSigma", "6.5");
        var settings = new io.github.ppissias.jtransient.fixedcamera.CameraSettings();
        settings.streakSigma = 11;
        var config = new FixedCameraTransientsConfig(tuned, null, null, "", settings, true, AutoTuneProfile.MEDIUM, null, false);
        var choices = new FixedCameraTransientsDialog.Choices(config, true, AutoTuneProfile.MEDIUM, false);
        FixedCameraTransientsDialog[] ref = new FixedCameraTransientsDialog[1];
        try {
            for (var after : List.of(choices, choices.withNewResults())) {
                var dialog = openWithAllSettings(ref, prefs);
                onEdt(() -> {
                    dialog.restore(after);
                    return null;
                });
                waitUntil("the check after the run", () -> runEnabled(dialog));
                onEdt(() -> {
                    assertEquals(after.newResults() ? 9. : 11., number(dialog, "streaksSigma").getValue());
                    findButton(dialog.getContentPane(), "Close").doClick();
                    return null;
                });
                assertEquals("the user's own stay remembered", "6.5", prefs.get("fixedCamera.streakSigma", ""));
            }
        } finally {
            close(ref, prefs);
        }
    }

    /**
     * Leaving the review of the suggested areas without new ones brings back the message at the end of the run, with its
     * report. Only new areas open the window for another run.
     */
    @Test
    public void theMessageAfterARunComesBackWhenTheReviewChangesNothing() throws Exception {
        File frames = night("reviewed_night", 240, 160, false), report = temporary.newFolder("report");
        File file = new File(report, "suggested_excluded_areas.json");
        java.nio.file.Files.writeString(file.toPath(), "{\"width\":240,\"height\":160,\"areas\":["
                + "{\"x\":10,\"y\":10,\"width\":40,\"height\":30,\"findings\":[\"E1\"],\"clearTrails\":[]}]}");
        Preferences prefs = testPreferences(frames);
        var config = new FixedCameraTransientsConfig(frames, null, null, "", null, true, AutoTuneProfile.MEDIUM, null, false);
        var run = new FixedCameraTransientsDialog.Finished(new FixedCameraTransientsDialog.Choices(config, false, null, false),
                "Analysis finished", new File(report, "transient_report.html"), TransientSuggestions.read(file));

        // What is done in the review each time the message offers it; the message is closed after the last.
        var steps = new java.util.ArrayDeque<String>(List.of("Cancel", "Ignore", "Accept"));
        List<String> log = new java.util.concurrent.CopyOnWriteArrayList<>();
        List<FixedCameraTransientsDialog.Choices> again = new java.util.concurrent.CopyOnWriteArrayList<>();
        FixedCameraTransientsDialog[] ref = new FixedCameraTransientsDialog[1];
        try {
            SwingUtilities.invokeAndWait(() -> ref[0] = new FixedCameraTransientsDialog(null, null, null, null, prefs,
                    new ControlledProbe()) {
                @Override String ask(String message, List<String> options) {
                    log.add("message");
                    assertTrue("the report can still be opened", options.contains("Open report"));
                    return steps.isEmpty() ? "Close" : "Review suggested areas\u2026";
                }

                @Override void showReview(FixedCameraExclusionsDialog review) {
                    String step = steps.poll();
                    log.add(step);
                    // Stands in for the modal window: waits for its picture, answers, and goes on when it is closed.
                    var open = java.awt.Toolkit.getDefaultToolkit().getSystemEventQueue().createSecondaryLoop();
                    var timer = new javax.swing.Timer(20, null);
                    timer.addActionListener(e -> {
                        if (!review.offersTitle.getText().endsWith("(1)")) return;
                        timer.stop();
                        if (step.equals("Cancel")) {
                            review.cancel.doClick();
                        } else {
                            if (step.equals("Ignore")) findButton(review.getContentPane(), "Ignore").doClick();
                            else review.acceptAll.doClick();
                            review.save.doClick();
                        }
                        open.exit();
                    });
                    timer.start();
                    open.enter();
                }

                @Override void reopen(Choices choices) {
                    log.add("window");
                    again.add(choices);
                }
            });
            SwingUtilities.invokeLater(() -> ref[0].showFinished(run));
            waitUntil("the review with new areas", () -> !again.isEmpty());
            assertEquals(List.of("message", "Cancel", "message", "Ignore", "message", "Accept", "window"), log);
            File saved = again.get(0).config().excludeFile;
            assertEquals(frames, saved.getParentFile());
            assertEquals(1, TransientExcludedAreas.read(saved).rectangles.size());
        } finally {
            close(ref, prefs);
        }
    }
}
