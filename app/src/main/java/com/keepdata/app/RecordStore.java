package com.keepdata.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 已卸载记录。
 *
 * 主存 /sdcard/Download/KeepData/records.json（卸载本应用也不会删），
 * SharedPreferences 只作为应用内的镜像，公开目录读不到时兜底。
 */
public class RecordStore {

    private static final String PREF = "removed_apps";
    private static final String KEY = "items";
    private static final String FILE_NAME = "records.json";

    private final Context context;
    private final SharedPreferences sp;

    public RecordStore(Context context) {
        this.context = context.getApplicationContext();
        this.sp = context.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public synchronized List<RemovedRecord> all() {
        List<RemovedRecord> items = parse(Store.readText(Store.file(context, FILE_NAME)));
        if (items == null) {
            items = parse(sp.getString(KEY, null));
        }
        return items == null ? new ArrayList<>() : items;
    }

    public synchronized void add(RemovedRecord record) {
        List<RemovedRecord> items = all();
        List<RemovedRecord> next = new ArrayList<>();
        for (RemovedRecord item : items) {
            if (!item.pkg.equals(record.pkg)) {
                next.add(item);
            }
        }
        next.add(0, record);
        save(next);
    }

    public synchronized void remove(String pkg) {
        List<RemovedRecord> items = all();
        List<RemovedRecord> next = new ArrayList<>();
        for (RemovedRecord item : items) {
            if (!item.pkg.equals(pkg)) {
                next.add(item);
            }
        }
        save(next);
    }

    /** 刚拿到公开目录权限时，把应用内镜像里的记录搬过去。 */
    public synchronized void migrateIfNeeded() {
        if (!Store.hasPublicAccess(context)) {
            return;
        }
        File publicFile = new File(Store.publicRoot(context), FILE_NAME);
        if (publicFile.exists()) {
            return;
        }
        List<RemovedRecord> items = parse(sp.getString(KEY, null));
        if (items != null && !items.isEmpty()) {
            save(items);
        }
    }

    private void save(List<RemovedRecord> items) {
        JSONArray array = new JSONArray();
        for (RemovedRecord record : items) {
            array.put(record.toJson());
        }
        String json = array.toString();
        sp.edit().putString(KEY, json).apply();
        Store.writeText(Store.file(context, FILE_NAME), json);
    }

    private static List<RemovedRecord> parse(String json) {
        if (json == null) {
            return null;
        }
        try {
            JSONArray array = new JSONArray(json);
            List<RemovedRecord> items = new ArrayList<>();
            for (int i = 0; i < array.length(); i++) {
                items.add(RemovedRecord.fromJson(array.getJSONObject(i)));
            }
            return items;
        } catch (Throwable t) {
            return null;
        }
    }
}
