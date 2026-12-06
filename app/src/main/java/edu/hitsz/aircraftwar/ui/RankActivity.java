package edu.hitsz.aircraftwar.ui;

import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;

import java.util.ArrayList;
import java.util.List;

import edu.hitsz.aircraftwar.R;
import edu.hitsz.aircraftwar.audio.UiSound;
import edu.hitsz.aircraftwar.core.data.Difficulty;
import edu.hitsz.aircraftwar.data.LocalStore;
import edu.hitsz.aircraftwar.db.ScoreDao;
import edu.hitsz.aircraftwar.db.ScoreRecord;
import edu.hitsz.aircraftwar.net.CloudRankApi;
import edu.hitsz.aircraftwar.net.CloudRankRecord;
import edu.hitsz.aircraftwar.ui.visual.StarfieldView;

/**
 * 排行榜页面（本地 SQLite 榜 + 云端 HTTP 最高分榜）。
 * <p>
 * <ul>
 *   <li>本地排行：展示本机所有对局历史（SQLite），支持按难度筛选与行末删除；</li>
 *   <li>云端排行：通过 OkHttp 从 Java 服务端拉取各难度下<b>每名玩家的最高分</b>，
 *       并在进入/刷新时自动把本机未上传的离线最高分补传到云端。</li>
 * </ul>
 */
public class RankActivity extends AppCompatActivity {

    /** 从外部指定初始难度（游戏结算页「查看排行榜」会带过来） */
    public static final String EXTRA_DIFFICULTY = "difficulty";

    private ScoreDao dao;
    private LocalStore store;
    private RankAdapter adapter;

    private ListView listView;
    private View loadingBox;
    private View emptyBox;
    private TextView emptyIcon;
    private TextView emptyView;
    private View retryButton;
    private TextView summaryView;
    private TextView headerScoreView;
    private View headerRow;

    private View refreshCloudButton;
    private View cloudServerBar;
    private TextView cloudStatusView;

