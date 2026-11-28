package com.keepdata.app;

import android.Manifest;
import android.app.Activity;
import android.app.AppOpsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.Settings;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 数据放哪。
 *
 * 优先 /sdcard/Download/KeepData/：公开目录，卸载本应用不会删。
 * 拿不到权限就退回应用私有目录，并在界面上提示「存在应用内」。
 *
 * Android 11+ 要「所有文件访问」（MANAGE_EXTERNAL_STORAGE）才能直接写公开目录；
 * Android 10 上 targetSdk 34 强制分区存储，公开目录走不通，直接退回私有目录；
 * Android 8/9 用 WRITE_EXTERNAL_STORAGE 运行时权限。
 */
public final class Store {

    public static final String FOLDER = "KeepData";
    public static final int REQ_STORAGE = 4402;

    private Store() {
    }

    public static File publicRoot(Context context) {
        return new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS), FOLDER);
    }

    public static File localRoot(Context context) {
        return new File(context.getFilesDir(), FOLDER);
    }

    public static boolean hasPublicAccess(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return Environment.isExternalStorageManager();
        }
        if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
            return false;
        }
        return ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static File root(Context context) {
        return hasPublicAccess(context) ? publicRoot(context) : localRoot(context);
    }

    public static File file(Context context, String name) {
        File root = root(context);
        if (!root.exists()) {
            //noinspection ResultOfMethodCallIgnored
            root.mkdirs();
        }
        return new File(root, name);
    }

    public static String readText(File file) {
        if (file == null || !file.exists()) {
            return null;
        }
        try (FileInputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int len;
            while ((len = in.read(chunk)) != -1) {
                buffer.write(chunk, 0, len);
            }
            return buffer.toString("UTF-8");
        } catch (Throwable t) {
            return null;
        }
    }

    public static boolean writeText(File file, String text) {
        try {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                return false;
            }
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(text.getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static void requestAccess(Activity activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                activity.startActivity(new Intent(
                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + activity.getPackageName())));
                return;
            } catch (Throwable ignored) {
            }
            try {
                activity.startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            } catch (Throwable ignored) {
            }
            return;
        }
        ActivityCompat.requestPermissions(activity,
                new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE);
    }

    /** 「使用情况访问」授权了没有：StorageStatsManager 查各应用占用需要它。 */
    public static boolean hasUsageAccess(Context context) {
        try {
            AppOpsManager ops = (AppOpsManager) context.getSystemService(Context.APP_OPS_SERVICE);
            if (ops == null) {
                return false;
            }
            int mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                    android.os.Process.myUid(), context.getPackageName());
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Throwable t) {
            return false;
        }
    }

    public static void requestUsageAccess(Activity activity) {
        try {
            activity.startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS));
        } catch (Throwable ignored) {
        }
    }

    /** 数据到底落在哪，给界面显示用。 */
    public static String describeRoot(Context context) {
        return root(context).getAbsolutePath();
    }
}
