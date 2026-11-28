package com.keepdata.app;

import android.graphics.drawable.Drawable;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;

import androidx.core.graphics.drawable.DrawableCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.snackbar.Snackbar;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public final class Ui {

    private Ui() {
    }

    /**
     * 工具栏图标统一按主题着色。矢量图里写死 #FF000000 在深色模式下就是一块黑，
     * 加了 android:tint 也怕哪个漏了，所以每个 Activity 都从这里过一遍。
     */
    public static void tintToolbarIcons(MaterialToolbar toolbar) {
        if (toolbar == null) {
            return;
        }
        int color = MaterialColors.getColor(toolbar,
                com.google.android.material.R.attr.colorOnSurface);

        Menu menu = toolbar.getMenu();
        for (int i = 0; i < menu.size(); i++) {
            MenuItem item = menu.getItem(i);
            Drawable icon = item.getIcon();
            if (icon != null) {
                Drawable tinted = icon.mutate();
                DrawableCompat.setTint(tinted, color);
                item.setIcon(tinted);
            }
        }

        Drawable navigation = toolbar.getNavigationIcon();
        if (navigation != null) {
            Drawable tinted = navigation.mutate();
            DrawableCompat.setTint(tinted, color);
            toolbar.setNavigationIcon(tinted);
        }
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
