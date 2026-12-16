package com.April.relayhub;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** 添加 / 编辑站点。 */
public class SiteEditor extends Dialog {

    public interface Listener {
        void onSaved(Site site);
    }

    private final Site editing;
    private final Listener listener;
    private final Site draft;
    private EditText eName, eUrl, eKey, eToken, eCookie, eUid, eUnit, ePanel, ePanelUrl;
    private TextView typeView;
    private TextView reqBarTv, panelLabelTv, panelBadge, panelHintTv, noPanelMark;
    private LinearLayout noPanelBox;
    /** 凭据是否明文显示；默认隐藏，点一下才显示。 */
    private boolean showCreds = false;
    private TextView credToggle;
    /** 开关是否由地址自动识别开启（用户手动改过就不再自动收回）。 */
    private boolean autoNoPanel = false;
    private TextView[] curChips;
    private int color;
    private final LinearLayout dotsBox;

    /** 币种 chip 的选中态重绘。 */
    private void paintCurrencyChips(String[] opts) {
        if (curChips == null) return;
        for (int i = 0; i < curChips.length && i < opts.length; i++) {
            boolean on = opts[i].equals(draft.currency);
            curChips[i].setTextColor(on ? U.ON_ACCENT : U.DIM);
            curChips[i].setTypeface(android.graphics.Typeface.DEFAULT,
                    on ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
            curChips[i].setBackground(on
                    ? U.round(U.GREEN, 12f, getContext())
                    : U.round(U.BTN2_BG, 12f, getContext()));
        }
    }

    public SiteEditor(Context c, Site site, Listener l) {
        super(c, R.style.SheetTheme);
        this.editing = site;
        this.listener = l;
        this.draft = site == null ? new Site() : site.copy();
        this.color = draft.color == 0 ? U.ACCENTS[0] : draft.color;
        if (site == null) {
            draft.id = java.util.UUID.randomUUID().toString().substring(0, 8);
            draft.quotaPerUnit = 500000.0;
        }

        // 底部面板：标题与底部按钮固定，中间字段可滚动
        LinearLayout panel = U.col(c);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{U.SHEET_TOP, U.SHEET_BOTTOM});
        // 底部面板：只留上圆角，左右贴屏幕边，不再是一条四面悬空的长条
        float r26 = U.dp(c, 26);
        bg.setCornerRadii(new float[]{r26, r26, r26, r26, 0, 0, 0, 0});
        android.graphics.drawable.Drawable panelGlass = U.glassPanel(c, 26f);
        panel.setBackground(panelGlass != null ? panelGlass : bg);
        panel.setClipToOutline(true);
        U.pad(panel, c, 14, 6, 14, 10);

        ScrollView scroll = new ScrollView(c);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);

        LinearLayout root = U.col(c);
        U.pad(root, c, 2, 0, 2, 0);

        // 抓手：告诉用户这是从底部拉起来的面板，而不是一块悬空的长条
        View grip = new View(c);
        GradientDrawable gbg = new GradientDrawable();
        gbg.setCornerRadius(U.dp(c, 2));
        gbg.setColor(U.glass ? 0x33FFFFFF : 0x22000000);
        grip.setBackground(gbg);
        LinearLayout gripBox = U.row(c);
        gripBox.setGravity(Gravity.CENTER);
        gripBox.setPadding(0, U.dp(c, 2), 0, U.dp(c, 6));
        gripBox.addView(grip, U.lp(U.dp(c, 40), U.dp(c, 4)));
        panel.addView(gripBox);

