package de.iluzio.cashonaut;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.prefs.*;
import javax.swing.*;
import javax.swing.table.TableColumn;

record BookingColumnLayout(List<String> order, Set<String> hidden, Map<String,BookingColumnStyle> styles) {
    static final BookingColumnLayout DEFAULT = new BookingColumnLayout(List.of(), Set.of());
    private static final Gson JSON = new Gson();
    private static final int CHUNK_SIZE = 4096;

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
        String active = prefs.get("bookingColumnLayout", "");
        if (active.isEmpty()) return DEFAULT;
        var data = prefs.node(active);
        var bytes = new ByteArrayOutputStream();
        int count = data.getInt("count", 0);
        for (int i = 0; i < count; i++) {
            byte[] chunk = data.getByteArray(Integer.toString(i), null);
            if (chunk == null) return DEFAULT;
            bytes.writeBytes(chunk);
        }
        try {
            var layout = JSON.fromJson(bytes.toString(StandardCharsets.UTF_8), BookingColumnLayout.class);
            return layout == null ? DEFAULT : layout;
        } catch (JsonParseException ex) { return DEFAULT; }
    }

    void save(Preferences prefs) throws BackingStoreException {
        if (equals(load(prefs))) return;
        String previous = prefs.get("bookingColumnLayout", "");
        // Bank fields can exceed a single preference value. Publish only a complete layout.
        String active = "columns-" + UUID.randomUUID();
        var data = prefs.node(active);
        byte[] bytes = JSON.toJson(this).getBytes(StandardCharsets.UTF_8);
        int chunks = 0;
        for (int start = 0; start < bytes.length; start += CHUNK_SIZE)
            data.putByteArray(Integer.toString(chunks++), Arrays.copyOfRange(bytes, start, Math.min(start + CHUNK_SIZE, bytes.length)));
        data.putInt("count", chunks);
        data.flush();
        prefs.put("bookingColumnLayout", active);
        prefs.flush();
        if (previous.startsWith("columns-") && prefs.nodeExists(previous)) prefs.node(previous).removeNode();
    }
}
