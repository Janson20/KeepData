package com.keepdata.app;

import android.graphics.drawable.Drawable;

/** 一个已安装的应用。 */
public class AppEntry {

    public final String pkg;
    public final String label;
    public final String version;
    /** 预装应用（FLAG_SYSTEM / FLAG_UPDATED_SYSTEM_APP） */
    public final boolean system;
    /** 系统框架包：跑在系统共享 UID（uid < 10000）上的核心包 */
    public final boolean framework;
    /** 延迟加载：缓存里没有图标，列表绑定到这一行时再取 */
    public Drawable icon;

    public AppEntry(String pkg, String label, String version,
                    boolean system, boolean framework, Drawable icon) {
        this.pkg = pkg;
        this.label = label;
        this.version = version;
        this.system = system;
        this.framework = framework;
        this.icon = icon;
    }
}
