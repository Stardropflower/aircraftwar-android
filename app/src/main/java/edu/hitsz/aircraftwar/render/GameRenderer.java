package edu.hitsz.aircraftwar.render;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;

import edu.hitsz.aircraftwar.core.GameWorld;
import edu.hitsz.aircraftwar.core.aircraft.AbstractAircraft;
import edu.hitsz.aircraftwar.core.aircraft.HeroAircraft;
import edu.hitsz.aircraftwar.core.aircraft.enemy.BossEnemy;
import edu.hitsz.aircraftwar.core.basic.AbstractFlyingObject;
import edu.hitsz.aircraftwar.core.item.BloodItem;
import edu.hitsz.aircraftwar.core.item.BombItem;
import edu.hitsz.aircraftwar.core.item.FireItem;
import edu.hitsz.aircraftwar.core.item.FreezeItem;
import edu.hitsz.aircraftwar.core.item.Item;
import edu.hitsz.aircraftwar.core.item.SuperFireItem;
import edu.hitsz.aircraftwar.core.world.PlayField;
import edu.hitsz.aircraftwar.ui.SkinActivity;

import java.util.List;

/**
 * 把 {@link GameWorld} 画到 {@link Canvas} 上。
 * <p>
 * 所有绘制都在「逻辑坐标系」（默认宽 512）里完成，最后统一用 {@code canvas.scale}
 * 缩放到实际屏幕像素。结合 {@link GameEffects} 提供粒子爆炸、飘字、受击红边、
 * Boss 警告、Boss 血条、道具光晕、引擎尾焰与平滑动态 HUD。
 */
public class GameRenderer {

    private static final int ACCENT = 0xFF3EC8FF;
    private static final int TEXT = 0xFFEEF4FC;
    private static final int TEXT_MUTED = 0xFF8DA1BC;
    private static final int BORDER = 0xFF2D3C52;
    private static final int SUCCESS = 0xFF46D39A;
    private static final int WARN = 0xFFFFB020;
    private static final int DANGER = 0xFFFF5C6C;
    private static final int PANEL_BG = 0xC60A101A;

    private static final float SLOT = 52;
    private static final float GAP = 10;
    private static final float SLOT_TOP = 12;

    private static final float BTN_SIZE = 40;
    private static final float BTN_TOP = 12;

    private static float backpackRight() {
        return PlayField.width() - 12;
    }

    private final Assets assets;
    private final GameEffects effects = new GameEffects();
    private final Paint bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Rect src = new Rect();
    private final RectF dst = new RectF();

    /** 平滑过渡状态：滚动得分、血条延迟拖尾、Boss 血条拖尾、暂停弹窗进场进度 */
    private float visualTime = 0f;
    private float displayedScore = 0f;
    private float displayedHpRatio = 1f;
    private float bossLagRatio = 1f;
    private float pauseOverlayProgress = 0f;

    /** 网络对战里显示在 HUD 上的对手信息（由主线程写入，渲染线程读取）。 */
    private volatile String opponentText;

    public GameRenderer(Assets assets) {
        this.assets = assets;
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(1.2f);
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        fillPaint.setStyle(Paint.Style.FILL);
    }

    public GameEffects getEffects() {
        return effects;
    }

    /** 网络对战：设置要显示在 HUD 上的对手信息；传 null 表示不显示。 */
    public void setOpponentInfo(String text) {
        this.opponentText = text;
    }

    public void draw(Canvas canvas, GameWorld world, double alpha, boolean paused) {
        draw(canvas, world, alpha, paused, 1f / 60f);
    }

