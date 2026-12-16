package com.April.relayhub;

import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.os.Build;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.animation.AnimationUtils;
import android.view.View;
import android.view.ViewParent;
import android.view.ViewTreeObserver;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.util.Iterator;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Explicit backdrop scopes, not a screenshot of the window behind this window.
 * scene must contain ONLY the real background views (no glass consumers); content
 * is the page above it, excluding Dialog/popup consumers. Call bind on the UI thread.
 * No View/Activity is retained strongly by this registry, its listeners or samples.
 */
public final class GlassBackdrop {
    private static final String TAG = "GlassRender";
    private static final WeakHashMap<Context, Binding> BINDINGS = new WeakHashMap<>();
    private static final ThreadLocal<Integer> CAPTURE_DEPTH = new ThreadLocal<>();
    private static int logBudget = 64, errorBudget = 16;
    private static long binds;
    private static String lastBind = "unbound";

    private GlassBackdrop() {}

    public static void bind(Context c, View scene, View content) {
        if (c == null) throw new IllegalArgumentException("GlassBackdrop context is null");
        requireMainThread();
        Context key = scope(c);
        synchronized (BINDINGS) {
            Binding old = BINDINGS.remove(key);
            if (old != null) old.close();
            BINDINGS.put(key, new Binding(scene, content));
            binds++;
            lastBind = Build.VERSION.SDK_INT < 33 ? "api<33: solid fallback" :
                    scene == null ? "missing scene: solid fallback" :
                    scene == content ? "scene==content: consumer ancestry will be rejected" : "bound";
        }
        log("bind " + lastBind + "; scene=" + dimensions(scene) + "; content=" + dimensions(content));
    }

    /** Optional eager release; weak references also allow an Activity to be collected. */
    public static void unbind(Context c) {
        if (c == null) return;
        requireMainThread();
        synchronized (BINDINGS) {
            Binding b = BINDINGS.remove(scope(c));
            if (b != null) b.close();
        }
    }

    private static void requireMainThread() {
        if (Looper.myLooper() != Looper.getMainLooper())
            throw new IllegalStateException("GlassBackdrop.bind/unbind require the UI thread");
    }

    private static Context scope(Context c) {
        // Dialog ContextThemeWrapper -> Activity, but do not unwrap an Activity
        // all the way into its application ContextImpl.
        for (int i = 0; i < 16 && c instanceof ContextWrapper &&
                !(c instanceof android.app.Activity) &&
                !(c instanceof android.app.Application); i++) {
            Context base = ((ContextWrapper) c).getBaseContext();
            if (base == null || base == c) break;
            c = base;
        }
        return c;
    }

    private static Binding lookup(Context c, View host) {
        synchronized (BINDINGS) {
            Binding b = host == null ? null : BINDINGS.get(scope(host.getContext()));
            return b != null ? b : c == null ? null : BINDINGS.get(scope(c));
        }
    }

    static boolean isCapturing() {
        Integer depth = CAPTURE_DEPTH.get();
        return depth != null && depth > 0;
    }

    static long frameToken() {
        // Public SDK API; the animation clock is locked to the current traversal.
        // Choreographer.getFrameTimeNanos() is NOT in android-34's public SDK jar.
        return AnimationUtils.currentAnimationTimeMillis();
    }

    private static void enterCapture() {
        Integer depth = CAPTURE_DEPTH.get();
        CAPTURE_DEPTH.set(depth == null ? 1 : depth + 1);
    }

    private static void leaveCapture() {
        Integer depth = CAPTURE_DEPTH.get();
        if (depth == null || depth <= 1) CAPTURE_DEPTH.remove();
        else CAPTURE_DEPTH.set(depth - 1);
    }

