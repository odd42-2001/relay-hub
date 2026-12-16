package com.April.relayhub;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 站点配置持久化（SharedPreferences，JSON）。 */
public class Store {
    private static final String SP = "relayhub";
    private static final String K_SITES = "sites";
    private static final String K_REFRESH = "refresh_sec";
    private static final String K_QUOTA_UNIT = "default_quota_unit";
    private static final String K_THEME = "theme_mode";
    private static final String K_RATE = "cny_per_usd";

    private final SharedPreferences sp;

    public Store(Context c) {
        sp = c.getSharedPreferences(SP, Context.MODE_PRIVATE);
    }

    public synchronized List<Site> sites() {
        // 缓存：加密字段解一次就够，每秒刷新不能反复走 Keystore（几十毫秒级，会把主线程拖死）
        String raw = sp.getString(K_SITES, "");
        if (raw == null) raw = "";
        if (sig != null && sig.equals(raw)) return copies(cached);
        List<Site> list = new ArrayList<Site>();
        if (!raw.isEmpty()) {
            try {
                JSONArray arr = new JSONArray(raw);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o != null) list.add(Site.from(o));
                }
            } catch (Exception ignored) {
            }
        }
        sig = raw;
        cached = copies(list);
        return copies(list);
    }

    /** 上次解析用的原始串与结果，供 sites() 复用。 */
    private String sig = null;
    private List<Site> cached = new ArrayList<Site>();

    private static List<Site> copies(List<Site> src) {
        List<Site> out = new ArrayList<Site>(src.size());
        for (Site s : src) out.add(s == null ? null : s.copy());
        return out;
    }

    public void save(List<Site> list) {
        java.util.Map<String, JSONObject> old = oldById();
        JSONArray arr = new JSONArray();
        for (Site s : list) {
            JSONObject o = sealedJson(s);
            JSONObject prev = old.get(s == null ? "" : s.id);
            if (prev != null) keepPlainbacked(o, prev);
            arr.put(o);
        }
        sp.edit().putString(K_SITES, arr.toString()).apply();
    }

    /** 已存记录按 id 索引（原样 JSON，用于避免把密文覆盖成空）。 */
    private java.util.Map<String, JSONObject> oldById() {
        java.util.Map<String, JSONObject> out = new java.util.HashMap<String, JSONObject>();
        String raw = sp.getString(K_SITES, "");
        if (raw == null || raw.isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("id", "");
                if (!id.isEmpty()) out.put(id, o);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    /** 新值空、旧值是本机解不开的密文时保留旧密文（只有真丢失才兜底，用户主动清空仍生效）。 */
    private static void keepPlainbacked(JSONObject now, JSONObject prev) {
        String[] keys = {"apiKey", "accessToken", "cookie", "panelToken"};
        for (String k : keys) {
            String cur = now.optString(k, "");
            if (!cur.isEmpty()) continue;
            String old = prev.optString(k, "");
            if (old.isEmpty() || !Vault.lost(old)) continue;
            try {
                now.put(k, old);
            } catch (Exception ignored) {
            }
        }
    }

    /** 落盘用：敏感字段用 Keystore 密钥加密后再写。 */
    private static JSONObject sealedJson(Site s) {
        JSONObject o = s.toJson();
        try {
            o.put("apiKey", Vault.seal(s.apiKey));
            o.put("accessToken", Vault.seal(s.accessToken));
            o.put("cookie", Vault.seal(s.cookie));
            o.put("panelToken", Vault.seal(s.panelToken));
        } catch (Exception ignored) {
        }
        return o;
    }

    /** 旧版明文迁移：先自检加密可用，再整体重写为密文；返回迁移的站点数。 */
    public int migrateSecrets() {
        String raw = sp.getString(K_SITES, "");
        if (raw == null || raw.isEmpty()) return 0;
        // 本机加密不可用时不做任何改动，继续用明文，绝不把凭据写空
        if (!Vault.usable()) {
            android.util.Log.w("Store", "keystore unavailable; keep plaintext sites untouched");
            return 0;
        }
        try {
            JSONArray arr = new JSONArray(raw);
            List<Site> list = new ArrayList<Site>();
            int changed = 0;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                list.add(Site.from(o));
                if (plain(o, "apiKey") || plain(o, "accessToken")
                        || plain(o, "cookie") || plain(o, "panelToken")) changed++;
            }
            if (changed > 0) save(list);
            return changed;
        } catch (Exception e) {
            return 0;
        }
    }

    private static boolean plain(JSONObject o, String key) {
        String v = o.optString(key, "");
        return !v.isEmpty() && !Vault.isSealed(v);
    }

    public void upsert(Site s) {
        List<Site> list = sites();
        boolean found = false;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id.equals(s.id)) {
                list.set(i, s);
                found = true;
                break;
            }
        }
        if (!found) list.add(s);
        save(list);
    }

    public void remove(String id) {
        List<Site> list = sites();
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i).id.equals(id)) list.remove(i);
        }
        save(list);
    }

    public int refreshSec() {
        return sp.getInt(K_REFRESH, 0);
    }

    public void setRefreshSec(int sec) {
        sp.edit().putInt(K_REFRESH, sec).apply();
    }

    /** 0 跟随系统 / 1 深色 / 2 浅色；液态玻璃已下线，旧值 3 回落到跟随系统。 */
    public int themeMode() {
        int m = sp.getInt(K_THEME, 0);
        return m == 1 || m == 2 ? m : 0;
    }

    public void setThemeMode(int mode) {
        sp.edit().putInt(K_THEME, mode).apply();
    }

    public double defaultQuotaUnit() {
        return sp.getFloat(K_QUOTA_UNIT, 500000f);
    }

    public void setDefaultQuotaUnit(double v) {
        sp.edit().putFloat(K_QUOTA_UNIT, (float) v).apply();
    }

    /** 1 美元折合多少人民币，用于把多币种站点统一折算到同一个基准显示。 */
    public double cnyPerUsd() {
        return sp.getFloat(K_RATE, 7.2f);
    }

    public void setCnyPerUsd(double v) {
        sp.edit().putFloat(K_RATE, (float) v).apply();
    }

    public String exportJson() {
        return exportJson(null);
    }

    /** 导出站点配置、设置与当前展示数据（不含任何响应原文）。 */
    public String exportJson(java.util.Map<String, Snap> data) {
        JSONArray arr = new JSONArray();
        for (Site s : sites()) arr.put(s.toJson());
        try {
            JSONObject root = new JSONObject();
            root.put("app", "relayhub");
            root.put("version", 2);
            root.put("exportedAt", new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm",
                    java.util.Locale.US).format(new java.util.Date()));
            root.put("sites", arr);
            JSONObject settings = new JSONObject();
            settings.put("refreshSec", refreshSec());
            settings.put("themeMode", themeMode());
            settings.put("quotaUnit", defaultQuotaUnit());
            settings.put("cnyPerUsd", cnyPerUsd());
            root.put("settings", settings);
            if (data != null && !data.isEmpty()) {
                JSONObject bag = new JSONObject();
                for (java.util.Map.Entry<String, Snap> e : data.entrySet()) {
                    JSONObject o = snapJson(e.getValue());
                    if (o != null) bag.put(e.getKey(), o);
                }
                if (bag.length() > 0) root.put("data", bag);
            }
            return root.toString(2);
        } catch (Exception e) {
            return "{}";
        }
    }

    private static String nz(String v) { return v == null ? "" : v; }

    private static void putNum(JSONObject o, String key, double v) throws Exception {
        if (Snap.isNum(v)) o.put(key, v);
    }

    private static double optNum(JSONObject o, String key) {
        if (!o.has(key)) return Double.NaN;
        double v = o.optDouble(key, Double.NaN);
        return Snap.isNum(v) ? v : Double.NaN;
    }

    private static JSONObject snapJson(Snap s) {
        if (s == null || !s.ok) return null;
        try {
            JSONObject o = new JSONObject();
            o.put("ok", true);
            o.put("ts", s.ts);
            o.put("currency", nz(s.currency).isEmpty() ? "$" : s.currency);
            o.put("platform", nz(s.platform));
            o.put("source", nz(s.source));
            putNum(o, "balance", s.balance);
            putNum(o, "used", s.used);
            putNum(o, "total", s.total);
            o.put("requestCount", s.requestCount);
            o.put("modelCount", s.modelCount);
            putNum(o, "todayUsed", s.todayUsed);
            o.put("todayRequests", s.todayRequests);
            o.put("todayDate", nz(s.todayDate));
            o.put("todayZone", nz(s.todayZone));
            o.put("todayScope", nz(s.todayScope));
            o.put("todaySource", nz(s.todaySource));
            o.put("todayNote", nz(s.todayNote));
            o.put("todayContextDate", nz(s.todayContextDate));
            o.put("todayContextZone", nz(s.todayContextZone));
            o.put("dailyDate", nz(s.dailyDate));
            o.put("dailyZone", nz(s.dailyZone));
            o.put("dailyScope", nz(s.dailyScope));
            o.put("dailySource", nz(s.dailySource));
            o.put("dailyContextDate", nz(s.dailyContextDate));
            o.put("dailyContextZone", nz(s.dailyContextZone));
            JSONArray days = new JSONArray();
            for (Snap.Day d : s.daily) {
                if (d == null || d.date == null) continue;
                JSONObject x = new JSONObject();
                x.put("date", d.date);
                putNum(x, "cost", d.cost);
                x.put("requests", d.requests);
                days.put(x);
            }
            if (days.length() > 0) o.put("daily", days);
            return o;
        } catch (Exception e) {
            return null;
        }
    }

    private static Snap snapFrom(JSONObject o) {
        try {
            Snap s = new Snap();
            s.ok = o.optBoolean("ok", false);
            s.ts = o.optLong("ts", 0);
            s.currency = o.optString("currency", "$");
            s.platform = o.optString("platform", "");
            s.source = o.optString("source", "");
            s.balance = optNum(o, "balance");
            s.used = optNum(o, "used");
            s.total = optNum(o, "total");
            s.requestCount = o.optLong("requestCount", -1);
            s.modelCount = o.optInt("modelCount", -1);
            s.todayUsed = optNum(o, "todayUsed");
            s.todayRequests = o.optLong("todayRequests", -1);
            s.todayDate = o.optString("todayDate", "");
            s.todayZone = o.optString("todayZone", "");
            s.todayScope = o.optString("todayScope", "");
            s.todaySource = o.optString("todaySource", "");
            s.todayNote = o.optString("todayNote", "未提供完整的本地日统计");
            s.todayContextDate = o.optString("todayContextDate", "");
            s.todayContextZone = o.optString("todayContextZone", "");
            s.dailyDate = o.optString("dailyDate", "");
            s.dailyZone = o.optString("dailyZone", "");
            s.dailyScope = o.optString("dailyScope", "");
            s.dailySource = o.optString("dailySource", "");
            s.dailyContextDate = o.optString("dailyContextDate", "");
            s.dailyContextZone = o.optString("dailyContextZone", "");
            JSONArray days = o.optJSONArray("daily");
            if (days != null) {
                for (int i = 0; i < days.length(); i++) {
                    JSONObject x = days.optJSONObject(i);
                    if (x == null) continue;
                    String date = x.optString("date", "");
                    if (date.isEmpty()) continue;
                    s.daily.add(new Snap.Day(date, optNum(x, "cost"), x.optLong("requests", -1)));
                }
            }
            return s;
        } catch (Exception e) {
            return null;
        }
    }

    public int importJson(String text) throws Exception {
        return importJson(text, null);
    }

    /** @return 导入的条数；restored 非空时同时回填备份中的展示数据 */
    public int importJson(String text, java.util.Map<String, Snap> restored) throws Exception {
        JSONObject root = new JSONObject(text);
        JSONArray arr = root.optJSONArray("sites");
        if (arr == null) throw new Exception("缺少 sites 字段");
        List<Site> cur = sites();
        int n = 0;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            Site s = Site.from(o);
            boolean replaced = false;
            for (int j = 0; j < cur.size(); j++) {
                if (cur.get(j).id.equals(s.id) || cur.get(j).baseUrl.equals(s.baseUrl)) {
                    cur.set(j, s);
                    replaced = true;
                    break;
                }
            }
            if (!replaced) cur.add(s);
            n++;
        }
        save(cur);
        JSONObject settings = root.optJSONObject("settings");
        if (settings != null) {
            if (settings.has("refreshSec")) {
                int sec = Math.max(0, Math.min(3600, settings.optInt("refreshSec", 0)));
                sp.edit().putInt(K_REFRESH, sec).apply();
            }
            if (settings.has("quotaUnit")) {
                double q = settings.optDouble("quotaUnit", 500000);
                if (q > 0) sp.edit().putFloat(K_QUOTA_UNIT, (float) q).apply();
            }
            if (settings.has("cnyPerUsd")) {
                double r = settings.optDouble("cnyPerUsd", 7.2);
                if (r > 0) sp.edit().putFloat(K_RATE, (float) r).apply();
            }
            if (settings.has("themeMode")) {
                int m = settings.optInt("themeMode", 0);
                sp.edit().putInt(K_THEME, m == 1 || m == 2 ? m : 0).apply();
            }
        }
        if (restored != null) {
            JSONObject data = root.optJSONObject("data");
            if (data != null) {
                java.util.Iterator<String> keys = data.keys();
                while (keys.hasNext()) {
                    String id = keys.next();
                    JSONObject o = data.optJSONObject(id);
                    if (o == null) continue;
                    Snap snap = snapFrom(o);
                    if (snap != null) restored.put(id, snap);
                }
            }
        }
        return n;
    }
}
