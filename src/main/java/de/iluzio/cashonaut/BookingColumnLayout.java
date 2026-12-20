package de.iluzio.cashonaut;

import java.util.*;
import java.util.prefs.*;
import javax.swing.*;
import javax.swing.table.TableColumn;

record BookingColumnLayout(List<String> order, Set<String> hidden, Map<String,BookingColumnStyle> styles) {
    static final BookingColumnLayout DEFAULT = new BookingColumnLayout(List.of(), Set.of());
    BookingColumnLayout(List<String> order, Set<String> hidden) { this(order, hidden, Map.of()); }

    BookingColumnLayout {
        order = List.copyOf(order);
        hidden = Set.copyOf(hidden);
        // Existing preferences contain only order and visibility.
        styles = styles == null ? Map.of() : Map.copyOf(styles);
    }

    List<String> ordered(Collection<String> available) {
        var result = new LinkedHashSet<>(order);
        result.retainAll(available);
        result.addAll(available);
        return List.copyOf(result);
    }

    // Configure the view only. Model indices, renderers and the data used for searching stay intact.
    void apply(JTable table) {
        var model = (EntriesTable) table.getModel();
        model.setColumnStyles(styles);
        if (order.isEmpty() && hidden.isEmpty()) return;
        var columns = table.getColumnModel();
        var available = new LinkedHashMap<String,TableColumn>();
        for (var c : Collections.list(columns.getColumns())) {
            available.put(model.columnId(c.getModelIndex()), c);
            columns.removeColumn(c);
        }
        for (String id : ordered(available.keySet()))
            if (!hidden.contains(id)) columns.addColumn(available.get(id));
    }

    static BookingColumnLayout load(Preferences prefs) {
        return PreferenceJson.load(prefs, "bookingColumnLayout", BookingColumnLayout.class, DEFAULT);
    }

    void save(Preferences prefs) throws BackingStoreException {
        if (!equals(load(prefs))) PreferenceJson.save(prefs, "bookingColumnLayout", "columns-", this);
    }
}
