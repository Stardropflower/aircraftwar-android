package edu.hitsz.aircraftwar.ui;

import android.animation.ValueAnimator;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.util.Log;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import edu.hitsz.aircraftwar.BuildConfig;
import edu.hitsz.aircraftwar.R;
import edu.hitsz.aircraftwar.audio.SoundManager;
import edu.hitsz.aircraftwar.core.EasyGameWorld;
import edu.hitsz.aircraftwar.core.GameWorld;
import edu.hitsz.aircraftwar.core.HardGameWorld;
import edu.hitsz.aircraftwar.core.NormalGameWorld;
import edu.hitsz.aircraftwar.core.aircraft.AbstractEnemy;
import edu.hitsz.aircraftwar.core.aircraft.HeroAircraft;
import edu.hitsz.aircraftwar.core.aircraft.enemy.BossEnemy;
import edu.hitsz.aircraftwar.core.data.Difficulty;
import edu.hitsz.aircraftwar.core.item.BloodItem;
import edu.hitsz.aircraftwar.core.item.BombItem;
import edu.hitsz.aircraftwar.core.item.FireItem;
import edu.hitsz.aircraftwar.core.item.FreezeItem;
import edu.hitsz.aircraftwar.core.item.Item;
import edu.hitsz.aircraftwar.core.item.SuperFireItem;
import edu.hitsz.aircraftwar.core.sprite.SpriteMetricsHolder;
import edu.hitsz.aircraftwar.core.world.PlayField;
import edu.hitsz.aircraftwar.data.LocalStore;
import edu.hitsz.aircraftwar.db.ScoreDao;
import edu.hitsz.aircraftwar.db.ScoreRecord;
import edu.hitsz.aircraftwar.net.BattleSession;
import edu.hitsz.aircraftwar.net.CloudRankApi;
import edu.hitsz.aircraftwar.render.Assets;
import edu.hitsz.aircraftwar.render.GameEffects;
import edu.hitsz.aircraftwar.render.GameRenderer;
import edu.hitsz.aircraftwar.render.GameSurfaceView;

import java.lang.ref.WeakReference;

/**
 * 游戏页：承载 {@link GameSurfaceView}，负责资源装载、音频、存档与生命周期。
 * <p>
 * 战场尺寸按屏幕长宽比动态计算：固定逻辑宽度 512，高度随屏幕比例伸缩。
 * Windows 版写死 512x768，直接搬到 20:9 手机上会上下留黑边；
 * 按比例伸缩可以铺满屏幕，代价是纵向更"深"、难度略降，后续可通过刷怪节奏调回。
 */
public class GameActivity extends AppCompatActivity {

    public static final String EXTRA_DIFFICULTY = "difficulty";
    /** 调试用：开局直接在英雄机位置放两个道具，便于验证背包。仅 DEBUG 包生效。 */
    public static final String EXTRA_DEBUG_GRANT = "debug_grant";
    /** 网络对战模式开关：为 true 时本局走「比分竞赛」逻辑。 */
    public static final String EXTRA_BATTLE = "battle";

    /**
     * 顶部 UI 占用高度（逻辑单位）：得分卡 12~88、难度胶囊 14~38、背包格 12~78。
     * 英雄机不允许进这一条带，否则会挡住 UI，手指也会和「点背包格」冲突。
     */
    private static final int PLAY_TOP_INSET = 135;

    /** 主线程 Handler 的消息类型（实验三第 31 页：用 msg.what 区分消息） */
    private static final int MSG_GAME_OVER = 1;

    /** 主线程 Handler：渲染线程结束游戏时用它把消息发回主线程 */
    private final GameHandler handler = new GameHandler(this);

    private GameSurfaceView gameView;
    private GameWorld world;
    private SoundManager sound;
    private LocalStore store;
    private Difficulty difficulty;
    /** 排行榜数据访问（SQLite） */
    private ScoreDao scoreDao;

