package de.iluzio.cashonaut;

import java.awt.Component;
import javax.swing.JOptionPane;

final class Dialogs {
    static void show(String key, Component parent, String title, JOptionPane pane, boolean resizable) {
        var dialog = pane.createDialog(parent, title);
        try {
            dialog.setResizable(resizable);
            WindowPreferences.track(dialog, key);
            dialog.setVisible(true);
        } finally {
            dialog.dispose();
        }
    }

    static void message(String key, Component parent, Object message, String title, int type) {
        show(key, parent, title, new JOptionPane(message, type), false);
    }

    static int confirm(String key, Component parent, Object message, String title, int type) {
        var pane = new JOptionPane(message, type, JOptionPane.OK_CANCEL_OPTION);
        show(key, parent, title, pane, false);
        return pane.getValue() instanceof Integer choice ? choice : JOptionPane.CLOSED_OPTION;
    }

    static Object input(String key, Component parent, Object message, String title, int type,
                        Object[] choices, Object initial) {
        var pane = new JOptionPane(message, type, JOptionPane.OK_CANCEL_OPTION);
        pane.setWantsInput(true);
        pane.setSelectionValues(choices);
        pane.setInitialSelectionValue(initial);
        show(key, parent, title, pane, false);
        var value = pane.getInputValue();
        return value == JOptionPane.UNINITIALIZED_VALUE ? null : value;
    }
}
