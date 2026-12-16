package com.April.relayhub;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 近 7 天使用记录的纯 Java 汇总：把若干站点的分日数据合成「每天一行」。
 *
 * 规则与首页一致，不另造口径：
 * - 任何站点能证明是本地日边界就用本地日，否则退回「站点日」并带标记；
 * - 账户口径优先，绝不把账户和 Key 口径混在一起相加；
 * - 缺项保持 NaN / -1，界面据此不显示，绝不当成 0；
 * - 多币种各自累加，不做任何汇率换算。
 */
public final class UsageReport {

    private UsageReport() {}

    /** 一天的数字。未知一律 NaN / -1。 */
    public static final class Cell {
        public final Map<String, Double> costs = new LinkedHashMap<>();
        public long requests = -1;
        public int requestSites;
        public long tokens = -1;
        public int tokenSites;
        public long inTok = -1, outTok = -1, cacheRead = -1, cacheWrite = -1;
        public int sites;

        public boolean anyCost() { return !costs.isEmpty(); }

        void addCost(String sym, double v) {
            Double old = costs.get(sym);
            costs.put(sym, (old == null ? 0 : old) + v);
        }
    }

    public static final class Report {
        /** 7 行，从最早到最近。 */
        public final List<Row> rows = new ArrayList<>();
        public final Cell total = new Cell();
        public double peak = Double.NaN;
        public String peakDate = "";
        public String peakSym = "";
        /** 用到的日界是站点日（不是设备本地日）时为 true。 */
        public boolean siteDay;
        /** 实际计入的账户口径：ACCOUNT / KEY。 */
        public String scope = "ACCOUNT";
        /** 所选站点数、真正提供分日数据的站点数。 */
        public int chosen;
        public int included;
        /** 7 天里有消耗 / 请求 / token 的天数，用来说明覆盖。 */
        public int daysCost, daysRequests, daysTokens;
        /** 每天平均消耗，仅单一币种时有意义。 */
        public double dailyAverage = Double.NaN;

        public boolean anyCost() { return !total.costs.isEmpty(); }
    }

    public static final class Row {
        public String date = "";
        public final Cell cell = new Cell();
        /** 这一天里每个站点各自的数字，供点进某天看明细；没有数据的站点不会出现。 */
        public final Map<Snap, Cell> bySite = new LinkedHashMap<>();
    }

    public static Report build(List<Snap> snaps, DailyTime.Window now) {
        Report out = new Report();
        out.chosen = snaps == null ? 0 : snaps.size();
        if (snaps == null || snaps.isEmpty()) {
            for (String date : now.sevenDates()) {
                Row row = new Row();
                row.date = date;
                out.rows.add(row);
            }
            return out;
        }

        boolean localOk = false;
        for (Snap snap : snaps) {
            if (snap == null || !snap.ok || !snap.dailyCurrent(now)) continue;
            if (now.sameBounds(snap.dailyZone)) { localOk = true; break; }
        }
        out.siteDay = !localOk;

        boolean anyAccount = false;
        for (Snap snap : snaps) {
            if (snap == null || !snap.ok || !snap.dailyCurrent(now)) continue;
            if (now.sameBounds(snap.dailyZone) != localOk) continue;
            if ("ACCOUNT".equals(snap.dailyScope)) { anyAccount = true; break; }
        }
        out.scope = anyAccount ? "ACCOUNT" : "KEY";

        int n = 0;
        for (Snap snap : snaps) {
            if (snap == null || !snap.ok || !snap.dailyCurrent(now)) continue;
            if (now.sameBounds(snap.dailyZone) != localOk) continue;
            if (!out.scope.equals(snap.dailyScope)) continue;
            n++;
        }
        out.included = n;

        for (String date : now.sevenDates()) {
            Row row = new Row();
            row.date = date;
            Cell cell = row.cell;
            int inN = 0, outN = 0, crN = 0, cwN = 0;
            long inSum = 0, outSum = 0, crSum = 0, cwSum = 0;
            for (Snap snap : snaps) {
                if (snap == null || !snap.ok || !snap.dailyCurrent(now)) continue;
                if (now.sameBounds(snap.dailyZone) != localOk) continue;
                if (!out.scope.equals(snap.dailyScope)) continue;
                Snap.Day day = null;
                for (Snap.Day d : snap.daily) if (date.equals(d.date)) { day = d; break; }
                if (day == null) continue;
                boolean used = false;
                Cell own = new Cell();
                own.sites = 1;
                if (Snap.isNum(day.cost)) {
                    cell.addCost(sym(snap), day.cost);
                    own.addCost(sym(snap), day.cost);
                    used = true;
                }
                if (day.requests >= 0) {
                    cell.requests = (cell.requests < 0 ? 0 : cell.requests) + day.requests;
                    cell.requestSites++;
                    own.requests = day.requests;
                    own.requestSites = 1;
                    used = true;
                }
                if (day.totalTok >= 0) {
                    cell.tokens = (cell.tokens < 0 ? 0 : cell.tokens) + day.totalTok;
                    cell.tokenSites++;
                    own.tokens = day.totalTok;
                    own.tokenSites = 1;
                    used = true;
                }
                own.inTok = day.inTok;
                own.outTok = day.outTok;
                own.cacheRead = day.cacheRead;
                own.cacheWrite = day.cacheWrite;
                if (day.inTok >= 0) { inSum += day.inTok; inN++; }
                if (day.outTok >= 0) { outSum += day.outTok; outN++; }
                if (day.cacheRead >= 0) { crSum += day.cacheRead; crN++; }
                if (day.cacheWrite >= 0) { cwSum += day.cacheWrite; cwN++; }
                if (used) {
                    cell.sites++;
                    row.bySite.put(snap, own);
                }
            }
            // 明细只在每个提供 token 的站点都给了该字段时才显示合计，避免少算当成总数
            if (cell.tokenSites > 0) {
                if (inN == cell.tokenSites) cell.inTok = inSum;
                if (outN == cell.tokenSites) cell.outTok = outSum;
                if (crN == cell.tokenSites) cell.cacheRead = crSum;
                if (cwN == cell.tokenSites) cell.cacheWrite = cwSum;
            }
            out.rows.add(row);

            for (Map.Entry<String, Double> e : cell.costs.entrySet()) {
                out.total.addCost(e.getKey(), e.getValue());
            }
            if (cell.requests >= 0)
                out.total.requests = (out.total.requests < 0 ? 0 : out.total.requests) + cell.requests;
            if (cell.tokens >= 0)
                out.total.tokens = (out.total.tokens < 0 ? 0 : out.total.tokens) + cell.tokens;
            if (cell.anyCost()) out.daysCost++;
            if (cell.requestSites > 0) out.daysRequests++;
            if (cell.tokenSites > 0) out.daysTokens++;
        }

        if (out.total.costs.size() == 1) {
            String sym = out.total.costs.keySet().iterator().next();
            double sum = 0;
            int days = 0;
            for (Row row : out.rows) {
                Double v = row.cell.costs.get(sym);
                if (v == null) continue;
                sum += v;
                days++;
                if (!Snap.isNum(out.peak) || v > out.peak) {
                    out.peak = v;
                    out.peakDate = row.date;
                    out.peakSym = sym;
                }
            }
            if (days > 0) out.dailyAverage = sum / days;
        }
        return out;
    }

    private static String sym(Snap snap) {
        return snap.currency == null || snap.currency.isEmpty() ? "$" : snap.currency;
    }
}
