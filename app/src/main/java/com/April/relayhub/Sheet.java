package com.April.relayhub;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 统一样式的弹层：底部动作面板、居中确认卡、信息卡。
 * 与主界面同一套配色：深色渐变底 + 大圆角 + 细描边 + 绿色强调。
 * 尺寸按屏幕实测可用区域计算（扣除状态栏 / 导航栏 / 刘海），随分辨率与横竖屏自适应。
 */
public final class Sheet {

    private static final String SAFE_TAG = "sheet-safe-area";

    /** 底部面板：铺满宽度、从底部升起。 */
    public static final int MODE_SHEET = 0;    /** 居中卡片：宽度受限、内容自适应。 */
    public static final int MODE_CARD = 1;
    /** 居中大面板：接近全屏（详情 / 编辑）。 */
    public static final int MODE_PANEL = 2;

    private Sheet() {
    }

    public interface OnPick {
        void onPick(int index);
    }

    // ------------------------------------------------------------------ 数据项

    /** 一条动作。 */
    public static class Item {
        public final String title;
        public final String glyph;
        public String sub = "";
        public int tint = U.DIM;
        public boolean danger = false;
        public boolean checked = false;

        public Item(String title, String glyph) {
            this.title = title;
            this.glyph = glyph;
        }

        public Item sub(String s) {
            this.sub = s == null ? "" : s;
            return this;
        }

        public Item tint(int c) {
            this.tint = c;
            return this;
        }

        public Item danger() {
            this.danger = true;
            this.tint = U.RED;
            return this;
        }

        public Item check(boolean b) {
            this.checked = b;
            return this;
        }
    }

    // ------------------------------------------------------------------ 底部动作面板

    public static Dialog menu(Context c, String title, String sub, Item[] items, final OnPick pick) {
        final Dialog d = sheetDialog(c);
        LinearLayout root = sheetBody(c);

        root.addView(handle(c));
        if (title != null && !title.isEmpty()) root.addView(titleBlock(c, title, sub));

        LinearLayout group = U.col(c);
        group.setBackground(U.roundStroke(U.glass ? U.alpha(U.GROUP, U.dark ? 0.24f : 0.22f) : U.GROUP, 18f, U.LINE, 0.7f, c));
        for (int i = 0; i < items.length; i++) {
            group.addView(row(c, items[i], i, pick, d));
            if (i < items.length - 1) group.addView(divider(c));
        }
        root.addView(group, U.matchWrap());

        root.addView(Views.space(c, 1, 10));
        root.addView(cancelRow(c, "取消", d));

        d.setContentView(bottomShell(c, wrapScroll(c, root), d));
        sizeWindow(d, Gravity.BOTTOM);
        return d;
    }

    /** 单选面板（自动刷新间隔、平台类型等）。 */
    public static Dialog choice(Context c, String title, String sub, Item[] items, final OnPick pick) {
        return menu(c, title, sub, items, pick);
    }

    // ------------------------------------------------------------------ 居中确认卡