    /** 本局成绩是否已经结算过：防止「游戏结束」和「主动返回」重复写入 */
    private boolean scoreSaved = false;
    /** 本局是否刷新了本机最高分（用于结算提示） */
    private boolean newRecord = false;
    /** 本局是否刷新了当前玩家在该难度下的个人最高分（用于决定是否上传云端） */
    private boolean uploadedNewBest = false;
    /** 结算弹窗里的云端同步状态文案引用，异步回调回来后更新 */
    private TextView dialogSubView;

    /** 是否网络对战局 */
    private boolean battleMode;
    private BattleSession session;
    private Handler reporterHandler;
    private Runnable reporter;
    /** 上次已上报的分数/血量：没变化就不发，符合课件「分数变化时实时同步」 */
    private int lastReportedScore = -1;
    private int lastReportedHp = -1;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        enterFullscreen();

        difficulty = readDifficulty();

        battleMode = getIntent() != null && getIntent().getBooleanExtra(EXTRA_BATTLE, false);
        if (battleMode) {
            // 对战局的难度由房间决定（进房方从服务端的 joined 消息里拿到），
            // 这里用会话里已同步好的难度覆盖本地传入值，保证两人玩同一难度。
            session = BattleSession.getInstance();
            if (session.getDifficulty() != null) {
                difficulty = session.getDifficulty();
            }
        }

        // 1) 资源与精灵尺寸必须先装好，核心层创建实体时要向它问宽高
        Assets assets = Assets.load(this);
        SpriteMetricsHolder.install(assets);

        // 2) 按屏幕比例确定战场尺寸，并留出顶部 UI 条带
        configurePlayField();
        PlayField.setTopInset(PLAY_TOP_INSET);

        // 3) 音频与本地存档
        store = new LocalStore(this);
        scoreDao = new ScoreDao(this);
        sound = new SoundManager(this);
        // 音乐与音效是两个独立开关，分别套用
        sound.setMusicMuted(store.isMusicMuted());
        sound.setSoundMuted(store.isSoundMuted());

        // 4) 创建游戏世界，套上玩家选中的皮肤
        world = createWorld(difficulty);
        HeroAircraft.Skin skin = store.getSelectedSkin();
        for (HeroAircraft hero : world.getHeroes()) {
            hero.setSkin(skin);
        }
        world.setListener(createListener());

        // 调试注入：在渲染线程启动之前往战场放道具，第一帧就会被英雄机拾取
        if (BuildConfig.DEBUG && getIntent() != null
                && getIntent().getBooleanExtra(EXTRA_DEBUG_GRANT, false)) {
            HeroAircraft debugHero = world.getHero(0);
            world.getItems().add(BloodItem.create(debugHero.getLocationX(), debugHero.getLocationY()));
            world.getItems().add(FireItem.create(debugHero.getLocationX(), debugHero.getLocationY()));
        }

        world.start();
        sound.playBgm(SoundManager.BGM_NORMAL);