    /**
     * @param alpha 0~1，距上一次逻辑推进的比例，用于插值
     * @param dt    本帧实际耗时（秒），用于驱动粒子与 HUD 平滑动画
     */
    public void draw(Canvas canvas, GameWorld world, double alpha, boolean paused, float dt) {
        float safeDt = Math.max(0f, Math.min(dt, 0.05f));
        if (!paused) {
            visualTime += safeDt;
            effects.update(safeDt, world.getFreezeRemainingFrames() > 0);
        }

        // 平滑过渡暂停遮罩
        float pauseTarget = paused ? 1f : 0f;
        pauseOverlayProgress += (pauseTarget - pauseOverlayProgress) * Math.min(1f, safeDt * 14f);
        if (Math.abs(pauseOverlayProgress - pauseTarget) < 0.01f) {
            pauseOverlayProgress = pauseTarget;
        }

        // 平滑得分滚动与血条拖尾
        int targetScore = world.totalScore();
        if (displayedScore < targetScore) {
            displayedScore = Math.min(targetScore,
                    displayedScore + Math.max(45f, (targetScore - displayedScore) * 10f) * safeDt);
        } else {
            displayedScore = targetScore;
        }
        HeroAircraft hero0 = world.getHero(0);
        float hpTarget = hero0.getMaxHp() <= 0 ? 0f
                : Math.max(0f, Math.min(1f, hero0.getHp() / (float) hero0.getMaxHp()));
        if (displayedHpRatio > hpTarget) {
            displayedHpRatio = Math.max(hpTarget, displayedHpRatio - Math.max(0.25f, (displayedHpRatio - hpTarget) * 4.5f) * safeDt);
        } else {
            displayedHpRatio = hpTarget;
        }

        canvas.drawColor(0xFF0B0F17);

        float scale = canvas.getWidth() / (float) PlayField.width();
        int save = canvas.save();
        canvas.scale(scale, scale);

        // 镜头微震只作用于战场层，HUD 保持稳固清晰
        int worldSave = canvas.save();
        canvas.translate(effects.getShakeOffsetX(), effects.getShakeOffsetY());

        drawBackground(canvas, world, alpha);

        drawItemsWithGlow(canvas, world.getItems(), alpha);
        drawEntities(canvas, world.getEnemyBullets(), alpha);
        drawEntities(canvas, world.getHeroBullets(), alpha);
        drawEnemiesWithHp(canvas, world.getEnemies(), alpha);
        drawHeroesWithEffects(canvas, world.getHeroes(), alpha);
        effects.drawWorldEffects(canvas);

        canvas.restoreToCount(worldSave);

        effects.drawScreenEffects(canvas, world.getFreezeRemainingFrames());
        drawHud(canvas, world, safeDt);

        if (world.isGameOver()) {
            drawOverlay(canvas, "战斗结束", "本局得分 " + world.totalScore(), DANGER);
        } else if (pauseOverlayProgress > 0.02f) {
            drawPauseOverlay(canvas, pauseOverlayProgress);
        }

        canvas.restoreToCount(save);
    }

    // ---------------- 背景 ----------------

