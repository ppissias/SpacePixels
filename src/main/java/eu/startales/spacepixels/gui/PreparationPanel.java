package eu.startales.spacepixels.gui;

import eu.startales.spacepixels.config.AppConfig;
import eu.startales.spacepixels.config.ApplicationSettings;
import eu.startales.spacepixels.fits.BayerMosaic;
import eu.startales.spacepixels.preparation.FramePreparationService;
import eu.startales.spacepixels.preparation.PreparationCohort;
import eu.startales.spacepixels.preparation.PreparationInputs;
import eu.startales.spacepixels.preparation.PreparationInputs.Role;
import eu.startales.spacepixels.preparation.PreparationProcess;
import eu.startales.spacepixels.preparation.PreparationRequest;
import eu.startales.spacepixels.preparation.SirilInstallation;
import eu.startales.spacepixels.preparation.SirilPreparationRecipe;
import eu.startales.spacepixels.session.ApplicationStorage;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.Style;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;
import java.awt.*;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.font.TextAttribute;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Preparation form, input readiness and owned installation checks; heavy processing is delegated as an immutable request. */
final class PreparationPanel extends JPanel implements AutoCloseable {
    /** Published manual section for the fixed Siril recipe, opened from the integration box. */
    static final String SIRIL_PREPARATION_MANUAL_URL =
            eu.startales.spacepixels.util.ProjectDocs.spacePixels("MANUAL.md#annex-preparing-data-with-siril");

    /** Follow-up choices are captured with the recipe, never read from live controls after a job starts. */
    record Selection(PreparationRequest request, boolean importFrames) { }

    /** A checked executable and the exact CLI identity it returned. */
    record Installation(Path executable, String version) { }

    /** Installation inspection seam used by UI contract tests without launching an external application. */
    @FunctionalInterface interface Probe { Installation check(Path selected) throws Exception; }

    private final ApplicationSettings settings;
    private final ApplicationStorage storage;
    private final BooleanSupplier closing;
    private final Consumer<Selection> run;
    private final Probe probe;
    private final SirilRow siril;
    private final Map<Role, JTextField> inputs = new EnumMap<>(Role.class);
    private final Map<Role, JLabel> counts = new EnumMap<>(Role.class);
    private final Map<Role, JComboBox<PreparationInputs.Candidate>> foundInputs = new EnumMap<>(Role.class);
    private final Map<Role, JPanel> foundRows = new EnumMap<>(Role.class);
    private final List<JComponent> editors = new ArrayList<>();
    private final JTextField root = new JTextField(28);
    private final JTextField output = new JTextField(28);
    private final JComboBox<PreparationRequest.Sensor> sensor = new JComboBox<>(PreparationRequest.Sensor.values());
    private final CameraPresetField cameraPreset = new CameraPresetField(this::applyCameraPreset);
    private final JComboBox<PreparationRequest.Bayer> bayer = new JComboBox<>(PreparationRequest.Bayer.values());
    private final JComboBox<PreparationRequest.RowOrder> rowOrder = new JComboBox<>(PreparationRequest.RowOrder.values());
    private final JComboBox<Integer> offsetX = new JComboBox<>(new Integer[]{0, 1});
    private final JComboBox<Integer> offsetY = new JComboBox<>(new Integer[]{0, 1});
    private final JCheckBox rolesConfirmed = new JCheckBox("<html>These folders contain the intended lights<br>and matching calibration frames.</html>");
    private final JCheckBox recipeConfirmed = new JCheckBox("<html>I confirm this recipe, including<br>omitted calibration and<br>camera interpretation.</html>");
    private final JCheckBox stack = new JCheckBox("Generate a reference stack");
    private final JCheckBox importFrames = new JCheckBox("Import frames after preparation", true);
    private final JCheckBox keepWorkingFiles = new JCheckBox("Keep working files");
    private final JButton prepare = new JButton("Prepare with Siril");
    private final JButton preview = new JButton("Preview processing instructions");
    private final JTextPane readiness = new WrappingText();
    private final JLabel feedback = new JLabel("Check Siril, map the input folders and inspect the inputs.");
    private final JPanel cfaOptions = new JPanel();
    private final JCheckBox showAdvanced = new JCheckBox("Show advanced de-bayer options");
    private final JPanel advancedCfa = new JPanel(new GridBagLayout());
    private SwingWorker<?, ?> inspection;
    private long inspectionVersion;
    private FramePreparationService.Inputs inspected;
    private Set<Path> omittedInputs = Set.of();
    private boolean fitsNeedExplicitRowOrder;
    /** The Bayer facts of the inspected lights that preparation keeps, or null before an inspection. */
    private PreparationCohort.LightsBayer lightsBayer;
    private Path scannedRoot;
    private boolean updating;
    private boolean applyingPreset;
    /** Set while choices are filled from the lights' headers, so the change is not taken for the observer's own. */
    private boolean fillingFromHeaders;
    /** The sensor and the camera preset were filled from the headers; the next inspection may replace them. */
    private boolean sensorFromHeaders;
    private boolean presetFromHeaders;
    /** The observer chose a camera preset or edited a Bayer control; inspection never replaces that choice. */
    private boolean cameraChosen;
    private boolean busy;
    private boolean closed;

    /** Builds the production form with owned native-tool probes and explicit callbacks to the application shell. */
    PreparationPanel(ApplicationSettings settings, ApplicationStorage storage, BooleanSupplier closing,
                     Consumer<Selection> run) {
        this(settings, storage, closing, run, PreparationPanel::checkInstallation);
    }

