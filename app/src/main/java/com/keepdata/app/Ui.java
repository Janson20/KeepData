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

    public static String formatTime(long time) {
        if (time <= 0) {
            return "";
        }
        return new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(new Date(time));
    }
}
