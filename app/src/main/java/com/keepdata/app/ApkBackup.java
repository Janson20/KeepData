package com.keepdata.app;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** 卸载前把安装包（含 split）复制到应用外部私有目录，方便以后直接装回来。 */
public final class ApkBackup {

    private ApkBackup() {
    }

    public static File dirFor(Context context, String pkg) {
        File base = context.getExternalFilesDir(null);
        if (base == null) {
            base = context.getFilesDir();
        }
        return new File(new File(base, "apk"), pkg);
    }

    public static List<File> backup(Context context, String pkg) throws IOException {
        PackageManager pm = context.getPackageManager();
        ApplicationInfo ai;
        try {
            ai = pm.getApplicationInfo(pkg, 0);
        } catch (PackageManager.NameNotFoundException e) {
            throw new IOException("应用不存在：" + pkg);
        }

        List<String> sources = new ArrayList<>();
        if (ai.sourceDir != null) {
            sources.add(ai.sourceDir);
        }
        if (ai.splitSourceDirs != null) {
            Collections.addAll(sources, ai.splitSourceDirs);
        }
        if (sources.isEmpty()) {
            throw new IOException("找不到安装包路径");
        }

        File dir = dirFor(context, pkg);
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("无法创建备份目录");
        }

        List<File> out = new ArrayList<>();
        for (String src : sources) {
            File from = new File(src);
            File to = new File(dir, from.getName());
            copy(from, to);
            out.add(to);
        }
        return out;
    }

    public static List<File> existing(Context context, String pkg) {
        File dir = dirFor(context, pkg);
        File[] files = dir.listFiles((d, name) -> name.endsWith(".apk"));
        List<File> out = new ArrayList<>();
        if (files != null) {
            out.addAll(Arrays.asList(files));
            Collections.sort(out, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        }
        return out;
    }

    public static long totalSize(Context context, String pkg) {
        long total = 0L;
        for (File file : existing(context, pkg)) {
            total += file.length();
        }
        return total;
    }

    public static void delete(Context context, String pkg) {
        deleteRecursive(dirFor(context, pkg));
    }

    private static void deleteRecursive(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteRecursive(child);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    private static void copy(File from, File to) throws IOException {
        try (FileInputStream in = new FileInputStream(from);
             FileOutputStream out = new FileOutputStream(to)) {
            byte[] buffer = new byte[64 * 1024];
            int len;
            while ((len = in.read(buffer)) != -1) {
                out.write(buffer, 0, len);
            }
            out.flush();
        }
    }
}
