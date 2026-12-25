// SPDX-License-Identifier: GPL-3.0-only
package io.github.hypernova.feature.desktop;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;

/** One desktop component, user and size. A null selection means the default icon. */
final class IconLibrary {
    final Map<String, String> names = new LinkedHashMap<>();
    String selected;

    void add(String name) {
        selected = UUID.randomUUID().toString();
        names.put(selected, name);
    }

    void remove(String id) {
        names.remove(id);
        if (id.equals(selected)) selected = null;
    }

    String encode() {
        JSONArray entries = new JSONArray();
        names.forEach((id, label) -> entries.put(new JSONArray().put(id).put(label).put(id.equals(selected))));
        return entries.toString();
    }

    static IconLibrary decode(String json, String legacyFile) throws JSONException {
        IconLibrary library = new IconLibrary();
        if (json == null) {
            if (legacyFile != null) {
                library.names.put(legacyFile, "自定义图标");
                library.selected = legacyFile;
            }
            return library;
        }
        JSONArray entries = new JSONArray(json);
        for (int i = 0; i < entries.length(); i++) {
            JSONArray entry = entries.getJSONArray(i);
            String id = entry.getString(0);
            library.names.put(id, entry.getString(1));
            if (entry.getBoolean(2)) library.selected = id;
        }
        return library;
    }
}
