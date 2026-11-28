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
 * 任务队列：上传备份、下载并安装，都只入队，真正的活在后台线程一个个跑，不挡界面。
 * 进程被杀了也没关系，WAITING/FAILED 的任务写进 queue.json，下次打开接着来。
 */
public final class TaskQueue {

    public enum Type {
        UPLOAD, INSTALL, UNINSTALL, DOWNLOAD
    }

    public enum State {
        WAITING, RUNNING, DONE, FAILED, CANCELLED
    }

    public static final class Item {
        public final Type type;
        public final String pkg;
        public final String label;
        public final String version;
        public final long addedAt;
        /** UNINSTALL 专用：卸载前备份安装包 */
        public final boolean backup;
        /** UNINSTALL 专用：卸载时保留数据 */
        public final boolean keepData;
        /** DOWNLOAD 专用：直链和并发数 */
        public final String url;
        public final int threads;
        transient long lastNotify;
        /** 用户点了取消；跑着的任务在每个分片上检查它 */
        public volatile boolean cancelRequested;
        /** 停掉当前网络请求的把手（上传时挂 WebDavClient.cancel） */
        public volatile Runnable cancelHook;
        public volatile State state = State.WAITING;
        public volatile String stage;
        public volatile long done;
        public volatile long total;
        public volatile String error;

        Item(Type type, String pkg, String label, String version, long addedAt) {
            this(type, pkg, label, version, addedAt, false, true);
        }

        Item(Type type, String pkg, String label, String version, long addedAt,
             boolean backup, boolean keepData) {
            this(type, pkg, label, version, addedAt, backup, keepData, null, 0);
        }

        Item(Type type, String pkg, String label, String version, long addedAt,
             boolean backup, boolean keepData, String url, int threads) {
            this.type = type;
            this.pkg = pkg;
            this.label = label;
            this.version = version;
            this.addedAt = addedAt;
            this.backup = backup;
            this.keepData = keepData;
            this.url = url;
            this.threads = threads;
        }
    }

    public interface Listener {
        void onQueueChanged();
    }

    private static final String FILE_NAME = "queue.json";
    private static TaskQueue instance;

    private final Context context;
    private final List<Item> items = new CopyOnWriteArrayList<>();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private volatile boolean running;
    private ShellClient shell;

    public static synchronized TaskQueue get(Context context) {
        if (instance == null) {
            instance = new TaskQueue(context.getApplicationContext());
        }
        return instance;
    }

    private TaskQueue(Context context) {
        this.context = context;
        restore();
        if (!items.isEmpty()) {
            startWorker();
        }
    }

    // ------------------------------------------------------------------ 队列

    public List<Item> snapshot() {
        return new ArrayList<>(items);
    }

    /** 当前正在跑的那个，没有就 null（通知栏的「取消」用它） */
    public Item running() {
        for (Item item : items) {
            if (item.state == State.RUNNING) {
                return item;
            }
        }
        return null;
    }

    public int pendingCount() {
        int count = 0;
        for (Item item : items) {
            if (item.state == State.WAITING || item.state == State.RUNNING) {
                count++;
            }
        }
        return count;
    }

    public boolean contains(String pkg, Type type) {
        for (Item item : items) {
            if (item.pkg.equals(pkg) && item.type == type
                    && (item.state == State.WAITING || item.state == State.RUNNING)) {
                return true;
            }
        }
        return false;
    }

    public Item enqueue(Type type, String pkg, String label, String version) {
        if (contains(pkg, type)) {
            return null;
        }
        Item item = new Item(type, pkg, label, version, System.currentTimeMillis());
        items.add(0, item);
        persist();
        notifyChanged();
        QueueService.start(context);
        startWorker();
        return item;
    }

