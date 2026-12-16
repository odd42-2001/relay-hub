package com.April.relayhub;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Pure Java adapters and aggregation. Unknown is NaN / -1 throughout, including empty pages. */
public final class DailyStats {
    private DailyStats() {}
    public static double number(Object value) {
        if (value == null) return Double.NaN;
        try {
            double d = Double.parseDouble(value.toString().replace("$", "").replace(",", "").trim());
            return Snap.isNum(d) && d >= 0 ? d : Double.NaN;
        } catch (Exception e) { return Double.NaN; }
    }
    public static long count(Object value) {
        double d = number(value);
        return Snap.isNum(d) && d < Long.MAX_VALUE && d == Math.rint(d) ? (long) d : -1;
    }
    private static String text(Object value) { return value == null ? "" : value.toString(); }
    private static double cost(Map<String, Object> row) {
        double d = number(row.get("actual_cost"));
        return Snap.isNum(d) ? d : number(row.get("cost"));
    }
    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> rows(Object value) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (value instanceof List<?>) for (Object o : (List<?>) value)
            if (o instanceof Map<?, ?>) out.add((Map<String, Object>) o);
        return out;
    }
    public static String basis(Map<String, Object> payload, DailyTime.Window request, String fallback) {
        String id = text(payload.get("timezone"));
        if (id.isEmpty()) id = text(payload.get("time_zone"));
        if ("local".equalsIgnoreCase(id) || "device".equalsIgnoreCase(id)) return request.zoneId;
        if (id.isEmpty()) return fallback;
        java.util.TimeZone z = DailyTime.knownZone(id);
        return z == null ? DailyTime.SITE : z.getID();
    }

    /** Date-only buckets require an exact date. Missing dates/fields NEVER imply zero. */
    public static boolean usage(Snap snap, Map<String, Object> payload,
                                DailyTime.Window request, boolean restrictedUtcDate) {
        String zone = basis(payload, request, restrictedUtcDate ? "UTC" : DailyTime.SITE);
        DailyTime.Window period = request.inZone(zone);
        List<String> window = period.sevenDates();
        TreeMap<String, Snap.Day> byDate = new TreeMap<>();
        boolean pageComplete = !"true".equalsIgnoreCase(text(payload.get("has_more")))
                && text(payload.get("next_page")).isEmpty()
                && text(payload.get("next_page_token")).isEmpty();
        Set<String> duplicate = new HashSet<>();
        for (Map<String, Object> row : rows(payload.get("daily_usage"))) {
            String date = text(row.get("date"));
            if (!DailyTime.validDate(date) || !window.contains(date)) continue;
            if (!basis(row, request, zone).equals(zone)) continue;
            if (byDate.containsKey(date)) duplicate.add(date);
            Snap.Day day = new Snap.Day(date, pageComplete ? cost(row) : Double.NaN,
                    pageComplete ? count(row.get("requests")) : -1);
            if (pageComplete) {
                // 分日 token 只有整页完整时才可信；缺项保持 -1，界面上不写 0
                day.totalTok = count(row.get("total_tokens"));
                day.inTok = count(row.get("input_tokens"));
                day.outTok = count(row.get("output_tokens"));
                day.cacheRead = count(row.get("cache_read_tokens"));
                day.cacheWrite = count(row.get("cache_write_tokens"));
                if (day.totalTok < 0 && day.inTok >= 0 && day.outTok >= 0)
                    day.totalTok = day.inTok + day.outTok;
            }
            byDate.put(date, day);
        }
        // Zero-suppression is accepted only with an explicit complete coverage declaration.
        // Ordinary sparse daily_usage arrays (including []) never get this treatment.
        if (payload.get("daily_usage") instanceof List<?> && pageComplete
                && Boolean.TRUE.equals(payload.get("daily_usage_complete"))
                && Boolean.TRUE.equals(payload.get("missing_days_are_zero"))) {
            String from = text(payload.get("start_date")), until = text(payload.get("end_date"));
            if (DailyTime.validDate(from) && DailyTime.validDate(until)) {
                for (String date : window) if (date.compareTo(from) >= 0 && date.compareTo(until) < 0
                        && !byDate.containsKey(date)) byDate.put(date, new Snap.Day(date, 0, 0));
            }
        }
        // Multiple buckets with one date can overlap (models / pages); don't silently sum or pick last.
        for (String date : duplicate) byDate.put(date, new Snap.Day(date, Double.NaN, -1));
        if (!byDate.isEmpty()) {
            snap.setDaily(new ArrayList<>(byDate.values()), request, zone, "KEY", "/v1/usage daily_usage");
            Snap.Day today = byDate.get(period.date);
            if (today != null) snap.setToday(today.cost, today.requests, request, today.date, zone,
                    "KEY", "/v1/usage daily_usage", "仅明确分日字段；缺项不计为0");
        }

        // Legacy /v1/usage date= uses UTC. A days=7 total is never today's or lifetime usage.
        String dated = text(payload.get("date"));
        boolean restricted = restrictedUtcDate || (DailyTime.validDate(dated) && dated.equals(period.date));
        boolean complete = pageComplete;
        if (restricted && complete && byDate.isEmpty()) {
            if (restrictedUtcDate && !period.date.equals(request.inZone("UTC").date))
                return false; // a declared non-UTC API used a different calendar date than the query
            // An echoed date that conflicts with the query is not evidence for that query's day.
            if (!dated.isEmpty() && !dated.equals(period.date)) return !byDate.isEmpty();
            double amount = number(payload.get("total_usage"));
            if (Snap.isNum(amount)) amount /= 100.0; // legacy API total_usage is cents
            long requests = count(payload.get("n_requests"));
            List<Map<String, Object>> data = rows(payload.get("data"));
            boolean rowCoverage = Boolean.FALSE.equals(payload.get("has_more"))
                    || Boolean.TRUE.equals(payload.get("complete"))
                    || count(payload.get("total")) == data.size();
            boolean amountComplete = !data.isEmpty() && rowCoverage;
            boolean requestsComplete = !data.isEmpty() && rowCoverage;
            double sum = 0;
            long cnt = 0;
            for (Map<String, Object> row : data) {
                String rowDate = text(row.get("date"));
                Object timestamp = row.containsKey("aggregation_timestamp") ? row.get("aggregation_timestamp")
                        : row.containsKey("timestamp") ? row.get("timestamp") : row.get("created_at");
                long ms = DailyTime.epochMillis(timestamp);
                if ((!rowDate.isEmpty() && !period.date.equals(rowDate))
                        || (timestamp != null && (ms < 0 || !period.contains(ms)))) {
                    amount = Double.NaN;
                    requests = -1;
                    amountComplete = requestsComplete = false;
                    // Contradictory response bounds invalidate top-level totals too.
                    return false;
                }
                double c = cost(row);
                long n = count(row.get("n_requests"));
                amountComplete &= Snap.isNum(c);
                requestsComplete &= n >= 0;
                if (Snap.isNum(c)) sum += c;
                if (n >= 0) cnt += n;
            }
            if (!Snap.isNum(amount) && amountComplete) amount = sum;
            if (requests < 0 && requestsComplete) requests = cnt;
            // [] alone is not an explicit zero: only a present numeric zero is authoritative.
            if (Snap.isNum(amount) || requests >= 0) {
                snap.setToday(amount, requests, request, period.date, zone, "KEY",
                        "/v1/usage date", "受限日期查询；UTC日不混入不同边界的本地今日");
                List<Snap.Day> days = new ArrayList<>();
                days.add(new Snap.Day(period.date, amount, requests));
                snap.setDaily(days, request, zone, "KEY", "/v1/usage date");
                return true;
            }
        }
        return !byDate.isEmpty();
    }

    public static final class LogResult {
        public double cost = Double.NaN;
        public long requests = -1;
        public String note = "日志分页覆盖未确认，未计入今日";
    }
    public static boolean consumption(Map<String, Object> row) {
        if (row.containsKey("type")) return count(row.get("type")) == 2;
        // A positive quota by itself also occurs in topups; require model AND token evidence.
        return !text(row.get("model_name")).isEmpty()
                && (count(row.get("prompt_tokens")) >= 0 || count(row.get("completion_tokens")) >= 0);
    }
    public static LogResult logs(List<Map<String, Object>> rows, boolean complete,
                                 double quotaUnit, DailyTime.Window day) {
        LogResult result = new LogResult();
        if (!complete) return result;
        double cost = 0;
        long requests = 0;
        boolean validCost = quotaUnit > 0, validCount = true;
        for (Map<String, Object> row : rows) {
            if (!consumption(row)) {
                // Explicit non-consumption is safely excluded. Unclassified rows may be usage.
                if (!row.containsKey("type") || count(row.get("type")) < 0) validCost = validCount = false;
                continue;
            }
            long ms = DailyTime.epochMillis(row.get("created_at"));
            if (ms < 0) { validCost = validCount = false; continue; }
            if (!day.contains(ms)) continue; // excludes tomorrow and later-than-query future records
            requests++;
            double q = number(row.get("quota"));
            if (Snap.isNum(q)) cost += q / quotaUnit; else validCost = false;
        }
        if (validCount) result.requests = requests;
        if (validCount && validCost) result.cost = cost;
        result.note = validCount && validCost ? "完整日志分页，本地日[00:00,次日00:00)"
                : "日志字段缺失；未知字段不计为0";
        return result;
    }

    /** A page-count claim alone is insufficient: require total, complete rows and no duplicates. */
    public static boolean completeLogs(long declaredTotal, List<Map<String, Object>> rows, boolean ended) {
        if (!ended || declaredTotal < 0 || declaredTotal != rows.size()) return false;
        Set<String> ids = new HashSet<>();
        Set<Map<String, Object>> anonymous = new HashSet<>();
        for (Map<String, Object> row : rows) {
            String id = text(row.get("id"));
            if (!id.isEmpty() && !ids.add(id)) return false;
            if (id.isEmpty() && !anonymous.add(row)) return false;
        }
        return true;
    }

    /** Stateful coverage proof shared by Net pagination and deterministic offline fixtures. */
    public static final class LogPages {
        public final List<Map<String, Object>> rows = new ArrayList<>();
        public long total = -1;
        public int pageCount;
        public String failure;
        private boolean ended;
        private final Set<List<Map<String, Object>>> seen = new HashSet<>();
        /** true requests another page; false means either proved completion or an unknown/incomplete stop. */
        public boolean add(List<Map<String, Object>> page, int rawLength, long declaredTotal) {
            pageCount++;
            if (pageCount == 1) total = declaredTotal;
            else if (total != declaredTotal) { failure = "分页总数变化，待刷新"; return false; }
            if (page.size() != rawLength) { failure = "日志字段无效"; return false; }
            if (!page.isEmpty() && !seen.add(new ArrayList<>(page))) {
                failure = "日志接口重复分页，覆盖不完整"; return false;
            }
            rows.addAll(page);
            if (total >= 0 && rows.size() >= total) { ended = true; return false; }
            return rawLength > 0 && total >= 0 && pageCount < 10;
        }
        public boolean complete() { return failure == null && completeLogs(total, rows, ended); }
    }

    public static void publishLogs(Snap snap, LogResult result, DailyTime.Window query,
                                   String scope, DailyTime.Window response) {
        snap.expireDay(response);
        // A response that straddled either local midnight or a zone change must not get a new tag.
        if (!query.sameDay(response)) {
            snap.dayExpired = true;
            snap.todayNote = "请求跨日期或时区，待刷新";
            return;
        }
        boolean same = snap.localToday(query) && scope.equals(snap.todayScope);
        // Proven local logs supersede same-scope site days; ACCOUNT may also supersede KEY.
        // Keep site history separate; never promote unknown logs, merge scopes or downgrade ACCOUNT.
        boolean localLogUpgrade = (scope.equals(snap.todayScope)
                || ("ACCOUNT".equals(scope) && "KEY".equals(snap.todayScope)))
                && (Snap.isNum(result.cost) || result.requests >= 0);
        if (snap.todayCurrent(query) && !same && !localLogUpgrade
                && (Snap.isNum(snap.todayUsed) || snap.todayRequests >= 0)) return;
        boolean ownLog = same && snap.todaySource.startsWith("/api/log");
        double amount = same && Snap.isNum(snap.todayUsed) && !(ownLog && Snap.isNum(result.cost))
                ? snap.todayUsed : result.cost;
        long requests = same && snap.todayRequests >= 0 && !(ownLog && result.requests >= 0)
                ? snap.todayRequests : result.requests;
        if (Snap.isNum(amount) || requests >= 0)
            snap.setToday(amount, requests, query, query.date, query.zoneId, scope,
                    same ? snap.todaySource : "/api/log (完整分页)", result.note);
        else snap.todayNote = result.note;
    }

    /** Presentation helpers shared by summary, cards and details. No cumulative fallback. */
    public static String coverage(int have, int expected) {
        return have == expected ? "" : "（" + have + "/" + expected + "站）";
    }
    public static final class Summary {
        public final Map<String, Double> costs = new LinkedHashMap<>();
        public long requests = -1;
        public int costSites, requestSites, expected;
        public String scope = "ACCOUNT";
    }
    public static String selectScope(List<Snap> snaps, DailyTime.Window now, boolean weekly) {
        for (Snap snap : snaps) if (snap != null && snap.ok && (weekly
                ? snap.dailyCurrent(now) && now.sameBounds(snap.dailyZone) && "ACCOUNT".equals(snap.dailyScope)
                : snap.localToday(now) && (Snap.isNum(snap.todayUsed) || snap.todayRequests >= 0)
                    && "ACCOUNT".equals(snap.todayScope))) return "ACCOUNT";
        return "KEY";
    }
    /** ACCOUNT when any qualifying site-day snapshot has it; never mixes scopes. */
    private static String siteDayScope(List<Snap> snaps, DailyTime.Window now) {
        for (Snap snap : snaps) if (snap != null && snap.ok && snap.todayCurrent(now) && !snap.localToday(now)
                && snap.dailyCurrent(now) && !now.sameBounds(snap.dailyZone)
                && "ACCOUNT".equals(snap.dailyScope)) return "ACCOUNT";
        return "KEY";
    }
    public static Summary summary(List<Snap> snaps, DailyTime.Window now) {
        Summary out = new Summary();
        out.expected = snaps.size();
        out.scope = selectScope(snaps, now, false);
        for (Snap snap : snaps) {
            if (snap == null || !snap.ok || !snap.localToday(now) || !out.scope.equals(snap.todayScope)) continue;
            if (Snap.isNum(snap.todayUsed)) {
                String c = snap.currency == null || snap.currency.isEmpty() ? "$" : snap.currency;
                Double old = out.costs.get(c);
                out.costs.put(c, (old == null ? 0 : old) + snap.todayUsed);
                out.costSites++;
            }
            if (snap.todayRequests >= 0) {
                out.requests = (out.requests < 0 ? 0 : out.requests) + snap.todayRequests;
                out.requestSites++;
            }
        }
        return out;
    }
    /** Fallback for display only when no site proves a local-bound day: same-date site buckets, labelled. */
    public static Summary summarySiteDay(List<Snap> snaps, DailyTime.Window now) {
        Summary out = new Summary();
        out.expected = snaps.size();
        out.scope = "KEY";
        for (Snap snap : snaps) if (snap != null && snap.ok && snap.todayCurrent(now) && !snap.localToday(now)
                && "ACCOUNT".equals(snap.todayScope)
                && (Snap.isNum(snap.todayUsed) || snap.todayRequests >= 0)) { out.scope = "ACCOUNT"; break; }
        for (Snap snap : snaps) {
            if (snap == null || !snap.ok || !snap.todayCurrent(now) || snap.localToday(now)
                    || !out.scope.equals(snap.todayScope)) continue;
            if (Snap.isNum(snap.todayUsed)) {
                String c = snap.currency == null || snap.currency.isEmpty() ? "$" : snap.currency;
                Double old = out.costs.get(c);
                out.costs.put(c, (old == null ? 0 : old) + snap.todayUsed);
                out.costSites++;
            }
            if (snap.todayRequests >= 0) {
                out.requests = (out.requests < 0 ? 0 : out.requests) + snap.todayRequests;
                out.requestSites++;
            }
        }
        return out;
    }
    public static final class Week {
        public final List<Snap.Day> days = new ArrayList<>();
        public double knownCost = Double.NaN;
        public int coveredSites;
        public boolean complete = true;
        public String scope;
    }
    /** Exactly seven consecutive local dates. Missing site/date values stay NaN / -1. */
    public static Week week(List<Snap> snaps, DailyTime.Window now, double cnyPerUsd) {
        return week(snaps, now, cnyPerUsd, true);
    }

    /** Display fallback only when no site proves a local-bound week: same-date site buckets. */
    public static Week weekSiteDay(List<Snap> snaps, DailyTime.Window now, double cnyPerUsd) {
        return week(snaps, now, cnyPerUsd, false);
    }

    private static Week week(List<Snap> snaps, DailyTime.Window now, double cnyPerUsd, boolean localBounds) {
        Week out = new Week();
        out.scope = localBounds ? selectScope(snaps, now, true) : siteDayScope(snaps, now);
        Set<Snap> covered = new HashSet<>();
        for (String date : now.sevenDates()) {
            double amount = 0;
            long requests = 0;
            int costs = 0, counts = 0;
            for (Snap snap : snaps) {
                if (snap == null || !snap.ok || !snap.dailyCurrent(now)
                        || now.sameBounds(snap.dailyZone) != localBounds
                        || !out.scope.equals(snap.dailyScope)) continue;
                for (Snap.Day day : snap.daily) if (date.equals(day.date)) {
                    if (Snap.isNum(day.cost)) {
                        amount += day.cost * ("¥".equals(snap.currency) ? 1 / cnyPerUsd : 1);
                        costs++;
                        covered.add(snap);
                    }
                    if (day.requests >= 0) { requests += day.requests; counts++; }
                    break;
                }
            }
            Snap.Day day = new Snap.Day(date, costs == 0 ? Double.NaN : amount, counts == 0 ? -1 : requests);
            day.costCoverage = costs;
            day.requestCoverage = counts;
            day.expectedCoverage = snaps.size();
            out.days.add(day);
            if (costs < snaps.size()) out.complete = false;
            if (costs > 0) out.knownCost = (Snap.isNum(out.knownCost) ? out.knownCost : 0) + amount;
        }
        out.coveredSites = covered.size();
        return out;
    }

    public static List<Snap.Day> siteWeek(Snap snap, DailyTime.Window now) {
        if (snap == null || !snap.dailyCurrent(now)) return Collections.emptyList();
        List<Snap.Day> out = new ArrayList<>();
        for (String date : now.inZone(snap.dailyZone).sevenDates()) {
            Snap.Day value = new Snap.Day(date, Double.NaN, -1);
            for (Snap.Day day : snap.daily) if (date.equals(day.date)) { value = day; break; }
            out.add(value);
        }
        return out;
    }
}
