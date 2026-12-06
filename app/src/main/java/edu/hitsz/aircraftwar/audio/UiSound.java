package edu.hitsz.aircraftwar.audio;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.SoundPool;

import java.util.HashMap;
import java.util.Map;

import edu.hitsz.aircraftwar.R;
import edu.hitsz.aircraftwar.data.LocalStore;

/**
 * 菜单与界面交互音效（应用级单例）。
 * <p>
 * 按钮点击、切换标签、打开/关闭面板、切换皮肤等短促 UI 音效共享同一个
 * {@link SoundPool}，避免每个 Activity 重复解码；每次播放前实时读取
 * {@link LocalStore#isSoundMuted()}，与设置里的「音效」开关保持一致。
 */
public final class UiSound {

    public static final String CLICK = "ui_click";
    public static final String BACK = "ui_back";
    public static final String SELECT = "ui_select";
    public static final String LOCKED = "ui_locked";

    private static volatile UiSound instance;

    private final LocalStore store;
    private final SoundPool pool;
    private final Map<String, Integer> ids = new HashMap<>();
    private final Map<Integer, Boolean> ready = new HashMap<>();

    private UiSound(Context context) {
        Context app = context.getApplicationContext();
        this.store = new LocalStore(app);

        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
        this.pool = new SoundPool.Builder()
                .setMaxStreams(6)
                .setAudioAttributes(attrs)
                .build();
        this.pool.setOnLoadCompleteListener((soundPool, sampleId, status) -> {
            if (status == 0) {
                ready.put(sampleId, true);
            }
        });

        load(app, CLICK, R.raw.ui_click);
        load(app, BACK, R.raw.ui_back);
        load(app, SELECT, R.raw.ui_select);
        load(app, LOCKED, R.raw.ui_locked);
    }

    private void load(Context app, String key, int resId) {
        try {
            int id = pool.load(app, resId, 1);
            ids.put(key, id);
        } catch (RuntimeException ignored) {
            // 忽略单个音效加载异常，不影响页面交互
        }
    }

    public static UiSound of(Context context) {
        if (instance == null) {
            synchronized (UiSound.class) {
                if (instance == null) {
                    instance = new UiSound(context);
                }
            }
        }
        return instance;
    }

    public void play(String key) {
        play(key, 0.72f, 1.0f);
    }

    public void play(String key, float volume, float rate) {
        if (store.isSoundMuted()) {
            return;
        }
        Integer id = ids.get(key);
        if (id == null || !Boolean.TRUE.equals(ready.get(id))) {
            return;
        }
        try {
            pool.play(id, volume, volume, 1, 0, rate);
        } catch (RuntimeException ignored) {
            // ignore
        }
    }

    public static void playClick(Context context) {
        of(context).play(CLICK, 0.65f, 1.0f);
    }

    public static void playBack(Context context) {
        of(context).play(BACK, 0.68f, 1.0f);
    }

    public static void playSelect(Context context) {
        of(context).play(SELECT, 0.75f, 1.0f);
    }

    public static void playLocked(Context context) {
        of(context).play(LOCKED, 0.7f, 1.0f);
    }
}
