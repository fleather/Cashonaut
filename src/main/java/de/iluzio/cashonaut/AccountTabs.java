package de.iluzio.cashonaut;

import com.formdev.flatlaf.FlatClientProperties;
import java.awt.Color;
import javax.swing.*;

final class AccountTabs extends JTabbedPane {
    AccountTabs() {
        super(TOP, SCROLL_TAB_LAYOUT);
        putClientProperty(FlatClientProperties.STYLE, "hoverColor: null; hoverForeground: #ffffff");
    }

    void addAccount(Account account, JComponent content) {
        int index = getTabCount();
        addTab(account.label(), content);
        setBackgroundAt(index, Color.decode(account.tabColor()));
        setForegroundAt(index, Color.WHITE);
    }
}
