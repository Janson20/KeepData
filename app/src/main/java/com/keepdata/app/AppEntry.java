package com.keepdata.app;

import android.graphics.drawable.Drawable;

/** 一个已安装的应用。 */
public class AppEntry {

    public final String pkg;
    public final String label;
    public final String version;
    public final boolean system;
    public final Drawable icon;

    public AppEntry(String pkg, String label, String version, boolean system, Drawable icon) {
        this.pkg = pkg;
        this.label = label;
        this.version = version;
        this.system = system;
        this.icon = icon;
    }
}
