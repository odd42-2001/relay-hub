package com.April.relayhub;

import android.content.Context;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * 下拉刷新容器：包住一个 ScrollView（列表已在顶部时向下拖拽触发刷新）。
 *
 * 手势判定全部放在 dispatchTouchEvent 里做。原因：ScrollView 一旦认定自己在滚动就会
 * requestDisallowInterceptTouchEvent(true)，父容器的 onInterceptTouchEvent 之后再也收不到事件，
 * 于是下拉时灵时不灵、或者拖到一半被内容抢走。dispatch 一定会过手，从这里接管最稳。
 */
public class PullRefresh extends FrameLayout {

    public interface OnRefreshListener {
        void onRefresh();
    }

    /** 手势状态回调：按住或拖动期间宿主应暂停重绘与自动刷新，否则手指还没抬起页面就被重建。 */
    public interface OnHoldListener {
        void onHold(boolean holding);
    }

    private final ScrollView content;
    private final TextView hint;
    private final int slop;
    private final int trigger;

    /** 接管下拉所需的纵向位移：比系统 slop 略大，横向滑动与轻微抖动都留给内容。 */
    private final int start;

    private OnRefreshListener listener;
    private OnHoldListener holdListener;
    private boolean holding = false;

    /** 本手势已被本控件接管，后续 MOVE/UP 不再转给内容。 */
    private boolean captured = false;
    private boolean dragging = false;
    private boolean refreshing = false;
    /** 刷新回来时手指还按着：等松手再归位。 */
    private boolean pendingSettle = false;

    private float downX = -1f;
    private float downY = -1f;
    /** 上一帧的手指位置，逐帧累加位移，往回收也跟手。 */
    private float lastY = -1f;
    private float offset = 0f;
    private int topInset = 0;

    public PullRefresh(Context c, ScrollView sv) {
        super(c);
        content = sv;
        slop = ViewConfiguration.get(c).getScaledTouchSlop();
        start = Math.max(slop, U.dp(c, 10));
        trigger = U.dp(c, 62);

        addView(sv, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        hint = U.tv(c, "下拉刷新", 11.5f, U.DIM, false);
        hint.setGravity(Gravity.CENTER);
        hint.setBackground(U.roundStroke(U.HINT_BG, 16f, U.FAINT, 0.8f, c));
        hint.setPadding(U.dp(c, 14), U.dp(c, 7), U.dp(c, 14), U.dp(c, 7));
        hint.setAlpha(0f);
        hint.setVisibility(View.INVISIBLE);
        LayoutParams lp = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        lp.topMargin = U.dp(c, 8);
        addView(hint, lp);
    }

    public void setOnRefreshListener(OnRefreshListener l) {
        listener = l;
    }

    public void setOnHoldListener(OnHoldListener l) {
        holdListener = l;
    }

    /** 手指是否还按在列表上（含拖动与松手回弹前的瞬间）。 */
    public boolean isHolding() {
        return holding;
    }

    private void setHolding(boolean v) {
        if (holding == v) return;
        holding = v;
        if (holdListener != null) holdListener.onHold(v);
        if (!v && pendingSettle && !refreshing) {
            pendingSettle = false;
            settle(0f);
        }
    }

    /** 由宿主把内容区的顶部安全区高度告知本控件，提示条落在状态栏下方。 */
    public void setTopInset(int px) {
        topInset = px;
        LayoutParams lp = (LayoutParams) hint.getLayoutParams();
        int m = px + U.dp(getContext(), 8);
        if (lp.topMargin != m) {
            lp.topMargin = m;
            hint.setLayoutParams(lp);
        }
    }

    public boolean isRefreshing() {
        return refreshing;
    }

    private boolean atTop() {
        return !content.canScrollVertically(-1);
    }

    /**
     * 按住状态也在这里维护：内容一开始滚动就会 requestDisallowInterceptTouchEvent(true)，
     * 父容器的 onInterceptTouchEvent 便收不到后续 UP，只有 dispatch 一定过手。
     */
    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        final int action = e.getActionMasked();

        if (action == MotionEvent.ACTION_DOWN) {
            removeCallbacks(releaseHold);
            setHolding(true);
            armWatchdog();
            // 上一次的回弹/收起动画还在跑的话，它会每帧回写 translationY 和手指抢同一个值：
            // 手指按下就立刻停住，位移从当前真实位置接着算。
            content.animate().cancel();
            hint.animate().cancel();
            offset = Math.max(0f, content.getTranslationY());
            captured = false;
            dragging = false;
            downX = e.getX();
            downY = e.getY();
            lastY = e.getY();
            return super.dispatchTouchEvent(e);
        }

        if (action == MotionEvent.ACTION_MOVE) {
            armWatchdog();

            if (captured) {
                float delta = e.getY() - lastY;
                lastY = e.getY();
                offset = Math.max(0f, offset + delta * 0.55f);
                applyOffset(offset);
                return true;
            }

            if (refreshing) {
                // 刷新中不再接管下拉，但仍记基线，免得结果回来那一下把手指底下的手势换掉
                downX = e.getX();
                downY = e.getY();
                lastY = e.getY();
                return super.dispatchTouchEvent(e);
            }

            float dy = e.getY() - downY;
            float dx = Math.abs(e.getX() - downX);

            if (!atTop() || dy <= 0f) {
                // 内容还能继续滚，或手指其实在往上/横向走：不接管，基线跟着最新位置走。
                // 这样「滚到底再往下拉」是从 0 开始算，不会滑到顶就突然蹦出提示条。
                downX = e.getX();
                downY = e.getY();
                lastY = e.getY();
                return super.dispatchTouchEvent(e);
            }

            if (dy > start && dy > dx * 1.2f) {
                captured = true;
                dragging = true;
                offset = Math.max(0f, dy - start) * 0.55f;
                lastY = e.getY();
                cancelChild(e);
                applyOffset(offset);
                return true;
            }
            return super.dispatchTouchEvent(e);
        }

        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            removeCallbacks(holdWatchdog);
            removeCallbacks(releaseHold);
            if (captured) {
                captured = false;
                dragging = false;
                if (offset >= trigger) {
                    startRefresh();
                } else {
                    settle(0f);
                }
                // 留一点时间给回弹，别刚抬手就把页面重建掉
                postDelayed(releaseHold, 240L);
                return true;
            }
            // 起手时打断过一次回弹动画、又没拖动：把内容放回去，别停在半路
            if (!refreshing && content.getTranslationY() > 0f) settle(0f);
            // 普通点击或普通滚动：等点击判定和惯性走一下再放行重绘
            postDelayed(releaseHold, 240L);
            return super.dispatchTouchEvent(e);
        }

