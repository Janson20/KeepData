package com.keepdata.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 换手机时把「已卸载记录 + 设置」整包搬到 WebDAV，新机拉回来即可。
 *
 * 只搬 JSON，不打包安装包 —— apk 本来就在云端 apk/&lt;包名&gt;/ 下，
 * 恢复记录后「重新安装」会自己去下载。
 */
public final class Migrate {

    public static final String FILE = "keepdata-config.json";

    /** 要一起搬的 SharedPreferences 文件名 */
    private static final String[] PREFS = {"webdav", "filters", "ui"};

    private Migrate() {
    }

    public static final class Result {
        public int records;
        public int added;
        public long time;
    }

    /** 上传：返回搬了多少条记录 */
    public static Result exportTo(Context context, WebDavClient client) throws IOException {
        if (client == null) {
            throw new IOException("WebDAV 未启用");
        }
        JSONObject root = new JSONObject();
        int count = 0;
        try {
            root.put("version", 1);
            root.put("time", System.currentTimeMillis());
            root.put("device", Build.MANUFACTURER + " " + Build.MODEL);

            JSONArray records = new JSONArray();
            List<RemovedRecord> all = new RecordStore(context).all();
            for (RemovedRecord record : all) {
                records.put(record.toJson());
            }
            count = all.size();
            root.put("records", records);
            root.put("settings", dumpSettings(context));
        } catch (Throwable t) {
            throw new IOException("打包配置失败：" + Ui.error(t));
        }
        client.putText(FILE, root.toString());
        Result result = new Result();
        result.records = count;
        return result;
    }

    /** 从云端读回来，记录按包名合并（本地已有的不动），设置直接覆盖。 */
    public static Result importFrom(Context context) throws IOException {
        WebDavClient client = WebDavConfig.client(context);
        if (client == null) {
            throw new IOException("WebDAV 未启用");
        }
        String text = client.getText(FILE);
        if (text == null || text.trim().isEmpty()) {
            throw new IOException("云端没有迁移文件，先在旧设备上点「上传」");
        }

        Result result = new Result();
        try {
            JSONObject root = new JSONObject(text);
            result.time = root.optLong("time", 0L);
            int imported = applyRecords(context, root.optJSONArray("records"), result);
            applySettings(context, root.optJSONObject("settings"));
            result.records = imported;
        } catch (Throwable t) {
            throw new IOException("迁移文件读不了：" + Ui.error(t));
        }
        return result;
    }

    private static int applyRecords(Context context, JSONArray array, Result result) {
        if (array == null) {
            return 0;
        }
        RecordStore store = new RecordStore(context);
        Set<String> have = new HashSet<>();
        for (RemovedRecord record : store.all()) {
            have.add(record.pkg);
        }
        int count = 0;
        for (int i = 0; i < array.length(); i++) {
            JSONObject o = array.optJSONObject(i);
            if (o == null) {
                continue;
            }
            RemovedRecord record = RemovedRecord.fromJson(o);
            if (record.pkg.isEmpty()) {
                continue;
            }
            count++;
            if (have.add(record.pkg)) {
                store.add(record);
                result.added++;
            }
        }
        return count;
    }

    private static JSONObject dumpSettings(Context context) throws Exception {
        JSONObject settings = new JSONObject();
        for (String name : PREFS) {
            SharedPreferences sp = context.getSharedPreferences(name, Context.MODE_PRIVATE);
            JSONObject one = new JSONObject();
            for (Map.Entry<String, ?> entry : sp.getAll().entrySet()) {
                Object value = entry.getValue();
                if (value instanceof String || value instanceof Boolean
                        || value instanceof Integer || value instanceof Long
                        || value instanceof Float) {
                    one.put(entry.getKey(), value);
                }
            }
            settings.put(name, one);
        }
        return settings;
    }

    private static void applySettings(Context context, JSONObject settings) {
        if (settings == null) {
            return;
        }
        for (String name : PREFS) {
            JSONObject one = settings.optJSONObject(name);
            if (one == null) {
                continue;
            }
            SharedPreferences.Editor editor =
                    context.getSharedPreferences(name, Context.MODE_PRIVATE).edit();
            java.util.Iterator<String> keys = one.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                Object value = one.opt(key);
                if (value instanceof String) {
                    editor.putString(key, (String) value);
                } else if (value instanceof Boolean) {
                    editor.putBoolean(key, (Boolean) value);
                } else if (value instanceof Integer) {
                    editor.putInt(key, (Integer) value);
                } else if (value instanceof Long) {
                    editor.putLong(key, (Long) value);
                } else if (value instanceof Double) {
                    editor.putFloat(key, ((Double) value).floatValue());
                }
            }
            editor.apply();
        }
    }
}
