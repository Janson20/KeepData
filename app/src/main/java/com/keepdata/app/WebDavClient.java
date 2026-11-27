package com.keepdata.app;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import okhttp3.Credentials;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 够用就好的 WebDAV 客户端：MKCOL 建目录、PUT 上传、GET 下载、DELETE 删除。
 * baseUrl 是已经存在的目录（例如 https://dav.jianguoyun.com/dav/KeepData）。
 */
public class WebDavClient {

    private static final MediaType OCTET = MediaType.parse("application/octet-stream");
    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");

    private final OkHttpClient http;
    private final String base;
    private final String auth;

    public WebDavClient(String baseUrl, String user, String pass, boolean insecure) {
        this.base = trim(baseUrl);
        String u = user == null ? "" : user.trim();
        this.auth = u.isEmpty() ? null : Credentials.basic(u, pass == null ? "" : pass);

        OkHttpClient.Builder builder = new OkHttpClient.Builder()
                .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
                .writeTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
                .followRedirects(true);
        if (insecure) {
            trustAll(builder);
        }
        this.http = builder.build();
    }

    public String baseUrl() {
        return base;
    }

    private static String trim(String url) {
        String s = url == null ? "" : url.trim();
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private String urlOf(String path) {
        return path == null || path.isEmpty() ? base : base + "/" + path;
    }

    private Request.Builder request(String path) {
        Request.Builder builder = new Request.Builder().url(urlOf(path));
        if (auth != null) {
            builder.header("Authorization", auth);
        }
        return builder;
    }

    /** 建好配置里那个目录本身（已存在会返回 405，忽略）。 */
    public void ensureBase() throws IOException {
        mkcol("");
    }

    /** 逐级建目录，path 用 / 分隔。 */
    public void ensureCollection(String path) throws IOException {
        ensureBase();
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
        try (Response response = http.newCall(request).execute()) {
            int code = response.code();
            // 201 新建成功，200/405 表示已经有了
            if (code == 201 || code == 200 || code == 405) {
                return;
            }
            throw new IOException("建目录失败 " + path + " -> " + code + " " + response.message());
        }
    }

    public void put(String path, File file) throws IOException {
        Request request = request(path).put(RequestBody.create(OCTET, file)).build();
        try (Response response = http.newCall(request).execute()) {
            checkWritable(response, "上传 " + path);
        }
    }

    public void putText(String path, String text) throws IOException {
        Request request = request(path).put(RequestBody.create(JSON, text)).build();
        try (Response response = http.newCall(request).execute()) {
            checkWritable(response, "上传 " + path);
        }
    }

    private void checkWritable(Response response, String what) throws IOException {
        int code = response.code();
        if (code >= 200 && code < 300) {
            return;
        }
        throw new IOException(what + " 失败 -> " + code + " " + response.message()
                + (code == 401 ? "（账号或密码不对）" : ""));
    }

    /** 读文本文件，404 返回 null。 */
    public String getText(String path) throws IOException {
        Request request = request(path).get().build();
        try (Response response = http.newCall(request).execute()) {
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
        try (Response response = http.newCall(request).execute()) {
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
        try (Response response = http.newCall(request).execute()) {
            int code = response.code();
            if (code >= 200 && code < 300 || code == 404) {
                return;
            }
            throw new IOException("删除 " + path + " 失败 -> " + code);
        }
    }

    /** 写一个小文件再删掉，验证地址、账号和写权限。 */
    public void test() throws IOException {
        ensureBase();
        String probe = "keepdata-probe.txt";
        putText(probe, "ok");
        delete(probe);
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
