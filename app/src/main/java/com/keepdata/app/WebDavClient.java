package com.keepdata.app;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import okhttp3.Call;
import okhttp3.Credentials;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.BufferedSink;
import okio.Okio;
import okio.Source;

/**
 * 够用就好的 WebDAV 客户端：MKCOL 建目录、PUT 上传、GET 下载、DELETE 删除。
 * baseUrl 是已经存在的目录（例如 https://dav.jianguoyun.com/dav/KeepData）。
 */
public class WebDavClient {

    /** 上传进度回调，可能来自网络线程 */
    public interface ProgressListener {
        void onProgress(long uploaded, long total);
    }

    private static final MediaType OCTET = MediaType.parse("application/octet-stream");
    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");

    private final Context context;
    private final OkHttpClient http;
    private final String base;
    private final String auth;
    private volatile Call currentCall;

    public WebDavClient(Context context, String baseUrl, String user, String pass, boolean insecure) {
        this.context = context == null ? null : context.getApplicationContext();
        this.base = trim(baseUrl);
        String u = user == null ? "" : user.trim();
        this.auth = u.isEmpty() ? null : Credentials.basic(u, pass == null ? "" : pass);

        OkHttpClient.Builder builder = new OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .writeTimeout(60, TimeUnit.SECONDS)
                // 整个请求的上限，防止卡在半死不活的连接上
                .callTimeout(10, TimeUnit.MINUTES)
                .followRedirects(true);
        if (insecure) {
            trustAll(builder);
        }
        this.http = builder.build();
    }

    public String baseUrl() {
        return base;
    }

    /** 中止当前请求（用户点取消时用） */
    public void cancel() {
        Call call = currentCall;
        if (call != null) {
            call.cancel();
        }
    }

    private static String trim(String url) {
        String s = url == null ? "" : url.trim();
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private String urlOf(String path) {
        // base 就是这个目录本身，拼的时候带上尾部斜杠，
        // 否则有些服务器（坚果云、部分 NAS）会 307 跳到 /xxx/
        return path == null || path.isEmpty() ? base + "/" : base + "/" + path;
    }

    private Request.Builder request(String path) {
        Request.Builder builder = new Request.Builder().url(urlOf(path));
        if (auth != null) {
            builder.header("Authorization", auth);
        }
        return builder;
    }

    private Response execute(Request request) throws IOException {
        Call call = http.newCall(request);
        currentCall = call;
        long start = System.currentTimeMillis();
        try {
            Response response = call.execute();
            LogFile.write(context, request.method() + " " + request.url().encodedPath()
                    + " -> " + response.code() + " (" + (System.currentTimeMillis() - start) + "ms)");
            return response;
        } catch (IOException e) {
            LogFile.write(context, request.method() + " " + request.url().encodedPath()
                    + " -> " + e.getClass().getSimpleName() + ": " + e.getMessage());
            throw e;
        } finally {
            currentCall = null;
        }
    }

    /** 逐级在已有目录下建子目录，path 用 / 分隔。 */
    public void ensureCollection(String path) throws IOException {
        StringBuilder sb = new StringBuilder();
        for (String part : path.split("/")) {
            if (part.isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('/');
            }
            sb.append(part);
            mkcol(sb.toString());
        }
    }

    private void mkcol(String path) throws IOException {
        Request request = request(path)
                .method("MKCOL", RequestBody.create(OCTET, new byte[0]))
                .build();
        try (Response response = execute(request)) {
            int code = response.code();
            // 201 新建成功；200/204/405 表示已经有了
            if (code == 201 || code == 200 || code == 204 || code == 405) {
                return;
            }
            if (code >= 300 && code < 400) {
                // 服务器让补尾部斜杠（307），补上再来一次
                Request retry = request(path + "/")
                        .method("MKCOL", RequestBody.create(OCTET, new byte[0]))
                        .build();
                try (Response second = execute(retry)) {
                    int retryCode = second.code();
                    if (retryCode == 201 || retryCode == 200 || retryCode == 204
                            || retryCode == 405 || (retryCode >= 300 && retryCode < 400)) {
                        return;
                    }
                    throw new IOException("建目录失败 " + path + " -> " + retryCode
                            + " " + second.message());
                }
            }
            throw new IOException("建目录失败 " + path + " -> " + code + " " + response.message());
        }
    }

    public void put(String path, File file) throws IOException {
        put(path, file, null);
    }

    public void put(String path, File file, ProgressListener listener) throws IOException {
        RequestBody body = listener == null
                ? RequestBody.create(OCTET, file)
                : new ProgressBody(file, listener);
        Request request = request(path).put(body).build();
        try (Response response = execute(request)) {
            checkWritable(response, "上传 " + path);
        }
    }

    public void putText(String path, String text) throws IOException {
        Request request = request(path).put(RequestBody.create(JSON, text)).build();
        try (Response response = execute(request)) {
            checkWritable(response, "上传 " + path);
        }
    }

    private void checkWritable(Response response, String what) throws IOException {
        int code = response.code();
        if (code >= 200 && code < 300) {
            return;
        }
        String hint = "";
        if (code == 401) {
            hint = "（账号或密码不对）";
        } else if (code == 403) {
            hint = "（没有写权限）";
        } else if (code == 404 || code == 409) {
            hint = "（目录不存在，先在 WebDAV 服务端把这个目录建好）";
        }
        throw new IOException(what + " 失败 -> " + code + " " + response.message() + hint);
    }

    /** 读文本文件，404 返回 null。 */
    public String getText(String path) throws IOException {
        Request request = request(path).get().build();
        try (Response response = execute(request)) {
            if (response.code() == 404) {
                return null;
            }
            if (!response.isSuccessful()) {
                throw new IOException("读取 " + path + " 失败 -> " + response.code());
            }
            ResponseBody body = response.body();
            return body == null ? "" : body.string();
        }
    }

    public void get(String path, File target) throws IOException {
        Request request = request(path).get().build();
        try (Response response = execute(request)) {
            if (!response.isSuccessful()) {
                throw new IOException("下载 " + path + " 失败 -> " + response.code());
            }
            ResponseBody body = response.body();
            if (body == null) {
                throw new IOException("下载 " + path + " 为空");
            }
            File parent = target.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                throw new IOException("无法创建目录 " + parent);
            }
            try (InputStream in = body.byteStream();
                 FileOutputStream out = new FileOutputStream(target)) {
                byte[] buffer = new byte[64 * 1024];
                int len;
                while ((len = in.read(buffer)) != -1) {
                    out.write(buffer, 0, len);
                }
                out.flush();
            }
        }
    }

