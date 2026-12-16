package com.April.relayhub;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Space;
import android.widget.TextView;

import java.util.List;
import java.util.Locale;

/** 卡片等可复用视图构建。 */
public final class Views {

    private Views() {}

    /** 小圆角标签。 */
    public static TextView chip(Context c, String text, int color) {
        TextView t = U.tv(c, text, 9.5f, color, false);
        GradientDrawable bg = U.round(U.alpha(color, 0.14f), 6f, c);
        bg.setStroke(Math.max(1, U.dp(c, 0.6f)), U.alpha(color, 0.28f));
        t.setBackground(bg);
        t.setPadding(U.dp(c, 5), U.dp(c, 1.5f), U.dp(c, 5), U.dp(c, 1.5f));
        return t;
    }

    /** 首字头像圆（不带站点图标，用于关于页等非站点场景）。 */
    public static View avatar(Context c, String name, int color, int sizeDp) {
        return avatar(c, name, null, color, sizeDp);
    }

    /**
     * 圆头像：底层是站点名首字，上层叠加站点网站图标。
     * 图标抓到就显示真实 logo，抓不到保持透明，露出首字——不会出现空白圆。
     */
    public static View avatar(Context c, String name, String baseUrl, int color, int sizeDp) {
        FrameLayout box = new FrameLayout(c);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{U.alpha(color, 0.30f), U.alpha(color, 0.12f)});
        bg.setShape(GradientDrawable.OVAL);
        bg.setStroke(Math.max(1, U.dp(c, 0.8f)), U.alpha(color, 0.35f));
        box.setBackground(bg);