    /** 备份 + 卸载 + 上传，整个过程放后台，别挡前台 */
    public Item enqueueUninstall(String pkg, String label, String version,
                                 boolean backup, boolean keepData) {
        if (contains(pkg, Type.UNINSTALL)) {
            return null;
        }
        Item item = new Item(Type.UNINSTALL, pkg, label, version,
                System.currentTimeMillis(), backup, keepData);
        items.add(0, item);
        persist();
        notifyChanged();
        QueueService.start(context);
        startWorker();
        return item;
    }

    /** 贴一个 apk 直链，多线程下载后直接安装 */
    public Item enqueueDownload(String url, int threads) {
        return enqueueDownload(url, threads, "");
    }

    /**
     * expectPkg 非空时：下回来先核对包名（防止装错应用），装完把这条已卸载记录删掉，
     * 数据就自动接回去了。从 GitHub 搜到的安装包走这条路。
     */
    public Item enqueueDownload(String url, int threads, String expectPkg) {
        // GitHub 的直链先套加速前缀（见 GithubFinder.downloadUrl），别的地址不动
        final String target = GithubFinder.downloadUrl(context, url);
        for (Item item : items) {
            if (item.type == Type.DOWNLOAD && target.equals(item.url)
                    && (item.state == State.WAITING || item.state == State.RUNNING)) {
                return null;
            }
        }
        String label = fileName(target);
        Item item = new Item(Type.DOWNLOAD, expectPkg == null ? "" : expectPkg, label, "",
                System.currentTimeMillis(), false, true, target, threads);
        items.add(0, item);
        persist();
        notifyChanged();
        QueueService.start(context);
        startWorker();
        return item;
    }

    private static String fileName(String url) {
        String clean = url == null ? "" : url;
        int query = clean.indexOf('?');
        if (query >= 0) {
            clean = clean.substring(0, query);
        }
        int slash = clean.lastIndexOf('/');
        String name = slash >= 0 ? clean.substring(slash + 1) : clean;
        return name.isEmpty() ? "download.apk" : name;
    }

    private void maybeNotify(Item task) {
        long now = System.currentTimeMillis();
        if (now - task.lastNotify > 200) {
            task.lastNotify = now;
            notifyChanged();
        }
    }

    /**
     * 取消：排队的直接标掉；正在跑的置位并掐断当前的请求，
     * 真正的收尾在 runLoop 的 catch 里做（看到 cancelRequested 就记成 CANCELLED）。
     */
    public boolean cancel(Item item) {
        if (item == null) {
            return false;
        }
        if (item.state == State.WAITING) {
            item.state = State.CANCELLED;
            item.error = "已取消";
            persist();
            notifyChanged();
            if (pendingCount() == 0) {
                QueueService.stop(context);
            }
            return true;
        }
        if (item.state == State.RUNNING) {
            item.cancelRequested = true;
            item.stage = "正在取消…";
            Runnable hook = item.cancelHook;
            if (hook != null) {
                try {
                    hook.run();
                } catch (Throwable ignored) {
                }
            }
            notifyChanged();
            return true;
        }
        return false;
    }

    public void retry(Item item) {
        if (item == null || item.state == State.RUNNING) {
            return;
        }
        item.state = State.WAITING;
        item.error = null;
        item.stage = null;
        item.done = 0;
        item.cancelRequested = false;
        item.cancelHook = null;
        persist();
        notifyChanged();
        startWorker();
    }

    public void remove(Item item) {
        if (item == null || item.state == State.RUNNING) {
            return;
        }
        items.remove(item);
        persist();
        notifyChanged();
    }

