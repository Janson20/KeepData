package com.keepdata.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.List;

/** 用 SharedPreferences 存「已卸载」记录，不依赖数据库。 */
public class RecordStore {

    private static final String PREF = "removed_apps";
    private static final String KEY = "items";

    private final SharedPreferences sp;

    public RecordStore(Context context) {
        sp = context.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public synchronized List<RemovedRecord> all() {
        List<RemovedRecord> out = new ArrayList<>();
        String raw = sp.getString(KEY, "[]");
        try {
            JSONArray arr = new JSONArray(raw == null ? "[]" : raw);
            for (int i = 0; i < arr.length(); i++) {
                out.add(RemovedRecord.fromJson(arr.getJSONObject(i)));
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    public synchronized void add(RemovedRecord record) {
        List<RemovedRecord> items = all();
        List<RemovedRecord> next = new ArrayList<>();
        for (RemovedRecord r : items) {
            if (!r.pkg.equals(record.pkg)) {
                next.add(r);
            }
        }
        next.add(0, record);
        save(next);
    }

    public synchronized void remove(String pkg) {
        List<RemovedRecord> items = all();
        List<RemovedRecord> next = new ArrayList<>();
        for (RemovedRecord r : items) {
            if (!r.pkg.equals(pkg)) {
                next.add(r);
            }
        }
        save(next);
    }

    private void save(List<RemovedRecord> items) {
        JSONArray arr = new JSONArray();
        for (RemovedRecord r : items) {
            arr.put(r.toJson());
        }
        sp.edit().putString(KEY, arr.toString()).apply();
    }
}
