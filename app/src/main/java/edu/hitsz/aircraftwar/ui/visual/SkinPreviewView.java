package edu.hitsz.aircraftwar.ui.visual;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.Choreographer;
import android.view.View;

/**
 * 皮肤页顶部的「当前皮肤」展示位。
 * <p>
 * 机体在此轻轻上下浮动 + 随皮肤主题切换的呼吸光晕 + 旋转全息底座环 + 动态双引擎尾焰。
 * 换皮肤时触发一次缩放回弹（1.18 → 1.0）与光波扩散，视觉反馈鲜明。
 */
public class SkinPreviewView extends View implements Choreographer.FrameCallback {

    private final Paint bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint flamePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF ringRect = new RectF();
    private final float density;

    private Bitmap bitmap;
    private int accentColor = 0xFF3EC8FF;
    private Shader glowShader;

    private boolean running;
    private long lastFrameNanos;
    private float timeSec;
    private long popStartNanos;

    public SkinPreviewView(Context context) {
        this(context, null);
    }

    public SkinPreviewView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = context.getResources().getDisplayMetrics().density;
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(1.5f * density);
        ringPaint.setPathEffect(new DashPathEffect(new float[]{12f * density, 7f * density}, 0f));
    }

    public void setSkin(Bitmap skinBitmap) {
        setSkin(skinBitmap, accentColor);
    }

    public void setSkin(Bitmap skinBitmap, int themeAccent) {
        this.bitmap = skinBitmap;
        this.accentColor = themeAccent;
        rebuildShader(getWidth(), getHeight());
        popStartNanos = System.nanoTime();
        invalidate();
    }

    // ---------------- 帧循环 ----------------

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!running) {
            running = true;
            lastFrameNanos = 0L;
            Choreographer.getInstance().postFrameCallback(this);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        running = false;
        Choreographer.getInstance().removeFrameCallback(this);
        super.onDetachedFromWindow();
    }

    @Override
    public void doFrame(long nanos) {
        if (!running) {
            return;
        }
        if (lastFrameNanos == 0L) {
            lastFrameNanos = nanos;
        }
        timeSec += Math.min((nanos - lastFrameNanos) / 1_000_000_000f, 0.05f);
        lastFrameNanos = nanos;
        invalidate();
        Choreographer.getInstance().postFrameCallback(this);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        rebuildShader(w, h);
    }

    private void rebuildShader(int w, int h) {
        if (w <= 0 || h <= 0) {
            return;
        }
        int core = (accentColor & 0x00FFFFFF) | 0x44000000;
        glowShader = new RadialGradient(w / 2f, h * 0.50f, Math.max(w, h) * 0.44f,
                new int[]{core, 0x000B0F17}, new float[]{0f, 1f}, Shader.TileMode.CLAMP);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }

        float pulse = 0.85f + 0.15f * (float) Math.sin(timeSec * 2.4f);
        glowPaint.setShader(glowShader);
        glowPaint.setAlpha((int) (255 * pulse));
        canvas.drawRect(0f, 0f, w, h, glowPaint);
        glowPaint.setAlpha(255);
        glowPaint.setShader(null);

        float centerX = w / 2f;
        float centerY = h * 0.48f;

        // 旋转全息展示环
        float ringR = Math.min(w, h) * 0.40f;
        canvas.save();
        canvas.translate(centerX, centerY + 6f * density);
        canvas.scale(1f, 0.36f);
        canvas.rotate(timeSec * 28f);
        ringPaint.setColor(accentColor);
        ringPaint.setAlpha(110);
        ringRect.set(-ringR, -ringR, ringR, ringR);
        canvas.drawOval(ringRect, ringPaint);
        canvas.restore();

        // 切换皮肤时的脉冲扩散光圈
        float pop = 1f;
        if (popStartNanos > 0L) {
            float t = (System.nanoTime() - popStartNanos) / 1e9f;
            if (t < 0.38f) {
                float p = t / 0.38f;
                pop = 1f + 0.18f * (1f - p) * (1f - p);
                shadowPaint.setStyle(Paint.Style.STROKE);
                shadowPaint.setStrokeWidth(2f * density);
                shadowPaint.setColor(accentColor);
                shadowPaint.setAlpha((int) (170 * (1f - p)));
                canvas.drawCircle(centerX, centerY, ringR * (0.45f + 0.75f * p), shadowPaint);
                shadowPaint.setStyle(Paint.Style.FILL);
            } else {
                popStartNanos = 0L;
            }
        }

        if (bitmap == null || bitmap.isRecycled()) {
            return;
        }

        float target = h * 0.60f;
        float scale = Math.min(target / bitmap.getHeight(), (w * 0.55f) / bitmap.getWidth());

        float bob = (float) Math.sin(timeSec * 2.2) * 5.5f * density;
        float tilt = (float) Math.sin(timeSec * 1.45) * 2.8f;

        // 地面阴影
        float shadowScale = 1f - bob / (60f * density);
        shadowPaint.setColor(0x66000000);
        canvas.drawOval(centerX - bitmap.getWidth() * scale * 0.42f * shadowScale,
                centerY + bitmap.getHeight() * scale * 0.52f - 2f * density,
                centerX + bitmap.getWidth() * scale * 0.42f * shadowScale,
                centerY + bitmap.getHeight() * scale * 0.52f + 8f * density,
                shadowPaint);

        canvas.save();
        canvas.translate(centerX, centerY + bob);
        canvas.rotate(tilt);
        canvas.scale(scale * pop, scale * pop);

        // 动态双引擎尾焰
        float flicker = 0.78f + 0.22f * (float) Math.sin(timeSec * 32f);
        float bw = bitmap.getWidth();
        float bh = bitmap.getHeight();
        float flameLen = bh * 0.20f * flicker;
        flamePaint.setColor(accentColor);
        flamePaint.setAlpha(185);
        canvas.drawOval(-bw * 0.16f, bh * 0.38f, -bw * 0.04f, bh * 0.38f + flameLen, flamePaint);
        canvas.drawOval(bw * 0.04f, bh * 0.38f, bw * 0.16f, bh * 0.38f + flameLen, flamePaint);
        flamePaint.setColor(0xFFFFFFFF);
        flamePaint.setAlpha(210);
        canvas.drawOval(-bw * 0.13f, bh * 0.39f, -bw * 0.07f, bh * 0.39f + flameLen * 0.55f, flamePaint);
        canvas.drawOval(bw * 0.07f, bh * 0.39f, bw * 0.13f, bh * 0.39f + flameLen * 0.55f, flamePaint);

        canvas.drawBitmap(bitmap, -bw / 2f, -bh / 2f, bitmapPaint);
        canvas.restore();
    }
}
