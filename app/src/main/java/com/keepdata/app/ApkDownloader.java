package com.keepdata.app;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 多线程 HTTP 下载：用 Range 把文件切成 N 段并发写同一个文件。
 * 服务器不支持 Range 或没有 Content-Length 时自动退回单线程。
 */
public final class ApkDownloader {

    public interface Progress {
        void onProgress(long done, long total);
    }

    /** 每个分片写盘前后问一句「还要不要下」，返回 true 就中止 */
    public interface Cancel {
        boolean isCancelled();
    }

    public static final int MAX_THREADS = 200;

    private ApkDownloader() {
    }

    public static void download(String url, File dest, int threads, Progress progress) throws Exception {
        download(url, dest, threads, progress, null);
    }

    public static void download(String url, File dest, int threads, Progress progress,
                                Cancel cancel) throws Exception {
        int workers = Math.max(1, Math.min(MAX_THREADS, threads));
        OkHttpClient client = new OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .callTimeout(60, TimeUnit.MINUTES)
                .followRedirects(true)
                .build();

        long total = -1L;
        boolean rangeSupported = false;
        Request probe = new Request.Builder().url(url).head().build();
        try (Response response = client.newCall(probe).execute()) {
            if (response.isSuccessful()) {
                total = parseLong(response.header("Content-Length"));
                rangeSupported = "bytes".equalsIgnoreCase(response.header("Accept-Ranges"));
            }
        } catch (Throwable ignored) {
        }
        if (total <= 0 || !rangeSupported) {
            rangeSupported = false;
        }
        if (!rangeSupported || workers == 1 || total < workers * 64 * 1024L) {
            downloadSingle(client, url, dest, progress, cancel);
            return;
        }

        File parent = dest.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("无法创建下载目录");
        }

        final long length = total;
        try (RandomAccessFile raf = new RandomAccessFile(dest, "rw")) {
            raf.setLength(length);
            FileChannel channel = raf.getChannel();
            long chunk = length / workers;
            AtomicLong done = new AtomicLong();
            ExecutorService pool = Executors.newFixedThreadPool(workers);
            List<Future<?>> futures = new ArrayList<>();
            try {
                for (int i = 0; i < workers; i++) {
                    long start = i * chunk;
                    long end = (i == workers - 1) ? length - 1 : start + chunk - 1;
                    futures.add(pool.submit(() -> {
                        fetchRange(client, url, channel, start, end, done, length, progress, cancel);
                        return null;
                    }));
                }
                for (Future<?> future : futures) {
                    future.get();
                }
            } finally {
                pool.shutdownNow();
            }
            if (done.get() < length) {
                throw new IOException("下载不完整：" + done.get() + "/" + length);
            }
        } catch (Throwable t) {
            //noinspection ResultOfMethodCallIgnored
            dest.delete();
            if (t instanceof Exception) {
                throw (Exception) t;
            }
            throw new IOException(t);
        }
    }

    private static void fetchRange(OkHttpClient client, String url, FileChannel channel,
                                   long start, long end, AtomicLong done, long total,
                                   Progress progress, Cancel cancel) throws IOException {
        Request request = new Request.Builder()
                .url(url)
                .header("Range", "bytes=" + start + "-" + end)
                .build();
        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                throw new IOException("下载失败 -> " + response.code());
            }
            ResponseBody body = response.body();
            if (body == null) {
                throw new IOException("下载响应为空");
            }
            long position = start;
            try (InputStream in = body.byteStream()) {
                byte[] buffer = new byte[64 * 1024];
                int len;
                while ((len = in.read(buffer)) != -1) {
                    if (cancel != null && cancel.isCancelled()) {
                        throw new IOException("已取消");
                    }
                    ByteBuffer byteBuffer = ByteBuffer.wrap(buffer, 0, len);
                    while (byteBuffer.hasRemaining()) {
                        position += channel.write(byteBuffer, position);
                    }
                    long current = done.addAndGet(len);
                    if (progress != null) {
                        progress.onProgress(current, total);
                    }
                }
            }
        }
    }

    private static void downloadSingle(OkHttpClient client, String url, File dest,
                                       Progress progress, Cancel cancel) throws IOException {
        Request request = new Request.Builder().url(url).build();
        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                throw new IOException("下载失败 -> " + response.code());
            }
            ResponseBody body = response.body();
            if (body == null) {
                throw new IOException("下载响应为空");
            }
            long total = body.contentLength();
            File parent = dest.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                throw new IOException("无法创建下载目录");
            }
            long done = 0L;
            try (InputStream in = body.byteStream();
                 java.io.FileOutputStream out = new java.io.FileOutputStream(dest)) {
                byte[] buffer = new byte[64 * 1024];
                int len;
                while ((len = in.read(buffer)) != -1) {
                    if (cancel != null && cancel.isCancelled()) {
                        throw new IOException("已取消");
                    }
                    out.write(buffer, 0, len);
                    done += len;
                    if (progress != null) {
                        progress.onProgress(done, total);
                    }
                }
            }
        }
    }

    private static long parseLong(String value) {
        try {
            return value == null ? -1L : Long.parseLong(value.trim());
        } catch (Throwable t) {
            return -1L;
        }
    }
}