    public void clearFinished() {
        for (Item item : items) {
            if (item.state == State.DONE || item.state == State.CANCELLED) {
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

    /** WebDAV 配好了的话，把「本地有包、云端没有」的记录自动排进上传队列。 */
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
                    if (index.find(record.pkg) != null
                            || contains(record.pkg, Type.UPLOAD)
                            || ApkBackup.existing(context, record.pkg).isEmpty()) {
                        continue;
                    }
                    items.add(0, new Item(Type.UPLOAD, record.pkg, record.label,
                            record.version, System.currentTimeMillis()));
                    added = true;
                }
                if (added) {
                    LogFile.write(context, "auto enqueue uploads");
                    persist();
                    notifyChanged();
                    QueueService.start(context);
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

            final Item task = next;
            task.state = State.RUNNING;
            task.stage = task.type == Type.UPLOAD ? "上传中"
                    : task.type == Type.INSTALL ? "准备中"
                    : task.type == Type.DOWNLOAD ? "下载中" : "备份中";
            notifyChanged();
            LogFile.write(context, "task start " + task.type + " " + task.pkg);

            try {
                if (task.type == Type.UPLOAD) {
                    runUpload(task);
                } else if (task.type == Type.INSTALL) {
                    runInstall(task);
                } else if (task.type == Type.DOWNLOAD) {
                    runDownload(task);
                } else {
                    runUninstall(task);
                }
                task.state = State.DONE;
                LogFile.write(context, "task done " + task.type + " " + task.pkg);
            } catch (Throwable t) {
                // 取消时不管是 IOException 还是别的什么，都按「已取消」记，不报错
                if (task.cancelRequested) {
                    task.state = State.CANCELLED;
                    task.error = "已取消";
                    LogFile.write(context, "task cancelled " + task.type + " " + task.pkg);
                } else {
                    task.state = State.FAILED;
                    task.error = Ui.error(t);
                    LogFile.write(context, "task failed " + task.type + " " + task.pkg
                            + ": " + task.error);
                }
            }
            task.cancelHook = null;
            persist();
            notifyChanged();
        }
        running = false;
        if (pendingCount() == 0) {
            QueueService.stop(context);
        }
    }

    private void runUpload(Item task) throws Exception {
        List<File> files = ApkBackup.existing(context, task.pkg);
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
        task.total = totalBytes;
        task.stage = "上传中";
        // 取消时掐断当前这条请求，OkHttp 会抛 IOException，runLoop 记成「已取消」
        task.cancelHook = client::cancel;
        try {
            BackupSync.upload(context, client, task.pkg, task.label, task.version, files,
                    (done, total) -> {
                        task.done = done;
                        task.total = total;
                        maybeNotify(task);
                    });
        } finally {
            task.cancelHook = null;
        }
        if (WebDavConfig.deleteLocal(context)) {
            ApkBackup.delete(context, task.pkg);
        }
    }

    private void runInstall(Item task) throws Exception {
        List<File> files = ApkBackup.existing(context, task.pkg);
        boolean downloaded = false;
        if (files.isEmpty()) {
            task.stage = "下载中";
            notifyChanged();
            WebDavClient client = WebDavConfig.client(context);
            if (client == null) {
                throw new java.io.IOException("WebDAV 未启用");
            }
            task.cancelHook = client::cancel;
            try {
                files = BackupSync.download(context, task.pkg, client);
            } finally {
                task.cancelHook = null;
            }
            downloaded = true;
        }

        installFiles(task, files, task.pkg);
        new RecordStore(context).remove(task.pkg);
        if (downloaded) {
            ApkBackup.delete(context, task.pkg);
        }
        AppCache.refresh(context);
    }

    /** 把 apk 拷到 /data/local/tmp/keepdata/<包名>/，返回可给 pm install 用的路径。 */
    private List<String> stageForInstall(List<File> files, String pkg) throws Exception {
        String dir = "/data/local/tmp/keepdata/" + pkg;
        List<String> targets = new ArrayList<>();
        StringBuilder command = new StringBuilder();
        command.append("rm -rf \"").append(dir).append("\"; ")
                .append("mkdir -p \"").append(dir).append("\" && ");
        for (File file : files) {
            String target = dir + "/" + file.getName();
            command.append("cp \"").append(file.getAbsolutePath()).append("\" \"")
                    .append(target).append("\" && ");
            targets.add(target);
        }
        command.append("chmod 644 ").append(dir).append("/*");

        ShellClient.Result result = shell.exec(command + " 2>&1");
        if (result.exitCode != 0) {
            throw new java.io.IOException("无法准备安装包：" + result.output.trim());
        }
        return targets;
    }

    /** 备份 → 卸载 → 上传，都在后台跑；上传失败不影响卸载结果 */
    private void runUninstall(Item task) throws Exception {
        if (!ensureShell()) {
            throw new java.io.IOException("Shizuku 没连上，连上后重试");
        }

        List<File> local = null;
        if (task.backup) {
            task.stage = "备份中";
            notifyChanged();
            local = ApkBackup.backup(context, task.pkg);
        }

        task.stage = "卸载中";
        notifyChanged();
        int userId = android.os.Process.myUid() / 100000;
        String command = "pm uninstall " + (task.keepData ? "-k " : "")
                + "--user " + userId + " " + task.pkg + " 2>&1";
        ShellClient.Result result = shell.exec(command);
        if (!result.ok()) {
            throw new java.io.IOException(result.output == null || result.output.trim().isEmpty()
                    ? "卸载失败" : result.output.trim());
        }

        boolean uploaded = false;
        if (local != null && !local.isEmpty() && WebDavConfig.isConfigured(context)) {
            WebDavClient client = WebDavConfig.client(context);
            if (client != null) {
                long total = 0L;
                for (File file : local) {
                    total += file.length();
                }
                task.stage = "上传中";
                task.total = total;
                notifyChanged();
                try {
                    task.cancelHook = client::cancel;
                    BackupSync.upload(context, client, task.pkg, task.label, task.version, local,
                            (done, size) -> {
                                task.done = done;
                                task.total = size;
                                maybeNotify(task);
                            });
                    task.cancelHook = null;
                    uploaded = true;
                    if (WebDavConfig.deleteLocal(context)) {
                        ApkBackup.delete(context, task.pkg);
                    }
                } catch (Throwable t) {
                    // 上传失败不影响卸载，本地备份还在
                    LogFile.write(context, "uninstall upload failed " + task.pkg
                            + ": " + Ui.error(t));
                }
            }
        }

        if (task.keepData) {
            boolean backedUp = uploaded || !ApkBackup.existing(context, task.pkg).isEmpty();
            new RecordStore(context).add(new RemovedRecord(task.pkg, task.label, task.version,
                    backedUp, System.currentTimeMillis()));
        } else {
            // 彻底卸载：数据一起没了，不该再留「已卸载」记录
            new RecordStore(context).remove(task.pkg);
        }
        AppCache.remove(context, task.pkg);
    }

    private void installFiles(Item task, List<File> files, String tag) throws Exception {
        task.stage = "安装中";
        notifyChanged();
        if (!ensureShell()) {
            throw new java.io.IOException("Shizuku 没连上，连上后重试");
        }
        // pm install 由 system_server 执行，它读不了 /sdcard（SELinux fuse），
        // 所以先拷到 /data/local/tmp（shell 能写、system_server 能读）再装。
        List<File> readable = ApkBackup.forShell(context, files);
        List<String> staged = stageForInstall(readable, tag);
        try {
            ShellClient.Result result = shell.exec(buildInstallCommand(staged));
            if (!result.ok()) {
                throw new java.io.IOException(result.output == null || result.output.isEmpty()
                        ? "安装失败" : result.output.trim());
            }
        } finally {
            shell.exec("rm -rf \"/data/local/tmp/keepdata/" + tag + "\"");
        }
    }

    /** 贴直链下载一个 apk 再装，线程数由用户给（最多 200） */
    private void runDownload(Item task) throws Exception {
        task.stage = "下载中";
        task.total = 0;
        notifyChanged();

        File dir = new File(Store.root(context), "download");
        if (!dir.exists() && !dir.mkdirs()) {
            throw new java.io.IOException("无法创建下载目录");
        }
        String name = fileName(task.url);
        if (!name.toLowerCase().endsWith(".apk")) {
            name = name + ".apk";
        }
        File dest = new File(dir, name.replaceAll("[^A-Za-z0-9._-]", "_"));
        LogFile.write(context, "download start " + task.url + " threads=" + task.threads);
        try {
            ApkDownloader.download(task.url, dest, task.threads, (done, total) -> {
                task.done = done;
                task.total = total;
                maybeNotify(task);
            }, () -> task.cancelRequested);
            if (!task.pkg.isEmpty()) {
                // 从网上搜来的包，装之前必须先确认是同一个应用，否则会装成别的东西
                String actual = packageOf(dest);
                if (actual == null) {
                    throw new java.io.IOException("读不出这个 APK 的包名，可能不是安装包");
                }
                if (!actual.equals(task.pkg)) {
                    throw new java.io.IOException("下载到的是 " + actual + "，不是 "
                            + task.pkg + "，已经丢掉");
                }
            }
            installFiles(task, java.util.Collections.singletonList(dest),
                    "dl" + Integer.toHexString(task.url.hashCode()));
            if (!task.pkg.isEmpty()) {
                new RecordStore(context).remove(task.pkg);
            }
        } finally {
            //noinspection ResultOfMethodCallIgnored
            dest.delete();
        }
        AppCache.refresh(context);
    }

    /** 读 APK 里的包名：先确认是同一个应用，再装 */
    private String packageOf(File apk) {
        try {
            android.content.pm.PackageInfo info = context.getPackageManager()
                    .getPackageArchiveInfo(apk.getAbsolutePath(), 0);
            return info == null ? null : info.packageName;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String buildInstallCommand(List<String> paths) {
        StringBuilder command = new StringBuilder();
        if (paths.size() == 1) {
            command.append("pm install -r \"").append(paths.get(0)).append("\" 2>&1");
        } else {
            command.append("pm install-multiple -r ");
            for (String path : paths) {
                command.append('"').append(path).append("\" ");
            }
            command.append("2>&1");
        }
        return command.toString();
    }

    /** 安装需要 shell 身份，绑定后最多等 5 秒。 */
    private boolean ensureShell() {
        if (shell == null) {
            shell = new ShellClient(context);
        }
        if (shell.isReady()) {
            return true;
        }
        shell.bind();
        for (int i = 0; i < 50 && !shell.isReady(); i++) {
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                return false;
            }
        }
        return shell.isReady();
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
                o.put("type", item.type.name());
                o.put("backup", item.backup);
                o.put("keepData", item.keepData);
                if (item.url != null) {
                    o.put("url", item.url);
                    o.put("threads", item.threads);
                }
                o.put("pkg", item.pkg);
                o.put("label", item.label);
                o.put("version", item.version);
                o.put("addedAt", item.addedAt);
                o.put("state", item.state == State.RUNNING ? State.WAITING.name() : item.state.name());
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
                String typeName = o.optString("type", Type.UPLOAD.name());
                Type type = Type.UNINSTALL.name().equals(typeName) ? Type.UNINSTALL
                        : Type.INSTALL.name().equals(typeName) ? Type.INSTALL
                        : Type.DOWNLOAD.name().equals(typeName) ? Type.DOWNLOAD : Type.UPLOAD;
                Item item = new Item(type, o.optString("pkg"), o.optString("label"),
                        o.optString("version"), o.optLong("addedAt"),
                        o.optBoolean("backup", false), o.optBoolean("keepData", true),
                        o.optString("url", null), o.optInt("threads", 16));
                String saved = o.optString("state");
                item.state = State.FAILED.name().equals(saved) ? State.FAILED
                        : State.CANCELLED.name().equals(saved) ? State.CANCELLED
                        : State.WAITING;
                item.error = o.optString("error", null);
                items.add(item);
            }
        } catch (Throwable ignored) {
        }
    }
}
