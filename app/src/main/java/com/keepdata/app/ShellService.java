package com.keepdata.app;

import android.content.Context;
import android.os.Binder;
import android.os.Parcel;
import android.os.RemoteException;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/**
 * Shizuku 会用这个类在「独立进程」里创建实例，该进程的 uid 是 shell(2000)，
 * 也就是和 adb shell 同样的权限。所以我们能在这里直接跑 pm 命令。
 *
 * 注意：这个类不继承 Service，只继承 Binder，Shizuku 只认 IBinder。
 */
public class ShellService extends Binder {

    public static final String DESCRIPTOR = "com.keepdata.app.IShell";
    public static final int TX_RUN = 1;
    /** Shizuku 约定的 destroy 事务号 */
    public static final int TX_DESTROY = 16777114;

    public ShellService() {
    }

    /** Shizuku v13 会优先用这个构造函数，并传入一个受限的 Context。 */
    public ShellService(Context context) {
    }

    @Override
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (code == TX_RUN) {
            data.enforceInterface(DESCRIPTOR);
            String command = data.readString();
            int exitCode;
            String output;
            try {
                ProcessBuilder builder = new ProcessBuilder("/system/bin/sh", "-c", command);
                builder.redirectErrorStream(true);
                Process process = builder.start();
                InputStream in = process.getInputStream();
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                byte[] chunk = new byte[8192];
                int len;
                while ((len = in.read(chunk)) != -1) {
                    buffer.write(chunk, 0, len);
                }
                exitCode = process.waitFor();
                output = buffer.toString("UTF-8");
            } catch (Throwable t) {
                exitCode = -1;
                output = "exec failed: " + t;
            }
            reply.writeNoException();
            reply.writeInt(exitCode);
            reply.writeString(output);
            return true;
        }
        if (code == TX_DESTROY) {
            System.exit(0);
            return true;
        }
        return super.onTransact(code, data, reply, flags);
    }
}