    static Sample acquire(Context c, View host, boolean content, Rect bounds, int baseColor) {
        if (Build.VERSION.SDK_INT < 33 || host == null) return null;
        Binding binding = lookup(c, host);
        if (binding == null) return null;
        Source selected = content ? binding.content : binding.scene;
        View view = selected.view.get();
        String note = "";
        // Never capture a consumer's own ancestor. In-window sheets should use a
        // separate page sibling as content; otherwise use the safe scene scope.
        if (view == null || contains(view, host)) {
            if (!content) return null;
            selected = binding.scene;
            view = selected.view.get();
            note = "content_missing_or_contains_host:scene_fallback";
            if (view == null || contains(view, host)) return null;
        }
        // During content recording only scene-only glass may replay a cached
        // scene. It may not record a source, nor read back the content node.
        if (selected.recording || (isCapturing() && selected.content)) return null;
        selected.watch(host);
        if (!selected.prepare(baseColor, false, !isCapturing())) return null;
        int[] origin = new int[2];
        int[] target = new int[2];
        view.getLocationOnScreen(origin);
        host.getLocationOnScreen(target);
        Sample sample = new Sample(selected, selected.data,
                origin[0] - target[0] - bounds.left,
                origin[1] - target[1] - bounds.top, note);
        selected.offsetX = sample.offsetX;
        selected.offsetY = sample.offsetY;
        return sample;
    }

    private static boolean contains(View source, View host) {
        View cursor = host;
        for (int i = 0; cursor != null && i < 256; i++) {
            if (cursor == source) return true;
            ViewParent parent = cursor.getParent();
            cursor = parent instanceof View ? (View) parent : null;
        }
        return false;
    }

    static String missingReason(Context c, View host, boolean content) {
        if (host == null) return "drawable_callback_has_no_view";
        Binding b = lookup(c, host);
        if (b == null) return "unbound";
        Source s = content ? b.content : b.scene;
        View v = s.view.get();
        if (v == null) return "missing_source";
        if (contains(v, host)) return "source_contains_consumer";
        if (s.recording || isCapturing()) return "recursive_capture_prevented";
        if (!v.isAttachedToWindow()) return "source_detached";
        if (v.getWidth() <= 0 || v.getHeight() <= 0) return "source_empty";
        return s.failure.isEmpty() ? "source_not_ready" : s.failure;
    }

    static synchronized void log(String message) {
        if (logBudget-- > 0) Log.i(TAG, message);
    }

    static synchronized void error(String operation, Throwable error) {
        if (errorBudget-- > 0)
            // Exception messages/stack traces can contain page/user text. Log type only.
            Log.w(TAG, operation + " failed: " + error.getClass().getSimpleName() + "; solid fallback");
    }

    static boolean milestone(long n) { return n == 1 || n == 2 || n == 4 || n == 16 || n == 64 || n == 256; }

    private static String dimensions(View v) {
        return v == null ? "none" : v.getWidth() + "x" + v.getHeight();
    }

    static JSONObject diagnostics() {
        JSONObject out = new JSONObject();
        JSONArray sources = new JSONArray();
        try {
            synchronized (BINDINGS) {
                out.put("binds", binds).put("bindings", BINDINGS.size()).put("lastBind", lastBind);
                int n = 0;
                for (Binding b : BINDINGS.values()) {
                    if (n++ == 8) break;
                    sources.put(b.scene.diagnostics());
                    sources.put(b.content.diagnostics());
                }
            }
            out.put("sources", sources);
        } catch (Exception ignored) { /* Counters must never break the UI/QA hook. */ }
        return out;
    }

    static final class Sample {
        final Source source;
        final Object data;
        final int offsetX, offsetY;
        final String note;
        Sample(Source source, Object data, int x, int y, String note) {
            this.source = source;
            this.data = data;
            offsetX = x;
            offsetY = y;
            this.note = note;
        }
    }

    private static final class Binding {
        final Source scene;
        final Source content;
        Binding(View sceneView, View contentView) {
            scene = new Source(sceneView, false, null);
            content = new Source(contentView, true, scene);
            scene.dependent = new WeakReference<>(content);
        }
        void close() { scene.close(); content.close(); }
    }

