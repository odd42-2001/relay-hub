package com.April.relayhub;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.BroadcastReceiver;
import android.content.IntentFilter;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;

public class MainActivity extends Activity {

    private Store store;
    private ThreadPoolExecutor pool;
    private final RequestGuard requests = new RequestGuard();
    private final Map<String, FutureTask<Void>> jobs = new LinkedHashMap<>();
    private volatile boolean destroyed;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Map<String, Snap> snaps = new LinkedHashMap<>();

    private LinearLayout page;
    private LinearLayout summarySlot;
    private LinearLayout cardsBox;
    private TextView subTitle;
    private PullRefresh pull;
    private DetailDialog activeDetail;
    private final Map<String, Views.SiteCard> cardCache = new LinkedHashMap<>();
    private List<String> lastOrder = new ArrayList<>();

    private boolean firstRender = true;
    private int autoSec = 0;

    /** 下一次自动刷新的绝对时间：按固定节奏排，不把请求耗时算进间隔。 */
    private long nextTick = 0;

    /** 手指正在滑动：期间不重绘、不发起自动刷新，避免滑动时掉帧。 */
    private boolean scrolling = false;
    /** 手指按在列表上（含下拉手势期间）：任何重建与自动刷新都推迟，避免手势被打断。 */
    private boolean holding = false;
    /** 按住期间攒下的重绘请求，抬手后补一次。 */
    private boolean holdPendingRender = false;
    /** 退到后台时攒下的重绘请求，回前台再补；后台不画界面。 */
    private boolean pendingOnResume = false;
    /** 自己维护的前台标志：Activity 没有 isResumed()，Fragment 才有。 */
    private boolean resumed = false;
    private boolean pendingRender = false;
    private final Runnable scrollIdle = new Runnable() {
        @Override public void run() {
            scrolling = false;
            if (holding) {
                holdPendingRender |= pendingRender;
                pendingRender = false;
                return;
            }
            if (pendingRender) {
                pendingRender = false;
                render();
            }
        }
    };

