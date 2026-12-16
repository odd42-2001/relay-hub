package com.April.relayhub;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.Map;
import java.util.LinkedHashMap;

/** 网络请求 + 各中转站数据适配。 */
public class Net {

    /** 用户设置的 1 USD 折合多少 CNY：接口只提供另一种币种时按此折算并标注。 */
    public static double cnyPerUsd = 7.2;

    public static final String UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/124.0 Mobile Safari/537.36 RelayHub/1.0";

    /** HTTP 响应。 */
    public static class Resp {
        public int code = 0;
        public String body = "";
        public String err = null;
        public long ms = 0;
        public String url = "";
        private boolean retryable;
        // Transport-local shape metadata, set only after a successful /api/user/self response.
        public Snap.AccountAuth accountAuth = Snap.AccountAuth.NONE;

        public JSONObject json() {
            if (body == null || body.isEmpty()) return null;
            try {
                return new JSONObject(body);
            } catch (Exception e) {
                return null;
            }
        }

        public boolean isJson() {
            return json() != null;
        }

        public String snippet(int n) {
            if (body == null) return "";
            String s = body.replaceAll("\\s+", " ").trim();
            return s.length() <= n ? s : s.substring(0, n) + "…";
        }
    }

    // One monotonic budget is shared by discovery, retries and any account log pages.
    private static final int REFRESH_MS = 14000, CONNECT_MS = 3500, READ_MS = 5000;
    private static final ThreadLocal<Budget> BUDGET = new ThreadLocal<>();
    private static final class Budget {
        final long until;
        Budget(long ms) { until = System.nanoTime() + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(ms); }
        int left() { return (int) Math.max(0, Math.min(Integer.MAX_VALUE,
                java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(until - System.nanoTime()))); }
    }
    private static boolean stopped() {
        Budget b = BUDGET.get();
        return Thread.currentThread().isInterrupted() || (b != null && b.left() <= 0);
    }
    // Bounded daemon workers keep caller cancellation/deadlines effective even during DNS or a
    // transport which ignores socket timeouts. No queued requests can outlive a changed key.
    private static java.util.concurrent.ThreadPoolExecutor workers(int count) {
        return new java.util.concurrent.ThreadPoolExecutor(0, count, 30L,
                java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.SynchronousQueue<Runnable>(),
                task -> { Thread t = new Thread(task, "RelayHub-http"); t.setDaemon(true); return t; });
    }
    private static final java.util.concurrent.ThreadPoolExecutor HTTP = workers(8), ABORT = workers(2);
    private static Resp transportError(String error) { Resp r = new Resp(); r.err = error; return r; }
    private static final class HttpCall implements java.util.concurrent.Callable<Resp> {
        final String url;
        final List<String[]> headers;
        final int left;
        volatile HttpURLConnection connection;
        volatile boolean cancelled;
        HttpCall(String url, List<String[]> headers, int left) {
            this.url = url; this.headers = headers; this.left = left;
        }
        void abort() {
            cancelled = true;
            // disconnect() can itself block on some vendors: never do it on the awaiting caller.
            try { ABORT.execute(() -> { HttpURLConnection c = connection; if (c != null) c.disconnect(); }); }
            catch (java.util.concurrent.RejectedExecutionException ignored) { /* worker also closes in finally */ }
        }
        @Override public Resp call() {
            Resp r = new Resp();
            String current = url;
            for (int redirects = 0; redirects <= 3; redirects++) {
                HttpURLConnection c = null;
                try {
                    if (cancelled || Thread.currentThread().isInterrupted()) return transportError("请求已取消");
                    URL u = new URL(current);
                    if (!("http".equals(u.getProtocol()) || "https".equals(u.getProtocol()))
                            || u.getUserInfo() != null) return transportError("接口地址不安全或不受支持");
                    c = (HttpURLConnection) u.openConnection(); connection = c;
                    if (cancelled) return transportError("请求已取消");
                    c.setConnectTimeout(Math.min(CONNECT_MS, left));
                    c.setReadTimeout(Math.min(READ_MS, left));
                    c.setRequestMethod("GET"); c.setInstanceFollowRedirects(false);
                    c.setRequestProperty("User-Agent", UA);
                    c.setRequestProperty("Accept", "application/json, text/plain, */*");
                    c.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8");
                    if (headers != null) for (String[] h : headers) {
                        if (h != null && h.length == 2 && h[0] != null && h[1] != null && !h[1].isEmpty())
                            c.setRequestProperty(h[0], h[1]);
                    }
                    r.code = c.getResponseCode();
                    r.url = u.getProtocol() + "://" + u.getAuthority() + u.getPath(); // no log query/key
                    if (r.code == 301 || r.code == 302 || r.code == 303 || r.code == 307 || r.code == 308) {
                        String location = c.getHeaderField("Location");
                        if (location == null || redirects == 3) { r.err = "接口重定向不可用"; return r; }
                        URL next = new URL(u, location);
                        // An untrusted redirect never receives Authorization/Cookie or downgrades HTTPS.
                        if (!u.getProtocol().equals(next.getProtocol()) || !u.getHost().equalsIgnoreCase(next.getHost())
                                || u.getPort() != next.getPort() || next.getUserInfo() != null) {
                            r.err = "已阻止跨来源或协议降级重定向"; return r;
                        }
                        current = next.toString(); continue;
                    }
                    try (InputStream in = r.code >= 400 ? c.getErrorStream() : c.getInputStream()) {
                        r.body = read(in);
                    }
                    r.retryable = r.code == 408 || r.code == 502 || r.code == 503 || r.code == 504;
                    return r;
                } catch (Exception e) {
                    // Never propagate exception messages: URLs, headers or response text may contain secrets.
                    if (cancelled || Thread.currentThread().isInterrupted()) r.err = "请求已取消";
                    else if (e instanceof javax.net.ssl.SSLException) r.err = "证书校验或 TLS 连接失败";
                    else if (e instanceof java.net.UnknownHostException) r.err = "域名解析失败，检查地址或网络";
                    else if (e instanceof java.net.SocketTimeoutException) r.err = "请求超时";
                    else if (e instanceof java.net.ConnectException) r.err = "连接失败或被拒绝";
                    else r.err = "网络读取失败";
                    r.retryable = e instanceof java.io.IOException && !(e instanceof javax.net.ssl.SSLException)
                            && !cancelled && !Thread.currentThread().isInterrupted()
                            && r.code != 401 && r.code != 403 && r.code != 429;
                    return r;
                } finally { if (c != null) c.disconnect(); connection = null; }
            }
            return r;
        }
    }
    public static Resp get(String url, List<String[]> headers, int timeoutMs) {
        long started = System.nanoTime();
        Budget budget = BUDGET.get();
        if (budget == null) budget = new Budget(Math.min(REFRESH_MS, Math.max(1, timeoutMs)));
        Resp result = transportError("请求超时（总时限）");
        for (int attempt = 0; attempt < 2; attempt++) {
            if (Thread.currentThread().isInterrupted()) { result = transportError("请求已取消"); break; }
            int left = budget.left();
            if (left <= 0) break;
            HttpCall call = new HttpCall(url, headers, left);
            java.util.concurrent.Future<Resp> future;
            try { future = HTTP.submit(call); }
            catch (java.util.concurrent.RejectedExecutionException busy) {
                result = transportError("网络请求繁忙，请稍后重试"); break;
            }
            try { result = future.get(left, java.util.concurrent.TimeUnit.MILLISECONDS); }
            catch (InterruptedException interrupted) {
                future.cancel(true); call.abort(); Thread.currentThread().interrupt();
                result = transportError("请求已取消"); break;
            } catch (java.util.concurrent.TimeoutException timeout) {
                future.cancel(true); call.abort(); result = transportError("请求超时（总时限）"); break;
            } catch (java.util.concurrent.ExecutionException failed) {
                result = transportError("网络请求失败"); break;
            }
            if (!result.retryable || attempt == 1 || budget.left() <= 0) break;
        }
        result.ms = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        return result;
    }
    private static String read(InputStream in) throws java.io.IOException {
        if (in == null) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int n;
        while ((n = in.read(buffer)) != -1) {
            if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
            if (out.size() + n > 4 * 1024 * 1024) throw new java.io.IOException();
            out.write(buffer, 0, n);
        }
        return new String(out.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
    }

    private static List<String[]> h(String... kv) {
        List<String[]> l = new ArrayList<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            if (kv[i + 1] != null && !kv[i + 1].isEmpty()) l.add(new String[]{kv[i], kv[i + 1]});
        }
        return l;
    }

