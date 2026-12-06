package edu.hitsz.aircraftwar.net;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.lang.reflect.Type;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import edu.hitsz.aircraftwar.data.LocalStore;
import edu.hitsz.aircraftwar.db.ScoreDao;
import edu.hitsz.aircraftwar.db.ScoreRecord;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * 云端排行榜 HTTP 客户端（OkHttp + Gson）。
 * <p>
 * 遵循实验五三条网络约束：
 * <ol>
 *   <li>全局复用一个 {@link OkHttpClient} 实例；</li>
 *   <li>所有网络请求均在子线程执行（{@code enqueue} / 后台单线程池），绝不阻塞主线程；</li>
 *   <li>所有 UI 回调统一通过主线程 {@link Handler} 切回 UI 线程执行。</li>
 * </ol>
 */
public final class CloudRankApi {

    private static final String TAG = "CloudRankApi";

    /** 默认指向 Android 模拟器宿主机 8080 端口（真机可在界面内改为局域网/公网地址） */
    public static final String DEFAULT_SERVER_URL = "http://10.0.2.2:8080";

    private static final MediaType JSON_TYPE =
            MediaType.parse("application/json; charset=utf-8");
    private static final Type RANK_LIST_TYPE =
            new TypeToken<List<CloudRankRecord>>() {
            }.getType();

    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .writeTimeout(6, TimeUnit.SECONDS)
            .build();

    private static final Gson GSON = new Gson();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService SYNC_EXECUTOR = Executors.newSingleThreadExecutor();

    public interface FetchCallback {
        void onSuccess(List<CloudRankRecord> records);

        void onError(String message);
    }

    public interface UploadCallback {
        void onResult(boolean success, boolean updated, int bestScore, String message);
    }

    private CloudRankApi() {
    }

    /** 读取并规范化云端服务器根地址（去掉末尾斜杠，缺协议头自动补 http://） */
    public static String resolveBaseUrl(Context context) {
        LocalStore store = new LocalStore(context);
        String saved = store.getRankServer();
        String raw = (saved == null || saved.isEmpty()) ? DEFAULT_SERVER_URL : saved;
        return normalizeBaseUrl(raw);
    }

    public static String normalizeBaseUrl(String raw) {
        if (raw == null) {
            return DEFAULT_SERVER_URL;
        }
        String url = raw.trim();
        if (url.isEmpty()) {
            return DEFAULT_SERVER_URL;
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            url = "http://" + url;
        }
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        return url;
    }

    public static boolean isValidBaseUrl(String raw) {
        HttpUrl parsed = HttpUrl.parse(normalizeBaseUrl(raw));
        return parsed != null && parsed.host() != null && !parsed.host().isEmpty();
    }

