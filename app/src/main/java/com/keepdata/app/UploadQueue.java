package com.keepdata.app;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 上传队列：点上传只入队，真正的上传在后台一条一条跑，不挡界面。
 * 进程被杀了也没关系，WAITING/FAILED 的任务会写进 queue.json，下次打开接着来。
 */
public final class UploadQueue {

    public enum State {
        WAITING, UPLOADING, DONE, FAILED
    }

    public static final class Item {
        public final String pkg;
        public final String label;
        public final String version;
        public final long addedAt;
        public volatile State state = State.WAITING;
        public volatile long done;
        public volatile long total;
        public volatile String error;

        Item(String pkg, String label, String version, long addedAt) {
            this.pkg = pkg;
            this.label = label;
            this.version = version;
            this.addedAt = addedAt;
        }
    }

    public interface Listener {
        void onQueueChanged();
    }

    private static final String FILE_NAME = "queue.json";
    private static UploadQueue instance;

    private final Context context;
    private final List<Item> items = new CopyOnWriteArrayList<>();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile boolean running;

    public static synchronized UploadQueue get(Context context) {
        if (instance == null) {
            instance = new UploadQueue(context.getApplicationContext());
        }
        return instance;
    }

    private UploadQueue(Context context) {
        this.context = context;
        restore();
        if (!items.isEmpty()) {
            startWorker();     // 上次没跑完的任务接着来
        }
    }

    // ------------------------------------------------------------------ 队列

    public List<Item> snapshot() {
        return new ArrayList<>(items);
    }

    public int pendingCount() {
        int count = 0;
        for (Item item : items) {
            if (item.state == State.WAITING || item.state == State.UPLOADING) {
                count++;
            }
        }
        return count;
    }

    public boolean contains(String pkg) {
        for (Item item : items) {
            if (item.pkg.equals(pkg)
                    && (item.state == State.WAITING || item.state == State.UPLOADING)) {
                return true;
            }
        }
        return false;
    }

    public Item enqueue(String pkg, String label, String version) {
        if (contains(pkg)) {
            return null;
        }
        Item item = new Item(pkg, label, version, System.currentTimeMillis());
        items.add(0, item);
        persist();
        notifyChanged();
        startWorker();
        return item;
    }

    public void retry(Item item) {
        if (item == null || item.state == State.UPLOADING) {
            return;
        }
        item.state = State.WAITING;
        item.error = null;
        item.done = 0;
        persist();
        notifyChanged();
        startWorker();
    }

    public void remove(Item item) {
        if (item == null || item.state == State.UPLOADING) {
            return;
        }
        items.remove(item);
        persist();
        notifyChanged();
    }

    public void clearFinished() {
        for (Item item : items) {
            if (item.state == State.DONE) {
                items.remove(item);
            }
        }
        persist();
        notifyChanged();
    }

    public void addListener(Listener listener) {
        if (listener != null && !listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    private void notifyChanged() {
        for (Listener listener : listeners) {
            try {
                listener.onQueueChanged();
            } catch (Throwable ignored) {
            }
        }
    }

    // ------------------------------------------------------------- 自动排队

    /** WebDAV 配好了的话，把「本地有包、云端没有」的记录自动排进队列。 */
    public void autoEnqueue() {
        if (!WebDavConfig.isConfigured(context) || !WebDavConfig.autoQueue(context)) {
            return;
        }
        worker.execute(() -> {
            try {
                WebDavClient client = WebDavConfig.client(context);
                if (client == null) {
                    return;
                }
                BackupIndex index = BackupSync.fetchIndex(client);
                List<RemovedRecord> records = new RecordStore(context).all();
                boolean added = false;
                for (RemovedRecord record : records) {
                    if (index.find(record.pkg) != null || contains(record.pkg)) {
                        continue;
                    }
                    if (ApkBackup.existing(context, record.pkg).isEmpty()) {
                        continue;
                    }
                    Item item = new Item(record.pkg, record.label, record.version,
                            System.currentTimeMillis());
                    items.add(0, item);
                    added = true;
                }
                if (added) {
                    LogFile.write(context, "auto enqueue " + items.size());
                    persist();
                    notifyChanged();
                    startWorker();
                }
            } catch (Throwable t) {
                LogFile.write(context, "auto enqueue failed: " + Ui.error(t));
            }
        });
    }

    // ---------------------------------------------------------------- worker

    private void startWorker() {
        if (running) {
            return;
        }
        running = true;
        worker.execute(this::runLoop);
    }

    private void runLoop() {
        while (true) {
            Item next = null;
            for (Item item : items) {
                if (item.state == State.WAITING) {
                    next = item;
                    break;
                }
            }
            if (next == null) {
                break;
            }

            final Item current = next;
            current.state = State.UPLOADING;
            notifyChanged();
            LogFile.write(context, "queue upload start " + current.pkg);

            try {
                List<File> files = ApkBackup.existing(context, current.pkg);
                if (files.isEmpty()) {
                    throw new java.io.IOException("本地安装包已不在");
                }
                WebDavClient client = WebDavConfig.client(context);
                if (client == null) {
                    throw new java.io.IOException("WebDAV 未启用");
                }
                long totalBytes = 0L;
                for (File file : files) {
                    totalBytes += file.length();
                }
                current.total = totalBytes;
                BackupSync.upload(context, client, current.pkg, current.label,
                        current.version, files, (done, total) -> {
                            current.done = done;
                            current.total = total;
                            notifyChanged();
                        });
                if (WebDavConfig.deleteLocal(context)) {
                    ApkBackup.delete(context, current.pkg);
                }
                current.state = State.DONE;
                LogFile.write(context, "queue upload done " + current.pkg);
            } catch (Throwable t) {
                current.state = State.FAILED;
                current.error = Ui.error(t);
                LogFile.write(context, "queue upload failed " + current.pkg + ": " + current.error);
            }
            persist();
            notifyChanged();
        }
        running = false;
    }

    // ------------------------------------------------------------ 持久化

    private void persist() {
        try {
            JSONArray array = new JSONArray();
            for (Item item : items) {
                if (item.state == State.DONE) {
                    continue;
                }
                JSONObject o = new JSONObject();
                o.put("pkg", item.pkg);
                o.put("label", item.label);
                o.put("version", item.version);
                o.put("addedAt", item.addedAt);
                o.put("state", item.state == State.UPLOADING ? State.WAITING.name() : item.state.name());
                if (item.error != null) {
                    o.put("error", item.error);
                }
                array.put(o);
            }
            Store.writeText(new File(Store.root(context), FILE_NAME), array.toString());
        } catch (Throwable ignored) {
        }
    }

    private void restore() {
        try {
            String text = Store.readText(new File(Store.root(context), FILE_NAME));
            if (text == null || text.trim().isEmpty()) {
                return;
            }
            JSONArray array = new JSONArray(text);
            for (int i = 0; i < array.length(); i++) {
                JSONObject o = array.optJSONObject(i);
                if (o == null) {
                    continue;
                }
                Item item = new Item(o.optString("pkg"), o.optString("label"),
                        o.optString("version"), o.optLong("addedAt"));
                String state = o.optString("state", State.WAITING.name());
                item.state = State.FAILED.name().equals(state) ? State.FAILED : State.WAITING;
                item.error = o.optString("error", null);
                items.add(item);
            }
        } catch (Throwable ignored) {
        }
    }
}
