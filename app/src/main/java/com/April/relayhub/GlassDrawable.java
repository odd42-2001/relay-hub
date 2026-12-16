package com.April.relayhub;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.util.Log;
import android.view.View;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Eta floating-card AGSL + an explicitly scoped, shared REAL background RenderNode.
 * The RenderEffect belongs to this drawable's own background node, never the View:
 * text, icons and RippleDrawable foregrounds remain outside the blur/effect chain.
 * Menu mode reuses this card shader with a stronger Gaussian blur; it is NOT an
 * implementation of Eta's separate menu shader/multiresolution blur pipeline.
 */
public class GlassDrawable extends Drawable {
    private static String shaderSource;
    private static boolean sourceFailed;
    private static long shaderCompiles, shaderErrors, hardwareSubmissions, captureSubmissions;
    private static long fallbackDraws, renderErrors;
    private static String lastFallback = "none", lastSourceType = "none";
    private static int lastWidth, lastHeight, lastOffsetX, lastOffsetY;
    private static int lastEffectWidth, lastEffectHeight;
    private static long lastSourceRecords;

    private final WeakReference<Context> context;
    private final float radiusDp, density;
    private final Paint surface = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint filterPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int tint, themeTint;
    private float globalAlpha = 1f, edgeAlpha = Float.NaN, blurDp = Float.NaN;
    private boolean useContent, menu, hardwareFailed, submitted;
    private long revision;
    private Hardware renderer;
    private ColorFilter colorFilter;
    private String ownFallback = "";

    public GlassDrawable(Context c, float radiusDp) {
        context = new WeakReference<>(c);
        this.radiusDp = Math.max(0f, finite(radiusDp, 0f));
        density = Math.max(0.1f, c.getResources().getDisplayMetrics().density);
    }

    /** Optional EXTRA material tint (SRC_OVER before the SDF shader); u_color stays transparent. */
    public GlassDrawable tint(int color) {
        if (tint != color) { tint = color; changed(); }
        return this;
    }

    public GlassDrawable themeTint(int color) {
        if (themeTint != color) { themeTint = color; changed(); }
        return this;
    }

    /** Absolute edge opacity; omitted = Eta vq1.d(dark,false): .6 dark / .2 light. */
    public GlassDrawable edgeAlpha(float alpha) {
        float next = clamp(alpha);
        if (Float.compare(edgeAlpha, next) != 0) { edgeAlpha = next; changed(); }
        return this;
    }

    public GlassDrawable alpha(float alpha) {
        float next = clamp(alpha);
        if (globalAlpha != next) { globalAlpha = next; changed(); }
        return this;
    }

    /** Dialog/popup surfaces sample the explicitly bound PAGE, cards sample scene. */
    public GlassDrawable contentBackdrop(boolean content) {
        if (useContent != content) { useContent = content; changed(); }
        return this;
    }

    public GlassDrawable menu(boolean enabled) {
        if (menu != enabled) { menu = enabled; changed(); }
        return this;
    }

    /** Floating-card default = 0; menu() default = 24dp, radius capped at 96px. */
    public GlassDrawable blurDp(float dp) {
        float next = Math.max(0f, Math.min(64f, finite(dp, 0f)));
        if (Float.compare(blurDp, next) != 0) { blurDp = next; changed(); }
        return this;
    }

    private void changed() { revision++; invalidateSelf(); }
    private static float finite(float value, float fallback) { return Float.isFinite(value) ? value : fallback; }
    private static float clamp(float value) { return Math.max(0f, Math.min(1f, finite(value, 0f))); }

    /**
     * Compatibility only: a real-source hardware drawRenderNode was submitted.
     * This is NOT GPU/pixel proof. diagnostics() explicitly labels that boundary.
     */
    public boolean isLive() { return submitted && !hardwareFailed; }

    @Override protected void onBoundsChange(Rect bounds) {
        super.onBoundsChange(bounds);
        revision++;
        submitted = false;
    }

    private View host() {
        Drawable.Callback callback = getCallback();
        for (int i = 0; callback != null && i < 32; i++) {
            if (callback instanceof View) return (View) callback;
            if (!(callback instanceof Drawable)) return null;
            Drawable.Callback next = ((Drawable) callback).getCallback();
            if (next == callback) return null;
            callback = next;
        }
        return null;
    }