    /**
     * 拉取指定难度的云端排行榜（每名玩家仅展示最高分，由服务端按分数降序返回）。
     */
    public static void fetchRanks(Context context, String difficulty, int limit, FetchCallback callback) {
        String baseUrl = resolveBaseUrl(context);
        HttpUrl base = HttpUrl.parse(baseUrl + "/api/ranks");
        if (base == null) {
            postError(callback, "服务器地址格式无效：" + baseUrl);
            return;
        }
        HttpUrl url = base.newBuilder()
                .addQueryParameter("difficulty", difficulty)
                .addQueryParameter("limit", String.valueOf(limit))
                .build();

        Request request = new Request.Builder()
                .url(url)
                .get()
                .build();

        CLIENT.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(@NonNull Call call, @NonNull IOException e) {
                Log.w(TAG, "fetchRanks failed: " + e.getMessage());
                postError(callback, friendlyError(baseUrl, e));
            }

            @Override
            public void onResponse(@NonNull Call call, @NonNull Response response) throws IOException {
                try (ResponseBody body = response.body()) {
                    if (!response.isSuccessful() || body == null) {
                        postError(callback, "服务端返回错误 HTTP " + response.code());
                        return;
                    }
                    String json = body.string();
                    List<CloudRankRecord> list = GSON.fromJson(json, RANK_LIST_TYPE);
                    List<CloudRankRecord> safe = list == null ? Collections.emptyList() : list;
                    MAIN.post(() -> {
                        if (callback != null) {
                            callback.onSuccess(safe);
                        }
                    });
                } catch (Exception e) {
                    Log.w(TAG, "fetchRanks parse failed: " + e.getMessage());
                    postError(callback, "解析云端数据失败");
                }
            }
        });
    }

    /**
     * 上传单条最高分记录到云端；成功后自动把本地 SQLite 中该玩家同难度的较低/相等记录标为已同步。
     */
    public static void uploadBestScore(Context context, String name, String difficulty,
                                       int score, long timestamp, UploadCallback callback) {
        if (score <= 0) {
            postUpload(callback, false, false, 0, "0 分不上传");
            return;
        }
        Context app = context.getApplicationContext();
        String baseUrl = resolveBaseUrl(app);
        HttpUrl url = HttpUrl.parse(baseUrl + "/api/ranks");
        if (url == null) {
            postUpload(callback, false, false, 0, "服务器地址无效");
            return;
        }

        CloudRankRecord payload = new CloudRankRecord(
                name == null || name.trim().isEmpty() ? LocalStore.DEFAULT_PLAYER_NAME : name.trim(),
                difficulty,
                score,
                timestamp > 0 ? timestamp : System.currentTimeMillis());

        RequestBody body = RequestBody.create(GSON.toJson(payload), JSON_TYPE);
        Request request = new Request.Builder()
                .url(url)
                .post(body)
                .build();

        CLIENT.newCall(request).enqueue(new Callback() {
            @Override
            public void onFailure(@NonNull Call call, @NonNull IOException e) {
                Log.w(TAG, "uploadBestScore failed: " + e.getMessage());
                postUpload(callback, false, false, 0, friendlyError(baseUrl, e));
            }

            @Override
            public void onResponse(@NonNull Call call, @NonNull Response response) throws IOException {
                try (ResponseBody respBody = response.body()) {
                    if (!response.isSuccessful() || respBody == null) {
                        postUpload(callback, false, false, 0, "上传失败 HTTP " + response.code());
                        return;
                    }
                    String text = respBody.string();
                    boolean updated = true;
                    int bestScore = score;
                    try {
                        JsonObject obj = GSON.fromJson(text, JsonObject.class);
                        if (obj != null) {
                            if (obj.has("updated")) {
                                updated = obj.get("updated").getAsBoolean();
                            }
                            if (obj.has("bestScore")) {
                                bestScore = obj.get("bestScore").getAsInt();
                            }
                        }
                    } catch (Exception ignored) {
                        // 服务端已返回 200，按上传成功处理
                    }

                    markLocalSynced(app, payload.name, payload.difficulty, Math.max(score, bestScore));
                    postUpload(callback, true, updated, bestScore,
                            updated ? "已同步到云端排行榜" : "云端已有更高纪录");
                }
            }
        });
    }

    /**
     * 离线补传：把本地 SQLite 中尚未同步的「各玩家各难度最高分」批量上传到云端，
     * 全部完成后回调主线程（用于打开云端榜或点刷新时自动同步离线高分）。
     */
    public static void syncPendingBestScores(Context context, Runnable onDoneOnMain) {
        Context app = context.getApplicationContext();
        SYNC_EXECUTOR.execute(() -> {
            String baseUrl = resolveBaseUrl(app);
            HttpUrl url = HttpUrl.parse(baseUrl + "/api/ranks");
            if (url != null) {
                ScoreDao dao = new ScoreDao(app);
                try {
                    List<ScoreRecord> pending = dao.queryBestUnsyncedPerPlayerAndDifficulty();
                    for (ScoreRecord record : pending) {
                        if (record.score <= 0) {
                            continue;
                        }
                        CloudRankRecord payload = new CloudRankRecord(
                                record.name == null || record.name.trim().isEmpty()
                                        ? LocalStore.DEFAULT_PLAYER_NAME : record.name.trim(),
                                record.difficulty,
                                record.score,
                                record.createdAt > 0 ? record.createdAt : System.currentTimeMillis());
                        RequestBody body = RequestBody.create(GSON.toJson(payload), JSON_TYPE);
                        Request req = new Request.Builder().url(url).post(body).build();
                        try (Response resp = CLIENT.newCall(req).execute()) {
                            if (resp.isSuccessful()) {
                                dao.markSyncedUpTo(payload.name, payload.difficulty, payload.score);
                            } else {
                                break;
                            }
                        } catch (IOException e) {
                            Log.d(TAG, "syncPending stopped (offline): " + e.getMessage());
                            break;
                        }
                    }
                } finally {
                    dao.close();
                }
            }
            if (onDoneOnMain != null) {
                MAIN.post(onDoneOnMain);
            }
        });
    }

    private static void markLocalSynced(Context app, String name, String difficulty, int score) {
        ScoreDao dao = new ScoreDao(app);
        try {
            dao.markSyncedUpTo(name, difficulty, score);
        } finally {
            dao.close();
        }
    }

    private static void postError(FetchCallback callback, String message) {
        MAIN.post(() -> {
            if (callback != null) {
                callback.onError(message);
            }
        });
    }

    private static void postUpload(UploadCallback callback, boolean ok, boolean updated,
                                   int bestScore, String message) {
        if (callback == null) {
            return;
        }
        MAIN.post(() -> callback.onResult(ok, updated, bestScore, message));
    }

    private static String friendlyError(String baseUrl, IOException e) {
        String msg = e.getMessage() == null ? "" : e.getMessage();
        if (msg.contains("Failed to connect") || msg.contains("ECONNREFUSED")
                || msg.contains("timeout") || msg.contains("timed out")) {
            return "无法连接云端服务 (" + baseUrl + ")\n请确认 rank-server 已启动或点击右上角设置地址";
        }
        return "网络请求失败：" + (msg.isEmpty() ? e.getClass().getSimpleName() : msg);
    }
}
