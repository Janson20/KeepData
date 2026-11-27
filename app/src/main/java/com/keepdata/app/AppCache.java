package com.keepdata.app;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** 已安装应用列表的缓存：先显示缓存，再后台刷新，省掉每次开屏的几百毫秒。 */
public final class AppCache {

    private static final String FILE_NAME = "apps.json";

    private AppCache() {
    }

    public static List<AppEntry> load(Context context) {
        List<AppEntry> out = new ArrayList<>();
        try {
            String text = Store.readText(new File(Store.root(context), FILE_NAME));
            if (text == null || text.trim().isEmpty()) {
                return out;
            }
            JSONArray array = new JSONArray(text);
            for (int i = 0; i < array.length(); i++) {
                JSONObject o = array.optJSONObject(i);
                if (o == null) {
                    continue;
                }
                String pkg = o.optString("pkg", "");
                if (pkg.isEmpty()) {
                    continue;
                }
                out.add(new AppEntry(pkg, o.optString("label", pkg), o.optString("version", ""),
                        o.optBoolean("system", false), o.optBoolean("framework", false), null));
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    public static void save(Context context, List<AppEntry> apps) {
        try {
            JSONArray array = new JSONArray();
            for (AppEntry entry : apps) {
                JSONObject o = new JSONObject();
                o.put("pkg", entry.pkg);
                o.put("label", entry.label);
                o.put("version", entry.version);
                o.put("system", entry.system);
                o.put("framework", entry.framework);
                array.put(o);
            }
            Store.writeText(new File(Store.root(context), FILE_NAME), array.toString());
        } catch (Throwable ignored) {
        }
    }

    /** 重新枚举一遍并写回缓存。卸载/安装之后调用。 */
    public static List<AppEntry> refresh(Context context) {
        List<AppEntry> apps = AppRepository.load(context);
        save(context, apps);
        return apps;
    }

    /** 只从缓存里删掉一个包，不等整表刷新。 */
    public static void remove(Context context, String pkg) {
        List<AppEntry> apps = load(context);
        List<AppEntry> next = new ArrayList<>();
        for (AppEntry entry : apps) {
            if (!entry.pkg.equals(pkg)) {
                next.add(entry);
            }
        }
        save(context, next);
    }
}
