package de.iluzio.cashonaut;

import com.formdev.flatlaf.FlatLightLaf;
import com.formdev.flatlaf.ui.FlatTabbedPaneUI;
import java.awt.Color;
import java.util.Map;
import javax.swing.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AccountTabsTest {
    @Test void flatLafKeepsAccountColorsAndWhiteTextOnSelectionAndHover() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var previous = UIManager.getLookAndFeel();
            try {
                UIManager.setLookAndFeel(new FlatLightLaf());
                var tabs = new AccountTabs();
                var ui = new FlatTabbedPaneUI() {
                    void checkColors(int index, String color) {
                        boolean selected = index == tabs.getSelectedIndex();
                        assertEquals(Color.decode(color), getTabBackground(JTabbedPane.TOP, index, selected));
                        assertEquals(Color.WHITE, getTabForeground(JTabbedPane.TOP, index, selected));
                    }
                    void hover(int index) { setRolloverTab(index); }
                };
                tabs.setUI(ui);
                tabs.addAccount(new Account("a", "Giro", "", Map.of(), "", "#754024"), new JPanel());
                tabs.addAccount(new Account("b", "Depot", "", Map.of(), "", "#088150"), new JPanel());
                tabs.setSize(400, 200);
                tabs.doLayout();
                ui.checkColors(0, "#754024");
                ui.checkColors(1, "#088150");
                ui.hover(1);
                ui.checkColors(1, "#088150");
                tabs.setSelectedIndex(1);
                ui.checkColors(1, "#088150");
            } catch (UnsupportedLookAndFeelException ex) {
                throw new AssertionError(ex);
            } finally {
                try { UIManager.setLookAndFeel(previous); }
                catch (UnsupportedLookAndFeelException ex) { throw new AssertionError(ex); }
            }
        });
    }
}
