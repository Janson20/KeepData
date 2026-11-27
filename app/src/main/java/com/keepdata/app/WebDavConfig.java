package com.keepdata.app;

import android.content.Context;
import android.content.SharedPreferences;

/** WebDAV 备份配置，全部存在 SharedPreferences，默认关闭。 */
public final class WebDavConfig {

    private static final String PREF = "webdav";

    private WebDavConfig() {
    }

    public static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static boolean enabled(Context context) {
        return prefs(context).getBoolean("enabled", false);
    }

    public static boolean insecure(Context context) {
        return prefs(context).getBoolean("insecure", false);
    }

    /** 上传成功后删掉本地安装包（默认开，省空间） */
    public static boolean deleteLocal(Context context) {
        return prefs(context).getBoolean("delete_local", true);
    }

    public static String url(Context context) {
        return prefs(context).getString("url", "");
    }

    public static String user(Context context) {
        return prefs(context).getString("user", "");
    }

    public static String pass(Context context) {
        return prefs(context).getString("pass", "");
    }

    /** 已启用且填了地址（不建客户端，界面判断用）。 */
    public static boolean isConfigured(Context context) {
        String url = url(context);
        return enabled(context) && url != null && !url.trim().isEmpty();
    }

    /** 配好之后自动把未上传的备份排进队列（默认开） */
    public static boolean autoQueue(Context context) {
        return prefs(context).getBoolean("auto_queue", true);
    }

    /** 配置完整且已启用时返回客户端，否则 null。 */
    public static WebDavClient client(Context context) {
        if (!enabled(context)) {
            return null;
        }
        String url = url(context);
        if (url == null || url.trim().isEmpty()) {
            return null;
        }
        return new WebDavClient(context, url, user(context), pass(context), insecure(context));
    }

    /** 不管开关，用给定值建客户端（设置页测试连接用）。 */
    public static WebDavClient build(Context context, String url, String user, String pass,
                                     boolean insecure) {
        if (url == null || url.trim().isEmpty()) {
            return null;
        }
        return new WebDavClient(context, url, user, pass, insecure);
    }
}