    // Independent of network refresh: even refresh=OFF must never leave yesterday labelled today.
    private boolean dayReceiverRegistered;
    private final Runnable dayTicker = new Runnable() {
        @Override public void run() {
            if (invalidateDaily()) render();
            ui.postDelayed(this, 1000L);
        }
    };
    private final BroadcastReceiver dayReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            invalidateDaily();
            if (activeDetail != null) activeDetail.onHostDateCheck();
            topSig = null;
            render();
        }
    };
    private boolean invalidateDaily() {
        DailyTime.Window now = DailyTime.capture();
        boolean changed = false;
        for (Snap snap : snaps.values()) changed |= snap.expireDay(now);
        return changed;
    }

    private final Runnable autoTask = new Runnable() {
        @Override
        public void run() {
            if (autoSec <= 0) return;
            // 按住或滑动中先不刷，手指离开再补，避免和列表抢主线程、也别打断下拉手势
            if (scrolling || holding) {
                ui.postDelayed(this, 250L);
                return;
            }
            long period = autoSec * 1000L;
            long now = System.currentTimeMillis();
            if (nextTick == 0) nextTick = now;
            nextTick += period;
            long delay = nextTick - System.currentTimeMillis();
            if (delay < 0) {
                // 一拍已经不够用（站点响应慢）：立刻接着拉，不空等、不丢拍。
                // 这样低间隔档位表现为「一轮接一轮」，间隔≈单轮请求耗时。
                nextTick = System.currentTimeMillis();
                delay = 0;
            }
            refreshAll(true, true, false);
            ui.postDelayed(this, delay);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        applyEdgeToEdge();
        store = new Store(this);
        // 旧版明文凭据迁移到 Keystore 密文；并关掉 WebView 远程调试入口
        store.migrateSecrets();
        android.webkit.WebView.setWebContentsDebuggingEnabled(false);
        Net.cnyPerUsd = store.cnyPerUsd();
        applyThemeMode();
        pool = (ThreadPoolExecutor) Executors.newFixedThreadPool(4);
        autoSec = store.refreshSec();
        buildUi();
        render();
        ui.postDelayed(new Runnable() {
            @Override
            public void run() {
                refreshAll();
                if (store.sites().isEmpty()) {
                    openEditor(null);
                }
            }
        }, 120);
        if (autoSec > 0) ui.postDelayed(autoTask, autoSec * 1000L);

        final String st = getIntent() == null ? null : getIntent().getStringExtra("selftest");
        android.util.Log.i("RelayHub", "onCreate selftest=" + st + " sites=" + store.sites().size());
        if (st != null) {
            ui.postDelayed(new Runnable() {
                @Override
                public void run() {
                    runSelfTest(st);
                }
            }, 300);
        }
    }

    /** JSON 不支持 NaN，未取到的数值直接跳过。 */
    private static void putNum(org.json.JSONObject o, String k, double v) throws Exception {
        if (!Double.isNaN(v) && !Double.isInfinite(v)) o.put(k, v);
    }

    /** 调试用：把各站点抓取结果写到文件，便于无界面验证数据链路。 */
    private void runSelfTest(final String outPath) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                org.json.JSONArray arr = new org.json.JSONArray();
                for (Site s : store.sites()) {
                    Snap r = Net.fetch(s);
                    org.json.JSONObject o = new org.json.JSONObject();
                    try {
                        o.put("name", s.name);
                        o.put("base", s.base());
                        o.put("ok", r.ok);
                        o.put("error", r.error == null ? "" : r.error);
                        o.put("platform", r.platform);
                        o.put("source", r.source);
                        putNum(o, "balance", r.balance);
                        putNum(o, "used", r.used);
                        putNum(o, "total", r.total);
                        o.put("requests", r.requestCount);
                        o.put("models", r.modelCount);
                        o.put("latencyMs", r.latencyMs);
                        Net.loadLogs(s, r, 100);
                        Net.probe(s);
                        putNum(o, "todayUsed", r.todayUsed);
                        o.put("todayReq", r.todayRequests);
                        o.put("facts", r.facts.size());
                        o.put("logs", r.logs.size());
                        arr.put(o);
                    } catch (Exception ignored) {
                    }
                }
                android.util.Log.i("RelayHub", "selftest result=" + arr.toString());
                try {
                    java.io.File f = new java.io.File(getFilesDir(), "selftest.json");
                    if (f.getParentFile() != null) f.getParentFile().mkdirs();
                    java.io.FileWriter w = new java.io.FileWriter(f);
                    w.write(arr.toString(2));
                    w.close();
                    android.util.Log.i("RelayHub", "selftest ok -> " + f.getAbsolutePath());
                } catch (Exception e) {
                    android.util.Log.e("RelayHub", "selftest write failed", e);
                }
            }
        }).start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        Net.cnyPerUsd = store.cnyPerUsd();
        reconcileSites(store.sites());
        invalidateDaily(); // expire before first resumed frame, not after a network response
        if (activeDetail != null) activeDetail.onHostResume();
        resumed = true;
        pendingOnResume = false;
        render();
        ui.removeCallbacks(dayTicker);
        ui.post(dayTicker);
        ui.removeCallbacks(autoTask);
        nextTick = 0;
        if (autoSec > 0) ui.postDelayed(autoTask, autoSec * 1000L);
        if (!dayReceiverRegistered) {
            IntentFilter filter = new IntentFilter();
            filter.addAction(Intent.ACTION_DATE_CHANGED);
            filter.addAction(Intent.ACTION_TIME_CHANGED);
            filter.addAction(Intent.ACTION_TIMEZONE_CHANGED);
            registerReceiver(dayReceiver, filter);
            dayReceiverRegistered = true;
        }
    }

    @Override
    protected void onPause() {
        // 退到后台时手势不会再有 UP：立刻放行，免得回来时页面像冻住一样不再刷新
        resumed = false;
        holding = false;
        scrolling = false;
        if (pendingRender || holdPendingRender) {
            pendingRender = false;
            holdPendingRender = false;
            pendingOnResume = true;
        }
        if (activeDetail != null) activeDetail.onHostPause();
        ui.removeCallbacks(dayTicker);
        ui.removeCallbacks(autoTask);
        if (dayReceiverRegistered) {
            unregisterReceiver(dayReceiver);
            dayReceiverRegistered = false;
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        requests.clear();
        for (String id : new ArrayList<>(jobs.keySet())) cancelRequest(id);
        if (activeDetail != null) activeDetail.dismiss();
        ui.removeCallbacksAndMessages(null);
        if (pool != null) pool.shutdownNow();
        GlassBackdrop.unbind(this);
        super.onDestroy();
    }

    /** 按偏好决定深/浅色，必须在 buildUi 之前调用。 */
    private void applyThemeMode() {
        int mode = store.themeMode();
        if (mode == 3) mode = 0; // 液态玻璃已下线，旧配置回落到跟随系统
        boolean night;
        if (mode == 1) {
            night = true;
        } else if (mode == 2) {
            night = false;
        } else {
            int ui = getResources().getConfiguration().uiMode
                    & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
            night = ui == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        }
        U.applyTheme(night, false);
        if (getWindow() != null) {
            getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(U.BG));
        }
    }

    /** 背景渐变铺到状态栏与导航栏后面：透明系统栏 + 边到边布局，内容按安全区留白。 */
    private void applyEdgeToEdge() {
        android.view.Window w = getWindow();
        if (w == null) return;
        w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        w.setStatusBarColor(android.graphics.Color.TRANSPARENT);
        w.setNavigationBarColor(android.graphics.Color.TRANSPARENT);

        if (android.os.Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
        } else {
            w.getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    // ------------------------------------------------------------------ UI

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(U.BG);
        // A real, separate scene is shared by every glass surface. It excludes
        // the cards themselves; dialogs explicitly sample the complete page.
        FrameLayout scene = new FrameLayout(this);
        scene.setBackgroundColor(U.BG);
        root.addView(scene, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (U.glass) GlassBackdrop.bind(this, scene, root);

        View glow = new View(this);
        GradientDrawable gd = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{U.GLOW_TOP, U.GLOW_MID, U.BG});
        glow.setBackground(gd);
        FrameLayout.LayoutParams glp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, U.dp(this, 300), Gravity.TOP);
        scene.addView(glow, glp);

        View halo = new View(this);
        GradientDrawable hd = new GradientDrawable();
        hd.setShape(GradientDrawable.OVAL);
        hd.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        hd.setGradientRadius(U.dp(this, 190));
        hd.setColors(new int[]{U.HALO_ON, U.HALO_OFF});
        halo.setBackground(hd);
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(
                U.dp(this, 360), U.dp(this, 360), Gravity.TOP | Gravity.RIGHT);
        hlp.topMargin = -U.dp(this, 130);
        hlp.rightMargin = -U.dp(this, 120);
        scene.addView(halo, hlp);

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        sv.setClipToPadding(false);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        sv.setOnScrollChangeListener(new View.OnScrollChangeListener() {
            @Override
            public void onScrollChange(View v, int sx, int sy, int ox, int oy) {
                scrolling = true;
                ui.removeCallbacks(scrollIdle);
                ui.postDelayed(scrollIdle, 400L);
            }
        });

        page = U.col(this);
        sv.addView(page, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        pull = new PullRefresh(this, sv);
        pull.setOnRefreshListener(new PullRefresh.OnRefreshListener() {
            @Override
            public void onRefresh() {
                refreshAll(true, true, true);
            }
        });
        pull.setOnHoldListener(new PullRefresh.OnHoldListener() {
            @Override
            public void onHold(boolean v) {
                holding = v;
                if (!v) releaseHold();
            }
        });
        root.addView(pull, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        // ---- 头部
        LinearLayout head = U.col(this);
        head.setPadding(U.dp(this, 20), U.dp(this, 10), U.dp(this, 14), 0);
        LinearLayout topRow = U.row(this);

        LinearLayout tl = U.col(this);
        TextView kicker = U.tv(this, "RELAY HUB", 9.5f, U.KICKER, false);
        kicker.setLetterSpacing(0.26f);
        tl.addView(kicker);
        tl.addView(Views.space(this, 1, 4));
        TextView title = U.tv(this, "中转站总览", 23f, U.TEXT, true);
        tl.addView(title);
        topRow.addView(tl, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        topRow.addView(iconButton("＋", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openEditor(null);
            }
        }), U.lp(U.dp(this, 40), U.dp(this, 40)));
        topRow.addView(Views.space(this, 8, 1));
        topRow.addView(iconButton("⋯", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showMenu();
            }
        }), U.lp(U.dp(this, 40), U.dp(this, 40)));
        head.addView(topRow);

        head.addView(Views.space(this, 1, 6));
        subTitle = U.tv(this, "", 11.5f, U.DIM, false);
        head.addView(subTitle);
        page.addView(head);

        // ---- 汇总
        summarySlot = U.col(this);
        summarySlot.setPadding(U.dp(this, 16), U.dp(this, 12), U.dp(this, 16), 0);
        page.addView(summarySlot);

        // ---- 站点区标题
        LinearLayout secRow = U.row(this);
        secRow.setPadding(U.dp(this, 20), U.dp(this, 8), U.dp(this, 20), U.dp(this, 5));
        TextView sec = U.tv(this, "站点", 11.5f, U.DIM, false);
        sec.setLetterSpacing(0.08f);
        secRow.addView(sec);
        page.addView(secRow);

        cardsBox = U.col(this);
        cardsBox.setPadding(U.dp(this, 14), 0, U.dp(this, 14), 0);
        page.addView(cardsBox);

        TextView foot = U.tv(this, "点卡片看详情　·　长按卡片可编辑或删除　·　数据来自各站接口", 10.5f, U.FOOT, false);
        foot.setGravity(Gravity.CENTER);
        foot.setPadding(0, U.dp(this, 16), 0, U.dp(this, 36));
        page.addView(foot);

        setContentView(root);
        applySystemBarIcons();

        // 安全区：状态栏 / 导航栏 / 刘海高度由系统实测，非固定值
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                int top;
                int bottom;
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets bars = insets.getInsets(
                            WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    top = bars.top;
                    bottom = bars.bottom;
                } else {
                    top = insets.getSystemWindowInsetTop();
                    bottom = insets.getSystemWindowInsetBottom();
                }
                page.setPadding(0, top, 0, bottom);
                if (pull != null) pull.setTopInset(top);
                return insets;
            }
        });
    }

    /** 浅色主题下状态栏/导航栏改用深色图标。必须在 setContentView 之后调用。 */
    private void applySystemBarIcons() {
        if (android.os.Build.VERSION.SDK_INT < 30) return;
        try {
            android.view.Window w = getWindow();
            if (w == null) return;
            View decor = w.getDecorView();
            if (decor == null) return;
            android.view.WindowInsetsController ic = decor.getWindowInsetsController();
            if (ic == null) return;
            int mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            ic.setSystemBarsAppearance(U.dark ? 0 : mask, mask);
        } catch (Exception ignored) {
        }
    }

    private TextView iconButton(String glyph, View.OnClickListener l) {
        TextView t = U.tv(this, glyph, 17f, U.TEXT, false);
        t.setGravity(Gravity.CENTER);
        GradientDrawable bg = U.round(U.BTN_BG, 13f, this);
        bg.setStroke(Math.max(1, U.dp(this, 0.8f)), U.LINE_STRONG);
        android.graphics.drawable.Drawable buttonGlass = U.glassCardRipple(this, 13f, U.TEXT);
        t.setBackground(buttonGlass != null ? buttonGlass :
                new RippleDrawable(ColorStateList.valueOf(U.LINE_STRONG), bg, null));
        t.setOnClickListener(l);
        return t;
    }

    // ------------------------------------------------------------------ 渲染

    /** 顶部区域（汇总卡 + 周图）上次渲染的指纹，没变就不重建，免把柱状图动画打断。 */
    private String topSig = null;

    private void render() {
        if (destroyed) return;
        // 后台不画：退后台时网络可能刚好回来，别在不可见时重建整页
        if (!resumed) {
            pendingOnResume = true;
            return;
        }
        // 滑动或按住中先记下来，手指离开后统一重绘一次，避免滚动时反复重排、也别打断手势
        if (scrolling || holding) {
            pendingRender = true;
            return;
        }
        List<Site> sites = store.sites();
        reconcileSites(sites);
        DailyTime.Window day = DailyTime.capture();
        invalidateDaily();
        List<Snap> dailySnaps = new ArrayList<>();
        for (Site site : sites) if (site.enabled) dailySnaps.add(snaps.get(site.id));
        DailyStats.Summary today = DailyStats.summary(dailySnaps, day);
        String basis = "";
        if (today.costSites == 0 && today.requestSites == 0) {
            DailyStats.Summary siteDay = DailyStats.summarySiteDay(dailySnaps, day);
            if (siteDay.costSites > 0 || siteDay.requestSites > 0) { today = siteDay; basis = "·站点日"; }
        }

        // 汇总：按币种分别累计，¥ 与 $ 不能直接相加；多币种时按用户汇率折算成一个总额
        Map<String, Double> balByCur = new LinkedHashMap<>();
        Map<String, Double> lifetimeByCur = new LinkedHashMap<>();
        boolean loading = false;
        int online = 0;
        int enabled = 0;
        int balanceSites = 0;

        for (Site s : sites) {
            if (!s.enabled) continue;
            enabled++;
            Snap sn = snaps.get(s.id);
            if (sn == null) continue;
            if (sn.loading) loading = true;
            if (!sn.ok) continue;
            online++;
            String cur = sn.currency == null || sn.currency.isEmpty() ? "$" : sn.currency;
            if (Snap.isNum(sn.balance)) {
                balanceSites++;
                Double v = balByCur.get(cur);
                balByCur.put(cur, (v == null ? 0 : v) + sn.balance);
            }
            if (Snap.isNum(sn.used)) {
                Double v = lifetimeByCur.get(cur);
                lifetimeByCur.put(cur, (v == null ? 0 : v) + sn.used);
            }
        }

        Views.Hero hero = new Views.Hero();
        hero.loading = loading;
        hero.onlineText = online + "/" + enabled;
        hero.onlineColor = enabled > 0 && online == enabled ? U.GREEN : U.ORANGE;
        hero.label = balanceSites == enabled ? "总余额" : "已知余额";
        if (balByCur.isEmpty()) {
            hero.value = "—";
            hero.note = enabled + " 个站点均未返回余额";
        } else {
            // 不做跨币种换算：有的平台按 1:1 计价，按汇率折算反而算错，分开显示最准确
            java.util.Iterator<Map.Entry<String, Double>> it = balByCur.entrySet().iterator();
            Map.Entry<String, Double> first = it.next();
            hero.value = U.money(first.getValue(), first.getKey());
            StringBuilder extra = new StringBuilder();
            while (it.hasNext()) {
                Map.Entry<String, Double> e = it.next();
                extra.append("＋").append(U.money(e.getValue(), e.getKey()));
            }
            hero.extra = extra.toString();
            if (balByCur.size() > 1) hero.valueSp = 26f;
            StringBuilder note = new StringBuilder();
            note.append(balanceSites).append('/').append(enabled).append(" 站有余额");
            if (balByCur.size() == 1 && lifetimeByCur.size() == 1) {
                Double used = lifetimeByCur.values().iterator().next();
                if (used != null && used > 0) note.append(" · 已用 ").append(U.money(used, first.getKey()));
            } else if (balByCur.size() > 1) {
                note.append(" · 各币种分开显示，不换算");
            }
            hero.note = note.toString();
        }

        String scope = basis.isEmpty() && "KEY".equals(today.scope)
                && (today.costSites > 0 || today.requestSites > 0) ? "Key" : "";
        String basisTag = basis.isEmpty() ? "" : basis.substring(1);
        hero.basis = basisTag + (scope.isEmpty() ? "" : (basisTag.isEmpty() ? scope : " · " + scope));
        if (!hero.basis.isEmpty()) {
            hero.note = hero.note.isEmpty() ? hero.basis + "口径" : hero.note + " · " + hero.basis + "口径";
        }
        hero.usedText = sumText(today.costs);
        hero.usedCover = today.expected > 0 && today.costSites > 0 && today.costSites < today.expected
                ? today.costSites + "/" + today.expected : "";
        hero.reqsText = today.requests >= 0 ? U.count(today.requests) : "—";
        hero.reqsCover = today.expected > 0 && today.requestSites > 0 && today.requestSites < today.expected
                ? today.requestSites + "/" + today.expected : "";
        // 只在内容真的变化时才重建顶部，避免每次自动刷新把柱状图的生长动画打断
        WeekData wd = weekData();
        String head = hero.label + "|" + hero.value + "|" + hero.extra + "|" + hero.valueSp + "|" + hero.note
                + "|" + hero.basis + "|" + hero.usedText + "|" + hero.usedCover
                + "|" + hero.reqsText + "|" + hero.reqsCover + "|" + hero.onlineText
                + "|" + hero.onlineColor + "|" + balanceSites + "|" + loading;
        String sig = head + "|" + (wd == null ? "-" : wd.sig);
        if (!sig.equals(topSig) || summarySlot.getChildCount() == 0) {
            topSig = sig;
            summarySlot.removeAllViews();
            summarySlot.addView(Views.summaryCard(this, hero));
            if (wd != null) {
                View week = Views.chartCard(this, wd.title, wd.chip, wd.total, wd.sub,
                        wd.days, U.GREEN, wd.local);
                // 点「近 7 天消耗」直接看每天的使用记录，不必先进菜单
                week.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        openUsage();
                    }
                });
                LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                wlp.topMargin = U.dp(this, 7);
                summarySlot.addView(week, wlp);
            }
        }

        String when = "";
        long newest = 0;
        for (Snap sn : snaps.values()) if (sn.ts > newest) newest = sn.ts;
        if (newest > 0) when = " · 更新于 " + U.clock(newest);
        subTitle.setText(enabled == 0 ? "尚未添加站点"
                : (enabled + " 个站点" + when));

        renderCards();
    }

    /**
     * 只重绘站点卡片。自动刷新时每站返回就调用一次，
     * 数字立刻变化，不用等所有站点都回来。
     */
    private void renderCards() {
        List<Site> sites = store.sites();
        if (sites.isEmpty()) {
            cardsBox.removeAllViews();
            cardCache.clear();
            lastOrder.clear();
            cardsBox.addView(Views.emptyState(this, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openEditor(null);
                }
            }));
            return;
        }

        // 站点卡片：结构没变时只改内容，1 秒刷新也不会闪烁
        List<String> ids = new ArrayList<>();
        List<Views.SiteCard> cards = new ArrayList<>();
        boolean rebuild = false;
        for (Site s : sites) {
            final String siteId = s.id;
            final int accent = s.color == 0 ? U.ACCENTS[ids.size() % U.ACCENTS.length] : s.color;
            // Opaque only: never put a credential (or a credential-bearing URL) in a view tag.
            String sig = RequestGuard.identity(s) + ":" + accent;
            Views.SiteCard card = cardCache.get(s.id);
            if (card == null || !sig.equals(card.getTag())) {
                card = Views.siteCard(this, s, snaps.get(s.id), accent,
                        new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                openDetail(siteId);
                            }
                        },
                        new View.OnLongClickListener() {
                            @Override
                            public boolean onLongClick(View v) {
                                showSiteMenu(siteId);
                                return true;
                            }
                        });
                card.setTag(sig);
                cardCache.put(s.id, card);
                rebuild = true;
            }
            card.update(snaps.get(s.id));
            ids.add(s.id);
            cards.add(card);
        }
        cardCache.keySet().retainAll(ids);
        if (!ids.equals(lastOrder)) {
            rebuild = true;
            lastOrder = ids;
        }
        if (rebuild) {
            cardsBox.removeAllViews();
            for (int j = 0; j < cards.size(); j++) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.bottomMargin = U.dp(this, 6);
                cardsBox.addView(cards.get(j), lp);
            }
            if (firstRender) {
                for (int j = 0; j < cards.size(); j++) {
                    View card = cards.get(j);
                    card.setAlpha(0f);
                    card.setTranslationY(U.dp(this, 10));
                    card.animate().alpha(1f).translationY(0f).setDuration(260)
                            .setStartDelay(j * 45L).start();
                }
            }
        }
        firstRender = false;
    }

    /** 多币种合计文本，例如 "$25.63 + ¥3.82"。 */
    private static String sumText(Map<String, Double> byCur) {
        if (byCur.isEmpty()) return "—";
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Double> e : byCur.entrySet()) {
            if (sb.length() > 0) sb.append(" + ");
            sb.append(U.money(e.getValue(), e.getKey()));
        }
        return sb.toString();
    }

    /** 周图所需的数据与指纹，拿到后再决定要不要重建视图。 */
    private static final class WeekData {
        String title, chip, total, sub, sig;
        boolean local;
        List<Snap.Day> days;
    }

    private WeekData weekData() {
        DailyTime.Window now = DailyTime.capture();
        List<Snap> all = new ArrayList<>();
        for (Site site : store.sites()) if (site.enabled) all.add(snaps.get(site.id));
        // 不换算：站点可能按 1:1 计价，直接按原数字相加，并在角标注明币种构成
        DailyStats.Week week = DailyStats.week(all, now, 1.0);
        boolean siteDay = false;
        if (!Snap.isNum(week.knownCost)) {
            week = DailyStats.weekSiteDay(all, now, 1.0);
            siteDay = true;
        }
        if (!Snap.isNum(week.knownCost)) return null;
        boolean wantsLocal = !siteDay;
        boolean anyUsd = false, anyCny = false;
        for (Snap snap : all) {
            if (snap == null || !snap.ok || !snap.dailyCurrent(now)
                    || now.sameBounds(snap.dailyZone) != wantsLocal
                    || !week.scope.equals(snap.dailyScope)) continue;
            if ("¥".equals(snap.currency)) anyCny = true; else anyUsd = true;
        }
        boolean allCny = anyCny && !anyUsd;
        double multiplier = 1;
        StringBuilder key = new StringBuilder();
        for (Snap.Day d : week.days) {
            d.cost *= multiplier;
            key.append(d.date).append(':').append(d.cost).append('/').append(d.costCoverage)
                    .append('/').append(d.requests).append(';');
        }
        WeekData out = new WeekData();
        double sum = 0;
        int count = 0;
        int peakAt = -1;
        double peak = 0;
        for (int i = 0; i < week.days.size(); i++) {
            Snap.Day d = week.days.get(i);
            if (!Snap.isNum(d.cost)) continue;
            sum += d.cost;
            count++;
            if (peakAt < 0 || d.cost > peak) { peak = d.cost; peakAt = i; }
        }
        String sym = allCny ? "¥" : "$";
        out.title = "近 7 天消耗";
        out.chip = (allCny ? "CNY" : (anyCny ? "USD+CNY 1:1" : "USD")) + " · "
                + week.coveredSites + "/" + all.size() + " 站"
                + (siteDay ? " · 站点日" : "");
        out.total = U.money(week.knownCost * multiplier, sym);
        StringBuilder sub = new StringBuilder();
        if (count > 0) sub.append("日均 ").append(U.money(sum * multiplier / count, sym));
        if (peakAt >= 0) {
            if (sub.length() > 0) sub.append(" · ");
            sub.append("峰值 ").append(Views.dayLabel(week.days.get(peakAt).date,
                    siteDay ? "" : now.date)).append(" ").append(U.money(peak * multiplier, sym));
        }
        out.sub = sub.toString();
        out.days = week.days;
        out.local = !siteDay;
        out.sig = out.title + "|" + out.chip + "|" + out.total + "|" + out.sub + "|" + key;
        return out;
    }

    // ------------------------------------------------------------------ 刷新

    /** UI-thread reconciliation is also the final gate immediately before any publication. */
    private void reconcileSites(List<Site> sites) {
        for (String id : requests.sync(sites)) {
            cancelRequest(id);
            snaps.remove(id);
            cardCache.remove(id);
            topSig = null;
        }
        if (activeDetail != null
                && !activeDetail.matchesConfiguration(RequestGuard.resolve(sites, activeDetail.siteId()))) {
            activeDetail.dismiss();
            activeDetail = null;
        }
    }

    private Site latestSite(String id) {
        List<Site> sites = store.sites();
        reconcileSites(sites);
        return RequestGuard.resolve(sites, id);
    }

    private void cancelRequest(String id) {
        FutureTask<Void> task = jobs.remove(id);
        if (task == null) return;
        task.cancel(true);
        if (pool != null) pool.remove(task); // canceled queued configurations must not accumulate
    }

    private void finishPull() {
        if (pull != null && !requests.hasInFlight()) pull.setRefreshing(false);
    }

    private void refreshAll() {
        refreshAll(false, false, true);
    }

    /** Silent preserves same-config last values. Manual and automatic differ only in retry policy. */
    private void refreshAll(boolean silent, boolean fast, boolean manual) {
        if (destroyed) return;
        List<Site> sites = store.sites();
        reconcileSites(sites);
        for (Site site : sites) if (site.enabled) {
            startRefresh(site, silent, fast, manual);
            Net.prefetchModels(site);
        }
        render();
        finishPull();
    }

    private void refreshOne(String id) {
        if (destroyed) return;
        Site site = latestSite(id);
        if (site != null && site.enabled) startRefresh(site, false, false, true);
        render();
        finishPull();
    }

    private void startRefresh(Site current, boolean silent, final boolean fast, boolean manual) {
        final Site requestedSite = current.copy();
        final RequestGuard.Ticket ticket = requests.begin(requestedSite, manual,
                android.os.SystemClock.elapsedRealtime());
        if (ticket == null) return; // same-site in flight or automatic backoff; other sites still run
        final Snap previous = snaps.get(ticket.siteId); // captured on UI, never read the map in workers
        if (!silent) {
            Snap loading = new Snap();
            loading.siteId = ticket.siteId;
            loading.loading = true;
            loading.ts = previous == null ? 0 : previous.ts;
            loading.currency = "CNY".equals(requestedSite.currency) ? "¥" : "$";
            snaps.put(ticket.siteId, loading);
        }
        FutureTask<Void> task = new FutureTask<Void>(new Runnable() {
            @Override public void run() {
                Snap result;
                try {
                    // Net owns fast-path fallback. A failure must not trigger a second full probe here.
                    result = fast ? Net.fetchFast(requestedSite, previous) : Net.fetch(requestedSite);
                    if (result == null) throw new IllegalStateException("empty response");
                } catch (Exception ignored) {
                    result = new Snap();
                    result.siteId = ticket.siteId;
                    result.error = "刷新失败，请重试"; // no exception text/credentials in UI or logs
                    result.currency = "CNY".equals(requestedSite.currency) ? "¥" : "$";
                }
                final Snap r = result;
                if (destroyed || Thread.currentThread().isInterrupted()) return;
                ui.post(new Runnable() {
                    @Override public void run() { publish(ticket, r); }
                });
            }
        }, null);
        jobs.put(ticket.siteId, task);
        try {
            pool.execute(task);
        } catch (RejectedExecutionException stopped) {
            jobs.remove(ticket.siteId);
            requests.complete(ticket, false, false, android.os.SystemClock.elapsedRealtime());
            finishPull();
        }
    }

    private void publish(RequestGuard.Ticket ticket, Snap r) {
        if (destroyed || isFinishing()) return;
        reconcileSites(store.sites()); // changed key, import and deletion revoke the old owner
        if (!requests.complete(ticket, r.ok,
                RequestGuard.authenticationFailure(r.httpCode, r.error),
                android.os.SystemClock.elapsedRealtime())) {
            finishPull();
            return;
        }
        jobs.remove(ticket.siteId);
        r.siteId = ticket.siteId;
        r.expireDay(DailyTime.capture());
        snaps.put(ticket.siteId, r);
        if (activeDetail != null) activeDetail.onHostSnapshot(r);
        postRender();
        finishPull();
    }

    /** 负责在手指完全离开、回弹结束后把攒下的重绘补上。 */
    private void releaseHold() {
        if (pendingRender || holdPendingRender) {
            pendingRender = false;
            holdPendingRender = false;
            postRender();
        }
    }

    /** 同一拍的多个站点几乎同时返回，合并成一次重绘，别让主线程一秒画三遍。 */
    private boolean renderPosted = false;
    private void postRender() {
        if (renderPosted) return;
        renderPosted = true;
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                renderPosted = false;
                render();
            }
        }, 150L);
    }

    // ------------------------------------------------------------------ 交互

    private void openEditor(final String id) {
        final Site editing = id == null ? null : latestSite(id);
        if (id != null && editing == null) return;
        final String openedIdentity = editing == null ? null : RequestGuard.identity(editing);
        new SiteEditor(this, editing, new SiteEditor.Listener() {
            @Override public void onSaved(Site site) {
                if (destroyed) return;
                if (id != null) {
                    Site latest = latestSite(id);
                    if (latest == null || !id.equals(site.id)
                            || !openedIdentity.equals(RequestGuard.identity(latest))) {
                        Toast.makeText(MainActivity.this, "站点配置已变更，请重新打开编辑", Toast.LENGTH_SHORT).show();
                        return; // an editor opened before an import/delete may not resurrect old credentials
                    }
                }
                store.upsert(site.copy());
                reconcileSites(store.sites()); // clear old-key success before the new request starts
                refreshOne(site.id);
            }
        }).show();
    }

    private void openDetail(final String id) {
        Site site = latestSite(id);
        if (site == null) return;
        final String openedIdentity = RequestGuard.identity(site);
        if (activeDetail != null) activeDetail.dismiss();
        final DetailDialog detail = new DetailDialog(this, site, snaps.get(id), new DetailDialog.Listener() {
            @Override public void onEdit(Site ignored) { openEditor(id); }
            @Override public void onDelete(Site ignored) { confirmDelete(id); }
            @Override public void onRefresh(Site ignored) { refreshOne(id); }
            @Override public void onOpenWeb(Site ignored) { openWeb(id); }
            @Override public void onDataUpdated(Site ignored, Snap snapshot) {
                if (destroyed) return;
                Site latest = latestSite(id);
                if (latest != null && openedIdentity.equals(RequestGuard.identity(latest))
                        && snaps.get(id) == snapshot) render();
            }
        });
        activeDetail = detail;
        detail.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override public void onDismiss(android.content.DialogInterface dialog) {
                if (activeDetail == detail) activeDetail = null;
            }
        });
        detail.show();
    }

    private void showSiteMenu(final String id) {
        Site site = latestSite(id);
        if (site == null) return;
        Sheet.Item[] items = {
                new Sheet.Item("编辑站点", "编").sub("修改名称、地址与凭据"),
                new Sheet.Item("刷新此站", "刷").sub("立即重新拉取数据").tint(U.BLUE),
                new Sheet.Item("打开网页", "网").sub(U.host(site.base())).tint(U.PURPLE),
                new Sheet.Item("复制接口地址", "复").sub(site.base()),
                new Sheet.Item("删除站点", "删").danger().sub("不可撤销")
        };
        Sheet.showSheet(Sheet.menu(this, site.name, "站点操作", items, new Sheet.OnPick() {
            @Override public void onPick(int which) {
                Site latest = latestSite(id);
                if (latest == null) return;
                switch (which) {
                    case 0: openEditor(id); break;
                    case 1:
                        refreshOne(id);
                        Toast.makeText(MainActivity.this, "正在刷新", Toast.LENGTH_SHORT).show();
                        break;
                    case 2: openWeb(id); break;
                    case 3:
                        copy(latest.base());
                        Toast.makeText(MainActivity.this, "已复制接口地址", Toast.LENGTH_SHORT).show();
                        break;
                    case 4: confirmDelete(id); break;
                }
            }
        }));
    }

    private void confirmDelete(final String id) {
        Site site = latestSite(id);
        if (site == null) return;
        final String openedIdentity = RequestGuard.identity(site);
        Sheet.showCard(Sheet.confirm(this, "删除站点",
                "确定要删除「" + site.name + "」吗？站点配置与已缓存的数据都会移除，此操作不可撤销。",
                "删除", true, new Runnable() {
                    @Override public void run() {
                        Site latest = latestSite(id);
                        if (latest == null || !openedIdentity.equals(RequestGuard.identity(latest))) return;
                        store.remove(id);
                        reconcileSites(store.sites());
                        render();
                        finishPull();
                    }
                }));
    }

    private void openWeb(String id) {
        Site site = latestSite(id);
        if (site == null) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(site.base())));
        } catch (Exception e) {
            Toast.makeText(this, "无法打开浏览器", Toast.LENGTH_SHORT).show();
        }
    }

    private void invalidateImportedState() {
        requests.clear(); // import is an explicit replacement boundary, including identical fields
        for (String id : new ArrayList<>(jobs.keySet())) cancelRequest(id);
        snaps.clear();
        cardCache.clear();
        topSig = null;
        if (activeDetail != null) { activeDetail.dismiss(); activeDetail = null; }
    }

    private void showMenu() {
        int n = store.sites().size();
        Sheet.Item[] items = {
                new Sheet.Item("使用记录", "记").sub("近 7 天按天的请求、token 与消耗").tint(U.BLUE),
                new Sheet.Item("自动刷新", "刷").sub("当前：" + autoLabel()).tint(U.BLUE),
                new Sheet.Item("外观主题", "色").sub("当前：" + themeLabel()).tint(U.PURPLE),
                new Sheet.Item("导出配置与数据", "出").sub("站点、设置和当前数据保存成文件"),
                new Sheet.Item("导入配置与数据", "入").sub("从备份文件恢复"),
                new Sheet.Item("关于", "关").sub("版本与使用说明").tint(U.GREEN)
        };
        Sheet.showSheet(Sheet.menu(this, "更多操作",
                n == 0 ? "还没有站点" : (n + " 个站点 · 配置只保存在本机"),
                items, new Sheet.OnPick() {
                    @Override
                    public void onPick(int which) {
                        switch (which) {
                            case 0:
                                openUsage();
                                break;
                            case 1:
                                chooseAutoRefresh();
                                break;
                            case 2:
                                chooseTheme();
                                break;
                            case 3:
                                exportToFile();
                                break;
                            case 4:
                                importFromFile();
                                break;
                            case 5:
                                about();
                                break;
                        }
                    }
                }));
    }

    /** 使用记录面板：把当前已有快照的站点交给 UsageDialog，数据不全的项由它自己隐藏。 */
    private void openUsage() {
        List<UsageDialog.Entry> list = new ArrayList<>();
        for (Site s : store.sites()) {
            if (!s.enabled) continue;
            Snap sn = snaps.get(s.id);
            if (sn == null) continue;
            list.add(new UsageDialog.Entry(s.copy(), sn));
        }
        if (list.isEmpty()) {
            Toast.makeText(this, "还没有拉取到站点数据，先刷新一次", Toast.LENGTH_SHORT).show();
            return;
        }
        new UsageDialog(this, list).show();
    }

    private String themeLabel() {
        int m = store.themeMode();
        if (m == 1) return "深色";
        if (m == 2) return "浅色";
        return "跟随系统";
    }

    private void chooseTheme() {
        final int[] opts = {0, 1, 2};
        String[] labels = {"跟随系统", "深色", "浅色"};
        String[] subs = {"系统深色时用深色，反之浅色", "始终深色", "始终浅色"};
        Sheet.Item[] items = new Sheet.Item[opts.length];
        for (int i = 0; i < opts.length; i++) {
            items[i] = new Sheet.Item(labels[i], null).sub(subs[i]).check(opts[i] == store.themeMode());
        }
        Sheet.showSheet(Sheet.menu(this, "外观主题", "切换后界面立即重建", items,
                new Sheet.OnPick() {
                    @Override
                    public void onPick(int which) {
                        if (which == store.themeMode()) return;
                        store.setThemeMode(opts[which]);
                        recreate();
                    }
                }));
    }

    private String autoLabel() {
        if (autoSec <= 0) return "关闭";
        if (autoSec < 60) return autoSec + " 秒";
        return (autoSec / 60) + " 分钟";
    }

    private void chooseAutoRefresh() {
        final int[] opts = {0, 1, 5, 30, 60, 180, 300};
        String[] labels = {"关闭", "每 1 秒", "每 5 秒", "每 30 秒", "每 1 分钟", "每 3 分钟", "每 5 分钟"};
        String[] subs = {"只在需要时手动刷新", "最快，实时看数字", "比较实时，耗流量", "较省电",
                "推荐", "省电", "最省电"};
        Sheet.Item[] items = new Sheet.Item[opts.length];
        for (int i = 0; i < opts.length; i++) {
            items[i] = new Sheet.Item(labels[i], null).sub(subs[i]).check(opts[i] == autoSec);
        }
        Sheet.showSheet(Sheet.menu(this, "自动刷新", "决定多久自动拉一次数据", items,
                new Sheet.OnPick() {
                    @Override
                    public void onPick(int which) {
                        autoSec = opts[which];
                        store.setRefreshSec(autoSec);
                        ui.removeCallbacks(autoTask);
                        nextTick = 0;
                        if (autoSec > 0) ui.postDelayed(autoTask, autoSec * 1000L);
                        Toast.makeText(MainActivity.this, "自动刷新：" + autoLabel(), Toast.LENGTH_SHORT).show();
                    }
                }));
    }

    private static final int REQ_EXPORT = 9001, REQ_IMPORT = 9002;

    private String pendingExportPass;

    private void exportToFile() {
        Sheet.prompt(this, "导出加密备份",
                "备份里含 API 密钥、面板令牌与 Cookie，必须设一个密码。"
                        + "换机导入时输同一个密码；忘了无法找回。",
                "备份密码（至少 6 位）", true, new Sheet.OnText() {
                    @Override
                    public void onText(String pass) {
                        pendingExportPass = pass;
                        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                        i.addCategory(Intent.CATEGORY_OPENABLE);
                        i.setType("application/json");
                        i.putExtra(Intent.EXTRA_TITLE, "relayhub-backup-"
                                + new java.text.SimpleDateFormat("yyyyMMdd-HHmm", Locale.US)
                                        .format(new java.util.Date()) + ".json");
                        try {
                            startActivityForResult(i, REQ_EXPORT);
                        } catch (Exception e) {
                            try {
                                copy(Vault.encryptBackup(store.exportJson(snaps), pass));
                                Toast.makeText(MainActivity.this,
                                        "没有文件选择器，已复制加密备份到剪贴板",
                                        Toast.LENGTH_SHORT).show();
                            } catch (Exception ex) {
                                Toast.makeText(MainActivity.this,
                                        "加密失败，没有导出", Toast.LENGTH_LONG).show();
                            }
                        }
                    }
                });
    }

    private void importFromFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/plain"});
        try {
            startActivityForResult(i, REQ_IMPORT);
        } catch (Exception e) {
            importFromClipboard();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (requestCode == REQ_EXPORT) {
            String pass = pendingExportPass;
            pendingExportPass = null;
            if (pass == null || pass.isEmpty()) {
                Toast.makeText(this, "没有密码，已取消导出", Toast.LENGTH_SHORT).show();
                return;
            }
            try (java.io.OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) throw new java.io.IOException("no stream");
                String payload = Vault.encryptBackup(store.exportJson(snaps), pass);
                out.write(payload.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                out.flush();
                Toast.makeText(this, "已导出加密备份，导入时要输同一个密码", Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                Toast.makeText(this, "导出失败，请换个位置重试", Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQ_IMPORT) {
            try (java.io.InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new java.io.IOException("no stream");
                java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
                byte[] block = new byte[8192];
                int n;
                while ((n = in.read(block)) != -1) {
                    buf.write(block, 0, n);
                    if (buf.size() > 8 * 1024 * 1024) throw new java.io.IOException("too large");
                }
                String text = new String(buf.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
                beginImport(text);
            } catch (Exception e) {
                Toast.makeText(this, "读取失败：文件不是有效的备份", Toast.LENGTH_LONG).show();
            }
        }
    }

    /** 加密备份先问密码，旧版明文备份明确提醒后再导入。 */
    private void beginImport(final String text) {
        if (Vault.isEncryptedBackup(text)) {
            Sheet.prompt(this, "导入加密备份", "输入导出时设的密码，本机解密后写入；密码不会保存。",
                    "备份密码", false, new Sheet.OnText() {
                        @Override
                        public void onText(String pass) {
                            applyImport(text, pass);
                        }
                    });
        } else {
            Sheet.confirm(this, "这是一份未加密备份",
                    "文件里的 API 密钥与登录令牌是明文，没有密码保护。确定仍然导入？",
                    "仍然导入", false, new Runnable() {
                        @Override
                        public void run() {
                            applyImport(text, null);
                        }
                    });
        }
    }

    private void applyImport(String text, String pass) {
        String plain = text;
        if (pass != null) {
            try {
                plain = Vault.decryptBackup(text, pass);
            } catch (Exception e) {
                Toast.makeText(this, "密码不对或文件已损坏", Toast.LENGTH_LONG).show();
                return;
            }
        }
        try {
            Map<String, Snap> restored = new LinkedHashMap<>();
            int count = store.importJson(plain, restored);
            invalidateImportedState();
            for (Map.Entry<String, Snap> e : restored.entrySet()) {
                if (e.getValue() != null) snaps.put(e.getKey(), e.getValue());
            }
            autoSec = store.refreshSec();
            ui.removeCallbacks(autoTask);
            nextTick = 0;
            if (autoSec > 0) ui.postDelayed(autoTask, autoSec * 1000L);
            refreshAll();
            render();
            Toast.makeText(this, "已恢复 " + count + " 个站点"
                    + (restored.isEmpty() ? "" : "及其数据")
                    + "，凭据已重新加密", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "导入失败：文件内容不完整", Toast.LENGTH_LONG).show();
        }
    }

    private void importFromClipboard() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            ClipData cd = cm.getPrimaryClip();
            if (cd == null || cd.getItemCount() == 0) {
                Toast.makeText(this, "剪贴板为空", Toast.LENGTH_SHORT).show();
                return;
            }
            String text = cd.getItemAt(0).coerceToText(this).toString();
            beginImport(text);
        } catch (Exception e) {
            Toast.makeText(this, "导入失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void about() {
        String ver = "v1.1.0";
        try {
            ver = "v" + getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }
        Sheet.showSheet(Sheet.info(this, "中转站仪表盘", ver, "一个界面看全部中转站", "April",
                new String[]{
                        "支持 New API / One API 系站点（Cookie 或访问令牌）",
                        "支持 OpenAI 兼容计费接口（只需 sk 密钥）",
                        "支持 OpenRouter",
                        "余额、已用、今日消耗与请求数一屏汇总",
                        "下拉即可刷新，也可设 1 秒自动刷新",
                        "近 7 天消耗柱状图（站点提供每日用量时）",
                        "深色界面，所有弹层与主界面同一套配色"
                },
                "凭据只保存在本机，不会上传到任何服务器。\n下拉可刷新 · 长按站点卡片可编辑或删除。"));
    }

    private void copy(String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("relayhub", text));
    }
}