        // 标题
        LinearLayout titleRow = U.row(c);
        LinearLayout tt = U.col(c);
        tt.addView(U.tv(c, site == null ? "添加站点" : "编辑站点", 18f, U.TEXT, true));
        TextView sub = U.tv(c, site == null ? "填好地址和凭据即可，凭据只存在本机"
                : U.host(site.base()), 11f, U.DIM2, false);
        sub.setSingleLine(true);
        sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tt.addView(Views.space(c, 1, 4));
        tt.addView(sub);
        titleRow.addView(tt, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = U.tv(c, "✕", 15f, U.DIM, false);
        close.setGravity(Gravity.CENTER);
        GradientDrawable cbg = U.round(U.BTN_BG, 11f, c);
        close.setBackground(cbg);
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dismiss();
            }
        });
        titleRow.addView(close, U.lp(U.dp(c, 30), U.dp(c, 30)));
        panel.addView(titleRow);
        panel.addView(Views.space(c, 1, 8));

        // 基本信息（名称、地址同样是必填，统一红色标注）
        LinearLayout reqBar = U.row(c);
        reqBar.setBackground(U.round(U.ERR_BG, 10f, c));
        reqBar.setPadding(U.dp(c, 10), U.dp(c, 6), U.dp(c, 10), U.dp(c, 6));
        reqBarTv = U.tv(c, "下面四项必填，不填保存不了", 11f, U.RED, true);
        reqBar.addView(reqBarTv, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        credToggle = U.tv(c, "显示凭据", 10.5f, U.DIM, true);
        credToggle.setGravity(Gravity.CENTER);
        credToggle.setPadding(U.dp(c, 8), U.dp(c, 3), U.dp(c, 8), U.dp(c, 3));
        credToggle.setBackground(U.round(U.BTN2_BG, 8f, c));
        credToggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showCreds = !showCreds;
                applyMask();
            }
        });
        reqBar.addView(credToggle);
        root.addView(reqBar);
        root.addView(Views.space(c, 1, 6));

        root.addView(Views.space(c, 1, 2));
        root.addView(labelReq(c, "名称"));
        eName = input(c, "例如：某某中转", draft.name, InputType.TYPE_CLASS_TEXT, false);
        root.addView(eName);

        root.addView(Views.space(c, 1, 6));
        root.addView(labelReq(c, "接口地址"));
        eUrl = input(c, "https://api.example.com", draft.baseUrl,
                InputType.TYPE_TEXT_VARIATION_URI, false);
        root.addView(eUrl);
        root.addView(hint(c, "填域名即可，自动补 https:// ；只有 http 的自建站请写全 http:// ；常见站点无需写 /v1"));
        eUrl.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c2) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c2) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                boolean official = isOfficialHost(U.host(s.toString().trim()).toLowerCase());
                if (official) {
                    if (!draft.noPanel) {
                        draft.noPanel = true;
                        autoNoPanel = true;
                        paintNoPanel();
                    }
                } else if (draft.noPanel && autoNoPanel) {
                    draft.noPanel = false;
                    autoNoPanel = false;
                    paintNoPanel();
                }
            }
        });

        // ---- 必填凭据：紧跟在地址后面 ----
        root.addView(Views.space(c, 1, 10));
        root.addView(labelReq(c, "API 密钥（sk-…）"));
        eKey = input(c, "sk-xxxxxxxx", draft.apiKey,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, false);
        root.addView(eKey);
        root.addView(hint(c, "余额、模型列表、用量都靠它；到站点网页的「令牌」页新建一个"));

        root.addView(Views.space(c, 1, 8));
        LinearLayout panelHead = U.row(c);
        panelLabelTv = U.tv(c, "面板令牌（eyJ…）", 12f, U.RED, true);
        panelHead.addView(panelLabelTv);
        panelHead.addView(Views.space(c, 6, 1));
        panelBadge = U.tv(c, "必填", 9.5f, 0xFFFFFFFF, true);
        panelBadge.setGravity(Gravity.CENTER);
        panelBadge.setBackground(U.round(U.RED, 5f, c));
        panelBadge.setPadding(U.dp(c, 6), U.dp(c, 1), U.dp(c, 6), U.dp(c, 1));
        panelHead.addView(panelBadge);
        panelHead.addView(Views.flex(c));
        TextView fetch = U.tv(c, "登录自动获取", 11f, U.ON_ACCENT, true);
        fetch.setGravity(Gravity.CENTER);
        fetch.setBackground(U.round(U.BLUE, 9f, c));
        fetch.setPadding(U.dp(c, 10), U.dp(c, 5), U.dp(c, 10), U.dp(c, 5));
        fetch.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                autoFetchPanel();
            }
        });
        panelHead.addView(fetch);
        root.addView(panelHead);
        ePanel = input(c, "eyJhbGciOi…（网页登录后浏览器里的 JWT）", draft.panelToken,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, true);
        root.addView(ePanel);
        panelHintTv = hint(c, "点上面「登录自动获取」：在弹出的网页里登录一次，令牌会自动填进来，"
                + "不用手动复制；登录状态会存着，过期也能自己续");
        root.addView(panelHintTv);

        // 显式开关：官方 API（DeepSeek / OpenAI）没有面板接口，允许这条不填
        root.addView(Views.space(c, 1, 6));
        noPanelBox = U.row(c);
        noPanelBox.setGravity(Gravity.CENTER_VERTICAL);
        noPanelBox.setPadding(U.dp(c, 10), U.dp(c, 7), U.dp(c, 10), U.dp(c, 7));
        noPanelBox.setBackground(U.round(U.BTN2_BG, 10f, c));
        noPanelMark = U.tv(c, "", 11f, U.ON_ACCENT, true);
        noPanelMark.setGravity(Gravity.CENTER);
        noPanelBox.addView(noPanelMark, U.lp(U.dp(c, 18), U.dp(c, 18)));
        noPanelBox.addView(Views.space(c, 9, 1));
        TextView noPanelTxt = U.tv(c,
                "这是官方 API（DeepSeek / OpenAI），没有面板接口，允许不填",
                11.5f, U.TEXT, false);
        noPanelBox.addView(noPanelTxt, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        noPanelBox.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleNoPanel();
            }
        });
        root.addView(noPanelBox);

        root.addView(Views.space(c, 1, 10));
        root.addView(label(c, "平台类型"));
        typeView = U.tv(c, typeText(draft.type), 13.5f, U.TEXT, false);
        typeView.setBackground(U.roundStroke(U.INPUT_BG, 12f, U.LINE, 0.8f, c));
        typeView.setPadding(U.dp(c, 12), U.dp(c, 9), U.dp(c, 12), U.dp(c, 9));
        typeView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                chooseType();
            }
        });
        root.addView(typeView);

        // 计费币种：放在靠上的位置，保证任何时候都能完整点到（曾被底部按钮条压住）
        root.addView(Views.space(c, 1, 8));
        root.addView(label(c, "计费币种"));
        LinearLayout curRow = U.row(c);
        curRow.setPadding(0, U.dp(c, 6), 0, 0);
        final String[] curOpts = {"USD", "CNY"};
        final String[] curNames = {"美元 $", "人民币 ¥"};
        curChips = new TextView[curOpts.length];
        for (int i = 0; i < curOpts.length; i++) {
            final String code = curOpts[i];
            TextView chip = U.tv(c, curNames[i], 12.5f, U.DIM, false);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(U.dp(c, 18), U.dp(c, 10), U.dp(c, 18), U.dp(c, 10));
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    draft.currency = code;
                    paintCurrencyChips(curOpts);
                }
            });
            curChips[i] = chip;
            curRow.addView(chip, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            curRow.addView(Views.space(c, 10, 1));
        }
        paintCurrencyChips(curOpts);
        root.addView(curRow);
        root.addView(hint(c, "只有人民币计费的站点才选 ¥；选错会让余额与消耗差一个汇率"));

        // 可选字段一律默认收起：没填的看不见，要用再展开
        root.addView(Views.space(c, 1, 8));
        final LinearLayout optBox = U.col(c);
        boolean anyOpt = false;

        LinearLayout optHead = U.row(c);
        optHead.setGravity(Gravity.CENTER_VERTICAL);
        optHead.setPadding(U.dp(c, 10), U.dp(c, 7), U.dp(c, 10), U.dp(c, 7));
        optHead.setBackground(U.round(U.BTN2_BG, 10f, c));
        LinearLayout optTitle = U.col(c);
        optTitle.addView(U.tv(c, "其他连接信息", 12f, U.TEXT, true));
        final TextView optSub = U.tv(c, anyOpt ? "已填的都显示在下面，可直接改"
                : "面板地址 / 访问令牌 / Cookie / 用户 ID，用到再展开", 10f, U.HINT_FG, false);
        optSub.setPadding(0, U.dp(c, 2), 0, 0);
        optTitle.addView(optSub);
        optHead.addView(optTitle, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView optChip = U.tv(c, anyOpt ? "收起" : "展开", 10.5f, U.BLUE, true);
        optChip.setGravity(Gravity.CENTER);
        optChip.setPadding(U.dp(c, 10), U.dp(c, 4), U.dp(c, 10), U.dp(c, 4));
        optChip.setBackground(U.round(U.INPUT_BG_DEEP, 8f, c));
        optHead.addView(optChip);
        root.addView(optHead);

        optBox.setVisibility(anyOpt ? View.VISIBLE : View.GONE);
        root.addView(optBox);

        View.OnClickListener optToggle = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean show = optBox.getVisibility() != View.VISIBLE;
                optBox.setVisibility(show ? View.VISIBLE : View.GONE);
                optChip.setText(show ? "收起" : "展开");
                optSub.setText(show ? "可选，不改就留空" : "面板地址 / 访问令牌 / Cookie / 用户 ID，用到再展开");
            }
        };
        optHead.setOnClickListener(optToggle);
        optChip.setOnClickListener(optToggle);

        optBox.addView(Views.space(c, 1, 10));

        optBox.addView(label(c, "面板地址（可选）"));
        ePanelUrl = input(c, "https://www.example.com", draft.panelUrl,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, false);
        optBox.addView(ePanelUrl);
        optBox.addView(hint(c, "接口在 api-xxx 子域、网页面板在主域时填主域；留空先试接口地址，再自动试主域 www"));

        optBox.addView(Views.space(c, 1, 8));
        optBox.addView(label(c, "访问令牌（可选）"));
        eToken = input(c, "系统访问令牌 / access token", draft.accessToken,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, false);
        optBox.addView(eToken);

        optBox.addView(Views.space(c, 1, 8));
        optBox.addView(label(c, "登录 Cookie（可选，最准）"));
        eCookie = input(c, "session=xxxxx", draft.cookie, InputType.TYPE_CLASS_TEXT, true);
        optBox.addView(eCookie);
        optBox.addView(hint(c, "网页登录后按 F12 → 网络 → 任意请求 → 复制 Cookie 整行"));

        optBox.addView(Views.space(c, 1, 8));
        LinearLayout rowUid = U.row(c);
        LinearLayout colUid = U.col(c);
        colUid.addView(label(c, "用户 ID（可选）"));
        eUid = input(c, "New-Api-User 头，例如 1", draft.userId, InputType.TYPE_CLASS_NUMBER, false);
        colUid.addView(eUid);
        LinearLayout colUnit = U.col(c);
        colUnit.addView(label(c, "额度单位（1 元 = ? quota）"));
        eUnit = input(c, "500000", String.valueOf((long) (draft.quotaPerUnit <= 0 ? 500000 : draft.quotaPerUnit)),
                InputType.TYPE_CLASS_NUMBER, false);
        colUnit.addView(eUnit);
        colUid.setLayoutParams(U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        colUnit.setLayoutParams(U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        rowUid.addView(colUid);
        rowUid.addView(Views.space(c, 10, 1));
        rowUid.addView(colUnit);
        optBox.addView(rowUid);
        optBox.addView(hint(c, "额度单位：站点后台 1 个货币单位折算成多少 quota。多数中转站是 500000；填 1 表示接口直接返回金额"));

        // 颜色
        root.addView(Views.space(c, 1, 8));
        root.addView(label(c, "强调色"));
        dotsBox = U.row(c);
        dotsBox.setPadding(0, U.dp(c, 5), 0, 0);
        for (int i = 0; i < U.ACCENTS.length; i++) {
            final int col = U.ACCENTS[i];
            View d = new View(c);
            GradientDrawable dg = new GradientDrawable();
            dg.setShape(GradientDrawable.OVAL);
            dg.setColor(col);
            d.setBackground(dg);
            LinearLayout.LayoutParams lp = U.lp(U.dp(c, 26), U.dp(c, 26));
            lp.rightMargin = U.dp(c, 7);
            d.setLayoutParams(lp);
            d.setTag(col);
            d.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    color = col;
                    refreshDots();
                }
            });
            dotsBox.addView(d);
        }
        root.addView(dotsBox);
        refreshDots();
        // 宽度不够时 8 个色点会被面板裁掉：布局确定后按可用宽度重算直径与间距，保证整行显示完整
        dotsBox.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int left, int top, int right, int bottom,
                                       int oldLeft, int oldTop, int oldRight, int oldBottom) {
                int w = right - left;
                int n = dotsBox.getChildCount();
                if (w <= 0 || n == 0) return;
                v.removeOnLayoutChangeListener(this);
                Context ctx = getContext();
                int d = Math.min(U.dp(ctx, 26), Math.max(U.dp(ctx, 12), (w - n * U.dp(ctx, 3)) / n));
                int gap = Math.max(U.dp(ctx, 3), (w - n * d) / n);
                for (int i = 0; i < n; i++) {
                    View dv = dotsBox.getChildAt(i);
                    LinearLayout.LayoutParams lp = U.lp(d, d);
                    lp.rightMargin = gap;
                    dv.setLayoutParams(lp);
                }
            }
        });

        // 底部留白：保证最下面一行（额度单位等）能滚到按钮条上方，不被挡住
        root.addView(Views.space(c, 1, 10));

        // 底部按钮
        root.addView(Views.space(c, 1, 20));
        LinearLayout btns = U.row(c);
        TextView test = U.tv(c, "测试连接", 13.5f, U.TEXT, true);
        test.setGravity(Gravity.CENTER);
        test.setBackground(U.roundStroke(U.BTN2_BG, 14f, U.LINE_STRONG, 0.8f, c));
        U.pad(test, c, 16, 13, 16, 13);
        test.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                testConnection();
            }
        });
        TextView save = U.tv(c, "保存", 13.5f, U.ON_ACCENT, true);
        save.setGravity(Gravity.CENTER);
        save.setBackground(U.round(U.GREEN, 14f, c));
        U.pad(save, c, 22, 13, 22, 13);
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (readForm(true)) {
                    listener.onSaved(draft);
                    dismiss();
                }
            }
        });
        btns.addView(test, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btns.addView(Views.space(c, 10, 1));
        btns.addView(save, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f));
        btns.setPadding(0, U.dp(c, 9), 0, 0);

        scroll.addView(root, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        panel.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        panel.addView(btns, U.matchWrap());

        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setContentView(Sheet.bottomFit(c, panel, this, 0.92f));
        Sheet.panelWindow(this);
        // 面板里有密钥：禁止截屏、录屏与最近任务缩略图
        Window win = getWindow();
        if (win != null) {
            win.setFlags(WindowManager.LayoutParams.FLAG_SECURE,
                    WindowManager.LayoutParams.FLAG_SECURE);
        }
        applyMask();

        // 已有站点打开时先按地址识别一次官方 API（新建时输入地址也会实时识别）
        if (!draft.noPanel && isOfficialHost(U.host(draft.baseUrl == null ? "" : draft.baseUrl).toLowerCase())) {
            draft.noPanel = true;
            autoNoPanel = true;
        }
        paintNoPanel();

        // 打开时如果面板令牌是空的，先在后台用已保存的登录 Cookie 静默抓一次（登录过一次之后就不用再管）
        setOnShowListener(d -> {
            if (!ePanel.getText().toString().trim().isEmpty()) return;
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                if (!isShowing()) return;
                if (!ePanel.getText().toString().trim().isEmpty()) return;
                TokenFetcher.silent(getContext(), draft.copy(), new TokenFetcher.OnToken() {
                    @Override
                    public void onToken(String token) {
                        if (ePanel.getText().toString().trim().isEmpty()) ePanel.setText(token);
                    }

                    @Override
                    public void onFail(String msg) {
                    }
                });
            }, 1200);
        });
    }

    private void refreshDots() {
        for (int i = 0; i < dotsBox.getChildCount(); i++) {
            View d = dotsBox.getChildAt(i);
            Object tag = d.getTag();
            int col = tag instanceof Integer ? (Integer) tag : U.GREEN;
            GradientDrawable dg = new GradientDrawable();
            dg.setShape(GradientDrawable.OVAL);
            dg.setColor(col);
            if (col == color) {
                dg.setStroke(U.dp(getContext(), 2.4f), U.CHECK_STROKE);
            } else {
                dg.setStroke(Math.max(1, U.dp(getContext(), 0.6f)), U.SWATCH_STROKE);
            }
            d.setBackground(dg);
        }
    }

    private CharSequence typeText(String t) {
        return "类型：" + Views.typeLabel(t) + "　▾";
    }

    private void chooseType() {
        final String[] keys = {"auto", "newapi", "openai", "openrouter"};
        String[] labels = {"自动识别（推荐）", "New API / One API 系", "OpenAI 兼容计费", "OpenRouter"};
        String[] subs = {"按接口自动判断，多数情况够用",
                "自带 /api/user/self 与额度接口",
                "只填 sk 密钥也能读到额度",
                "走官方 credits 接口"};
        Sheet.Item[] items = new Sheet.Item[keys.length];
        for (int i = 0; i < keys.length; i++) {
            items[i] = new Sheet.Item(labels[i], null).sub(subs[i]).check(keys[i].equals(draft.type));
        }
        Sheet.showSheet(Sheet.menu(getContext(), "平台类型",
                "选错会读不到数据，不确定就留自动识别", items, new Sheet.OnPick() {
                    @Override
                    public void onPick(int which) {
                        draft.type = keys[which];
                        typeView.setText(typeText(draft.type));
                    }
                }));
    }

    private boolean readForm(boolean strict) {
        String name = eName.getText().toString().trim();
        String url = eUrl.getText().toString().trim();
        if (name.isEmpty()) {
            Toast.makeText(getContext(), "请填写名称", Toast.LENGTH_SHORT).show();
            return false;
        }
        if (url.isEmpty()) {
            Toast.makeText(getContext(), "请填写接口地址", Toast.LENGTH_SHORT).show();
            return false;
        }
        String key = eKey.getText().toString().trim();
        if (strict && key.isEmpty()) {
            Toast.makeText(getContext(), "API 密钥必填：到站点网页「令牌」页新建一个 sk-… 粘进来",
                    Toast.LENGTH_LONG).show();
            return false;
        }
        String panel = ePanel.getText().toString().trim();
        if (strict && panel.isEmpty() && !draft.noPanel) {
            Toast.makeText(getContext(),
                    "面板令牌必填：点「登录自动获取」，在弹出的网页里登录一次就会自动填好",
                    Toast.LENGTH_LONG).show();
            return false;
        }
        draft.name = name;
        draft.baseUrl = url;
        draft.apiKey = key;
        draft.accessToken = eToken.getText().toString().trim();
        draft.cookie = eCookie.getText().toString().trim();
        draft.userId = eUid.getText().toString().trim();
        draft.panelToken = panel;
        draft.panelUrl = ePanelUrl.getText().toString().trim();
        try {
            long q = Long.parseLong(eUnit.getText().toString().trim());
            draft.quotaPerUnit = q > 0 ? q : 500000.0;
        } catch (Exception e) {
            draft.quotaPerUnit = 500000.0;
        }
        draft.color = color;
        draft.enabled = true;
        return true;
    }

    /** 官方 API 域名：这些站没有面板接口，面板令牌本来就填不了。 */
    private boolean isOfficialHost(String host) {
        if (host == null) return false;
        String h = host;
        int colon = h.indexOf(':');
        if (colon >= 0) h = h.substring(0, colon);
        return h.endsWith("deepseek.com") || h.endsWith("openai.com")
                || h.endsWith("openrouter.ai") || h.endsWith("anthropic.com")
                || h.endsWith("moonshot.cn") || h.endsWith("bigmodel.cn");
    }

    /** 点击开关：官方 API 免填面板令牌。 */
    private void toggleNoPanel() {
        draft.noPanel = !draft.noPanel;
        autoNoPanel = false;
        paintNoPanel();
    }

    /** 按当前 draft.noPanel 刷新标签、提示条与勾选框。 */
    private void paintNoPanel() {
        boolean np = draft.noPanel;
        if (reqBarTv != null) {
            reqBarTv.setText(np
                    ? "名称、接口地址、API 密钥必填；官方 API 没有面板接口，面板令牌可空"
                    : "下面四项必填，不填保存不了");
        }
        if (panelLabelTv != null) {
            panelLabelTv.setText(np ? "面板令牌（官方 API 免填）" : "面板令牌（eyJ…）");
            panelLabelTv.setTextColor(np ? U.LABEL : U.RED);
            panelLabelTv.setTypeface(android.graphics.Typeface.DEFAULT,
                    np ? android.graphics.Typeface.NORMAL : android.graphics.Typeface.BOLD);
        }
        if (panelBadge != null) panelBadge.setVisibility(np ? View.GONE : View.VISIBLE);
        if (panelHintTv != null) {
            panelHintTv.setText(np
                    ? "DeepSeek 官方 / OpenAI 官方没有按次用量接口，这一项留空即可；"
                        + "想看逐条记录只能换中转站"
                    : "点上面「登录自动获取」：在弹出的网页里登录一次，令牌会自动填进来，"
                        + "不用手动复制；登录状态会存着，过期也能自己续");
        }
        if (noPanelMark != null) {
            if (np) {
                noPanelMark.setText("✓");
                noPanelMark.setBackground(U.round(U.GREEN, 9f, getContext()));
            } else {
                noPanelMark.setText("");
                GradientDrawable ring = new GradientDrawable();
                ring.setShape(GradientDrawable.OVAL);
                ring.setColor(Color.TRANSPARENT);
                ring.setStroke(Math.max(1, U.dp(getContext(), 1.2f)), U.LINE_STRONG);
                noPanelMark.setBackground(ring);
            }
        }
        if (noPanelBox != null) {
            noPanelBox.setBackground(U.round(np ? 0x183DDC97 : U.BTN2_BG, 10f, getContext()));
        }
    }

    /** 打开应用内网页，登录后自动把面板令牌填进来。 */
    private void autoFetchPanel() {
        if (!readForm(false)) return;
        draft.name = eName.getText().toString().trim();
        draft.baseUrl = eUrl.getText().toString().trim();
        draft.panelUrl = ePanelUrl == null ? draft.panelUrl : ePanelUrl.getText().toString().trim();
        final Site probe = draft.copy();
        Toast.makeText(getContext(), "打开站点网页，登录后会自动填入", Toast.LENGTH_SHORT).show();
        TokenFetcher.open(getContext(), probe, new TokenFetcher.OnToken() {
            @Override
            public void onToken(String token) {
                ePanel.setText(token);
                Toast.makeText(getContext(), "已自动获取面板令牌", Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onFail(String msg) {
                Toast.makeText(getContext(), "没取到：" + msg, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void testConnection() {
        if (!readForm(false)) return;
        draft.name = eName.getText().toString().trim();
        final Toast loading = Toast.makeText(getContext(), "正在连接…", Toast.LENGTH_SHORT);
        loading.show();
        final Site probe = draft.copy();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final Snap r = Net.fetch(probe);
                android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
                h.post(new Runnable() {
                    @Override
                    public void run() {
                        String msg;
                        if (r.ok) {
                            msg = "连接成功 · " + (r.platform.isEmpty() ? "已识别" : r.platform)
                                    + " · 余额 " + (Snap.isNum(r.balance) ? U.money(r.balance) : "未知")
                                    + " · " + r.latencyMs + "ms";
                        } else {
                            msg = "失败：" + (r.error == null ? "未知错误" : r.error);
                        }
                        Toast.makeText(getContext(), msg, Toast.LENGTH_LONG).show();
                    }
                });
            }
        }).start();
    }

    // ------------------------------------------------------------ 小部件

    private static boolean blank(String s) {
        return s == null || s.trim().isEmpty();
    }

    /** 凭据类输入框按开关状态加／去掩码（用变换器，保留多行与原有键盘类型）。 */
    private void applyMask() {
        android.text.method.TransformationMethod tm = showCreds
                ? null : android.text.method.PasswordTransformationMethod.getInstance();
        EditText[] creds = {eKey, ePanel, eToken, eCookie};
        for (EditText e : creds) {
            if (e == null) continue;
            e.setTransformationMethod(tm);
            // 光标停在末尾，避免掩码后位置错乱
            if (e.getText() != null) e.setSelection(e.getText().length());
        }
        if (credToggle != null) {
            credToggle.setText(showCreds ? "隐藏凭据" : "显示凭据");
            credToggle.setTextColor(showCreds ? U.ON_ACCENT : U.DIM);
            credToggle.setBackground(U.round(showCreds ? U.GREEN : U.BTN2_BG, 8f,
                    credToggle.getContext()));
        }
    }

    /** 必填字段标签：红色标题 + 红底白字「必填」徽标，比普通字段显眼。 */
    private View labelReq(Context c, String s) {
        LinearLayout row = U.row(c);
        row.setPadding(0, 0, 0, U.dp(c, 4));
        row.addView(U.tv(c, s, 12f, U.RED, true));
        row.addView(Views.space(c, 6, 1));
        TextView badge = U.tv(c, "必填", 9.5f, 0xFFFFFFFF, true);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(U.round(U.RED, 5f, c));
        badge.setPadding(U.dp(c, 6), U.dp(c, 1), U.dp(c, 6), U.dp(c, 1));
        row.addView(badge);
        return row;
    }

    private TextView label(Context c, String s) {
        TextView t = U.tv(c, s, 11.5f, U.LABEL, false);
        t.setPadding(0, 0, 0, U.dp(c, 4));
        return t;
    }

    private TextView hint(Context c, String s) {
        TextView t = U.tv(c, s, 9.5f, U.HINT_FG, false);
        t.setPadding(U.dp(c, 2), U.dp(c, 3), 0, 0);
        return t;
    }

    private LinearLayout sectionTitle(Context c, String title, String sub) {
        LinearLayout l = U.col(c);
        l.addView(U.tv(c, title, 12f, U.TEXT, true));
        l.addView(hint(c, sub));
        return l;
    }

    private EditText input(Context c, String hintText, String value, int inputType, boolean multi) {
        EditText e = new EditText(c);
        e.setHint(hintText);
        e.setText(value == null ? "" : value);
        e.setTextSize(13.5f);
        e.setTextColor(U.TEXT);
        e.setHintTextColor(U.HINT_FG);
        e.setInputType(inputType);
        e.setBackground(U.roundStroke(U.INPUT_BG_DEEP, 12f, U.LINE, 0.8f, c));
        e.setPadding(U.dp(c, 12), U.dp(c, 10), U.dp(c, 12), U.dp(c, 10));
        e.setSingleLine(!multi);
        if (multi) {
            e.setMinLines(2);
            e.setMaxLines(4);
            e.setGravity(Gravity.TOP);
        }
        return e;
    }
}