    public void delete(String path) throws IOException {
        Request request = request(path).delete().build();
        try (Response response = execute(request)) {
            int code = response.code();
            if (code >= 200 && code < 300 || code == 404) {
                return;
            }
            throw new IOException("删除 " + path + " 失败 -> " + code);
        }
    }

    /** 写一个小文件再删掉，验证地址、账号和写权限（目录需要预先存在）。 */
    public void test() throws IOException {
        String probe = "keepdata-probe.txt";
        putText(probe, "ok");
        delete(probe);
    }

    /** 带进度和取消的上传体 */
    private static final class ProgressBody extends RequestBody {
        private final File file;
        private final ProgressListener listener;

        ProgressBody(File file, ProgressListener listener) {
            this.file = file;
            this.listener = listener;
        }

        @Override
        public MediaType contentType() {
            return OCTET;
        }

        @Override
        public long contentLength() {
            return file.length();
        }

        @Override
        public void writeTo(BufferedSink sink) throws IOException {
            long total = file.length();
            long written = 0L;
            try (Source source = Okio.source(file)) {
                long read;
                while ((read = source.read(sink.buffer(), 64 * 1024)) != -1) {
                    sink.emitCompleteSegments();
                    written += read;
                    listener.onProgress(written, total);
                }
            }
            sink.flush();
        }
    }

    private static void trustAll(OkHttpClient.Builder builder) {
        try {
            TrustManager[] managers = new TrustManager[]{new X509TrustManager() {
                @Override
                public void checkClientTrusted(X509Certificate[] chain, String authType) {
                }

                @Override
                public void checkServerTrusted(X509Certificate[] chain, String authType) {
                }

                @Override
                public X509Certificate[] getAcceptedIssuers() {
                    return new X509Certificate[0];
                }
            }};
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, managers, new SecureRandom());
            builder.sslSocketFactory(context.getSocketFactory(), (X509TrustManager) managers[0]);
            builder.hostnameVerifier((hostname, session) -> true);
        } catch (Throwable ignored) {
        }
    }
}
