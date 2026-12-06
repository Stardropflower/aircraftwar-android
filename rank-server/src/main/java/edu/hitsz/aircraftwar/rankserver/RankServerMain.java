package edu.hitsz.aircraftwar.rankserver;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonSyntaxException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 云端排行榜 HTTP 服务端（基于 JDK 内置 {@link HttpServer} + SQLite）。
 * <p>
 * 提供接口（对齐实验五课件第 16–18 页）：
 * <ul>
 *   <li>{@code GET  /api/health} —— 服务健康检查</li>
 *   <li>{@code GET  /api/ranks?difficulty=EASY&limit=100} —— 按难度拉取云端最高分榜（按分降序）</li>
 *   <li>{@code POST /api/ranks} —— 上传玩家得分，JSON：{@code {"name":"玩家","difficulty":"EASY","score":1200,"updatedAt":...}}；
 *       服务端仅在该分数高于玩家历史最高分时更新。</li>
 * </ul>
 */
public class RankServerMain {

    public static final int DEFAULT_PORT = 8080;
    public static final String DEFAULT_DB_FILE = "cloud_ranks.db";

    private static final Set<String> VALID_DIFFICULTIES =
            new HashSet<>(Arrays.asList("EASY", "NORMAL", "HARD"));

    private final HttpServer server;
    private final RankDatabase db;
    private final ExecutorService executor;
    private final Gson gson = new Gson();
    private final int port;

    public RankServerMain(int port, String dbPath) throws IOException, SQLException {
        this.db = new RankDatabase(dbPath);
        this.server = HttpServer.create(new InetSocketAddress(port), 0);
        this.port = this.server.getAddress().getPort();
        this.executor = Executors.newFixedThreadPool(8);
        this.server.setExecutor(this.executor);

        this.server.createContext("/api/health", this::handleHealth);
        this.server.createContext("/api/ranks", this::handleRanks);
    }

    public void start() {
        server.start();
    }

    public void stop() {
        server.stop(0);
        executor.shutdownNow();
        try {
            db.close();
        } catch (SQLException ignored) {
            // ignore
        }
    }

    public int getPort() {
        return port;
    }

    private void handleHealth(HttpExchange ex) throws IOException {
        addCorsHeaders(ex);
        if ("OPTIONS".equalsIgnoreCase(ex.getRequestMethod())) {
            ex.sendResponseHeaders(204, -1);
            ex.close();
            return;
        }
        JsonObject resp = new JsonObject();
        resp.addProperty("status", "ok");
        resp.addProperty("database", "sqlite");
        resp.addProperty("port", port);
        replyJson(ex, 200, gson.toJson(resp));
    }

    private void handleRanks(HttpExchange ex) throws IOException {
        addCorsHeaders(ex);
        String method = ex.getRequestMethod();
        if ("OPTIONS".equalsIgnoreCase(method)) {
            ex.sendResponseHeaders(204, -1);
            ex.close();
            return;
        }
        try {
            if ("POST".equalsIgnoreCase(method)) {
                handlePostRank(ex);
            } else if ("GET".equalsIgnoreCase(method)) {
                handleGetRanks(ex);
            } else {
                replyError(ex, 405, "Method Not Allowed");
            }
        } catch (SQLException e) {
            e.printStackTrace();
            replyError(ex, 500, "Database error: " + e.getMessage());
        } catch (Exception e) {
            e.printStackTrace();
            replyError(ex, 500, "Internal error: " + e.getMessage());
        }
    }

