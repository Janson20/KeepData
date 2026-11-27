package com.keepdata.app;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 读取本机已安装的应用。需要 QUERY_ALL_PACKAGES 权限才能看到全部。 */
public final class AppRepository {

    private AppRepository() {
    }

    public static List<AppEntry> load(Context context) {
        PackageManager pm = context.getPackageManager();
        String self = context.getPackageName();
        List<AppEntry> out = new ArrayList<>();

        List<ApplicationInfo> apps;
        try {
            apps = pm.getInstalledApplications(0);
        } catch (Throwable t) {
            return out;
        }

        for (ApplicationInfo ai : apps) {
            if (ai == null || ai.packageName == null || ai.packageName.equals(self)) {
                continue;
            }
            boolean system = (ai.flags & (ApplicationInfo.FLAG_SYSTEM
                    | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;

            String label;
            try {
                CharSequence cs = pm.getApplicationLabel(ai);
                label = cs == null ? ai.packageName : cs.toString();
            } catch (Throwable t) {
                label = ai.packageName;
            }

            String version = "";
            try {
                String v = pm.getPackageInfo(ai.packageName, 0).versionName;
                if (v != null) {
                    version = v;
                }
            } catch (Throwable ignored) {
            }

            Drawable icon = null;
            try {
                icon = pm.getApplicationIcon(ai);
            } catch (Throwable ignored) {
            }

            out.add(new AppEntry(ai.packageName, label, version, system, icon));
        }

        Collections.sort(out, (a, b) -> {
            if (a.system != b.system) {
                return a.system ? 1 : -1;
            }
            return String.CASE_INSENSITIVE_ORDER.compare(a.label, b.label);
        });
        return out;
    }
}
