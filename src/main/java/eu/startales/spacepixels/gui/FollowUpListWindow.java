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

import eu.startales.spacepixels.mpc.FollowUpForecast;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The objects awaiting follow-up ({@link FollowUpList}): each with its latest observation, the next dark window in which
 * it can be observed, and when its prediction passes 2° (or the planner's other limit). <b>Open planner</b> opens the
 * Follow-up planner on an entry without its report; <b>Remove</b> takes it off the list.
 */
final class FollowUpListWindow extends JDialog {
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM yyyy HH:mm 'UTC'", Locale.US).withZone(ZoneOffset.UTC);
    private static final String[] COLUMNS = {"Object", "Latest observation", "Next dark window", "Prediction usable until", "Added"};

    private final FollowUpList list;
    private final FollowUpPlanner.StarFetcher stars;
    private final java.util.function.Supplier<eu.startales.spacepixels.config.AppConfig> config;
    private final java.util.function.DoubleSupplier cloudSpread;
    private final DefaultTableModel model = new DefaultTableModel(COLUMNS, 0) {
        @Override public boolean isCellEditable(int row, int column) { return false; }
    };
    private final JTable table = new JTable(model);
    private final JButton open = new JButton("Open planner");
    private final JButton remove = new JButton("Remove");
    private final JLabel note = new JLabel();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "SpacePixels-follow-up-list");
        t.setDaemon(true);
        return t;
    });
    private List<FollowUpList.Entry> entries = List.of();
    /** Keys of entries whose linked nights changed after their orbit was saved; they open only after a refit. EDT only. */
    private final java.util.Set<String> outOfDate = new java.util.HashSet<>();
    private AtomicBoolean computing;
    private FollowUpPlanner planner;
    /** The time the windows are counted from; the current time unless a test sets it. */
    private final java.util.function.Supplier<Instant> now;

    FollowUpListWindow(Window owner, FollowUpList list, FollowUpPlanner.StarFetcher stars,
                       java.util.function.Supplier<eu.startales.spacepixels.config.AppConfig> config) {
        this(owner, list, stars, config, Instant::now, SessionSearchPanel::savedProfileCloudSpread);
    }

    FollowUpListWindow(Window owner, FollowUpList list, FollowUpPlanner.StarFetcher stars,
                       java.util.function.Supplier<eu.startales.spacepixels.config.AppConfig> config,
                       java.util.function.DoubleSupplier cloudSpread) {
        this(owner, list, stars, config, Instant::now, cloudSpread);
    }

    FollowUpListWindow(Window owner, FollowUpList list, FollowUpPlanner.StarFetcher stars,
                       java.util.function.Supplier<eu.startales.spacepixels.config.AppConfig> config, java.util.function.Supplier<Instant> now) {
        this(owner, list, stars, config, now, SessionSearchPanel::savedProfileCloudSpread);
    }

    FollowUpListWindow(Window owner, FollowUpList list, FollowUpPlanner.StarFetcher stars,
                       java.util.function.Supplier<eu.startales.spacepixels.config.AppConfig> config,
                       java.util.function.Supplier<Instant> now, java.util.function.DoubleSupplier cloudSpread) {
        super(owner, "Follow-up list", ModalityType.MODELESS);
        this.list = list;
        this.stars = stars;
        this.config = config;
        this.now = now;
        this.cloudSpread = cloudSpread == null ? SessionSearchPanel::savedProfileCloudSpread : cloudSpread;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        JPanel content = new JPanel(new BorderLayout(0, UiStyle.space(6)));
        content.setBorder(BorderFactory.createEmptyBorder(UiStyle.space(8), UiStyle.space(8), UiStyle.space(8), UiStyle.space(8)));
        content.add(new JLabel("<html><div style='width:" + UiStyle.space(640) + "px'>The objects you put on the list from the "
                + "Follow-up planner (<b>Add to follow-up list</b>). Each keeps its orbit as it was when added, or when its "
                + "planner was last opened from its report; open the report to fit newly linked nights.</div></html>"), BorderLayout.NORTH);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setAutoCreateRowSorter(false);
        table.setFillsViewportHeight(true);
        table.getSelectionModel().addListSelectionListener(e -> showState());
        table.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2 && table.getSelectedRow() >= 0) openPlanner();
            }
        });
        JScrollPane scroll = new JScrollPane(table);
        scroll.setPreferredSize(new Dimension(UiStyle.space(860), UiStyle.space(260)));
        content.add(scroll, BorderLayout.CENTER);
        open.setToolTipText("Open the Follow-up planner on the chosen object, without its report");
        open.addActionListener(e -> openPlanner());
        remove.setToolTipText("Take the chosen object off the list");
        remove.addActionListener(e -> removeChosen());
        JPanel bottom = new JPanel(new FlowLayout(FlowLayout.LEFT, UiStyle.space(6), 0));
        bottom.add(open);
        bottom.add(remove);
        bottom.add(note);
        content.add(bottom, BorderLayout.SOUTH);
        setContentPane(content);
        pack();
        setLocationRelativeTo(owner);
        reload();
    }

    /** Reads the list again and works out each entry's dark window and limit on the worker thread. */
    void reload() {
        if (computing != null) computing.set(true);
        entries = list.entries();
        model.setRowCount(0);
        for (var e : entries) {
            model.addRow(new Object[]{e.label(), WHEN.format(e.latest()), "…", "…", added(e)});
        }
        note.setText(entries.isEmpty() ? "No object on the list yet." : "");
        showState();
        AtomicBoolean cancelled = new AtomicBoolean();
        computing = cancelled;
        var snapshot = entries;
        Instant from = now.get();
        try {
            worker.execute(() -> {
                for (int i = 0; i < snapshot.size() && !cancelled.get(); i++) {
                    var entry = snapshot.get(i);
                    boolean changed = FollowUpList.linksChanged(entry);
                    String[] cells = cells(entry, from, cancelled);
                    int row = i;
                    SwingUtilities.invokeLater(() -> {
                        if (cancelled.get() || row >= model.getRowCount()) return;
                        if (changed) outOfDate.add(entry.key()); else outOfDate.remove(entry.key());
                        model.setValueAt(cells[0], row, 2);
                        model.setValueAt(cells[1], row, 3);
                        showState();
                    });
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException closed) {
            // Closed.
        }
    }

    /** The next dark window from {@code from} and the limit, worded for the table. */
    static String[] cells(FollowUpList.Entry e, Instant from, AtomicBoolean cancelled) {
        if (e.refitRequired()) return new String[]{"Refit required", "Recompute orbit in Asteroids & Comets"};
        if (FollowUpList.linksChanged(e)) {
            return new String[]{"Out of date: its linked nights changed", "Recompute the orbit in Asteroids & Comets"};
        }
        if (e.site() == null) return new String[]{"no observing site", "no observing site"};
        try {
            var forecast = new FollowUpForecast(e.orbit(), e.samples(), e.site(), e.latest(), e.nights());
            var limit = forecast.limit(cancelled::get);
            if (limit == null) return new String[]{"", ""};
            String until = WHEN.format(limit.end()) + (limit.reason() == null ? "" : " (" + limit.reason() + ")");
            Instant start = from.isAfter(e.latest()) ? from : e.latest();
            if (!start.isBefore(limit.end())) return new String[]{"none: past the limit", until};
            // Three days at a time, so a near window is found without scanning the whole span.
            FollowUpForecast.Window first = null;
            for (Instant s = start; first == null && s.isBefore(limit.end()) && !cancelled.get(); s = s.plus(java.time.Duration.ofDays(3))) {
                Instant e3 = s.plus(java.time.Duration.ofDays(3));
                var windows = forecast.windows(s, e3.isBefore(limit.end()) ? e3 : limit.end());
                if (!windows.isEmpty()) first = windows.getFirst();
            }
            String next = first == null ? "none before the limit"
                    : WHEN.format(first.start()) + " – " + DateTimeFormatter.ofPattern("HH:mm", Locale.US).withZone(ZoneOffset.UTC).format(first.end());
            return new String[]{next, until};
        } catch (RuntimeException failed) {
            return new String[]{"cannot be worked out", failed.getMessage() == null ? "" : failed.getMessage()};
        }
    }

    private static String added(FollowUpList.Entry e) {
        try {
            return WHEN.format(Instant.parse(e.addedUtc()));
        } catch (RuntimeException unreadable) {
            return "";
        }
    }

    private FollowUpList.Entry chosen() {
        int row = table.getSelectedRow();
        return row < 0 || row >= entries.size() ? null : entries.get(row);
    }

    private void openPlanner() {
        var entry = chosen();
        if (entry == null || entry.refitRequired() || outOfDate.contains(entry.key())) return;
        if (planner != null) planner.dispose();
        planner = new FollowUpPlanner(this, list.inputs(entry, stars, config, cloudSpread));
        planner.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override public void windowClosed(java.awt.event.WindowEvent e) {
                if (e.getWindow() == planner) planner = null;
                reload();
            }
        });
        planner.setVisible(true);
    }

    private void removeChosen() {
        var entry = chosen();
        if (entry == null) return;
        if (JOptionPane.showConfirmDialog(this, "Take " + entry.label() + " off the follow-up list?", "Follow-up list",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.QUESTION_MESSAGE) != JOptionPane.OK_OPTION) return;
        removeNow(entry);
    }

    void removeNow(FollowUpList.Entry entry) {
        try {
            list.remove(entry.key());
        } catch (java.io.IOException failed) {
            JOptionPane.showMessageDialog(this, "The follow-up list cannot be saved: " + failed.getMessage(), "Follow-up list",
                    JOptionPane.WARNING_MESSAGE);
        }
        reload();
    }

    private void showState() {
        var entry = chosen();
        open.setEnabled(entry != null && !entry.refitRequired() && !outOfDate.contains(entry.key()));
        remove.setEnabled(entry != null);
    }

    @Override public void dispose() {
        if (computing != null) computing.set(true);
        worker.shutdownNow();
        if (planner != null) planner.dispose();
        super.dispose();
    }

    // Test access.

    /** Waits until the worker has filled the table. */
    void awaitWork() throws Exception {
        var done = new java.util.concurrent.CountDownLatch(1);
        worker.execute(done::countDown);
        done.await(60, java.util.concurrent.TimeUnit.SECONDS);
        SwingUtilities.invokeAndWait(() -> { });
    }

    DefaultTableModel model() { return model; }
    JTable table() { return table; }
    List<FollowUpList.Entry> shownEntries() { return new ArrayList<>(entries); }
    FollowUpPlanner planner() { return planner; }
    void openChosen() { openPlanner(); }
}
