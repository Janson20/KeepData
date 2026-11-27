package com.keepdata.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** WebDAV 上的备份索引（index.json），记录每个包存了哪些 apk。 */
public class BackupIndex {

    public static class Item {
        public String pkg = "";
        public String label = "";
        public String version = "";
        public long time;
        public List<String> files = new ArrayList<>();

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("pkg", pkg);
                o.put("label", label);
                o.put("version", version);
                o.put("time", time);
                JSONArray array = new JSONArray();
                for (String name : files) {
                    array.put(name);
                }
                o.put("files", array);
            } catch (Throwable ignored) {
            }
            return o;
        }

        public static Item from(JSONObject o) {
            Item item = new Item();
            item.pkg = o.optString("pkg", "");
            item.label = o.optString("label", item.pkg);
            item.version = o.optString("version", "");
            item.time = o.optLong("time", 0L);
            JSONArray array = o.optJSONArray("files");
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    String name = array.optString(i, "");
                    if (!name.isEmpty()) {
                        item.files.add(name);
                    }
                }
            }
            return item;
        }
    }

    public long updatedAt;
    public final List<Item> items = new ArrayList<>();

    public Item find(String pkg) {
        for (Item item : items) {
            if (item.pkg.equals(pkg)) {
                return item;
            }
        }
        return null;
    }

    public void put(Item item) {
        items.removeIf(existing -> existing.pkg.equals(item.pkg));
        items.add(0, item);
        updatedAt = System.currentTimeMillis();
    }

    public String toJson() {
        JSONObject root = new JSONObject();
        try {
            root.put("updatedAt", updatedAt);
            JSONArray array = new JSONArray();
            for (Item item : items) {
                array.put(item.toJson());
            }
            root.put("items", array);
        } catch (Throwable ignored) {
        }
        return root.toString();
    }

    public static BackupIndex fromJson(String text) {
        BackupIndex index = new BackupIndex();
        if (text == null || text.trim().isEmpty()) {
            return index;
        }
        try {
            JSONObject root = new JSONObject(text);
            index.updatedAt = root.optLong("updatedAt", 0L);
            JSONArray array = root.optJSONArray("items");
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    JSONObject o = array.optJSONObject(i);
                    if (o != null) {
                        index.items.add(Item.from(o));
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return index;
    }
}
