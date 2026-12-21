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

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.DefaultFormatterFactory;
import javax.swing.text.NumberFormatter;
import java.text.NumberFormat;
import java.text.ParseException;
import java.text.ParsePosition;

/**
 * The editor of a number setting. Only text that is a number as a whole, within the spinner's range, becomes the
 * value: "4,5" in a field that expects "4.5" is not read as 4, and "4.5" in a whole-number field is not cut to 4.
 * Other text stays in the field when it loses focus, rather than silently returning to the previous value, and the
 * spinner is outlined in red until the text is corrected.
 */
final class CheckedNumberEditor extends JSpinner.NumberEditor {

    /** The most decimals {@link java.text.DecimalFormat} writes for a double. */
    private static final int ALL_DECIMALS = 340;

    private final JSpinner spinner;
    private final Runnable textChanged;
    /** Swing is writing the value into the field: it empties the field first, which is no text of the user's. */
    private boolean writingValue;
    /** Changes are reported once the editor is complete, not while it is being made. */
    private boolean complete;

    /**
     * {@code pattern} sets the decimals shown at least; any further decimals of the value are shown too, so the shown
     * text, when committed again, never rounds the value (4.25 set while the pattern shows one decimal stays 4.25).
     * {@code textChanged} runs after every change of the text, typed or set, and never while Swing has emptied the field
     * to write the value again, as it does when the field loses the focus. A button that is off for invalid text would
     * otherwise go off and on between the press and the release of the mouse, and lose the click.
     */
    CheckedNumberEditor(JSpinner spinner, String pattern, Runnable textChanged) {
        super(spinner, pattern);
        this.spinner = spinner;
        this.textChanged = textChanged;
        getFormat().setMaximumFractionDigits(ALL_DECIMALS);
        JFormattedTextField field = getTextField();
        field.setFormatterFactory(new DefaultFormatterFactory(new WholeTextFormatter((SpinnerNumberModel) spinner.getModel(), getFormat())));
        field.setFocusLostBehavior(JFormattedTextField.COMMIT);
        field.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                changed();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                changed();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                changed();
            }

            private void changed() {
                if (!writingValue) textChanged();
            }
        });
        complete = true;
        showOutline();
    }

    /** Whether the text in the field is a value of the spinner. */
    boolean isTextValid() {
        return typedValue() != null;
    }

    /** The value the text in the field stands for, before it is committed, or null while it is not a value of the spinner. */
    Number typedValue() {
        JFormattedTextField field = getTextField();
        try {
            return (Number) field.getFormatter().stringToValue(field.getText());
        } catch (ParseException e) {
            return null;
        }
    }

    /** What the field takes, for example "enter a number between 1.0 and 20.0". */
    String expected() {
        SpinnerNumberModel model = (SpinnerNumberModel) spinner.getModel();
        return "enter a " + (model.getValue() instanceof Integer ? "whole " : "") + "number between "
                + getFormat().format(model.getMinimum()) + " and " + getFormat().format(model.getMaximum());
    }

    private void textChanged() {
        showOutline();
        textChanged.run();
    }

    private void showOutline() {
        spinner.putClientProperty("JComponent.outline", isTextValid() ? null : "error");
    }

    /** Reads the whole text as one number of the spinner's type and range, or refuses it. */
    private final class WholeTextFormatter extends NumberFormatter {
        private final SpinnerNumberModel model;

        WholeTextFormatter(SpinnerNumberModel model, NumberFormat format) {
            super(format);
            this.model = model;
            setValueClass(model.getValue().getClass());
        }

        /** Writes the value into the field, and reports the new text once it is complete. */
        @Override
        public void install(JFormattedTextField field) {
            String before = field == null ? null : field.getText();
            writingValue = true;
            try {
                super.install(field);
            } finally {
                writingValue = false;
            }
            if (complete && field != null && !field.getText().equals(before)) textChanged();
        }

        @Override
        public Comparable<?> getMinimum() {
            return model.getMinimum();
        }

        @Override
        public Comparable<?> getMaximum() {
            return model.getMaximum();
        }

        @Override
        public Object stringToValue(String text) throws ParseException {
            String trimmed = text == null ? "" : text.trim();
            ParsePosition position = new ParsePosition(0);
            Number number = ((NumberFormat) getFormat()).parse(trimmed, position);
            if (number == null || position.getIndex() < trimmed.length()) {
                throw new ParseException("Not a number: " + text, Math.max(0, position.getErrorIndex()));
            }
            double value = number.doubleValue();
            boolean whole = getValueClass() == Integer.class;
            if (!Double.isFinite(value) || (whole && value != Math.rint(value))
                    || value < ((Number) model.getMinimum()).doubleValue() || value > ((Number) model.getMaximum()).doubleValue()) {
                throw new ParseException("Not a value of this setting: " + text, 0);
            }
            if (whole) {
                return Integer.valueOf((int) value);
            }
            return Double.valueOf(value);
        }
    }
}