    public static Dialog confirm(Context c, String title, String msg, String okText,
                                 boolean danger, final Runnable ok) {
        final Dialog d = cardDialog(c);
        LinearLayout root = cardBody(c);

        LinearLayout head = U.row(c);
        TextView ic = glyphTile(c, danger ? "删" : "问", danger ? U.RED : U.ORANGE, 38);
        LinearLayout.LayoutParams ilp = (LinearLayout.LayoutParams) ic.getLayoutParams();
        ilp.rightMargin = U.dp(c, 12);
        ic.setLayoutParams(ilp);
        head.addView(ic);

        LinearLayout tb = U.col(c);
        tb.addView(U.tv(c, title, 16f, U.TEXT, true));
        head.addView(tb, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(head);

        TextView body = U.tv(c, msg, 13f, U.DIM, false);
        body.setLineSpacing(U.dp(c, 3.5f), 1f);
        body.setPadding(0, U.dp(c, 14), 0, 0);
        root.addView(body);

        LinearLayout btns = U.row(c);
        btns.setPadding(0, U.dp(c, 22), 0, 0);
        TextView cancel = wideButton(c, "取消", false, false);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d.dismiss();
            }
        });
        TextView yes = wideButton(c, okText, true, danger);
        yes.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d.dismiss();
                if (ok != null) ok.run();
            }
        });
        btns.addView(cancel, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btns.addView(Views.space(c, 10, 1));
        btns.addView(yes, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(btns);

        d.setContentView(cardShell(c, wrapScroll(c, root), d, 420));
        sizeWindow(d, Gravity.CENTER);
        return d;
    }

    public interface OnText {
        void onText(String text);
    }

    /** 密码输入卡：导出/导入加密备份用；窗口禁止截屏。 */
    public static Dialog prompt(Context c, String title, String sub, String hint,
                                final boolean minSix, final OnText cb) {
        final Dialog d = cardDialog(c);
        final LinearLayout root = cardBody(c);

        LinearLayout head = U.row(c);
        TextView ic = glyphTile(c, "锁", U.BLUE, 38);
        LinearLayout.LayoutParams ilp = (LinearLayout.LayoutParams) ic.getLayoutParams();
        ilp.rightMargin = U.dp(c, 12);
        ic.setLayoutParams(ilp);
        head.addView(ic);
        LinearLayout tb = U.col(c);
        tb.addView(U.tv(c, title, 16f, U.TEXT, true));
        head.addView(tb, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(head);

        TextView body = U.tv(c, sub, 12.5f, U.DIM, false);
        body.setLineSpacing(U.dp(c, 3f), 1f);
        body.setPadding(0, U.dp(c, 12), 0, 0);
        root.addView(body);

        LinearLayout labelRow = U.row(c);
        labelRow.setPadding(0, U.dp(c, 16), 0, U.dp(c, 5));
        labelRow.addView(U.tv(c, "密码", 11.5f, U.LABEL, false),
                U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView eye = U.tv(c, "显示", 11f, U.BLUE, true);
        labelRow.addView(eye);
        root.addView(labelRow);

        final EditText e = new EditText(c);
        e.setHint(hint);
        e.setTextSize(13.5f);
        e.setTextColor(U.TEXT);
        e.setHintTextColor(U.HINT_FG);
        e.setSingleLine(true);
        e.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        e.setTransformationMethod(android.text.method.PasswordTransformationMethod.getInstance());
        e.setBackground(U.roundStroke(U.INPUT_BG_DEEP, 12f, U.LINE, 0.8f, c));
        e.setPadding(U.dp(c, 12), U.dp(c, 10), U.dp(c, 12), U.dp(c, 10));
        root.addView(e);
        e.requestFocus();

        final boolean[] shown = {false};
        eye.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                shown[0] = !shown[0];
                e.setTransformationMethod(shown[0] ? null
                        : android.text.method.PasswordTransformationMethod.getInstance());
                eye.setText(shown[0] ? "隐藏" : "显示");
            }
        });

        LinearLayout btns = U.row(c);
        btns.setPadding(0, U.dp(c, 20), 0, 0);
        TextView cancel = wideButton(c, "取消", false, false);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d.dismiss();
            }
        });
        TextView ok = wideButton(c, "确定", true, false);
        ok.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String p = e.getText().toString();
                if (p.isEmpty()) {
                    Toast.makeText(c, "请先输入密码", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (minSix && p.length() < 6) {
                    Toast.makeText(c, "密码至少 6 位", Toast.LENGTH_SHORT).show();
                    return;
                }
                d.dismiss();
                if (cb != null) cb.onText(p);
            }
        });
        btns.addView(cancel, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btns.addView(Views.space(c, 10, 1));
        btns.addView(ok, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(btns);

        d.setContentView(cardShell(c, wrapScroll(c, root), d, 420));
        Window w = d.getWindow();
        if (w != null) {
            w.setFlags(WindowManager.LayoutParams.FLAG_SECURE,
                    WindowManager.LayoutParams.FLAG_SECURE);
        }
        sizeWindow(d, Gravity.CENTER);
        d.show();
        return d;
    }

    public static Dialog info(Context c, String title, String version, String tagline,
                              String author, String[] bullets, String note) {
        final Dialog d = sheetDialog(c);
        LinearLayout root = sheetBody(c);
        root.addView(handle(c));

        LinearLayout head = U.row(c);
        head.addView(Views.avatar(c, title, U.GREEN, 42));
        head.addView(Views.space(c, 12, 1));
        LinearLayout tb = U.col(c);
        LinearLayout t1 = U.row(c);
        t1.addView(U.tv(c, title, 16.5f, U.TEXT, true));
        t1.addView(Views.space(c, 8, 1));
        t1.addView(Views.chip(c, version, U.GREEN));
        tb.addView(t1);
        TextView tag = U.tv(c, tagline, 11.5f, U.DIM2, false);
        tag.setPadding(0, U.dp(c, 5), 0, 0);
        tb.addView(tag);
        if (author != null && !author.isEmpty()) {
            LinearLayout ar = U.row(c);
            ar.setPadding(0, U.dp(c, 7), 0, 0);
            TextView ak = U.tv(c, "作者", 10.5f, U.DIM2, false);
            ar.addView(ak);
            ar.addView(Views.space(c, 6, 1));
            TextView av = U.tv(c, author, 12f, U.GREEN, true);
            ar.addView(av);
            tb.addView(ar);
        }
        head.addView(tb, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(head);

        root.addView(Views.space(c, 1, 16));
        LinearLayout group = U.col(c);
        group.setBackground(U.roundStroke(U.glass ? U.alpha(U.GROUP, U.dark ? 0.24f : 0.22f) : U.GROUP, 18f, U.LINE, 0.7f, c));
        U.pad(group, c, 16, 6, 16, 6);
        if (bullets != null) {
            for (String b : bullets) {
                LinearLayout r = U.row(c);
                r.setPadding(0, U.dp(c, 9), 0, U.dp(c, 9));
                r.addView(Views.dot(c, U.GREEN, 5));
                r.addView(Views.space(c, 10, 1));
                TextView t = U.tv(c, b, 12.5f, U.DIM, false);
                t.setLineSpacing(U.dp(c, 2f), 1f);
                r.addView(t, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                group.addView(r);
            }
        }
        root.addView(group, U.matchWrap());

        if (note != null && !note.isEmpty()) {
            TextView n = U.tv(c, note, 11f, U.DIM2, false);
            n.setLineSpacing(U.dp(c, 2.5f), 1f);
            n.setPadding(0, U.dp(c, 14), 0, 0);
            root.addView(n);
        }

        root.addView(Views.space(c, 1, 10));
        TextView ok = cancelRow(c, "关闭", d);
        ok.setTextColor(U.TEXT);
        root.addView(ok);

        d.setContentView(bottomShell(c, wrapScroll(c, root), d));
        sizeWindow(d, Gravity.BOTTOM);
        return d;
    }

    // ------------------------------------------------------------------ 显示

    /** 底部面板：窗口铺满整屏，面板贴底，点空白处关闭。 */
    public static void showSheet(Dialog d) {
        d.show();
        safeArea(d);
    }

    /** 居中卡片：窗口铺满整屏，卡片居中，点卡片外关闭。 */
    public static void showCard(Dialog d) {
        d.show();
        safeArea(d);
    }

    /** 铺满窗口的透明外壳，记录模式与边距，便于按系统栏补齐安全区。 */
    static final class Shell extends FrameLayout {
        final boolean sheet;
        final int marginPx;
        int marginXPx;
        int marginYPx;
        boolean safeApplied;

        Shell(Context c, boolean sheet, int marginPx) {
            super(c);
            this.sheet = sheet;
            this.marginPx = marginPx;
            this.marginXPx = marginPx;
            this.marginYPx = marginPx;
        }

        /**
         * 系统栏内边距在第一次测量前就吃进去。
         * 之前是靠 post 之后再改 padding，第一帧位置和第二帧不一样，打开面板时会跳一下。
         */
        @Override
        public WindowInsets onApplyWindowInsets(WindowInsets insets) {
            if (!safeApplied) {
                int l, t, r, b;
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets i = insets.getInsets(
                            WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    l = i.left; t = i.top; r = i.right; b = i.bottom;
                } else {
                    l = insets.getSystemWindowInsetLeft();
                    t = insets.getSystemWindowInsetTop();
                    r = insets.getSystemWindowInsetRight();
                    b = insets.getSystemWindowInsetBottom();
                }
                safeApplied = true;
                applySafeInsets(l, t, r, b);
            }
            return insets;
        }

        void applySafeInsets(int left, int top, int right, int bottom) {
            if (sheet) {
                setPadding(marginPx, top, marginPx, 0);
                View body = getChildAt(0);
                if (body != null) {
                    body.setPadding(body.getPaddingLeft(), body.getPaddingTop(),
                            body.getPaddingRight(), body.getPaddingBottom() + bottom);
                }
            } else {
                setPadding(marginXPx + left, marginYPx + top,
                        marginXPx + right, marginYPx + bottom);
            }
        }
    }

    /** 底部面板外壳：面板贴底，点空白关闭。 */
    public static View bottomShell(Context c, View content, final Dialog d) {
        Shell shell = new Shell(c, true, 0);
        shell.setClipToPadding(false);
        shell.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d.dismiss();
            }
        });
        shell.addView(content, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM));
        content.setClickable(true);
        return shell;
    }

    /**
     * 底部全宽面板：左右到屏幕边、只留上圆角、贴底，高度按屏高比例封顶。
     * 长表单用它——四面悬空的卡片又窄又高，看起来就是一条“瘦长条”。
     */
    public static View bottomFit(Context c, View content, final Dialog d, float heightRatio) {
        Shell shell = new Shell(c, true, 0);
        shell.setClipToPadding(false);
        shell.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d.dismiss();
            }
        });
        Rect full = windowRect(c);
        int h = (int) (full.height() * Math.max(0.3f, Math.min(1f, heightRatio)));
        shell.addView(content, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, h, Gravity.BOTTOM));
        content.setClickable(true);
        return shell;
    }

    /** 居中面板外壳：按边距内缩并占满窗口，点面板外关闭。 */
    public static View panelShell(Context c, View content, final Dialog d, int marginDp) {
        return panelShell(c, content, d, marginDp, marginDp);
    }

    /** 水平/垂直边距分开：左右与主界面卡片对齐，上下留出可点的空白。 */
    public static View panelShell(Context c, View content, final Dialog d, int marginXDp, int marginYDp) {
        return centeredShell(c, content, d, marginXDp <= 0 ? 12 : marginXDp,
                marginYDp <= 0 ? 12 : marginYDp, ViewGroup.LayoutParams.MATCH_PARENT, true);
    }

    /** 自适应高度的面板：内容少时按内容收缩，超出屏幕才滚动。 */
    public static View panelFit(Context c, View content, final Dialog d, int marginXDp, int marginYDp) {
        return centeredShell(c, content, d, marginXDp <= 0 ? 12 : marginXDp,
                marginYDp <= 0 ? 12 : marginYDp, ViewGroup.LayoutParams.MATCH_PARENT, false);
    }

    /** 居中卡片外壳：宽度受限，高度由内容决定。 */
    public static View cardShell(Context c, View content, final Dialog d, int maxWidthDp) {
        int w = Math.min(U.dp(c, maxWidthDp <= 0 ? 420 : maxWidthDp),
                windowRect(c).width() - U.dp(c, 32));
        return centeredShell(c, content, d, 0, 0, Math.max(U.dp(c, 240), w), false);
    }

    private static View centeredShell(Context c, View content, final Dialog d,
                                      int marginXDp, int marginYDp, int childWidth, boolean fillHeight) {
        Shell shell = new Shell(c, false, U.dp(c, marginXDp));
        shell.marginXPx = U.dp(c, marginXDp);
        shell.marginYPx = U.dp(c, marginYDp);
        shell.setClipToPadding(false);
        shell.setPadding(shell.marginXPx, shell.marginYPx, shell.marginXPx, shell.marginYPx);
        shell.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d.dismiss();
            }
        });
        shell.addView(content, new FrameLayout.LayoutParams(childWidth,
                fillHeight ? ViewGroup.LayoutParams.MATCH_PARENT : ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));
        content.setClickable(true);
        return shell;
    }

    /** 面板窗口：铺满整屏、背景全透明，尺寸交给系统按屏幕实测分配。 */
    public static void panelWindow(Dialog d) {
        Window w = d.getWindow();
        if (w == null) return;
        w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        w.setDimAmount(U.glass ? 0.28f : 0.68f);
        // 不要整窗 alpha 动画：那会让遮罩跟着从透明淡到 68%，观感就是整屏先亮一下再变暗（"闪一下"）。
        // 遮罩立即到位，只让面板自己淡入。
        w.setWindowAnimations(0);
        final Dialog dlg = d;
        d.setOnShowListener(new android.content.DialogInterface.OnShowListener() {
            @Override
            public void onShow(android.content.DialogInterface dialog) {
                Window win = dlg.getWindow();
                if (win == null) return;
                View content = win.getDecorView().findViewById(android.R.id.content);
                View panel = content;
                if (content instanceof ViewGroup && ((ViewGroup) content).getChildCount() > 0) {
                    panel = ((ViewGroup) content).getChildAt(0);
                    if (panel instanceof ViewGroup && ((ViewGroup) panel).getChildCount() > 0) {
                        panel = ((ViewGroup) panel).getChildAt(0);
                    }
                }
                if (panel == null) return;
                panel.setAlpha(0f);
                panel.setTranslationY(U.dp(dlg.getContext(), 14));
                panel.animate().alpha(1f).translationY(0f).setDuration(170)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
            }
        });
        WindowManager.LayoutParams lp = w.getAttributes();
        lp.width = WindowManager.LayoutParams.MATCH_PARENT;
        lp.height = WindowManager.LayoutParams.MATCH_PARENT;
        lp.gravity = Gravity.CENTER;
        w.setAttributes(lp);
        edgeToEdge(w);
        safeArea(d);
    }

    /** 铺满整屏的窗口：必须在 setContentView 之后调用，否则尺寸会被 decor 安装流程覆盖。 */
    static void sizeWindow(Dialog d, int gravity) {
        Window w = d.getWindow();
        if (w == null) return;
        WindowManager.LayoutParams lp = w.getAttributes();
        lp.width = WindowManager.LayoutParams.MATCH_PARENT;
        lp.height = WindowManager.LayoutParams.MATCH_PARENT;
        lp.gravity = gravity;
        w.setAttributes(lp);
        edgeToEdge(w);
    }

    /** 弹层窗口边到边：状态栏、导航栏透明，背景（含遮罩）铺满整屏。 */
    static void edgeToEdge(Window w) {
        w.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
        } else {
            w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    /** 按窗口实际拿到的系统栏内边距补安全区，避免内容被状态栏 / 手势条压住。 */
    private static void safeArea(final Dialog d) {
        final Window w = d.getWindow();
        if (w == null) return;
        final Context c = d.getContext();
        final View decor = w.getDecorView();
        decor.post(new Runnable() {
            @Override
            public void run() {
                View content = decor.findViewById(android.R.id.content);
                if (!(content instanceof ViewGroup)) return;
                ViewGroup cg = (ViewGroup) content;
                if (cg.getChildCount() == 0) return;
                View root = cg.getChildAt(0);
                if (!(root instanceof Shell)) return;
                Shell sh = (Shell) root;
                if (sh.safeApplied) return;
                sh.safeApplied = true;
                Rect bars = windowBars(c, decor);
                sh.applySafeInsets(bars.left, bars.top, bars.right, bars.bottom);
            }
        });
    }

    // ------------------------------------------------------------------ 内部构建

    private static Dialog sheetDialog(Context c) {
        Dialog d = new Dialog(c, R.style.SheetTheme);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(U.glass ? 0.28f : 0.68f);
            w.setWindowAnimations(R.style.SheetAnim);
        }
        return d;
    }

    private static Dialog cardDialog(Context c) {
        Dialog d = new Dialog(c, R.style.SheetTheme);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(U.glass ? 0.28f : 0.70f);
            w.setWindowAnimations(R.style.PopAnim);
        }
        return d;
    }

    /** 底部面板外壳：上圆角 + 渐变 + 顶边细线，占满宽度。 */
    private static LinearLayout sheetBody(Context c) {
        LinearLayout root = U.col(c);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{U.SHEET_TOP, U.SHEET_BOTTOM});
        bg.setCornerRadii(new float[]{
                U.dp(c, 28), U.dp(c, 28), U.dp(c, 28), U.dp(c, 28), 0, 0, 0, 0});
        android.graphics.drawable.Drawable glass = U.glassPanel(c, 28f);
        root.setBackground(glass != null ? glass : bg);
        root.setClipToOutline(true);
        root.setPadding(U.dp(c, 18), U.dp(c, 10), U.dp(c, 18), U.dp(c, 18));
        return root;
    }

    private static LinearLayout cardBody(Context c) {
        LinearLayout root = U.col(c);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{U.SHEET_TOP, U.SHEET_BOTTOM});
        bg.setCornerRadius(U.dp(c, 24));
        bg.setStroke(Math.max(1, U.dp(c, 0.9f)), U.LINE);
        android.graphics.drawable.Drawable glass = U.glassPanel(c, 24f);
        root.setBackground(glass != null ? glass : bg);
        U.pad(root, c, 22, 22, 22, 18);
        return root;
    }

    private static View handle(Context c) {
        View v = new View(c);
        v.setBackground(U.round(U.FAINT, 3f, c));
        LinearLayout.LayoutParams lp = U.lp(U.dp(c, 40), U.dp(c, 4));
        lp.gravity = Gravity.CENTER_HORIZONTAL;
        lp.bottomMargin = U.dp(c, 12);
        v.setLayoutParams(lp);
        return v;
    }

    private static View titleBlock(Context c, String title, String sub) {
        LinearLayout l = U.col(c);
        l.setPadding(U.dp(c, 4), 0, U.dp(c, 4), U.dp(c, 12));
        l.addView(U.tv(c, title, 16.5f, U.TEXT, true));
        if (sub != null && !sub.isEmpty()) {
            TextView s = U.tv(c, sub, 11.5f, U.DIM2, false);
            s.setPadding(0, U.dp(c, 5), 0, 0);
            l.addView(s);
        }
        return l;
    }

    private static View row(final Context c, final Item it, final int idx,
                            final OnPick pick, final Dialog d) {
        LinearLayout r = U.row(c);
        int tint = it.danger ? U.RED : it.tint;
        if (it.glyph != null && !it.glyph.isEmpty()) {
            TextView icon = glyphTile(c, it.glyph, tint, 36);
            LinearLayout.LayoutParams ilp = (LinearLayout.LayoutParams) icon.getLayoutParams();
            ilp.rightMargin = U.dp(c, 13);
            icon.setLayoutParams(ilp);
            r.addView(icon);
        }

        LinearLayout texts = U.col(c);
        texts.addView(U.tv(c, it.title, 14.5f, it.danger ? U.RED : U.TEXT, false));
        if (it.sub != null && !it.sub.isEmpty()) {
            TextView s = U.tv(c, it.sub, 10.5f, U.DIM2, false);
            s.setPadding(0, U.dp(c, 4), 0, 0);
            texts.addView(s);
        }
        r.addView(texts, U.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (it.checked) {
            r.addView(U.tv(c, "✓", 15f, U.GREEN, true));
        } else if (!it.danger) {
            r.addView(U.tv(c, "›", 17f, U.DIM2, false));
        }

        U.pad(r, c, 14, 13, 14, 13);
        r.setBackground(Views.ripple(U.round(0x00000000, 18f, c)));
        r.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d.dismiss();
                if (pick != null) pick.onPick(idx);
            }
        });
        return r;
    }

    /** 单字图标块：圆角方块 + 淡色底。 */
    private static TextView glyphTile(Context c, String glyph, int tint, int sizeDp) {
        TextView t = U.tv(c, glyph, sizeDp * 0.40f, tint, true);
        t.setGravity(Gravity.CENTER);
        GradientDrawable bg = U.round(U.alpha(tint, 0.13f), 11f, c);
        bg.setStroke(Math.max(1, U.dp(c, 0.6f)), U.alpha(tint, 0.22f));
        t.setBackground(bg);
        t.setLayoutParams(U.lp(U.dp(c, sizeDp), U.dp(c, sizeDp)));
        return t;
    }

    private static View divider(Context c) {
        LinearLayout wrap = U.col(c);
        wrap.setPadding(U.dp(c, 63), 0, U.dp(c, 8), 0);
        wrap.addView(Views.hline(c, U.LINE_SOFT));
        return wrap;
    }

    private static TextView cancelRow(Context c, String text, final Dialog d) {
        TextView t = U.tv(c, text, 14.5f, U.DIM, false);
        t.setGravity(Gravity.CENTER);
        t.setBackground(Views.ripple(U.roundStroke(U.glass ? U.alpha(U.GROUP_BTN, U.dark ? 0.22f : 0.25f) : U.GROUP_BTN, 18f, U.LINE, 0.7f, c)));
        U.pad(t, c, 14, 15, 14, 15);
        t.setLayoutParams(U.matchWrap());
        t.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                d.dismiss();
            }
        });
        return t;
    }

    private static TextView wideButton(Context c, String text, boolean primary, boolean danger) {
        TextView t = U.tv(c, text, 14.5f, primary ? (danger ? U.RED : U.ON_ACCENT) : U.TEXT, true);
        t.setGravity(Gravity.CENTER);
        if (primary) {
            GradientDrawable bg = danger
                    ? U.roundStroke(U.alpha(U.RED, 0.16f), 16f, U.alpha(U.RED, 0.45f), 0.9f, c)
                    : U.round(U.GREEN, 16f, c);
            t.setBackground(Views.ripple(bg));
        } else {
            t.setBackground(Views.ripple(U.roundStroke(U.GROUP_BTN, 16f, U.LINE, 0.7f, c)));
        }
        U.pad(t, c, 14, 14, 14, 14);
        return t;
    }

    /** 内容超过可用高度时可滚动。 */
    private static ScrollView wrapScroll(Context c, LinearLayout body) {
        ScrollView sv = new ScrollView(c);
        sv.setVerticalScrollBarEnabled(false);
        sv.setClipToPadding(false);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        if (U.glass && body.getBackground() instanceof GlassDrawable) {
            android.graphics.drawable.Drawable surface = body.getBackground();
            body.setBackground(null);
            sv.setBackground(surface);
            sv.setClipToOutline(true);
        }
        sv.addView(body, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return sv;
    }

    // ------------------------------------------------------------------ 屏幕度量

    /** 屏幕可用区域：整屏扣掉状态栏、导航栏与刘海。 */
    public static Rect windowRect(Context c) {
        Rect r = new Rect();
        WindowManager wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) {
            DisplayMetrics dm = c.getResources().getDisplayMetrics();
            r.set(0, 0, dm.widthPixels, dm.heightPixels);
            return r;
        }
        if (Build.VERSION.SDK_INT >= 30) {
            WindowManager wmx = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
            android.view.WindowMetrics wmtr = wmx.getCurrentWindowMetrics();
            r.set(wmtr.getBounds());
            android.graphics.Insets i = wmtr.getWindowInsets().getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            r.inset(i.left, i.top, i.right, i.bottom);
        } else {
            DisplayMetrics dm = new DisplayMetrics();
            wm.getDefaultDisplay().getRealMetrics(dm);
            r.set(0, 0, dm.widthPixels, dm.heightPixels);
            r.top += sysDimen(c, "status_bar_height", 24);
            r.bottom -= sysDimen(c, "navigation_bar_height", 0);
        }
        if (r.width() < U.dp(c, 200) || r.height() < U.dp(c, 200)) {
            DisplayMetrics dm = c.getResources().getDisplayMetrics();
            r.set(0, 0, dm.widthPixels, dm.heightPixels);
        }
        return r;
    }

    /** 窗口实际吃到的系统栏内边距（边到边绘制时才大于 0）。 */
    private static Rect windowBars(Context c, View decor) {
        Rect r = new Rect();
        WindowInsets wi = decor == null ? null : decor.getRootWindowInsets();
        if (wi == null) return r;
        if (Build.VERSION.SDK_INT >= 30) {
            android.graphics.Insets i = wi.getInsets(WindowInsets.Type.systemBars());
            r.set(i.left, i.top, i.right, i.bottom);
        } else {
            r.set(wi.getSystemWindowInsetLeft(), wi.getSystemWindowInsetTop(),
                    wi.getSystemWindowInsetRight(), wi.getSystemWindowInsetBottom());
        }
        return r;
    }

    private static int sysDimen(Context c, String name, int fallbackDp) {
        int id = c.getResources().getIdentifier(name, "dimen", "android");
        if (id > 0) return c.getResources().getDimensionPixelSize(id);
        return U.dp(c, fallbackDp);
    }
}
