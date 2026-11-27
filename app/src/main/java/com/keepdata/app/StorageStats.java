package com.keepdata.app;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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
        Map<String, Long> out = new HashMap<>();
        if (shell == null || !shell.isReady()) {
            return out;
        }
        try {
            ShellClient.Result result = shell.exec("/system/bin/dumpsys diskstats 2>&1");
            parse(result.output, out);
        } catch (Throwable ignored) {
        }
        return out;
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
