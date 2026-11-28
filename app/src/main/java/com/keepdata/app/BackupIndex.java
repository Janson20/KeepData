package com.keepdata.app;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * WebDAV 上的备份索引（index.json），记录每个包存了哪些 apk，以及大小和校验值。
 *
 * 老版本索引的 files 是纯文件名字符串数组，这里两种都能读：
 * 只有名字时不做校验，新版本写的是 {"name","size","sha256"} 对象。
 */
public class BackupIndex {

    public static class FileInfo {
        public String name = "";
        public long size;
        /** 老索引没有，空串表示不校验 */
        public String sha256 = "";

        public FileInfo() {
        }

        public FileInfo(String name, long size, String sha256) {
            this.name = name;
            this.size = size;
            this.sha256 = sha256 == null ? "" : sha256;
        }

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("name", name);
                o.put("size", size);
                if (!sha256.isEmpty()) {
                    o.put("sha256", sha256);
                }
            } catch (Throwable ignored) {
            }
            return o;
        }

        public static FileInfo from(Object value) {
            if (value instanceof JSONObject) {
                JSONObject o = (JSONObject) value;
                String name = o.optString("name", "");
                if (name.isEmpty()) {
                    return null;
                }
                return new FileInfo(name, o.optLong("size", 0L), o.optString("sha256", ""));
            }
            if (value instanceof String && !((String) value).isEmpty()) {
                return new FileInfo((String) value, 0L, "");
            }
            return null;
        }
    }

    public static class Item {
        public String pkg = "";
        public String label = "";
        public String version = "";
        public long time;
        public List<FileInfo> files = new ArrayList<>();

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("pkg", pkg);
                o.put("label", label);
                o.put("version", version);
                o.put("time", time);
                JSONArray array = new JSONArray();
                for (FileInfo info : files) {
                    array.put(info.toJson());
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
                    FileInfo info = FileInfo.from(array.opt(i));
                    if (info != null) {
                        item.files.add(info);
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
