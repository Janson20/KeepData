package com.keepdata.app;

import android.view.View;

import com.google.android.material.snackbar.Snackbar;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public final class Ui {

    private Ui() {
    }

    public static void snack(View anchor, String text) {
        if (anchor == null) {
            return;
        }
        Snackbar.make(anchor, text, Snackbar.LENGTH_SHORT).show();
    }

    public static String error(Throwable t) {
        if (t == null) {
            return "未知错误";
        }
        String message = t.getMessage();
        return message == null || message.isEmpty() ? t.toString() : message;
    }

    public static String formatSize(long bytes) {
        if (bytes <= 0) {
            return "0 B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1) {
            return bytes + " B";
        }
        if (kb < 1024) {
            return String.format(Locale.getDefault(), "%.0f KB", kb);
        }
        double mb = kb / 1024.0;
        if (mb < 1024) {
            return String.format(Locale.getDefault(), "%.0f MB", mb);
        }
        return String.format(Locale.getDefault(), "%.2f GB", mb / 1024.0);
    }

    public static String formatTime(long time) {
        if (time <= 0) {
            return "";
        }
        return new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(new Date(time));
    }
}
