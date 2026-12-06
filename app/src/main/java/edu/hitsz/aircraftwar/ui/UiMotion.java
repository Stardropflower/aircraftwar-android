package edu.hitsz.aircraftwar.ui;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

import edu.hitsz.aircraftwar.R;

/**
 * 统一的微交互与页面切换动效工具。
 * <p>
 * 负责按钮按压回弹、未解锁轻抖、页面过渡转场，让整个应用的手感与节奏保持一致。
 */
public final class UiMotion {

    private UiMotion() {
    }

    /** 给按钮或卡片加上「按下微缩 → 松手回弹」手感，不拦截原有 OnClickListener。 */
    @SuppressLint("ClickableViewAccessibility")
    public static void attachPressBounce(View view) {
        if (view == null) {
            return;
        }
        view.setOnTouchListener((v, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                v.animate().cancel();
                v.animate()
                        .scaleX(0.96f)
                        .scaleY(0.96f)
                        .setDuration(90L)
                        .setInterpolator(new DecelerateInterpolator())
                        .start();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                v.animate().cancel();
                v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(180L)
                        .setInterpolator(new OvershootInterpolator(1.6f))
                        .start();
            }
            return false;
        });
    }

    /** 轻微左右抖动（例如点击未解锁皮肤时给视觉反馈）。 */
    public static void shake(View view) {
        if (view == null) {
            return;
        }
        float d = view.getResources().getDisplayMetrics().density * 7f;
        ObjectAnimator animator = ObjectAnimator.ofFloat(
                view, View.TRANSLATION_X, 0f, -d, d, -d * 0.65f, d * 0.65f, -d * 0.25f, 0f);
        animator.setDuration(300L);
        animator.start();
    }

    /** 让主按钮带有轻微呼吸缩放，吸引视觉焦点；返回 Animator 供 onDestroy 取消。 */
    public static ObjectAnimator startGentlePulse(View view) {
        if (view == null) {
            return null;
        }
        ObjectAnimator animator = ObjectAnimator.ofPropertyValuesHolder(
                view,
                android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.022f),
                android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.022f));
        animator.setDuration(1500L);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setRepeatMode(ValueAnimator.REVERSE);
        animator.start();
        return animator;
    }

    /** 标准二级页面进场转场（右滑淡入）。 */
    @SuppressWarnings("deprecation")
    public static void applyPageEnter(Activity activity) {
        if (activity != null) {
            activity.overridePendingTransition(R.anim.page_enter, R.anim.page_exit);
        }
    }

    /** 标准二级页面退场转场（右滑淡出）。 */
    @SuppressWarnings("deprecation")
    public static void applyPageExit(Activity activity) {
        if (activity != null) {
            activity.overridePendingTransition(R.anim.page_pop_enter, R.anim.page_pop_exit);
        }
    }

    /** 进入战场的缩放淡入转场。 */
    @SuppressWarnings("deprecation")
    public static void applyGameEnter(Activity activity) {
        if (activity != null) {
            activity.overridePendingTransition(R.anim.game_enter, R.anim.page_exit);
        }
    }

    /** 退出战场回到菜单的转场。 */
    @SuppressWarnings("deprecation")
    public static void applyGameExit(Activity activity) {
        if (activity != null) {
            activity.overridePendingTransition(R.anim.page_pop_enter, R.anim.game_exit);
        }
    }
}
