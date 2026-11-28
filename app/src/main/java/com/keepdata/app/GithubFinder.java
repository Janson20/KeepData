package com.keepdata.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 没有安装包备份时，去 GitHub 找对应项目，从最新 release 里拿 apk。
 *
 * 应用已经卸载了，只剩包名和当初记下的名称：读不到清单，也读不到签名证书，
 * 所以只能靠搜索打分（仓库名对得上、owner 和包名某段对得上、星标、release 里有 apk）。
 * 思路借了 Komi Store 的「外部应用匹配」，但这里没有后端也没有指纹库，纯本地算。
 *
 * 结果按包名缓存 24 小时 —— GitHub 未授权每小时只有 60 次请求，不能每次点都重搜。
 */
public final class GithubFinder {

    private static final String API = "https://api.github.com";
    private static final String PREF = "github";
    private static final long CACHE_TTL = 24L * 60 * 60 * 1000;
    /** 低于这个分连展示都不展示，免得推一堆不相干的仓库 */
    private static final double MIN_SCORE = 0.20;
    private static final int MAX_CANDIDATES = 5;
    /** 最多查几个仓库的 release：每个一次请求，省配额 */
    private static final int MAX_RELEASE_LOOKUPS = 6;

    public static final class Candidate {
        public String owner = "";
        public String repo = "";
        public String description = "";
        public String apkUrl = "";
        public String apkName = "";
        public long apkSize;
        public int stars;
        public double score;

