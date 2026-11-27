package com.keepdata.app;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

import rikka.shizuku.Shizuku;

/** 在 App 进程里通过 Shizuku 绑定 ShellService，然后发命令过去执行。 */
public class ShellClient {

    public interface Listener {
        void onShellStateChanged();
    }

    public static final class Result {
        public final int exitCode;
        public final String output;

        Result(int exitCode, String output) {
            this.exitCode = exitCode;
            this.output = output;
        }

        public boolean ok() {
            return output != null && output.contains("Success");
        }
    }

    private final Context context;
    private final Shizuku.UserServiceArgs args;
    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            binder = service;
            bound = true;
            LogFile.write(context, "shell connected");
            notifyChanged();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            binder = null;
            LogFile.write(context, "shell disconnected");
            notifyChanged();
        }
    };

    private IBinder binder;
    private boolean bound;
    private Listener listener;

    public ShellClient(Context context) {
        this.context = context.getApplicationContext();
        args = new Shizuku.UserServiceArgs(
                new ComponentName(context.getPackageName(), ShellService.class.getName()))
                .tag("keepdata-shell")
                .processNameSuffix("shell")
                .debuggable(false)
                .daemon(false)
                .version(BuildConfig.VERSION_CODE);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    private void notifyChanged() {
        Listener l = listener;
        if (l != null) {
            l.onShellStateChanged();
        }
    }

    public boolean isReady() {
        try {
            return binder != null && binder.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    public void bind() {
        if (isReady()) {
            return;
        }
        try {
            Shizuku.bindUserService(args, connection);
            bound = true;
            LogFile.write(context, "bind user service");
        } catch (Throwable t) {
            // Shizuku 未运行 / 未授权时会抛异常，下一次刷新再试
            LogFile.write(context, "bind user service failed: " + t);
        }
    }

    public void unbind() {
        try {
            if (bound) {
                Shizuku.unbindUserService(args, connection, true);
            }
        } catch (Throwable ignored) {
        }
        bound = false;
        binder = null;
    }

    public Result exec(String command) throws RemoteException {
        IBinder b = binder;
        if (b == null || !b.pingBinder()) {
            throw new RemoteException("shell 未连接");
        }
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(ShellService.DESCRIPTOR);
            data.writeString(command);
            b.transact(ShellService.TX_RUN, data, reply, 0);
            reply.readException();
            int code = reply.readInt();
            String output = reply.readString();
            return new Result(code, output == null ? "" : output);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }
}
