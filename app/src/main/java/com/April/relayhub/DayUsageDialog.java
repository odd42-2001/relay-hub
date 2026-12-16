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
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

/** 某一天的明细：这一天里每个站点各用了多少。 */
public class DayUsageDialog extends Dialog {

    public DayUsageDialog(Context c, String date, List<UsageDialog.Entry> entries,
                          UsageReport.Row row, boolean siteDay, String scope) {
        super(c, R.style.SheetTheme);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        build(c, date, entries, row, siteDay, scope);
    }

    private void build(Context c, String date, List<UsageDialog.Entry> entries,
                       UsageReport.Row row, boolean siteDay, String scope) {
        final ScrollView scroll = new ScrollView(c);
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
        LinearLayout titleBox = U.col(c);
        LinearLayout line1 = U.row(c);
        line1.setGravity(Gravity.BOTTOM);
        line1.addView(U.tv(c, md(date), 16f, U.TEXT, true));
        TextView wd = U.tv(c, weekday(date), 10f, U.DIM2, false);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wlp.leftMargin = U.dp(c, 6);
        wlp.bottomMargin = U.dp(c, 2);
        line1.addView(wd, wlp);
        titleBox.addView(line1);

        int sites = 0;
        for (UsageDialog.Entry e : entries) if (row.bySite.containsKey(e.snap)) sites++;
        StringBuilder meta = new StringBuilder();
        meta.append(sites).append(" 站 · ").append(siteDay ? "站点日" : "本地日")
                .append(" · ").append("ACCOUNT".equals(scope) ? "账户" : "Key");
        titleBox.addView(U.tv(c, meta.toString(), 10f, U.DIM2, false));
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

        root.addView(Views.space(c, 1, 12));
        // 当天合计：多币种并列，不换算
        if (row.cell.anyCost()) {
            LinearLayout sum = U.col(c);
            GradientDrawable sbg = U.round(U.GROUP, 16f, c);
            sbg.setStroke(Math.max(1, U.dp(c, 0.8f)), U.LINE_SOFT);
            sum.setBackground(sbg);
            U.pad(sum, c, 12, 10, 12, 10);
            sum.addView(U.tv(c, "当天合计", 10f, U.DIM2, false));
            StringBuilder money = new StringBuilder();
            for (Map.Entry<String, Double> e : row.cell.costs.entrySet()) {
                if (money.length() > 0) money.append('＋');
                money.append(U.money(e.getValue(), e.getKey()));
            }
            TextView total = U.num(c, money.toString(), 22f, U.TEXT);
            total.setSingleLine(true);
            total.setPadding(0, U.dp(c, 4), 0, 0);
            sum.addView(total);
            root.addView(sum);
            root.addView(Views.space(c, 1, 12));
        }

        for (UsageDialog.Entry e : entries) {
            UsageReport.Cell own = row.bySite.get(e.snap);
            if (own == null) continue;
            root.addView(siteBlock(c, e.site.name, own));
            root.addView(Views.space(c, 1, 7));
        }

        TextView note = U.tv(c, "站点只有按天汇总；逐条调用记录要站点开放 /api/log，这几个站都未返回。",
                9.5f, U.HINT_FG, false);
        note.setLineSpacing(U.dp(c, 1.5f), 1f);
        root.addView(note);

        scroll.addView(root, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(Sheet.panelFit(c, scroll, this, 56, 40));
        Sheet.panelWindow(this);
    }

    private View siteBlock(Context c, String name, UsageReport.Cell own) {
        LinearLayout box = U.col(c);
        GradientDrawable sbg = U.round(U.GROUP, 16f, c);
        sbg.setStroke(Math.max(1, U.dp(c, 0.8f)), U.LINE_SOFT);
        box.setBackground(sbg);
        U.pad(box, c, 12, 10, 12, 10);
        LinearLayout head = U.row(c);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView n = U.tv(c, name, 12.5f, U.TEXT, true);
        n.setSingleLine(true);
        n.setEllipsize(TextUtils.TruncateAt.END);
        head.addView(n, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (own.anyCost()) {
            StringBuilder cost = new StringBuilder();
            for (Map.Entry<String, Double> e : own.costs.entrySet()) {
                if (cost.length() > 0) cost.append('＋');
                cost.append(U.money(e.getValue(), e.getKey()));
            }
            TextView money = U.num(c, cost.toString(), 13.5f, U.GREEN);
            money.setSingleLine(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = U.dp(c, 8);
            head.addView(money, lp);
        }
        box.addView(head);

        StringBuilder sub = new StringBuilder();
        if (own.requests >= 0) sub.append(U.count(own.requests)).append(" 次请求");
        if (own.tokens >= 0) {
            if (sub.length() > 0) sub.append(" · ");
            sub.append(U.count(own.tokens)).append(" tokens");
        }
        if (sub.length() > 0) {
            TextView s = U.tv(c, sub.toString(), 10f, U.DIM, false);
            s.setPadding(0, U.dp(c, 3), 0, 0);
            box.addView(s);
        }

        CharSequence detail = UsageDialog.detailSpans(
                "输入", own.inTok >= 0 ? U.count(own.inTok) : null,
                "输出", own.outTok >= 0 ? U.count(own.outTok) : null,
                "缓存读", own.cacheRead > 0 ? U.count(own.cacheRead) : null,
                "缓存写", own.cacheWrite > 0 ? U.count(own.cacheWrite) : null);
        if (detail.length() > 0) {
            TextView d = U.tv(c, detail, 9.5f, U.DIM2, false);
            d.setPadding(0, U.dp(c, 2), 0, 0);
            box.addView(d);
        }
        return box;
    }

    private static String md(String date) {
        return date != null && date.length() >= 10 ? date.substring(5) : (date == null ? "" : date);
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
