package com.keepdata.app;

import android.app.usage.StorageStatsManager;
import android.content.Context;
import android.os.UserHandle;
import android.os.storage.StorageManager;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 用 /system/bin/dumpsys diskstats 取各包的数据大小。
 *
 * 输出形如：
 *   Package Names: [com.a, com.b]
 *   App Sizes: [123, 456]
 *   App Data Sizes: [789, 012]        <- 单位 KB
 *   Cache Sizes: [0, 0]
 *
 * 普通应用读不到别的应用的数据目录，shell 也读不到，但这个统计是
 * system_server 算好的，dumpsys 能把结果取出来（含已卸载但数据还在的包）。
 */
public final class StorageStats {

    private StorageStats() {
    }

    public static Map<String, Long> query(ShellClient shell) {
        return query(shell, null);
    }

    /** 带日志的版本：解析不出东西时把原始输出的开头写进日志，方便查是哪的格式变了。 */
    public static Map<String, Long> query(ShellClient shell, Context context) {
        Map<String, Long> out = new HashMap<>();
        if (shell == null || !shell.isReady()) {
            return out;
        }
        try {
            ShellClient.Result result = shell.exec("/system/bin/dumpsys diskstats 2>&1");
            parse(result.output, out);
            if (out.isEmpty() && context != null) {
                LogFile.write(context, "diskstats unparsed: " + head(result.output));
            }
        } catch (Throwable t) {
            if (context != null) {
                LogFile.write(context, "diskstats failed: " + t);
            }
        }
        return out;
    }

    /**
     * 兜底：用 StorageStatsManager 挨个问。需要用户授「使用情况访问」，
     * 但它是公开 API，不依赖 dumpsys 的输出格式。
     * 已卸载的应用查不到（包不在了），所以「已卸载」的数据大小仍然只来自 dumpsys。
     */
    public static Map<String, Long> queryByManager(Context context, Collection<String> pkgs) {
        Map<String, Long> out = new HashMap<>();
        if (context == null || pkgs == null || pkgs.isEmpty()) {
            return out;
        }
        StorageStatsManager manager =
                (StorageStatsManager) context.getSystemService(Context.STORAGE_STATS_SERVICE);
        if (manager == null) {
            return out;
        }
        UserHandle user = android.os.Process.myUserHandle();
        for (String pkg : pkgs) {
            try {
                android.app.usage.StorageStats stats = manager.queryStatsForPackage(
                        StorageManager.UUID_DEFAULT, pkg, user);
                long bytes = stats.getDataBytes();
                if (bytes > 0) {
                    out.put(pkg, bytes);
                }
            } catch (Throwable ignored) {
                // 没授权 / 包不在 / 系统出错都跳过
            }
        }
        return out;
    }

    private static String head(String text) {
        if (text == null) {
            return "(null)";
        }
        String clean = text.trim().replace('\n', ' ');
        return clean.length() > 240 ? clean.substring(0, 240) : clean;
    }

    /**
     * 探一下「已卸载应用的数据目录还在不在」。
     *
     * shell 读不进 /data/data/&lt;包名&gt;（0700 归应用 uid），但 stat 得到 —— 目录在
     * 就说明 pm uninstall -k 留下的数据没被系统清理掉。一次查一批，命令别太长。
     *
     * 先用本应用自己的包做自检：连自己的目录都探不到（有些 ROM 的 SELinux 不给），
     * 就返回 null 表示「不知道」，界面上不要瞎标「数据已丢失」。
     */
    public static Set<String> alive(ShellClient shell, List<String> pkgs, String selfPkg) {
        if (shell == null || !shell.isReady() || pkgs == null || pkgs.isEmpty()) {
            return null;
        }
        if (!exists(shell, selfPkg)) {
            return null;
        }
        // 把本应用自己塞进待查列表：它一定有数据目录，循环里没报回来就说明整条命令没跑对
        List<String> targets = new ArrayList<>(pkgs);
        if (selfPkg != null && !selfPkg.isEmpty() && !targets.contains(selfPkg)) {
            targets.add(selfPkg);
        }
        Set<String> out = new HashSet<>();
        for (int start = 0; start < targets.size(); start += 40) {
            int end = Math.min(targets.size(), start + 40);
            StringBuilder command = new StringBuilder("for p in");
            for (int i = start; i < end; i++) {
                command.append(' ').append(targets.get(i));
            }
            command.append("; do [ -d \"/data/data/$p\" ] && echo $p; done 2>/dev/null");
            try {
                ShellClient.Result result = shell.exec(command.toString());
                for (String line : result.output.split("\n")) {
                    String name = line.trim();
                    if (!name.isEmpty()) {
                        out.add(name);
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        if (!out.contains(selfPkg)) {
            // 自检没回来：这个 ROM 上探不准，返回「不知道」，界面不标丢失
            return null;
        }
        out.remove(selfPkg);
        return out;
    }

    private static boolean exists(ShellClient shell, String pkg) {
        if (pkg == null || pkg.isEmpty()) {
            return false;
        }
        try {
            ShellClient.Result result = shell.exec("[ -d \"/data/data/" + pkg + "\" ] && echo yes");
            return result != null && result.output != null && result.output.contains("yes");
        } catch (Throwable t) {
            return false;
        }
    }

    static void parse(String text, Map<String, Long> out) {
        if (text == null) {
            return;
        }
        String names = null;
        String data = null;
        for (String line : text.split("\n")) {
            String t = line.trim();
            if (t.startsWith("Package Names:")) {
                names = t.substring(t.indexOf(':') + 1);
            } else if (t.startsWith("App Data Sizes:")) {
                data = t.substring(t.indexOf(':') + 1);
            }
        }
        if (names == null || data == null) {
            return;
        }
        List<String> packages = split(names);
        List<String> sizes = split(data);
        int count = Math.min(packages.size(), sizes.size());
        for (int i = 0; i < count; i++) {
            long kb = toLong(sizes.get(i));
            if (kb >= 0) {
                out.put(packages.get(i), kb * 1024L);
            }
        }
    }

    private static List<String> split(String raw) {
        String s = raw.trim();
        if (s.startsWith("[")) {
            s = s.substring(1);
        }
        if (s.endsWith("]")) {
            s = s.substring(0, s.length() - 1);
        }
        List<String> out = new ArrayList<>();
        if (s.trim().isEmpty()) {
            return out;
        }
        for (String part : s.split(",")) {
            out.add(part.trim());
        }
        return out;
    }

    private static long toLong(String s) {
        try {
            return Long.parseLong(s.trim());
        } catch (Throwable t) {
            return -1L;
        }
    }
}