    private String currentDifficulty;
    private boolean cloudMode = false;
    /** 请求版本号：快速切换难度/模式时丢弃过期网络回调，避免列表错乱 */
    private int requestSeq = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        FrameLayout container = new FrameLayout(this);
        container.setBackgroundColor(0xFF0B0F17);
        container.addView(new StarfieldView(this), new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        View content = getLayoutInflater().inflate(R.layout.activity_rank, container, false);
        content.setBackgroundColor(0x00000000);
        container.addView(content, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(container);
        UiInsets.applySystemBars(findViewById(R.id.root_rank));

        dao = new ScoreDao(this);
        store = new LocalStore(this);
        currentDifficulty = readDifficulty();

        View btnBack = findViewById(R.id.btn_back);
        UiMotion.attachPressBounce(btnBack);
        btnBack.setOnClickListener(v -> finishWithMotion());

        refreshCloudButton = findViewById(R.id.btn_refresh_cloud);
        UiMotion.attachPressBounce(refreshCloudButton);
        refreshCloudButton.setOnClickListener(v -> {
            UiSound.playClick(this);
            loadCloudScores(true);
        });

        cloudServerBar = findViewById(R.id.bar_cloud_server);
        cloudStatusView = findViewById(R.id.tv_cloud_status);
        View btnCloudConfig = findViewById(R.id.btn_cloud_config);
        UiMotion.attachPressBounce(btnCloudConfig);
        btnCloudConfig.setOnClickListener(v -> {
            UiSound.playClick(this);
            showServerConfigDialog();
        });

        View btnLocal = findViewById(R.id.btn_source_local);
        View btnCloud = findViewById(R.id.btn_source_cloud);
        UiMotion.attachPressBounce(btnLocal);
        UiMotion.attachPressBounce(btnCloud);
        btnLocal.setOnClickListener(v -> switchSource(false));
        btnCloud.setOnClickListener(v -> switchSource(true));

        listView = findViewById(R.id.lv_rank);
        loadingBox = findViewById(R.id.box_loading);
        emptyBox = findViewById(R.id.tv_empty_box);
        emptyIcon = findViewById(R.id.tv_empty_icon);
        emptyView = findViewById(R.id.tv_empty);
        retryButton = findViewById(R.id.btn_empty_retry);
        summaryView = findViewById(R.id.tv_summary);
        headerScoreView = findViewById(R.id.tv_header_score);
        headerRow = findViewById(R.id.row_table_header);

        UiMotion.attachPressBounce(retryButton);
        retryButton.setOnClickListener(v -> {
            UiSound.playClick(this);
            loadCloudScores(true);
        });

        adapter = new RankAdapter(this, this::confirmDelete);
        listView.setAdapter(adapter);

        View tabEasy = findViewById(R.id.btn_tab_easy);
        View tabNormal = findViewById(R.id.btn_tab_normal);
        View tabHard = findViewById(R.id.btn_tab_hard);
        UiMotion.attachPressBounce(tabEasy);
        UiMotion.attachPressBounce(tabNormal);
        UiMotion.attachPressBounce(tabHard);

        tabEasy.setOnClickListener(v -> switchDifficulty(Difficulty.EASY));
        tabNormal.setOnClickListener(v -> switchDifficulty(Difficulty.NORMAL));
        tabHard.setOnClickListener(v -> switchDifficulty(Difficulty.HARD));

        updateSourceTabs();
        updateDifficultyTabs();
        loadCurrentBoard(true);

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

    private String readDifficulty() {
        String extra = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_DIFFICULTY);
        if (extra != null) {
            try {
                return Difficulty.valueOf(extra).name();
            } catch (IllegalArgumentException ignored) {
                // ignore
            }
        }
        return Difficulty.EASY.name();
    }

    private void switchSource(boolean toCloud) {
        if (cloudMode == toCloud) {
            return;
        }
        UiSound.playClick(this);
        cloudMode = toCloud;
        requestSeq++;
        updateSourceTabs();
        loadCurrentBoard(true);
    }

    private void updateSourceTabs() {
        findViewById(R.id.btn_source_local).setBackgroundResource(
                cloudMode ? R.drawable.bg_tab_idle : R.drawable.bg_tab_normal);
        findViewById(R.id.btn_source_cloud).setBackgroundResource(
                cloudMode ? R.drawable.bg_tab_normal : R.drawable.bg_tab_idle);

        refreshCloudButton.setVisibility(cloudMode ? View.VISIBLE : View.INVISIBLE);
        cloudServerBar.setVisibility(cloudMode ? View.VISIBLE : View.GONE);
        headerScoreView.setText(cloudMode ? "最高分" : "得分");

        // 云端模式隐藏删除列，表头右边距收窄对齐分数字段
        float d = getResources().getDisplayMetrics().density;
        headerRow.setPadding(
                Math.round(28 * d), Math.round(2 * d),
                Math.round((cloudMode ? 24 : 58) * d), Math.round(8 * d));

        updateCloudServerLabel();
    }

    private void updateCloudServerLabel() {
        cloudStatusView.setText("云端服务 · " + CloudRankApi.resolveBaseUrl(this));
    }

    /** 高亮当前选中的难度标签 */
    private void updateDifficultyTabs() {
        findViewById(R.id.btn_tab_easy).setBackgroundResource(
                Difficulty.EASY.name().equals(currentDifficulty)
                        ? R.drawable.bg_tab_easy : R.drawable.bg_tab_idle);
        findViewById(R.id.btn_tab_normal).setBackgroundResource(
                Difficulty.NORMAL.name().equals(currentDifficulty)
                        ? R.drawable.bg_tab_normal : R.drawable.bg_tab_idle);
        findViewById(R.id.btn_tab_hard).setBackgroundResource(
                Difficulty.HARD.name().equals(currentDifficulty)
                        ? R.drawable.bg_tab_hard : R.drawable.bg_tab_idle);
    }

    /** 切换难度标签：播点击音 + 切高亮 + 刷新对应榜单 */
    private void switchDifficulty(Difficulty difficulty) {
        if (difficulty.name().equals(currentDifficulty)) {
            return;
        }
        UiSound.playClick(this);
        currentDifficulty = difficulty.name();
        requestSeq++;
        updateDifficultyTabs();
        loadCurrentBoard(true);
    }

    private void loadCurrentBoard(boolean animate) {
        if (cloudMode) {
            loadCloudScores(animate);
        } else {
            loadLocalScores(animate);
        }
    }

    // ---------------- 本地排行榜（SQLite） ----------------

    private void loadLocalScores(boolean animate) {
        loadingBox.setVisibility(View.GONE);
        retryButton.setVisibility(View.GONE);
        emptyIcon.setText("✦");
        emptyView.setText("该难度还没有战绩\n去打一局留下纪录吧");

        List<ScoreRecord> records = dao.queryByDifficulty(currentDifficulty);
        adapter.setDisplayMode(false, store.getPlayerName());
        adapter.submit(records);

        boolean empty = records.isEmpty();
        emptyBox.setVisibility(empty ? View.VISIBLE : View.GONE);
        listView.setVisibility(empty ? View.GONE : View.VISIBLE);

        if (animate) {
            animateFadeIn(empty ? emptyBox : listView);
        }

        int best = empty ? 0 : records.get(0).score;
        summaryView.setText(empty
                ? "本地该难度还没有记录"
                : "本地共 " + records.size() + " 条 · 最高 " + best + " 分（最多显示 " + ScoreDao.TOP_LIMIT + " 条）");
    }

    // ---------------- 云端排行榜（HTTP + SQLite 服务端） ----------------

    private void loadCloudScores(boolean animate) {
        final int seq = ++requestSeq;
        final String targetDifficulty = currentDifficulty;
        updateCloudServerLabel();

        listView.setVisibility(View.GONE);
        emptyBox.setVisibility(View.GONE);
        loadingBox.setVisibility(View.VISIBLE);
        summaryView.setText("正在同步本机最高分并拉取云端排行…");

        // 先尝试把本机离线未上传的最高分补传，再拉取最新云端榜
        CloudRankApi.syncPendingBestScores(this, () -> {
            if (isFinishing() || isDestroyed() || !cloudMode || seq != requestSeq) {
                return;
            }
            CloudRankApi.fetchRanks(this, targetDifficulty, ScoreDao.TOP_LIMIT,
                    new CloudRankApi.FetchCallback() {
                        @Override
                        public void onSuccess(List<CloudRankRecord> cloudRecords) {
                            if (isFinishing() || isDestroyed() || !cloudMode || seq != requestSeq) {
                                return;
                            }
                            renderCloudSuccess(cloudRecords, animate);
                        }

                        @Override
                        public void onError(String message) {
                            if (isFinishing() || isDestroyed() || !cloudMode || seq != requestSeq) {
                                return;
                            }
                            renderCloudError(message);
                        }
                    });
        });
    }

    private void renderCloudSuccess(List<CloudRankRecord> cloudRecords, boolean animate) {
        loadingBox.setVisibility(View.GONE);
        retryButton.setVisibility(View.GONE);

        String myName = store.getPlayerName();
        List<ScoreRecord> list = new ArrayList<>(cloudRecords.size());
        int myRank = -1;
        for (int i = 0; i < cloudRecords.size(); i++) {
            ScoreRecord sr = cloudRecords.get(i).toScoreRecord();
            list.add(sr);
            if (myRank == -1 && myName.equals(sr.name)) {
                myRank = i + 1;
            }
        }

        adapter.setDisplayMode(true, myName);
        adapter.submit(list);

        boolean empty = list.isEmpty();
        emptyIcon.setText("☁");
        emptyView.setText("云端该难度暂无玩家上榜\n快去打一局抢占榜首吧");
        emptyBox.setVisibility(empty ? View.VISIBLE : View.GONE);
        listView.setVisibility(empty ? View.GONE : View.VISIBLE);

        if (animate) {
            animateFadeIn(empty ? emptyBox : listView);
        }

        if (empty) {
            summaryView.setText("云端已连接 · 该难度暂无记录（仅上传每名玩家的最高分）");
        } else {
            int topScore = list.get(0).score;
            String myHint = myRank > 0 ? " · 你排第 " + myRank + " 名" : "";
            summaryView.setText("云端共 " + list.size() + " 名玩家 · 榜首 " + topScore + " 分" + myHint);
        }
    }

    private void renderCloudError(String message) {
        loadingBox.setVisibility(View.GONE);
        listView.setVisibility(View.GONE);
        emptyIcon.setText("⚠");
        emptyView.setText(message);
        retryButton.setVisibility(View.VISIBLE);
        emptyBox.setVisibility(View.VISIBLE);
        animateFadeIn(emptyBox);
        summaryView.setText("云端暂不可用 · 可切换「本地排行」离线查看");
    }

    private void animateFadeIn(View target) {
        target.setAlpha(0f);
        target.setTranslationY(18f * getResources().getDisplayMetrics().density);
        target.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(240L)
                .setInterpolator(new DecelerateInterpolator(1.5f))
                .start();
    }

    // ---------------- 云端服务器配置弹窗 ----------------

    private void showServerConfigDialog() {
        View view = getLayoutInflater().inflate(R.layout.dialog_server_config, null);
        EditText input = view.findViewById(R.id.et_rank_server);
        input.setText(CloudRankApi.resolveBaseUrl(this));
        input.setSelection(input.getText().length());

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(view)
                .create();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }

        View btnReset = view.findViewById(R.id.btn_server_reset);
        View btnCancel = view.findViewById(R.id.btn_server_cancel);
        View btnSave = view.findViewById(R.id.btn_server_save);
        UiMotion.attachPressBounce(btnReset);
        UiMotion.attachPressBounce(btnCancel);
        UiMotion.attachPressBounce(btnSave);

        btnReset.setOnClickListener(v -> {
            UiSound.playClick(this);
            input.setText(CloudRankApi.DEFAULT_SERVER_URL);
            input.setSelection(input.getText().length());
        });
        btnCancel.setOnClickListener(v -> {
            UiSound.playBack(this);
            dialog.dismiss();
        });
        btnSave.setOnClickListener(v -> {
            String raw = input.getText().toString().trim();
            if (!CloudRankApi.isValidBaseUrl(raw)) {
                UiSound.playLocked(this);
                UiMotion.shake(input);
                Toast.makeText(this, "请输入合法的 HTTP 地址，例如 http://10.0.2.2:8080", Toast.LENGTH_SHORT).show();
                return;
            }
            UiSound.playSelect(this);
            store.setRankServer(CloudRankApi.normalizeBaseUrl(raw));
            dialog.dismiss();
            updateCloudServerLabel();
            if (cloudMode) {
                loadCloudScores(true);
            }
        });

        view.setAlpha(0f);
        view.setScaleX(0.92f);
        view.setScaleY(0.92f);
        dialog.show();
        view.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(200L)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    // ---------------- 本地记录删除确认 ----------------

    private void confirmDelete(ScoreRecord record) {
        UiSound.playClick(this);
        View view = getLayoutInflater().inflate(R.layout.dialog_confirm, null);
        TextView msg = view.findViewById(R.id.tv_confirm_msg);
        msg.setText("确定删除本地记录「" + record.name + "」的 " + record.score + " 分吗？删除后无法恢复。");

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(view)
                .create();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }

        View btnCancel = view.findViewById(R.id.btn_confirm_cancel);
        View btnOk = view.findViewById(R.id.btn_confirm_ok);
        UiMotion.attachPressBounce(btnCancel);
        UiMotion.attachPressBounce(btnOk);

        btnCancel.setOnClickListener(v -> {
            UiSound.playBack(this);
            dialog.dismiss();
        });
        btnOk.setOnClickListener(v -> {
            UiSound.playSelect(this);
            dialog.dismiss();
            int rows = dao.deleteById(record.id);
            if (rows > 0) {
                Toast.makeText(this, "已删除", Toast.LENGTH_SHORT).show();
            }
            loadLocalScores(false);
        });

        view.setAlpha(0f);
        view.setScaleX(0.92f);
        view.setScaleY(0.92f);
        dialog.show();
        view.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(200L)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    @Override
    protected void onDestroy() {
        if (dao != null) {
            dao.close();
        }
        super.onDestroy();
    }
}
