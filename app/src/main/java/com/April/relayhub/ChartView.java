package com.April.relayhub;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import java.util.HashMap;
import java.util.Map;

/**
 * 近 7 天消耗柱状图。直接用 Canvas 绘制，基线、网格、柱宽与文字严格对齐；
 * 柱体为自上而下的渐变，今天用实色高亮；数值在柱顶、日期在底部。
 */
public final class ChartView extends View {

    /** 按日期记住上一帧柱高，刷新时柱子从旧高度长到新高度，而不是每次从零重来。 */
    private static final Map<String, Float> MEMO = new HashMap<String, Float>();

    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint datePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint basePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();

    private String[] labels = new String[0];
    private String[] values = new String[0];
    private boolean[] known = new boolean[0];
    private boolean[] today = new boolean[0];
    private float[] ratio = new float[0];
    private float[] from = new float[0];
    private int accent = U.GREEN;
    private float phase = 1f;
    private ValueAnimator animator;

    public ChartView(Context c) {
        super(c);
        valuePaint.setTextAlign(Paint.Align.CENTER);
        valuePaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        datePaint.setTextAlign(Paint.Align.CENTER);
        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setStrokeWidth(Math.max(1, U.dp(c, 0.7f)));
        gridPaint.setPathEffect(new DashPathEffect(new float[]{
                Math.max(1, U.dp(c, 3)), Math.max(1, U.dp(c, 3))}, 0));
        basePaint.setStrokeWidth(Math.max(1, U.dp(c, 0.8f)));
    }

    public void setData(String[] labels, String[] values, boolean[] known, boolean[] today,
                        String[] keys, double[] costs, double max, int accent) {
        this.labels = labels == null ? new String[0] : labels;
        this.values = values == null ? new String[0] : values;
        this.known = known == null ? new boolean[0] : known;
        this.today = today == null ? new boolean[0] : today;
        this.accent = accent;
        int n = this.labels.length;
        ratio = new float[n];
        from = new float[n];
        for (int i = 0; i < n; i++) {
            ratio[i] = known[i] && max > 0
                    ? (float) Math.max(0, Math.min(1, costs[i] / max)) : 0f;
            Float prev = keys != null && keys[i] != null ? MEMO.get(keys[i]) : null;
            from[i] = prev == null ? 0f : Math.max(0f, Math.min(1f, prev));
            if (keys != null && keys[i] != null) MEMO.put(keys[i], ratio[i]);
        }
        if (MEMO.size() > 120) MEMO.clear();
        startGrowth();
    }

