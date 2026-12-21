/*
 * SpacePixels
 *
 * Copyright (c)2020-2026, Petros Pissias.
 * See the LICENSE file included in this distribution.
 *
 */
package eu.startales.spacepixels.gui;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSlider;
import javax.swing.JSpinner;
import javax.swing.JTextField;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.LayoutManager;

/**
 * Related options of a form in a titled rectangle: file and folder rows whose field takes the width beside its
 * buttons, and number rows whose field has the application's one number width, in a column at the right, with an
 * optional slider under it. A group grows with the window up to the width a path needs, and no further.
 */
final class SettingsGroup extends JPanel {
    /** The widest a form's groups become, in unscaled pixels; a wider window stays empty at the right. */
    private static final int WIDEST = 880;
    /** The name column of file and folder rows, the same in every group so that their fields line up. */
    private static final int PATH_NAME_WIDTH = 124;
    private int rows;
    private int leastWidth;

    /** The controls of one number, which are switched together. */
    record NumberRow(JSpinner spinner, JComponent... others) {
        void setEnabled(boolean enabled) {
            spinner.setEnabled(enabled);
            for (JComponent other : others) if (other != null) other.setEnabled(enabled);
        }
    }

    SettingsGroup(String title) {
        super(new GridBagLayout());
        setAlignmentX(LEFT_ALIGNMENT);
        setBorder(BorderFactory.createCompoundBorder(BorderFactory.createTitledBorder(title),
                BorderFactory.createEmptyBorder(UiStyle.space(3), UiStyle.space(9), UiStyle.space(5), UiStyle.space(9))));
    }

    /**
     * Groups two abreast and equally wide, or all under one another in a narrow window; {@code groups} is an even
     * number of them, row by row.
     */
    static JPanel inPairs(SettingsGroup... groups) {
        int width = 0;
        for (SettingsGroup group : groups) width = Math.max(width, group.getPreferredSize().width);
        for (SettingsGroup group : groups) group.leastWidth = width;
        JPanel pairs = new JPanel();
        pairs.setLayout(new BoxLayout(pairs, BoxLayout.Y_AXIS));
        pairs.setAlignmentX(LEFT_ALIGNMENT);
        for (int i = 0; i < groups.length; i += 2) {
            JPanel pair = line(new AutoTuneOverviewPanel.TwoColumnLayout(UiStyle.space(8), UiStyle.space(8)));
            pair.add(groups[i]);
            pair.add(groups[i + 1]);
            if (i > 0) pairs.add(Box.createVerticalStrut(UiStyle.space(8)));
            pairs.add(pair);
        }
        return pairs;
    }

    /** A part of the form between groups, no wider and no higher than they are. */
    static JPanel line(LayoutManager layout) {
        JPanel line = new JPanel(layout) {
            @Override public Dimension getMaximumSize() {
                return new Dimension(UiStyle.space(WIDEST), getPreferredSize().height);
            }
        };
        line.setAlignmentX(LEFT_ALIGNMENT);
        return line;
    }

    /** A file or folder: its name, the field over the free width, and its buttons. */
    void path(JLabel name, JButton info, JTextField field, JButton... buttons) {
        name.setLabelFor(field);
        JPanel title = title(name, info);
        Dimension size = new Dimension(Math.max(UiStyle.space(PATH_NAME_WIDTH), title.getPreferredSize().width),
                title.getPreferredSize().height);
        title.setPreferredSize(size);
        title.setMinimumSize(size);
        // The field gives way first when the window is narrow; its columns only set the width the window opens with.
        field.setMinimumSize(new Dimension(UiStyle.space(160), field.getPreferredSize().height));
        JPanel input = new JPanel(new BorderLayout(UiStyle.space(6), 0));
        input.add(field, BorderLayout.CENTER);
        JPanel actions = new JPanel(new GridLayout(1, 0, UiStyle.space(6), 0));
        for (JButton button : buttons) actions.add(button);
        input.add(actions, BorderLayout.EAST);
        GridBagConstraints c = next();
        add(title, c);
        c.gridx = 1;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        add(input, c);
    }

    /**
     * A number: its name, or the check box that switches it on, at the left, and at the right the field, its unit and
     * the slider under them.
     *
     * @param name the row's name; a check box stays usable while the number is switched off
     * @param slider a slider linked to the number, or null
     * @return the controls to switch with the number
     */
    NumberRow number(JComponent name, JButton info, JSpinner spinner, String unit, JSlider slider) {
        UiStyle.numberInput(spinner);
        if (name instanceof JLabel label) label.setLabelFor(spinner);
        JPanel title = title(name, info);
        title.setPreferredSize(new Dimension(title.getPreferredSize().width,
                Math.max(title.getPreferredSize().height, spinner.getPreferredSize().height)));
        JLabel unitLabel = new JLabel(unit);
        JPanel input = new JPanel(new GridBagLayout());
        GridBagConstraints i = new GridBagConstraints();
        i.anchor = GridBagConstraints.WEST;
        input.add(spinner, i);
        i.gridx = 1;
        i.weightx = 1;
        i.insets = new Insets(0, UiStyle.space(6), 0, 0);
        input.add(unitLabel, i);
        if (slider != null) {
            i.gridx = 0;
            i.gridy = 1;
            i.gridwidth = 2;
            i.fill = GridBagConstraints.HORIZONTAL;
            i.insets = new Insets(0, 0, 0, 0);
            input.add(slider, i);
        }
        GridBagConstraints c = next();
        c.weightx = 1;
        c.insets.right = UiStyle.space(16);
        add(title, c);
        c.gridx = 1;
        c.weightx = 0;
        c.insets.right = 0;
        c.fill = GridBagConstraints.HORIZONTAL;
        add(input, c);
        return new NumberRow(spinner, name instanceof JLabel ? name : null, unitLabel, slider);
    }

    /** Anything else, over the group's whole width. */
    void wide(JComponent component) {
        GridBagConstraints c = next();
        c.gridwidth = 2;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        add(component, c);
    }

    /** Takes up spare height below the rows, where the group beside this one is higher. */
    void finish() {
        GridBagConstraints c = next();
        c.weighty = 1;
        c.insets = new Insets(0, 0, 0, 0);
        JPanel rest = new JPanel();
        rest.setPreferredSize(new Dimension(0, 0));
        add(rest, c);
    }

    private GridBagConstraints next() {
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 0;
        c.gridy = rows++;
        c.anchor = GridBagConstraints.NORTHWEST;
        c.insets = new Insets(UiStyle.space(3), 0, UiStyle.space(3), 0);
        return c;
    }

    /** The name with its ⓘ, centred on the height the row gives it. */
    private static JPanel title(JComponent name, JButton info) {
        JPanel title = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.anchor = GridBagConstraints.WEST;
        // A little slack, as text can be drawn slightly wider than it was measured on a scaled display.
        c.ipadx = UiStyle.space(4);
        title.add(name, c);
        c.gridx = 1;
        c.weightx = 1;
        c.insets = new Insets(0, UiStyle.space(2), 0, 0);
        title.add(info != null ? info : new JLabel(), c);
        return title;
    }

    @Override public Dimension getPreferredSize() {
        Dimension size = super.getPreferredSize();
        size.width = Math.max(size.width, leastWidth);
        return size;
    }

    @Override public Dimension getMaximumSize() {
        return new Dimension(UiStyle.space(WIDEST), getPreferredSize().height);
    }
}
