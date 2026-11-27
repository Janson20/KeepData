package com.keepdata.app;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 写一行日志到 <数据目录>/keepdata.log，方便事后排查（logcat 抓不到时尤其有用）。 */
public final class LogFile {

    private static final long MAX_BYTES = 512 * 1024L;

    private LogFile() {
    }

    public static synchronized void write(Context context, String message) {
        if (context == null) {
            return;
        }
        try {
            File file = new File(Store.root(context), "keepdata.log");
            if (file.exists() && file.length() > MAX_BYTES) {
                File backup = new File(file.getParentFile(), "keepdata.log.1");
                //noinspection ResultOfMethodCallIgnored
                backup.delete();
                //noinspection ResultOfMethodCallIgnored
                file.renameTo(backup);
            }
            String line = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
                    .format(new Date()) + "  " + message + "\n";
            try (FileOutputStream out = new FileOutputStream(file, true)) {
                out.write(line.getBytes("UTF-8"));
            }
        } catch (Throwable ignored) {
        }
    }

    public static String path(Context context) {
        return new File(Store.root(context), "keepdata.log").getAbsolutePath();
    }
}