    private void startGrowth() {
        if (animator != null) animator.cancel();
        phase = 0f;
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(640);
        animator.setInterpolator(new DecelerateInterpolator(1.5f));
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override public void onAnimationUpdate(ValueAnimator a) {
                phase = (Float) a.getAnimatedValue();
                invalidate();
            }
        });
        animator.start();
    }

    private static void sp(Paint p, Context c, float size) {
        p.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size,
                c.getResources().getDisplayMetrics()));
    }

    @Override protected void onDraw(Canvas cv) {
        int n = labels.length;
        int w = getWidth(), h = getHeight();
        if (n == 0 || w <= 0 || h <= 0) return;
        Context c = getContext();
        float slot = (float) w / n;
        float barW = Math.min(U.dp(c, 20), slot * 0.52f);
        float dateH = U.dp(c, 22);

        sp(valuePaint, c, 9.5f);
        sp(datePaint, c, 9.5f);
        Paint.FontMetrics fm = valuePaint.getFontMetrics();
        // 顶端预留一行数值文字的高度，柱顶最多顶到文字下方，避免最高柱把标签压住或顶出画布
        float labelH = fm.descent - fm.ascent;
        float baseY = h - dateH;
        float maxH = Math.max(U.dp(c, 10), baseY - labelH - U.dp(c, 5));

        // 两条淡淡的虚线网格，给出高度参照；底部一条实线是柱子基线。
        gridPaint.setColor(U.LINE_SOFT);
        for (int g = 1; g <= 2; g++) {
            float y = baseY - maxH * g / 3f;
            cv.drawLine(U.dp(c, 1), y, w - U.dp(c, 1), y, gridPaint);
        }
        basePaint.setColor(U.LINE);
        cv.drawLine(0, baseY, w, baseY, basePaint);

        for (int i = 0; i < n; i++) {
            float cx = slot * i + slot / 2f;
            boolean isToday = today[i];
            boolean on = known[i];
            float f = Math.max(0f, Math.min(1f, (phase - i * 0.045f) / 0.72f));
            float r = from[i] + (ratio[i] - from[i]) * f;
            float bh = on ? maxH * Math.max(0f, Math.min(1f, r)) : 0f;
            if (on && bh < U.dp(c, 4)) bh = U.dp(c, 4);

            if (bh > 0) {
                float top = baseY - bh;
                float radius = U.dp(c, 5);
                int barColor = isToday ? accent : U.blend(accent, U.CHART_2, 0.26f);
                // 纯色柱：这台机器的硬件画布上带 alpha 的 LinearGradient 会被压暗，这里全部用不透明混色
                barPaint.setShader(null);
                barPaint.setStyle(Paint.Style.FILL);

                // 地面投影：让柱子像立在基线上，而不是浮着
                if (bh > U.dp(c, 6)) {
                    barPaint.setColor(U.blend(U.BG, barColor, 0.12f));
                    box.set(cx - barW * 0.62f, baseY - U.dp(c, 2), cx + barW * 0.62f, baseY + U.dp(c, 2.2f));
                    cv.drawRoundRect(box, U.dp(c, 3), U.dp(c, 3), barPaint);
                }

                // 柱体
                barPaint.setColor(barColor);
                box.set(cx - barW / 2f, top, cx + barW / 2f, baseY);
                cv.drawRoundRect(box, radius, radius, barPaint);

                // 柱身保持单一颜色：不再叠白色高光或描边，立体感只靠底部投影
            } else if (!on) {
                // 没有数据的日期画一条极淡的短线，表示“这天缺数据”而不是 0。
                barPaint.setShader(null);
                barPaint.setColor(U.FAINT);
                box.set(cx - barW / 6f, baseY - U.dp(c, 1.5f), cx + barW / 6f, baseY);
                cv.drawRoundRect(box, U.dp(c, 1.5f), U.dp(c, 1.5f), barPaint);
            }

            if (values[i] != null && !values[i].isEmpty()) {
                valuePaint.setColor(isToday ? U.TEXT : U.DIM);
                valuePaint.setTypeface(Typeface.create("sans-serif-medium",
                        isToday ? Typeface.BOLD : Typeface.NORMAL));
                float ty = baseY - bh - U.dp(c, 3) - fm.descent;
                ty = Math.max(-fm.ascent + U.dp(c, 1), ty);  // 只防越界，不再把标签压到柱顶以下
                cv.drawText(values[i], cx, ty, valuePaint);
            }

            String label = labels[i] == null ? "" : labels[i];
            if (isToday) {
                float tw = datePaint.measureText(label);
                barPaint.setShader(null);
                barPaint.setColor(U.alpha(accent, 0.18f));
                box.set(cx - tw / 2f - U.dp(c, 6), h - dateH + U.dp(c, 1),
                        cx + tw / 2f + U.dp(c, 6), h - U.dp(c, 1));
                cv.drawRoundRect(box, U.dp(c, 7), U.dp(c, 7), barPaint);
                datePaint.setColor(accent);
                datePaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            } else {
                datePaint.setColor(U.DIM2);
                datePaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
            }
            Paint.FontMetrics dm = datePaint.getFontMetrics();
            float dy = h - U.dp(c, 1) - (dateH - (dm.descent - dm.ascent)) / 2f - dm.descent;
            cv.drawText(label, cx, dy, datePaint);
        }
        datePaint.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
    }
}
