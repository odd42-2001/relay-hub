package com.April.relayhub;

import org.json.JSONObject;

import java.util.UUID;

/** 一个中转站站点的配置。 */
public class Site {
    public String id = "";
    public String name = "";
    public String baseUrl = "";
    /** sk-xxx，用于 /v1/models 和 /v1/dashboard billing */
    public String apiKey = "";
    /** 系统访问令牌，用于 /api/user/self 的 Bearer */
    public String accessToken = "";
    /** 网页 Cookie（登录后复制），用于 /api/user/self */
    public String cookie = "";
    /** New-Api-User 头（用户 ID），可选 */
    public String userId = "";
    /** 站点面板登录令牌（JWT），用于 /api/v1/usage 逐条调用记录 */
    public String panelToken = "";
    /** 面板地址（可选）：留空用接口地址；接口在 api-xxx 子域、面板在主域时填这里 */
    public String panelUrl = "";
    /** auto / newapi / openai / openrouter */
    public String type = "auto";
    /** 官方 API 站没有面板接口，面板令牌免填。 */
    public boolean noPanel = false;
    /** 多少 quota 等于 1 个计费币种单位（默认 new-api 的 500000 = 1 美元） */
    public double quotaPerUnit = 500000.0;
    /** 计费币种：USD 或 CNY，决定余额/用量金额的单位 */
    public String currency = "USD";
    /** 强调色 */
    public int color = U.GREEN;
    public boolean enabled = true;
    /** 运行时实际可用的 base（协议可能被自动修正），不写入配置、不参与导入导出 */
    public String baseUsed = "";

    public static Site create(String name, String baseUrl) {
        Site s = new Site();
        s.id = UUID.randomUUID().toString().substring(0, 8);
        s.name = name;
        s.baseUrl = baseUrl;
        return s;
    }

    public Site copy() {
        Site s = new Site();
        s.id = id; s.name = name; s.baseUrl = baseUrl; s.apiKey = apiKey;
        s.accessToken = accessToken; s.cookie = cookie; s.userId = userId;
        s.panelToken = panelToken; s.panelUrl = panelUrl; s.noPanel = noPanel;
        s.type = type; s.quotaPerUnit = quotaPerUnit; s.color = color; s.enabled = enabled;
        s.currency = currency;
        return s;
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("id", id);
            o.put("name", name);
            o.put("baseUrl", baseUrl);
            o.put("apiKey", apiKey);
            o.put("accessToken", accessToken);
            o.put("cookie", cookie);
            o.put("userId", userId);
            o.put("panelToken", panelToken);
            o.put("noPanel", noPanel);
            o.put("panelUrl", panelUrl);
            o.put("type", type);
            o.put("quotaPerUnit", quotaPerUnit);
            o.put("currency", currency);
            o.put("color", color);
            o.put("enabled", enabled);
        } catch (Exception ignored) {
        }
        return o;
    }

    public static Site from(JSONObject o) {
        Site s = new Site();
        s.id = o.optString("id", "");
        if (s.id.isEmpty()) s.id = UUID.randomUUID().toString().substring(0, 8);
        s.name = o.optString("name", "未命名");
        s.baseUrl = o.optString("baseUrl", "");
        s.apiKey = Vault.open(o.optString("apiKey", ""));
        s.accessToken = Vault.open(o.optString("accessToken", ""));
        s.cookie = Vault.open(o.optString("cookie", ""));
        s.userId = o.optString("userId", "");
        s.panelToken = Vault.open(o.optString("panelToken", ""));
        s.noPanel = o.optBoolean("noPanel", false);
        s.panelUrl = o.optString("panelUrl", "");
        s.type = o.optString("type", "auto");
        s.quotaPerUnit = o.optDouble("quotaPerUnit", 500000.0);
        if (s.quotaPerUnit <= 0) s.quotaPerUnit = 500000.0;
        s.currency = o.optString("currency", "USD");
        if (!"CNY".equals(s.currency)) s.currency = "USD";
        s.color = o.optInt("color", U.GREEN);
        s.enabled = o.optBoolean("enabled", true);
        return s;
    }

    public String base() {
        String b = baseUrl == null ? "" : baseUrl.trim();
        while (b.endsWith("/")) b = b.substring(0, b.length() - 1);
        if (!b.isEmpty() && !b.startsWith("http://") && !b.startsWith("https://")) b = "https://" + b;
        return b;
    }

    public boolean hasCredential() {
        return !apiKey.isEmpty() || !accessToken.isEmpty() || !cookie.isEmpty();
    }

    /** 用户是否显式写了协议；没写时 base() 会自动补 https://，可安全回退 http:// */
    public boolean explicitScheme() {
        String b = baseUrl == null ? "" : baseUrl.trim();
        return b.startsWith("http://") || b.startsWith("https://");
    }

    /** 与 base() 相同，但把协议换成另一种，用于协议猜错时重试 */
    public String altBase() {
        String b = base();
        if (b.startsWith("https://")) return "http://" + b.substring(8);
        if (b.startsWith("http://")) return "https://" + b.substring(7);
        return b;
    }

    /** 面板接口基址：填了 panelUrl 就用它，否则同接口地址。 */
    public String panelBase() {
        if (panelUrl != null && !panelUrl.trim().isEmpty()) {
            String b = panelUrl.trim();
            while (b.endsWith("/")) b = b.substring(0, b.length() - 1);
            if (!b.startsWith("http://") && !b.startsWith("https://")) b = "https://" + b;
            return b;
        }
        return base();
    }

    /** 面板常见于主域 www：api.example.com → www.example.com。与 panelBase 相同则不产生候选。 */
    public String panelAltBase() {
        String b = panelBase();
        try {
            java.net.URI u = java.net.URI.create(b);
            String host = u.getHost();
            if (host == null || host.isEmpty()) return b;
            String reg = registrable(host);
            String want = "www." + reg;
            if (host.equalsIgnoreCase(want)) return b;
            String scheme = u.getScheme() == null ? "https" : u.getScheme();
            return scheme + "://" + want;
        } catch (Exception e) {
            return b;
        }
    }

    static String registrable(String host) {
        String[] p = host.split("\\.");
        if (p.length <= 2) return host;
        String last = p[p.length - 1];
        String second = p[p.length - 2];
        if (second.length() <= 3 && last.length() <= 3) {
            return p[p.length - 3] + "." + second + "." + last;
        }
        return second + "." + last;
    }
}
