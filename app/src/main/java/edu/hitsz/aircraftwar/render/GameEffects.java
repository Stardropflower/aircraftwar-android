package edu.hitsz.aircraftwar.render;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;

import java.util.Random;

import edu.hitsz.aircraftwar.core.world.PlayField;

/**
 * 局内战斗视觉特效管理器（对象池实现，零每帧堆分配）。
 * <p>
 * 包含：
 * <ul>
 *   <li>敌机击毁 / Boss 击破 / 拾取道具时的粒子迸发与扩散冲击波；</li>
 *   <li>飘字提示（+10 / +300 / 火力强化 / 冰冻等）；</li>
 *   <li>受击红边闪烁、炸弹全屏白金闪光与镜头微震；</li>
 *   <li>Boss 来袭警示横幅；</li>
 *   <li>冰冻状态下的屏幕边缘冰霜与飘雪粒子。</li>
 * </ul>
 */
public class GameEffects {

    private static final int MAX_PARTICLES = 160;
    private static final int MAX_RINGS = 24;
    private static final int MAX_POPUPS = 24;
    private static final int SNOW_COUNT = 26;

    private static class Particle {
        boolean active;
        float x, y;
        float vx, vy;
        float life, maxLife;
        float radius;
        int color;
    }

    private static class Ring {
        boolean active;
        float x, y;
        float startR, endR;
        float life, maxLife;
        float strokeWidth;
        int color;
    }

    private static class Popup {
        boolean active;
        String text;
        float x, y;
        float life, maxLife;
        float textSize;
        int color;
    }

    private final Particle[] particles = new Particle[MAX_PARTICLES];
    private final Ring[] rings = new Ring[MAX_RINGS];
    private final Popup[] popups = new Popup[MAX_POPUPS];
    private final Random random = new Random();

    private final float[] snowX = new float[SNOW_COUNT];
    private final float[] snowY = new float[SNOW_COUNT];
    private final float[] snowSpeed = new float[SNOW_COUNT];
    private final float[] snowRadius = new float[SNOW_COUNT];
    private boolean snowInit = false;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF tmpRect = new RectF();

    private float shakeTime = 0f;
    private float shakeDuration = 0.01f;
    private float shakeIntensity = 0f;
    private float shakeOffsetX = 0f;
    private float shakeOffsetY = 0f;

    private float hurtFlash = 0f;
    private float bombFlash = 0f;
    private float bossBannerTime = 0f;
    private static final float BOSS_BANNER_DURATION = 2.3f;