        TextView t = U.tv(c, U.initial(name), sizeDp * 0.37f, color, true);
        t.setGravity(Gravity.CENTER);
        box.addView(t, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        ImageView icon = new ImageView(c);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setVisibility(View.GONE);
        box.addView(icon, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        box.setLayoutParams(U.lp(U.dp(c, sizeDp), U.dp(c, sizeDp)));
        if (baseUrl != null) {
            final FrameLayout holder = box;
            final TextView letter = t;
            // 拿到真实图标后就去掉底圆与首字，只留图案本身
            Favicon.bind(icon, baseUrl, U.dp(c, sizeDp), new Runnable() {
                @Override
                public void run() {
                    holder.setBackground(null);
                    letter.setVisibility(View.GONE);
                }
            });
        }
        return box;
    }

    public static View dot(Context c, int color, int sizeDp) {
        View v = new View(c);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(color);
        v.setBackground(bg);
        v.setLayoutParams(U.lp(U.dp(c, sizeDp), U.dp(c, sizeDp)));
        return v;
    }

    public static View hline(Context c, int color) {
        View v = new View(c);
        v.setBackgroundColor(color);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(1, U.dp(c, 0.7f))));
        return v;
    }

    public static Space space(Context c, int wDp, int hDp) {
        Space s = new Space(c);
        s.setLayoutParams(U.lp(U.dp(c, wDp), U.dp(c, hDp)));
        return s;
    }

    public static Space flex(Context c) {
        Space s = new Space(c);
        s.setLayoutParams(U.lp(0, 0, 1f));
        return s;
    }

    /** 圆角可点击容器（带水波纹）。 */
    public static RippleDrawable ripple(GradientDrawable bg) {
        return new RippleDrawable(ColorStateList.valueOf(U.LINE), bg, null);
    }

    /** 键值两列行。 */
    public static LinearLayout kvRow(Context c, String k, String v) {
        LinearLayout row = U.row(c);
        TextView kt = U.tv(c, k, 10.5f, U.DIM2, false);
        kt.setSingleLine(true);
        kt.setEllipsize(android.text.TextUtils.TruncateAt.END);
        TextView vt = U.tv(c, v, 11f, U.TEXT, false);
        vt.setGravity(Gravity.END);
        vt.setSingleLine(true);
        vt.setEllipsize(android.text.TextUtils.TruncateAt.END);
        vt.setTextIsSelectable(true);
        row.addView(kt, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.38f));
        row.addView(vt, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.62f));
        return row;
    }

    // ------------------------------------------------------------------ 站点卡片

    /**
     * 站点卡片。首帧构建骨架，之后只调 update(snap) 改文字与环形进度，
     * 这样每秒自动刷新也不会整页重建、不会闪。
     */
    public static class SiteCard extends LinearLayout {

        private final Site site;
        private final int accent;
        private final TextView bal;
        private final TextView platChip;
        private final LinearLayout sub;
        private final RingView ring;
        private final View statusDot;
        private final GradientDrawable statusDotBg;
        private final LinearLayout statusBox;
        private final TextView status;
        private final TextView latency;
        private final TextView ago;

        public SiteCard(Context c, Site s, int accentColor,
                        OnClickListener onClick, OnLongClickListener onLong) {
            super(c);
            site = s;
            accent = accentColor;
            setOrientation(VERTICAL);
            android.graphics.drawable.Drawable glassBg = U.glassCardRipple(c, 20f, accentColor);
            if (glassBg != null) {
                setBackground(glassBg);
                setElevation(U.dp(c, 2));
            } else {
                GradientDrawable bg = U.gradient(U.blend(U.BG, accentColor, 0.055f), U.CARD, 20f, c);
                bg.setStroke(Math.max(1, U.dp(c, 0.8f)), U.alpha(accentColor, 0.16f));
                setBackground(ripple(bg));
            }
            U.pad(this, c, 14, 11, 12, 11);

            LinearLayout top = U.row(c);
            top.addView(avatar(c, s.name, s.base(), accentColor, 28));
            top.addView(space(c, 8, 1));

            LinearLayout titleBox = U.col(c);
            LinearLayout nameRow = U.row(c);
            TextView name = U.tv(c, s.name, 13f, U.TEXT, false);
            name.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            nameRow.addView(name, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            nameRow.addView(space(c, 6, 1));
            platChip = chip(c, typeLabel(s.type), accentColor);
            nameRow.addView(platChip);
            titleBox.addView(nameRow);
            TextView host = U.tv(c, U.host(s.base()), 9.5f, U.DIM2, false);
            host.setSingleLine(true);
            host.setEllipsize(android.text.TextUtils.TruncateAt.END);
            titleBox.addView(host);
            top.addView(titleBox, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            addView(top);

            addView(space(c, 1, 8));

            LinearLayout mid = U.row(c);
            LinearLayout left = U.col(c);
            bal = U.num(c, "—", 18f, U.DIM);
            bal.setSingleLine(true);
            left.addView(bal);
            mid.addView(left, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            // 连接状态贴余额行右端（环图左侧）
            statusBox = U.row(c);
            statusDotBg = new GradientDrawable();
            statusDotBg.setShape(GradientDrawable.OVAL);
            statusDotBg.setColor(U.DIM2);
            statusDot = new View(c);
            statusDot.setBackground(statusDotBg);
            statusDot.setLayoutParams(U.lp(U.dp(c, 6), U.dp(c, 6)));
            statusBox.addView(statusDot);
            statusBox.addView(space(c, 5, 1));
            status = U.tv(c, "未刷新", 9.5f, U.DIM2, false);
            status.setSingleLine(true);
            statusBox.addView(status);
            mid.addView(statusBox);

            ring = new RingView(c);
            ring.setLayoutParams(U.lp(U.dp(c, 42), U.dp(c, 42)));
            mid.addView(ring);
            addView(mid);

            addView(space(c, 1, 8));
            // 今日数据与「延迟 / 检测」同一排：今日在左，延迟与检测在右
            LinearLayout foot = U.row(c);
            sub = U.col(c);
            foot.addView(sub, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            latency = U.tv(c, "—", 9.5f, U.DIM2, false);
            latency.setSingleLine(true);
            foot.addView(latency);
            foot.addView(space(c, 14, 1));
            ago = U.tv(c, "—", 9.5f, U.DIM2, false);
            ago.setSingleLine(true);
            foot.addView(ago);
            addView(foot);

            setOnClickListener(onClick);
            setOnLongClickListener(onLong);
        }

        public Site site() {
            return site;
        }

        /** 更新动态内容。snap 为 null 表示还没拉过。 */
        public void update(Snap snap) {
            Context c = getContext();
            DailyTime.Window now = DailyTime.capture();
            if (snap != null) snap.expireDay(now);
            String sym = snap == null || snap.currency == null ? "$" : snap.currency;
            String plat = snap != null && snap.platform != null && !snap.platform.isEmpty()
                    ? snap.platform : typeLabel(site.type);
            if (!plat.contentEquals(platChip.getText())) platChip.setText(plat);

            String balText;
            int balColor = U.TEXT;
            if (snap == null || snap.loading) {
                balText = "—";
                balColor = U.DIM;
            } else if (Snap.isNum(snap.balance)) {
                balText = U.money(snap.balance, sym);
                balColor = snap.balance <= 0 ? U.RED : U.TEXT;
            } else if (snap.ok) {
                balText = "未提供";
                balColor = U.DIM;
            } else {
                balText = "—";
                balColor = U.DIM2;
            }
            bal.setText(balText);
            bal.setTextColor(balColor);

            sub.removeAllViews();
            if (snap != null && snap.ok) {
                String scopeTag = snap.todayCurrent(now) && !snap.localToday(now) ? " · 站点日" : "";
                boolean hasToday = Snap.isNum(snap.todayUsed) || snap.todayRequests >= 0;
                // 站点没有今日数据时整段不显示，不留「今日 未提供」这种空话
                String dayText = hasToday ? dayText(snap, sym, now) : "";
                if (!dayText.isEmpty()) {
                    TextView daily = U.tv(c, "今日 " + dayText + scopeTag,
                            9.5f, U.DIM, false);
                    daily.setSingleLine(true);
                    daily.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    sub.addView(daily, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                }
            } else if (snap != null && snap.error != null) {
                TextView err = U.tv(c, snap.error, 10f, U.RED, false);
                err.setSingleLine(true);
                err.setEllipsize(android.text.TextUtils.TruncateAt.END);
                err.setMaxWidth(U.dp(c, 190));
                sub.addView(err, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            } else {
                sub.addView(U.tv(c, "等待刷新", 10f, U.DIM2, false), new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }

            float prog = snap == null ? 0f : (float) snap.usedRatio();
            String rt;
            if (snap == null || snap.loading) {
                rt = "…";
            } else if (!snap.ok) {
                rt = "!";
            } else if (Snap.isNum(snap.balance) && Snap.isNum(snap.used) && snap.balance + snap.used > 0) {
                rt = Math.round(prog * 100) + "%";
            } else {
                rt = "—";
            }
            boolean hasRatio = snap != null && snap.ok && Snap.isNum(snap.balance)
                    && Snap.isNum(snap.used) && snap.balance + snap.used > 0;
            // 没有“已用/总额”比例时环形图只会显示一个空洞的破折号，直接隐藏，把宽度让给余额
            ring.setVisibility(hasRatio ? VISIBLE : GONE);
            statusBox.setPadding(0, 0, hasRatio ? U.dp(c, 8) : 0, 0);
            ring.set(snap != null && snap.ok ? accent : U.RED, prog, rt);

            int statusColor = snap == null ? U.DIM2
                    : (snap.loading ? U.BLUE : (snap.ok ? U.GREEN : U.RED));
            statusDotBg.setColor(statusColor);
            status.setText(snap == null ? "未刷新" : snap.statusText());
            status.setTextColor(statusColor);

            // 延迟分档：≤500ms 良好（绿）、501–800ms 一般（黄）、>800ms 差（红）
            if (snap != null && snap.latencyMs > 0) {
                String grade;
                int gradeColor;
                if (snap.latencyMs <= 500) {
                    grade = "良好";
                    gradeColor = U.GREEN;
                } else if (snap.latencyMs <= 800) {
                    grade = "一般";
                    gradeColor = U.YELLOW;
                } else {
                    grade = "差";
                    gradeColor = U.RED;
                }
                latency.setText(snap.latencyMs + " ms " + grade);
                latency.setTextColor(gradeColor);
            } else {
                latency.setText(snap == null || snap.loading ? "…" : "—");
                latency.setTextColor(U.DIM2);
            }
            // 上次检测：明确到秒/分/小时，不再用「刚刚」
            ago.setText(snap != null && snap.ts > 0 ? U.agoPrecise(snap.ts) + "检测" : "—");
        }
    }

    /** 站点卡片（兼容旧调用：构建后立即填入数据）。 */
    public static SiteCard siteCard(Context c, Site s, Snap snap, int accentColor,
                                    View.OnClickListener onClick, View.OnLongClickListener onLong) {
        SiteCard card = new SiteCard(c, s, accentColor, onClick, onLong);
        card.update(snap);
        return card;
    }

    public static String typeLabel(String type) {
        if ("newapi".equals(type)) return "New API";
        if ("openai".equals(type)) return "OpenAI 兼容";
        if ("openrouter".equals(type)) return "OpenRouter";
        return "自动识别";
    }

    // ------------------------------------------------------------------ 柱状图

    public static String dayLabel(String date, String today) {
        if (date == null || date.length() < 10) return date == null ? "" : date;
        if (date.equals(today)) return "今天";
        return date.substring(5);
    }

    public static String dayText(Snap snap, String sym, DailyTime.Window now) {
        if (snap == null || !snap.todayCurrent(now)) return snap != null && snap.dayExpired ? "待刷新" : "—";
        // 只拼真正拿到的部分：站点可能只给金额、只给次数，缺的那段不留破折号
        StringBuilder sb = new StringBuilder();
        if (Snap.isNum(snap.todayUsed)) sb.append(U.moneyShort(snap.todayUsed, sym));
        if (snap.todayRequests >= 0) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append(U.count(snap.todayRequests)).append(" 次");
        }
        return sb.toString();
    }

    /** 柱顶数值：统一两位小数，金额很大时省略小数。 */
    private static String chartValue(double v) {
        if (!Snap.isNum(v)) return "";
        double a = Math.abs(v);
        if (a == 0) return "0";
        if (a >= 100) return String.format(Locale.US, "%.0f", a);
        if (a >= 0.01) return String.format(Locale.US, "%.2f", a);
        return String.format(Locale.US, "%.3f", a);
    }

    /** 近 7 天消耗卡片：标题 + 合计 + 日均/峰值 + 柱状图。 */
    public static View chartCard(Context c, String title, String chipText, String totalText,
                                 String subText, List<Snap.Day> days, int accent, boolean localLabels) {
        LinearLayout card = U.col(c);
        android.graphics.drawable.Drawable gb = U.glassCard(c, 20f, accent);
        if (gb != null) {
            card.setBackground(gb);
            card.setElevation(U.dp(c, 2));
        } else {
            GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{U.CHART_1, U.CHART_2});
            bg.setCornerRadius(U.dp(c, 20));
            bg.setStroke(Math.max(1, U.dp(c, 0.8f)), U.alpha(accent, 0.16f));
            card.setBackground(bg);
        }
        U.pad(card, c, 14, 10, 14, 9);

        LinearLayout r1 = U.row(c);
        r1.addView(U.tv(c, title, 11.5f, U.HERO_LABEL, false));
        r1.addView(flex(c));
        if (chipText != null && !chipText.isEmpty()) r1.addView(chip(c, chipText, accent));
        card.addView(r1);
        card.addView(space(c, 1, 5));

        // 总消耗与「日均 / 峰值」排同一行：总额靠左，日均等信息右对齐
        LinearLayout figure = U.row(c);
        figure.setGravity(Gravity.BOTTOM);
        TextView t = U.num(c, totalText, 19f, U.TEXT);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        figure.addView(t, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (subText != null && !subText.isEmpty()) {
            TextView sub = U.tv(c, subText, 10f, U.DIM2, false);
            sub.setSingleLine(true);
            sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.leftMargin = U.dp(c, 10);
            slp.bottomMargin = U.dp(c, 4);
            figure.addView(sub, slp);
        }
        card.addView(figure);

        ChartView chart = buildChart(c, days, accent, localLabels);
        if (chart != null) {
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, U.dp(c, 80));
            clp.topMargin = U.dp(c, 5);
            card.addView(chart, clp);
        }
        return card;
    }


    /** 详情页仍复用同一套柱状图绘制，保证两处视觉与数值格式一致。 */
    public static View barChart(Context c, List<Snap.Day> days, int accent, boolean localLabels) {
        ChartView chart = buildChart(c, days, accent, localLabels);
        if (chart != null) {
            chart.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, U.dp(c, 92)));
        }
        return chart == null ? new LinearLayout(c) : chart;
    }

    private static ChartView buildChart(Context c, List<Snap.Day> days, int accent, boolean localLabels) {
        int n = days == null ? 0 : days.size();
        if (n == 0) return null;
        String[] labels = new String[n], values = new String[n], keys = new String[n];
        boolean[] known = new boolean[n], today = new boolean[n];
        double[] costs = new double[n];
        double max = 0;
        String todayDate = localLabels ? DailyTime.capture().date : "";
        for (int i = 0; i < n; i++) {
            Snap.Day d = days.get(i);
            labels[i] = dayLabel(d.date, todayDate);
            known[i] = Snap.isNum(d.cost);
            costs[i] = known[i] ? d.cost : 0;
            if (known[i]) max = Math.max(max, d.cost);
            values[i] = known[i] ? chartValue(d.cost) : "";
            // 最后一根永远是窗口里最近的一天：给高亮，但“今天”这个词只在本地口径下使用
            today[i] = i == n - 1 || (localLabels && d.date != null && d.date.equals(todayDate));
            keys[i] = "chart:" + (localLabels ? "L:" : "S:") + (d.date == null ? i : d.date);
        }
        ChartView chart = new ChartView(c);
        chart.setData(labels, values, known, today, keys, costs, max, accent);
        return chart;
    }

    // ------------------------------------------------------------------ 汇总卡

    /** 汇总卡数据：多币种折算后的总余额 + 今日消耗 / 在线 / 今日请求。 */
    public static final class Hero {
        public String label = "总余额";
        public String value = "—";
        /** 第二种及以后的币种，按“＋¥3.64”并列显示，不做任何汇率换算。 */
        public String extra = "";
        public float valueSp = 30f;
        /** 折算说明或站数，显示在大字下面一行。 */
        public String note = "";
        /** 口径标签：站点日 / Key；为空表示本地日、账户口径。 */
        public String basis = "";
        public boolean loading;
        public String onlineText = "0/0";
        public int onlineColor = U.GREEN;
        public String usedLabel = "今日消耗", usedText = "—", usedCover = "";
        public String reqsLabel = "今日请求", reqsText = "—", reqsCover = "";
    }

    public static View summaryCard(Context c, Hero h) {
        LinearLayout card = U.col(c);
        android.graphics.drawable.Drawable heroGlass = U.glassCard(c, 22f, U.GREEN);
        if (heroGlass != null) {
            card.setBackground(heroGlass);
            card.setElevation(U.dp(c, 3));
        } else {
            GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{U.HERO_1, U.HERO_2, U.HERO_3});
            bg.setCornerRadius(U.dp(c, 22));
            bg.setStroke(Math.max(1, U.dp(c, 0.9f)), U.HERO_STROKE);
            card.setBackground(bg);
        }
        U.pad(card, c, 16, 12, 16, 12);

        LinearLayout r1 = U.row(c);
        TextView label = U.tv(c, h.label, 11.5f, U.HERO_LABEL, false);
        label.setSingleLine(true);
        r1.addView(label);
        r1.addView(flex(c));
        r1.addView(chip(c, h.loading ? "同步中" : "已同步", h.loading ? U.BLUE : U.GREEN));
        card.addView(r1);
        card.addView(space(c, 1, 5));

        LinearLayout valueRow = U.row(c);
        valueRow.setGravity(Gravity.BOTTOM);
        TextView t = U.num(c, h.value, h.valueSp, U.HERO_VALUE);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        valueRow.addView(t);
        if (h.extra != null && !h.extra.isEmpty()) {
            valueRow.addView(space(c, 8, 1));
            TextView ex = U.num(c, h.extra, Math.max(14f, h.valueSp * 0.55f), U.HERO_LABEL);
            ex.setSingleLine(true);
            valueRow.addView(ex);
        }
        card.addView(valueRow);

        if (h.note != null && !h.note.isEmpty()) {
            TextView note = U.tv(c, h.note, 10f, U.HERO_LABEL2, false);
            note.setSingleLine(true);
            note.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nlp.topMargin = U.dp(c, 3);
            card.addView(note, nlp);
        }

        card.addView(space(c, 1, 8));
        card.addView(hline(c, U.alpha(U.HERO_LABEL, 0.18f)));
        card.addView(space(c, 1, 7));

        LinearLayout r2 = U.row(c);
        r2.addView(metric(c, h.usedLabel, h.usedText, h.usedCover, U.HERO_STAT),
                U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        r2.addView(vsep(c));
        r2.addView(metric(c, "在线", h.onlineText, "", h.onlineColor),
                U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.72f));
        r2.addView(vsep(c));
        r2.addView(metric(c, h.reqsLabel, h.reqsText, h.reqsCover, U.HERO_STAT),
                U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(r2);
        return card;
    }

    /** 一项指标：小标题（可带覆盖率）+ 一行数值，标签强制单行不换行。 */
    private static View metric(Context c, String label, String value, String cover, int valueColor) {
        LinearLayout col = U.col(c);
        LinearLayout top = U.row(c);
        TextView kt = U.tv(c, label, 9.5f, U.HERO_LABEL2, false);
        kt.setSingleLine(true);
        kt.setEllipsize(android.text.TextUtils.TruncateAt.END);
        top.addView(kt);
        if (cover != null && !cover.isEmpty()) {
            top.addView(space(c, 5, 1));
            TextView ct = U.tv(c, cover, 8.5f, U.HERO_LABEL2, false);
            ct.setSingleLine(true);
            top.addView(ct);
        }
        col.addView(top);
        col.addView(space(c, 1, 3));
        TextView vt = U.num(c, value, 13.5f, valueColor);
        vt.setSingleLine(true);
        vt.setEllipsize(android.text.TextUtils.TruncateAt.END);
        col.addView(vt);
        return col;
    }

    private static View vsep(Context c) {
        View v = new View(c);
        v.setBackgroundColor(U.alpha(U.HERO_LABEL, 0.16f));
        LinearLayout.LayoutParams lp = U.lp(Math.max(1, U.dp(c, 0.8f)), U.dp(c, 26));
        lp.setMargins(U.dp(c, 10), 0, U.dp(c, 10), 0);
        v.setLayoutParams(lp);
        return v;
    }

    /** 空状态。 */
    public static View emptyState(Context c, View.OnClickListener onAdd) {
        LinearLayout col = U.col(c);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        U.pad(col, c, 24, 48, 24, 40);

        TextView ic = U.tv(c, "◎", 44f, U.FAINT, false);
        ic.setGravity(Gravity.CENTER);
        col.addView(ic);
        col.addView(space(c, 1, 14));
        TextView t1 = U.tv(c, "还没有添加中转站", 16f, U.TEXT, true);
        t1.setGravity(Gravity.CENTER);
        col.addView(t1);
        col.addView(space(c, 1, 8));
        TextView t2 = U.tv(c, "把常用的中转站加进来，一个界面看全部余额与用量", 12.5f, U.DIM, false);
        t2.setGravity(Gravity.CENTER);
        col.addView(t2);
        col.addView(space(c, 1, 20));

        TextView btn = U.tv(c, "＋  添加第一个站点", 14f, U.ON_ACCENT, true);
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(U.round(U.GREEN, 14f, c));
        U.pad(btn, c, 22, 13, 22, 13);
        btn.setOnClickListener(onAdd);
        col.addView(btn);
        return col;
    }

    public static String join(List<String> list, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(list.get(i));
        }
        return sb.toString();
    }
}
