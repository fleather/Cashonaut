package de.iluzio.cashonaut;

import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.swing.JTable;
import javax.swing.table.TableColumn;

enum TableWidths {
    BOOKINGS, RECEIPTS, POT_SIDEBAR, POT_SETTINGS, COLUMN_EDITOR;

    // Swing calls these listeners on the EDT. Discarded tabs and dialogs need no explicit teardown.
    private final Map<TableColumn,String> peers = new WeakHashMap<>();
    private boolean applying;

    void track(JTable table) {
        var prefs = ProgramSettings.node().node("tableWidths").node(name());
        var model = table.getModel();
        for (var column : Collections.list(table.getColumnModel().getColumns())) {
            int index = column.getModelIndex();
            String id = model instanceof EntriesTable entries ? entries.columnId(index) : model.getColumnName(index);
            // Bank field names can be longer than a Preferences key.
            String key = UUID.nameUUIDFromBytes(id.getBytes(StandardCharsets.UTF_8)).toString();
            if (peers.put(column, key) != null) continue;
            int saved = prefs.getInt(key, -1);
            if (saved > 0) apply(column, saved);
            column.addPropertyChangeListener(event -> {
                if (applying || !"width".equals(event.getPropertyName())) return;
                var resizing = table.getTableHeader().getResizingColumn();
                if (resizing == null || (table.getAutoResizeMode() == JTable.AUTO_RESIZE_OFF && resizing != column)) return;
                int width = column.getWidth();
                prefs.putInt(key, width);
                applying = true;
                try {
                    if (table.getAutoResizeMode() == JTable.AUTO_RESIZE_OFF) column.setPreferredWidth(width);
                    for (var peer : peers.entrySet()) {
                        if (peer.getKey() != column && key.equals(peer.getValue())) apply(peer.getKey(), width);
                    }
                } finally { applying = false; }
            });
        }
    }

    private static void apply(TableColumn column, int width) {
        column.setPreferredWidth(width);
        column.setWidth(width);
    }
}