    static final class Source implements ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener {
        final WeakReference<View> view;
        final boolean content;
        final Source base;
        WeakReference<Source> dependent = new WeakReference<>(null);
        final WeakHashMap<View, Consumer> consumers = new WeakHashMap<>();
        WeakReference<ViewTreeObserver> observer = new WeakReference<>(null);
        // Keep API 29/31/33 classes out of the API-26-visible field/signature graph.
        Object data;
        boolean recording, valid, used, closed;
        int width, height, offsetX, offsetY, surfaceColor;
        int screenX, screenY, scrollX, scrollY;
        boolean positioned;
        long records, attempts, frames, submissions, errors, generation;
        long lastRecordFrame = Long.MIN_VALUE, retryAfter;
        long baseGeneration = Long.MIN_VALUE;
        String failure = "";

        Source(View v, boolean content, Source base) {
            view = new WeakReference<>(v);
            this.content = content;
            this.base = base;
            if (v != null && Build.VERSION.SDK_INT >= 33) {
                v.addOnAttachStateChangeListener(this);
                if (v.isAttachedToWindow()) observe(v);
            }
        }

        private void observe(View v) {
            ViewTreeObserver old = observer.get();
            if (old != null && old.isAlive()) old.removeOnPreDrawListener(this);
            ViewTreeObserver next = v.getViewTreeObserver();
            next.addOnPreDrawListener(this);
            observer = new WeakReference<>(next);
        }

        @Override public void onViewAttachedToWindow(View v) {
            if (!closed) observe(v);
        }

        @Override public void onViewDetachedFromWindow(View v) {
            ViewTreeObserver old = observer.get();
            if (old != null && old.isAlive()) old.removeOnPreDrawListener(this);
            observer.clear();
            releaseData();
        }

        void watch(View host) {
            Consumer consumer = consumers.get(host);
            if (consumer == null) {
                consumer = new Consumer(this, host);
                consumers.put(host, consumer);
            }
            consumer.observeOtherWindow();
            consumer.moved(host);
        }

        @Override public boolean onPreDraw() {
            if (closed || !used || isCapturing()) return true;
            frames++;
            boolean active = false;
            Iterator<Map.Entry<View, Consumer>> it = consumers.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<View, Consumer> entry = it.next();
                View consumer = entry.getKey();
                if (consumer == null || !consumer.isAttachedToWindow()) {
                    entry.getValue().close();
                    it.remove();
                }
                else {
                    active = true;
                    // A scrolling parent can move a cached child display list
                    // without invoking its Drawable.draw(). Rebind that card's
                    // source offset when its ON-SCREEN position actually moves.
                    if (entry.getValue().moved(consumer)) consumer.invalidate();
                }
            }
            Source child = dependent.get();
            if (!active && child != null) active = child.hasAttachedConsumers();
            View v = view.get();
            if (active && v != null) {
                int[] location = new int[2];
                v.getLocationOnScreen(location);
                boolean originMoved = positioned && (screenX != location[0] || screenY != location[1]);
                boolean scrolled = positioned && (scrollX != v.getScrollX() || scrollY != v.getScrollY());
                screenX = location[0];
                screenY = location[1];
                scrollX = v.getScrollX();
                scrollY = v.getScrollY();
                positioned = true;
                long before = records;
                boolean wasValid = valid;
                // Both scopes are dirty/scroll driven. In particular, do NOT
                // capture content + invalidate a same-window popup on every
                // pre-draw: that feedback loop would keep the UI drawing forever.
                prepare(surfaceColor, scrolled, true);
                if (originMoved || records != before || wasValid != valid) {
                    notifyConsumers();
                    if (child != null) child.notifyConsumers();
                }
            }
            return true;
        }