    private void drawBackground(Canvas canvas, GameWorld world, double alpha) {
        Bitmap bg = assets.background(world.getDifficulty());
        if (bg == null) {
            return;
        }
        float fieldW = PlayField.width();
        float fieldH = PlayField.height();
        float scale = fieldW / bg.getWidth();
        float tileH = bg.getHeight() * scale;

        double scroll = world.getBackgroundScroll() - (1.0 - alpha);
        float offset = (float) (scroll % tileH);
        if (offset < 0) {
            offset += tileH;
        }

        src.set(0, 0, bg.getWidth(), bg.getHeight());
        for (float y = offset - tileH; y < fieldH; y += tileH) {
            dst.set(0, y, fieldW, y + tileH);
            canvas.drawBitmap(bg, src, dst, bitmapPaint);
        }

        // 顶部柔和暗化渐变，让 HUD 与浅色地图背景拉开对比度
        fillPaint.setShader(new LinearGradient(
                0, 0, 0, 128f,
                0x88060B12, 0x00060B12, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, fieldW, 128f, fillPaint);
        fillPaint.setShader(null);
    }

    // ---------------- 实体与特效绘制 ----------------

    private void drawEntities(Canvas canvas, List<? extends AbstractFlyingObject> objects, double alpha) {
        for (AbstractFlyingObject object : objects) {
            if (object.notValid()) {
                continue;
            }
            Bitmap bmp = assets.bitmapFor(object);
            if (bmp == null) {
                continue;
            }
            int drawW = object.getWidth();
            int drawH = object.getHeight();
            float x = object.renderX(alpha) - drawW / 2f;
            float y = object.renderY(alpha) - drawH / 2f;
            src.set(0, 0, bmp.getWidth(), bmp.getHeight());
            dst.set(x, y, x + drawW, y + drawH);
            canvas.drawBitmap(bmp, src, dst, bitmapPaint);
        }
    }

    /** 道具附带呼吸光晕，避免混在复杂地形背景里难以辨认 */
    private void drawItemsWithGlow(Canvas canvas, List<? extends AbstractFlyingObject> items, double alpha) {
        float pulse = 0.85f + 0.15f * (float) Math.sin(visualTime * 6.5f);
        for (AbstractFlyingObject object : items) {
            if (object.notValid()) {
                continue;
            }
            float cx = object.renderX(alpha);
            float cy = object.renderY(alpha);
            int glowColor = itemAccentColor(object);
            float r = Math.max(object.getWidth(), object.getHeight()) * 0.68f * pulse;

            fillPaint.setColor(glowColor);
            fillPaint.setAlpha(44);
            canvas.drawCircle(cx, cy, r, fillPaint);
            strokePaint.setColor(glowColor);
            strokePaint.setAlpha(130);
            strokePaint.setStrokeWidth(1.4f);
            canvas.drawCircle(cx, cy, r * 0.84f, strokePaint);
            strokePaint.setStrokeWidth(1.2f);

            Bitmap bmp = assets.bitmapFor(object);
            if (bmp != null) {
                int drawW = object.getWidth();
                int drawH = object.getHeight();
                src.set(0, 0, bmp.getWidth(), bmp.getHeight());
                dst.set(cx - drawW / 2f, cy - drawH / 2f, cx + drawW / 2f, cy + drawH / 2f);
                canvas.drawBitmap(bmp, src, dst, bitmapPaint);
            }
        }
    }

    /** 敌机绘制 + 精英机受伤迷你血条 */
    private void drawEnemiesWithHp(Canvas canvas, List<AbstractAircraft> enemies, double alpha) {
        for (AbstractAircraft enemy : enemies) {
            if (enemy.notValid()) {
                continue;
            }
            Bitmap bmp = assets.bitmapFor(enemy);
            if (bmp == null) {
                continue;
            }
            int drawW = enemy.getWidth();
            int drawH = enemy.getHeight();
            float cx = enemy.renderX(alpha);
            float cy = enemy.renderY(alpha);
            float x = cx - drawW / 2f;
            float y = cy - drawH / 2f;
            src.set(0, 0, bmp.getWidth(), bmp.getHeight());
            dst.set(x, y, x + drawW, y + drawH);
            canvas.drawBitmap(bmp, src, dst, bitmapPaint);

            // 非 Boss 的多血量敌机受损时，在机顶显示纤细血条
            if (!(enemy instanceof BossEnemy) && enemy.getMaxHp() > 30 && enemy.getHp() < enemy.getMaxHp()) {
                float ratio = Math.max(0f, Math.min(1f, enemy.getHp() / (float) enemy.getMaxHp()));
                float bw = Math.max(36f, drawW * 0.65f);
                float bh = 4.5f;
                float bx = cx - bw / 2f;
                float by = y - 8f;
                barPaint.setColor(0x99060A10);
                canvas.drawRoundRect(bx - 1, by - 1, bx + bw + 1, by + bh + 1, 3, 3, barPaint);
                barPaint.setColor(ratio > 0.45f ? WARN : DANGER);
                canvas.drawRoundRect(bx, by, bx + bw * ratio, by + bh, 2.5f, 2.5f, barPaint);
            }
        }
    }

    /** 英雄机绘制：双引擎喷焰 + 火力强化光环 */
    private void drawHeroesWithEffects(Canvas canvas, List<HeroAircraft> heroes, double alpha) {
        float flicker = 0.78f + 0.22f * (float) Math.sin(visualTime * 38f);
        for (HeroAircraft hero : heroes) {
            if (hero.notValid()) {
                continue;
            }
            int drawW = hero.getWidth();
            int drawH = hero.getHeight();
            float cx = hero.renderX(alpha);
            float cy = hero.renderY(alpha);
            int skinColor = SkinActivity.skinAccentColor(hero.getSkin());

            // 火力强化时的能量护环
            if (hero.getFireType() != HeroAircraft.FireType.NONE) {
                boolean superFire = hero.getFireType() == HeroAircraft.FireType.SUPER_FIRE;
                int auraColor = superFire ? 0xFFFFB020 : 0xFF3EC8FF;
                float auraR = Math.max(drawW, drawH) * (0.58f + 0.05f * (float) Math.sin(visualTime * 10f));
                fillPaint.setColor(auraColor);
                fillPaint.setAlpha(34);
                canvas.drawCircle(cx, cy, auraR, fillPaint);
                strokePaint.setColor(auraColor);
                strokePaint.setAlpha(140);
                strokePaint.setStrokeWidth(1.8f);
                canvas.drawCircle(cx, cy, auraR, strokePaint);
                strokePaint.setStrokeWidth(1.2f);
            }

            // 双引擎动态尾焰
            float flameLen = drawH * 0.24f * flicker;
            float engineY = cy + drawH * 0.36f;
            float offsetX = drawW * 0.14f;
            fillPaint.setColor(skinColor);
            fillPaint.setAlpha(185);
            canvas.drawOval(cx - offsetX - 5f, engineY, cx - offsetX + 5f, engineY + flameLen, fillPaint);
            canvas.drawOval(cx + offsetX - 5f, engineY, cx + offsetX + 5f, engineY + flameLen, fillPaint);
            fillPaint.setColor(0xFFFFFFFF);
            fillPaint.setAlpha(215);
            canvas.drawOval(cx - offsetX - 2.6f, engineY, cx - offsetX + 2.6f, engineY + flameLen * 0.55f, fillPaint);
            canvas.drawOval(cx + offsetX - 2.6f, engineY, cx + offsetX + 2.6f, engineY + flameLen * 0.55f, fillPaint);

            Bitmap bmp = assets.bitmapFor(hero);
            if (bmp != null) {
                src.set(0, 0, bmp.getWidth(), bmp.getHeight());
                dst.set(cx - drawW / 2f, cy - drawH / 2f, cx + drawW / 2f, cy + drawH / 2f);
                canvas.drawBitmap(bmp, src, dst, bitmapPaint);
            }
        }
    }

    public static int itemAccentColor(Object item) {
        if (item instanceof BloodItem) {
            return SUCCESS;
        }
        if (item instanceof BombItem) {
            return DANGER;
        }
        if (item instanceof FreezeItem) {
            return 0xFF7CE8FF;
        }
        if (item instanceof SuperFireItem) {
            return WARN;
        }
        if (item instanceof FireItem) {
            return ACCENT;
        }
        return ACCENT;
    }

    // ---------------- HUD ----------------

    private void drawHud(Canvas canvas, GameWorld world, float dt) {
        drawStatusCard(canvas, world);
        drawBackButton(canvas);
        drawPauseButton(canvas);
        drawBackpack(canvas, world);
        drawDifficultyChip(canvas, world);
        drawOpponentInfo(canvas);
        drawActiveBuffs(canvas, world);
        drawBossHpBar(canvas, world, dt);
    }

    private void drawBackButton(Canvas canvas) {
        RectF r = backButtonBounds();
        drawPanel(canvas, r.left, r.top, r.width(), r.height(), 10, PANEL_BG, BORDER);

        float cx = r.centerX();
        float cy = r.centerY();
        strokePaint.setColor(TEXT);
        strokePaint.setStrokeWidth(2.6f);
        canvas.drawLine(cx + 5, cy, cx - 6, cy, strokePaint);
        canvas.drawLine(cx - 6, cy, cx - 1, cy - 5.5f, strokePaint);
        canvas.drawLine(cx - 6, cy, cx - 1, cy + 5.5f, strokePaint);
        strokePaint.setStrokeWidth(1.2f);
    }

    private void drawPauseButton(Canvas canvas) {
        RectF r = pauseButtonBounds();
        drawPanel(canvas, r.left, r.top, r.width(), r.height(), 10, PANEL_BG, BORDER);

        float cx = r.centerX();
        float cy = r.centerY();
        strokePaint.setColor(TEXT);
        strokePaint.setStrokeWidth(3f);
        canvas.drawLine(cx - 5, cy - 7, cx - 5, cy + 7, strokePaint);
        canvas.drawLine(cx + 5, cy - 7, cx + 5, cy + 7, strokePaint);
        strokePaint.setStrokeWidth(1.2f);
    }

    private void drawStatusCard(Canvas canvas, GameWorld world) {
        float x = 12, y = 12, w = 180, h = 76;
        HeroAircraft hero = world.getHero(0);
        int maxHp = hero.getMaxHp();
        int hp = hero.getHp();
        float percent = maxHp <= 0 ? 0 : Math.max(0, Math.min(1, hp / (float) maxHp));

        int borderColor = 0x553EC8FF;
        if (percent < 0.25f && hp > 0) {
            float blink = 0.45f + 0.55f * (float) Math.sin(visualTime * 10f);
            borderColor = (DANGER & 0x00FFFFFF) | ((int) (220 * blink) << 24);
        }
        drawPanel(canvas, x, y, w, h, 14, PANEL_BG, borderColor);

        // 顶部细青色高光线
        strokePaint.setColor(ACCENT);
        strokePaint.setAlpha(95);
        canvas.drawLine(x + 18, y + 1.2f, x + w - 18, y + 1.2f, strokePaint);
        strokePaint.setAlpha(255);

        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setColor(TEXT_MUTED);
        textPaint.setTextSize(11);
        canvas.drawText("得分", x + 14, y + 25, textPaint);

        textPaint.setColor(TEXT);
        textPaint.setTextSize(22);
        canvas.drawText(String.valueOf(Math.round(displayedScore)), x + 50, y + 28, textPaint);

        textPaint.setColor(TEXT_MUTED);
        textPaint.setTextSize(11);
        canvas.drawText("生命", x + 14, y + 62, textPaint);

        float barX = x + 50;
        float barY = y + 51;
        float barW = w - 50 - 14;
        float barH = 12;

        barPaint.setColor(0x28FFFFFF);
        canvas.drawRoundRect(barX, barY, barX + barW, barY + barH, barH / 2, barH / 2, barPaint);

        // 受伤拖尾层
        if (displayedHpRatio > percent) {
            barPaint.setColor(0xBBFFFFFF);
            canvas.drawRoundRect(barX, barY, barX + barW * displayedHpRatio, barY + barH,
                    barH / 2, barH / 2, barPaint);
        }

        int barColor = percent >= 0.65f ? SUCCESS : (percent >= 0.25f ? WARN : DANGER);
        barPaint.setColor(barColor);
        if (percent > 0f) {
            canvas.drawRoundRect(barX, barY, barX + barW * percent, barY + barH,
                    barH / 2, barH / 2, barPaint);
        }

        textPaint.setColor(Color.WHITE);
        textPaint.setTextSize(9);
        textPaint.setTextAlign(Paint.Align.CENTER);
        canvas.drawText(hp + " / " + maxHp, barX + barW / 2, barY + barH - 2.6f, textPaint);
        textPaint.setTextAlign(Paint.Align.LEFT);
    }

    private void drawBackpack(Canvas canvas, GameWorld world) {
        List<Item> items = world.getBackpack(0);
        float pulse = 0.6f + 0.4f * (float) Math.sin(visualTime * 5.5f);

        for (int k = 0; k < GameWorld.BACKPACK_CAPACITY; k++) {
            float x = backpackRight() - SLOT - k * (SLOT + GAP);
            int index = items.size() - 1 - k;
            boolean nextToUse = index >= 0 && index == items.size() - 1;

            int border = nextToUse
                    ? ((ACCENT & 0x00FFFFFF) | ((int) (155 + 100 * pulse) << 24))
                    : BORDER;
            drawPanel(canvas, x, SLOT_TOP, SLOT, SLOT, 11,
                    nextToUse ? 0xB8175A8A : 0xAA0A101A, border);

            if (index >= 0 && index < items.size()) {
                Bitmap bmp = assets.bitmapFor(items.get(index));
                if (bmp != null) {
                    dst.set(x + 7, SLOT_TOP + 7, x + SLOT - 7, SLOT_TOP + SLOT - 7);
                    src.set(0, 0, bmp.getWidth(), bmp.getHeight());
                    canvas.drawBitmap(bmp, src, dst, bitmapPaint);
                }
            }
        }

        if (!items.isEmpty()) {
            textPaint.setTextAlign(Paint.Align.RIGHT);
            textPaint.setTextSize(10);
            textPaint.setColor(ACCENT);
            textPaint.setAlpha((int) (185 + 70 * pulse));
            canvas.drawText("点击使用", backpackRight(), SLOT_TOP + SLOT + 14, textPaint);
            textPaint.setAlpha(255);
            textPaint.setTextAlign(Paint.Align.LEFT);
        }
    }

    public static RectF backpackArea() {
        float right = backpackRight();
        float left = right - SLOT * 2 - GAP;
        return new RectF(left - 5, SLOT_TOP - 8, right + 5, SLOT_TOP + SLOT + 24);
    }

    private void drawDifficultyChip(Canvas canvas, GameWorld world) {
        String name;
        int color;
        switch (world.getDifficulty()) {
            case EASY:
                name = "简单";
                color = SUCCESS;
                break;
            case HARD:
                name = "困难";
                color = DANGER;
                break;
            default:
                name = "普通";
                color = ACCENT;
                break;
        }

        textPaint.setTextSize(12);
        float textW = textPaint.measureText(name);
        float w = textW + 26;
        float h = 24;
        float x = (PlayField.width() - w) / 2f;
        float y = 14;

        drawPanel(canvas, x, y, w, h, h, 0xC80A101A, (color & 0x00FFFFFF) | 0xCD000000);
        textPaint.setColor(color);
        canvas.drawText(name, x + 13, y + h - 8, textPaint);
    }

    /** 网络对战的对手信息（与队友联机模块接口保持完全兼容）。 */
    private void drawOpponentInfo(Canvas canvas) {
        String text = opponentText;
        if (text == null || text.isEmpty()) {
            return;
        }
        float x = 12, y = 96, w = 228, h = 26;
        drawPanel(canvas, x, y, w, h, 10, PANEL_BG, 0x553EC8FF);

        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setTextSize(12);
        textPaint.setColor(ACCENT);
        canvas.drawText(text, x + 12, y + 18, textPaint);
    }

    /** 火力强化 / 冰冻倒计时胶囊，放在状态卡下方（若联机对手信息存在则自动顺延，避免重叠） */
    private void drawActiveBuffs(Canvas canvas, GameWorld world) {
        float y = (opponentText != null && !opponentText.isEmpty()) ? 128f : 96f;
        float x = 12f;

        HeroAircraft hero = world.getHero(0);
        if (hero.getFireType() != HeroAircraft.FireType.NONE && hero.getBoostFramesRemaining() > 0) {
            boolean superFire = hero.getFireType() == HeroAircraft.FireType.SUPER_FIRE;
            float ratio = Math.min(1f, hero.getBoostFramesRemaining() / (float) HeroAircraft.BOOST_DURATION_FRAMES);
            drawBuffPill(canvas, x, y, superFire ? "超级火力" : "火力强化",
                    ratio, superFire ? WARN : ACCENT);
            x += 108f;
        }
        if (world.getFreezeRemainingFrames() > 0) {
            float ratio = Math.min(1f, world.getFreezeRemainingFrames() / (float) GameWorld.FREEZE_DURATION);
            drawBuffPill(canvas, x, y, "冰冻领域", ratio, 0xFF7CE8FF);
        }
    }

    private void drawBuffPill(Canvas canvas, float x, float y, String label, float ratio, int color) {
        float w = 100f;
        float h = 22f;
        drawPanel(canvas, x, y, w, h, 8f, 0xCC0A101A, (color & 0x00FFFFFF) | 0x88000000);
        // 底部细进度条
        barPaint.setColor((color & 0x00FFFFFF) | 0xCC000000);
        canvas.drawRoundRect(x + 6, y + h - 4.5f, x + 6 + (w - 12) * ratio, y + h - 2f, 2, 2, barPaint);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(10f);
        textPaint.setColor(color);
        canvas.drawText(label, x + w / 2f, y + 13.5f, textPaint);
        textPaint.setTextAlign(Paint.Align.LEFT);
    }

    /** Boss 存活时在顶部中央显示专属 Boss 血条 */
    private void drawBossHpBar(Canvas canvas, GameWorld world, float dt) {
        BossEnemy boss = null;
        for (AbstractAircraft e : world.getEnemies()) {
            if (!e.notValid() && e instanceof BossEnemy) {
                boss = (BossEnemy) e;
                break;
            }
        }
        if (boss == null) {
            bossLagRatio = 1f;
            return;
        }
        float ratio = boss.getMaxHp() <= 0 ? 0f : Math.max(0f, Math.min(1f, boss.getHp() / (float) boss.getMaxHp()));
        if (bossLagRatio > ratio) {
            bossLagRatio = Math.max(ratio, bossLagRatio - Math.max(0.18f, (bossLagRatio - ratio) * 4f) * dt);
        } else {
            bossLagRatio = ratio;
        }

        float w = 220f;
        float h = 24f;
        float x = (PlayField.width() - w) / 2f;
        float y = 96f;
        drawPanel(canvas, x, y, w, h, 10f, 0xD4120B12, 0xAAFF5C6C);

        textPaint.setTextAlign(Paint.Align.LEFT);
        textPaint.setTextSize(10f);
        textPaint.setColor(0xFFFFB020);
        canvas.drawText("BOSS", x + 10f, y + 15.5f, textPaint);

        float bx = x + 46f;
        float by = y + 7.5f;
        float bw = w - 56f;
        float bh = 9f;
        barPaint.setColor(0x33FFFFFF);
        canvas.drawRoundRect(bx, by, bx + bw, by + bh, bh / 2f, bh / 2f, barPaint);
        if (bossLagRatio > ratio) {
            barPaint.setColor(0xBBFFE4A8);
            canvas.drawRoundRect(bx, by, bx + bw * bossLagRatio, by + bh, bh / 2f, bh / 2f, barPaint);
        }
        barPaint.setColor(DANGER);
        canvas.drawRoundRect(bx, by, bx + bw * ratio, by + bh, bh / 2f, bh / 2f, barPaint);
    }

    // ---------------- 通用绘制与遮罩 ----------------

    private void drawPanel(Canvas canvas, float x, float y, float w, float h,
                           float arc, int fillColor, int borderColor) {
        fillPaint.setColor(fillColor);
        canvas.drawRoundRect(x, y, x + w, y + h, arc, arc, fillPaint);
        strokePaint.setColor(borderColor);
        canvas.drawRoundRect(x, y, x + w, y + h, arc, arc, strokePaint);
    }

    private void drawOverlay(Canvas canvas, String title, String subtitle, int titleColor) {
        fillPaint.setColor(0xB8060A10);
        canvas.drawRect(0, 0, PlayField.width(), PlayField.height(), fillPaint);

        float cx = PlayField.width() / 2f;
        float cy = PlayField.height() / 2f;

        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setColor(titleColor);
        textPaint.setTextSize(34);
        canvas.drawText(title, cx, cy, textPaint);

        textPaint.setColor(TEXT_MUTED);
        textPaint.setTextSize(15);
        canvas.drawText(subtitle, cx, cy + 32, textPaint);
        textPaint.setTextAlign(Paint.Align.LEFT);
    }

    /** 暂停遮罩：平滑缩放淡入的深空卡片 + 清晰操作引导 */
    private void drawPauseOverlay(Canvas canvas, float p) {
        float ease = 1f - (1f - p) * (1f - p) * (1f - p);
        fillPaint.setColor(0xFF060A10);
        fillPaint.setAlpha((int) (188 * ease));
        canvas.drawRect(0, 0, PlayField.width(), PlayField.height(), fillPaint);
        fillPaint.setAlpha(255);

        float cx = PlayField.width() / 2f;
        float cy = PlayField.height() / 2f;
        float cardW = 290f;
        float cardH = 196f;
        float cardLeft = cx - cardW / 2f;
        float cardTop = cy - 92f;

        canvas.save();
        float s = 0.90f + 0.10f * ease;
        canvas.scale(s, s, cx, cy);

        int alpha = (int) (255 * ease);
        drawPanel(canvas, cardLeft, cardTop, cardW, cardH, 20f,
                (0x00101824) | ((int) (238 * ease) << 24),
                (ACCENT & 0x00FFFFFF) | ((int) (110 * ease) << 24));

        // 卡片顶部高光线
        strokePaint.setColor(ACCENT);
        strokePaint.setAlpha((int) (130 * ease));
        canvas.drawLine(cardLeft + 34, cardTop + 1.5f, cardLeft + cardW - 34, cardTop + 1.5f, strokePaint);
        strokePaint.setAlpha(255);

        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setColor(TEXT);
        textPaint.setAlpha(alpha);
        textPaint.setTextSize(30);
        canvas.drawText("已暂停", cx, cy - 34, textPaint);

        textPaint.setColor(TEXT_MUTED);
        textPaint.setAlpha(alpha);
        textPaint.setTextSize(13.5f);
        canvas.drawText("点击卡片外任意处继续战斗", cx, cy - 2, textPaint);

        RectF r = pauseExitBounds();
        drawPanel(canvas, r.left, r.top, r.width(), r.height(), 12,
                (0x001B5B8A) | ((int) (220 * ease) << 24),
                (ACCENT & 0x00FFFFFF) | ((int) (200 * ease) << 24));
        textPaint.setColor(TEXT);
        textPaint.setAlpha(alpha);
        textPaint.setTextSize(14.5f);
        canvas.drawText("返回主菜单（立即结算）", cx, r.centerY() + 5.2f, textPaint);
        textPaint.setAlpha(255);
        textPaint.setTextAlign(Paint.Align.LEFT);

        canvas.restore();
    }

    public static RectF backButtonBounds() {
        float left = 290;
        return new RectF(left, BTN_TOP, left + BTN_SIZE, BTN_TOP + BTN_SIZE);
    }

    public static RectF pauseButtonBounds() {
        float left = 338;
        return new RectF(left, BTN_TOP, left + BTN_SIZE, BTN_TOP + BTN_SIZE);
    }

    public static RectF pauseExitBounds() {
        float w = 230;
        float h = 46;
        float cx = PlayField.width() / 2f;
        float cy = PlayField.height() / 2f;
        return new RectF(cx - w / 2, cy + 34, cx + w / 2, cy + 34 + h);
    }
}