    /** Injects installation inspection for deterministic panel tests, without substituting processing behaviour. */
    PreparationPanel(ApplicationSettings settings, ApplicationStorage storage, BooleanSupplier closing,
                     Consumer<Selection> run, Probe probe) {
        this.settings = settings;
        this.storage = storage;
        this.closing = closing;
        this.run = run;
        this.probe = probe;
        setLayout(new BorderLayout(UiStyle.space(12), UiStyle.space(12)));
        setBorder(BorderFactory.createEmptyBorder(UiStyle.space(14), UiStyle.space(16), UiStyle.space(14), UiStyle.space(16)));
        WidthTrackingPanel form = new WidthTrackingPanel();
        form.setLayout(new BoxLayout(form, BoxLayout.Y_AXIS));
        form.add(heading("Prepare an observing session"));
        form.add(help("Calibrate and register individual exposures for SpacePixels. Source files remain untouched."));
        JPanel integrations = section("Siril integration", true);
        siril = new SirilRow(settings.getConfig().sirilExecutablePath);
        integrations.add(help("Point to the Siril installation folder, or to the siril-cli executable (siril-cli.exe on Windows)."));
        integrations.add(siril);
        integrations.add(help("<i>PixInsight WBPP: use Import Aligned Frames for individual calibrated and registered exposures (FITS or supported XISF).</i>"));
        form.add(integrations);
        JPanel folders = section("1  Input folders");
        JButton scan = new JButton("Scan and suggest folders");
        scan.setToolTipText("Replace the input mapping with a fresh scan; keep target, camera, filter and exposure groups separate.");
        scan.addActionListener(event -> scan());
        folders.add(pathRow("Observation session (optional)", root, false, scan));
        folders.add(help("Optional shortcut: scan a session folder to suggest input folders, or choose the lights and calibration inputs directly below."));
        for (Role role : Role.values()) {
            JTextField field = new JTextField(24);
            JLabel count = new JLabel("Not inspected");
            inputs.put(role, field);
            counts.put(role, count);
            JPanel roleRow = pathRow(role == Role.LIGHTS ? "Lights (required)" : role + " (optional; folder or master FITS)", field, role != Role.LIGHTS, null);
            JComboBox<PreparationInputs.Candidate> choices = new JComboBox<>();
            choices.setRenderer(new DefaultListCellRenderer() {
                /** Shows the group relative to the scanned session; the full path remains available as a tooltip. */
                @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected, boolean focus) {
                    JLabel label = (JLabel) super.getListCellRendererComponent(list, value, index, selected, focus);
                    if (value instanceof PreparationInputs.Candidate candidate) {
                        Path displayed = scannedRoot != null && candidate.path().startsWith(scannedRoot) ? scannedRoot.relativize(candidate.path()) : candidate.path();
                        label.setText(displayed + (candidate.master() ? " (existing master FITS)" : " (" + candidate.images() + " image candidates)"));
                        label.setToolTipText(candidate.path().toString());
                    } else label.setText("Choose a found input…");
                    return label;
                }
            });
            choices.setPreferredSize(new Dimension(UiStyle.space(310), choices.getPreferredSize().height));
            JLabel foundLabel = new JLabel("Found:");
            AccessibleControls.label(foundLabel, choices, role + " found inputs");
            choices.getAccessibleContext().setAccessibleName(role + " found inputs");
            JPanel foundRow = row(foundLabel, choices);
            foundRow.setVisible(false);
            foundInputs.put(role, choices);
            foundRows.put(role, foundRow);
            JPanel detail = new JPanel(new BorderLayout());
            detail.add(count, BorderLayout.NORTH);
            detail.add(foundRow, BorderLayout.SOUTH);
            roleRow.add(detail, BorderLayout.SOUTH);
            choices.addActionListener(event -> {
                if (!updating && choices.getSelectedItem() instanceof PreparationInputs.Candidate candidate) field.setText(candidate.path().toString());
            });
            editors.add(choices);
            folders.add(roleRow);
            changed(field, this::invalidateInputs);
        }
        JButton inspect = new JButton("Inspect inputs");
        inspect.setToolTipText("Count candidate images and verify that each selected role can be captured; RAW decoding occurs in the external tool.");
        inspect.addActionListener(event -> inspect());
        editors.add(inspect);
        folders.add(row(inspect));
        folders.add(help("Choose one found group per role when a scan finds multiple targets, cameras, filters or exposures. Existing masters require an explicit file choice. Extensions identify candidates, not camera compatibility; confirm that calibration matches the selected lights."));
        folders.add(rolesConfirmed);
        form.add(folders);

        JPanel camera = section("2  Camera interpretation");
        cfaOptions.setLayout(new BoxLayout(cfaOptions, BoxLayout.Y_AXIS));
        cfaOptions.setAlignmentX(LEFT_ALIGNMENT);
        camera.add(row(new JLabel("Input data (required):"), sensor));
        JPanel basicCfa = new JPanel(new GridBagLayout());
        basicCfa.setAlignmentX(LEFT_ALIGNMENT);
        addCfaRow(basicCfa, 0, "Camera preset", cameraPreset);
        addCfaRow(basicCfa, 1, "Bayer pattern", bayer);
        bayer.setToolTipText("Use the decoded file metadata, or explicitly override the Bayer pattern. Editing a preset selects Custom.");
        cfaOptions.add(basicCfa);
        showAdvanced.setAlignmentX(LEFT_ALIGNMENT);
        showAdvanced.setToolTipText("Show row order and Bayer phase offsets. Hiding these controls keeps their selected values.");
        cfaOptions.add(showAdvanced);
        advancedCfa.setAlignmentX(LEFT_ALIGNMENT);
        addCfaRow(advancedCfa, 0, "Row order", rowOrder);
        addCfaRow(advancedCfa, 1, "X offset (px)", offsetX);
        addCfaRow(advancedCfa, 2, "Y offset (px)", offsetY);
        rowOrder.setToolTipText("The stored row order affects which pixels are red, green and blue; it is not a display flip. Missing metadata requires an explicit choice.");
        offsetX.setToolTipText("Shift the explicit Bayer pattern by 0 or 1 column. Metadata mode uses the file's offsets.");
        offsetY.setToolTipText("Shift the explicit Bayer pattern by 0 or 1 row. Metadata mode uses the file's offsets.");
        cfaOptions.add(advancedCfa);
        cfaOptions.add(help("Prefer file metadata, including for DSLR/mirrorless RAW. Presets supply nominal patterns; verify them against your capture settings. If row order is missing, choose it under advanced options. Row order affects debayering, not just orientation."));
        camera.add(cfaOptions);
        camera.add(help("A single image plane may still contain a colour mosaic. Unknown Bayer metadata requires an explicit choice; already RGB data are never debayered again."));
        form.add(camera);

        JPanel destination = section("3  Output and next steps");
        destination.add(pathRow("Output parent folder (optional)", output, false, null));
        output.putClientProperty("JTextField.placeholderText", "Use the lights source folder");
        destination.add(help("Optional: leave blank to create the run folder inside the lights source folder, or choose another existing folder. Source images are preserved."));
        keepWorkingFiles.setToolTipText("Keep copied inputs, converted frames and calibration masters. Otherwise remove them after processing, including failed/cancelled runs; final images, scripts, settings, manifest and log remain.");
        for (JCheckBox option : List.of(stack, importFrames, keepWorkingFiles)) {
            option.setAlignmentX(LEFT_ALIGNMENT);
            destination.add(option);
        }
        destination.add(help("Each run creates its own folder, with individual linear 16-bit mono FITS, a log and provenance. One scale/offset is shared by the sequence; RGB uses a fixed arithmetic mean. Plate solve the prepared frames before astrometric work."));
        form.add(destination);
        JScrollPane scroll = new JScrollPane(form);
        scroll.getVerticalScrollBar().setUnitIncrement(UiStyle.space(20));
        scroll.setBorder(BorderFactory.createEmptyBorder());

