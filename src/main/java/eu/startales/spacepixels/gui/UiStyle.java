package eu.startales.spacepixels.gui;

import com.formdev.flatlaf.FlatClientProperties;
import com.formdev.flatlaf.util.UIScale;
import javax.swing.UIManager;
import javax.swing.JComponent;
import javax.swing.JSpinner;
import javax.swing.SpinnerModel;
import javax.swing.JTextField;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;

/** Shared theme-derived typography, readable help color and logical-pixel scaling for application forms. */
final class UiStyle {
    /** Prevents construction of the stateless style helpers. */
    private UiStyle() {}

    /** Returns current look-and-feel body typography, including the configured user font scale. */
    static Font bodyFont() {
        Font font = UIManager.getFont("Label.font");
        return font == null ? new Font(Font.SANS_SERIF, Font.PLAIN, 13) : font;
    }

    /** Distinguishes headings through weight and a relative, scaled increase over body text. */
    static Font sectionFont() {
        return bodyFont().deriveFont(Font.BOLD, bodyFont().getSize2D() + UIScale.scale(3f));
    }

    /** Keeps enabled guidance readable; themes may supply a dedicated application help color. */
    static Color helpColor() {
        Color color = UIManager.getColor("SpacePixels.helpForeground");
        if (color == null) color = UIManager.getColor("Label.foreground");
        return color == null ? Color.LIGHT_GRAY : color;
    }

    /** Text that warns, for example that files are left out. */
    static Color warningColor() {
        Color color = UIManager.getColor("Actions.Yellow");
        return color != null ? color : new Color(0xE0A030);
    }

    /** Text that says what stops an action. */
    static Color errorColor() {
        Color color = UIManager.getColor("Actions.Red");
        return color != null ? color : new Color(0xC62828);
    }

    /** Readable link text for dark and light surfaces, with an optional appearance-file override. */
    static Color linkColor() {
        Color color = UIManager.getColor("SpacePixels.linkForeground");
        if (color == null) color = UIManager.getColor("Component.linkColor");
        return color == null ? helpColor() : color;
    }

    /**
     * HTML text that wraps to a column of this width. Swing's HTML renderer reads a CSS px as 1.3 pixels, so a style
     * width written in real pixels wraps too wide and the ends of its lines are cut off at the edge of the label.
     */
    static String htmlWrappedTo(int columnWidth, String body) {
        return "<html><div style='width:" + (int) (columnWidth / 1.3f) + "px'>" + body + "</div></html>";
    }

    /** Image canvases stay dark in every theme, so their placeholder text must not inherit a light theme's black text. */
    static Color imageTextColor() {
        Color color = UIManager.getColor("SpacePixels.imageForeground");
        return color == null ? Color.WHITE : color;
    }

    /** Converts logical application spacing to the current FlatLaf user scale. */
    static int space(int logicalPixels) {
        return UIScale.scale(logicalPixels);
    }

    /** Sets a scaled minimum content width while keeping the native editor height for the current font. */
    static void inputWidth(JComponent control, int logicalWidth) {
        Dimension natural = control.getPreferredSize();
        if (control instanceof JTextField field) field.setColumns(0);
        control.setPreferredSize(new Dimension(Math.max(space(logicalWidth), natural.width), natural.height));
    }

    /** Logical width of every numeric input: room for eight characters, such as "200000.0" or "-10.00". */
    static final int NUMBER_INPUT_WIDTH = 104;

    /**
     * Gives a numeric input, a spinner or a short text field such as a coordinate, the one standard width of the
     * application, whatever its range or decimal places, so the number fields of a page line up. The width is set on
     * the component, so it stays when a spinner's editor is replaced.
     */
    static void numberInput(JComponent input) {
        if (input instanceof JSpinner spinner && spinner.getEditor() instanceof JSpinner.DefaultEditor editor) {
            editor.getTextField().setColumns(0);
        }
        if (input instanceof JTextField field) field.setColumns(0);
        Dimension natural = input.getPreferredSize();
        Dimension size = new Dimension(space(NUMBER_INPUT_WIDTH), natural.height);
        input.setPreferredSize(size);
        input.setMinimumSize(size);
    }

    /**
     * A spinner whose text keeps the caret where the user puts it when it gains the focus. Since FlatLaf 3.6, focusing
     * a spinner by Tab or by a click selects its whole value; SpacePixels keeps the earlier behaviour.
     */
    static JSpinner spinner(SpinnerModel model) {
        JSpinner spinner = new JSpinner(model);
        spinner.putClientProperty(FlatClientProperties.SELECT_ALL_ON_FOCUS_POLICY,
                FlatClientProperties.SELECT_ALL_ON_FOCUS_POLICY_NEVER);
        return spinner;
    }
}
