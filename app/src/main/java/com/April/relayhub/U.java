package com.April.relayhub;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * 通用 UI/格式工具。
 * 配色全部走静态字段：applyTheme(isDark) 之后所有控件按当前主题取色，
 * 所以切换主题只需重设字段并重建界面（Activity.recreate）。
 */
public final class U {

    // ---- 主题相关（可变）
    /** 主背景 */
    public static int BG;
    /** 卡片底 */
    public static int CARD;
    /** 卡片高亮底 */
    public static int CARD_HI;
    /** 主文字 */
    public static int TEXT;
    /** 次文字 */
    public static int DIM;
    /** 更弱的文字 */
    public static int DIM2;

    /** 常规细描边 */
    public static int LINE;
    /** 极淡分隔线 */
    public static int LINE_SOFT;
    /** 明显一点的描边（按钮边） */
    public static int LINE_STRONG;
    /** 装饰性淡色 */
    public static int FAINT;

    /** 顶部小标题 */
    public static int KICKER;
    /** 底部说明文字 */
    public static int FOOT;
    /** 表单标签 */
    public static int LABEL;
    /** 输入提示 */
    public static int HINT_FG;
    /** 原始响应文字 */
    public static int RAW_FG;

    /** 背景渐变上/中 */
    public static int GLOW_TOP, GLOW_MID;
    /** 右上光晕起止 */
    public static int HALO_ON, HALO_OFF;

    /** 汇总卡渐变三色与描边 */
    public static int HERO_1, HERO_2, HERO_3, HERO_STROKE;
    /** 汇总卡小标签与大数字 */
    public static int HERO_LABEL, HERO_LABEL2, HERO_VALUE, HERO_STAT;

    /** 圆形图标按钮底与描边 */
    public static int BTN_BG, BTN_STROKE;
    /** 次级按钮底 */
    public static int BTN2_BG;
    /** 强调色块上的文字 */
    public static int ON_ACCENT;
    /** 输入框底（浅 / 深） */
    public static int INPUT_BG, INPUT_BG_DEEP;
    /** 输入框水波纹 */
    public static int RIPPLE;

    /** 弹层上/下渐变色 */
    public static int SHEET_TOP, SHEET_BOTTOM;
    /** 弹层分组底 */
    public static int GROUP;
    /** 弹层分组按钮底 */
    public static int GROUP_BTN;
    /** 详情 / 编辑面板底 */
    public static int PANEL_BG;
    /** 原始响应框底 */
    public static int RAW_BG;
    /** 图表卡渐变 */
    public static int CHART_1, CHART_2;
    /** 下拉刷新提示条底 */
    public static int HINT_BG;
    /** 环形进度轨道 */
    public static int TRACK;
    /** 颜色选择器选中描边 */
    public static int CHECK_STROKE;
    /** 颜色块描边 */
    public static int SWATCH_STROKE;
    /** 错误提示底与描边 */
    public static int ERR_BG, ERR_STROKE;

    // ---- 强调色（随主题调整亮度，保证对比）
    public static int GREEN;
    public static int PURPLE;
    public static int ORANGE;
    public static int PINK;
    public static int BLUE;
    public static int RED;
    public static int YELLOW;
    public static int[] ACCENTS;

    public static boolean dark = true;

    /** 液态玻璃表面（coui AGSL 着色器）。仅 API 33+ 且用户在主题里选了玻璃档才为 true。 */
    public static boolean glass = false;

    static {
        applyTheme(true, false);
    }

    private U() {}

    /** 切换主题色板。 */
    public static void applyTheme(boolean isDark) {
        applyTheme(isDark, false);
    }

