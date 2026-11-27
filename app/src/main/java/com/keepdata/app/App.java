package com.keepdata.app;

import android.app.Application;

import com.google.android.material.color.DynamicColors;

public class App extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        // Android 12+ 跟随系统壁纸取色（Material You），低版本自动跳过
        DynamicColors.applyToActivitiesIfAvailable(this);
    }
}
