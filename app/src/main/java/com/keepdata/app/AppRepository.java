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

    /** 系统共享 UID 段，跑在这上面的包就是框架级组件 */
    private static final int SYSTEM_UID_END = 10000;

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
            boolean framework = system && (ai.uid < SYSTEM_UID_END
                    || "android".equals(ai.packageName));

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

            out.add(new AppEntry(ai.packageName, label, version, system, framework, icon));
        }

        Collections.sort(out, (a, b) -> {
            int rankA = a.framework ? 2 : (a.system ? 1 : 0);
            int rankB = b.framework ? 2 : (b.system ? 1 : 0);
            if (rankA != rankB) {
                return rankA < rankB ? -1 : 1;
            }
            return String.CASE_INSENSITIVE_ORDER.compare(a.label, b.label);
        });
        return out;
    }
}