    private void handlePostRank(HttpExchange ex) throws IOException, SQLException {
        String body = readBody(ex.getRequestBody());
        RankEntry req;
        try {
            req = gson.fromJson(body, RankEntry.class);
        } catch (JsonSyntaxException e) {
            replyError(ex, 400, "Invalid JSON");
            return;
        }
        if (req == null || req.name == null || req.name.trim().isEmpty()) {
            replyError(ex, 400, "Missing player name");
            return;
        }
        String name = req.name.trim();
        if (name.length() > 16) {
            name = name.substring(0, 16);
        }
        String difficulty = req.difficulty == null ? "EASY" : req.difficulty.trim().toUpperCase();
        if (!VALID_DIFFICULTIES.contains(difficulty)) {
            replyError(ex, 400, "Invalid difficulty: " + difficulty);
            return;
        }
        if (req.score < 0) {
            replyError(ex, 400, "Score must be non-negative");
            return;
        }
        long ts = req.updatedAt > 0 ? req.updatedAt : System.currentTimeMillis();

        RankDatabase.UpsertResult result = db.upsertBestScore(name, difficulty, req.score, ts);
        System.out.printf("[POST /api/ranks] %s | %s | score=%d | updated=%s (best=%d)%n",
                name, difficulty, req.score, result.updated, result.bestScore);

        JsonObject resp = new JsonObject();
        resp.addProperty("code", 200);
        resp.addProperty("updated", result.updated);
        resp.addProperty("bestScore", result.bestScore);
        resp.addProperty("name", name);
        resp.addProperty("difficulty", difficulty);
        replyJson(ex, 200, gson.toJson(resp));
    }

    private void handleGetRanks(HttpExchange ex) throws IOException, SQLException {
        Map<String, String> params = parseQuery(ex.getRequestURI().getRawQuery());
        String difficulty = params.get("difficulty");
        if (difficulty != null && !difficulty.isEmpty()) {
            difficulty = difficulty.trim().toUpperCase();
            if (!VALID_DIFFICULTIES.contains(difficulty)) {
                replyError(ex, 400, "Invalid difficulty: " + difficulty);
                return;
            }
        }
        int limit = RankDatabase.DEFAULT_LIMIT;
        String limitParam = params.get("limit");
        if (limitParam != null && !limitParam.isEmpty()) {
            try {
                limit = Integer.parseInt(limitParam);
            } catch (NumberFormatException ignored) {
                limit = RankDatabase.DEFAULT_LIMIT;
            }
        }
        List<RankEntry> ranks = db.queryTop(difficulty, limit);
        replyJson(ex, 200, gson.toJson(ranks));
    }

    private static void addCorsHeaders(HttpExchange ex) {
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        ex.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        ex.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, OPTIONS");
        ex.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type");
    }

    private static String readBody(InputStream in) throws IOException {
        byte[] bytes = in.readAllBytes();
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static Map<String, String> parseQuery(String rawQuery) {
        Map<String, String> map = new HashMap<>();
        if (rawQuery == null || rawQuery.isEmpty()) {
            return map;
        }
        for (String pair : rawQuery.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                String k = URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8);
                String v = URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                map.put(k, v);
            }
        }
        return map;
    }

    private void replyError(HttpExchange ex, int status, String message) throws IOException {
        JsonObject err = new JsonObject();
        err.addProperty("code", status);
        err.addProperty("error", message);
        replyJson(ex, status, gson.toJson(err));
    }

    private static void replyJson(HttpExchange ex, int status, String json) throws IOException {
        byte[] data = json.getBytes(StandardCharsets.UTF_8);
        ex.sendResponseHeaders(status, data.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(data);
        }
    }

    public static void main(String[] args) throws Exception {
        int port = DEFAULT_PORT;
        String dbPath = DEFAULT_DB_FILE;

        String envPort = System.getenv("PORT");
        if (envPort != null && !envPort.isEmpty()) {
            port = Integer.parseInt(envPort.trim());
        }
        if (args.length >= 1) {
            port = Integer.parseInt(args[0].trim());
        }
        if (args.length >= 2) {
            dbPath = args[1].trim();
        }

        RankServerMain app = new RankServerMain(port, dbPath);
        Runtime.getRuntime().addShutdownHook(new Thread(app::stop));
        app.start();

        System.out.println("========================================");
        System.out.println(" 飞机大战云端排行榜服务端已启动！");
        System.out.println(" HTTP 监听: http://0.0.0.0:" + app.getPort());
        System.out.println(" 数据库文件: " + dbPath + " (SQLite)");
        System.out.println(" 接口: GET/POST /api/ranks | GET /api/health");
        System.out.println("========================================");
    }
}