    /** 切换主题色板 + 是否启用液态玻璃表面。 */
    public static void applyTheme(boolean isDark, boolean glassOn) {
        dark = isDark;
        glass = glassOn && android.os.Build.VERSION.SDK_INT >= 33;
        if (isDark) {
            BG = 0xFF0A0E13;
            CARD = 0xFF131B24;
            CARD_HI = 0xFF1A2431;
            TEXT = 0xFFEAF2F8;
            DIM = 0xFF8794A3;
            DIM2 = 0xFF5C6775;

            LINE = 0x1FFFFFFF;
            LINE_SOFT = 0x14FFFFFF;
            LINE_STRONG = 0x22FFFFFF;
            FAINT = 0x33FFFFFF;

            KICKER = 0x66A8BDD0;
            FOOT = 0x44FFFFFF;
            LABEL = 0xFF9FB0C0;
            HINT_FG = 0xFF55616F;
            RAW_FG = 0xFF6B7A89;

            GLOW_TOP = 0xFF16283C;
            GLOW_MID = 0xFF0F1822;
            HALO_ON = 0x2E3DDC97;
            HALO_OFF = 0x003DDC97;

            HERO_1 = 0xFF1D3348;
            HERO_2 = 0xFF16222F;
            HERO_3 = 0xFF0F1720;
            HERO_STROKE = 0x2E6FE3C0;
            HERO_LABEL = 0xFF9DB2C4;
            HERO_LABEL2 = 0xFF7F92A6;
            HERO_VALUE = 0xFFF2FAFF;
            HERO_STAT = 0xFFC8D6E5;

            BTN_BG = 0xFF17212C;
            BTN_STROKE = 0x22FFFFFF;
            BTN2_BG = 0xFF1A2430;
            ON_ACCENT = 0xFF06131C;
            INPUT_BG = 0xFF0C1319;
            INPUT_BG_DEEP = 0xFF0B1218;
            RIPPLE = 0x1FFFFFFF;

            SHEET_TOP = 0xFF16202B;
            SHEET_BOTTOM = 0xFF0E151D;
            GROUP = 0xFF18222E;
            GROUP_BTN = 0xFF1B2531;
            PANEL_BG = 0xFF0E161E;
            RAW_BG = 0xFF0A1116;
            CHART_1 = 0xFF16222E;
            CHART_2 = 0xFF111A23;
            HINT_BG = 0xFF16222E;
            TRACK = 0x1FFFFFFF;
            CHECK_STROKE = 0xFFFFFFFF;
            SWATCH_STROKE = 0x33000000;
            ERR_BG = 0x1FFF5C5C;
            ERR_STROKE = 0x33FF5C5C;

            GREEN = 0xFF3DDC97;
            PURPLE = 0xFF8B7CF6;
            ORANGE = 0xFFFFB155;
            PINK = 0xFFFF6B8A;
            BLUE = 0xFF4CC9F0;
            RED = 0xFFFF5C5C;
            YELLOW = 0xFFF9C74F;
        } else {
            BG = 0xFFF3F6FA;
            CARD = 0xFFFFFFFF;
            CARD_HI = 0xFFEDF2F8;
            TEXT = 0xFF0E2130;
            DIM = 0xFF5B6B7A;
            DIM2 = 0xFF8A97A5;

            LINE = 0x1A0A2233;
            LINE_SOFT = 0x120A2233;
            LINE_STRONG = 0x2E0A2233;
            FAINT = 0x220A2233;

            KICKER = 0x995A6E80;
            FOOT = 0x550A2233;
            LABEL = 0xFF5B6B7A;
            HINT_FG = 0xFF8A97A5;
            RAW_FG = 0xFF7A8794;

            GLOW_TOP = 0xFFDDEAF7;
            GLOW_MID = 0xFFEEF4FA;
            HALO_ON = 0x1F3DDC97;
            HALO_OFF = 0x003DDC97;

            HERO_1 = 0xFFFFFFFF;
            HERO_2 = 0xFFF3F8FD;
            HERO_3 = 0xFFEAF1F8;
            HERO_STROKE = 0x333DDC97;
            HERO_LABEL = 0xFF5B6B7A;
            HERO_LABEL2 = 0xFF7A8794;
            HERO_VALUE = 0xFF0C2130;
            HERO_STAT = 0xFF23384A;

            BTN_BG = 0xFFFFFFFF;
            BTN_STROKE = 0x1F0A2233;
            BTN2_BG = 0xFFF0F4F9;
            ON_ACCENT = 0xFF06131C;
            INPUT_BG = 0xFFF4F7FB;
            INPUT_BG_DEEP = 0xFFF0F4F9;
            RIPPLE = 0x140A2233;

            SHEET_TOP = 0xFFFFFFFF;
            SHEET_BOTTOM = 0xFFF4F7FB;
            GROUP = 0xFFF2F6FA;
            GROUP_BTN = 0xFFF8FBFE;
            PANEL_BG = 0xFFFFFFFF;
            RAW_BG = 0xFFF2F5F9;
            CHART_1 = 0xFFFFFFFF;
            CHART_2 = 0xFFF6F9FC;
            HINT_BG = 0xFFFFFFFF;
            TRACK = 0x1F0A2233;
            CHECK_STROKE = 0xFF12222E;
            SWATCH_STROKE = 0x33000000;
            ERR_BG = 0x14FF5C5C;
            ERR_STROKE = 0x44FF5C5C;

            GREEN = 0xFF12A87A;
            PURPLE = 0xFF6C5CE7;
            ORANGE = 0xFFE8890C;
            PINK = 0xFFE8467C;
            BLUE = 0xFF1C8FD6;
            RED = 0xFFE23B3B;
            YELLOW = 0xFFC99A12;
        }
        // Neutral material changes luminance: keep small labels legible on it.
        // The original dark/light/system themes retain their existing palette.
        if (glass) {
            DIM2 = dark ? 0xFF9AA4AE : 0xFF65717D;
            HINT_FG = dark ? 0xFF85909D : 0xFF697582;
        }
        ACCENTS = new int[]{GREEN, PURPLE, ORANGE, BLUE, PINK, YELLOW, 0xFF43AA8B,
                dark ? 0xFFFF8FA3 : 0xFFD6407A};
    }

