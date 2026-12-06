package edu.hitsz.aircraftwar.ui;

import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.AppCompatButton;

import edu.hitsz.aircraftwar.R;
import edu.hitsz.aircraftwar.audio.UiSound;
import edu.hitsz.aircraftwar.core.aircraft.HeroAircraft;
import edu.hitsz.aircraftwar.core.data.Difficulty;
import edu.hitsz.aircraftwar.data.LocalStore;
import edu.hitsz.aircraftwar.render.Assets;
import edu.hitsz.aircraftwar.ui.visual.GradientTextView;
import edu.hitsz.aircraftwar.ui.visual.SkinPreviewView;
import edu.hitsz.aircraftwar.ui.visual.StarfieldView;

/**
 * 皮肤选择页。
 * <p>
 * 七款皮肤以两列卡片网格展示，未解锁的附带进度条与解锁条件。
 * 顶部 {@link SkinPreviewView} 随皮肤主题切换光晕颜色，并带旋转全息环、引擎尾焰与切换回弹。
 */
public class SkinActivity extends AppCompatActivity {

    private static final int ACCENT = 0xFF3EC8FF;
    private static final int TEXT = 0xFFEEF4FC;
    private static final int TEXT_MUTED = 0xFF8DA1BC;
    private static final int SURFACE = 0xCC141B26;
    private static final int BORDER = 0xFF2A374A;

    private LocalStore store;
    private Assets assets;
    private GridLayout grid;
    private SkinPreviewView preview;
    private TextView currentLabel;
    private TextView currentSubLabel;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new LocalStore(this);
        assets = Assets.load(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0x00000000);

