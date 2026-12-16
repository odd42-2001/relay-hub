package com.April.relayhub;

import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.SslErrorHandler;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebResourceRequest;
import android.webkit.WebViewClient;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 面板令牌自动获取。
 *
 * 原理：中转站网页登录后，站点前端会把 authorToken（JWT）写进浏览器的 localStorage。
 * 这里用应用内 WebView 打开站点网页，登录一次后直接从 localStorage 读出来，用户不用手动复制粘贴。
 * 登录 Cookie 会被 WebView 持久化，之后可用 {@link #silent} 静默续期，不用再登录。
 */
public class TokenFetcher {

    public interface OnToken {
        void onToken(String token);

        void onFail(String msg);
    }

    /** 候选网页地址：面板地址 > 去掉 api 前缀的主域。 */
    static List<String> candidates(Site s) {
        LinkedHashSet<String> out = new LinkedHashSet<String>();
        if (s != null && s.panelUrl != null) {
            String p = s.panelUrl.trim();
            if (!p.isEmpty()) out.add(norm(p));
        }
        String host = host(s == null ? "" : s.baseUrl);
        if (!host.isEmpty()) {
            String scheme = scheme(s.baseUrl);
            String rest = stripApi(host);
            if (!rest.isEmpty() && !rest.equals(host)) {
                out.add("https://" + rest);
                out.add("https://www." + rest);
                out.add("https://platform." + rest);
            }
            out.add(scheme + "://" + host);
        }
        return new ArrayList<String>(out);
    }

    private static String norm(String url) {
        String u = url.trim();
        if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://" + u;
        int i = u.indexOf('/', 8);
        return i > 0 ? u.substring(0, i) : u;
    }

    private static String scheme(String url) {
        String u = url == null ? "" : url.trim().toLowerCase();
        return u.startsWith("http://") ? "http" : "https";
    }

    private static String host(String url) {
        String u = url == null ? "" : url.trim();
        if (u.isEmpty()) return "";
        u = u.replaceFirst("^https?://", "");
        int i = u.indexOf('/');
        if (i > 0) u = u.substring(0, i);
        return u;
    }

    private static String stripApi(String hostWithPort) {
        if (hostWithPort == null || hostWithPort.isEmpty()) return "";
        String h = hostWithPort;
        String port = "";
        int c = h.indexOf(':');
        if (c > 0) {
            port = h.substring(c);
            h = h.substring(0, c);
        }
        if (h.startsWith("api-")) {
            int d = h.indexOf('.');
            h = d > 0 ? h.substring(d + 1) : "";
        } else if (h.startsWith("api.")) {
            h = h.substring(4);
        }
        return h.isEmpty() ? "" : h + port;
    }

    /** 页面里收集 localStorage / sessionStorage / cookie 的脚本。 */
    private static final String JS_COLLECT =
            "(function(){try{var o={};"
                    + "for(var i=0;i<localStorage.length;i++){var k=localStorage.key(i);"
                    + "o[k]=localStorage.getItem(k);}"
                    + "for(var j=0;j<sessionStorage.length;j++){var k2=sessionStorage.key(j);"
                    + "o['s:'+k2]=sessionStorage.getItem(k2);}"
                    + "o['@cookie']=document.cookie||'';"
                    + "return JSON.stringify(o);}catch(e){return '{\"@err\":1}';}})()";

    /** 从收集结果里挑 JWT：优先 key 含 token 的，其次最长的。 */
    /** 常见站点存令牌用的键名，按优先级排列。 */
    private static final String[] KNOWN_KEYS = {
            "auth_token", "authToken", "authorToken", "author_token",
            "access_token", "accessToken", "id_token", "jwt", "token", "auth"
    };

    static String pick(String json) {
        if (json == null) return "";
        try {
            JSONObject o = new JSONObject(json);
            // 1) 已知键名：直接取原值，不要求是 JWT（有的站用随机串）
            for (String want : KNOWN_KEYS) {
                Iterator<String> it = o.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    if (!k.equalsIgnoreCase(want)) continue;
                    String v = o.optString(k, "").trim();
                    if (looksToken(v)) return v;
                }
            }
            // 2) 键名里带 token / author / jwt 的
            String bestKeyed = "";
            Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String k = it.next();
                String lk = k.toLowerCase();
                if (!(lk.contains("token") || lk.contains("author") || lk.contains("jwt"))) continue;
                String v = o.optString(k, "").trim();
                if (!looksToken(v)) continue;
                if (v.length() > bestKeyed.length()) bestKeyed = v;
            }
            if (!bestKeyed.isEmpty()) return bestKeyed;
            // 3) 兜底：任意值里找 JWT
            String bestLoose = "";
            Iterator<String> it2 = o.keys();
            while (it2.hasNext()) {
                String k = it2.next();
                String t = jwtIn(o.optString(k, ""));
                if (t.length() > bestLoose.length()) bestLoose = t;
            }
            return bestLoose;
        } catch (Exception e) {
            return "";
        }
    }

    /** 看起来像一枚令牌：无空白、长度合适、不是纯数字（时间戳之类）。 */
    private static boolean looksToken(String v) {
        if (v == null) return false;
        String t = v.trim();
        if (t.length() < 16 || t.length() > 4096) return false;
        if (t.startsWith("{") || t.startsWith("[")) return false;
        boolean hasDigit = false, hasAlpha = false;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == ' ' || c == '\n' || c == '\t' || c == '\r') return false;
            if (c >= '0' && c <= '9') hasDigit = true;
            else if (Character.isLetter(c)) hasAlpha = true;
        }
        return hasDigit && hasAlpha;
    }

    /** 从任意字符串里抠出 JWT（eyJ 开头，三段点分隔）。 */
    private static String jwtIn(String v) {
        if (v == null) return "";
        int at = v.indexOf("eyJ");
        if (at < 0) return "";
        int end = at;
        while (end < v.length()) {
            char c = v.charAt(end);
            boolean ok = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                    || (c >= '0' && c <= '9') || c == '.' || c == '-' || c == '_' || c == '=';
            if (!ok) break;
            end++;
        }
        String t = v.substring(at, end);
        if (t.split("\\.").length < 3) return "";
        return t.length() > 40 ? t : "";
    }

    @SuppressLint("SetJavaScriptEnabled")
    private static void tune(WebView wv) {
        WebSettings s = wv.getSettings();
        // 只为读登录后的 localStorage，其余能力一律收紧
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setSupportMultipleWindows(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);
        s.setSaveFormData(false);
        s.setSavePassword(false);
        s.setGeolocationEnabled(false);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setSafeBrowsingEnabled(true);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        wv.setFilterTouchesWhenObscured(true);
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(wv, false);
    }

    /** 注册域（近似 eTLD+1）：用于只允许本站自己的网页，挡钓鱼跳转。 */
    private static String registrable(String host) {
        if (host == null) return "";
        String h = host.trim().toLowerCase();
        int c = h.indexOf(':');
        if (c > 0) h = h.substring(0, c);
        while (h.startsWith("[")) h = h.substring(1);
        while (h.endsWith("]")) h = h.substring(0, h.length() - 1);
        while (h.endsWith(".")) h = h.substring(0, h.length() - 1);
        if (h.isEmpty()) return "";
        if (h.matches("^[0-9.]+$")) return h; // IPv4 直接按完整地址
        String[] p = h.split("\\.");
        if (p.length <= 2) return h;
        String last2 = p[p.length - 2] + "." + p[p.length - 1];
        String[] two = {"com.cn", "net.cn", "org.cn", "gov.cn", "edu.cn",
                "co.uk", "org.uk", "ac.uk", "com.hk", "com.tw", "co.jp",
                "com.au", "com.sg", "com.br", "co.kr"};
        for (String suf : two) {
            if (h.endsWith("." + suf) && p.length >= 3) {
                return p[p.length - 3] + "." + suf;
            }
        }
        return last2;
    }

    private static String siteDomain(Site site) {
        if (site == null) return "";
        String panel = host(site.panelUrl);
        if (!panel.isEmpty()) {
            String d = registrable(panel);
            if (!d.isEmpty()) return d;
        }
        return registrable(host(site.baseUrl));
    }

    /** 只放行 https + 本站注册域；状态行会说明拦截原因。 */
    private static boolean navAllowed(Site site, String url, TextView status) {
        if (url == null) return false;
        String u = url.trim();
        if (u.isEmpty() || u.startsWith("about:blank")) return true;
        if (!u.toLowerCase().startsWith("https://")) {
            if (status != null) status.setText("已阻止明文 http：登录页必须使用 https");
            return false;
        }
        String h = host(u);
        String domain = siteDomain(site);
        if (h.isEmpty() || domain.isEmpty() || !registrable(h).equals(domain)) {
            if (status != null) {
                status.setText("已阻止跳转到其他域名：" + h + "（只允许本站网页）");
            }
            return false;
        }
        return true;
    }

    /** 页面内的跳转统一走这里：不允许的直接拦掉，允许的放行加载。 */
    private static boolean handleNav(WebView v, Site site, String url, TextView status) {
        if (!navAllowed(site, url, status)) return true;
        if (v != null && url != null && !url.trim().isEmpty()) v.loadUrl(url);
        return true;
    }

    /** 登录只走 https，http 站点不提供应用内登录。 */
    private static List<String> httpsCandidates(Site site) {
        List<String> out = new ArrayList<String>();
        for (String u : candidates(site)) {
            if (u.toLowerCase().startsWith("https://")) out.add(u);
        }
        return out;
    }

    /** 打开登录窗口，登录完成后自动抓取并回调。 */
    public static void open(Context ctx, final Site site, final OnToken cb) {
        final Dialog d = new Dialog(ctx, R.style.SheetTheme);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = U.col(ctx);
        root.setBackgroundColor(U.BG);
        U.pad(root, ctx, 12, 10, 12, 10);

        LinearLayout bar = U.row(ctx);
        TextView title = U.tv(ctx, "登录后自动获取", 15f, U.TEXT, true);
        bar.addView(title, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = U.tv(ctx, "✕", 16f, U.DIM, false);
        close.setGravity(Gravity.CENTER);
        close.setBackground(U.round(U.BTN2_BG, 10f, ctx));
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d.dismiss();
            }
        });
        bar.addView(close, U.lp(U.dp(ctx, 30), U.dp(ctx, 30)));
        root.addView(bar);

        final TextView status = U.tv(ctx, "仅在本机内置网页登录 · 只允许本站域名 · 全程 https",
                11f, U.DIM, false);
        status.setPadding(0, U.dp(ctx, 6), 0, U.dp(ctx, 6));
        root.addView(status);

        // 网址栏：自动填的地址不对时，用户可以自己改
        final java.util.List<String> urls = httpsCandidates(site);
        LinearLayout addrRow = U.row(ctx);
        final android.widget.EditText addr = new android.widget.EditText(ctx);
        addr.setText(urls.isEmpty() ? "" : urls.get(0));
        addr.setHint("https://www.example.com");
        addr.setTextSize(12f);
        addr.setTextColor(U.TEXT);
        addr.setSingleLine(true);
        addr.setBackground(U.roundStroke(U.INPUT_BG, 10f, U.LINE, 0.8f, ctx));
        U.pad(addr, ctx, 10, 6, 10, 6);
        addrRow.addView(addr, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView go = U.tv(ctx, "打开", 11f, U.ON_ACCENT, true);
        go.setGravity(Gravity.CENTER);
        go.setBackground(U.round(U.BLUE, 9f, ctx));
        go.setPadding(U.dp(ctx, 12), U.dp(ctx, 7), U.dp(ctx, 12), U.dp(ctx, 7));
        LinearLayout.LayoutParams goLp = U.lp(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        goLp.leftMargin = U.dp(ctx, 8);
        addrRow.addView(go, goLp);
        root.addView(addrRow);

        final WebView wv = new WebView(ctx);
        tune(wv);
        root.addView(wv, U.lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        final Handler h = new Handler(Looper.getMainLooper());
        final boolean[] done = {false};

        final Runnable poll = new Runnable() {
            @Override
            public void run() {
                if (done[0] || !d.isShowing()) return;
                wv.evaluateJavascript(JS_COLLECT, value -> {
                    if (done[0]) return;
                    String tok = pick(decodeJs(value));
                    if (!tok.isEmpty()) {
                        done[0] = true;
                        CookieManager.getInstance().flush();
                        d.dismiss();
                        cb.onToken(tok);
                    }
                });
                h.postDelayed(this, 1200);
            }
        };

        wv.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                if (req == null) return true;
                return handleNav(v, site, req.getUrl() == null ? "" : req.getUrl().toString(), status);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, String url) {
                return handleNav(v, site, url, status);
            }

            @Override
            public void onReceivedSslError(WebView v, SslErrorHandler handler,
                                           android.net.http.SslError error) {
                handler.cancel();
                status.setText("证书校验失败，已阻止连接；不要在这种情况下输入账号");
            }

            @Override
            public void onReceivedError(WebView v, WebResourceRequest req,
                                        android.webkit.WebResourceError err) {
                if (req != null && req.isForMainFrame()) {
                    status.setText("打不开这个网址；确认是站点自己的 https 登录页");
                }
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                if (!navAllowed(site, url, null)) return;
                status.setText("登录站点后会自动填入，不用手动复制");
                if (done[0] || !d.isShowing()) return;
                h.post(poll);
            }
        });

        d.setOnDismissListener(dialog -> {
            done[0] = true;
            h.removeCallbacksAndMessages(null);
            wv.stopLoading();
            wv.clearCache(true);
            wv.clearFormData();
            wv.clearHistory();
            wv.loadUrl("about:blank");
        });
        go.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String u = addr.getText().toString().trim();
                if (u.isEmpty()) return;
                if (!u.startsWith("http")) u = "https://" + u;
                if (!navAllowed(site, u, status)) return;
                status.setText("正在打开…");
                wv.loadUrl(u);
            }
        });

        d.setContentView(root);
        Window w = d.getWindow();
        if (w != null) {
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            w.setBackgroundDrawableResource(android.R.color.transparent);
            // 登录页含账号密码与令牌：禁止截屏、录屏和最近任务预览
            w.setFlags(WindowManager.LayoutParams.FLAG_SECURE,
                    WindowManager.LayoutParams.FLAG_SECURE);
        }
        d.show();
        if (urls.isEmpty()) {
            status.setText("这个站点没有可用的 https 网页；应用内登录只支持 https");
            return;
        }
        wv.loadUrl(urls.get(0));
        h.postDelayed(poll, 1500);
    }

    /** 静默尝试：不打开界面，用已保存的登录 Cookie 读一次 localStorage。 */
    public static void silent(Context ctx, final Site site, final OnToken cb) {
        final Handler h = new Handler(Looper.getMainLooper());
        final List<String> urls = httpsCandidates(site);
        if (urls.isEmpty()) {
            cb.onFail("这个站点没有 https 网页，无法静默续期");
            return;
        }
        final WebView wv = new WebView(ctx);
        tune(wv);
        final boolean[] done = {false};
        final int[] ticks = {0};

        final Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (done[0]) return;
                if (ticks[0]++ > 12) {
                    done[0] = true;
                    wv.stopLoading();
                    wv.clearCache(true);
                    wv.clearFormData();
                    wv.clearHistory();
                    wv.loadUrl("about:blank");
                    wv.destroy();
                    cb.onFail("没找到令牌");
                    return;
                }
                wv.evaluateJavascript(JS_COLLECT, value -> {
                    if (done[0]) return;
                    String tok = pick(decodeJs(value));
                    if (!tok.isEmpty()) {
                        done[0] = true;
                        wv.stopLoading();
                        wv.clearCache(true);
                        wv.clearFormData();
                        wv.clearHistory();
                        wv.loadUrl("about:blank");
                        wv.destroy();
                        cb.onToken(tok);
                    }
                });
                h.postDelayed(this, 700);
            }
        };

        wv.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                if (req == null || req.getUrl() == null) return true;
                return handleNav(v, site, req.getUrl().toString(), null);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, String url) {
                return handleNav(v, site, url, null);
            }

            @Override
            public void onReceivedSslError(WebView v, SslErrorHandler handler,
                                           android.net.http.SslError error) {
                handler.cancel();
                if (done[0]) return;
                done[0] = true;
                wv.destroy();
                cb.onFail("站点证书校验失败，已停止续期");
            }

            @Override
            public void onPageFinished(WebView v, String url) {
                if (done[0]) return;
                if (!navAllowed(site, url, null)) {
                    done[0] = true;
                    wv.destroy();
                    cb.onFail("页面被跳到其他域名，已停止续期");
                    return;
                }
                h.post(tick);
            }
        });
        wv.loadUrl(urls.get(0));
        h.postDelayed(tick, 2000);
    }

    /** evaluateJavascript 回传的是 JSON 字符串字面量，这里还原成原文。 */
    private static String decodeJs(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
            try {
                return new JSONTokener(s).nextString();
            } catch (Exception e) {
                return s.substring(1, s.length() - 1);
            }
        }
        return s;
    }

    /** 极简 JSON 字符串还原，避免额外依赖。 */
    private static class JSONTokener {
        private final String s;
        private int pos;

        JSONTokener(String s) {
            this.s = s;
        }

        String nextString() {
            StringBuilder b = new StringBuilder();
            pos = 1;
            while (pos < s.length() - 1) {
                char c = s.charAt(pos++);
                if (c == '\\') {
                    char e = s.charAt(pos++);
                    switch (e) {
                        case 'n':
                            b.append('\n');
                            break;
                        case 't':
                            b.append('\t');
                            break;
                        case 'r':
                            b.append('\r');
                            break;
                        case 'u':
                            b.append((char) Integer.parseInt(s.substring(pos, pos + 4), 16));
                            pos += 4;
                            break;
                        default:
                            b.append(e);
                    }
                } else {
                    b.append(c);
                }
            }
            return b.toString();
        }
    }
}