        boolean prepare(int color, boolean forceDirty, boolean allowRecord) {
            View v = view.get();
            if (closed || v == null || !v.isAttachedToWindow() ||
                    v.getWidth() <= 0 || v.getHeight() <= 0 || recording) return false;
            used = true;
            boolean changedSize = width != v.getWidth() || height != v.getHeight();
            boolean dirty = changedSize || !valid || color != surfaceColor || v.isDirty() || forceDirty ||
                    (base != null && base.generation != baseGeneration);
            if (!dirty || !allowRecord) return valid && !changedSize;
            long frame = frameToken();
            if (!changedSize && lastRecordFrame == frame) return valid;
            if (SystemClock.uptimeMillis() < retryAfter) return false;
            surfaceColor = color;
            Object baseData = null;
            int bx = 0, by = 0;
            if (base != null) {
                View bv = base.view.get();
                // A content source may have a transparent background. Composite
                // the same REAL scene scope below it, in screen-aligned coordinates.
                if (bv != null && bv != v && !contains(bv, v) && base.prepare(color, false, true)) {
                    baseData = base.data;
                    int[] bp = new int[2], vp = new int[2];
                    bv.getLocationOnScreen(bp);
                    v.getLocationOnScreen(vp);
                    bx = bp[0] - vp[0];
                    by = bp[1] - vp[1];
                }
            }
            recording = true;
            attempts++;
            lastRecordFrame = frame;
            enterCapture();
            try {
                data = Api33.record(data, v, color, baseData, bx, by);
                width = v.getWidth();
                height = v.getHeight();
                valid = true;
                failure = "";
                records++;
                generation++;
                baseGeneration = base == null ? Long.MIN_VALUE : base.generation;
                if (milestone(records))
                    log((content ? "content" : "scene") + " RenderNode records=" + records +
                            " size=" + width + "x" + height + " errors=" + errors);
            } catch (Throwable error) {
                errors++;
                valid = false;
                failure = "source_draw_" + error.getClass().getSimpleName();
                retryAfter = SystemClock.uptimeMillis() + 1000L;
                error("source.draw(RecordingCanvas)", error);
            } finally {
                leaveCapture();
                recording = false;
            }
            // No invalidation from capture/draw. onPreDraw compares counters
            // and notifies consumers only after a real source/geometry change.
            return valid;
        }

        private boolean hasAttachedConsumers() {
            for (View v : consumers.keySet()) {
                if (v != null && v.isAttachedToWindow()) return true;
            }
            return false;
        }

        private void notifyConsumers() {
            for (View v : consumers.keySet()) {
                if (v != null && v.isAttachedToWindow()) v.invalidate();
            }
        }

        private void releaseData() {
            if (data != null && Build.VERSION.SDK_INT >= 33) Api33.discard(data);
            data = null;
            valid = false;
        }

        void close() {
            closed = true;
            View v = view.get();
            if (v != null) v.removeOnAttachStateChangeListener(this);
            ViewTreeObserver old = observer.get();
            if (old != null && old.isAlive()) old.removeOnPreDrawListener(this);
            observer.clear();
            notifyConsumers();
            for (Consumer consumer : consumers.values()) consumer.close();
            consumers.clear();
            releaseData();
        }