    public GameEffects() {
        for (int i = 0; i < MAX_PARTICLES; i++) {
            particles[i] = new Particle();
        }
        for (int i = 0; i < MAX_RINGS; i++) {
            rings[i] = new Ring();
        }
        for (int i = 0; i < MAX_POPUPS; i++) {
            popups[i] = new Popup();
        }
        strokePaint.setStyle(Paint.Style.STROKE);
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    // ---------------- 外部事件入口（线程安全） ----------------

    public synchronized void onEnemyKilled(float x, float y, int score, boolean isBoss) {
        if (isBoss) {
            spawnBurst(x, y, 42, 70f, 260f, 3.5f, 7.5f, 0.55f, 0.95f,
                    new int[]{0xFFFFD166, 0xFFFF7A45, 0xFF3EC8FF, 0xFFFFFFFF});
            spawnRing(x, y, 16f, 165f, 0.52f, 4.5f, 0xFFFFD166);
            spawnRing(x, y, 10f, 115f, 0.38f, 3.0f, 0xFF3EC8FF);
            spawnPopup("+" + score + " BOSS击破!", x, y - 16f, 18f, 1.15f, 0xFFFFD166);
            triggerShake(9.5f, 0.36f);
            bombFlash = Math.max(bombFlash, 0.45f);
        } else {
            boolean elite = score >= 20;
            int count = elite ? 18 : 11;
            int[] palette = elite
                    ? new int[]{0xFFFFB020, 0xFFFF6B4A, 0xFF3EC8FF, 0xFFFFFFFF}
                    : new int[]{0xFFFF9E44, 0xFFFFD166, 0xFFFF5C6C};
            spawnBurst(x, y, count, 45f, elite ? 175f : 130f, 2.2f, elite ? 5.2f : 4.0f,
                    0.28f, elite ? 0.55f : 0.42f, palette);
            spawnRing(x, y, 6f, elite ? 56f : 36f, elite ? 0.30f : 0.22f, elite ? 2.6f : 1.8f,
                    elite ? 0xFFFFB020 : 0xFFFF8844);
            spawnPopup("+" + score, x, y - 8f, elite ? 15f : 13f, 0.72f,
                    elite ? 0xFFFFD166 : 0xFFE9EEF7);
            if (elite) {
                triggerShake(3.2f, 0.14f);
            }
        }
    }

    public synchronized void onHeroDamaged(float x, float y, int damage) {
        hurtFlash = 0.85f;
        triggerShake(6.5f, 0.24f);
        spawnBurst(x, y, 14, 55f, 160f, 2.5f, 4.8f, 0.24f, 0.44f,
                new int[]{0xFFFF5C6C, 0xFFFFB020, 0xFFFFFFFF});
        if (damage > 0) {
            spawnPopup("-" + damage, x, y - 24f, 15f, 0.72f, 0xFFFF5C6C);
        }
    }

    public synchronized void onItemPicked(float x, float y, String label, int color) {
        spawnBurst(x, y, 12, 35f, 115f, 2.0f, 4.2f, 0.26f, 0.48f,
                new int[]{color, 0xFFFFFFFF});
        spawnRing(x, y, 6f, 44f, 0.26f, 2.0f, color);
        if (label != null && !label.isEmpty()) {
            spawnPopup(label, x, y - 14f, 13.5f, 0.85f, color);
        }
    }

    public synchronized void onBombDetonated() {
        float cx = PlayField.width() / 2f;
        float cy = PlayField.height() * 0.48f;
        bombFlash = 0.75f;
        triggerShake(11f, 0.38f);
        spawnRing(cx, cy, 18f, PlayField.width() * 0.95f, 0.55f, 6f, 0xFFFFB020);
        spawnRing(cx, cy, 10f, PlayField.width() * 0.65f, 0.40f, 3.5f, 0xFFFFFFFF);
        spawnBurst(cx, cy, 36, 90f, 320f, 3f, 6.5f, 0.40f, 0.78f,
                new int[]{0xFFFFD166, 0xFFFF6B4A, 0xFFFFFFFF});
        spawnPopup("全屏清场!", cx, cy - 20f, 20f, 0.95f, 0xFFFFD166);
    }

    public synchronized void onFreezeActivated() {
        float cx = PlayField.width() / 2f;
        float cy = PlayField.height() * 0.48f;
        spawnRing(cx, cy, 16f, PlayField.width() * 0.85f, 0.50f, 4.5f, 0xFF7CE8FF);
        spawnPopup("全屏冰冻!", cx, cy - 20f, 19f, 0.95f, 0xFF7CE8FF);
    }

    public synchronized void onBossSpawned() {
        bossBannerTime = BOSS_BANNER_DURATION;
        triggerShake(4.5f, 0.30f);
    }

    // ---------------- 帧推进 ----------------

    public synchronized void update(float dt, boolean frozen) {
        if (dt <= 0f) {
            return;
        }
        if (shakeTime > 0f) {
            shakeTime = Math.max(0f, shakeTime - dt);
            float ratio = shakeTime / shakeDuration;
            float amp = shakeIntensity * ratio;
            shakeOffsetX = (random.nextFloat() * 2f - 1f) * amp;
            shakeOffsetY = (random.nextFloat() * 2f - 1f) * amp;
        } else {
            shakeOffsetX = 0f;
            shakeOffsetY = 0f;
        }

        if (hurtFlash > 0f) {
            hurtFlash = Math.max(0f, hurtFlash - dt * 2.4f);
        }
        if (bombFlash > 0f) {
            bombFlash = Math.max(0f, bombFlash - dt * 2.1f);
        }
        if (bossBannerTime > 0f) {
            bossBannerTime = Math.max(0f, bossBannerTime - dt);
        }

        for (Particle p : particles) {
            if (!p.active) {
                continue;
            }
            p.life += dt;
            if (p.life >= p.maxLife) {
                p.active = false;
                continue;
            }
            p.x += p.vx * dt;
            p.y += p.vy * dt;
            float drag = Math.max(0f, 1f - 2.6f * dt);
            p.vx *= drag;
            p.vy *= drag;
        }

        for (Ring r : rings) {
            if (!r.active) {
                continue;
            }
            r.life += dt;
            if (r.life >= r.maxLife) {
                r.active = false;
            }
        }

        for (Popup pop : popups) {
            if (!pop.active) {
                continue;
            }
            pop.life += dt;
            if (pop.life >= pop.maxLife) {
                pop.active = false;
                continue;
            }
            pop.y -= 36f * dt;
        }

        if (frozen) {
            ensureSnowInit();
            float w = PlayField.width();
            float h = PlayField.height();
            for (int i = 0; i < SNOW_COUNT; i++) {
                snowY[i] += snowSpeed[i] * dt;
                snowX[i] += (float) Math.sin(snowY[i] * 0.03f + i) * 14f * dt;
                if (snowY[i] > h + 8f) {
                    snowY[i] = -8f;
                    snowX[i] = random.nextFloat() * w;
                }
            }
        }
    }

    public float getShakeOffsetX() {
        return shakeOffsetX;
    }

    public float getShakeOffsetY() {
        return shakeOffsetY;
    }

    // ---------------- 绘制 ----------------

    /** 战场层特效：粒子、冲击波、飘字 */
    public synchronized void drawWorldEffects(Canvas canvas) {
        for (Ring r : rings) {
            if (!r.active) {
                continue;
            }
            float t = r.life / r.maxLife;
            float ease = 1f - (1f - t) * (1f - t);
            float radius = r.startR + (r.endR - r.startR) * ease;
            int alpha = (int) (220 * (1f - t));
            strokePaint.setColor(r.color);
            strokePaint.setAlpha(alpha);
            strokePaint.setStrokeWidth(r.strokeWidth * (1f - 0.5f * t));
            canvas.drawCircle(r.x, r.y, radius, strokePaint);
        }

        for (Particle p : particles) {
            if (!p.active) {
                continue;
            }
            float t = p.life / p.maxLife;
            int alpha = (int) (245 * (1f - t));
            float radius = p.radius * (1f - 0.55f * t);
            fillPaint.setColor(p.color);
            fillPaint.setAlpha(alpha);
            canvas.drawCircle(p.x, p.y, radius, fillPaint);
        }

        for (Popup pop : popups) {
            if (!pop.active) {
                continue;
            }
            float t = pop.life / pop.maxLife;
            float alphaFactor = t < 0.15f ? (t / 0.15f) : (1f - (t - 0.15f) / 0.85f);
            int alpha = Math.max(0, Math.min(255, (int) (255 * alphaFactor)));
            textPaint.setTextSize(pop.textSize);
            // 轻微黑描边阴影，确保在浅色沙漠背景上也清晰锐利
            textPaint.setColor(0xAA05080D);
            textPaint.setAlpha((int) (alpha * 0.75f));
            canvas.drawText(pop.text, pop.x + 1.2f, pop.y + 1.2f, textPaint);
            textPaint.setColor(pop.color);
            textPaint.setAlpha(alpha);
            canvas.drawText(pop.text, pop.x, pop.y, textPaint);
        }
    }

    /** 屏幕级氛围层：冰冻飘雪与霜边、受击红边、炸弹闪光、Boss 警示横幅 */
    public synchronized void drawScreenEffects(Canvas canvas, int freezeRemainingFrames) {
        float w = PlayField.width();
        float h = PlayField.height();

        // 1. 冰冻氛围
        if (freezeRemainingFrames > 0) {
            float fade = Math.min(1f, freezeRemainingFrames / 25f);
            fillPaint.setColor(0xFF7CE8FF);
            fillPaint.setAlpha((int) (22 * fade));
            canvas.drawRect(0, 0, w, h, fillPaint);

            strokePaint.setColor(0xFF7CE8FF);
            strokePaint.setStrokeWidth(10f);
            strokePaint.setAlpha((int) (90 * fade));
            canvas.drawRect(5f, 5f, w - 5f, h - 5f, strokePaint);

            ensureSnowInit();
            fillPaint.setColor(0xFFE6FAFF);
            for (int i = 0; i < SNOW_COUNT; i++) {
                fillPaint.setAlpha((int) (165 * fade));
                canvas.drawCircle(snowX[i], snowY[i], snowRadius[i], fillPaint);
            }
        }

        // 2. 炸弹白金闪光
        if (bombFlash > 0f) {
            fillPaint.setColor(0xFFFFE4A8);
            fillPaint.setAlpha((int) (135 * bombFlash));
            canvas.drawRect(0, 0, w, h, fillPaint);
        }

        // 3. 受击红边警示
        if (hurtFlash > 0f) {
            int alpha = (int) (165 * hurtFlash);
            strokePaint.setColor(0xFFFF3850);
            strokePaint.setStrokeWidth(18f);
            strokePaint.setAlpha(alpha);
            canvas.drawRect(9f, 9f, w - 9f, h - 9f, strokePaint);

            fillPaint.setColor(0xFFFF3850);
            fillPaint.setAlpha((int) (36 * hurtFlash));
            canvas.drawRect(0, 0, w, h, fillPaint);
        }

        // 4. Boss 来袭警示横幅
        if (bossBannerTime > 0f) {
            drawBossWarningBanner(canvas, w, h);
        }
    }

    private void drawBossWarningBanner(Canvas canvas, float w, float h) {
        float elapsed = BOSS_BANNER_DURATION - bossBannerTime;
        float alpha;
        if (elapsed < 0.25f) {
            alpha = elapsed / 0.25f;
        } else if (bossBannerTime < 0.35f) {
            alpha = bossBannerTime / 0.35f;
        } else {
            alpha = 0.72f + 0.28f * (float) Math.sin(elapsed * 14f);
        }
        alpha = Math.max(0f, Math.min(1f, alpha));

        float bannerH = 56f;
        float top = h * 0.26f;
        tmpRect.set(0, top, w, top + bannerH);

        fillPaint.setShader(new LinearGradient(
                0, top, w, top,
                new int[]{0x00FF3B55, 0xCC991529, 0xDDCC1E36, 0xCC991529, 0x00FF3B55},
                new float[]{0f, 0.18f, 0.5f, 0.82f, 1f},
                Shader.TileMode.CLAMP));
        fillPaint.setAlpha((int) (255 * alpha));
        canvas.drawRect(tmpRect, fillPaint);
        fillPaint.setShader(null);
        fillPaint.setAlpha(255);

        strokePaint.setColor(0xFFFFB020);
        strokePaint.setStrokeWidth(1.8f);
        strokePaint.setAlpha((int) (220 * alpha));
        canvas.drawLine(0, top, w, top, strokePaint);
        canvas.drawLine(0, top + bannerH, w, top + bannerH, strokePaint);

        textPaint.setTextSize(19f);
        textPaint.setColor(0xFFFFE8A3);
        textPaint.setAlpha((int) (255 * alpha));
        canvas.drawText("⚠  WARNING · BOSS 来袭  ⚠", w / 2f, top + 27f, textPaint);

        textPaint.setTextSize(10.5f);
        textPaint.setColor(0xFFFFB4BE);
        textPaint.setAlpha((int) (220 * alpha));
        canvas.drawText("HIGH THREAT TARGET DETECTED", w / 2f, top + 45f, textPaint);
    }

    // ---------------- 内部池分配 ----------------

    private void triggerShake(float intensity, float duration) {
        if (intensity >= shakeIntensity || shakeTime <= 0f) {
            shakeIntensity = intensity;
            shakeDuration = Math.max(0.05f, duration);
            shakeTime = shakeDuration;
        }
    }

    private void spawnBurst(float x, float y, int count, float minSpeed, float maxSpeed,
                            float minR, float maxR, float minLife, float maxLife, int[] palette) {
        int spawned = 0;
        for (Particle p : particles) {
            if (p.active) {
                continue;
            }
            double angle = random.nextDouble() * Math.PI * 2.0;
            float speed = minSpeed + random.nextFloat() * (maxSpeed - minSpeed);
            p.active = true;
            p.x = x;
            p.y = y;
            p.vx = (float) Math.cos(angle) * speed;
            p.vy = (float) Math.sin(angle) * speed;
            p.radius = minR + random.nextFloat() * (maxR - minR);
            p.life = 0f;
            p.maxLife = minLife + random.nextFloat() * (maxLife - minLife);
            p.color = palette[random.nextInt(palette.length)];
            if (++spawned >= count) {
                break;
            }
        }
    }

    private void spawnRing(float x, float y, float startR, float endR,
                           float maxLife, float strokeWidth, int color) {
        for (Ring r : rings) {
            if (!r.active) {
                r.active = true;
                r.x = x;
                r.y = y;
                r.startR = startR;
                r.endR = endR;
                r.life = 0f;
                r.maxLife = maxLife;
                r.strokeWidth = strokeWidth;
                r.color = color;
                return;
            }
        }
    }

    private void spawnPopup(String text, float x, float y, float size, float maxLife, int color) {
        for (Popup pop : popups) {
            if (!pop.active) {
                pop.active = true;
                pop.text = text;
                pop.x = Math.max(46f, Math.min(PlayField.width() - 46f, x));
                pop.y = y;
                pop.life = 0f;
                pop.maxLife = maxLife;
                pop.textSize = size;
                pop.color = color;
                return;
            }
        }
    }

    private void ensureSnowInit() {
        if (snowInit) {
            return;
        }
        snowInit = true;
        float w = PlayField.width();
        float h = PlayField.height();
        for (int i = 0; i < SNOW_COUNT; i++) {
            snowX[i] = random.nextFloat() * w;
            snowY[i] = random.nextFloat() * h;
            snowSpeed[i] = 45f + random.nextFloat() * 70f;
            snowRadius[i] = 1.6f + random.nextFloat() * 2.4f;
        }
    }
}