        return super.dispatchTouchEvent(e);
    }

    /** 接管下拉时给内容一个 CANCEL，收回它按下的状态，免得松手后误触卡片。 */
    private void cancelChild(MotionEvent src) {
        MotionEvent cancel = MotionEvent.obtain(src);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        super.dispatchTouchEvent(cancel);
        cancel.recycle();
    }

    private final Runnable releaseHold = new Runnable() {
        @Override public void run() {
            setHolding(false);
        }
    };

    /**
     * 兜底：万一 UP 没送到（窗口切换、手势被系统吞掉），
     * 也不能让页面永久冻住不再刷新，超时就自动放行。
     */
    private final Runnable holdWatchdog = new Runnable() {
        @Override public void run() {
            setHolding(false);
        }
    };

    private void armWatchdog() {
        removeCallbacks(holdWatchdog);
        postDelayed(holdWatchdog, 12000L);
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(releaseHold);
        removeCallbacks(holdWatchdog);
        setHolding(false);
        super.onDetachedFromWindow();
    }

    private void applyOffset(float px) {
        content.setTranslationY(px);
        hint.setAlpha(Math.min(1f, px / Math.max(1, trigger)));
        boolean show = px > U.dp(getContext(), 6);
        if (show != (hint.getVisibility() == View.VISIBLE)) {
            hint.setVisibility(show ? View.VISIBLE : View.INVISIBLE);
        }
        String text = px >= trigger ? "松开刷新" : "下拉刷新";
        if (!text.contentEquals(hint.getText())) hint.setText(text);
    }

    private void settle(final float target) {
        hint.animate().cancel();
        content.animate().cancel();
        float from = content.getTranslationY();
        hint.animate().alpha(target > 0 ? 1f : 0f).setDuration(180).start();
        content.animate().translationY(target).setDuration(200)
                .setInterpolator(new DecelerateInterpolator()).start();
        offset = target;
        if (target <= 0) {
            postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (content.getTranslationY() <= 1f) {
                        hint.setVisibility(View.INVISIBLE);
                        hint.setText("下拉刷新");
                    }
                }
            }, 220);
        } else if (from <= 0) {
            hint.setVisibility(View.VISIBLE);
        }
    }

    private void startRefresh() {
        refreshing = true;
        hint.setText("刷新中…");
        hint.setVisibility(View.VISIBLE);
        hint.setAlpha(1f);
        hint.animate().cancel();
        content.animate().cancel();
        content.animate().translationY(trigger).setDuration(160).start();
        offset = trigger;
        if (listener != null) listener.onRefresh();
    }

    /** 刷新结束，收起提示条；手指还按着就先挂着，松手后再归位，别从指头底下抢走内容。 */
    public void setRefreshing(boolean v) {
        if (v) {
            refreshing = true;
            return;
        }
        if (!refreshing && content.getTranslationY() <= 0f) return;
        refreshing = false;
        if (holding) {
            pendingSettle = true;
            return;
        }
        settle(0f);
    }
}
