package com.April.relayhub;

import android.app.Dialog;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 使用记录：近 7 天按天列出请求数、token 与消耗。 */
public class UsageDialog extends Dialog {

    /** 一个站点 + 它当前的数据快照。 */
    public static final class Entry {
        public final Site site;
        public final Snap snap;

        public Entry(Site site, Snap snap) {
            this.site = site;
            this.snap = snap;
        }
    }

    private final List<Entry> entries = new ArrayList<>();
    private String filterId = null; // null = 全部站点
    private int mode = 0;           // 0 = 按天，1 = 逐条流水
    private LinearLayout tabsRow;
    private volatile boolean dismissed;
    private final ExecutorService io = Executors.newFixedThreadPool(3);
    private final Handler ui = new Handler(Looper.getMainLooper());
    private LinearLayout body;
    private HorizontalScrollView chipsScroll;
    private LinearLayout chipsRow;
    private ScrollView scroll;
    private DailyTime.Window window;

    public UsageDialog(Context c, List<Entry> list) {
        super(c, R.style.SheetTheme);
        if (list != null) for (Entry e : list) if (e != null && e.site != null) entries.add(e);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        window = DailyTime.capture();
        build();
    }

    private void build() {
        final Context c = getContext();
        scroll = new ScrollView(c);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        LinearLayout root = U.col(c);
        GradientDrawable bg = U.round(U.PANEL_BG, 20f, c);
        bg.setStroke(Math.max(1, U.dp(c, 0.9f)), U.LINE);
        android.graphics.drawable.Drawable glass = U.glassPanel(c, 20f);
        scroll.setBackground(glass != null ? glass : bg);
        scroll.setClipToOutline(true);
        U.pad(root, c, 14, 10, 14, 10);

        LinearLayout top = U.row(c);
        top.setGravity(Gravity.CENTER_VERTICAL);
        // 头像圈：和聊天窗口里头像同一个位置，一眼看出这是「记录」而不是一张表格
        TextView avatar = U.tv(c, "记", 12f, U.ON_ACCENT, true);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(U.round(U.BLUE, 13f, c));
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                U.dp(c, 26), U.dp(c, 26));
        alp.rightMargin = U.dp(c, 9);
        top.addView(avatar, alp);

