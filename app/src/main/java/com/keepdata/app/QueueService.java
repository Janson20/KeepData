package com.keepdata.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

/** 任务队列的前台服务：常驻通知显示当前任务和进度，队列空了就退。 */
public class QueueService extends Service implements TaskQueue.Listener {

    private static final String CHANNEL_ID = "queue";
    private static final int NOTIFICATION_ID = 1001;
    private static final long UPDATE_INTERVAL_MS = 400L;

    private long lastUpdate;

    public static void start(Context context) {
        try {
            ContextCompat.startForegroundService(context, new Intent(context, QueueService.class));
        } catch (Throwable t) {
            LogFile.write(context, "queue service start failed: " + Ui.error(t));
        }
    }

    public static void stop(Context context) {
        try {
            context.stopService(new Intent(context, QueueService.class));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        TaskQueue.get(this).addListener(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            startForeground(NOTIFICATION_ID, buildNotification());
        } catch (Throwable t) {
            LogFile.write(this, "startForeground failed: " + Ui.error(t));
            stopSelf();
            return START_NOT_STICKY;
        }
        if (TaskQueue.get(this).pendingCount() == 0) {
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onQueueChanged() {
        TaskQueue queue = TaskQueue.get(this);
        if (queue.pendingCount() == 0) {
            stopSelf();
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastUpdate < UPDATE_INTERVAL_MS) {
            return;
        }
        lastUpdate = now;
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (manager != null) {
            manager.notify(NOTIFICATION_ID, buildNotification());
        }
    }

    @Override
    public void onDestroy() {
        TaskQueue.get(this).removeListener(this);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "任务队列",
                    NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("上传和安装进度");
            channel.setShowBadge(false);
            channel.setSound(null, null);
            NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }
    }

    private Notification buildNotification() {
        TaskQueue queue = TaskQueue.get(this);
        TaskQueue.Item current = null;
        int pending = 0;
        for (TaskQueue.Item item : queue.snapshot()) {
            if (item.state == TaskQueue.State.RUNNING) {
                current = item;
            }
            if (item.state == TaskQueue.State.WAITING || item.state == TaskQueue.State.RUNNING) {
                pending++;
            }
        }

        String title;
        String text;
        int progress = 0;
        boolean indeterminate = false;

        if (current != null) {
            boolean upload = current.type == TaskQueue.Type.UPLOAD;
            boolean install = current.type == TaskQueue.Type.INSTALL;
            boolean download = current.type == TaskQueue.Type.DOWNLOAD;
            title = (upload ? "正在上传 " : install ? "正在安装 "
                    : download ? "正在下载 " : "正在卸载 ") + current.label;
            if (current.total > 0) {
                progress = (int) Math.min(100, current.done * 100 / current.total);
                text = (current.stage == null ? "处理中" : current.stage)
                        + " " + progress + "%（" + Ui.formatSize(current.done)
                        + " / " + Ui.formatSize(current.total) + "）";
            } else {
                indeterminate = true;
                text = current.stage == null ? "处理中…" : current.stage;
            }
            if (pending > 1) {
                text = text + "  ·  还有 " + (pending - 1) + " 个";
            }
        } else {
            title = "任务队列";
            text = "等待 " + pending + " 个任务";
            indeterminate = true;
        }

        PendingIntent contentIntent = PendingIntent.getActivity(this, 0,
                new Intent(this, QueueActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setShowWhen(false)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setProgress(100, progress, indeterminate)
                .setContentIntent(contentIntent);

        if (current != null) {
            // 通知栏直接给个「取消」，不用先点进队列页
            Intent cancel = new Intent(this, QueueActivity.class)
                    .putExtra(QueueActivity.EXTRA_CANCEL, true)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent cancelIntent = PendingIntent.getActivity(this, 1, cancel,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            builder.addAction(R.drawable.ic_cancel, "取消", cancelIntent);
        }
        return builder.build();
    }
}
