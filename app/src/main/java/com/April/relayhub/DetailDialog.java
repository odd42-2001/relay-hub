package com.April.relayhub;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/** 站点详情面板。 */
public class DetailDialog extends Dialog {

    public interface Listener {
        void onEdit(Site site);

        void onDelete(Site site);

        void onRefresh(Site site);

        void onOpenWeb(Site site);

        void onDataUpdated(Site site, Snap snapshot);
    }

    private final Site site;
    private Snap snap;
    private String sym;
    private final String configurationIdentity;
    private final LatestOnly<Snap> logTasks = new LatestOnly<>();
    private volatile boolean disposed;
    private boolean hostActive;
    private ScrollView contentScroll;
    private final Listener listener;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final ExecutorService modelIo = Executors.newSingleThreadExecutor();
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());

    private TextView tvBig;
    private TextView tvLine2;
    private RingView ringView;
    private GradientDrawable statusDotBg;
    private TextView tvStatus;
    private TextView tvLatency;
    private TextView tvClock;
    private LinearLayout errSlot;
    private LinearLayout factsSlot;
    private LinearLayout sourceSlot;
    private LinearLayout logsWrap;
    private LinearLayout todayWrap;
    private LinearLayout todayOnly;
    private TextView modelExpand;
    private boolean modelExpanded;
    private boolean modelsRequested;
    private boolean heightLocked;
    private LinearLayout modelWrap;
    private LinearLayout rawWrap;
    private String factsSig = "";
    private String sourceSig = "";
    private String logsSig = "";
    private boolean logsQueried;
    private LinearLayout logsBox;
    private TextView tvToday;
    private TextView todayHint;
    private TextView periodHeading;
    private LinearLayout dailyBox;
    private int periodAccent;
    private String periodSig = "";
    private final Runnable dayTicker = new Runnable() {
        @Override public void run() {
            if (!isShowing()) return;
            refreshPeriod();
            ui.postDelayed(this, 1000L);
        }
    };
    private TextView modelTitle;
    private TextView modelList;
    private TextView rawBody;

    public DetailDialog(Context c, Site site, Snap snap, Listener l) {
        super(c, R.style.SheetTheme);
        this.site = site.copy();
        this.configurationIdentity = RequestGuard.identity(this.site);
        this.snap = snap;
        this.listener = l;
        // 主界面已经预取过模型清单：第一帧就填上，避免第一次打开空、第二次才有导致的尺寸差异
        if (this.snap != null && this.snap.models.isEmpty()) {
            java.util.List<String> cached = Net.cachedModels(this.site);
            if (cached != null) {
                this.snap.models = new ArrayList<>(cached);
                this.snap.modelCount = cached.size();
            }
        }
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        logTasks.offer(wantsLogs(snap) ? snap : null);
        rebuildContent(0, false);
    }

    public String siteId() { return site.id; }

    public boolean matchesConfiguration(Site latest) {
        return !disposed && latest != null && site.id.equals(latest.id)
                && configurationIdentity.equals(RequestGuard.identity(latest));
    }

    /** Rebind every fact/status/amount, not just the day fields, without closing the panel. */
    private void rebuildContent(final int scrollY, boolean rawExpanded) {
        Context c = getContext();
        final Site site = this.site;
        final Snap snap = this.snap;
        if (snap != null) snap.expireDay(DailyTime.capture());
        periodSig = "";
        int accent = site.color == 0 ? U.GREEN : site.color;
        periodAccent = accent;
        sym = snap != null && snap.currency != null ? snap.currency : "$";

        final ScrollView scroll = new ScrollView(c);
        contentScroll = scroll;
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);

        LinearLayout root = U.col(c);
        GradientDrawable bg = U.round(U.PANEL_BG, 20f, c);
        bg.setStroke(Math.max(1, U.dp(c, 0.9f)), U.LINE);
        android.graphics.drawable.Drawable panelGlass = U.glassPanel(c, 20f);
        // 圆角背景放在固定的滚动容器上：内容再长，滚到顶/底时边缘仍是圆角
        scroll.setBackground(panelGlass != null ? panelGlass : bg);
        scroll.setClipToOutline(true);
        U.pad(root, c, 14, 10, 14, 10);

        // 顶部
        LinearLayout top = U.row(c);
        top.addView(Views.avatar(c, site.name, site.base(), accent, 40));
        top.addView(Views.space(c, 11, 1));
        LinearLayout nameBox = U.col(c);
        LinearLayout nrow = U.row(c);
        TextView name = U.tv(c, site.name, 15f, U.TEXT, true);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        nrow.addView(name);
        nrow.addView(Views.space(c, 7, 1));
        nrow.addView(Views.chip(c, snap != null && !snap.platform.isEmpty()
                ? snap.platform : Views.typeLabel(site.type), accent));
        nameBox.addView(nrow);
        TextView host = U.tv(c, U.host(site.base()), 10f, U.DIM2, false);
        host.setSingleLine(true);
        nameBox.addView(host);
        top.addView(nameBox, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = U.tv(c, "✕", 13f, U.DIM, false);
        close.setGravity(Gravity.CENTER);
        close.setBackground(U.round(U.BTN_BG, 11f, c));
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dismiss();
            }
        });
        top.addView(close, U.lp(U.dp(c, 30), U.dp(c, 30)));
        root.addView(top);

        root.addView(Views.space(c, 1, 9));

        // 数字区
        LinearLayout nums = U.row(c);
        LinearLayout left = U.col(c);
        left.addView(U.tv(c, "当前余额", 11f, U.DIM, false));
        tvBig = U.num(c, "—", 26f, U.TEXT);
        tvBig.setSingleLine(true);
        left.addView(Views.space(c, 1, 2));
        left.addView(tvBig);
        left.addView(Views.space(c, 1, 4));
        // Lifetime totals keep their own labels; the daily value has a separate, live-expiring section.
        tvLine2 = U.tv(c, "累计消耗 —　计费额度 —", 10f, U.DIM, false);
        left.addView(tvLine2);
        nums.addView(left, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ringView = new RingView(c);
        ringView.setLayoutParams(U.lp(U.dp(c, 74), U.dp(c, 74)));
        nums.addView(ringView);
        root.addView(nums);

        // 状态行
        root.addView(Views.space(c, 1, 5));
        root.addView(Views.hline(c, U.LINE_SOFT));
        root.addView(Views.space(c, 1, 5));
        LinearLayout stRow = U.row(c);
        View statusDot = new View(c);
        statusDotBg = new GradientDrawable();
        statusDotBg.setShape(GradientDrawable.OVAL);
        statusDotBg.setColor(U.DIM);
        statusDot.setBackground(statusDotBg);
        statusDot.setLayoutParams(U.lp(U.dp(c, 6), U.dp(c, 6)));
        stRow.addView(statusDot);
        stRow.addView(Views.space(c, 6, 1));
        tvStatus = U.tv(c, "—", 10f, U.DIM, false);
        stRow.addView(tvStatus);
        stRow.addView(Views.space(c, 10, 1));
        tvLatency = U.tv(c, "", 10f, U.DIM2, false);
        stRow.addView(tvLatency);
        stRow.addView(Views.flex(c));
        tvClock = U.tv(c, "—", 10f, U.DIM2, false);
        stRow.addView(tvClock);
        root.addView(stRow);

        errSlot = U.col(c);
        root.addView(errSlot);

        // 操作按钮（放在顶部，免得要滚过长列表才能找到）
        root.addView(Views.space(c, 1, 6));
        LinearLayout btns = U.row(c);
        btns.addView(smallBtn(c, "刷新", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                listener.onRefresh(site);
                dismiss();
            }
        }));
        btns.addView(Views.space(c, 8, 1));
        btns.addView(smallBtn(c, "编辑", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dismiss();
                listener.onEdit(site);
            }
        }));
        btns.addView(Views.space(c, 8, 1));
        btns.addView(smallBtn(c, "打开网页", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                listener.onOpenWeb(site);
            }
        }));
        btns.addView(Views.space(c, 8, 1));
        TextView del = smallBtn(c, "删除", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dismiss();
                listener.onDelete(site);
            }
        });
        del.setTextColor(U.RED);
        btns.addView(del);
        root.addView(btns);

        // 明细
        factsSlot = U.col(c);
        root.addView(factsSlot);
        sourceSlot = U.col(c);
        root.addView(sourceSlot);

        // 今日区整块可见性由数据决定：站点没给今日/近 7 日数据时整块不出现
        todayWrap = U.col(c);
        root.addView(todayWrap);
        // 没有今日数据时，标题、金额、提示一起消失，不给破折号占位
        todayOnly = U.col(c);
        todayWrap.addView(todayOnly);
        todayOnly.addView(Views.space(c, 1, 6));
        periodHeading = U.tv(c, "今日（本地）", 10.5f, U.TEXT, true);
        todayOnly.addView(sectionView(c, periodHeading));
        todayOnly.addView(Views.space(c, 1, 4));
        tvToday = U.tv(c, "—", 13f, U.TEXT, true);
        todayOnly.addView(tvToday);
        todayHint = U.tv(c, "未提供完整的本地日统计", 10f, U.HINT_FG, false);
        todayHint.setPadding(0, U.dp(c, 4), 0, 0);
        todayOnly.addView(todayHint);
        dailyBox = U.col(c);
        todayWrap.addView(dailyBox);
        refreshPeriod();

        // 模型：拿不到列表就整块不显示
        modelWrap = U.col(c);
        modelWrap.setVisibility(View.GONE);
        // 放在账户信息之后：每个 key 能用哪些模型，一眼就能看到，不用滚到最底下
        root.addView(modelWrap, Math.max(0, root.indexOfChild(sourceSlot)));
        modelWrap.addView(Views.space(c, 1, 6));
        modelTitle = U.tv(c, "可用模型", 10.5f, U.TEXT, true);
        modelWrap.addView(sectionView(c, modelTitle));
        modelWrap.addView(Views.space(c, 1, 4));
        modelList = U.tv(c, "", 10f, U.DIM, false);
        modelList.setLineSpacing(U.dp(c, 2f), 1f);
        modelList.setTextIsSelectable(true);
        modelWrap.addView(modelList);
        modelExpand = U.tv(c, "", 10f, U.GREEN, true);
        modelExpand.setPadding(0, U.dp(c, 5), 0, 0);
        modelExpand.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                modelExpanded = !modelExpanded;
                renderModels();
            }
        });
        modelWrap.addView(modelExpand);

        // 最近调用：站点没有可读日志时整块隐藏（含标题），不留空壳
        logsWrap = U.col(c);
        logsWrap.setVisibility(View.GONE);
        root.addView(logsWrap);
        logsWrap.addView(Views.space(c, 1, 6));
        logsWrap.addView(section(c, "最近调用"));
        TextView logHint = U.tv(c, "仅显示最近 25 条", 10f, U.HINT_FG, false);
        logHint.setPadding(0, U.dp(c, 3), 0, 0);
        logsWrap.addView(logHint);
        logsBox = U.col(c);
        logsWrap.addView(logsBox);

        // 原始响应：没有报文就整块不显示
        rawWrap = U.col(c);
        rawWrap.setVisibility(View.GONE);
        root.addView(rawWrap);
        rawWrap.addView(Views.space(c, 1, 6));
        TextView rawToggle = U.tv(c, "▸ 查看原始响应", 11.5f, U.DIM, false);
        rawToggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean show = rawBody.getVisibility() != View.VISIBLE;
                rawBody.setVisibility(show ? View.VISIBLE : View.GONE);
                ((TextView) v).setText(show ? "▾ 收起原始响应" : "▸ 查看原始响应");
            }
        });
        rawBody = U.tv(c, snap != null && !snap.raw.isEmpty() ? snap.raw : "（无）", 9.5f, U.RAW_FG, false);
        rawBody.setVisibility(rawExpanded ? View.VISIBLE : View.GONE);
        if (rawExpanded) rawToggle.setText("▾ 收起原始响应");
        rawBody.setTextIsSelectable(true);
        rawBody.setBackground(U.round(U.RAW_BG, 10f, c));
        U.pad(rawBody, c, 10, 8, 10, 8);
        LinearLayout.LayoutParams rbp = U.matchWrap();
        rbp.topMargin = U.dp(c, 6);
        rawBody.setLayoutParams(rbp);
        rawWrap.addView(rawToggle);
        rawWrap.addView(rawBody);

        scroll.addView(root, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(Sheet.panelFit(c, scroll, this, 36, 28));
        Sheet.panelWindow(this);
        // 首帧按当时内容定高，之后新内容只在面板里滚动，不再把面板撑大撑小（那会看起来闪一下）
        scroll.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int left, int top, int right, int bottom,
                                       int oldLeft, int oldTop, int oldRight, int oldBottom) {
                if (heightLocked) return;
                int h = bottom - top;
                if (h <= 0) return;
                heightLocked = true;
                int maxH = Math.round(getContext().getResources().getDisplayMetrics().heightPixels * 0.88f);
                ViewGroup.LayoutParams lp = v.getLayoutParams();
                lp.height = Math.min(h, maxH);
                v.setLayoutParams(lp);
                v.removeOnLayoutChangeListener(this);
            }
        });

        bindHeader();
        refreshDynamic();
        if (scrollY > 0) ui.post(new Runnable() {
            @Override public void run() {
                if (!disposed && contentScroll == scroll) scroll.scrollTo(0, scrollY);
            }
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        hostActive = true;
        refreshPeriod();
        // Dialog.show sets isShowing only after onStart returns.
        ui.post(new Runnable() { @Override public void run() { loadAsync(); loadModelsAsync(); } });
        ui.removeCallbacks(dayTicker);
        ui.postDelayed(dayTicker, 1000L);
    }

    /** A visible dialog may hold an older Snap than the activity map. Revalidate before resume. */
    public void onHostResume() {
        if (disposed || !isShowing()) return;
        hostActive = true;
        refreshDynamic();
        loadAsync();
        ui.removeCallbacks(dayTicker);
        ui.postDelayed(dayTicker, 1000L);
    }
    public void onHostPause() {
        hostActive = false;
        ui.removeCallbacks(dayTicker);
    }
    public void onHostDateCheck() { if (!disposed && isShowing()) refreshPeriod(); }

    /** Host already checked configuration identity; rebind the entire completed snapshot. */
    public void onHostSnapshot(Snap latest) {
        if (disposed || !isShowing() || latest == null || latest.loading
                || !site.id.equals(latest.siteId) || latest == snap) return;
        snap = latest;
        logTasks.offer(wantsLogs(latest) ? latest : null); // coalesce: never enqueue every host tick
        bindHeader();
        refreshDynamic();
        loadAsync();
    }

    private void dispose() {
        disposed = true;
        hostActive = false;
        logTasks.close();
        ui.removeCallbacksAndMessages(null);
        io.shutdownNow();
        modelIo.shutdownNow();
    }

    @Override public void dismiss() {
        dispose();
        super.dismiss();
    }

    @Override protected void onStop() {
        dispose(); // also covers back/outside cancellation and host window teardown
        super.onStop();
    }

    private static boolean wantsLogs(Snap value) {
        return value != null && value.ok && !value.loading
                && value.logs.isEmpty() && value.logsFail == null;
    }

    private void loadAsync() {
        if (disposed || !hostActive || !isShowing()) return;
        // 多数中转站不开放日志接口：每个面板只尝试一次，拿不到就整块隐藏，不反复请求
        if (logsQueried) return;
        logTasks.offer(wantsLogs(snap) ? snap : null);
        final Snap requestedSnap = logTasks.start();
        if (requestedSnap == null) return;
        logsQueried = true;
        final Site requestedSite = site.copy();
        refreshDynamic();
        try {
            io.execute(new Runnable() {
                @Override public void run() {
                    if (disposed) return;
                    try {
                        // These captured objects belong only to this task. Never read the mutable snap field.
                        Net.loadLogs(requestedSite, requestedSnap, 100);
                    } catch (Exception ignored) {
                        requestedSnap.logsFail = "日志获取失败，请刷新重试";
                    }
                    if (disposed) return;
                    ui.post(new Runnable() {
                        @Override public void run() {
                            if (disposed) return;
                            boolean publish = logTasks.canPublish(requestedSnap);
                            logTasks.complete(requestedSnap);
                            if (!hostActive || !isShowing()) return;
                            if (publish && snap == requestedSnap) {
                                refreshDynamic();
                                listener.onDataUpdated(requestedSite, requestedSnap);
                            }
                            // At most the newest snapshot follows this task; intermediates are discarded.
                            loadAsync();
                        }
                    });
                }
            });
        } catch (RejectedExecutionException stopped) {
            logTasks.complete(requestedSnap);
        }
    }

    private void refreshPeriod() {
        DailyTime.Window now = DailyTime.capture();
        if (snap != null) snap.expireDay(now);
        periodHeading.setText(snap == null ? "今日（本地）" : snap.periodLabel(now));
        String dayLine = Views.dayText(snap, sym, now);
        tvToday.setText(dayLine);
        tvToday.setVisibility(dayLine == null || dayLine.isEmpty() ? View.GONE : View.VISIBLE);
        todayHint.setText(snap == null ? "未提供完整的本地日统计" : snap.todayHint(now));
        List<Snap.Day> days = DailyStats.siteWeek(snap, now);
        boolean hasToday = snap != null && (Snap.isNum(snap.todayUsed) || snap.todayRequests >= 0);
        if (todayOnly != null) todayOnly.setVisibility(hasToday ? View.VISIBLE : View.GONE);
        if (todayWrap != null) {
            todayWrap.setVisibility(hasToday || !days.isEmpty() ? View.VISIBLE : View.GONE);
        }
        StringBuilder signature = new StringBuilder(snap == null ? "" : snap.dailyZone);
        for (Snap.Day d : days) signature.append(d.date).append(':').append(d.cost).append('/').append(d.requests);
        if (signature.toString().equals(periodSig)) return;
        periodSig = signature.toString();
        dailyBox.removeAllViews();
        if (days.isEmpty()) return;
        Context c = getContext();
        dailyBox.addView(Views.space(c, 1, 6));
        dailyBox.addView(section(c, "近 7 天"
                + (now.sameBounds(snap.dailyZone) ? "" : " · 站点日")));
        dailyBox.addView(Views.space(c, 1, 4));
        dailyBox.addView(Views.barChart(c, days, periodAccent, now.sameBounds(snap.dailyZone)));
        double sum = 0;
        int known = 0;
        for (Snap.Day d : days) if (Snap.isNum(d.cost)) { sum += d.cost; known++; }
        TextView total = U.tv(c, (known == 7 ? "合计 " : "已知 ")
                + (known == 0 ? "—" : U.money(sum, sym)) + " · " + known + "/7 天",
                10.5f, U.HINT_FG, false);
        total.setPadding(0, U.dp(c, 4), 0, 0);
        dailyBox.addView(total);
    }

    /** 模型列表：默认 6 行，点「展开全部」看完整清单。 */
    private void renderModels() {
        if (modelWrap == null || modelList == null) return;
        int n = snap == null || snap.models == null ? 0 : snap.models.size();
        if (n == 0) {
            modelWrap.setVisibility(View.GONE);
            return;
        }
        modelWrap.setVisibility(View.VISIBLE);
        int total = snap.modelCount > 0 ? snap.modelCount : n;
        modelTitle.setText("可用模型　" + total + " 个");
        int show = modelExpanded ? n : Math.min(3, n);
        modelList.setText(Views.join(snap.models.subList(0, show), "\n"));
        if (n > 3) {
            modelExpand.setVisibility(View.VISIBLE);
            modelExpand.setText(modelExpanded ? "收起" : "展开全部 " + n + " 个");
        } else {
            modelExpand.setVisibility(View.GONE);
        }
    }

    /** 用该站点的 Key 现拉一次模型清单；失败就保持隐藏，不显示解释性废话。 */
    private void loadModelsAsync() {
        if (modelsRequested || snap == null || site.apiKey.isEmpty()) return;
        modelsRequested = true;
        modelIo.execute(new Runnable() {
            @Override
            public void run() {
                final java.util.List<String> ids = Net.fetchModels(site);
                if (ids == null || ids.isEmpty()) return;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (disposed || snap == null) return;
                        snap.models = new ArrayList<>(ids);
                        snap.modelCount = ids.size();
                        renderModels();
                    }
                });
            }
        });
    }

    /** 只更新已存在的文本与图形，不重建视图树：宿主每次刷新都不会闪。 */
    private void bindHeader() {
        Context c = getContext();
        int accent = site.color == 0 ? U.GREEN : site.color;
        String symbol = snap != null && snap.currency != null ? snap.currency : "$";
        sym = symbol;
        boolean hasBal = snap != null && Snap.isNum(snap.balance);
        if (tvBig != null) {
            tvBig.setText(hasBal ? U.money(snap.balance, symbol) : "—");
            tvBig.setTextColor(hasBal && snap.balance <= 0 ? U.RED : U.TEXT);
        }
        if (tvLine2 != null) {
            boolean hasUsed = snap != null && Snap.isNum(snap.used);
            boolean hasTotal = snap != null && Snap.isNum(snap.total);
            if (!hasUsed && !hasTotal) {
                tvLine2.setVisibility(View.GONE);
            } else {
                tvLine2.setVisibility(View.VISIBLE);
                StringBuilder line = new StringBuilder();
                if (hasUsed) line.append("累计消耗 ").append(U.money(snap.used, symbol));
                if (hasTotal) {
                    if (line.length() > 0) line.append("　");
                    line.append("计费额度 ").append(U.money(snap.total, symbol));
                }
                tvLine2.setText(line);
            }
        }
        if (ringView != null) {
            float p = snap == null ? 0f : (float) snap.usedRatio();
            boolean ratioKnown = hasBal && Snap.isNum(snap.used) && snap.balance + snap.used > 0;
            ringView.set(snap != null && snap.ok ? accent : U.RED, p,
                    snap != null && snap.ok ? (ratioKnown ? Math.round(p * 100) + "%" : "—") : "!");
            // 没有比例时和站点卡片一样隐藏空环，避免一个空洞的大圈
            ringView.setVisibility(ratioKnown ? View.VISIBLE : View.GONE);
        }
        int statusColor = snap == null ? U.DIM : (snap.loading ? U.BLUE : (snap.ok ? U.GREEN : U.RED));
        if (statusDotBg != null) statusDotBg.setColor(statusColor);
        if (tvStatus != null) {
            tvStatus.setText(snap == null ? "尚未刷新" : snap.statusText());
            tvStatus.setTextColor(statusColor);
        }
        if (tvLatency != null) {
            boolean hasLatency = snap != null && snap.latencyMs > 0;
            tvLatency.setText(hasLatency ? snap.latencyMs + " ms" : "");
            tvLatency.setVisibility(hasLatency ? View.VISIBLE : View.GONE);
        }
        if (tvClock != null) {
            boolean hasClock = snap != null && snap.ts > 0;
            tvClock.setText(hasClock ? U.clock(snap.ts) : "");
            tvClock.setVisibility(hasClock ? View.VISIBLE : View.GONE);
        }
        if (errSlot != null) {
            errSlot.removeAllViews();
            if (snap != null && snap.error != null) {
                TextView err = U.tv(c, snap.error, 10.5f, U.RED, false);
                err.setBackground(U.roundStroke(U.ERR_BG, 10f, U.ERR_STROKE, 0.8f, c));
                U.pad(err, c, 10, 8, 10, 8);
                errSlot.addView(Views.space(c, 1, 6));
                errSlot.addView(err);
            }
        }
        bindFacts();
        bindSource();
    }

    private void bindFacts() {
        if (factsSlot == null) return;
        Context c = getContext();
        StringBuilder sig = new StringBuilder();
        if (snap != null) for (String[] kv : snap.facts) if (hasValue(kv[1])) sig.append(kv[0]).append('=').append(kv[1]).append(';');
        if (sig.toString().equals(factsSig)) return;
        factsSig = sig.toString();
        factsSlot.removeAllViews();
        if (snap == null || sig.length() == 0) return;
        factsSlot.addView(Views.space(c, 1, 6));
        factsSlot.addView(section(c, "账户信息"));
        factsSlot.addView(Views.space(c, 1, 4));
        for (String[] kv : snap.facts) {
            if (!hasValue(kv[1])) continue;
            LinearLayout r = Views.kvRow(c, kv[0], kv[1]);
            r.setPadding(0, U.dp(c, 3), 0, U.dp(c, 3));
            factsSlot.addView(r);
        }
    }

    private void bindSource() {
        if (sourceSlot == null) return;
        Context c = getContext();
        String symbol = snap != null && snap.currency != null ? snap.currency : "$";
        String srcText = snap != null && hasValue(snap.source) ? snap.source : null;
        String vText = snap != null && hasValue(snap.version) ? snap.version : null;
        String reqText = snap != null && snap.requestCount >= 0 ? U.count(snap.requestCount) + " 次" : null;
        String rangeCost = snap != null && Snap.isNum(snap.rangeUsed) ? U.money(snap.rangeUsed, symbol) : null;
        String rangeLabel = snap != null && hasValue(snap.rangeLabel) ? snap.rangeLabel : null;
        StringBuilder sig = new StringBuilder().append(srcText).append('|').append(vText).append('|')
                .append(reqText).append('|').append(rangeCost).append('|').append(rangeLabel);
        if (sig.toString().equals(sourceSig)) return;
        sourceSig = sig.toString();
        sourceSlot.removeAllViews();
        if (srcText == null && vText == null && reqText == null && rangeCost == null) {
            sourceSlot.setVisibility(View.GONE);
            return;
        }
        sourceSlot.setVisibility(View.VISIBLE);
        sourceSlot.addView(Views.space(c, 1, 6));
        sourceSlot.addView(section(c, "数据来源"));
        sourceSlot.addView(Views.space(c, 1, 4));
        if (srcText != null) {
            // 章节标题已经写了「数据来源」，这里只放值，避免同一句话出现两遍
            TextView sv = U.tv(c, srcText, 11f, U.TEXT, false);
            sv.setTextIsSelectable(true);
            sv.setPadding(0, U.dp(c, 3), 0, U.dp(c, 3));
            sourceSlot.addView(sv);
        }
        if (vText != null) addKV(sourceSlot, c, "站点版本", vText);
        if (reqText != null) addKV(sourceSlot, c, "累计请求", reqText);
        if (rangeCost != null) {
            addKV(sourceSlot, c, "区间消耗（非累计）", rangeCost);
            if (rangeLabel != null) addKV(sourceSlot, c, "查询区间", rangeLabel);
        }
    }

    private String logsSignature() {
        if (snap == null) return "";
        StringBuilder b = new StringBuilder();
        int n = Math.min(snap.logs.size(), 25);
        for (int i = 0; i < n; i++) {
            String[] row = snap.logs.get(i);
            for (String cellText : row) b.append(cellText).append(',');
            b.append(';');
        }
        return b.toString();
    }

    /** 有实际内容才算有值：空串、null、破折号都不显示。 */
    private static boolean hasValue(String v) {
        return v != null && v.length() > 0 && !"—".equals(v) && !"-".equals(v) && !"（无）".equals(v);
    }

    private void refreshDynamic() {
        refreshPeriod();
        if (snap == null) return;
        renderModels();
        if (rawWrap != null) rawWrap.setVisibility(hasValue(snap.raw) ? View.VISIBLE : View.GONE);
        if (snap.logs.isEmpty()) {
            logsBox.removeAllViews();
            logsSig = "";
            if (logsWrap != null) logsWrap.setVisibility(View.GONE);
            return;
        }
        if (logsWrap != null) logsWrap.setVisibility(View.VISIBLE);
        String logSig = logsSignature();
        if (logSig.equals(logsSig)) return;
        logsSig = logSig;
        logsBox.removeAllViews();
        LinearLayout head = U.row(getContext());
        head.addView(cell(getContext(), "时间", 56, U.DIM2, false));
        head.addView(cell(getContext(), "模型", 0, U.DIM2, false));
        head.addView(cell(getContext(), "额度", 62, U.DIM2, false));
        head.addView(cell(getContext(), "tokens", 72, U.DIM2, false));
        head.setPadding(0, U.dp(getContext(), 8), 0, U.dp(getContext(), 4));
        logsBox.addView(head);
        int n = Math.min(snap.logs.size(), 25);
        for (int i = 0; i < n; i++) {
            String[] row = snap.logs.get(i);
            LinearLayout r = U.row(getContext());
            r.setPadding(0, U.dp(getContext(), 5), 0, U.dp(getContext(), 5));
            r.addView(cell(getContext(), row[0], 56, U.DIM2, false));
            TextView m = cell(getContext(), row[1], 0, U.TEXT, false);
            m.setSingleLine(true);
            m.setEllipsize(android.text.TextUtils.TruncateAt.END);
            r.addView(m);
            r.addView(cell(getContext(), row[2], 62, U.ORANGE, false));
            r.addView(cell(getContext(), row[3], 72, U.DIM2, false));
            logsBox.addView(r);
            if (i < n - 1) logsBox.addView(Views.hline(getContext(), U.LINE_SOFT));
        }
    }

    private TextView cell(Context c, String s, int wDp, int color, boolean bold) {
        TextView t = U.tv(c, s, 10.5f, color, bold);
        t.setSingleLine(true);
        if (wDp > 0) {
            t.setLayoutParams(U.lp(U.dp(c, wDp), ViewGroup.LayoutParams.WRAP_CONTENT));
        } else {
            t.setLayoutParams(U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        return t;
    }

    private void addKV(LinearLayout parent, Context c, String k, String v) {
        LinearLayout r = Views.kvRow(c, k, v);
        r.setPadding(0, U.dp(c, 3), 0, U.dp(c, 3));
        parent.addView(r);
    }

    private View section(Context c, String title) {
        LinearLayout l = U.col(c);
        TextView t = U.tv(c, title, 11f, U.TEXT, true);
        l.addView(t);
        return l;
    }

    private View sectionView(Context c, View v) {
        LinearLayout l = U.col(c);
        l.addView(v);
        return l;
    }

    private TextView smallBtn(Context c, String text, View.OnClickListener l) {
        TextView t = U.tv(c, text, 11f, U.TEXT, true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(U.roundStroke(U.BTN2_BG, 12f, U.LINE_STRONG, 0.8f, c));
        U.pad(t, c, 10, 9, 10, 9);
        t.setOnClickListener(l);
        t.setLayoutParams(U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return t;
    }
}