    // ------------------------------------------------------------------ 抓取

    private enum Route {
        USAGE, USAGE_DATE, BALANCE, BALANCE_V1, CREDITS, BILLING, MODELS,
        SELF_COOKIE, SELF_BEARER_USER, SELF_BEARER, SELF_RAW, SELF_TOKEN_COOKIE
    }
    // Hints contain route enums only; no credentials, responses, amounts, model lists or auth results.
    private static final Map<String, Route> ROUTES = new LinkedHashMap<String, Route>(16, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Route> e) { return size() > 64; }
    };
    private static final Map<Snap, String> SNAP_CONFIG = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<Snap, String>());
    private static String fingerprint(String... fields) {
        try {
            java.security.MessageDigest d = java.security.MessageDigest.getInstance("SHA-256");
            d.update(LOG_CACHE_SALT);
            for (String field : fields) {
                byte[] bytes = (field == null ? "" : field).getBytes(java.nio.charset.StandardCharsets.UTF_8);
                d.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.length).array()); d.update(bytes);
            }
            StringBuilder out = new StringBuilder();
            for (byte v : d.digest()) out.append(String.format(Locale.US, "%02x", v & 255));
            return out.toString();
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException("SHA-256 unavailable"); }
    }
    private static String configuration(Site s, String base) {
        return fingerprint(s.id, s.name, base, s.type, s.apiKey, s.accessToken, s.cookie, s.userId,
                s.currency, Double.toString(s.quotaPerUnit));
    }
    private static String routeKey(Site s, String base) {
        // Account auth shapes belong to this site's current account credentials, not the host.
        // API-key-only endpoint hints survive key rotation, but every request authenticates anew.
        return fingerprint(s.id, base, s.type, s.accessToken, s.cookie, s.userId);
    }
    private static Snap.AccountAuth auth(Route route) {
        switch (route) {
            case SELF_COOKIE: return Snap.AccountAuth.COOKIE;
            case SELF_BEARER_USER: return Snap.AccountAuth.TOKEN_BEARER_USER;
            case SELF_BEARER: return Snap.AccountAuth.TOKEN_BEARER;
            case SELF_RAW: return Snap.AccountAuth.TOKEN_RAW;
            case SELF_TOKEN_COOKIE: return Snap.AccountAuth.TOKEN_COOKIE;
            default: return Snap.AccountAuth.NONE;
        }
    }
    private static Route previousRoute(Snap prev) {
        if (prev == null || !prev.ok) return null;
        String src = prev.source == null ? "" : prev.source;
        if (src.contains("/api/user/self")) {
            for (Route route : Route.values()) if (auth(route) != Snap.AccountAuth.NONE && auth(route) == prev.accountAuth) return route;
        }
        if (src.contains("/v1/usage")) return Route.USAGE;
        if (src.contains("/user/balance")) return Route.BALANCE;
        if (src.contains("credits")) return Route.CREDITS;
        if (src.contains("/v1/dashboard")) return Route.BILLING;
        if (src.contains("/v1/models")) return Route.MODELS;
        return null;
    }
    private static boolean credentialFor(Site s, Route route) {
        Snap.AccountAuth a = auth(route);
        return a == Snap.AccountAuth.COOKIE ? !s.cookie.isEmpty()
                : a != Snap.AccountAuth.NONE ? !s.accessToken.isEmpty() : !s.apiKey.isEmpty();
    }
    private static String failure(Resp response) {
        if (response.code == 401 || response.code == 403) return "当前 Key / 凭据被拒绝（HTTP " + response.code + "），请检查有效性或权限";
        if (response.code == 429) return "请求被限流（HTTP 429），请稍后重试";
        if (response.err != null) return response.err;
        if (response.code == 408 || response.code == 504) return "请求超时（HTTP " + response.code + "）";
        if (response.code == 502 || response.code == 503) return "上游暂时不可用（HTTP " + response.code + "）";
        if (response.code == 404 || response.code == 405 || response.code == 501) return "接口不支持（HTTP " + response.code + "）";
        JSONObject j = response.json();
        JSONObject e = j == null ? null : j.optJSONObject("error");
        String code = e != null ? e.optString("code", "") : (j == null ? "" : j.optString("code", ""));
        String message = e != null ? e.optString("message", "")
                : (j == null ? "" : j.optString("message", j.optString("msg", "")));
        String signal = (code + " " + message).toLowerCase(Locale.ROOT);
        if (signal.contains("unsupported_endpoint") || signal.contains("not_supported")
                || signal.contains("unsupported") || signal.contains("not_found")
                || signal.contains("method_not_allowed") || signal.contains("endpoint_not_found")
                || signal.contains("endpoint not found") || signal.contains("not implemented")
                || signal.contains("接口不存在") || signal.contains("接口不支持"))
            return "接口不支持（站点未开放此接口）";
        if (signal.contains("invalid_api_key") || signal.contains("unauthorized") || signal.contains("forbidden")
                || signal.contains("invalid api key") || signal.contains("api key invalid")
                || signal.contains("凭据无效") || signal.contains("认证失败") || signal.contains("鉴权失败"))
            return "当前 Key / 凭据被拒绝（认证未通过）";
        if (response.code >= 200 && response.code < 300) return "接口不支持（响应格式未识别）";
        return "接口请求失败（HTTP " + response.code + "）";
    }
    private static void core(Resp response, Snap r, StringBuilder raw, String label) {
        r.httpCode = response.code; r.error = failure(response);
        diagnostic(raw, label, response);
    }
    private static void diagnostic(StringBuilder raw, String label, Resp response) {
        raw.append('[').append(label).append("] HTTP ").append(response.code);
        if (response.err != null) raw.append(' ').append(response.err);
        raw.append('\n'); // No raw response body, URL query, account token or key in diagnostics.
    }
    private static boolean unsupported(Snap r) {
        return r.error != null && r.error.startsWith("接口不支持");
    }
    private static boolean execute(Route route, String base, Site s, Snap r, StringBuilder raw) {
        if (stopped() || !credentialFor(s, route)) return false;
        Snap.AccountAuth a = auth(route);
        if (a != Snap.AccountAuth.NONE) {
            Resp u = get(base + "/api/user/self", accountHeaders(s, a), 10000);
            u.accountAuth = a; core(u, r, raw, "self");
            return applySelf(u, s, r);
        }
        switch (route) {
            case USAGE: return usageApi(base, s, r, raw, false);
            case USAGE_DATE: return usageApi(base, s, r, raw, true);
            case BALANCE: return deepseekBalance(base, s, r, raw, false);
            case BALANCE_V1: return deepseekBalance(base, s, r, raw, true);
            case BILLING: return billing(base, s, r, raw);
            case CREDITS: {
                Resp c = get(base + "/api/v1/credits", h("Authorization", "Bearer " + s.apiKey), 10000);
                core(c, r, raw, "credits");
                JSONObject j = c.code == 200 ? c.json() : null;
                JSONObject d = j == null ? null : j.optJSONObject("data");
                double total = d == null ? Double.NaN : d.optDouble("total_credits", Double.NaN);
                if (!Snap.isNum(total)) return false;
                double used = d.optDouble("total_usage", Double.NaN);
                r.total = total; r.used = used; r.balance = Snap.isNum(used) ? total - used : Double.NaN;
                r.source = "OpenRouter credits"; return true;
            }
            case MODELS: {
                Resp m = get(base + "/v1/models", h("Authorization", "Bearer " + s.apiKey), 10000);
                core(m, r, raw, "models");
                JSONObject j = m.code == 200 ? m.json() : null;
                JSONArray data = j == null ? null : j.optJSONArray("data");
                if (data == null) return false;
                r.modelCount = data.length(); r.models = new ArrayList<>();
                for (int i = 0; i < data.length() && i < 400; i++) {
                    JSONObject model = data.optJSONObject(i);
                    if (model != null && !model.optString("id", "").isEmpty()) r.models.add(model.optString("id"));
                }
                r.source = "模型接口 /v1/models";
                if (r.platform.isEmpty()) r.platform = "OpenAI 兼容";
                return true;
            }
            default: return false;
        }
    }
    private static boolean attempt(Route route, String base, Site s, Snap r, StringBuilder raw,
                                   java.util.Set<Route> tried) {
        if (tried.contains(route) || !credentialFor(s, route) || stopped()) return false;
        tried.add(route);
        if (!execute(route, base, s, r, raw)) return false;
        if (r.platform.isEmpty()) {
            if (route == Route.CREDITS) r.platform = "OpenRouter";
            else if (auth(route) != Snap.AccountAuth.NONE) r.platform = "New API 系";
            else if (route == Route.USAGE || route == Route.USAGE_DATE
                    || route == Route.BILLING || route == Route.MODELS) r.platform = "OpenAI 兼容";
        }
        synchronized (ROUTES) { ROUTES.put(routeKey(s, base), route); }
        r.error = null;
        return true;
    }
    private static boolean discover(String base, Site s, Snap r, StringBuilder raw, java.util.Set<Route> tried) {
        // Account auth variants are tried only during discovery, never after a known-route failure.
        boolean accountTried = false;
        for (Route route : new Route[]{Route.SELF_COOKIE, Route.SELF_BEARER_USER, Route.SELF_BEARER, Route.SELF_RAW, Route.SELF_TOKEN_COOKIE}) {
            if (!credentialFor(s, route) || tried.contains(route)) continue;
            accountTried = true;
            if (attempt(route, base, s, r, raw, tried)) return true;
            if (stopped() || (!unsupported(r) && r.httpCode != 401 && r.httpCode != 403)) return false;
        }
        if (accountTried && !unsupported(r)) return false;
        if (s.apiKey.isEmpty()) return false;
        // Generic API-only gateways commonly implement usage, not a website/status backend.
        // An explicitly selected New API site instead discovers its admin billing route first.
        boolean usageFirst = !"newapi".equals(s.type);
        if (usageFirst) for (Route route : new Route[]{Route.USAGE, Route.USAGE_DATE}) {
            if (tried.contains(route)) continue;
            if (attempt(route, base, s, r, raw, tried)) return true;
            if (stopped() || !unsupported(r)) return false;
        }
        if (stopped()) return false;
        Resp st = get(base + "/api/status", h(), 10000);
        diagnostic(raw, "status (非认证)", st);
        if (st.code == 0 && st.err != null) { r.error = st.err; return false; }
        JSONObject sj = st.code == 200 ? st.json() : null;
        JSONObject sd = sj == null ? null : sj.optJSONObject("data");
        if (sd != null) {
            r.platform = "New API 系"; r.version = sd.optString("version", "");
            r.siteName = firstNonEmpty(sd.optString("system_name"), sd.optString("site_name"));
        }
        boolean models = false;
        if (!tried.contains(Route.MODELS)) {
            models = attempt(Route.MODELS, base, s, r, raw, tried);
            if (!models && (!unsupported(r) || stopped())) return false;
        }
        for (Route route : new Route[]{Route.BILLING, Route.BALANCE, Route.BALANCE_V1}) {
            if (tried.contains(route)) continue;
            if (attempt(route, base, s, r, raw, tried)) return true;
            if (!unsupported(r) || stopped()) return false;
        }
        if (models) {
            r.source = "模型接口 /v1/models"; r.httpCode = 200; r.error = null;
            r.facts.add(new String[]{"额度接口", "站点未提供余额查询"});
            return true;
        }
        if (!usageFirst && !stopped()) for (Route route : new Route[]{Route.USAGE, Route.USAGE_DATE}) {
            if (tried.contains(route)) continue;
            if (attempt(route, base, s, r, raw, tried)) return true;
            if (stopped() || !unsupported(r)) return false;
        }
        return false;
    }
    /** 可用模型缓存：base|keyHash -> {时间戳, List<String>}，10 分钟内复用 */
    private static final java.util.Map<String, Object[]> MODEL_CACHE = new java.util.HashMap<>();

    /**
     * 用这个站点自己的 Key 读 /v1/models。
     * 只服务详情页展示，不参与余额刷新，也不影响卡片上的延迟数字；失败返回 null 且不缓存。
     */
    @SuppressWarnings("unchecked")
    public static java.util.List<String> fetchModels(Site s) {
        String base = s.base();
        if (base.isEmpty() || s.apiKey.isEmpty()) return null;
        String key = base + "|" + s.apiKey.hashCode();
        long now = System.currentTimeMillis();
        synchronized (MODEL_CACHE) {
            Object[] e = MODEL_CACHE.get(key);
            if (e != null && now - ((Long) e[0]) < 600_000L) {
                return new ArrayList<>((java.util.List<String>) e[1]);
            }
        }
        Resp m = get(base + "/v1/models", h("Authorization", "Bearer " + s.apiKey), 10000);
        JSONObject j = m.code == 200 ? m.json() : null;
        JSONArray data = j == null ? null : j.optJSONArray("data");
        if (data == null) return null;
        java.util.List<String> out = new ArrayList<>();
        for (int i = 0; i < data.length() && i < 400; i++) {
            JSONObject o = data.optJSONObject(i);
            String id = o == null ? "" : o.optString("id", "");
            if (!id.isEmpty()) out.add(id);
        }
        if (out.isEmpty()) return null;
        synchronized (MODEL_CACHE) { MODEL_CACHE.put(key, new Object[]{now, out}); }
        return new ArrayList<>(out);
    }

    /** 后台预取：主界面一加载就把各站模型清单拉好，详情页第一次打开就有内容。 */
    public static void prefetchModels(final Site s) {
        if (s == null || s.apiKey.isEmpty() || s.base().isEmpty()) return;
        MODEL_PREFETCH.execute(new Runnable() {
            @Override
            public void run() {
                try { fetchModels(s.copy()); } catch (Throwable ignored) { }
            }
        });
    }

    /** 同步读内存缓存，未命中或过期返回 null（详情页构造时用来避免首帧空一块）。 */
    @SuppressWarnings("unchecked")
    public static java.util.List<String> cachedModels(Site s) {
        String base = s.base();
        if (base.isEmpty() || s.apiKey.isEmpty()) return null;
        synchronized (MODEL_CACHE) {
            Object[] e = MODEL_CACHE.get(base + "|" + s.apiKey.hashCode());
            if (e == null || System.currentTimeMillis() - ((Long) e[0]) >= 600_000L) return null;
            return new ArrayList<>((java.util.List<String>) e[1]);
        }
    }

    private static final java.util.concurrent.ExecutorService MODEL_PREFETCH =
            Executors.newSingleThreadExecutor(new java.util.concurrent.ThreadFactory() {
                @Override public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "RelayHub-models");
                    t.setDaemon(true);
                    return t;
                }
            });

    /** Full refresh also benefits from non-sensitive route hints; it always authenticates this key. */
    public static Snap fetch(Site s) { return runRefresh(s, null); }

    /** Unknown fast paths discover once; auth/rate/network failures NEVER trigger a full probe. */
    public static Snap fetchFast(Site s, Snap prev) { return runRefresh(s, prev); }

    private static Snap runRefresh(Site s, Snap prev) {
        long started = System.nanoTime();
        Budget prior = BUDGET.get();
        if (prior == null) BUDGET.set(new Budget(REFRESH_MS));
        try {
            Snap result = refresh(s, prev);
            if (result.ok && result.source.contains("/api/user/self")) loadLogs(s, result, 100);
            result.latencyMs = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
            return result;
        } finally {
            if (prior == null) BUDGET.remove(); else BUDGET.set(prior);
        }
    }

    private static Snap refresh(Site s, Snap prev) {
        Snap r = new Snap(); r.siteId = s.id; r.ts = r.requestDay.now;
        r.currency = "CNY".equals(s.currency) ? "¥" : "$";
        String base = s.base(); // Never reuse an implicit HTTP downgrade or another config's baseUsed.
        if (base.isEmpty()) { r.error = "未填写接口地址"; return r; }
        if (!s.hasCredential()) { r.error = "缺少 API Key / 账户凭据"; return r; }
        StringBuilder raw = new StringBuilder();
        String config = configuration(s, base), hintKey = routeKey(s, base);
        java.util.Set<Route> tried = new java.util.HashSet<>();
        try {
            if (prev != null && config.equals(SNAP_CONFIG.get(prev))) {
                r.platform = prev.platform; r.version = prev.version;
                r.modelCount = prev.modelCount; r.models = new ArrayList<>(prev.models);
            }
            Route route;
            synchronized (ROUTES) { route = ROUTES.get(hintKey); }
            if (route == null) {
                Route previous = previousRoute(prev);
                // A caller-supplied old account snapshot must not revive its old auth shape.
                if (previous != null && (auth(previous) == Snap.AccountAuth.NONE
                        || config.equals(SNAP_CONFIG.get(prev)))) route = previous;
            }
            String host;
            try { host = new URL(base).getHost().toLowerCase(Locale.ROOT); }
            catch (Exception invalid) { r.error = "接口地址无效"; return r; }
            if (host.equals("api.deepseek.com") || host.equals("deepseek.com")) {
                route = Route.BALANCE; r.platform = "DeepSeek 官方";
            } else if ("openrouter".equals(s.type) || host.equals("openrouter.ai")) {
                route = Route.CREDITS; r.platform = "OpenRouter";
            }
            if (route != null && !credentialFor(s, route)) route = null;
            boolean got = route != null && attempt(route, base, s, r, raw, tried);
            if (!got && (route == null || unsupported(r)) && !stopped()) {
                if (route != null) synchronized (ROUTES) { ROUTES.remove(hintKey); }
                got = discover(base, s, r, raw, tried);
            }
            r.ok = got;
            if (got) { r.error = null; SNAP_CONFIG.put(r, config); }
            else if (Thread.currentThread().isInterrupted()) r.error = "请求已取消";
            else if (stopped()) r.error = "请求超时（刷新总时限）";
            else if (r.error == null) r.error = "接口不支持或未返回有效数据";
            r.expireDay(DailyTime.capture());
            return r;
        } finally {
            r.raw = raw.toString();
        }
    }

    private static String firstNonEmpty(String a, String b) {
        return (a != null && !a.isEmpty()) ? a : (b == null ? "" : b);
    }

    private static boolean okSelf(Resp r) {
        if (r == null || r.code != 200) return false;
        JSONObject j = r.json();
        if (j == null) return false;
        if (!j.optBoolean("success", true)) return false;
        return j.optJSONObject("data") != null;
    }

    private static boolean applySelf(Resp u, Site s, Snap r) {
        if (!okSelf(u)) return false;
        JSONObject d = u.json().optJSONObject("data");
        if (d == null) return false;
        double unit = s.quotaPerUnit > 0 ? s.quotaPerUnit : 500000.0;
        boolean any = false;
        if (d.has("quota")) {
            double q = d.optDouble("quota", Double.NaN);
            if (Snap.isNum(q)) {
                r.balance = q / unit;
                any = true;
            }
        }
        if (d.has("used_quota")) {
            double uq = d.optDouble("used_quota", Double.NaN);
            if (Snap.isNum(uq)) {
                r.used = uq / unit;
                any = true;
            }
        }
        if (d.has("request_count")) r.requestCount = d.optLong("request_count", -1);
        if (r.balance >= 0 && r.used >= 0) r.total = r.balance + r.used;
        String user = firstNonEmpty(d.optString("display_name"), d.optString("username"));
        if (!user.isEmpty()) r.facts.add(new String[]{"账号", user});
        String group = d.optString("group", "");
        if (!group.isEmpty()) r.facts.add(new String[]{"分组", group});
        if (d.has("aff_quota")) {
            double aq = d.optDouble("aff_quota", 0) / unit;
            if (aq > 0) r.facts.add(new String[]{"邀请返利", U.money(aq)});
        }
        if (any) {
            r.source = "用户接口 /api/user/self";
            r.accountAuth = u.accountAuth;
            return true;
        }
        return false;
    }

    private static boolean billing(String base, Site s, Snap r, StringBuilder raw) {
        Resp sub = get(base + "/v1/dashboard/billing/subscription",
                h("Authorization", "Bearer " + s.apiKey), 10000);
        core(sub, r, raw, "billing/sub");
        JSONObject sj = sub.code == 200 ? sub.json() : null;
        if (sj == null) return false;
        double hard = sj.optDouble("hard_limit_usd", Double.NaN);
        if (!Snap.isNum(hard)) hard = sj.optDouble("system_hard_limit_usd", Double.NaN);

        DailyTime.Window query = DailyTime.capture().inZone("UTC");
        String start = query.offsetDate(-99);
        String end = query.offsetDate(1); // legacy billing end_date is exclusive
        Resp use = get(base + "/v1/dashboard/billing/usage?start_date=" + start
                        + "&end_date=" + end,
                h("Authorization", "Bearer " + s.apiKey), 10000);
        core(use, r, raw, "billing/usage");
        if (use.code != 200 && !unsupported(r)) return false;
        JSONObject uj = use.json();
        double usedUsd = Double.NaN;
        if (use.code == 200 && uj != null && uj.has("total_usage")) {
            double cents = uj.optDouble("total_usage", Double.NaN);
            if (Snap.isNum(cents) && cents >= 0) usedUsd = cents / 100.0;
        }
        // A 100-day query is neither lifetime usage nor sufficient to derive an account balance.
        r.rangeUsed = usedUsd;
        r.rangeLabel = start + " 至 " + end + "（UTC，结束不含）";
        if (Snap.isNum(hard)) r.total = hard;
        if (Snap.isNum(hard) || Snap.isNum(usedUsd)) {
            r.httpCode = 200;
            r.source = "计费接口 /v1/dashboard（区间用量，非累计）";
            return true;
        }
        return false;
    }

    /** 官方 DeepSeek：/user/balance 返回账户余额（CNY 或 USD）。 */
    private static boolean deepseekBalance(String base, Site s, Snap r, StringBuilder raw, boolean v1) {
        Resp b = get(base + (v1 ? "/v1/user/balance" : "/user/balance"), h("Authorization", "Bearer " + s.apiKey), 10000);
        core(b, r, raw, "balance");
        JSONObject j = b.code == 200 ? b.json() : null;
        if (j == null) return false;
        JSONArray infos = j.optJSONArray("balance_infos");
        if (infos == null || infos.length() == 0) return false;

        // 站点的「计费币种」优先：接口同时给出 USD 与 CNY 时按用户选择取值，绝不强行换成另一种。
        String want = "CNY".equalsIgnoreCase(s.currency) ? "CNY" : "USD";
        JSONObject pick = null, fallback = null;
        for (int i = 0; i < infos.length(); i++) {
            JSONObject o = infos.optJSONObject(i);
            if (o == null) continue;
            if (fallback == null) fallback = o;
            if (want.equalsIgnoreCase(o.optString("currency"))) { pick = o; break; }
        }
        if (pick == null) pick = fallback;
        if (pick == null) return false;

        StringBuilder seen = new StringBuilder();
        for (int i = 0; i < infos.length(); i++) {
            JSONObject o = infos.optJSONObject(i);
            if (o != null) seen.append(o.optString("currency")).append(',');
        }
        android.util.Log.i("RelayHub", "deepseek want=" + want + " seen=" + seen
                + " picked=" + pick.optString("currency"));

        boolean cny = "CNY".equalsIgnoreCase(pick.optString("currency"));
        double total = num(pick.optString("total_balance", ""));
        if (!Snap.isNum(total)) return false;
        double topped = num(pick.optString("topped_up_balance", ""));
        double granted = num(pick.optString("granted_balance", ""));
        if (!want.equals(cny ? "CNY" : "USD")) {
            // 接口只有另一种币种时按用户设置折算，并明确标注，绝不静默换币种。
            double rate = cnyPerUsd > 0 ? cnyPerUsd : 7.2;
            if (cny) {
                total /= rate;
                if (Snap.isNum(topped)) topped /= rate;
                if (Snap.isNum(granted)) granted /= rate;
            } else {
                total *= rate;
                if (Snap.isNum(topped)) topped *= rate;
                if (Snap.isNum(granted)) granted *= rate;
            }
            r.currency = cny ? "$" : "¥";
            r.facts.add(new String[]{"币种提示", "接口只返回 " + (cny ? "CNY" : "USD")
                    + "，已按 1 USD≈" + U.rateText(rate) + " CNY 折算为 " + (cny ? "美元" : "人民币")});
        } else {
            r.currency = cny ? "¥" : "$";
        }
        r.balance = total;
        // balance_infos does not declare lifetime credits or a spending limit.
        if (Snap.isNum(topped) && topped != 0) {
            r.facts.add(new String[]{"充值余额", U.money(topped, r.currency)});
        }
        if (Snap.isNum(granted) && granted != 0) {
            r.facts.add(new String[]{"赠送余额", U.money(granted, r.currency)});
        }
        if (j.has("is_available")) {
            r.facts.add(new String[]{"账户状态", j.optBoolean("is_available") ? "可用" : "不可用"});
        }
        r.source = "官方接口 /user/balance";
        return true;
    }

    private static double num(String v) {
        if (v == null || v.isEmpty()) return Double.NaN;
        try {
            return Double.parseDouble(v.replace("$", "").replace("¥", "")
                    .replace(",", "").trim());
        } catch (Exception e) {
            return Double.NaN;
        }
    }

    /**
     * OpenAI 风格的用量查询（部分网关提供）：/v1/usage?days=7。
     * 能拿到近几天的每日消耗与请求数；余额只有少数站点提供。
     */
    private static boolean usageApi(String base, Site s, Snap r, StringBuilder raw, boolean restrictedUtc) {
        DailyTime.Window query = DailyTime.capture();
        String suffix = restrictedUtc ? "date=" + query.inZone("UTC").date : "days=7";
        Resp u = get(base + "/v1/usage?" + suffix, h("Authorization", "Bearer " + s.apiKey), 12000);
        core(u, r, raw, restrictedUtc ? "usage date UTC" : "usage days");
        JSONObject j = u.code == 200 ? u.json() : null;
        if (j == null || !j.optBoolean("success", true)) return false;
        String unit = j.optString("unit", "");
        String up = unit.toUpperCase(Locale.ROOT);
        if (up.contains("CNY") || up.contains("RMB") || unit.contains("¥")) r.currency = "¥";
        else if (up.contains("USD") || unit.contains("$")) r.currency = "$";
        boolean any = false;
        double balance = j.optDouble("balance", Double.NaN);
        if (!Snap.isNum(balance)) balance = j.optDouble("remaining", Double.NaN);
        if (Snap.isNum(balance)) { r.balance = balance; any = true; }
        String plan = j.optString("planName", "");
        if (!plan.isEmpty()) r.facts.add(new String[]{"套餐", plan});
        if (j.has("isValid") && !j.optBoolean("isValid", true))
            r.facts.add(new String[]{"Key 状态", "站点标记为无效"});
        any = DailyStats.usage(r, objectMap(j), query, restrictedUtc) || any;
        // No undated "today tokens/model count" facts are carried into another period.
        String mode = j.optString("mode", "");
        if (!mode.isEmpty()) r.facts.add(new String[]{"Key 模式", mode});
        r.expireDay(DailyTime.capture());
        if (any) r.source = "用量接口 /v1/usage";
        return any;
    }

    /** Bounded JSON-to-Java adapter; the period/coverage logic is pure JVM-testable. */
    private static Map<String, Object> objectMap(JSONObject j) {
        Map<String, Object> map = new LinkedHashMap<>();
        java.util.Iterator<String> keys = j.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            Object value = j.opt(key);
            if (value == JSONObject.NULL) value = null;
            if (value instanceof JSONObject) value = objectMap((JSONObject) value);
            else if (value instanceof JSONArray) value = arrayList((JSONArray) value);
            map.put(key, value);
        }
        return map;
    }
    private static List<Object> arrayList(JSONArray array) {
        List<Object> result = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            Object value = array.opt(i);
            if (value instanceof JSONObject) value = objectMap((JSONObject) value);
            else if (value == JSONObject.NULL) value = null;
            result.add(value);
        }
        return result;
    }

    // ------------------------------------------------------------------ 详情增强

    /** A short, bounded in-memory log cache; no credentials/raw bodies are retained in entries. */
    private static final long LOG_CACHE_MS = 30000L;
    private static final int LOG_CACHE_LIMIT = 32;
    private static final byte[] LOG_CACHE_SALT = new byte[32];
    static { new java.security.SecureRandom().nextBytes(LOG_CACHE_SALT); }
    private static final class LogCache {
        DailyTime.Window query;
        DailyStats.LogResult stats;
        List<String[]> logs;
        String failure;
        long finishedNanos;
        final java.util.concurrent.locks.ReentrantLock lock = new java.util.concurrent.locks.ReentrantLock();
    }
    private static final Map<String, LogCache> LOG_CACHE =
            new LinkedHashMap<String, LogCache>(16, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, LogCache> e) {
                    return size() > LOG_CACHE_LIMIT;
                }
            };
    private static LogCache logCache(Site s, String base, List<String[]> headers, boolean account, int size) {
        try {
            // Salted process-local identity: changing credentials/config must never reuse another account's data.
            // Only the digest is retained as a key; neither the key nor headers are logged/persisted.
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            digest.update(LOG_CACHE_SALT);
            List<String> identity = new ArrayList<>();
            identity.add(s.id); identity.add(base); identity.add(s.currency);
            identity.add(Double.toString(s.quotaPerUnit)); identity.add(Integer.toString(size));
            identity.add(account ? "ACCOUNT" : "KEY");
            for (String[] header : headers) { identity.add(header[0]); identity.add(header[1]); }
            if (!account) identity.add(s.apiKey);
            for (String value : identity) {
                byte[] bytes = (value == null ? "" : value).getBytes(java.nio.charset.StandardCharsets.UTF_8);
                digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.length).array());
                digest.update(bytes);
            }
            StringBuilder key = new StringBuilder();
            for (byte value : digest.digest()) key.append(String.format(Locale.US, "%02x", value & 255));
            synchronized (LOG_CACHE) {
                LogCache entry = LOG_CACHE.get(key.toString());
                if (entry == null) { entry = new LogCache(); LOG_CACHE.put(key.toString(), entry); }
                return entry;
            }
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable");
        }
    }
    private static void publishLogCache(Snap r, LogCache entry, String scope, DailyTime.Window now) {
        DailyStats.LogResult shown = new DailyStats.LogResult();
        shown.cost = entry.stats.cost; shown.requests = entry.stats.requests;
        java.text.SimpleDateFormat time = new java.text.SimpleDateFormat("HH:mm:ss", Locale.US);
        time.setTimeZone(java.util.TimeZone.getTimeZone(entry.query.zoneId));
        shown.note = entry.stats.note + "；截至 " + time.format(new java.util.Date(entry.query.now))
                + "（日志最多缓存30秒）";
        synchronized (r) {
            if (entry.query.sameDay(now) && r.localToday(now) && scope.equals(r.todayScope)
                    && r.todaySource.startsWith("/api/log")) {
                // Reusing a detail Snap must not retag an earlier successful log query's fields
                // under a new cutoff when those fields are now unavailable. Other sources remain intact.
                r.todayUsed = Double.NaN;
                r.todayRequests = -1;
            }
            DailyStats.publishLogs(r, shown, entry.query, scope, now);
        }
        r.logsFail = entry.failure;
        r.logs = new ArrayList<>(entry.logs);
    }

    /** 面板 /api/v1/usage 的逐页进度回调。 */
    public interface PanelProgress { void onPage(int done, int pages); }

    /** 面板逐条记录：一次预算内连续翻页，再合并。startDate/endDate 为 yyyy-MM-dd，可空。 */
    public static PanelUsage.Page loadPanelUsage(Site s, String startDate, String endDate,
                                                 int maxPages, int pageSize, int timeoutMs,
                                                 PanelProgress progress) {
        PanelUsage.Page acc = new PanelUsage.Page();
        if (s == null) { acc.error = "站点为空"; return acc; }
        String token = s.panelToken == null ? "" : s.panelToken.trim();
        if (token.isEmpty()) { acc.error = "未填面板令牌"; return acc; }
        Budget prior = BUDGET.get();
        if (prior == null) BUDGET.set(new Budget(Math.max(1000, timeoutMs)));
        try {
            int size = Math.max(1, Math.min(1000, pageSize));
            int pages = Math.max(1, maxPages);
            // 接口子域（api-xxx）通常没有面板接口：同一个预算内依次试候选基址，成功即锁定。
            List<String> bases = new ArrayList<>();
            bases.add(s.panelBase());
            String alt = s.panelAltBase();
            if (!alt.isEmpty() && !alt.equals(bases.get(0))) bases.add(alt);
            String chosen = null;
            for (int page = 1; page <= pages; page++) {
                PanelUsage.Page one = null;
                if (chosen == null) {
                    String lastError = null;
                    for (String b : bases) {
                        one = panelUsageOnce(s, token, b, startDate, endDate, page, size);
                        if (one.ok()) { chosen = b; break; }
                        lastError = one.error;
                        if (!(one.notJson || one.httpCode == 404 || one.httpCode == 405)) break;
                    }
                    if (one != null && !one.ok() && chosen == null) { acc.error = lastError; break; }
                } else {
                    one = panelUsageOnce(s, token, chosen, startDate, endDate, page, size);
                }
                if (!one.ok()) {
                    if (page == 1) acc.error = one.error;
                    else acc.error = one.error; // 已取到部分数据，UI 仍可展示
                    break;
                }
                acc.items.addAll(one.items);
                acc.total = one.total;
                acc.pageSize = one.pageSize;
                acc.pages = one.pages;
                if (progress != null) progress.onPage(page, one.pages > 0 ? one.pages : page);
                if (one.pages > 0 && page >= one.pages) break;
                if (one.items.isEmpty()) break;
                Budget b = BUDGET.get();
                if (b != null && b.left() <= 0) { acc.error = "时间不够，只取到部分记录"; break; }
                if (Thread.currentThread().isInterrupted()) { acc.error = "已取消"; break; }
            }
            return acc;
        } finally {
            if (prior == null) BUDGET.remove();
        }
    }

    private static PanelUsage.Page panelUsageOnce(Site s, String token, String base, String startDate,
                                                  String endDate, int page, int size) {
        PanelUsage.Page out = new PanelUsage.Page();
        StringBuilder url = new StringBuilder(base).append("/api/v1/usage?page=").append(page)
                .append("&page_size=").append(size);
        if (startDate != null && !startDate.isEmpty()) url.append("&start_date=").append(enc(startDate));
        if (endDate != null && !endDate.isEmpty()) url.append("&end_date=").append(enc(endDate));
        Resp r = get(url.toString(), h("Authorization", "Bearer " + token), 6000);
        out.httpCode = r.code;
        if (r.err != null) { out.error = r.err; return out; }
        if (r.code == 401 || r.code == 403) { out.error = "面板令牌无效或已过期"; return out; }
        if (r.code != 200) { out.error = "HTTP " + r.code; return out; }
        PanelUsage.Page parsed = PanelUsage.parse(r.body);
        if (parsed.notJson) parsed.error = "接口返回的不是 JSON，可能不是面板地址";
        return parsed;
    }

    /** Recent calls are a display sample; today is published ONLY if all declared pages are covered. */
    public static void loadLogs(Site s, Snap r, int pageSize) {
        Budget prior = BUDGET.get();
        if (prior == null) BUDGET.set(new Budget(REFRESH_MS));
        try { loadLogsBudgeted(s, r, pageSize); }
        finally { if (prior == null) BUDGET.remove(); }
    }
    private static void loadLogsBudgeted(Site s, Snap r, int pageSize) {
        r.expireDay(DailyTime.capture());
        String base = s.base();
        boolean accountRequired = r.accountAuth != Snap.AccountAuth.NONE
                || (r.source != null && r.source.contains("/api/user/self"));
        List<String[]> headers = r.accountAuth != Snap.AccountAuth.NONE
                ? accountHeaders(s, r.accountAuth) : (accountRequired ? h() : selfHeaders(s));
        if (accountRequired && headers.isEmpty()) {
            r.logsFail = "成功的账户认证方式已不可用，请刷新账户";
            r.todayNote = r.logsFail;
            return; // Never substitute key logs for a confirmed ACCOUNT source.
        }
        boolean account = !headers.isEmpty();
        if (!account && s.apiKey.isEmpty()) {
            r.logsFail = "未填 Cookie / 访问令牌或 API Key";
            return;
        }
        int size = Math.max(1, Math.min(100, pageSize));
        LogCache entry = logCache(s, base, headers, account, size);
        // Serialize only this identity, not other sites; detail/full/fast share one pagination attempt.
        boolean locked = false;
        try {
            int left = BUDGET.get().left();
            if (left <= 0 || !(locked = entry.lock.tryLock(left, java.util.concurrent.TimeUnit.MILLISECONDS))) {
                r.logsFail = "日志请求超时（总时限）"; r.todayNote = r.logsFail; return;
            }
            if (Thread.currentThread().isInterrupted()) { r.logsFail = "日志请求已取消"; return; }
            DailyTime.Window query = DailyTime.capture();
            long age = System.nanoTime() - entry.finishedNanos;
            if (entry.query != null && query.sameDay(entry.query) && query.now >= entry.query.now
                    && age >= 0 && age < LOG_CACHE_MS * 1000000L) {
                publishLogCache(r, entry, account ? "ACCOUNT" : "KEY", query);
                return;
            }
            loadLogsNow(s, r, size, base, headers, account, query, entry);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt(); r.logsFail = "日志请求已取消";
        } finally { if (locked) entry.lock.unlock(); }
    }

    private static void loadLogsNow(Site s, Snap r, int size, String base, List<String[]> headers,
                                    boolean account, DailyTime.Window query, LogCache entry) {
        DailyStats.LogPages pages = new DailyStats.LogPages();
        String failure = null;
        String scope = account ? "ACCOUNT" : "KEY";
        for (int page = 1; page <= 10; page++) {
            String path = logPath(s, account, page, size, query);
            Resp response = get(base + path, account ? headers
                    : h("Authorization", "Bearer " + s.apiKey), 12000);
            JSONObject payload = response.code == 200 ? response.json() : null;
            JSONObject data = payload == null ? null : payload.optJSONObject("data");
            JSONArray items = data == null ? null : data.optJSONArray("items");
            if (items == null && payload != null) items = payload.optJSONArray("data");
            if (payload == null || !payload.optBoolean("success", true) || items == null) {
                // Authentication failure never downgrades an ACCOUNT query into a KEY query.
                failure = "日志接口不可用或未返回列表（HTTP " + response.code + "）";
                break;
            }
            // Project evidence uses 1-based p and data.items/data.total with an optional data.page echo.
            // Do not guess a 0-based variant; reject contradictory echoes instead of skipping a first page.
            JSONObject pagination = data != null ? data : payload;
            if (pagination.has("page") && DailyStats.count(pagination.opt("page")) != page) {
                failure = "日志接口返回页码与请求不一致";
                break;
            }
            long nestedTotal = data != null ? DailyStats.count(data.opt("total")) : -1;
            long rootTotal = DailyStats.count(payload.opt("total"));
            if (data != null && data.has("total") && payload.has("total") && nestedTotal != rootTotal) {
                failure = "日志分页总数冲突";
                break;
            }
            long total = data != null && data.has("total") ? nestedTotal : rootTotal;
            if (!pages.add(DailyStats.rows(arrayList(items)), items.length(), total)) break;
            if (page == 1 && total > 10L * Math.max(size, items.length())) {
                failure = "今日消费日志超过本轮10页上限，今日统计未知";
                break; // Already impossible within the budget: don't repeat nine pointless requests.
            }
        }
        List<Map<String, Object>> all = pages.rows;
        if (failure == null) failure = pages.failure;
        boolean complete = failure == null && pages.complete();
        if (!complete && failure == null) failure = pages.total < 0
                ? "日志未提供有效total，覆盖未确认" : "日志未完整取完（最多10页），今日统计未知";
        double unit = s.quotaPerUnit > 0 ? s.quotaPerUnit : 500000.0;
        DailyStats.LogResult stats = DailyStats.logs(all, complete, unit, query);
        if (!complete) stats.note = failure;
        List<String[]> logs = new ArrayList<>();
        for (Map<String, Object> item : all) {
            if (!DailyStats.consumption(item)) continue;
            long created = DailyTime.epochMillis(item.get("created_at"));
            if (created < 0 || created > query.now) continue;
            double quota = DailyStats.number(item.get("quota"));
            String model = item.get("model_name") == null ? "—" : item.get("model_name").toString();
            long pt = DailyStats.count(item.get("prompt_tokens"));
            long ct = DailyStats.count(item.get("completion_tokens"));
            String meta = pt >= 0 || ct >= 0 ? (pt < 0 ? "—" : pt) + "+" + (ct < 0 ? "—" : ct) + " tok" : "";
            logs.add(new String[]{U.clock(created), model,
                    Snap.isNum(quota) ? U.money(quota / unit, r.currency) : "—", meta});
            r.logRows.add(new String[]{U.clock(created), model,
                    pt < 0 ? "" : Long.toString(pt), ct < 0 ? "" : Long.toString(ct),
                    Snap.isNum(quota) ? U.money(quota / unit, r.currency) : ""});
            if (logs.size() >= 60) break; // display cap is independent of full statistical accumulation
        }
        if (Thread.currentThread().isInterrupted()) { r.logsFail = "日志请求已取消"; return; }
        entry.query = query;
        entry.stats = stats;
        entry.logs = logs;
        entry.failure = failure;
        entry.finishedNanos = System.nanoTime();
        publishLogCache(r, entry, scope, DailyTime.capture());
    }

    private static String logPath(Site s, boolean account, int page, int pageSize, DailyTime.Window day) {
        String path = account ? "/api/log/self?" : "/api/log/token?key=" + enc(s.apiKey) + "&";
        // Freeze the inclusive seconds upper bound once for every page, never at next midnight.
        // Seconds-resolution APIs cannot distinguish inserts occurring later within this same second.
        return path + "p=" + page + "&page_size=" + pageSize + "&type=2&start_timestamp="
                + day.start / 1000 + "&end_timestamp=" + day.now / 1000;
    }

    private static List<String[]> accountHeaders(Site s, Snap.AccountAuth auth) {
        if (auth == Snap.AccountAuth.COOKIE && !s.cookie.isEmpty()) {
            String ck = s.cookie.trim();
            if (!ck.contains("=")) ck = "session=" + ck;
            return h("Cookie", ck, "New-Api-User", s.userId);
        }
        if (s.accessToken.isEmpty()) return h();
        switch (auth) {
            case TOKEN_BEARER_USER:
                return h("Authorization", "Bearer " + s.accessToken, "New-Api-User", s.userId);
            case TOKEN_BEARER: return h("Authorization", "Bearer " + s.accessToken);
            case TOKEN_RAW: return h("Authorization", s.accessToken);
            case TOKEN_COOKIE: return h("Cookie", "session=" + s.accessToken);
            default: return h();
        }
    }

    private static List<String[]> selfHeaders(Site s) {
        return accountHeaders(s, !s.cookie.isEmpty() ? Snap.AccountAuth.COOKIE
                : (!s.accessToken.isEmpty() ? Snap.AccountAuth.TOKEN_BEARER_USER : Snap.AccountAuth.NONE));
    }

    /** 调试用：把候选接口逐个探一遍，输出到 logcat。 */
    public static void probe(Site s) {
        String base = s.base();
        DailyTime.Window day = DailyTime.capture();
        String today = day.date;
        String from = day.offsetDate(-6);
        String[] urls = {
                "/user/balance",
                "/v1/user/balance",
                "/v1/usage?date=" + today,
                "/v1/usage?days=7",
                "/v1/usage?start_date=" + from + "&end_date=" + today,
                "/api/log/self?p=1&page_size=100",
        };
        for (String u : urls) {
            List<String[]> hs = !s.apiKey.isEmpty()
                    ? h("Authorization", "Bearer " + s.apiKey, "New-Api-User", s.userId)
                    : selfHeaders(s);
            Resp r = get(base + u, hs, 12000);
            android.util.Log.i("RelayHubProbe", "route=" + u.split("\\?", 2)[0] + " HTTP " + r.code
                    + " " + (r.err == null ? "" : r.err));
            if (Thread.currentThread().isInterrupted()) break;
        }
    }

    /** 拼接查询串。 */
    public static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }
}