        JPanel summary = new JPanel(new BorderLayout(UiStyle.space(8), UiStyle.space(10)));
        summary.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createTitledBorder("Preparation readiness"),
                BorderFactory.createEmptyBorder(UiStyle.space(8), UiStyle.space(8), UiStyle.space(8), UiStyle.space(8))));
        readiness.setEditable(false);
        readiness.setFont(UiStyle.bodyFont());
        readiness.setOpaque(false);
        readiness.addStyle("normal", null);
        readiness.addStyle("error", readiness.getStyle("normal"));
        summary.add(new JScrollPane(readiness), BorderLayout.CENTER);
        JPanel actions = new JPanel();
        actions.setLayout(new BoxLayout(actions, BoxLayout.Y_AXIS));
        actions.add(recipeConfirmed);
        actions.add(Box.createVerticalStrut(UiStyle.space(10)));
        prepare.putClientProperty("FlatLaf.style", MainApplicationPanel.PRIMARY_BUTTON_STYLE);
        prepare.addActionListener(event -> start());
        prepare.setToolTipText("Run the confirmed recipe on private copies, validate every registered light, then perform the selected follow-up.");
        preview.addActionListener(event -> preview());
        preview.setToolTipText("Show generated instructions without launching processing or changing source files.");
        actions.add(prepare);
        actions.add(Box.createVerticalStrut(UiStyle.space(8)));
        actions.add(preview);
        summary.add(actions, BorderLayout.SOUTH);
        summary.setPreferredSize(new Dimension(Math.max(UiStyle.space(300), summary.getPreferredSize().width), UiStyle.space(600)));
        add(scroll, BorderLayout.CENTER);
        add(summary, BorderLayout.EAST);
        feedback.setForeground(UiStyle.helpColor());
        add(feedback, BorderLayout.SOUTH);
        editors.addAll(List.of(root, output, sensor, cameraPreset, bayer, showAdvanced, rowOrder, offsetX, offsetY, rolesConfirmed, recipeConfirmed, stack, importFrames, keepWorkingFiles, scan));
        inputs.values().forEach(editors::add);
        sensor.addActionListener(event -> {
            if (!fillingFromHeaders) sensorFromHeaders = false;
            recipeChanged();
        });
        for (JComboBox<?> choice : List.of(bayer, rowOrder, offsetX, offsetY)) choice.addActionListener(event -> {
            if (applyingPreset) return;
            if (!fillingFromHeaders) { cameraChosen = true; presetFromHeaders = false; }
            applyingPreset = true;
            try { cameraPreset.select(CameraBayerPreset.CUSTOM); }
            finally { applyingPreset = false; }
            recipeChanged();
        });
        showAdvanced.addActionListener(event -> refresh());
        for (JCheckBox choice : List.of(stack, importFrames, keepWorkingFiles)) choice.addActionListener(event -> recipeChanged());
        rolesConfirmed.addActionListener(event -> refresh());
        recipeConfirmed.addActionListener(event -> refresh());
        changed(output, this::recipeChanged);
        changed(root, () -> {
            if (!updating) { clearScanChoices(); invalidateInputs(); }
        });
        sensor.setSelectedIndex(-1);
        refresh();
    }

    /** Applies an explicit shortcut atomically. Custom leaves the current interpretation untouched. EDT only. */
    private void applyCameraPreset() {
        if (applyingPreset) return;
        if (!fillingFromHeaders) { cameraChosen = true; presetFromHeaders = false; }
        CameraBayerPreset preset = cameraPreset.selected();
        if (preset == null || preset.pattern() == null) return;
        applyingPreset = true;
        try {
            bayer.setSelectedItem(preset.pattern());
            if (preset.rowOrder() != null) rowOrder.setSelectedItem(preset.rowOrder());
            offsetX.setSelectedItem(0);
            offsetY.setSelectedItem(0);
        } finally { applyingPreset = false; }
        recipeChanged();
    }

    /** Checks a configured path once on opening, reusing the owned background probe and its stale-result guards. EDT only. */
    void checkConfiguredInstallation() {
        if (!closed && !closing.getAsBoolean() && !siril.path.getText().isBlank() && siril.worker == null) siril.check();
    }

    /** Applies the shared application job lock; a preparation form cannot launch work beside a detection or import. */
    void setBusy(boolean busy) {
        this.busy = busy;
        for (JComponent editor : editors) editor.setEnabled(!busy && !closed);
        siril.setEditable(!busy && !closed);
        refresh();
    }

    /** Presents completed products even when a later import is not selected. */
    void completed(FramePreparationService.Result result) {
        if (closed) return;
        message("Prepared " + result.frames() + " of " + result.inputFrames() + " frames: " + result.aligned());
        replaceReadiness("Preparation complete.\n\n" + result.frames() + " of " + result.inputFrames() + " validated individual exposures."
                + (result.excluded().isEmpty() ? "" : "\nSiril excluded " + result.excluded().size() + " during registration; see preparation.json.")
                + "\n\nOutput: " + result.aligned()
                + "\n\nLogs and provenance: " + result.directory() + "\n\nPlate solve the prepared sequence before astrometric analysis.", false);
    }

    /** Shows an actionable failure without changing the current imported session or clearing the user's form. */
    void failed(String reason) { if (!closed) { message(reason); replaceReadiness(reason, true); } }

    /** Captures the exact selected values; filesystem inventory and processing run on owned workers. */
    Selection selection() throws IOException {
        if (siril.installation == null) throw new IOException("Check the Siril installation first.");
        Map<Role, Path> paths = inputPaths();
        Path parent = outputParent();
        if (sensor.getSelectedItem() == null) throw new IOException("Choose the input camera interpretation.");
        boolean cfa = sensor.getSelectedItem() == PreparationRequest.Sensor.CFA;
        boolean manualPattern = cfa && bayer.getSelectedItem() != PreparationRequest.Bayer.METADATA;
        PreparationRequest.Bayer pattern = cfa ? (PreparationRequest.Bayer) bayer.getSelectedItem() : PreparationRequest.Bayer.METADATA;
        PreparationRequest.RowOrder rows = cfa ? (PreparationRequest.RowOrder) rowOrder.getSelectedItem() : PreparationRequest.RowOrder.METADATA;
        // A preset is named only when it supplied a choice; a RAW shortcut takes everything from the files.
        CameraBayerPreset preset = cameraPreset.selected();
        String presetName = cfa && preset.camera()
                && (pattern != PreparationRequest.Bayer.METADATA || rows != PreparationRequest.RowOrder.METADATA) ? preset.label() : null;
        PreparationRequest request = new PreparationRequest(siril.installation.executable(), paths,
                (PreparationRequest.Sensor) sensor.getSelectedItem(), pattern, rows,
                manualPattern ? (Integer) offsetX.getSelectedItem() : 0, manualPattern ? (Integer) offsetY.getSelectedItem() : 0,
                parent, stack.isSelected(), keepWorkingFiles.isSelected(), omittedInputs, presetName);
        return new Selection(request, importFrames.isSelected());
    }

    /** Resolves the optional destination from current controls without filesystem I/O; explicit invalid text never falls back. */
    private Path outputParent() throws IOException {
        if (!output.getText().isBlank()) {
            Path selected = path(output.getText());
            if (selected == null) throw new IOException("Invalid output parent folder. Choose an existing folder or leave it blank to use the lights source folder.");
            return selected;
        }
        Path lights = path(inputs.get(Role.LIGHTS).getText());
        if (lights == null) throw new IOException("Choose the lights source folder to use the default output location.");
        return lights;
    }

    /** Maps only explicitly selected roles; empty calibration fields have a visible omitted meaning. */
    private Map<Role, Path> inputPaths() throws IOException {
        Map<Role, Path> paths = new EnumMap<>(Role.class);
        for (Role role : Role.values()) {
            String text = inputs.get(role).getText();
            Path selected = path(text);
            if (selected == null && !text.isBlank()) throw new IOException("Invalid " + role + " path.");
            if (selected != null) paths.put(role, selected);
        }
        return Map.copyOf(paths);
    }

    /** Replaces the complete mapping, including omitted roles, before running a fresh worker-owned scan. */
    private void scan() {
        updating = true;
        try {
            inputs.values().forEach(field -> field.setText(""));
            clearScanChoices();
        } finally { updating = false; }
        invalidateInputs();
        Path selected = path(root.getText());
        if (selected == null) { message("Choose an observation-session folder first."); return; }
        background(() -> PreparationInputs.scan(selected), value -> {
            updating = true;
            try {
                scannedRoot = selected.toAbsolutePath().normalize();
                for (Role role : Role.values()) {
                    List<PreparationInputs.Candidate> candidates = value.candidates().getOrDefault(role, List.of());
                    JComboBox<PreparationInputs.Candidate> choices = foundInputs.get(role);
                    for (PreparationInputs.Candidate candidate : candidates) choices.addItem(candidate);
                    choices.setSelectedIndex(-1);
                    foundRows.get(role).setVisible(!candidates.isEmpty() && (candidates.size() > 1 || candidates.getFirst().master()));
                }
                value.suggestions().forEach((role, folder) -> inputs.get(role).setText(folder.toString()));
            } finally { updating = false; }
            invalidateInputs();
            message(value.suggestions().containsKey(Role.LIGHTS) ? "Suggested folders; choose any remaining found inputs, verify each role, then inspect."
                    : "No unique lights folder was found. Choose one of the found light groups, or browse to the input folder.");
        });
    }

    /** Removes choices from an earlier session without reading the filesystem or changing an explicitly chosen output folder. */
    private void clearScanChoices() {
        scannedRoot = null;
        foundInputs.values().forEach(JComboBox::removeAllItems);
        foundRows.values().forEach(row -> row.setVisible(false));
    }

    /** Inspects only a captured map; a late result cannot certify fields edited while inspection ran. */
    private void inspect() {
        try {
            Map<Role, Path> paths = inputPaths();
            background(() -> {
                FramePreparationService.Inputs inputs = FramePreparationService.inspect(paths);
                return new Inspection(inputs, PreparationCohort.questions(inputs),
                        PreparationCohort.lightsBayer(inputs.files().getOrDefault(Role.LIGHTS, List.of())));
            }, pending -> {
                try {
                    FramePreparationService.Inputs accepted = pending.inputs;
                    Set<Path> omitted = new LinkedHashSet<>();
                    for (PreparationCohort.Question question : pending.questions) {
                        List<Path> leaveOut = choose(question);
                        if (leaveOut == null) {
                            inspected = null;
                            omittedInputs = Set.of();
                            fitsNeedExplicitRowOrder = false;
                            lightsBayer = null;
                            rolesConfirmed.setSelected(false);
                            recipeConfirmed.setSelected(false);
                            counts.values().forEach(label -> label.setText("Not inspected"));
                            message("Inspection cancelled. The folder is unchanged.");
                            refresh();
                            return;
                        }
                        omitted.addAll(leaveOut);
                    }
                    accepted = accepted.excluding(omitted);
                    inspected = accepted;
                    omittedInputs = Set.copyOf(omitted);
                    Set<Path> keptLights = new java.util.HashSet<>();
                    for (Path light : accepted.files().getOrDefault(Role.LIGHTS, List.of())) keptLights.add(light.toAbsolutePath().normalize());
                    lightsBayer = pending.bayer.keeping(keptLights);
                    fitsNeedExplicitRowOrder = !lightsBayer.missingRowOrder().isEmpty();
                    fillFromHeaders();
                    for (Role role : Role.values()) {
                        List<Path> files = accepted.files().get(role);
                        int excluded = (int) omitted.stream().filter(path -> pending.inputs.files().getOrDefault(role, List.of()).contains(path)).count();
                        counts.get(role).setText(files == null ? "Omitted" : accepted.masters().contains(role) ? "Existing master FITS"
                                : files.size() + " image candidates" + (excluded == 0 ? "" : " (" + excluded + " excluded)"));
                    }
                    message(omitted.isEmpty() ? "Inputs counted. Confirm role matching and camera interpretation; RAW decoding is checked during preparation."
                            : "Inputs counted. " + omitted.size() + " file(s) excluded. Confirm role matching and camera interpretation.");
                    refresh();
                } catch (IOException invalid) { failed(invalid.getMessage()); }
            });
        } catch (IOException invalid) { failed(invalid.getMessage()); }
    }

    /** Header classification captured with the inventory, so the question is shown only after the worker returns. */
    private record Inspection(FramePreparationService.Inputs inputs, List<PreparationCohort.Question> questions,
                              PreparationCohort.LightsBayer bayer) { }

    /**
     * Selects Colour (Bayer CFA) when every kept FITS light is a raw colour mosaic, and the camera's preset when its
     * header names a Seestar. Values filled this way follow the next inspection; the observer's own choices are never
     * replaced. EDT only.
     */
    private void fillFromHeaders() {
        boolean mosaics = lightsBayer != null && lightsBayer.allMosaics();
        fillingFromHeaders = true;
        try {
            if (sensor.getSelectedItem() == null || sensorFromHeaders) {
                if (mosaics) {
                    sensor.setSelectedItem(PreparationRequest.Sensor.CFA);
                    sensorFromHeaders = true;
                } else if (sensorFromHeaders) {
                    sensor.setSelectedIndex(-1);
                    sensorFromHeaders = false;
                }
            }
            if (!cameraChosen) {
                CameraBayerPreset camera = mosaics ? CameraBayerPreset.forCamera(lightsBayer.any()) : null;
                if (camera != null) {
                    cameraPreset.select(camera);
                    presetFromHeaders = true;
                } else if (presetFromHeaders) {
                    cameraPreset.select(CameraBayerPreset.METADATA);
                    presetFromHeaders = false;
                }
            }
        } finally { fillingFromHeaders = false; }
    }

    /** Opens on one folder of lights, as the import does for raw colour exposures, and inspects it. EDT only. */
    void startWithLights(Path lights) {
        if (closed || busy || lights == null) return;
        root.setText("");
        inputs.values().forEach(field -> field.setText(""));
        inputs.get(Role.LIGHTS).setText(lights.toString());
        inspect();
    }

    /** Asks which different files to leave out. Cancel leaves the folder selection unchanged. */
    private List<Path> choose(PreparationCohort.Question question) {
        boolean majority = question.excludeMinority();
        JTextArea details = new JTextArea(question.details());
        details.setEditable(false);
        details.setFont(UiStyle.bodyFont());
        JScrollPane scroll = new JScrollPane(details);
        scroll.setPreferredSize(new Dimension(520, 180));
        JList<PreparationCohort.Group> choices = new JList<>(question.groups().toArray(PreparationCohort.Group[]::new));
        choices.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        choices.setSelectedIndex(0);
        JPanel form = new JPanel(new BorderLayout(0, UiStyle.space(8)));
        form.add(new JLabel("<html><body style='width:460px'>" + question.prompt() + "</body></html>"), BorderLayout.NORTH);
        form.add(majority ? scroll : new JScrollPane(choices), BorderLayout.CENTER);
        String confirm = majority ? "Exclude and continue" : "Keep selected group";
        Object[] options = {confirm, "Cancel"};
        int answer = JOptionPane.showOptionDialog(this, form, question.role() + " files", JOptionPane.DEFAULT_OPTION,
                JOptionPane.QUESTION_MESSAGE, null, options, options[0]);
        if (answer != 0) return null;
        int kept = majority ? 0 : choices.getSelectedIndex();
        if (kept < 0) return null;
        return question.omittedByKeeping(kept);
    }

    /** Runs one short operation off the EDT; edits invalidate its delivery and closing cancels its ownership. */
    private <T> void background(Checked<T> operation, Consumer<T> completed) {
        long version = ++inspectionVersion;
        if (inspection != null) inspection.cancel(true);
        message("Inspecting…");
        SwingWorker<T, Void> worker = new SwingWorker<>() {
            /** Performs filesystem reads or instruction generation without blocking Swing. */
            @Override protected T doInBackground() throws Exception { return operation.get(); }
            /** Delivers only the current request while the window is still open. */
            @Override protected void done() {
                if (closed || closing.getAsBoolean() || inspectionVersion != version) return;
                try { completed.accept(get()); } catch (CancellationException ignored) { }
                catch (Exception failure) { failed(reason(failure)); }
            }
        };
        inspection = worker;
        worker.execute();
    }

    /** One checked background operation, including filesystem inspection and recipe generation. */
    @FunctionalInterface private interface Checked<T> { T get() throws Exception; }

    /** Requires all explicit confirmations again whenever a recipe control changes. */
    private void recipeChanged() {
        if (updating) return;
        recipeConfirmed.setSelected(false);
        refresh();
    }

    /** Invalidates an earlier file inventory immediately on folder edits. */
    private void invalidateInputs() {
        if (updating) return;
        inspectionVersion++;
        inspected = null;
        omittedInputs = Set.of();
        fitsNeedExplicitRowOrder = false;
        lightsBayer = null;
        rolesConfirmed.setSelected(false);
        recipeConfirmed.setSelected(false);
        counts.values().forEach(label -> label.setText("Not inspected"));
        refresh();
    }

    /** Recomputes readiness from evidence and user choices; candidate suffixes never become decoded-image guarantees. */
    private void refresh() {
        boolean cfa = sensor.getSelectedItem() == PreparationRequest.Sensor.CFA;
        cfaOptions.setVisible(cfa);
        advancedCfa.setVisible(showAdvanced.isSelected());
        boolean manual = bayer.getSelectedItem() != PreparationRequest.Bayer.METADATA;
        offsetX.setEnabled(!busy && cfa && manual);
        offsetY.setEnabled(!busy && cfa && manual);
        stack.setEnabled(!busy);
        boolean available = siril.installation != null;
        Path destination = null;
        String outputProblem = null;
        try { destination = outputParent(); } catch (IOException invalid) { outputProblem = invalid.getMessage(); }
        boolean missingRowOrder = cfa && rowOrder.getSelectedItem() == PreparationRequest.RowOrder.METADATA && fitsNeedExplicitRowOrder;
        String cfaProblem = cfaProblem();
        boolean ready = !busy && !closed && available && inspected != null && rolesConfirmed.isSelected()
                && recipeConfirmed.isSelected() && sensor.getSelectedItem() != null && destination != null && !missingRowOrder
                && cfaProblem == null;
        prepare.setEnabled(ready);
        preview.setEnabled(!busy && available && inspected != null);
        prepareReadinessStyles();
        clearReadiness();
        if (busy) appendReadiness("A processing job is running.\n\n", false);
        appendReadiness(available ? "✓ Siril CLI checked\n" : "○ Siril needs an installation check\n", !available);
        appendReadiness(inspected != null ? "✓ Inputs counted\n" : "○ Inspect selected inputs\n", inspected == null);
        appendReadiness(rolesConfirmed.isSelected() ? "✓ Folder roles confirmed\n" : "○ Confirm folder roles\n", !rolesConfirmed.isSelected());
        appendReadiness(recipeConfirmed.isSelected() ? "✓ Recipe confirmed\n" : "○ Confirm the recipe\n", !recipeConfirmed.isSelected());
        if (outputProblem != null) appendReadiness("○ " + outputProblem + "\n", true);
        boolean sensorMissing = sensor.getSelectedItem() == null;
        appendReadiness("\nEffective recipe\nEngine: Siril\n", false);
        appendReadiness("Input: " + (sensorMissing ? "choose camera interpretation" : sensor.getSelectedItem()) + "\n", sensorMissing);
        if (cfaProblem != null) appendReadiness("○ " + cfaProblem + "\n", true);
        if (missingRowOrder) appendReadiness("○ FITS files lack ROWORDER metadata. Select Top-down or Bottom-up under advanced options.\n", true);
        if (cfa) appendCfaReadiness(manual);
        if (inspected != null) {
            StringBuilder roles = new StringBuilder();
            for (Role role : Role.values()) roles.append('\n').append(role).append(": ")
                    .append(inspected.files().containsKey(role) ? inspected.files().get(role).size() : "omitted");
            if (!inspected.files().containsKey(Role.DARKS)) roles.append("\n\nNo dark subtraction will be performed.");
            if (inspected.files().containsKey(Role.FLATS) && !inspected.files().containsKey(Role.BIASES) && !inspected.files().containsKey(Role.DARK_FLATS)) {
                roles.append("\nFlats will be normalized without bias or dark-flat subtraction.");
            }
            if (!omittedInputs.isEmpty()) {
                roles.append("\n\nExcluded after inspection:");
                int listed = 0;
                for (Path omitted : omittedInputs) {
                    if (listed == 8) { roles.append("\nand ").append(omittedInputs.size() - listed).append(" more"); break; }
                    roles.append('\n').append(omitted.getFileName());
                    listed++;
                }
            }
            appendReadiness(roles.toString(), false);
        }
        StringBuilder rest = new StringBuilder("\n\nRegistration: reference size, dark margins retained for drift/dither analysis.");
        if (destination != null) rest.append("\n\nOutput parent").append(output.getText().isBlank() ? " (lights source folder): " : ": ").append(destination)
                .append("\nA new spacepixels_prepared_… run folder will be created here.");
        rest.append("\n\nReference stack: ").append(stack.isSelected() ? "yes" : "no");
        rest.append("\nAfter preparation: ").append(importFrames.isSelected() ? "import, then close this window" : "keep output");
        rest.append("\nWorking files: ").append(keepWorkingFiles.isSelected() ? "retained" : "removed; final images and logs kept");
        rest.append("\n\nSiril validates RAW decoding and may exclude lights during registration. At least three validated registered exposures are required; exclusions are recorded in the manifest.");
        appendReadiness(rest.toString(), false);
        readiness.setCaretPosition(0);
        revalidate();
    }

    /**
     * A contradiction between the camera interpretation and the inspected lights' Bayer cards that preparation would
     * reject, or null. Raw colour lights cannot be prepared as monochrome, and with the pattern taken from the files
     * every FITS light must name the same one. EDT only.
     */
    private String cfaProblem() {
        if (lightsBayer == null || lightsBayer.mosaics().isEmpty()) {
            if (sensor.getSelectedItem() == PreparationRequest.Sensor.CFA && bayer.getSelectedItem() == PreparationRequest.Bayer.METADATA
                    && lightsBayer != null && !lightsBayer.fits().isEmpty()) {
                return "The FITS lights have no BAYERPAT. Choose a camera preset or an explicit Bayer pattern.";
            }
            return null;
        }
        if (sensor.getSelectedItem() == PreparationRequest.Sensor.MONO) {
            return "The FITS lights are raw colour (BAYERPAT " + lightsBayer.any().pattern() + "). Choose Colour (Bayer CFA).";
        }
        if (sensor.getSelectedItem() != PreparationRequest.Sensor.CFA || bayer.getSelectedItem() != PreparationRequest.Bayer.METADATA) return null;
        if (!lightsBayer.allMosaics()) return "Some FITS lights have no BAYERPAT. Choose a camera preset or an explicit Bayer pattern.";
        boolean samePattern = lightsBayer.mosaics().values().stream().map(BayerMosaic::pattern).distinct().count() == 1;
        if (!samePattern) return "The FITS lights name different Bayer patterns. Keep one group of lights.";
        return null;
    }

    /**
     * The effective Bayer interpretation with the source of each part: the files, a camera preset, or Custom. A choice
     * that overrides what the files say adds a warning; it does not block preparation. EDT only.
     */
    private void appendCfaReadiness(boolean manual) {
        CameraBayerPreset preset = cameraPreset.selected();
        String chosen = preset.camera() ? preset.label() + " preset" : "Custom";
        // Camera RAW files carry no FITS cards; Siril decodes their mosaic during conversion.
        boolean rawOnly = lightsBayer != null && lightsBayer.fits().isEmpty();
        String fromFiles = rawOnly ? "from the files, decoded by Siril during conversion" : "from the files";
        BayerMosaic files = lightsBayer == null ? null : lightsBayer.common();
        StringBuilder text = new StringBuilder();
        List<String> warnings = new ArrayList<>();

        PreparationRequest.Bayer pattern = (PreparationRequest.Bayer) bayer.getSelectedItem();
        if (pattern == PreparationRequest.Bayer.METADATA) {
            text.append("Bayer: ").append(files != null ? files.pattern() + " (from the files)" : fromFiles);
        } else {
            text.append("Bayer: ").append(pattern).append(" (").append(chosen).append(')');
            if (files != null && !files.pattern().equals(pattern.name())) {
                warnings.add("The files say " + files.pattern() + "; " + pattern + " overrides them.");
            }
        }

        PreparationRequest.RowOrder rows = (PreparationRequest.RowOrder) rowOrder.getSelectedItem();
        if (rows == PreparationRequest.RowOrder.METADATA) {
            if (files != null && files.hasRowOrder()) text.append("\nRows: ").append(BayerMosaic.rowOrderText(files.rowOrder())).append(" (from the files)");
            else if (!fitsNeedExplicitRowOrder) text.append("\nRows: ").append(fromFiles);
        } else {
            String chosenRows = rows == PreparationRequest.RowOrder.TOP_DOWN ? "TOP-DOWN" : "BOTTOM-UP";
            boolean filesHaveNone = lightsBayer != null && !lightsBayer.fits().isEmpty() && lightsBayer.missingRowOrder().size() == lightsBayer.fits().size();
            text.append("\nRows: ").append(BayerMosaic.rowOrderText(chosenRows)).append(" (").append(chosen)
                    .append(filesHaveNone ? "; the files have no ROWORDER" : "").append(')');
            if (files != null && files.hasRowOrder() && !files.rowOrder().equals(chosenRows)) {
                warnings.add("The files say " + BayerMosaic.rowOrderText(files.rowOrder()) + "; " + BayerMosaic.rowOrderText(chosenRows) + " overrides them.");
            }
        }

        if (!manual) {
            if (files != null) {
                text.append("\nBayer offsets: ").append(files.effectiveOffsetX()).append(", ").append(files.effectiveOffsetY())
                        .append(files.hasOffsets() ? " (from the files)" : " (none in the files)");
            } else text.append("\nBayer offsets: ").append(fromFiles);
        } else {
            int x = (Integer) offsetX.getSelectedItem();
            int y = (Integer) offsetY.getSelectedItem();
            text.append("\nBayer offsets: ").append(x).append(", ").append(y).append(" (").append(chosen).append(')');
            if (files != null && files.hasOffsets() && (files.effectiveOffsetX() != x || files.effectiveOffsetY() != y)) {
                warnings.add("The files say offsets " + files.effectiveOffsetX() + ", " + files.effectiveOffsetY() + "; " + x + ", " + y + " override them.");
            }
        }
        appendReadiness(text.toString(), false);
        for (String warning : warnings) appendReadiness("\n⚠ " + warning, true);
    }

    /** Uses the current theme colours so validation lines stay red after a look-and-feel change. */
    private void prepareReadinessStyles() {
        StyledDocument document = readiness.getStyledDocument();
        Style normal = document.getStyle("normal");
        StyleConstants.setFontFamily(normal, UiStyle.bodyFont().getFamily());
        StyleConstants.setFontSize(normal, UiStyle.bodyFont().getSize());
        Color body = UIManager.getColor("Label.foreground");
        if (body != null) StyleConstants.setForeground(normal, body);
        Style error = document.getStyle("error");
        Color red = UIManager.getColor("Component.error.foreground");
        StyleConstants.setForeground(error, red != null ? red : new Color(0xC62828));
        StyleConstants.setFontFamily(error, UiStyle.bodyFont().getFamily());
        StyleConstants.setFontSize(error, UiStyle.bodyFont().getSize());
    }

    /** Replaces the readiness text with one block, used for a finished run or a failed one. */
    private void replaceReadiness(String text, boolean error) {
        prepareReadinessStyles();
        clearReadiness();
        appendReadiness(text, error);
        readiness.setCaretPosition(0);
    }

    /** Removes the previous readiness text before rewriting it. */
    private void clearReadiness() {
        try { readiness.getStyledDocument().remove(0, readiness.getStyledDocument().getLength()); }
        catch (BadLocationException ignored) { readiness.setText(""); }
    }

    /** Adds one readiness passage. Validation failures use the error style. */
    private void appendReadiness(String text, boolean error) {
        StyledDocument document = readiness.getStyledDocument();
        try { document.insertString(document.getLength(), text, document.getStyle(error ? "error" : "normal")); }
        catch (BadLocationException ignored) { }
    }

    /** Wraps readiness text to the pane width inside the summary scroll pane. */
    private static final class WrappingText extends JTextPane {
        /** Tracks the viewport width so lines wrap instead of growing a horizontal scrollbar. */
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
    }

    /** Starts only an enabled, still-confirmed request, rechecking the native application job slot in the shell. */
    private void start() {
        if (!prepare.isEnabled()) return;
        try { run.accept(selection()); } catch (Exception failure) { failed(reason(failure)); }
    }

    /** Shows generated instructions without executing external software or admitting a heavy job. */
    private void preview() {
        try {
            Selection selected = selection();
            background(() -> FramePreparationService.preview(selected.request()), text -> {
                JTextArea details = new JTextArea(text, 28, 80);
                details.setEditable(false);
                details.setCaretPosition(0);
                JOptionPane.showMessageDialog(this, new JScrollPane(details), "Preparation instructions", JOptionPane.INFORMATION_MESSAGE);
            });
        } catch (Exception failure) { failed(reason(failure)); }
    }

    /** A labelled path editor that keeps its preferred width, shrinks in narrow forms and retains a keyboard-accessible chooser. */
    private JPanel pathRow(String title, JTextField field, boolean files, JButton extra) {
        JPanel panel = new JPanel(new BorderLayout(UiStyle.space(6), UiStyle.space(3))) {
            /** A path editor retains its natural height rather than absorbing a tall window's spare vertical space. */
            @Override public Dimension getMaximumSize() { return new Dimension(Integer.MAX_VALUE, getPreferredSize().height); }
        };
        panel.setAlignmentX(LEFT_ALIGNMENT);
        panel.setBorder(BorderFactory.createEmptyBorder(UiStyle.space(3), 0, UiStyle.space(5), 0));
        JLabel label = new JLabel(title);
        AccessibleControls.label(label, field, title);
        panel.add(label, BorderLayout.NORTH);
        JPanel edit = new JPanel(new BorderLayout(UiStyle.space(6), 0)) {
            /** Long paths scroll inside the editor instead of stretching it across a wide window. */
            @Override public Dimension getMaximumSize() { return getPreferredSize(); }
        };
        edit.add(field, BorderLayout.CENTER);
        JButton browse = new JButton("Browse…");
        browse.setToolTipText(files ? "Choose a folder of calibration exposures or an existing master FITS file." : "Choose the folder for " + title.toLowerCase(java.util.Locale.ROOT) + ".");
        browse.addActionListener(event -> {
            JFileChooser chooser = WindowSizing.fileChooser(browseStart(field));
            chooser.setFileSelectionMode(files ? JFileChooser.FILES_AND_DIRECTORIES : JFileChooser.DIRECTORIES_ONLY);
            chooser.setDialogTitle(title);
            if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) field.setText(chooser.getSelectedFile().getAbsolutePath());
        });
        editors.add(browse);
        Box buttons = fixedButtons(browse, extra);
        edit.add(buttons, BorderLayout.EAST);
        JPanel line = new JPanel();
        line.setLayout(new BoxLayout(line, BoxLayout.X_AXIS));
        line.add(edit);
        line.add(Box.createHorizontalGlue());
        panel.add(line, BorderLayout.CENTER);
        return panel;
    }

    /** Adds a CFA option with an associated label and natural editor size. */
    private static void addCfaRow(JPanel parent, int row, String title, JComponent value) {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0; c.gridy = row; c.anchor = GridBagConstraints.WEST; c.insets = new Insets(3, 3, 3, 12);
        JLabel label = new JLabel(title);
        AccessibleControls.label(label, value, title);
        parent.add(label, c);
        c.gridx = 1; c.weightx = 1;
        parent.add(value, c);
    }

    /** A theme-aware section containing vertically stacked, naturally sized controls. */
    private static JPanel section(String title) {
        return section(title, false);
    }

    /** Optionally emphasizes an integration heading using the selected theme's body font. */
    private static JPanel section(String title, boolean bold) {
        JPanel panel = new JPanel() {
            /** Section height follows its controls, leaving spare viewport height below the complete form. */
            @Override public Dimension getMaximumSize() { return new Dimension(Integer.MAX_VALUE, getPreferredSize().height); }
        };
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setAlignmentX(LEFT_ALIGNMENT);
        var border = BorderFactory.createTitledBorder(title);
        if (bold) border.setTitleFont(UiStyle.bodyFont().deriveFont(Font.BOLD));
        panel.setBorder(BorderFactory.createCompoundBorder(border,
                BorderFactory.createEmptyBorder(UiStyle.space(7), UiStyle.space(9), UiStyle.space(7), UiStyle.space(9))));
        return panel;
    }

    /** A wrapping natural-size row, so controls remain reachable at enlarged interface sizes. */
    private static JPanel row(Component... components) {
        JPanel panel = new JPanel(new WrapLayout(FlowLayout.LEFT, UiStyle.space(6), UiStyle.space(4)));
        panel.setAlignmentX(LEFT_ALIGNMENT);
        for (Component component : components) panel.add(component);
        return panel;
    }

    /** Keeps paired actions at their natural width; the adjacent path editor absorbs width changes without wrapping buttons away. */
    private static Box fixedButtons(JComponent... components) {
        Box box = Box.createHorizontalBox();
        for (JComponent component : components) if (component != null) {
            if (box.getComponentCount() > 0) box.add(Box.createHorizontalStrut(UiStyle.space(6)));
            box.add(component);
        }
        return box;
    }

    /** A relative-size heading that follows the selected appearance theme. */
    private static JLabel heading(String title) {
        JLabel label = new JLabel(title);
        label.setFont(UiStyle.sectionFont());
        label.setAlignmentX(LEFT_ALIGNMENT);
        return label;
    }

    /** Re-measures guidance after its allocated width changes, so the first narrow layout reserves every wrapped line. */
    private static JComponent help(String text) {
        WrappingHelpLabel label = new WrappingHelpLabel(text, 720);
        label.addComponentListener(new java.awt.event.ComponentAdapter() {
            private int width = -1;
            /** Invalidates cached BoxLayout heights once the actual wrapping width is known. */
            @Override public void componentResized(java.awt.event.ComponentEvent event) {
                if (width != label.getWidth()) { width = label.getWidth(); label.revalidate(); }
            }
        });
        return label;
    }

    /**
     * Directory a Browse dialog opens. An input that already has a file or folder keeps it.
     * An empty calibration or lights field opens in the observation-session folder, or, when that is empty,
     * in the folder that contains the lights so neighbouring darks and flats are visible.
     */
    private File browseStart(JTextField field) {
        Path current = path(field.getText());
        if (field != root && !inputs.containsValue(field)) return current == null ? null : current.toFile();
        return inputBrowseStart(current, field == root ? null : path(root.getText()),
                field == root || field == inputs.get(Role.LIGHTS) ? null : path(inputs.get(Role.LIGHTS).getText()));
    }

    /**
     * Starting directory for an empty input field. A session folder takes precedence over the lights.
     * The lights themselves open one level up, beside that folder. A missing path is ignored.
     */
    static File inputBrowseStart(Path current, Path session, Path lights) {
        File chosen = existing(current);
        if (chosen != null) return chosen;
        File sessionDirectory = directory(session);
        if (sessionDirectory != null) return sessionDirectory;
        File lightsDirectory = directory(lights);
        if (lightsDirectory == null) return null;
        File parent = lightsDirectory.getParentFile();
        return parent != null && parent.isDirectory() ? parent : lightsDirectory;
    }

    /** An existing file or directory, or null when the path is blank or missing. */
    private static File existing(Path path) {
        if (path == null) return null;
        File file = path.toFile();
        return file.exists() ? file : null;
    }

    /** An existing directory, or null for a file, a blank path or a missing path. */
    private static File directory(Path path) {
        File file = existing(path);
        return file != null && file.isDirectory() ? file : null;
    }

    /** Converts an optional path field, retaining invalid text for a later actionable error. */
    private static Path path(String text) {
        if (text == null || text.isBlank()) return null;
        try { return Path.of(text.strip()); } catch (RuntimeException invalid) { return null; }
    }

    /** Observes edits without reading files or launching work from a document callback. */
    private static void changed(JTextField field, Runnable action) {
        field.getDocument().addDocumentListener(new DocumentListener() {
            /** Invalidates input evidence after inserted text. */
            @Override public void insertUpdate(DocumentEvent event) { action.run(); }
            /** Invalidates input evidence after removed text. */
            @Override public void removeUpdate(DocumentEvent event) { action.run(); }
            /** Treats styled document edits consistently with ordinary text edits. */
            @Override public void changedUpdate(DocumentEvent event) { action.run(); }
        });
    }

    /** Keeps operational messages selectable via the readiness pane and concise in the footer. */
    private void message(String text) {
        String line = text.replace('\n', ' ');
        feedback.setText(line.length() > 130 ? line.substring(0, 127) + "…" : line);
        feedback.setToolTipText(text);
    }

    /** Unwraps worker completion failures for a concise user-facing explanation. */
    private static String reason(Throwable failure) {
        while (failure.getCause() != null && (failure instanceof java.util.concurrent.ExecutionException || failure instanceof java.util.concurrent.CompletionException)) failure = failure.getCause();
        return failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
    }

    /** Probes only the selected CLI with a private workspace and joins its process tree before returning. */
    private static Installation checkInstallation(Path selected) throws Exception {
        // A reused SwingWorker thread can still be interrupted by an earlier cancelled task. That is not this check.
        Thread.interrupted();
        Path executable = SirilInstallation.resolve(selected);
        Path workspace = Files.createTempDirectory("spacepixels-tool-check-");
        try {
            Files.writeString(workspace.resolve("siril.cfg"), SirilPreparationRecipe.configuration());
            var result = PreparationProcess.run(SirilInstallation.probe(executable, workspace), workspace, Map.of("LC_ALL", "C", "LANG", "C"),
                    workspace.resolve("check.log"), Duration.ofSeconds(15), Thread.currentThread()::isInterrupted);
            return new Installation(executable, SirilInstallation.describeProbe(result.output()));
        } finally {
            try (var entries = Files.walk(workspace)) {
                for (Path entry : entries.sorted(java.util.Comparator.reverseOrder()).toList()) {
                    try {
                        Files.deleteIfExists(entry);
                    } catch (IOException ignored) {
                        entry.toFile().deleteOnExit();
                    }
                }
            } catch (IOException ignored) { }
        }
    }

    /** Underlined manual text beside Get Siril. It is ordinary text, and Enter, Space or a click opens it. */
    private JLabel sirilManualLink() {
        JLabel link = new JLabel("How SpacePixels uses Siril");
        link.setFont(UiStyle.bodyFont().deriveFont(Map.of(TextAttribute.UNDERLINE, TextAttribute.UNDERLINE_ON)));
        link.setForeground(UiStyle.linkColor());
        link.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        link.setToolTipText(SIRIL_PREPARATION_MANUAL_URL);
        link.setFocusable(true);
        link.getAccessibleContext().setAccessibleName("Open the manual section that explains how Prepare Frames uses Siril");
        link.getAccessibleContext().setAccessibleDescription(SIRIL_PREPARATION_MANUAL_URL);
        link.addMouseListener(new MouseAdapter() {
            /** Opens the manual section on a primary click. */
            @Override public void mouseClicked(MouseEvent event) {
                if (SwingUtilities.isLeftMouseButton(event)) openSirilManual();
            }
        });
        link.addKeyListener(new KeyAdapter() {
            /** Opens the manual section once the text has keyboard focus. */
            @Override public void keyPressed(KeyEvent event) {
                if (event.getKeyCode() == KeyEvent.VK_ENTER || event.getKeyCode() == KeyEvent.VK_SPACE) {
                    openSirilManual();
                    event.consume();
                }
            }
        });
        return link;
    }

    /** Opens the published manual section that explains the fixed Siril recipe. */
    private void openSirilManual() {
        try {
            Desktop.getDesktop().browse(URI.create(SIRIL_PREPARATION_MANUAL_URL));
        } catch (Exception failure) {
            message(reason(failure));
        }
    }

    /** Cancels form-owned inspection/probes; an admitted processing job is cancelled by the owning preparation window. */
    @Override public void close() {
        if (closed) return;
        closed = true;
        inspectionVersion++;
        if (inspection != null) inspection.cancel(true);
        siril.close();
    }

    /** One external application's path, bounded probe, saved selection and stale-result guard. */
    private final class SirilRow extends JPanel implements AutoCloseable {
        private final JTextField path = new JTextField(27);
        private final JLabel status = new JLabel("Not configured");
        private final JButton browse = new JButton("Browse…");
        private final JButton check = new JButton("Check");
        private SwingWorker<Installation, Void> worker;
        private Installation installation;
        private long version;
        private boolean settingPath;

        /** Creates an installation row without launching the tool or automatically saving any preference. */
        SirilRow(String saved) {
            setLayout(new BorderLayout(UiStyle.space(6), UiStyle.space(3)));
            setAlignmentX(LEFT_ALIGNMENT);
            path.setText(saved == null ? "" : saved);
            path.setToolTipText("Point to the Siril installation folder, or to the siril-cli executable "
                    + "(siril-cli.exe on Windows). Siril " + SirilInstallation.MINIMUM_VERSION + " or newer is required.");
            path.getAccessibleContext().setAccessibleName("Siril installation path");
            path.getAccessibleContext().setAccessibleDescription("Siril installation folder, or the siril-cli executable. On Windows the executable is siril-cli.exe.");
            if (!path.getText().isBlank()) status.setText("Saved path · not checked in this window");
            add(path, BorderLayout.CENTER);
            add(fixedButtons(browse, check), BorderLayout.EAST);
            JButton download = AccessibleControls.link("Get Siril", "Download Siril", () -> {
                try { Desktop.getDesktop().browse(URI.create(SirilInstallation.WEBSITE)); } catch (Exception failure) { message(reason(failure)); }
            });
            add(row(status, download, sirilManualLink()), BorderLayout.SOUTH);
            browse.setToolTipText("Choose the Siril installation folder, or the siril-cli executable.");
            check.setToolTipText("Identify the selected command-line tool without processing any images.");
            browse.addActionListener(event -> {
                JFileChooser chooser = WindowSizing.fileChooser(null);
                chooser.setFileSelectionMode(JFileChooser.FILES_AND_DIRECTORIES);
                chooser.setDialogTitle("Siril installation folder or siril-cli");
                if (chooser.showOpenDialog(PreparationPanel.this) == JFileChooser.APPROVE_OPTION) {
                    path.setText(chooser.getSelectedFile().getAbsolutePath());
                    check();
                }
            });
            check.addActionListener(event -> check());
            changed(path, () -> {
                if (settingPath) return;
                version++;
                installation = null;
                status.setText(path.getText().isBlank() ? "Not configured" : "Changed path · check required");
                recipeChanged();
            });
        }

        /** Runs a request-specific check; later edits, checks or closure make its result obsolete. */
        private void check() {
            Path selected = PreparationPanel.path(path.getText());
            long request = ++version;
            installation = null;
            status.setText("Checking…");
            check.setEnabled(false);
            if (worker != null) worker.cancel(true);
            worker = new SwingWorker<>() {
                /** Performs the bounded CLI probe outside Swing. */
                @Override protected Installation doInBackground() throws Exception { return probe.check(selected); }
                /** Applies only the latest selected installation and saves its explicit preference snapshot. */
                @Override protected void done() {
                    if (closed || closing.getAsBoolean() || version != request) return;
                    check.setEnabled(!busy);
                    try {
                        installation = get();
                        settingPath = true;
                        path.setText(installation.executable().toString());
                        settingPath = false;
                        status.setText("Available · " + installation.version());
                        AppConfig config = settings.getConfig();
                        config.sirilExecutablePath = installation.executable().toString();
                        AppConfig snapshot = config.copy();
                        storage.submit("Application defaults", () -> { settings.save(snapshot); return null; }).whenComplete((value, failure) -> EventQueue.invokeLater(() -> {
                            if (!closed && version == request && failure != null) {
                                status.setText("Available · path not saved");
                                message("The selected tool works, but its path was not saved: " + reason(failure));
                            }
                        }));
                    } catch (CancellationException ignored) { }
                    catch (Exception failure) {
                        Throwable cause = failure instanceof java.util.concurrent.ExecutionException ? failure.getCause() : failure;
                        if (cause instanceof CancellationException || cause instanceof InterruptedException) return;
                        status.setText("Cannot use this installation");
                        message(reason(failure));
                    }
                    recipeChanged();
                }
            };
            worker.execute();
            refresh();
        }

        /** Keeps the single installation row at its natural height on the first layout pass. */
        @Override public Dimension getMaximumSize() { return new Dimension(Integer.MAX_VALUE, getPreferredSize().height); }

        /** Follows the shared job lock while keeping a running probe's Check action disabled. */
        void setEditable(boolean enabled) { path.setEnabled(enabled); browse.setEnabled(enabled); check.setEnabled(enabled && (worker == null || worker.isDone())); }

        /** Cancels the owned probe; its process helper still joins cleanup before its worker body exits. */
        @Override public void close() { version++; if (worker != null) worker.cancel(true); }
    }
}
