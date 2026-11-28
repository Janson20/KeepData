package com.keepdata.app;

import android.content.Context;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** 索引 + apk 在本地和 WebDAV 之间的搬运。 */
public final class BackupSync {

    public static final String INDEX_FILE = "index.json";

    private BackupSync() {
    }

    public static BackupIndex fetchIndex(WebDavClient client) throws IOException {
        return BackupIndex.fromJson(client.getText(INDEX_FILE));
    }

    public static void pushIndex(Context context, WebDavClient client, BackupIndex index) throws IOException {
        String json = index.toJson();
        client.putText(INDEX_FILE, json);
        // 本地留一份，云端连不上时还能看
        Store.writeText(new File(Store.root(context), INDEX_FILE), json);
    }

    /** 上传一组 apk，并更新云端索引。返回索引条目。 */
    public static BackupIndex.Item upload(Context context, WebDavClient client,
                                          String pkg, String label, String version,
                                          List<File> files) throws IOException {
        return upload(context, client, pkg, label, version, files, null);
    }

    public static BackupIndex.Item upload(Context context, WebDavClient client,
                                          String pkg, String label, String version,
                                          List<File> files,
                                          WebDavClient.ProgressListener listener) throws IOException {
        String dir = "apk/" + pkg;
        client.ensureCollection(dir);

        long totalBytes = 0L;
        for (File file : files) {
            totalBytes += file.length();
        }
        long uploadedBefore = 0L;

        // 先算好大小和摘要再传：以后下载回来就能核对有没有坏
        List<BackupIndex.FileInfo> infos = new ArrayList<>();
        for (File file : files) {
            infos.add(new BackupIndex.FileInfo(file.getName(), file.length(), Hash.sha256(file)));
        }
        for (int i = 0; i < files.size(); i++) {
            File file = files.get(i);
            final long offset = uploadedBefore;
            final long total = totalBytes;
            client.put(dir + "/" + file.getName(), file, listener == null ? null
                    : (uploaded, ignored) -> listener.onProgress(offset + uploaded, total));
            uploadedBefore += file.length();
        }

        BackupIndex index = fetchIndex(client);
        BackupIndex.Item item = new BackupIndex.Item();
        item.pkg = pkg;
        item.label = label;
        item.version = version;
        item.time = System.currentTimeMillis();
        item.files = infos;
        index.put(item);
        pushIndex(context, client, index);
        return item;
    }

    /** 从云端把这个包的 apk 下到本地备份目录，返回文件列表。 */
    public static List<File> download(Context context, String pkg) throws IOException {
        return download(context, pkg, null);
    }

    /** 传入 client 是为了让调用方能在取消时 client.cancel() 掐断下载 */
    public static List<File> download(Context context, String pkg, WebDavClient client)
            throws IOException {
        if (client == null) {
            client = WebDavConfig.client(context);
        }
        if (client == null) {
            throw new IOException("WebDAV 未启用");
        }
        BackupIndex index = fetchIndex(client);
        BackupIndex.Item item = index.find(pkg);
        if (item == null || item.files.isEmpty()) {
            throw new IOException("云端没有 " + pkg + " 的备份");
        }

        File dir = ApkBackup.dirFor(context, pkg);
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("无法创建备份目录");
        }
        List<File> out = new ArrayList<>();
        for (BackupIndex.FileInfo info : item.files) {
            File target = new File(dir, info.name);
            client.get("apk/" + pkg + "/" + info.name, target);
            // 下完立刻核对：坏包直接装会报「解析包失败」，还不如在这儿说清楚
            String problem = Hash.check(target, info.size, info.sha256);
            if (problem != null) {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
                LogFile.write(context, "verify failed " + pkg + "/" + info.name + ": " + problem);
                throw new IOException("安装包校验失败（" + info.name + "）：" + problem);
            }
            out.add(target);
        }
        return out;
    }
}
