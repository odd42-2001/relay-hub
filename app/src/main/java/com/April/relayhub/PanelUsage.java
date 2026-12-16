package com.April.relayhub;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/** 中转站面板 /api/v1/usage 的逐条调用记录。纯 JVM，无 Android 依赖，便于单测。 */
public final class PanelUsage {
    private PanelUsage() {}

    /** 一次 API 调用。未知字段保持 -1 / NaN，绝不补 0。 */
    public static final class Item {
        public long timeMs = -1;
        public String model = "";
        public String keyName = "";
        public String group = "";
        public long inTok = -1;
        public long outTok = -1;
        public long cacheRead = -1;
        public long cacheWrite = -1;
        public double actualCost = Double.NaN;
        public double totalCost = Double.NaN;
        public double multiplier = Double.NaN;
        public long durationMs = -1;
        public long firstTokenMs = -1;
    }

    /** 一页结果。total / pages 缺省为 -1。 */
    public static final class Page {
        public final List<Item> items = new ArrayList<>();
        public long total = -1;
        public int page = 1;
        public int pageSize = 0;
        public int pages = -1;
        public String error;
        /** 返回体不是 JSON（多半是把 API 子域当成了面板地址） */
        public boolean notJson;
        public int httpCode = 0;
        public boolean ok() { return error == null; }
    }

    /** 一小时的聚合桶。 */
    public static final class Hour {
        public String date = "";
        public int hour = -1;
        public int requests;
        public long inTok;
        public long outTok;
        public long cacheRead;
        public long cacheWrite;
        public double cost;
        public boolean hasIn, hasOut, hasCache, hasCost;
        public long firstMs = -1;
        public long lastMs = -1;

        public long tokens() {
            long t = 0;
            if (hasIn) t += inTok;
            if (hasOut) t += outTok;
            if (hasCache) t += cacheRead + cacheWrite;
            return t;
        }
        public boolean hasTokens() { return hasIn || hasOut || hasCache; }
        public String label() { return String.format(Locale.US, "%02d:00", hour); }
    }

    /** 解析响应体；结构不认识时返回带 error 的 Page。 */
    public static Page parse(String body) {
        Page p = new Page();
        JSONObject root;
        try { root = new JSONObject(body); }
        catch (Exception e) { p.error = "返回不是 JSON"; p.notJson = true; return p; }
        int code = root.optInt("code", -1);
        if (code != 0) {
            String msg = root.optString("message", "");
            p.error = msg.isEmpty() ? ("接口返回 code=" + code) : msg;
            return p;
        }
        JSONObject data = root.optJSONObject("data");
        JSONArray items = data == null ? null : data.optJSONArray("items");
        if (items == null) { p.error = "没有 items 列表"; return p; }
        if (data != null) {
            p.total = optLong(data, "total", -1);
            p.page = (int) Math.max(0, optLong(data, "page", 1));
            p.pageSize = (int) Math.max(0, optLong(data, "page_size", 0));
            p.pages = (int) optLong(data, "pages", -1);
        }
        for (int i = 0; i < items.length(); i++) {
            JSONObject o = items.optJSONObject(i);
            if (o == null) continue;
            Item it = new Item();
            it.timeMs = parseTime(o.optString("created_at", ""));
            it.model = o.optString("model", "");
            it.inTok = optLong(o, "input_tokens", -1);
            it.outTok = optLong(o, "output_tokens", -1);
            it.cacheRead = optLong(o, "cache_read_tokens", -1);
            it.cacheWrite = optLong(o, "cache_creation_tokens", -1);
            it.durationMs = optLong(o, "duration_ms", -1);
            it.firstTokenMs = optLong(o, "first_token_ms", -1);
            it.actualCost = optDouble(o, "actual_cost");
            it.totalCost = optDouble(o, "total_cost");
            it.multiplier = optDouble(o, "rate_multiplier");
            JSONObject k = o.optJSONObject("api_key");
            if (k != null) it.keyName = k.optString("name", "");
            JSONObject g = o.optJSONObject("group");
            if (g != null) it.group = g.optString("name", "");
            p.items.add(it);
        }
        return p;
    }