        public String fullName() {
            return owner + "/" + repo;
        }

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("owner", owner);
                o.put("repo", repo);
                o.put("description", description);
                o.put("apkUrl", apkUrl);
                o.put("apkName", apkName);
                o.put("apkSize", apkSize);
                o.put("stars", stars);
                o.put("score", score);
            } catch (Throwable ignored) {
            }
            return o;
        }

        static Candidate from(JSONObject o) {
            Candidate c = new Candidate();
            c.owner = o.optString("owner", "");
            c.repo = o.optString("repo", "");
            c.description = o.optString("description", "");
            c.apkUrl = o.optString("apkUrl", "");
            c.apkName = o.optString("apkName", "");
            c.apkSize = o.optLong("apkSize", 0L);
            c.stars = o.optInt("stars", 0);
            c.score = o.optDouble("score", 0);
            return c;
        }
    }

    private GithubFinder() {
    }

    public static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static String token(Context context) {
        return prefs(context).getString("token", "");
    }

    /** 默认走这个加速前缀下 release 包；清空就是直连 github.com */
    public static final String DEFAULT_PROXY = "https://gh-proxy.com/";

    public static String proxy(Context context) {
        String value = prefs(context).getString("proxy", DEFAULT_PROXY);
        return value == null ? "" : value.trim();
    }

    /**
     * 给 release 下载地址套一层加速前缀：https://gh-proxy.com/https://github.com/...
     * 不是 GitHub 的、或者已经套过的原样返回。只影响下载，API 搜索还是直连。
     */
    public static String downloadUrl(Context context, String url) {
        if (url == null || url.isEmpty()) {
            return url;
        }
        String proxy = proxy(context);
        if (proxy.isEmpty() || url.startsWith(proxy)) {
            return url;
        }
        boolean github = url.startsWith("https://github.com/")
                || url.startsWith("http://github.com/")
                || url.startsWith("https://objects.githubusercontent.com/");
        if (!github) {
            return url;
        }
        return proxy.endsWith("/") ? proxy + url : proxy + "/" + url;
    }

    public static List<Candidate> find(Context context, String label, String pkg) throws IOException {
        final String key = "cache_" + (pkg == null || pkg.isEmpty() ? label : pkg);
        List<Candidate> cached = readCache(context, key);
        if (cached != null) {
            return cached;
        }

        OkHttpClient client = new OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .callTimeout(90, TimeUnit.SECONDS)
                .followRedirects(true)
                .build();

        List<Candidate> found = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        List<String> queries = new ArrayList<>();
        if (label != null && !label.trim().isEmpty()) {
            queries.add(label.trim());
        }
        String tail = tailSegment(pkg);
        if (tail != null && !queries.contains(tail)) {
            queries.add(tail);
        }
        for (String query : queries) {
            try {
                search(client, context, query, label, pkg, found, seen);
            } catch (IOException e) {
                if (found.isEmpty()) {
                    throw e;
                }
            }
        }

        Collections.sort(found, (a, b) -> Double.compare(b.score, a.score));
        List<Candidate> result = new ArrayList<>();
        int budget = Math.min(found.size(), MAX_RELEASE_LOOKUPS);
        for (int i = 0; i < budget && result.size() < MAX_CANDIDATES; i++) {
            Candidate candidate = found.get(i);
            if (!attachApk(client, context, candidate)) {
                continue;
            }
            if (candidate.score >= MIN_SCORE) {
                result.add(candidate);
            }
        }
        Collections.sort(result, (a, b) -> Double.compare(b.score, a.score));
        writeCache(context, key, result);
        return result;
    }

    private static void search(OkHttpClient client, Context context, String query,
                               String label, String pkg,
                               List<Candidate> out, Set<String> seen) throws IOException {
        String url = API + "/search/repositories?q="
                + URLEncoder.encode(query + " in:name,description", "UTF-8")
                + "&sort=stars&order=desc&per_page=10";
        String body = get(client, context, url);
        if (body == null) {
            return;
        }
        JSONObject root;
        try {
            root = new JSONObject(body);
        } catch (Throwable t) {
            return;
        }
        JSONArray items = root.optJSONArray("items");
        if (items == null) {
            return;
        }
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) {
                continue;
            }
            JSONObject ownerJson = item.optJSONObject("owner");
            String owner = ownerJson == null ? "" : ownerJson.optString("login", "");
            String repo = item.optString("name", "");
            if (owner.isEmpty() || repo.isEmpty()) {
                continue;
            }
            if (!seen.add((owner + "/" + repo).toLowerCase(Locale.US))) {
                continue;
            }
            Candidate candidate = new Candidate();
            candidate.owner = owner;
            candidate.repo = repo;
            candidate.description = item.optString("description", "");
            candidate.stars = item.optInt("stargazers_count", 0);
            candidate.score = score(label, pkg, repo, owner, candidate.stars,
                    candidate.description);
            out.add(candidate);
        }
    }

    /** 查最新 release，挑一个 apk 挂到候选上；没有 apk 就返回 false */
    private static boolean attachApk(OkHttpClient client, Context context, Candidate candidate) {
        try {
            String url = API + "/repos/" + candidate.owner + "/" + candidate.repo
                    + "/releases/latest";
            String body = get(client, context, url);
            if (body == null) {
                return false;
            }
            JSONArray assets = new JSONObject(body).optJSONArray("assets");
            if (assets == null) {
                return false;
            }
            JSONObject best = null;
            boolean bestUniversal = false;
            long bestSize = -1;
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.optJSONObject(i);
                if (asset == null) {
                    continue;
                }
                String name = asset.optString("name", "").toLowerCase(Locale.US);
                if (!name.endsWith(".apk")) {
                    continue;
                }
                boolean universal = name.contains("universal") || name.contains("noarch");
                long size = asset.optLong("size", 0L);
                // 通用包优先；否则挑最大的，多半是完整包而不是某个 ABI 的 split
                boolean better = best == null
                        || (universal && !bestUniversal)
                        || (universal == bestUniversal && size > bestSize);
                if (better) {
                    best = asset;
                    bestUniversal = universal;
                    bestSize = size;
                }
            }
            if (best == null) {
                return false;
            }
            String apkUrl = best.optString("browser_download_url", "");
            if (apkUrl.isEmpty()) {
                return false;
            }
            candidate.apkUrl = apkUrl;
            candidate.apkName = best.optString("name", "");
            candidate.apkSize = best.optLong("size", 0L);
            candidate.score += 0.10;
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static String get(OkHttpClient client, Context context, String url) throws IOException {
        Request.Builder builder = new Request.Builder()
                .url(url)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "KeepData");
        String token = token(context);
        if (token != null && !token.trim().isEmpty()) {
            builder.header("Authorization", "Bearer " + token.trim());
        }
        Request request = builder.build();
        try (Response response = client.newCall(request).execute()) {
            int code = response.code();
            if (code == 404) {
                return null;
            }
            if (code == 403 || code == 429) {
                throw new IOException("GitHub 拒绝了请求：可能超了每小时 60 次的限制，"
                        + "过一会儿再试，或者在设置里填个令牌");
            }
            if (!response.isSuccessful()) {
                throw new IOException("GitHub 返回 " + code);
            }
            return response.body() == null ? null : response.body().string();
        }
    }

    /** 包名里能带出 owner 线索的那一段：com.octocat.foo 里的 foo */
    private static String tailSegment(String pkg) {
        if (pkg == null || pkg.isEmpty()) {
            return null;
        }
        String[] parts = pkg.split("\\.");
        if (parts.length < 2) {
            return null;
        }
        String last = parts[parts.length - 1];
        return last.length() >= 4 ? last : null;
    }

    private static double score(String label, String pkg, String repo, String owner,
                                int stars, String description) {
        double s = 0;
        String l = normalize(label);
        String r = normalize(repo);
        if (!l.isEmpty() && !r.isEmpty()) {
            if (r.equals(l)) {
                s += 0.40;
            } else if (r.contains(l)) {
                s += 0.25;
            } else if (l.contains(r) && r.length() >= 3) {
                s += 0.15;
            }
        }
        if (owner != null && pkg != null) {
            String o = normalize(owner);
            if (o.length() >= 3) {
                for (String part : normalize(pkg).split("\\s+")) {
                    if (o.equals(part)) {
                        s += 0.20;
                        break;
                    }
                }
            }
        }
        if (stars >= 1000) {
            s += 0.15;
        } else if (stars >= 100) {
            s += 0.10;
        } else if (stars >= 10) {
            s += 0.05;
        }
        String d = description == null ? "" : description.toLowerCase(Locale.US);
        if (d.contains("android") || d.contains("apk")) {
            s += 0.05;
        }
        return s;
    }

    private static String normalize(String text) {
        if (text == null) {
            return "";
        }
        return text.toLowerCase(Locale.US).replaceAll("[^a-z0-9]+", " ").trim();
    }

    private static List<Candidate> readCache(Context context, String key) {
        String raw = prefs(context).getString(key, null);
        if (raw == null) {
            return null;
        }
        try {
            JSONObject root = new JSONObject(raw);
            // 搜到了缓存一天；没搜到只缓存十分钟，免得加了令牌还是“找不到”
            long ttl = root.optBoolean("empty", false) ? 10L * 60 * 1000 : CACHE_TTL;
            if (System.currentTimeMillis() - root.optLong("at", 0L) > ttl) {
                return null;
            }
            JSONArray array = root.optJSONArray("items");
            List<Candidate> out = new ArrayList<>();
            if (array != null) {
                for (int i = 0; i < array.length(); i++) {
                    JSONObject o = array.optJSONObject(i);
                    if (o != null) {
                        out.add(Candidate.from(o));
                    }
                }
            }
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void writeCache(Context context, String key, List<Candidate> items) {
        try {
            JSONObject root = new JSONObject();
            root.put("at", System.currentTimeMillis());
            root.put("empty", items.isEmpty());
            JSONArray array = new JSONArray();
            for (Candidate item : items) {
                array.put(item.toJson());
            }
            root.put("items", array);
            prefs(context).edit().putString(key, root.toString()).apply();
        } catch (Throwable ignored) {
        }
    }
}