        JSONObject diagnostics() throws Exception {
            return new JSONObject().put("type", content ? "content" : "scene")
                    .put("width", width).put("height", height).put("offsetX", offsetX).put("offsetY", offsetY)
                    .put("records", records).put("frames", frames).put("attempts", attempts)
                    .put("submissions", submissions).put("errors", errors).put("generation", generation)
                    .put("valid", valid).put("consumers", consumers.size()).put("lastFailure", failure)
                    .put("lastRecordFrame", lastRecordFrame);
        }
    }

    /** Weak host watcher for a Dialog's independent ViewRoot/pre-draw clock. */
    private static final class Consumer implements ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener {
        final WeakReference<Source> owner;
        final WeakReference<View> host;
        WeakReference<ViewTreeObserver> observer = new WeakReference<>(null);
        int x, y, width, height, sourceX, sourceY;
        boolean positioned, closed;

        Consumer(Source source, View view) {
            owner = new WeakReference<>(source);
            host = new WeakReference<>(view);
            view.addOnAttachStateChangeListener(this);
        }

        void observeOtherWindow() {
            if (closed) return;
            Source s = owner.get();
            View v = host.get(), source = s == null ? null : s.view.get();
            if (v == null || source == null || !v.isAttachedToWindow()) return;
            ViewTreeObserver target = v.getViewTreeObserver();
            // Same-window scrolling is already handled once by Source. Only
            // cross-window hosts need an independent observer, not every card.
            if (target == source.getViewTreeObserver()) return;
            ViewTreeObserver old = observer.get();
            if (old == target && old.isAlive()) return;
            if (old != null && old.isAlive()) old.removeOnPreDrawListener(this);
            target.addOnPreDrawListener(this);
            observer = new WeakReference<>(target);
        }

        boolean moved(View view) {
            int[] location = new int[2], origin = new int[2];
            view.getLocationOnScreen(location);
            Source s = owner.get();
            View source = s == null ? null : s.view.get();
            if (source != null) source.getLocationOnScreen(origin);
            boolean moved = positioned && (x != location[0] || y != location[1] ||
                    sourceX != origin[0] || sourceY != origin[1] ||
                    width != view.getWidth() || height != view.getHeight());
            x = location[0];
            y = location[1];
            sourceX = origin[0];
            sourceY = origin[1];
            width = view.getWidth();
            height = view.getHeight();
            positioned = true;
            return moved;
        }

        @Override public boolean onPreDraw() {
            Source s = owner.get();
            View v = host.get();
            if (closed || s == null || s.closed || v == null) { close(); return true; }
            if (isCapturing() || !v.isAttachedToWindow()) return true;
            boolean geometry = moved(v);
            long records = s.records;
            boolean valid = s.valid;
            // A popup animation must not recapture the whole page each frame.
            // Only dirty/resized input, or an actual offset change, causes work.
            s.prepare(s.surfaceColor, false, true);
            if (geometry || records != s.records || valid != s.valid) v.invalidate();
            return true;
        }

        @Override public void onViewAttachedToWindow(View v) { observeOtherWindow(); }
        @Override public void onViewDetachedFromWindow(View v) { removeObserver(); }
        private void removeObserver() {
            ViewTreeObserver old = observer.get();
            if (old != null && old.isAlive()) old.removeOnPreDrawListener(this);
            observer.clear();
        }
        void close() {
            if (closed) return;
            closed = true;
            removeObserver();
            View v = host.get();
            if (v != null) v.removeOnAttachStateChangeListener(this);
        }
    }

    /** Loaded ONLY after SDK>=33 checks. No RenderNode class resolution on API 26. */
    private static final class Api33 {
        private static final class Record {
            final android.graphics.RenderNode node;
            final int width, height;
            Record(int w, int h) {
                width = w;
                height = h;
                node = new android.graphics.RenderNode("GlassRender.sharedBackdrop");
                node.setPosition(0, 0, w, h);
                node.setClipToBounds(true);
            }
        }

        static Object record(Object previous, View source, int color, Object base, int dx, int dy) {
            int w = source.getWidth(), h = source.getHeight();
            Record old = previous instanceof Record ? (Record) previous : null;
            Record next = old != null && old.width == w && old.height == h ? old : new Record(w, h);
            android.graphics.RecordingCanvas canvas = next.node.beginRecording(w, h);
            boolean complete = false;
            try {
                canvas.drawColor(color | 0xFF000000); // Opaque safety floor, never a synthetic gradient.
                if (base instanceof Record) {
                    int save = canvas.save();
                    canvas.translate(dx, dy);
                    canvas.drawRenderNode(((Record) base).node);
                    canvas.restoreToCount(save);
                }
                // View's normal display-list/snapshot recording supplies this
                // scroll translation before draw(); keep the source node's (0,0)
                // at its visible viewport, matching getLocationOnScreen().
                canvas.translate(-source.getScrollX(), -source.getScrollY());
                source.draw(canvas);
                complete = true;
            } finally {
                next.node.endRecording();
                if (!complete) next.node.discardDisplayList();
            }
            if (old != null && old != next) old.node.discardDisplayList();
            return next;
        }

        static void discard(Object data) {
            if (data instanceof Record) ((Record) data).node.discardDisplayList();
        }
    }

    /** Isolated dispatch: called by GlassDrawable.Api33Renderer, never by software/API26 paths. */
    static void replay(Sample sample, Canvas canvas) {
        if (Build.VERSION.SDK_INT >= 33) Replay33.draw(sample.data, canvas);
    }

    private static final class Replay33 {
        static void draw(Object data, Canvas canvas) {
            if (!(data instanceof Api33.Record)) throw new IllegalStateException("No backdrop display list");
            canvas.drawRenderNode(((Api33.Record) data).node);
        }
    }
}