        // 5) 挂载渲染视图
        gameView = new GameSurfaceView(this, world, assets);
        gameView.setCallback(new GameSurfaceView.Callback() {
            @Override
            public void onGameOver(int score) {
                GameActivity.this.onGameOver(score);
            }

            @Override
            public void onExitRequested() {
                // 点返回键 / 暂停菜单里选返回：播返回音并立刻结算本局再回主菜单
                if (sound != null) {
                    sound.playEffect("ui_back", 0.85f, 1.0f);
                }
                GameActivity.this.settleAndFinish();
            }

            @Override
            public void onPauseToggled(boolean nowPaused) {
                if (sound != null) {
                    sound.playEffect(nowPaused ? "ui_click" : "ui_select", 0.85f, 1.0f);
                    if (nowPaused) {
                        sound.pauseBgm();
                    } else if (!world.isGameOver()) {
                        sound.resumeBgm();
                    }
                }
            }
        });
        setContentView(gameView);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        // 系统返回键也走「结算后返回」，避免直接把一局成绩丢掉
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                settleAndFinish();
            }
        });

        if (battleMode) {
            setupBattle();
        }
    }

    /**
     * 把核心层的事件翻译成音效与局内视觉特效。
     * <p>
     * 这一层是「逻辑」和「表现」的接缝：核心层只管发出事件，
     * 播什么声音、触发什么粒子/震屏，完全由这里决定。
     */
    private GameWorld.Listener createListener() {
        return new GameWorld.Listener() {
            private int killStreak = 0;

            @Override
            public void onEnemyKilled(AbstractEnemy enemy, HeroAircraft killer) {
                boolean isBoss = enemy instanceof BossEnemy;
                // 连续击杀微调音高，让战斗音效更有层次感
                float pitch = 0.92f + (killStreak++ % 5) * 0.05f;
                sound.playEffect("hit", 0.72f, pitch);
                sound.playEffect("explode", isBoss ? 1.0f : 0.78f, isBoss ? 0.78f : pitch);
                if (gameView != null && enemy != null) {
                    gameView.getEffects().onEnemyKilled(
                            enemy.getLocationX(), enemy.getLocationY(), enemy.getScore(), isBoss);
                }
            }

            @Override
            public void onHeroDamaged(HeroAircraft hero, int damage) {
                sound.playEffect("hurt", 0.9f, 1.0f);
                if (gameView != null && hero != null) {
                    gameView.getEffects().onHeroDamaged(
                            hero.getLocationX(), hero.getLocationY(), damage);
                }
            }

            @Override
            public void onItemPicked(Item item, HeroAircraft hero) {
                sound.playEffect("item");
                if (gameView != null && hero != null) {
                    gameView.getEffects().onItemPicked(
                            hero.getLocationX(), hero.getLocationY(),
                            itemPickLabel(item), GameRenderer.itemAccentColor(item));
                }
            }

            @Override
            public void onBombDetonated() {
                sound.playEffect("bomb");
                if (gameView != null) {
                    gameView.getEffects().onBombDetonated();
                }
            }

            @Override
            public void onFreezeActivated() {
                sound.playEffect("freeze", 0.95f, 1.0f);
                if (gameView != null) {
                    gameView.getEffects().onFreezeActivated();
                }
            }

            @Override
            public void onBackpackItemUsed(Item item, HeroAircraft hero) {
                // 炸弹 / 冰冻在生效时已经通过上面的事件播过音与特效，这里处理强化/回血类道具
                if (!(item instanceof BombItem) && !(item instanceof FreezeItem)) {
                    sound.playEffect("power_up", 0.92f, 1.0f);
                    if (gameView != null && hero != null) {
                        gameView.getEffects().onItemPicked(
                                hero.getLocationX(), hero.getLocationY(),
                                itemUseLabel(item), GameRenderer.itemAccentColor(item));
                    }
                }
            }

            @Override
            public void onBossSpawned(BossEnemy boss) {
                sound.playEffect("boss_warning", 0.95f, 1.0f);
                sound.playBgm(SoundManager.BGM_BOSS);
                if (gameView != null) {
                    gameView.getEffects().onBossSpawned();
                }
            }

            @Override
            public void onBossDefeated() {
                sound.playEffect("power_up", 1.0f, 1.05f);
                sound.playBgm(SoundManager.BGM_NORMAL);
            }

            @Override
            public void onGameOver() {
                sound.stopBgm();
                sound.playEffect("game_over");
            }
        };
    }

    private static String itemPickLabel(Item item) {
        if (item instanceof BloodItem) {
            return "拾取 · 生命补给";
        }
        if (item instanceof SuperFireItem) {
            return "拾取 · 超级火力";
        }
        if (item instanceof FireItem) {
            return "拾取 · 火力强化";
        }
        if (item instanceof BombItem) {
            return "拾取 · 全屏炸弹";
        }
        if (item instanceof FreezeItem) {
            return "拾取 · 冰冻道具";
        }
        return "获得补给";
    }

    private static String itemUseLabel(Item item) {
        if (item instanceof BloodItem) {
            return "+HP 生命回复!";
        }
        if (item instanceof SuperFireItem) {
            return "超级火力激活!";
        }
        if (item instanceof FireItem) {
            return "火力强化激活!";
        }
        return "道具已激活";
    }

    private Difficulty readDifficulty() {
        String extra = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_DIFFICULTY);
        if (extra == null) {
            return Difficulty.EASY;
        }
        try {
            return Difficulty.valueOf(extra);
        } catch (IllegalArgumentException e) {
            return Difficulty.EASY;
        }
    }

    private GameWorld createWorld(Difficulty difficulty) {
        switch (difficulty) {
            case HARD:
                return new HardGameWorld();
            case NORMAL:
                return new NormalGameWorld();
            default:
                return new EasyGameWorld();
        }
    }

    /**
     * 逻辑宽度固定 512（沿用 Windows 版），高度按屏幕长宽比换算。
     * 用真实分辨率而不是「可用区域」，因为我们是全屏沉浸式绘制。
     */
    private void configurePlayField() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int logicalWidth = 512;
        int logicalHeight = Math.round(logicalWidth * (dm.heightPixels / (float) dm.widthPixels));
        // 兜底：极端比例下也不能算出离谱的高度
        logicalHeight = Math.max(768, Math.min(logicalHeight, 1600));
        PlayField.configure(logicalWidth, logicalHeight);
    }

    private void enterFullscreen() {
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        controller.hide(WindowInsetsCompat.Type.systemBars());
        controller.setSystemBarsBehavior(
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
    }

    /**
     * 游戏结束：把分数装进 Message 发到主线程。
     * <p>
     * 这个回调来自渲染线程（{@code GameSurfaceView} 的 {@code run()}），
     * 不能直接在这里弹对话框 —— 子线程操作 UI 会抛 {@code CalledFromWrongThreadException}。
     * 所以按实验三第 28–32 页讲的 Handler 机制，把消息发到主线程的 Handler，
     * 由 {@link GameHandler#handleMessage} 在主线程执行界面更新。
     */
    private void onGameOver(int score) {
        if (battleMode) {
            // 对战局：本机阵亡，上报 hp=0 等对手结束，不写排行榜
            handler.post(() -> onBattleLocalGameOver(score));
            return;
        }
        Message message = Message.obtain();
        message.what = MSG_GAME_OVER;
        message.arg1 = score;          // 用 arg1 携带分数，省去额外对象
        handler.sendMessage(message);
    }

    /** 在主线程执行：写存档 + 弹深空风格结算框（带分数滚动与新纪录弹跳动效） */
    private void showGameOverDialog(int score) {
        saveScore(score);

        View view = getLayoutInflater().inflate(R.layout.dialog_game_over, null);
        TextView badge = view.findViewById(R.id.tv_dialog_badge);
        TextView scoreView = view.findViewById(R.id.tv_dialog_score);
        TextView recordView = view.findViewById(R.id.tv_dialog_record);
        TextView subView = view.findViewById(R.id.tv_dialog_sub);
        this.dialogSubView = subView;
        View btnMenu = view.findViewById(R.id.btn_dialog_menu);
        View btnRank = view.findViewById(R.id.btn_dialog_rank);

        String diffText = difficulty == Difficulty.EASY ? "简单模式"
                : (difficulty == Difficulty.HARD ? "困难模式" : "普通模式");
        int diffColor = getColor(difficulty == Difficulty.EASY ? R.color.success
                : (difficulty == Difficulty.HARD ? R.color.danger : R.color.accent));
        badge.setText(diffText);
        badge.setTextColor(diffColor);

        int best = store.getBestScore(difficulty);
        subView.setText(uploadedNewBest
                ? "当前难度本机最高：" + best + " 分 · 正在同步新最高分到云端…"
                : "当前难度本机最高：" + best + " 分 · 仅保存本地（未超过历史最高分）");

        if (newRecord) {
            recordView.setVisibility(View.VISIBLE);
            recordView.setScaleX(0.75f);
            recordView.setScaleY(0.75f);
            recordView.setAlpha(0f);
            recordView.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setStartDelay(280L)
                    .setDuration(360L)
                    .setInterpolator(new OvershootInterpolator(1.8f))
                    .start();
        }

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(view)
                .setCancelable(false)
                .create();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }

        UiMotion.attachPressBounce(btnMenu);
        UiMotion.attachPressBounce(btnRank);
        btnMenu.setOnClickListener(v -> {
            if (sound != null) {
                sound.playEffect("ui_back", 0.85f, 1.0f);
            }
            dialog.dismiss();
            finish();
            UiMotion.applyGameExit(this);
        });
        btnRank.setOnClickListener(v -> {
            if (sound != null) {
                sound.playEffect("ui_select", 0.9f, 1.0f);
            }
            dialog.dismiss();
            openRankAndFinish();
        });

        view.setAlpha(0f);
        view.setScaleX(0.90f);
        view.setScaleY(0.90f);
        dialog.show();
        view.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(260L)
                .setInterpolator(new DecelerateInterpolator(1.5f))
                .start();

        // 分数从 0 滚动到最终得分，提升结算仪式感
        ValueAnimator counter = ValueAnimator.ofInt(0, Math.max(0, score));
        counter.setDuration(score > 0 ? 680L : 100L);
        counter.setInterpolator(new DecelerateInterpolator(1.8f));
        counter.addUpdateListener(anim -> scoreView.setText(String.valueOf(anim.getAnimatedValue())));
        counter.start();
    }

    /**
     * 结算本局并返回主菜单（返回键 / 暂停菜单里选「返回主菜单」时调用）。
     * <p>
     * 「立刻结算」意味着不等飞机死掉，当前分数直接入库，
     * 用 {@link #scoreSaved} 保证不会重复写入。
     */
    private void settleAndFinish() {
        if (!isFinishing()) {
            if (!battleMode) {
                saveScore(world == null ? 0 : world.totalScore());
            }
        }
        finish();
        UiMotion.applyGameExit(this);
    }

    /**
     * 把本局成绩写入三层：
     * <ol>
     *   <li>{@link LocalStore}：本机最高分（用于皮肤解锁与「是否刷新纪录」提示）；</li>
     *   <li>本地 SQLite 排行榜：{@link ScoreDao#insert} 写入本局历史记录；</li>
     *   <li>云端排行榜：<b>仅当刷新该玩家在当前难度下的历史最高分时</b>才通过 {@link CloudRankApi} 异步上传；
     *       若当前断网，{@code synced} 保持 0，联网打开云端榜时自动补传。</li>
     * </ol>
     * 重复调用只会生效一次。
     */
    private void saveScore(int score) {
        if (scoreSaved) {
            return;
        }
        scoreSaved = true;
        String playerName = store.getPlayerName();
        long now = System.currentTimeMillis();

        int prevPlayerBest = scoreDao.queryBestScoreForPlayer(playerName, difficulty.name());
        newRecord = store.submitScore(difficulty, score);
        uploadedNewBest = score > 0 && score > prevPlayerBest;

        ScoreRecord record = new ScoreRecord(playerName, score, difficulty.name(), now);
        // 只有刷新个人最高分的记录才标记为待上传（0）；较低分直接标 1，绝不上传刷榜
        record.synced = uploadedNewBest ? 0 : 1;
        long id = scoreDao.insert(record);
        if (id == -1) {
            Log.e("GameActivity", "排行榜写入失败: " + score);
        }

        if (uploadedNewBest) {
            int bestAfter = store.getBestScore(difficulty);
            CloudRankApi.uploadBestScore(this, playerName, difficulty.name(), score, now,
                    (ok, updated, bestScore, msg) -> {
                        if (isFinishing() || isDestroyed() || dialogSubView == null) {
                            return;
                        }
                        if (ok) {
                            dialogSubView.setText("当前难度本机最高：" + bestAfter
                                    + " 分 · ☁ " + (updated ? "已上传云端最高分" : "云端已有更高纪录"));
                        } else {
                            dialogSubView.setText("当前难度本机最高：" + bestAfter
                                    + " 分 · 离线已暂存，联网自动补传");
                        }
                    });
        }
    }

    /** 打开排行榜页（带上本局难度），同时结束本页，避免返回时又回到结算框 */
    private void openRankAndFinish() {
        Intent intent = new Intent(this, RankActivity.class);
        intent.putExtra(RankActivity.EXTRA_DIFFICULTY, difficulty.name());
        startActivity(intent);
        UiMotion.applyPageEnter(this);
        finish();
    }

    // ---------------- 网络对战 ----------------

    /** 挂上会话回调、启动每秒上报、把初始对手信息画出来。 */
    private void setupBattle() {
        session.setListener(createBattleListener());
        refreshOpponentInfo();
        startBattleReporting();
    }

    private BattleSession.Listener createBattleListener() {
        return new BattleSession.Listener() {
            @Override
            public void onState(String youName, String oppName,
                                int youScore, int youHp, int oppScore, int oppHp) {
                refreshOpponentInfo(oppName, oppScore, oppHp);
            }

            @Override
            public void onOver(boolean win, int scoreA, int scoreB, String reason) {
                onBattleOver(win, scoreA, scoreB, reason);
            }

            @Override
            public void onOpponentLeft() {
                onBattleOpponentLeft();
            }

            @Override
            public void onError(String message) {
                Toast.makeText(GameActivity.this,
                        message == null ? "出错了" : message, Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onDisconnected() {
                Toast.makeText(GameActivity.this, "连接断开，正在重连…",
                        Toast.LENGTH_SHORT).show();
            }
        };
    }

    /**
     * 用主线程 Handler 定时检查并上报分数/血量（网络 IO 绝不放在渲染线程里）。
     * 每 200ms 检查一次，但<b>只有分数或血量变化才真正发送</b>（课件要求「分数变化即同步」），
     * 心跳由 BattleSession 自己负责，这里不重复发空包。
     */
    private void startBattleReporting() {
        reporterHandler = new Handler(Looper.getMainLooper());
        reporter = new Runnable() {
            @Override
            public void run() {
                if (session != null && world != null) {
                    int score = world.totalScore();
                    int hp = world.isGameOver() ? 0 : world.getHero(0).getHp();
                    if (score != lastReportedScore || hp != lastReportedHp) {
                        session.reportScore(score, hp);
                        lastReportedScore = score;
                        lastReportedHp = hp;
                    }
                }
                if (reporterHandler != null && reporter != null) {
                    reporterHandler.postDelayed(this, 200);
                }
            }
        };
        reporterHandler.post(reporter);
    }

    private void stopBattleReporting() {
        if (reporterHandler != null && reporter != null) {
            reporterHandler.removeCallbacks(reporter);
        }
    }

    private void refreshOpponentInfo() {
        refreshOpponentInfo(session.getOpponentName(), session.getOppScore(), session.getOppHp());
    }

    private void refreshOpponentInfo(String oppName, int oppScore, int oppHp) {
        if (gameView == null) {
            return;
        }
        if (oppName == null || oppName.isEmpty()) {
            gameView.setOpponentInfo("等待对手加入…");
        } else {
            gameView.setOpponentInfo("对手 " + oppName
                    + "　得分 " + oppScore
                    + "　生命 " + oppHp + "/" + HeroAircraft.MAX_HP);
        }
    }

    /** 本机阵亡：上报一次 hp=0 让服务端知道，然后等待服务端判定胜负。 */
    private void onBattleLocalGameOver(int score) {
        stopBattleReporting();
        if (session != null) {
            session.reportScore(score, 0);
        }
        if (gameView != null) {
            gameView.setOpponentInfo("你已阵亡 · 等待对手结束…");
        }
        Toast.makeText(this, "你已阵亡，等待对手结束…", Toast.LENGTH_LONG).show();
    }

    private void onBattleOver(boolean win, int scoreA, int scoreB, String reason) {
        stopBattleReporting();
        String mySlot = session == null ? null : session.getMySlot();
        int myScore = "A".equals(mySlot) ? scoreA : scoreB;
        int oppScore = "A".equals(mySlot) ? scoreB : scoreA;
        String opponent = session == null ? null : session.getOpponentName();
        String message = "你的得分：" + myScore
                + "\n对手" + (opponent == null || opponent.isEmpty() ? "" : "「" + opponent + "」")
                + "得分：" + oppScore
                + (reason == null || reason.isEmpty() ? "" : "\n（" + reason + "）");
        // 双方同分 = 平局（服务端 winner 为 null）
        String title = (scoreA == scoreB) ? "平局" : (win ? "你赢了！" : "你输了");
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setCancelable(false)
                .setPositiveButton("返回", (dialog, which) -> finish())
                .show();
    }

    private void onBattleOpponentLeft() {
        stopBattleReporting();
        new AlertDialog.Builder(this)
                .setTitle("对手已离开")
                .setMessage("对手掉线或退出，你获胜！")
                .setCancelable(false)
                .setPositiveButton("返回", (dialog, which) -> finish())
                .show();
    }

    /**
     * 主线程 Handler（实验三第 28–32 页）。
     * <p>
     * 两个细节：
     * <ol>
     *   <li>{@code super(Looper.getMainLooper())} —— 绑定到主线程的消息队列，
     *       这样 handleMessage 一定在主线程执行；</li>
     *   <li>写成静态内部类 + {@link WeakReference} —— 非静态内部类会隐式持有外部 Activity，
     *       一旦消息队列里还有未处理的消息，Activity 就无法被回收（内存泄漏）。</li>
     * </ol>
     */
    private static class GameHandler extends Handler {
        private final WeakReference<GameActivity> activityRef;

        GameHandler(GameActivity activity) {
            super(Looper.getMainLooper());
            this.activityRef = new WeakReference<>(activity);
        }

        @Override
        public void handleMessage(@NonNull Message msg) {
            GameActivity activity = activityRef.get();
            if (activity == null || activity.isFinishing()) {
                return;
            }
            switch (msg.what) {
                case MSG_GAME_OVER:
                    activity.showGameOverDialog(msg.arg1);
                    break;
                default:
                    break;
            }
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (gameView != null) {
            gameView.setPaused(true);
        }
        if (sound != null) {
            sound.pauseBgm();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (gameView != null) {
            gameView.setPaused(false);
        }
        if (sound != null && !world.isGameOver()) {
            sound.resumeBgm();
        }
    }

    @Override
    protected void onDestroy() {
        // 清掉还没处理的消息，避免 Handler 继续持有已销毁的 Activity
        handler.removeCallbacksAndMessages(null);
        if (gameView != null) {
            gameView.shutdown();
        }
        if (world != null) {
            world.stop();
        }
        if (sound != null) {
            sound.release();
        }
        if (scoreDao != null) {
            scoreDao.close();
        }
        if (battleMode) {
            stopBattleReporting();
            if (session != null) {
                // 通知服务端退出（若仍在局内）并关闭连接
                session.leave();
            }
        }
        super.onDestroy();
    }
}
