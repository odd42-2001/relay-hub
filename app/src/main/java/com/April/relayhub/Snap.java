package com.April.relayhub;

import java.util.ArrayList;
import java.util.List;

/** 一次拉取得到的数据快照。 */
public class Snap {
    public String siteId = "";
    public long ts = 0;
    public boolean loading = false;
    public boolean ok = false;
    public String error = null;
    public int httpCode = 0;
    public long latencyMs = 0;

    /** 站点自报信息 */
    public String siteName = "";
    public String version = "";
    /** 识别出的平台：New API / One API / OpenRouter / 未知 */
    public String platform = "";
    /** 使用的数据来源说明，例如 "用户接口" / "计费接口" */
    public String source = "";

    /** Successful ACCOUNT authentication shape only; never credentials or request headers. */
    public enum AccountAuth { NONE, COOKIE, TOKEN_BEARER_USER, TOKEN_BEARER, TOKEN_RAW, TOKEN_COOKIE }
    public AccountAuth accountAuth = AccountAuth.NONE;

    /** Account currency. used is lifetime usage, NEVER a day or query-range total. */
    public double balance = Double.NaN;
    public double used = Double.NaN;
    public double total = Double.NaN;
    /** A bounded billing range is NOT lifetime used or a local-day value. */
    public double rangeUsed = Double.NaN;
    public String rangeLabel = "";
    public final DailyTime.Window requestDay = DailyTime.capture();

    /** 余额币种符号：$ 或 ¥ */
    public String currency = "$";

    /** 近 7 天每日用量（站点提供时才有） */
    public static class Day {
        public String date;      // yyyy-MM-dd
        public double cost;      // 当天消耗（原币种）
        public long requests; // -1 means unknown (not zero)
        /** 当天 token 用量；-1 表示站点没给这一项，不是 0。 */
        public long totalTok = -1;
        public long inTok = -1;
        public long outTok = -1;
        public long cacheRead = -1;
        public long cacheWrite = -1;
        public int costCoverage = 1;
        public int requestCoverage = 1;
        public int expectedCoverage = 1;

        public Day(String date, double cost, long requests) {
            this.date = date;
            this.cost = cost;
            this.requests = requests;
            costCoverage = isNum(cost) ? 1 : 0;
            requestCoverage = requests >= 0 ? 1 : 0;
        }
    }

    public List<Day> daily = new ArrayList<>();

    /** Lifetime request count; -1 is unavailable. */
    public long requestCount = -1;
    public long promptTokens = -1;
    public long completionTokens = -1;

    /** A declared source day. Only localToday(now) may enter the LOCAL today summary. */
    public double todayUsed = Double.NaN;
    public long todayRequests = -1;
    public String todayDate = "", todayZone = "", todayScope = "", todaySource = "";
    public String todayContextDate = "", todayContextZone = "";
    public String todayNote = "未提供完整的本地日统计";
    public String dailyDate = "", dailyZone = "", dailyScope = "", dailySource = "";
    public String dailyContextDate = "", dailyContextZone = "";
    public boolean dayExpired = false;

    public synchronized void setToday(double cost, long requests, DailyTime.Window context,
                                      String date, String zone, String scope, String source, String note) {
        todayUsed = cost;
        todayRequests = requests;
        todayDate = date;
        todayZone = zone;
        todayScope = scope;
        todaySource = source;
        todayContextDate = context.date;
        todayContextZone = context.zoneId;
        todayNote = note;
        dayExpired = false;
    }

    public synchronized void setDaily(List<Day> days, DailyTime.Window context, String zone,
                                      String scope, String source) {
        daily = new ArrayList<>(days);
        dailyContextDate = context.date;
        dailyContextZone = context.zoneId;
        dailyDate = context.inZone(zone).date;
        dailyZone = zone;
        dailyScope = scope;
        dailySource = source;
    }

    public synchronized boolean todayCurrent(DailyTime.Window now) {
        return now.date.equals(todayContextDate) && now.zoneId.equals(todayContextZone)
                && now.inZone(todayZone).date.equals(todayDate);
    }
    public synchronized boolean localToday(DailyTime.Window now) {
        return todayCurrent(now) && now.sameBounds(todayZone);
    }
    public synchronized boolean dailyCurrent(DailyTime.Window now) {
        return now.date.equals(dailyContextDate) && now.zoneId.equals(dailyContextZone)
                && now.inZone(dailyZone).date.equals(dailyDate);
    }

    /** Also called with auto refresh OFF and on resume. Lifetime/account data is untouched. */
    public synchronized boolean expireDay(DailyTime.Window now) {
        boolean changed = false;
        if (!todayContextDate.isEmpty() && !todayCurrent(now)) {
            todayUsed = Double.NaN;
            todayRequests = -1;
            promptTokens = completionTokens = -1;
            todayContextDate = todayContextZone = todayDate = todayZone = "";
            todayNote = "日期或时区已变化，待刷新";
            dayExpired = changed = true;
        }
        if (!dailyContextDate.isEmpty() && !dailyCurrent(now)) {
            daily = new ArrayList<>();
            dailyContextDate = dailyContextZone = dailyDate = dailyZone = "";
            dayExpired = changed = true;
        }
        return changed;
    }

    public String periodLabel(DailyTime.Window now) {
        if (!todayCurrent(now)) return "今日（本地）";
        return localToday(now) ? "今日（本地）" : todayDate + "（" + DailyTime.basisLabel(todayZone) + "）";
    }
    public String todayHint(DailyTime.Window now) {
        if (!todayCurrent(now)) return dayExpired ? "日期或时区已变化，待刷新" : todayNote;
        return todaySource + " · " + ("ACCOUNT".equals(todayScope) ? "账户" : "API Key")
                + " · " + DailyTime.basisLabel(todayZone) + " · " + todayNote;
    }

    public int modelCount = -1;
    public List<String> models = new ArrayList<>();

    /** 明细字段（键值对），详情页展示 */
    public List<String[]> facts = new ArrayList<>();
    /** 最近调用日志 */
    public List<String[]> logs = new ArrayList<>();
    /** 逐条日志（结构化）：时间、模型、输入 token、输出 token、额度文本。 */
    public List<String[]> logRows = new ArrayList<>();
    /** 日志拉取失败原因；null 表示正常 */
    public String logsFail = null;

    public String raw = "";

    public double usedRatio() {
        if (!isNum(balance) || !isNum(used)) return 0;
        double b = balance;
        double u = used;
        double t = b + u;
        if (t <= 0) return 0;
        return Math.max(0, Math.min(1, u / t));
    }

    public static boolean isNum(double d) {
        return !Double.isNaN(d) && !Double.isInfinite(d);
    }

    public String statusText() {
        if (loading) return "刷新中";
        if (ok) return "已连接";
        return "异常";
    }
}