    static long optLong(JSONObject o, String k, long def) {
        if (!o.has(k) || o.isNull(k)) return def;
        Object v = o.opt(k);
        if (v instanceof Number) return ((Number) v).longValue();
        try { return Long.parseLong(String.valueOf(v).trim()); } catch (Exception e) { return def; }
    }

    static double optDouble(JSONObject o, String k) {
        if (!o.has(k) || o.isNull(k)) return Double.NaN;
        Object v = o.opt(k);
        if (v instanceof Number) {
            double d = ((Number) v).doubleValue();
            return Double.isFinite(d) ? d : Double.NaN;
        }
        try {
            double d = Double.parseDouble(String.valueOf(v).trim());
            return Double.isFinite(d) ? d : Double.NaN;
        } catch (Exception e) { return Double.NaN; }
    }

    /** 站点返回 ISO-8601 带时区偏移；解析失败返回 -1。 */
    static long parseTime(String s) {
        if (s == null || s.isEmpty()) return -1;
        try { return java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli(); }
        catch (Exception ignored) { }
        try { return java.time.Instant.parse(s).toEpochMilli(); }
        catch (Exception ignored) { }
        return -1;
    }

    /** 按本地时区把逐条记录聚合成小时桶，按时间升序；时间无效的记录跳过。 */
    public static List<Hour> hourly(List<Item> items, TimeZone zone) {
        TimeZone z = zone == null ? TimeZone.getDefault() : zone;
        Map<String, Hour> map = new LinkedHashMap<>();
        Calendar c = Calendar.getInstance(z, Locale.US);
        List<Item> sorted = new ArrayList<>(items);
        java.util.Collections.sort(sorted, new java.util.Comparator<Item>() {
            @Override public int compare(Item a, Item b) { return Long.compare(a.timeMs, b.timeMs); }
        });
        for (Item it : sorted) {
            if (it.timeMs < 0) continue;
            c.setTimeInMillis(it.timeMs);
            int hour = c.get(Calendar.HOUR_OF_DAY);
            String date = String.format(Locale.US, "%04d-%02d-%02d",
                    c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
            String key = date + "#" + hour;
            Hour h = map.get(key);
            if (h == null) {
                h = new Hour();
                h.date = date;
                h.hour = hour;
                map.put(key, h);
            }
            h.requests++;
            if (h.firstMs < 0 || it.timeMs < h.firstMs) h.firstMs = it.timeMs;
            if (it.timeMs > h.lastMs) h.lastMs = it.timeMs;
            if (it.inTok >= 0) { h.inTok += it.inTok; h.hasIn = true; }
            if (it.outTok >= 0) { h.outTok += it.outTok; h.hasOut = true; }
            if (it.cacheRead >= 0 || it.cacheWrite >= 0) {
                h.cacheRead += Math.max(0, it.cacheRead);
                h.cacheWrite += Math.max(0, it.cacheWrite);
                h.hasCache = true;
            }
            if (!Double.isNaN(it.actualCost)) { h.cost += it.actualCost; h.hasCost = true; }
        }
        return new ArrayList<>(map.values());
    }

    /** 逐条记录求和，用于「今天」头部汇总。 */
    public static Totals totals(List<Item> items) {
        Totals t = new Totals();
        for (Item it : items) {
            t.requests++;
            if (it.inTok >= 0) { t.inTok += it.inTok; t.hasIn = true; }
            if (it.outTok >= 0) { t.outTok += it.outTok; t.hasOut = true; }
            if (it.cacheRead >= 0 || it.cacheWrite >= 0) {
                t.cacheRead += Math.max(0, it.cacheRead);
                t.cacheWrite += Math.max(0, it.cacheWrite);
                t.hasCache = true;
            }
            if (!Double.isNaN(it.actualCost)) { t.cost += it.actualCost; t.hasCost = true; }
        }
        return t;
    }

    public static final class Totals {
        public int requests;
        public long inTok;
        public long outTok;
        public long cacheRead;
        public long cacheWrite;
        public double cost;
        public boolean hasIn, hasOut, hasCache, hasCost;
        public long tokens() {
            long t = 0;
            if (hasIn) t += inTok;
            if (hasOut) t += outTok;
            if (hasCache) t += cacheRead + cacheWrite;
            return t;
        }
        public boolean hasTokens() { return hasIn || hasOut || hasCache; }
    }
}