    @Override public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        if (bounds.isEmpty()) return;
        int save = canvas.save();
        try {
            if (colorFilter != null) {
                filterPaint.setColorFilter(colorFilter);
                canvas.saveLayer(bounds.left, bounds.top, bounds.right, bounds.bottom, filterPaint);
            }
            drawSurface(canvas, bounds);
        } finally { canvas.restoreToCount(save); }
    }

    private void drawSurface(Canvas canvas, Rect bounds) {
        submitted = false;
        boolean capture = GlassBackdrop.isCapturing();
        if (Build.VERSION.SDK_INT < 33) { fallback(canvas, bounds, "api<33"); return; }
        if (!canvas.isHardwareAccelerated()) { fallback(canvas, bounds, "software_canvas"); return; }
        if (capture && useContent) { fallback(canvas, bounds, "content_recursion_prevented"); return; }
        if (hardwareFailed) { fallback(canvas, bounds, "hardware_disabled_after_error"); return; }
        View host = host();
        Context c = host == null ? context.get() : host.getContext();
        GlassBackdrop.Sample sample = GlassBackdrop.acquire(c, host, useContent, bounds, baseColor());
        if (sample == null) {
            fallback(canvas, bounds, GlassBackdrop.missingReason(c, host, useContent));
            return;
        }
        try {
            if (renderer == null) {
                String source = source(c);
                if (source == null) { fallback(canvas, bounds, "shader_asset_unavailable"); return; }
                // All references to RuntimeShader/RenderEffect/RenderNode live in
                // this SDK-gated implementation class, not API26-visible fields.
                renderer = new Api33Renderer(source);
            }
            renderer.draw(this, canvas, bounds, sample);
            submitted = true;
            sample.source.submissions++;
            synchronized (GlassDrawable.class) {
                if (capture) captureSubmissions++;
                else hardwareSubmissions++;
                lastSourceType = sample.source.content ? "content" : "scene";
                lastWidth = sample.source.width;
                lastHeight = sample.source.height;
                lastOffsetX = sample.offsetX;
                lastOffsetY = sample.offsetY;
                lastSourceRecords = sample.source.records;
                lastFallback = sample.note.isEmpty() ? "none" : sample.note;
                if (!capture && GlassBackdrop.milestone(hardwareSubmissions))
                    GlassBackdrop.log("RenderNode draw submissions=" + hardwareSubmissions +
                            " source=" + lastSourceType + " size=" + lastWidth + "x" + lastHeight +
                            " offset=" + lastOffsetX + "," + lastOffsetY +
                            " records=" + lastSourceRecords + " (submitted, NOT GPU-verified)");
            }
            ownFallback = "";
        } catch (Throwable error) {
            hardwareFailed = true;
            synchronized (GlassDrawable.class) { renderErrors++; }
            GlassBackdrop.error("background RenderEffect", error);
            fallback(canvas, bounds, "effect_" + error.getClass().getSimpleName());
        }
    }

    private static synchronized String source(Context c) {
        if (shaderSource != null || sourceFailed) return shaderSource;
        if (c == null) return null;
        try (InputStream input = c.getAssets().open("shaders/coui_glass_card.agsl")) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream(24576);
            byte[] buffer = new byte[4096];
            int n;
            while ((n = input.read(buffer)) != -1) {
                if (bytes.size() + n > 131072) throw new IllegalStateException("Shader asset too large");
                bytes.write(buffer, 0, n);
            }
            shaderSource = new String(bytes.toByteArray(), StandardCharsets.UTF_8)
                    .replaceAll("(?m)^\\s*#version[^\\r\\n]*(?:\\r?\\n|$)", "");
        } catch (Throwable error) {
            sourceFailed = true;
            shaderErrors++;
            GlassBackdrop.error("shader asset", error);
        }
        return shaderSource;
    }

    private static String sha256(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(digest.length * 2);
            for (byte value : digest) out.append(String.format(java.util.Locale.ROOT, "%02x", value & 255));
            return out.toString();
        } catch (NoSuchAlgorithmException impossible) {
            return "unavailable";
        }
    }

    private int baseColor() { return U.dark ? 0xFF262626 : 0xFFF5F5F5; }

    private void fallback(Canvas canvas, Rect bounds, String reason) {
        synchronized (GlassDrawable.class) { fallbackDraws++; lastFallback = reason; }
        if (!reason.equals(ownFallback)) {
            GlassBackdrop.log("fallback " + reason + "; opaque safety surface");
            ownFallback = reason;
        }
        // Missing/unsupported sources never turn a whole surface transparent.
        // No per-card bitmap, invented gradient or fake sampling is used here.
        int color = over(baseColor(), tint);
        float radius = Math.min(radiusDp * density, Math.min(bounds.width(), bounds.height()) * .5f);
        surface.setStyle(Paint.Style.FILL);
        surface.setColor(color);
        surface.setAlpha(Math.round(globalAlpha * 255f));
        canvas.drawRoundRect(bounds.left, bounds.top, bounds.right, bounds.bottom, radius, radius, surface);
        surface.setStyle(Paint.Style.STROKE);
        float stroke = Math.max(1f, density * .65f);
        surface.setStrokeWidth(stroke);
        surface.setColor(U.dark ? 0xFFFFFFFF : 0xFF666666);
        float e = Float.isNaN(edgeAlpha) ? (U.dark ? .6f : .2f) : edgeAlpha;
        surface.setAlpha(Math.round(255f * globalAlpha * e * .3f));
        float inset = stroke * .5f;
        canvas.drawRoundRect(bounds.left + inset, bounds.top + inset, bounds.right - inset,
                bounds.bottom - inset, Math.max(0, radius - inset), Math.max(0, radius - inset), surface);
        surface.setStyle(Paint.Style.FILL);
    }

    private static int over(int opaqueBase, int color) {
        int a = color >>> 24, ia = 255 - a;
        int r = (((color >>> 16) & 255) * a + ((opaqueBase >>> 16) & 255) * ia + 127) / 255;
        int g = (((color >>> 8) & 255) * a + ((opaqueBase >>> 8) & 255) * ia + 127) / 255;
        int b = ((color & 255) * a + (opaqueBase & 255) * ia + 127) / 255;
        return 0xFF000000 | r << 16 | g << 8 | b;
    }

    @Override public void setAlpha(int alpha) { alpha(Math.max(0, Math.min(255, alpha)) / 255f); }
    @Override public int getAlpha() { return Math.round(globalAlpha * 255f); }
    @Override public void setColorFilter(ColorFilter filter) { colorFilter = filter; invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    @Override public boolean isStateful() { return false; }
    @Override public void getOutline(Outline outline) {
        Rect b = getBounds();
        outline.setRoundRect(b, Math.min(radiusDp * density, Math.min(b.width(), b.height()) * .5f));
        outline.setAlpha(globalAlpha);
    }

    /** Only non-sensitive geometry/counters; no view text, URLs, site IDs or tokens. */
    public static synchronized JSONObject diagnostics() {
        JSONObject out = new JSONObject();
        try {
            out.put("api", Build.VERSION.SDK_INT).put("hardwareSupported", Build.VERSION.SDK_INT >= 33)
                    .put("status", hardwareSubmissions > 0 ? "submitted_not_gpu_verified" : "no_hardware_submission")
                    .put("gpuVerified", false).put("frameMeaning", "background_draw_submissions_not_vsync")
                    .put("shaderCompiles", shaderCompiles).put("shaderErrors", shaderErrors)
                    .put("frames", hardwareSubmissions).put("renderNodeDraws", hardwareSubmissions)
                    .put("captureDraws", captureSubmissions).put("fallbacks", fallbackDraws)
                    .put("errors", renderErrors).put("lastFallback", lastFallback)
                    .put("sourceType", lastSourceType).put("width", lastWidth).put("height", lastHeight)
                    .put("offsetX", lastOffsetX).put("offsetY", lastOffsetY)
                    .put("effectWidth", lastEffectWidth).put("effectHeight", lastEffectHeight)
                    .put("records", lastSourceRecords).put("backdrop", GlassBackdrop.diagnostics());
        } catch (Exception ignored) { }
        return out;
    }

    private interface Hardware {
        void draw(GlassDrawable owner, Canvas canvas, Rect bounds, GlassBackdrop.Sample sample);
    }

    /**
     * Pure arithmetic transcription of ok1.i + kt4.D/V. Kept separate so the
     * contract can be exercised in a host JVM without Android shader execution.
     * Ordinary rounded rectangles ALWAYS use weight=2, including both glow shapes.
     */
    static final class Parameters {
        final float[] common, shape, edge, shadow, shadowShape;
        Parameters(int width, int height, int pad, float radius, float density,
                   float edgeAlpha, float innerGlowAlpha, float innerGlowScale) {
            float hw = width * .5f, hh = height * .5f;
            int ew = width + 2 * pad, eh = height + 2 * pad;
            radius = Math.min(Math.max(radius, 0f), Math.min(hw, hh));
            common = new float[]{ew * .5f, eh * .5f, pad + hw, pad + hh,
                    hw, hh, radius, 2f, 1f, 1f, eh, 0f};
            shape = shape(hw, hh, 2f, radius);
            // vq1.d(dark,false): strokeType=2, edgeWidthDp=1.9, G=1.
            float lineWidth = 1.9f * density;
            float length = Math.max((hw + hh) * 2f, 1f);
            float phase = ((hw / length) * .5f + .5f) % 1f;
            float[] near = distribution(width, height, .06f, .4f, 160f, 160f);
            float[] far = distribution(width, height, .01f, .28f, 160f, 160f);
            edge = new float[]{1f, 1f, 1f, .25f * lineWidth, lineWidth,
                    .25f * lineWidth, .75f * lineWidth, .7f * edgeAlpha, edgeAlpha,
                    0f, 0f, 0f, 0f, 0f, 3f, .8f, length, phase,
                    Math.min(phase, 1f - phase) * length * 2f, phase > .5f ? -1f : 1f,
                    near[1] * length, near[0] * length, far[1] * length, far[0] * length,
                    -hh, hw, 2f * length, lineWidth};
            float glowDistance = 140f * innerGlowScale;
            float fadeOut = 20f * innerGlowScale;
            float sx = 64f / Math.max(width, 1f) + 1f;
            float sy = 56f / Math.max(height, 1f) + 1f;
            float expandedW = hw * sx, expandedH = hh * sy;
            float outerRadius = Math.min(Math.max(glowDistance * 1.2f, radius), Math.min(expandedW, expandedH));
            float innerRadius = Math.min(Math.max(radius, fadeOut * 1.2f), Math.min(hw, hh));
            shadow = new float[]{1f, 1f, 1f, .4f * innerGlowAlpha, 0f, 0f,
                    glowDistance, 0f, 20f, sx, sy, 4f, .9f, fadeOut, 4f, .7f,
                    expandedW, expandedH, outerRadius, Math.min(hw, hh), innerRadius,
                    Math.min(outerRadius, Math.min(hw, hh)), Math.abs(innerRadius - radius) < 1e-6f ? 1f : 0f,
                    Math.min(innerRadius, Math.min(hw, hh)), expandedW - outerRadius,
                    expandedH - outerRadius, hw - innerRadius, hh - innerRadius};
            shadowShape = new float[24];
            System.arraycopy(shape(expandedW, expandedH, 2f, outerRadius), 0, shadowShape, 0, 12);
            System.arraycopy(shape(hw, hh, 2f, innerRadius), 0, shadowShape, 12, 12);
        }

        static float[] shape(float halfW, float halfH, float weight, float radius) {
            float min = Math.min(halfW, halfH), max = Math.max(halfW, halfH), scale = min / 80f;
            return new float[]{halfW, halfH, weight, radius, halfW < halfH ? 1f : 0f,
                    max, min, Math.max(max - min, 0f), 26.6f * scale,
                    70f * scale, 60f * scale, Math.max(70f * scale, 4f)};
        }

        /** kt4.V returns Pair(start,end); ok1 puts END then START into smoothstep. */
        static float[] distribution(float width, float height, float a, float b, float x, float y) {
            float length = (Math.max(height, 1f) + Math.max(width, 1f)) * 2f;
            float nominal = (y + x) * 2f, sum = a + b, band = nominal * sum;
            float start, span;
            if (band <= x) {
                float available = (Math.max(width, 1f) + band - x) / length;
                start = a * available / sum;
                span = b * available / sum;
            } else {
                float trailing = b * nominal;
                start = (Math.max(width, 1f) + band - x - trailing) / length;
                span = trailing / length;
            }
            return new float[]{start, start + span};
        }
    }

    /** API33 class island: never instantiated or referenced on the API26 draw path. */
    private static final class Api33Renderer implements Hardware {
        private final android.graphics.RuntimeShader shader;
        private final android.graphics.RenderNode node;
        private long revision = Long.MIN_VALUE, sourceGeneration = Long.MIN_VALUE;
        private int width, height, offsetX, offsetY, padding;
        private boolean dark;
        private Object sourceData;

        Api33Renderer(String source) {
            try {
                shader = new android.graphics.RuntimeShader(source);
                node = new android.graphics.RenderNode("GlassRender.cardBackground");
                node.setClipToBounds(true);
                synchronized (GlassDrawable.class) {
                    shaderCompiles++;
                    if (GlassBackdrop.milestone(shaderCompiles))
                        GlassBackdrop.log("card shader compiled count=" + shaderCompiles +
                                "; waiting for real-source RenderNode submission");
                }
            } catch (Throwable error) {
                synchronized (GlassDrawable.class) { shaderErrors++; }
                // AGSL compiler diagnostics are shader-only (no view/page data).
                // Keep the full message and stack: the old class-only log hid the
                // actual line/column and made every compile failure look alike.
                String detail = error.getMessage();
                if (detail == null) detail = "<no message>";
                Log.e("GlassRender", "card AGSL RuntimeShader compile failed: " +
                        error.getClass().getName() + ": " + detail +
                        "; sourceChars=" + source.length() +
                        "; sourceSha256=" + sha256(source) +
                        "; hasMain=" + source.contains("half4 main("), error);
                throw error;
            }
        }

        @Override public void draw(GlassDrawable g, Canvas canvas, Rect bounds, GlassBackdrop.Sample sample) {
            int w = bounds.width(), h = bounds.height();
            boolean config = revision != g.revision || width != w || height != h || dark != U.dark;
            if (config) {
                width = w;
                height = h;
                dark = U.dark;
                float blur = Math.min(96f, (Float.isNaN(g.blurDp) ? (g.menu ? 24f : 0f) : g.blurDp) * g.density);
                // Real neighboring source pixels surround a blurred card. Clip to
                // the card only in the OUTER SDF effect, not before the blur.
                padding = (int) Math.ceil(blur * 2f);
                int ew = w + 2 * padding, eh = h + 2 * padding;
                node.setPosition(0, 0, ew, eh);
                float edge = Float.isNaN(g.edgeAlpha) ? (dark ? .6f : .2f) : g.edgeAlpha;
                Parameters p = new Parameters(w, h, padding, g.radiusDp * g.density,
                        g.density, edge, dark ? .1f : .15f, 1f);
                shader.setFloatUniform("u_size", (float) ew, (float) eh);
                shader.setFloatUniform("u_alpha", g.globalAlpha);
                shader.setFloatUniform("uUseMenuLightEdge", g.menu ? 1f : 0f);
                shader.setFloatUniform("u_commonArray", p.common);
                shader.setFloatUniform("u_baseShapeCtxArray", p.shape);
                shader.setFloatUniform("u_edgeArray", p.edge);
                shader.setFloatUniform("u_shadowArray", p.shadow);
                shader.setFloatUniform("u_shadowShapeCtxArray", p.shadowShape);
                shader.setColorUniform("u_color", 0x00000000);
                shader.setColorUniform("u_themeTint", g.themeTint);
                android.graphics.RenderEffect material = blur > 0f ?
                        android.graphics.RenderEffect.createBlurEffect(blur, blur, android.graphics.Shader.TileMode.MIRROR) :
                        android.graphics.RenderEffect.createOffsetEffect(0f, 0f);
                material = android.graphics.RenderEffect.createColorFilterEffect(
                        new android.graphics.BlendModeColorFilter(dark ? 0xCC262626 : 0x66333333,
                                dark ? android.graphics.BlendMode.SRC_OVER : android.graphics.BlendMode.COLOR_DODGE), material);
                material = android.graphics.RenderEffect.createColorFilterEffect(
                        new android.graphics.BlendModeColorFilter(dark ? 0xB37F7F7F : 0x99F5F5F5,
                                dark ? android.graphics.BlendMode.OVERLAY : android.graphics.BlendMode.LUMINOSITY), material);
                if ((g.tint >>> 24) != 0)
                    material = android.graphics.RenderEffect.createColorFilterEffect(
                            new android.graphics.BlendModeColorFilter(g.tint, android.graphics.BlendMode.SRC_OVER), material);
                android.graphics.RenderEffect card = android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "u_originShader");
                node.setRenderEffect(android.graphics.RenderEffect.createChainEffect(card, material));
                revision = g.revision;
            }
            if (config || sourceData != sample.data || sourceGeneration != sample.source.generation ||
                    offsetX != sample.offsetX || offsetY != sample.offsetY || !node.hasDisplayList()) {
                android.graphics.RecordingCanvas recording = node.beginRecording(w + 2 * padding, h + 2 * padding);
                boolean complete = false;
                try {
                    recording.drawColor(g.baseColor());
                    recording.translate(sample.offsetX + padding, sample.offsetY + padding);
                    GlassBackdrop.replay(sample, recording);
                    complete = true;
                } finally {
                    node.endRecording();
                    if (!complete) node.discardDisplayList();
                }
                sourceData = sample.data;
                sourceGeneration = sample.source.generation;
                offsetX = sample.offsetX;
                offsetY = sample.offsetY;
            }
            int save = canvas.save();
            try {
                canvas.clipRect(bounds);
                canvas.translate(bounds.left - padding, bounds.top - padding);
                canvas.drawRenderNode(node);
            } finally { canvas.restoreToCount(save); }
            synchronized (GlassDrawable.class) {
                lastEffectWidth = w + 2 * padding;
                lastEffectHeight = h + 2 * padding;
            }
        }
    }
}