    public static int dp(Context c, float v) {
        return (int) (TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics()) + 0.5f);
    }

    /** 圆角实心背景（可带描边）。 */
    public static GradientDrawable round(int fill, float radiusDp, Context c) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fill);
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    public static GradientDrawable roundStroke(int fill, float radiusDp, int strokeColor, float strokeDp, Context c) {
        GradientDrawable d = round(fill, radiusDp, c);
        d.setStroke(Math.max(1, dp(c, strokeDp)), strokeColor);
        return d;
    }

    /** 线性渐变圆角背景。 */
    public static GradientDrawable gradient(int from, int to, float radiusDp, Context c) {
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{from, to});
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    public static GradientDrawable gradient(int from, int to, int from2, int to2, float radiusDp,
                                            GradientDrawable.Orientation o, Context c) {
        GradientDrawable d = new GradientDrawable(o, new int[]{from, to, from2, to2});
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    public static TextView tv(Context c, CharSequence s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        if (bold) t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        return t;
    }

    public static TextView num(Context c, CharSequence s, float sp, int color) {
        TextView t = tv(c, s, sp, color, true);
        t.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        t.setLetterSpacing(-0.01f);
        return t;
    }

    public static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    public static LinearLayout col(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    public static LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    public static LinearLayout.LayoutParams lp(int w, int h, float weight) {
        return new LinearLayout.LayoutParams(w, h, weight);
    }

    public static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    public static void pad(View v, Context c, float l, float t, float r, float b) {
        v.setPadding(dp(c, l), dp(c, t), dp(c, r), dp(c, b));
    }

    public static void margins(View v, Context c, float l, float t, float r, float b) {
        ViewGroup.LayoutParams p = v.getLayoutParams();
        if (p instanceof LinearLayout.LayoutParams) {
            ((LinearLayout.LayoutParams) p).setMargins(dp(c, l), dp(c, t), dp(c, r), dp(c, b));
            v.setLayoutParams(p);
        }
    }

    public static int alpha(int color, float a) {
        return Color.argb((int) (255 * Math.max(0f, Math.min(1f, a))), Color.red(color),
                Color.green(color), Color.blue(color));
    }

    public static int blend(int a, int b, float t) {
        t = Math.max(0f, Math.min(1f, t));
        return Color.rgb((int) (Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                (int) (Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                (int) (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }

    /** 金额格式化：小额保留更多小数。 */
    public static String money(double usd) {
        return money(usd, "$");
    }

    /** 汇率文本：去掉无意义的小数尾巴，例如 7.2、7.19、7.1999。 */
    public static String rateText(double rate) {
        if (Double.isNaN(rate) || Double.isInfinite(rate) || rate <= 0) return "7.2";
        String s = String.format(Locale.US, "%.4f", rate);
        s = s.replaceAll("0+$", "");
        if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        return s;
    }

    /** 金额格式化（带币种符号）。 */
    public static String money(double usd, String sym) {
        if (sym == null || sym.isEmpty()) sym = "$";
        if (Double.isNaN(usd) || Double.isInfinite(usd)) return sym + "—";
        double a = Math.abs(usd);
        String sign = usd < 0 ? "-" : "";
        if (a >= 10000) return sign + sym + String.format(Locale.US, "%.0f", a);
        if (a >= 1000) return sign + sym + String.format(Locale.US, "%,.0f", a);
        if (a >= 100) return sign + sym + String.format(Locale.US, "%.1f", a);
        if (a >= 1) return sign + sym + String.format(Locale.US, "%.2f", a);
        if (a >= 0.01) return sign + sym + String.format(Locale.US, "%.3f", a);
        if (a == 0) return sym + "0.00";
        return sign + sym + String.format(Locale.US, "%.4f", a);
    }

    /** 紧凑金额：固定两位小数，用于卡片和图表上的日常展示（余额等仍用 money）。 */
    public static String moneyShort(double v, String sym) {
        if (sym == null || sym.isEmpty()) sym = "$";
        if (Double.isNaN(v) || Double.isInfinite(v)) return sym + "—";
        double a = Math.abs(v);
        String sign = v < 0 ? "-" : "";
        if (a >= 10000) return sign + sym + String.format(Locale.US, "%.0f", a);
        if (a >= 1000) return sign + sym + String.format(Locale.US, "%,.0f", a);
        if (a == 0) return sym + "0.00";
        return sign + sym + String.format(Locale.US, "%.2f", a);
    }

    public static String count(long n) {
        if (n >= 100000000L) return String.format(Locale.US, "%.1f亿", n / 100000000.0);
        if (n >= 10000L) return String.format(Locale.US, "%.1f万", n / 10000.0);
        return String.valueOf(n);
    }

    public static String ago(long ms) {
        if (ms <= 0) return "—";
        long d = System.currentTimeMillis() - ms;
        if (d < 0) d = 0;
        long s = d / 1000;
        if (s < 5) return "刚刚";
        if (s < 60) return s + " 秒前";
        long m = s / 60;
        if (m < 60) return m + " 分钟前";
        long h = m / 60;
        if (h < 24) return h + " 小时前";
        return (h / 24) + " 天前";
    }

    /** 精确相对时间：直接给秒/分/小时/天，不出现「刚刚」。 */
    public static String agoPrecise(long ms) {
        if (ms <= 0) return "—";
        long d = System.currentTimeMillis() - ms;
        if (d < 0) d = 0;
        long s = d / 1000;
        if (s < 60) return s + " 秒前";
        long m = s / 60;
        if (m < 60) return m + " 分钟前";
        long h = m / 60;
        if (h < 24) return h + " 小时前";
        return (h / 24) + " 天前";
    }

    public static String clock(long ms) {
        if (ms <= 0) return "—";
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("HH:mm:ss", Locale.getDefault());
        return f.format(new java.util.Date(ms));
    }

    public static String host(String url) {
        if (url == null) return "";
        try {
            String s = url.trim();
            int i = s.indexOf("://");
            if (i >= 0) s = s.substring(i + 3);
            int j = s.indexOf('/');
            if (j >= 0) s = s.substring(0, j);
            return s;
        } catch (Exception e) {
            return url;
        }
    }

    /** 站点名首字（用于头像圆）。 */
    public static String initial(String name) {
        if (name == null || name.isEmpty()) return "?";
        String t = name.trim();
        if (t.isEmpty()) return "?";
        int cp = t.codePointAt(0);
        return new String(Character.toChars(cp)).toUpperCase(Locale.ROOT);
    }

    // ------------------------------------------------------------------ 液态玻璃

    /**
     * 液态玻璃卡片背景。玻璃档关闭（或 API < 33）时返回 null，调用方退回原有渐变卡片。
     *
     * @param accent 保留调用兼容；材质不额外染色，站点强调色仍由图标和数值表达
     */
    public static android.graphics.drawable.Drawable glassCard(Context c, float radiusDp, int accent) {
        if (!glass) return null;
        // Eta's material already applies two background colour operations.
        // Extra white/tinted coats erase that backdrop and should not be added.
        return new GlassDrawable(c, radiusDp);
    }

    /** Dialog/popup: real PAGE content, stronger blur, foreground stays sharp. */
    public static android.graphics.drawable.Drawable glassPanel(Context c, float radiusDp) {
        if (!glass) return null;
        return new GlassDrawable(c, radiusDp).contentBackdrop(true).menu(true);
    }

    /** 带水波纹的液态玻璃背景；玻璃档关闭时返回 null。 */
    public static android.graphics.drawable.Drawable glassCardRipple(Context c, float radiusDp, int accent) {
        android.graphics.drawable.Drawable g = glassCard(c, radiusDp, accent);
        if (g == null) return null;
        return new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(RIPPLE), g, null);
    }
}
