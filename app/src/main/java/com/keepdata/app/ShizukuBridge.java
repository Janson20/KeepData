package com.keepdata.app;

import android.content.Context;
import android.content.pm.PackageManager;

import rikka.shizuku.Shizuku;

/** 只负责判断 Shizuku 的状态和发起授权。 */
public final class ShizukuBridge {

    public static final String SHIZUKU_PACKAGE = "moe.shizuku.privileged.api";

    public enum State {
        NOT_INSTALLED,
        NOT_RUNNING,
        NO_PERMISSION,
        READY
    }

    private ShizukuBridge() {
    }

    public static boolean isRunning() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean hasPermission() {
        try {
            return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isInstalled(Context context) {
        try {
            context.getPackageManager().getPackageInfo(SHIZUKU_PACKAGE, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static State state(Context context) {
        if (isRunning()) {
            return hasPermission() ? State.READY : State.NO_PERMISSION;
        }
        return isInstalled(context) ? State.NOT_RUNNING : State.NOT_INSTALLED;
    }

    public static void requestPermission(int requestCode) {
        Shizuku.requestPermission(requestCode);
    }
}
