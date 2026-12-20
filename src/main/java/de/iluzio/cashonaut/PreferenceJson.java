package de.iluzio.cashonaut;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.prefs.*;

final class PreferenceJson {
    private static final Gson JSON = new Gson();
    private static final int CHUNK_SIZE = 4096;

    static <T> T load(Preferences prefs, String key, Class<T> type, T fallback) {
        String active = prefs.get(key, "");
        if (active.isEmpty()) return fallback;
        var data = prefs.node(active);
        var bytes = new ByteArrayOutputStream();
        int count = data.getInt("count", 0);
        for (int i = 0; i < count; i++) {
            byte[] chunk = data.getByteArray(Integer.toString(i), null);
            if (chunk == null) return fallback;
            bytes.writeBytes(chunk);
        }
        try {
            T result = JSON.fromJson(bytes.toString(StandardCharsets.UTF_8), type);
            return result == null ? fallback : result;
        } catch (JsonParseException ex) { return fallback; }
    }

    static void save(Preferences prefs, String key, String prefix, Object value) throws BackingStoreException {
        String previous = prefs.get(key, "");
        // Publish only after all chunks have been written.
        String active = prefix + UUID.randomUUID();
        var data = prefs.node(active);
        byte[] bytes = JSON.toJson(value).getBytes(StandardCharsets.UTF_8);
        int chunks = 0;
        for (int start = 0; start < bytes.length; start += CHUNK_SIZE)
            data.putByteArray(Integer.toString(chunks++), Arrays.copyOfRange(bytes, start, Math.min(start + CHUNK_SIZE, bytes.length)));
        data.putInt("count", chunks);
        data.flush();
        prefs.put(key, active);
        prefs.flush();
        if (previous.startsWith(prefix) && prefs.nodeExists(previous)) prefs.node(previous).removeNode();
    }
}