        // 顶部返回栏，与排行榜页保持一致
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(14), dp(14), dp(14), dp(4));

        AppCompatButton backBtn = new AppCompatButton(this);
        backBtn.setText("← 返回");
        backBtn.setTextSize(13);
        backBtn.setAllCaps(false);
        backBtn.setTextColor(TEXT);
        backBtn.setBackgroundResource(R.drawable.bg_menu_button);
        backBtn.setStateListAnimator(null);
        backBtn.setMinimumWidth(0);
        backBtn.setMinWidth(0);
        backBtn.setPadding(dp(14), 0, dp(14), 0);
        LinearLayout.LayoutParams backParams =
                new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38));
        backBtn.setLayoutParams(backParams);
        UiMotion.attachPressBounce(backBtn);
        backBtn.setOnClickListener(v -> finishWithMotion());
        topBar.addView(backBtn);

        GradientTextView title = new GradientTextView(this);
        title.setText("机库 · 皮肤选择");
        title.setTextSize(21);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(TEXT);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleParams =
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        title.setLayoutParams(titleParams);
        topBar.addView(title);

        View spacer = new View(this);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(dp(70), dp(1)));
        topBar.addView(spacer);
        root.addView(topBar);

        preview = new SkinPreviewView(this);
        LinearLayout.LayoutParams previewParams =
                new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(195));
        root.addView(preview, previewParams);

        currentLabel = new TextView(this);
        currentLabel.setTextSize(19);
        currentLabel.setTypeface(Typeface.DEFAULT_BOLD);
        currentLabel.setTextColor(TEXT);
        currentLabel.setGravity(Gravity.CENTER);
        currentLabel.setPadding(0, 0, 0, dp(3));
        root.addView(currentLabel);

        currentSubLabel = new TextView(this);
        currentSubLabel.setText("点击已解锁涂装即可立即换装");
        currentSubLabel.setTextSize(12);
        currentSubLabel.setTextColor(TEXT_MUTED);
        currentSubLabel.setGravity(Gravity.CENTER);
        currentSubLabel.setPadding(0, 0, 0, dp(16));
        root.addView(currentSubLabel);

        grid = new GridLayout(this);
        grid.setColumnCount(2);
        grid.setPadding(dp(14), 0, dp(14), dp(26));
        root.addView(grid);

        ScrollView scroll = new ScrollView(this);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(root);

        FrameLayout container = new FrameLayout(this);
        container.setBackgroundColor(0xFF0B0F17);
        container.addView(new StarfieldView(this), new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        container.addView(scroll, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        setContentView(container);
        UiInsets.applySystemBars(scroll);

        rebuildGrid(true);
        updatePreview(store.getSelectedSkin(), false);

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                finishWithMotion();
            }
        });
    }

    private void finishWithMotion() {
        UiSound.playBack(this);
        finish();
        UiMotion.applyPageExit(this);
    }

    private void rebuildGrid(boolean animateEntrance) {
        grid.removeAllViews();
        HeroAircraft.Skin selected = store.getSelectedSkin();
        HeroAircraft.Skin[] values = HeroAircraft.Skin.values();
        for (int i = 0; i < values.length; i++) {
            HeroAircraft.Skin skin = values[i];
            View cell = buildCell(skin, store.isSkinUnlocked(skin), skin == selected);
            grid.addView(cell);
            if (animateEntrance) {
                cell.setAlpha(0f);
                cell.setTranslationY(dp(16));
                cell.animate()
                        .alpha(1f)
                        .translationY(0f)
                        .setStartDelay(i * 40L)
                        .setDuration(280L)
                        .setInterpolator(new DecelerateInterpolator(1.5f))
                        .start();
            }
        }
    }

    /** 更新顶部预览与名字；{@code animate} 为 true 时触发回弹与文字淡入 */
    private void updatePreview(HeroAircraft.Skin skin, boolean animate) {
        int themeColor = skinAccentColor(skin);
        currentLabel.setText(skin.getDisplayName());
        currentLabel.setTextColor(themeColor);
        currentSubLabel.setText(skin.isDefaultUnlocked()
                ? "标准制式涂装 · 点击下方随时切换"
                : "解锁条件：" + unlockRequirement(skin));
        preview.setSkin(assets.heroSkin(skin), themeColor);
        if (animate) {
            currentLabel.setAlpha(0.25f);
            currentLabel.setScaleX(0.92f);
            currentLabel.setScaleY(0.92f);
            currentLabel.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(220L)
                    .setInterpolator(new DecelerateInterpolator())
                    .start();
        }
    }

    private LinearLayout buildCell(HeroAircraft.Skin skin, boolean unlocked, boolean isSelected) {
        int themeColor = skinAccentColor(skin);

        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        cell.setPadding(dp(10), dp(12), dp(10), dp(12));
        cell.setBackground(cardBackground(themeColor, isSelected));

        GridLayout.LayoutParams params = new GridLayout.LayoutParams();
        params.width = 0;
        params.height = GridLayout.LayoutParams.WRAP_CONTENT;
        params.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1, 1f);
        params.setMargins(dp(6), dp(6), dp(6), dp(6));
        cell.setLayoutParams(params);

        ImageView image = new ImageView(this);
        image.setImageBitmap(assets.heroSkin(skin));
        image.setAlpha(unlocked ? 1f : 0.34f);
        image.setLayoutParams(new LinearLayout.LayoutParams(dp(92), dp(76)));
        cell.addView(image);

        TextView name = new TextView(this);
        name.setText(skin.getDisplayName());
        name.setTextSize(16);
        name.setGravity(Gravity.CENTER);
        name.setTextColor(isSelected ? themeColor : (unlocked ? TEXT : TEXT_MUTED));
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setPadding(0, dp(6), 0, dp(3));
        cell.addView(name);

        TextView status = new TextView(this);
        status.setTextSize(11);
        status.setGravity(Gravity.CENTER);
        if (isSelected) {
            status.setText("✦ 使用中");
            status.setTypeface(Typeface.DEFAULT_BOLD);
            status.setTextColor(themeColor);
        } else if (unlocked) {
            status.setText("已解锁");
            status.setTextColor(0xFF46D39A);
        } else {
            status.setText("🔒 " + unlockRequirement(skin));
            status.setTextColor(TEXT_MUTED);
        }
        cell.addView(status);

        // 未解锁皮肤附带迷你进度条，玩家一眼知道差多少分
        if (!unlocked && skin.getUnlockDifficulty() != null && skin.getUnlockScore() > 0) {
            int current = store.getBestScore(skin.getUnlockDifficulty());
            int target = skin.getUnlockScore();
            float ratio = Math.max(0f, Math.min(1f, current / (float) target));

            FrameLayout barTrack = new FrameLayout(this);
            LinearLayout.LayoutParams trackParams =
                    new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(4));
            trackParams.setMargins(dp(12), dp(7), dp(12), dp(2));
            barTrack.setLayoutParams(trackParams);
            GradientDrawable trackBg = new GradientDrawable();
            trackBg.setColor(0x28FFFFFF);
            trackBg.setCornerRadius(dp(2));
            barTrack.setBackground(trackBg);

            View fill = new View(this);
            GradientDrawable fillBg = new GradientDrawable();
            fillBg.setColor((themeColor & 0x00FFFFFF) | 0xAA000000);
            fillBg.setCornerRadius(dp(2));
            fill.setBackground(fillBg);
            barTrack.addView(fill, new FrameLayout.LayoutParams(0, FrameLayout.LayoutParams.MATCH_PARENT));
            barTrack.post(() -> {
                int w = Math.round(barTrack.getWidth() * ratio);
                fill.getLayoutParams().width = Math.max(w, ratio > 0f ? dp(4) : 0);
                fill.requestLayout();
            });
            cell.addView(barTrack);
        }

        UiMotion.attachPressBounce(cell);
        cell.setOnClickListener(v -> {
            if (!store.isSkinUnlocked(skin)) {
                UiSound.playLocked(this);
                UiMotion.shake(cell);
                Toast.makeText(this, "未解锁：" + unlockRequirement(skin), Toast.LENGTH_SHORT).show();
                return;
            }
            UiSound.playSelect(this);
            store.setSelectedSkin(skin);
            rebuildGrid(false);
            updatePreview(skin, true);
        });
        return cell;
    }

    /** 每款皮肤专属的主题强调色 */
    public static int skinAccentColor(HeroAircraft.Skin skin) {
        if (skin == null) {
            return ACCENT;
        }
        switch (skin) {
            case SILVER:
                return 0xFFC5D8EC;
            case JADE:
                return 0xFF46E0A8;
            case GOLDEN:
                return 0xFFFFD166;
            case CRIMSON:
                return 0xFFFF6478;
            case MANBA:
                return 0xFFC07CFF;
            case OBSIDIAN:
                return 0xFF7EA6FF;
            default:
                return ACCENT;
        }
    }

    /** 例如「简单模式 3000 分」 */
    private String unlockRequirement(HeroAircraft.Skin skin) {
        if (skin.isDefaultUnlocked()) {
            return "默认解锁";
        }
        Difficulty difficulty = skin.getUnlockDifficulty();
        String diffName;
        if (difficulty == null) {
            diffName = "未知";
        } else {
            switch (difficulty) {
                case EASY:
                    diffName = "简单";
                    break;
                case HARD:
                    diffName = "困难";
                    break;
                default:
                    diffName = "普通";
                    break;
            }
        }
        return diffName + "模式 " + skin.getUnlockScore() + " 分";
    }

    private GradientDrawable cardBackground(int themeColor, boolean isSelected) {
        GradientDrawable drawable = new GradientDrawable();
        if (isSelected) {
            int tintBg = (themeColor & 0x00FFFFFF) | 0x26000000;
            drawable.setColors(new int[]{tintBg, 0xD4141D2A});
            drawable.setOrientation(GradientDrawable.Orientation.TOP_BOTTOM);
            drawable.setStroke(dp(2), themeColor);
        } else {
            drawable.setColor(SURFACE);
            drawable.setStroke(dp(1), BORDER);
        }
        drawable.setCornerRadius(dp(14));
        return drawable;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