        LinearLayout titleBox = U.col(c);
        TextView title = U.tv(c, "使用记录", 16f, U.TEXT, true);
        titleBox.addView(title);
        List<String> dates = window.sevenDates();
        String from = dates.isEmpty() ? "" : dates.get(0);
        String to = dates.isEmpty() ? "" : dates.get(dates.size() - 1);
        TextView sub = U.tv(c, "近 7 天 · " + md(from) + " 至 " + md(to), 10f, U.DIM2, false);
        sub.setSingleLine(true);
        titleBox.addView(sub);
        top.addView(titleBox, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = U.tv(c, "✕", 12f, U.DIM, false);
        close.setGravity(Gravity.CENTER);
        close.setBackground(U.round(U.BTN_BG, 16f, c));
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dismiss();
            }
        });
        top.addView(close, U.lp(U.dp(c, 32), U.dp(c, 32)));
        root.addView(top);

        // 只有一个站点时不显示筛选条，避免整行只有一个按钮的空洞
        if (entries.size() > 1) {
            root.addView(Views.space(c, 1, 10));
            chipsScroll = new HorizontalScrollView(c);
            chipsScroll.setHorizontalScrollBarEnabled(false);
            chipsScroll.setClipToPadding(false);
            chipsRow = U.row(c);
            chipsScroll.addView(chipsRow, new HorizontalScrollView.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            root.addView(chipsScroll);
        }

        root.addView(Views.space(c, 1, entries.size() > 1 ? 12 : 14));
        tabsRow = U.row(c);
        root.addView(tabsRow);
        root.addView(Views.space(c, 1, 10));
        rebuildTabs();
        body = U.col(c);
        root.addView(body);

        scroll.addView(root, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(Sheet.panelFit(c, scroll, this, 36, 28));
        Sheet.panelWindow(this);
        rebuildChips();
        rebuildBody();
    }

    private void rebuildChips() {
        if (chipsRow == null) return;
        final Context c = getContext();
        chipsRow.removeAllViews();
        addChip(c, "全部", filterId == null, null);
        for (Entry e : entries) addChip(c, e.site.name, e.site.id.equals(filterId), e.site.id);
    }

    private void addChip(Context c, String label, boolean selected, final String id) {
        TextView t = U.tv(c, label, 10.5f, selected ? U.GREEN : U.DIM, selected);
        GradientDrawable bg = selected ? U.round(U.alpha(U.GREEN, 0.18f), 11f, c)
                : U.round(U.BTN_BG, 11f, c);
        bg.setStroke(Math.max(1, U.dp(c, 0.7f)), selected ? U.alpha(U.GREEN, 0.5f) : U.LINE_SOFT);
        t.setBackground(bg);
        t.setPadding(U.dp(c, 11), U.dp(c, 5.5f), U.dp(c, 11), U.dp(c, 5.5f));
        t.setSingleLine(true);
        t.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                filterId = id;
                rebuildChips();
                rebuildBody();
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = U.dp(c, 6);
        chipsRow.addView(t, lp);
    }

    @Override
    public void dismiss() {
        dismissed = true;
        io.shutdownNow();
        super.dismiss();
    }

    private void rebuildTabs() {
        if (tabsRow == null) return;
        final Context c = getContext();
        tabsRow.removeAllViews();
        // 分段控件：一条底槽里三等分，选中的那块浮起来，比三个独立小药丸整齐
        GradientDrawable track = U.round(U.CARD_HI, 13f, c);
        track.setStroke(Math.max(1, U.dp(c, 0.8f)), U.LINE_SOFT);
        tabsRow.setBackground(track);
        int p = U.dp(c, 3);
        tabsRow.setPadding(p, p, p, p);
        addTab(c, "按天", mode == 0, 0);
        addTab(c, "按小时", mode == 2, 2);
        addTab(c, "逐条", mode == 1, 1);
    }

    private void addTab(Context c, String label, boolean on, final int value) {
        TextView t = U.tv(c, label, 11f, on ? U.BLUE : U.DIM, on);
        t.setGravity(Gravity.CENTER);
        if (on) t.setBackground(U.round(U.alpha(U.BLUE, 0.20f), 10f, c));
        t.setPadding(0, U.dp(c, 7), 0, U.dp(c, 7));
        t.setSingleLine(true);
        t.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (mode == value) return;
                mode = value;
                rebuildTabs();
                rebuildBody();
            }
        });
        tabsRow.addView(t, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
    }

    private void rebuildBody() {
        final Context c = getContext();
        body.removeAllViews();
        if (mode != 0) {
            buildLive();
            return;
        }
        List<Snap> snaps = new ArrayList<>();
        for (Entry e : entries) if (filterId == null || filterId.equals(e.site.id)) snaps.add(e.snap);
        UsageReport.Report rep = UsageReport.build(snaps, window);

        boolean nothing = rep.total.costs.isEmpty() && rep.total.requests < 0
                && rep.total.tokens < 0;
        if (nothing) {
            // 站点根本没给分日字段：不摆 7 行空日期，直接说明拿不到什么
            LinearLayout card = U.col(c);
            card.setBackground(U.round(U.GROUP, 14f, c));
            U.pad(card, c, 12, 11, 12, 11);
            card.addView(U.tv(c, "没有分日数据", 12.5f, U.TEXT, true));
            TextView why = U.tv(c, "站点 /v1/usage 没有返回 daily_usage 分日字段；只给累计值或只给余额时，无法拆成每天。",
                    10f, U.DIM, false);
            why.setLineSpacing(U.dp(c, 1.5f), 1f);
            why.setPadding(0, U.dp(c, 4), 0, 0);
            card.addView(why);
            body.addView(card);
            return;
        }

        body.addView(summaryCard(c, rep));
        body.addView(Views.space(c, 1, 14));

        LinearLayout head = U.row(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(U.tv(c, "每天", 11.5f, U.TEXT, true));
        head.addView(Views.flex(c));
        head.addView(U.tv(c, "点一天看明细", 9f, U.HINT_FG, false));
        body.addView(head);
        body.addView(Views.space(c, 1, 7));
        double max = 0;
        for (UsageReport.Row row : rep.rows) {
            double v = 0;
            for (Double x : row.cell.costs.values()) if (Snap.isNum(x)) v += x;
            max = Math.max(max, v);
        }
        for (UsageReport.Row row : rep.rows) body.addView(rowView(c, row, rep, max));

        body.addView(Views.space(c, 1, 8));
        TextView note = U.tv(c, note(rep), 9.5f, U.HINT_FG, false);
        note.setLineSpacing(U.dp(c, 1.5f), 1f);
        body.addView(note);
    }

    /** 汇总：7 天合计（多币种并列，不换算）+ 请求 / token + 日均峰值。 */
    private View summaryCard(Context c, UsageReport.Report rep) {
        LinearLayout card = U.col(c);
        GradientDrawable bg = U.round(U.GROUP, 18f, c);
        bg.setStroke(Math.max(1, U.dp(c, 0.8f)), U.LINE_SOFT);
        card.setBackground(bg);
        U.pad(card, c, 13, 12, 13, 12);

        LinearLayout r1 = U.row(c);
        r1.setGravity(Gravity.CENTER_VERTICAL);
        r1.addView(U.tv(c, "近 7 天消耗", 10f, U.DIM2, false));
        r1.addView(Views.flex(c));
        String basis = rep.siteDay ? "站点日" : "本地日";
        StringBuilder meta = new StringBuilder();
        meta.append(rep.included).append('/').append(rep.chosen).append(" 站");
        meta.append(" · ").append(basis);
        meta.append(" · ").append("ACCOUNT".equals(rep.scope) ? "账户" : "Key");
        r1.addView(Views.chip(c, meta.toString(), rep.siteDay ? U.ORANGE : U.GREEN));
        card.addView(r1);
        card.addView(Views.space(c, 1, 6));

        StringBuilder money = new StringBuilder();
        int currencies = 0;
        for (Map.Entry<String, Double> e : rep.total.costs.entrySet()) {
            if (currencies > 0) money.append(" ＋");
            money.append(U.money(e.getValue(), e.getKey()));
            currencies++;
        }
        if (money.length() == 0) {
            TextView none = U.tv(c, "站点未提供分日消耗", 12f, U.DIM2, false);
            card.addView(none);
        } else {
            TextView big = U.num(c, money.toString(), currencies > 1 ? 17f : 26f, U.TEXT);
            big.setSingleLine(true);
            big.setEllipsize(TextUtils.TruncateAt.END);
            big.setPadding(0, U.dp(c, 6), 0, 0);
            card.addView(big);
        }

        // 分隔线 + 两项小统计，像附件卡片的底部信息，不再是挤在一行的一串数字
        View hr = new View(c);
        hr.setBackgroundColor(U.LINE_SOFT);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, U.dp(c, 0.8f)));
        hlp.topMargin = U.dp(c, 12);
        card.addView(hr, hlp);

        LinearLayout stats = U.row(c);
        stats.setPadding(0, U.dp(c, 9), 0, 0);
        stats.addView(statCell(c, "请求", rep.total.requests >= 0 ? U.count(rep.total.requests) : ""));
        stats.addView(statCell(c, "tokens", rep.total.tokens >= 0 ? U.count(rep.total.tokens) : ""));
        card.addView(stats);

        StringBuilder sub = new StringBuilder();
        if (Snap.isNum(rep.dailyAverage))
            sub.append("日均 ").append(U.money(rep.dailyAverage, rep.peakSym));
        if (Snap.isNum(rep.peak) && rep.daysCost > 0) {
            if (sub.length() > 0) sub.append(" · ");
            sub.append("峰值 ").append(dayLabel(rep.peakDate)).append(" ")
                    .append(U.money(rep.peak, rep.peakSym));
        }
        if (sub.length() > 0) {
            TextView s = U.tv(c, sub.toString(), 9.5f, U.DIM2, false);
            s.setPadding(0, U.dp(c, 8), 0, 0);
            card.addView(s);
        }
        return card;
    }

    /** 汇总卡底部的一个小统计格：上面灰标签，下面数字。 */
    private View statCell(Context c, String label, String value) {
        LinearLayout box = U.col(c);
        box.addView(U.tv(c, label, 9f, U.DIM2, false));
        TextView v = U.num(c, value == null || value.isEmpty() ? "—" : value, 13f, U.TEXT);
        v.setSingleLine(true);
        v.setEllipsize(TextUtils.TruncateAt.END);
        v.setPadding(0, U.dp(c, 2), 0, 0);
        box.addView(v);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        box.setLayoutParams(lp);
        return box;
    }

    private View rowView(final Context c, final UsageReport.Row row, UsageReport.Report rep, double max) {
        final boolean today = row.date.equals(window.date);
        boolean empty = row.cell.sites == 0;

        final LinearLayout card = U.col(c);
        GradientDrawable bg;
        if (today) {
            bg = U.round(U.alpha(U.GREEN, 0.10f), 16f, c);
            bg.setStroke(Math.max(1, U.dp(c, 0.9f)), U.alpha(U.GREEN, 0.45f));
        } else {
            bg = U.round(U.GROUP, 16f, c);
            bg.setStroke(Math.max(1, U.dp(c, 0.8f)), U.LINE_SOFT);
        }
        card.setBackground(bg);
        U.pad(card, c, 12, 10, 12, 10);

        LinearLayout line = U.row(c);
        line.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout dateBox = U.row(c);
        dateBox.setGravity(Gravity.CENTER_VERTICAL);
        TextView date = U.tv(c, today ? "今天" : dayLabel(row.date), 12.5f,
                empty ? U.FAINT : (today ? U.GREEN : U.TEXT), true);
        date.setSingleLine(true);
        dateBox.addView(date);
        TextView wd = U.tv(c, weekday(row.date), 9.5f, empty ? U.FAINT : U.DIM2, false);
        wd.setSingleLine(true);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wlp.leftMargin = U.dp(c, 5);
        dateBox.addView(wd, wlp);
        line.addView(dateBox, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (row.cell.anyCost()) {
            TextView cost = U.num(c, costText(row.cell), 13.5f, today ? U.GREEN : U.TEXT);
            cost.setSingleLine(true);
            line.addView(cost);
        }
        card.addView(line);

        SpannableStringBuilder mid = new SpannableStringBuilder();
        if (row.cell.requestSites > 0) appendNum(mid, U.count(row.cell.requests), " 次", empty);
        if (row.cell.tokenSites > 0) {
            if (mid.length() > 0) mid.append(" · ");
            appendNum(mid, U.count(row.cell.tokens), " tokens", empty);
        }
        if (mid.length() > 0) {
            TextView m = U.tv(c, mid, 9.5f, U.DIM, false);
            m.setSingleLine(true);
            m.setPadding(0, U.dp(c, 3), 0, 0);
            card.addView(m);
        }

        if (max > 0 && row.cell.anyCost()) {
            double v = 0;
            for (Double x : row.cell.costs.values()) if (Snap.isNum(x)) v += x;
            card.addView(bar(c, v / max, today, row.date.equals(rep.peakDate)));
        }

        // 点这一天：进入当天各站点的明细
        if (!empty) {
            card.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    new DayUsageDialog(c, row.date, entries, row, rep.siteDay, rep.scope).show();
                }
            });
        }
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.bottomMargin = U.dp(c, 7);
        card.setLayoutParams(clp);
        return card;
    }

    private View bar(Context c, double frac, boolean today, boolean peak) {
        LinearLayout track = U.row(c);
        track.setBackground(U.round(U.TRACK, 2f, c));
        track.setClipToOutline(true);
        int fill = today || peak ? U.GREEN : U.alpha(U.GREEN, 0.62f);
        View filled = new View(c);
        filled.setBackground(U.round(fill, 2f, c));
        double f = Math.max(0.02, Math.min(1, frac));
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.MATCH_PARENT, (float) f);
        track.addView(filled, flp);
        if (f < 1) track.addView(new View(c), U.lp(0, ViewGroup.LayoutParams.MATCH_PARENT, (float) (1 - f)));
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, U.dp(c, 3f));
        tl.topMargin = U.dp(c, 7);
        track.setLayoutParams(tl);
        return track;
    }

    private static String costText(UsageReport.Cell cell) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Double> e : cell.costs.entrySet()) {
            if (sb.length() > 0) sb.append('＋');
            sb.append(U.money(e.getValue(), e.getKey()));
        }
        return sb.toString();
    }

    private static String tokenDetail(UsageReport.Cell cell) {
        StringBuilder sb = new StringBuilder();
        if (cell.inTok >= 0) sb.append("输入 ").append(U.count(cell.inTok));
        if (cell.outTok >= 0) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append("输出 ").append(U.count(cell.outTok));
        }
        if (cell.cacheRead >= 0) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append("缓存读 ").append(U.count(cell.cacheRead));
        }
        if (cell.cacheWrite >= 0) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append("缓存写 ").append(U.count(cell.cacheWrite));
        }
        return sb.toString();
    }

    private String note(UsageReport.Report rep) {
        StringBuilder sb = new StringBuilder();
        sb.append("点任意一天看当天各站点的明细。数据来自站点 /v1/usage 的 daily_usage 分日字段；站点没给的项不显示，也不计为 0。");
        if (rep.chosen > rep.included && rep.included > 0) {
            sb.append(" 另有 ").append(rep.chosen - rep.included)
                    .append(" 个站点未提供可用分日数据，未计入。");
        }
        if (rep.siteDay) sb.append(" 站点未声明本地日边界，按站点日显示。");
        int mixed = rep.total.costs.size();
        if (mixed > 1) sb.append(" 多币种按原数字并列，不做汇率换算。");
        return sb.toString();
    }

    private static String md(String date) {
        return date != null && date.length() >= 10 ? date.substring(5) : (date == null ? "" : date);
    }

    private static String dayLabel(String date) {
        return md(date);
    }

    /* ---------- 逐条 / 按小时：面板 /api/v1/usage ---------- */

    private static final int R_TODAY = 0, R_WEEK = 1;
    private int range = R_TODAY;
    private int flowLimit = 100;
    private final java.util.Map<String, PanelUsage.Page> liveCache = new java.util.HashMap<String, PanelUsage.Page>();

    private String cacheKey(Entry e) {
        return e.site.id + "|" + range;
    }

    private String startDate() {
        if (range == R_TODAY) return window.date;
        List<String> d = window.sevenDates();
        return d.isEmpty() ? window.date : d.get(0);
    }

    private void addRangeChip(Context c, LinearLayout row, String label, boolean on, final int value) {
        TextView t = U.tv(c, label, 10f, on ? U.GREEN : U.DIM, on);
        GradientDrawable bg = on ? U.round(U.alpha(U.GREEN, 0.18f), 11f, c)
                : U.round(U.BTN_BG, 11f, c);
        bg.setStroke(Math.max(1, U.dp(c, 0.7f)), on ? U.alpha(U.GREEN, 0.5f) : U.LINE_SOFT);
        t.setBackground(bg);
        t.setPadding(U.dp(c, 11), U.dp(c, 5), U.dp(c, 11), U.dp(c, 5));
        t.setSingleLine(true);
        t.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (range == value) return;
                range = value;
                flowLimit = 100;
                rebuildBody();
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = U.dp(c, 6);
        row.addView(t, lp);
    }

    private void buildLive() {
        final Context c = getContext();
        final List<Entry> chosen = new ArrayList<>();
        for (Entry e : entries) if (filterId == null || filterId.equals(e.site.id)) chosen.add(e);
        if (chosen.isEmpty()) return;

        LinearLayout rangeRow = U.row(c);
        rangeRow.setGravity(Gravity.CENTER_VERTICAL);
        addRangeChip(c, rangeRow, "今天", range == R_TODAY, R_TODAY);
        addRangeChip(c, rangeRow, "近 7 天", range == R_WEEK, R_WEEK);
        rangeRow.addView(Views.flex(c));
        rangeRow.addView(U.tv(c, mode == 2 ? "按小时汇总" : "每次调用一条", 9f, U.HINT_FG, false));
        TextView refresh = U.tv(c, "刷新", 9.5f, U.BLUE, true);
        refresh.setPadding(U.dp(c, 8), 0, 0, 0);
        refresh.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                liveCache.clear();
                rebuildBody();
            }
        });
        rangeRow.addView(refresh);
        body.addView(rangeRow);

        final TextView status = U.tv(c, "", 9.5f, U.DIM, false);
        status.setPadding(0, U.dp(c, 5), 0, 0);
        body.addView(status);
        final LinearLayout content = U.col(c);
        body.addView(content);

        TextView foot = U.tv(c, "逐条记录来自面板 /api/v1/usage，金额为实际扣费（已含账号倍率）；"
                + "「按天」页用的是站点分日汇总，两边口径不同属正常。", 9f, U.HINT_FG, false);
        foot.setLineSpacing(U.dp(c, 1.5f), 1f);
        foot.setPadding(0, U.dp(c, 8), 0, U.dp(c, 2));
        body.addView(foot);

        final List<Entry> need = new ArrayList<>();
        for (Entry e : chosen) {
            PanelUsage.Page cached = liveCache.get(cacheKey(e));
            if (cached != null) renderSite(c, content, e, cached);
            else need.add(e);
        }
        if (need.isEmpty()) { finishStatus(status, chosen); return; }

        status.setText("正在拉取 " + need.get(0).site.name + "…");
        final int[] done = {0};
        io.execute(new Runnable() {
            @Override public void run() {
                for (final Entry e : need) {
                    if (dismissed || Thread.currentThread().isInterrupted()) return;
                    final PanelUsage.Page page = Net.loadPanelUsage(e.site, startDate(), window.date,
                            range == R_TODAY ? 2 : 8, 1000, range == R_TODAY ? 25000 : 120000,
                            new Net.PanelProgress() {
                                @Override public void onPage(final int d, final int pages) {
                                    ui.post(new Runnable() {
                                        @Override public void run() {
                                            if (dismissed) return;
                                            status.setText("正在拉取 " + e.site.name + " " + d + "/" + pages + " 页…");
                                        }
                                    });
                                }
                            });
                    if (dismissed) return;
                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (dismissed) return;
                            liveCache.put(cacheKey(e), page);
                            renderSite(getContext(), content, e, page);
                            done[0]++;
                            if (done[0] >= need.size()) finishStatus(status, chosen);
                        }
                    });
                }
            }
        });
    }

    private void finishStatus(TextView status, List<Entry> chosen) {
        boolean any = false;
        for (Entry e : chosen) {
            PanelUsage.Page p = liveCache.get(cacheKey(e));
            if (p != null && !p.items.isEmpty()) { any = true; break; }
        }
        if (any) { status.setVisibility(View.GONE); return; }
        status.setVisibility(View.VISIBLE);
        status.setTextColor(U.HINT_FG);
        status.setText("站点没有返回逐条记录。逐条流水只走面板接口 /api/v1/usage，"
                + "需要在站点编辑里填「面板令牌」（网页登录后浏览器里那串 JWT），API Key 拉不到明细。");
    }

    private void renderSite(Context c, LinearLayout box, Entry e, PanelUsage.Page page) {
        String sym = "CNY".equals(e.site.currency) ? "¥" : "$";
        LinearLayout head = U.col(c);
        head.setPadding(0, U.dp(c, 3), 0, U.dp(c, 6));
        LinearLayout l1 = U.row(c);
        l1.setGravity(Gravity.CENTER_VERTICAL);
        l1.addView(U.tv(c, e.site.name, 12f, U.TEXT, true));
        l1.addView(Views.flex(c));
        if (!page.items.isEmpty()) l1.addView(Views.chip(c, "实际扣费", U.GREEN));
        head.addView(l1);
        if (!page.items.isEmpty()) {
            PanelUsage.Totals t = PanelUsage.totals(page.items);
            StringBuilder sb = new StringBuilder();
            sb.append(t.requests).append(" 次");
            if (t.hasTokens()) sb.append(" · ").append(U.count(t.tokens())).append(" tok");
            if (t.hasCost) sb.append(" · ").append(U.money(t.cost, sym));
            TextView tl = U.tv(c, sb.toString(), 9.5f, U.DIM, false);
            tl.setPadding(0, U.dp(c, 3), 0, 0);
            head.addView(tl);
        }
        box.addView(head);

        if (page.items.isEmpty()) {
            String why = page.error != null && !page.error.isEmpty() ? page.error : "没有记录";
            TextView t = U.tv(c, why, 9.5f, U.HINT_FG, false);
            t.setPadding(0, U.dp(c, 2), 0, U.dp(c, 6));
            box.addView(t);
            return;
        }

        if (mode == 2) {
            List<PanelUsage.Hour> hours = PanelUsage.hourly(page.items, TimeZone.getDefault());
            for (int i = hours.size() - 1; i >= 0; i--) box.addView(hourRow(c, hours.get(i), sym));
        } else {
            int n = Math.min(page.items.size(), flowLimit);
            for (int i = 0; i < n; i++) box.addView(flowRow(c, page.items.get(i), sym));
            if (page.items.size() > n) {
                TextView more = U.tv(c, "展开更多　" + n + " / " + page.items.size(), 10.5f, U.BLUE, true);
                more.setGravity(Gravity.CENTER);
                GradientDrawable mbg = U.round(U.alpha(U.BLUE, 0.12f), 13f, c);
                mbg.setStroke(Math.max(1, U.dp(c, 0.7f)), U.alpha(U.BLUE, 0.35f));
                more.setBackground(mbg);
                more.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        flowLimit += 200;
                        rebuildBody();
                    }
                });
                LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                mlp.topMargin = U.dp(c, 3);
                mlp.bottomMargin = U.dp(c, 9);
                box.addView(more, mlp);
            }
        }
        if (page.error != null && !page.error.isEmpty()) {
            TextView t = U.tv(c, "部分数据：" + page.error, 9f, U.HINT_FG, false);
            t.setPadding(0, U.dp(c, 2), 0, U.dp(c, 4));
            box.addView(t);
        }
        box.addView(Views.space(c, 1, 2));
    }

    /** 一小时一张卡：时间 + 实际扣费，下面两行是次数/token 明细。 */
    private View hourRow(Context c, PanelUsage.Hour h, String sym) {
        LinearLayout card = U.col(c);
        GradientDrawable bg = U.round(U.GROUP, 14f, c);
        bg.setStroke(Math.max(1, U.dp(c, 0.8f)), U.LINE_SOFT);
        card.setBackground(bg);
        U.pad(card, c, 12, 9, 12, 9);

        LinearLayout line = U.row(c);
        line.setGravity(Gravity.CENTER_VERTICAL);
        TextView time = U.num(c, h.label(), 12f, U.TEXT);
        time.setSingleLine(true);
        line.addView(time, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (h.hasCost) {
            TextView cost = U.num(c, U.money(h.cost, sym), 12.5f, U.GREEN);
            cost.setSingleLine(true);
            line.addView(cost);
        }
        card.addView(line);

        StringBuilder mid = new StringBuilder();
        mid.append(h.requests).append(" 次");
        if (h.hasTokens()) mid.append(" · ").append(U.count(h.tokens())).append(" tok");
        TextView m = U.tv(c, mid.toString(), 9.5f, U.DIM, false);
        m.setSingleLine(true);
        m.setPadding(0, U.dp(c, 3), 0, 0);
        card.addView(m);

        CharSequence detail = detailSpans(
                "输入", h.hasIn ? U.count(h.inTok) : null,
                "输出", h.hasOut ? U.count(h.outTok) : null,
                "缓存读", h.hasCache ? U.count(h.cacheRead) : null,
                "缓存写", h.hasCache && h.cacheWrite > 0 ? U.count(h.cacheWrite) : null);
        if (detail.length() > 0) {
            TextView t = U.tv(c, detail, 9f, U.DIM2, false);
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            t.setPadding(0, U.dp(c, 2), 0, 0);
            card.addView(t);
        }
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.bottomMargin = U.dp(c, 6);
        card.setLayoutParams(clp);
        return card;
    }

    /** 一条调用：时间/模型像聊天里的署名，正文气泡里是 token 与实际扣费。 */
    private View flowRow(Context c, PanelUsage.Item item, String sym) {
        LinearLayout wrap = U.col(c);

        LinearLayout meta = U.row(c);
        meta.setGravity(Gravity.CENTER_VERTICAL);
        TextView time = U.num(c, U.clock(item.timeMs), 9f, U.DIM2);
        time.setSingleLine(true);
        meta.addView(time);
        TextView model = U.tv(c, item.model.isEmpty() ? "—" : item.model, 9.5f, U.DIM, false);
        model.setSingleLine(true);
        model.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        mlp.leftMargin = U.dp(c, 8);
        meta.addView(model, mlp);
        wrap.addView(meta);

        LinearLayout bubble = U.row(c);
        bubble.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable bg = U.round(U.GROUP, 14f, c);
        bg.setStroke(Math.max(1, U.dp(c, 0.8f)), U.LINE_SOFT);
        bubble.setBackground(bg);
        U.pad(bubble, c, 11, 8, 11, 8);

        TextView detail = U.tv(c, itemDetail(c, item), 9.5f, U.DIM, false);
        detail.setSingleLine(true);
        detail.setEllipsize(TextUtils.TruncateAt.END);
        bubble.addView(detail, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (!Double.isNaN(item.actualCost)) {
            TextView cost = U.num(c, U.money(item.actualCost, sym), 12f, U.GREEN);
            cost.setSingleLine(true);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.leftMargin = U.dp(c, 8);
            bubble.addView(cost, clp);
        }
        wrap.addView(bubble);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wlp.bottomMargin = U.dp(c, 7);
        wrap.setLayoutParams(wlp);
        return wrap;
    }

    private static CharSequence itemDetail(Context c, PanelUsage.Item item) {
        return detailSpans(
                "输入", item.inTok >= 0 ? U.count(item.inTok) : null,
                "输出", item.outTok >= 0 ? U.count(item.outTok) : null,
                "缓存读", item.cacheRead > 0 ? U.count(item.cacheRead) : null,
                "缓存写", item.cacheWrite > 0 ? U.count(item.cacheWrite) : null);
    }

    /** 数字用主文字色、单位用弱色，扫一行就能对上数。 */
    private static void appendNum(SpannableStringBuilder sb, String num, String unit, boolean dim) {
        int start = sb.length();
        sb.append(num);
        sb.setSpan(new ForegroundColorSpan(dim ? U.DIM2 : U.TEXT), start, sb.length(),
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        start = sb.length();
        sb.append(unit);
        sb.setSpan(new ForegroundColorSpan(dim ? U.DIM2 : U.DIM), start, sb.length(),
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    /** 标签浅、数字深：一眼能扫到 token 数，不再是糊成一片的一行小字。 */
    static CharSequence detailSpans(String... pairs) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            String value = pairs[i + 1];
            if (value == null || value.isEmpty()) continue;
            if (sb.length() > 0) sb.append(" · ");
            int start = sb.length();
            sb.append(pairs[i]);
            sb.setSpan(new ForegroundColorSpan(U.DIM2), start, sb.length(),
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.append(' ');
            start = sb.length();
            sb.append(value);
            sb.setSpan(new ForegroundColorSpan(U.TEXT), start, sb.length(),
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return sb;
    }

    private static long parse(String v) {
        try {
            return Long.parseLong(v);
        } catch (Exception e) {
            return -1;
        }
    }

    private static String weekday(String date) {
        try {
            int y = Integer.parseInt(date.substring(0, 4));
            int m = Integer.parseInt(date.substring(5, 7));
            int d = Integer.parseInt(date.substring(8, 10));
            Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
            cal.clear();
            cal.set(y, m - 1, d);
            String[] names = {"周日", "周一", "周二", "周三", "周四", "周五", "周六"};
            return names[cal.get(Calendar.DAY_OF_WEEK) - 1];
        } catch (Exception e) {
            return "";
        }
    }
}
