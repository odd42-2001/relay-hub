package com.April.relayhub;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

/** 环形进度条，中心可显示百分比或文字。 */
public class RingView extends View {
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();

    private float progress = 0f;
    private int color = U.GREEN;
    private int trackColor = U.TRACK;
    private String center = "";
    private float strokeDp = 5f;
    private float labelSp = 11f;

    public RingView(Context c) {
        super(c);
        init();
    }

    public RingView(Context c, AttributeSet a) {
        super(c, a);
        init();
    }

    private void init() {
        track.setStyle(Paint.Style.STROKE);
        arc.setStyle(Paint.Style.STROKE);
        glow.setStyle(Paint.Style.STROKE);
        track.setStrokeCap(Paint.Cap.ROUND);
        arc.setStrokeCap(Paint.Cap.ROUND);
        glow.setStrokeCap(Paint.Cap.ROUND);
        label.setTextAlign(Paint.Align.CENTER);
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        setLayerType(LAYER_TYPE_SOFTWARE, null);
    }

    public void set(int color, float progress, String center) {
        this.color = color;
        this.progress = Math.max(0f, Math.min(1f, progress));
        this.center = center == null ? "" : center;
        invalidate();
    }

    public void setColorOnly(int color) {
        this.color = color;
        invalidate();
    }

    public void setCenter(String s) {
        this.center = s == null ? "" : s;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas cv) {
        float w = getWidth(), h = getHeight();
        float sw = U.dp(getContext(), strokeDp);
        float size = Math.min(w, h) - sw - U.dp(getContext(), 3);
        float cx = w / 2f, cy = h / 2f;
        oval.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f);

        track.setStrokeWidth(sw);
        track.setColor(trackColor);
        cv.drawArc(oval, 0, 360, false, track);

        if (progress > 0.001f) {
            float sweep = 360f * progress;
            glow.setStrokeWidth(sw * 2.6f);
            glow.setColor(U.alpha(color, 0.18f));
            cv.drawArc(oval, -90, sweep, false, glow);

            arc.setStrokeWidth(sw);
            arc.setColor(color);
            cv.drawArc(oval, -90, sweep, false, arc);
        }

        if (!center.isEmpty()) {
            label.setTextSize(U.dp(getContext(), labelSp));
            label.setColor(U.blend(color, Color.WHITE, 0.35f));
            Paint.FontMetrics fm = label.getFontMetrics();
            float ty = cy - (fm.ascent + fm.descent) / 2f;
            cv.drawText(center, cx, ty, label);
        }
    }
}
