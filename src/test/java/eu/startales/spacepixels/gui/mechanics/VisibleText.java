package eu.startales.spacepixels.gui.mechanics;

import org.assertj.swing.core.GenericTypeMatcher;

import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JRadioButton;
import javax.swing.JSlider;
import javax.swing.JSpinner;
import java.awt.Component;
import java.awt.Container;
import java.awt.GridBagLayout;
import java.util.ArrayList;
import java.util.List;

/** Finds a showing control by the words on it. AssertJ's {@code button(String)} is a component name, not this text. */
final class VisibleText {

    private VisibleText() {
    }

    /** A showing button with this caption, or the button of the command of this name, whose caption can follow the selection. */
    static GenericTypeMatcher<JButton> button(String text) {
        return new GenericTypeMatcher<>(JButton.class, true) {
            @Override
            protected boolean isMatching(JButton component) {
                return text.equals(component.getText())
                        || (component.getAction() != null && text.equals(component.getAction().getValue("SpacePixels.commandName")));
            }
        };
    }

    static GenericTypeMatcher<javax.swing.JToggleButton> toggleButton(String text) {
        return new GenericTypeMatcher<>(javax.swing.JToggleButton.class, true) {
            @Override
            protected boolean isMatching(javax.swing.JToggleButton component) {
                return text.equals(component.getText());
            }
        };
    }

    static GenericTypeMatcher<JCheckBox> checkBox(String text) {
        return new GenericTypeMatcher<>(JCheckBox.class, true) {
            @Override
            protected boolean isMatching(JCheckBox component) {
                return text.equals(component.getText()) || text.equals(component.getAccessibleContext().getAccessibleName());
            }
        };
    }

    @SuppressWarnings("unchecked")
    static GenericTypeMatcher<javax.swing.JComboBox<?>> comboBox(String accessibleName) {
        return new GenericTypeMatcher<javax.swing.JComboBox<?>>((Class<javax.swing.JComboBox<?>>) (Class<?>) javax.swing.JComboBox.class, true) {
            @Override
            protected boolean isMatching(javax.swing.JComboBox<?> component) {
                return accessibleName.equals(component.getAccessibleContext().getAccessibleName());
            }
        };
    }

    static GenericTypeMatcher<JRadioButton> radioButton(String text) {
        return new GenericTypeMatcher<>(JRadioButton.class, true) {
            @Override
            protected boolean isMatching(JRadioButton component) {
                return text.equals(component.getText());
            }
        };
    }

    static List<JSlider> showingSliders(Component root) {
        List<JSlider> sliders = new ArrayList<>();
        collectSliders(root, sliders);
        return sliders;
    }

    /** A showing label with exactly this text, where a shorter text would also be inside longer labels. */
    static GenericTypeMatcher<JLabel> labelExactly(String text) {
        return new GenericTypeMatcher<>(JLabel.class, true) {
            @Override
            protected boolean isMatching(JLabel component) {
                return text.equals(component.getText());
            }
        };
    }

    static GenericTypeMatcher<JLabel> labelContaining(String text) {
        return new GenericTypeMatcher<>(JLabel.class, true) {
            @Override
            protected boolean isMatching(JLabel component) {
                String shown = component.getText();
                return shown != null && shown.contains(text);
            }
        };
    }

    /** The spinner in the same settings row as a label. The row is the nearest parent that holds one spinner. */
    static JSpinner spinnerByLabel(Component root, String labelText) {
        JLabel label = findLabel(root, labelText);
        if (label == null) {
            throw new AssertionError("No showing label contains \"" + labelText + "\"");
        }
        Container parent = label.getParent();
        if (parent != null && parent.getLayout() instanceof GridBagLayout layout) {
            int row = layout.getConstraints(label).gridy;
            for (Component child : parent.getComponents()) {
                if (child instanceof JSpinner spinner && layout.getConstraints(spinner).gridy == row) {
                    return spinner;
                }
            }
        }
        for (Container current = parent; current != null; current = current.getParent()) {
            List<JSpinner> spinners = new ArrayList<>();
            collectSpinners(current, spinners);
            if (spinners.size() == 1) {
                return spinners.get(0);
            }
            if (spinners.size() > 1) {
                break;
            }
        }
        throw new AssertionError("No single spinner beside \"" + labelText + "\"");
    }

    /** A showing label whose text is exactly {@code labelText}, else the first that contains it. */
    private static JLabel findLabel(Component component, String labelText) {
        JLabel exact = findLabel(component, labelText, true);
        return exact != null ? exact : findLabel(component, labelText, false);
    }

    private static JLabel findLabel(Component component, String labelText, boolean exactly) {
        if (component instanceof JLabel label) {
            String shown = label.getText();
            String plain = shown == null ? null : shown.replaceAll("<[^>]*>", "").strip();
            if (label.isShowing() && shown != null && (exactly ? labelText.equals(plain) : shown.contains(labelText))) {
                return label;
            }
        }
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                JLabel found = findLabel(child, labelText, exactly);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static void collectSliders(Component component, List<JSlider> sliders) {
        if (component instanceof JSlider slider && slider.isShowing()) {
            sliders.add(slider);
        }
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                collectSliders(child, sliders);
            }
        }
    }

    private static void collectSpinners(Component component, List<JSpinner> spinners) {
        if (component instanceof JSpinner spinner) {
            spinners.add(spinner);
        }
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                collectSpinners(child, spinners);
            }
        }
    }
}
