package com.April.relayhub;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.widget.ImageView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 站点图标（favicon）抓取。
 *
 * 站点卡片原先是「站点名首字」的圆形头像。这里用站点自己的网站图标替换它：
 * 先 GET 站点首页，从 &lt;link rel="icon"&gt; 里取图标地址（支持内嵌的 data:image/base64），
 * 取不到再试 /favicon.ico。任何一步失败都静默放弃，界面退回首字头像，不显示空白或错误。
 */
public final class Favicon {

    private Favicon() {}

    /** 圆头像解码后的位图缓存：host@px -> bitmap */
    private static final Map<String, Bitmap> MEM = new HashMap<>();
    /** 确定抓不到的站点，本次进程内不再重试，避免每秒刷新反复发请求 */
    private static final Set<String> FAILED = new HashSet<>();
    /** 正在下载中的站点，避免同一站点并发抓取 */
    private static final Set<String> RUNNING = new HashSet<>();

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static final ExecutorService POOL = Executors.newFixedThreadPool(2, new ThreadFactory() {
        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "favicon");
            t.setDaemon(true);
            return t;
        }
    });

    private static final Pattern LINK = Pattern.compile("<link\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern REL = Pattern.compile("rel\\s*=\\s*[\"']?([^\"'>]+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern HREF = Pattern.compile("href\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))", Pattern.CASE_INSENSITIVE);

    /**
     * 给头像 ImageView 绑定站点图标。命中缓存立即显示，否则后台抓取后回填。
     * 抓不到时什么都不做，ImageView 保持 GONE，露出下层的首字头像。
     */
    public static void bind(final ImageView iv, final String baseUrl, final int sizePx) {
        bind(iv, baseUrl, sizePx, null);
    }

    /** 抓到图标时回调 onShown（主线程），宿主据此隐藏首字底圆，只留图案。 */
    public static void bind(final ImageView iv, final String baseUrl, final int sizePx,
                            final Runnable onShown) {
        final String host = U.host(baseUrl);
        if (host == null || host.isEmpty() || sizePx <= 0) return;
        final String key = host + "@" + sizePx;
        Bitmap hit = MEM.get(key);
        if (hit != null) {
            iv.setImageBitmap(hit);
            iv.setVisibility(ImageView.VISIBLE);
            if (onShown != null) onShown.run();
            return;
        }
        if (FAILED.contains(host)) return;
        iv.setTag(key);
        synchronized (RUNNING) {
            if (RUNNING.contains(host)) return;
            RUNNING.add(host);
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                Bitmap loaded;
                try {
                    loaded = load(iv.getContext(), baseUrl, host, sizePx);
                } catch (Throwable t) {
                    loaded = null;
                }
                final Bitmap bm = loaded;
                synchronized (RUNNING) {
                    RUNNING.remove(host);
                }
                if (bm == null) {
                    FAILED.add(host);
                    return;
                }
                MEM.put(key, bm);
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        // 卡片可能已被回收复用，标签不符就不要把图标画到别的站点上
                        if (key.equals(iv.getTag())) {
                            iv.setImageBitmap(bm);
                            iv.setVisibility(ImageView.VISIBLE);
                            if (onShown != null) onShown.run();
                        }
                    }
                });
            }
        });
    }

    // ------------------------------------------------------------------ 抓取

    private static Bitmap load(Context ctx, String baseUrl, String host, int sizePx) {
        File cache = cacheFile(ctx, host);
        byte[] disk = cache.isFile() ? readFile(cache) : null;
        Bitmap cached = disk == null ? null : decode(disk, sizePx);
        if (cached != null) {
            cache.setLastModified(System.currentTimeMillis());
            return cached;
        }
        if (disk != null) cache.delete();

        byte[] raw = null;
        for (String b : candidates(baseUrl, host)) {
            raw = fetchRoot(b, sizePx);
            if (raw != null) break;
        }
        if (raw == null) return null;

        Bitmap src = decode(raw, sizePx);
        if (src == null) return null;
        saveFile(cache, raw);
        return src;
    }

    /** 对某个站点根地址完整抓一遍：首页 link 图标，其次 /favicon.ico。 */
    private static byte[] fetchRoot(String baseUrl, int sizePx) {
        String root = baseUrl.endsWith("/") ? baseUrl : baseUrl + "/";
        Resp home = http(root, 400_000, "text/html,application/xhtml+xml,image/*;q=0.9,*/*;q=0.8");
        byte[] raw = null;
        if (home != null && home.type != null && home.type.startsWith("image/")) {
            if (usable(home.data, sizePx)) raw = home.data;
        } else if (home != null) {
            raw = fromHtml(baseUrl, new String(home.data, StandardCharsets.ISO_8859_1), sizePx);
        }
        if (raw == null) {
            Resp ico = http(baseUrl + "/favicon.ico", 512_000, "image/*,*/*;q=0.8");
            if (ico != null && usable(ico.data, sizePx)) raw = ico.data;
        }
        return raw;
    }

    /**
     * 依次尝试的站点根地址：接口域名本身 → 主域名 → www.主域名。
     * 很多 API 域名（api.xxx.com、api-slb.xxx.com）自己不提供图标，品牌图都在主站上。
     */
    private static List<String> candidates(String baseUrl, String host) {
        List<String> out = new ArrayList<>();
        out.add(baseUrl);
        String scheme = baseUrl.startsWith("http://") ? "http://" : "https://";
        int dot = host.indexOf('.');
        if (dot > 0) {
            String parent = host.substring(dot + 1);
            if (parent.indexOf('.') > 0 && parent.indexOf('/') < 0) {
                String p = scheme + parent;
                if (!out.contains(p)) out.add(p);
                String w = scheme + "www." + parent;
                if (!out.contains(w)) out.add(w);
            }
        }
        return out;
    }

    /** 首页里挑一个最大的 rel=icon 图标。 */
    private static byte[] fromHtml(String baseUrl, String html, int sizePx) {
        if (html == null || html.isEmpty()) return null;
        List<String> hrefs = new ArrayList<>();
        Matcher m = LINK.matcher(html);
        while (m.find() && hrefs.size() < 8) {
            String tag = m.group();
            Matcher rel = REL.matcher(tag);
            if (!rel.find()) continue;
            if (rel.group(1).toLowerCase(java.util.Locale.ROOT).indexOf("icon") < 0) continue;
            Matcher href = HREF.matcher(tag);
            if (!href.find()) continue;
            String h = href.group(1) != null ? href.group(1)
                    : (href.group(2) != null ? href.group(2) : href.group(3));
            if (h == null) continue;
            h = h.trim();
            if (h.isEmpty()) continue;
            String abs = absolute(baseUrl, h);
            if (abs != null) hrefs.add(abs);
        }
        byte[] best = null;
        int bestSide = 0;
        for (String href : hrefs) {
            byte[] data;
            if (href.startsWith("data:")) {
                int comma = href.indexOf(',');
                if (comma < 0 || href.substring(0, comma).indexOf("base64") < 0) continue;
                try {
                    data = Base64.decode(href.substring(comma + 1), Base64.DEFAULT);
                } catch (Throwable t) {
                    continue;
                }
            } else {
                Resp r = http(href, 512_000, "image/*,*/*;q=0.8");
                if (r == null) continue;
                data = r.data;
            }
            if (!usable(data, sizePx)) continue;
            int side = sideOf(data);
            if (side > bestSide) {
                best = data;
                bestSide = side;
            }
        }
        return best;
    }

    /** 把页面里的相对图标地址补全成绝对地址；data: 原样返回。 */
    private static String absolute(String baseUrl, String href) {
        if (href.startsWith("data:")) return href.length() > 64 ? href : null;
        String scheme = baseUrl.startsWith("http://") ? "http://" : "https://";
        String host = U.host(baseUrl);
        if (href.startsWith("//")) return scheme + href.substring(2);
        if (href.startsWith("http://") || href.startsWith("https://")) return href;
        if (href.startsWith("/")) return scheme + host + href;
        return baseUrl.endsWith("/") ? baseUrl + href : baseUrl + "/" + href;
    }

    // ------------------------------------------------------------------ 网络

    private static final class Resp {
        byte[] data;
        String type;
    }

    private static Resp http(String url, int maxBytes, String accept) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(6000);
            c.setReadTimeout(6000);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) RelayHub/1.1");
            c.setRequestProperty("Accept", accept);
            int code = c.getResponseCode();
            if (code < 200 || code >= 300) return null;
            Resp r = new Resp();
            r.type = c.getContentType();
            InputStream in = c.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() >= maxBytes) break;
            }
            in.close();
            r.data = out.toByteArray();
            return r.data.length == 0 ? null : r;
        } catch (Throwable t) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    // ------------------------------------------------------------------ 解码与圆裁

    /** 能否当作图标：非空、不是 HTML（很多 SPA 的 /favicon.ico 会回首页 HTML）、能解码且不小于 16px。 */
    private static boolean usable(byte[] b, int sizePx) {
        return decode(b, sizePx) != null;
    }

    private static int sideOf(byte[] b) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(b, 0, b.length, o);
            return Math.min(o.outWidth, o.outHeight);
        } catch (Throwable t) {
            return 0;
        }
    }

    private static Bitmap decode(byte[] b, int sizePx) {
        if (b == null || b.length < 64) return null;
        // HTML 兜底页（"<!DOCTYPE" / "<html"）直接判掉
        int i = 0;
        while (i < b.length && (b[i] == ' ' || b[i] == '\n' || b[i] == '\r' || b[i] == '\t')) i++;
        if (i < b.length && b[i] == '<') return null;
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(b, 0, b.length, o);
            int side = Math.min(o.outWidth, o.outHeight);
            if (side < 16) return null;
            BitmapFactory.Options d = new BitmapFactory.Options();
            d.inSampleSize = side > sizePx * 4 ? 4 : (side > sizePx * 2 ? 2 : 1);
            Bitmap bm = BitmapFactory.decodeByteArray(b, 0, b.length, d);
            if (bm == null || Math.min(bm.getWidth(), bm.getHeight()) < 16) {
                if (bm != null) bm.recycle();
                return null;
            }
            return bm;
        } catch (Throwable t) {
            return null;
        }
    }

    // ------------------------------------------------------------------ 缓存

    private static File cacheDir(Context ctx) {
        File d = new File(ctx.getFilesDir(), "favicons");
        if (!d.isDirectory() && !d.mkdirs()) return d;
        return d;
    }

    private static File cacheFile(Context ctx, String host) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < host.length() && sb.length() < 64; i++) {
            char ch = host.charAt(i);
            sb.append(Character.isLetterOrDigit(ch) || ch == '.' || ch == '-' ? ch : '_');
        }
        return new File(cacheDir(ctx), sb + ".bin");
    }

    private static byte[] readFile(File f) {
        try {
            InputStream in = new java.io.FileInputStream(f);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            return out.toByteArray();
        } catch (Throwable t) {
            return null;
        }
    }

    private static void saveFile(File f, byte[] data) {
        try {
            FileOutputStream out = new FileOutputStream(f);
            out.write(data);
            out.close();
        } catch (Throwable ignored) {
        }
    }
}
