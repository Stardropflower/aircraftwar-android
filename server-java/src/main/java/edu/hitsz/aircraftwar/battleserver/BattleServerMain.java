package edu.hitsz.aircraftwar.battleserver;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 飞机大战 · 网络对战服务端（比分竞赛）。
 *
 * <p>按实验五课件要求，用 <b>Java {@link ServerSocket} 监听 8888</b>，
 * 每客户端一线程，<b>一行一帧 JSON</b>（{@code println} 发、{@code readLine} 收）。
 * 这是从 {@code server/server.js}（Node.js + WebSocket 版）平移过来的等价实现，
 * 协议字段与客户端 {@code net/BattleProtocol.java} 一一对应，业务逻辑不变。
 *
 * <p>玩法：两名玩家凭 6 位房间码进入同一局，各自在本地跑关卡，
 * 上报分数/血量；<b>双方阵亡则对战结束</b>，比分高者胜，胜负由服务端权威判定。
 * 服务端职责（课件第 5 页）：① 配对开局 ② 消息转发 ③ 结算裁决。
 *
 * <p>运行：{@code java -jar aircraftwar-battle-server-1.0.0-all.jar 8888}
 * （或直接 {@code gradle run}）。
 */
public class BattleServerMain {

    private static final int DEFAULT_PORT = 8888;
    private static final String CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"; // 排除 O/0/I/1
    private static final int CODE_LENGTH = 6;
    private static final long DISCONNECT_GRACE_MS = 60_000L;   // 断线保留 60 秒
    private static final long HEARTBEAT_TIMEOUT_MS = 30_000L;  // 30 秒没动静判掉线
    private static final long ROOM_TTL_MS = 30 * 60_000L;      // 房间最长存活 30 分钟
    private static final long CLEANUP_DELAY_MS = 3_000L;       // 结束后延迟销毁

    /** 房间表：code -> room */
    private static final Map<String, Room> ROOMS = new ConcurrentHashMap<>();
    private static final Gson GSON = new Gson();
    private static final Random RANDOM = new SecureRandom();
    private static final ScheduledExecutorService SCHEDULER = Executors.newScheduledThreadPool(2);

    public static void main(String[] args) throws IOException {
        int port = DEFAULT_PORT;
        if (args.length >= 1) {
            try {
                port = Integer.parseInt(args[0].trim());
            } catch (NumberFormatException ignored) {
                // 用默认端口
            }
        }

        ServerSocket server = new ServerSocket(port);
        System.out.println("========================================");
        System.out.println(" 飞机大战对战服务端已启动！");
        System.out.println(" TCP 监听: 0.0.0.0:" + port);
        System.out.println(" 协议: 一行一帧 JSON（println 发 / readLine 收）");
        System.out.println("========================================");

        // 每 15 秒扫一次：超时房间销毁 + 掉线玩家走 60 秒重连宽限
        SCHEDULER.scheduleAtFixedRate(BattleServerMain::sweep, 15, 15, TimeUnit.SECONDS);

        while (true) {
            Socket socket = server.accept();
            ClientHandler handler = new ClientHandler(socket);
            Thread t = new Thread(handler, "battle-client");
            t.setDaemon(true);
            t.start();
        }
    }

    // ---------------------------------------------------------------------------
    // 消息分发
    // ---------------------------------------------------------------------------

    private static void dispatch(ClientHandler h, JsonObject msg) {
        if (msg == null || !msg.has("type")) {
            return;
        }
        String type = msg.get("type").getAsString();
        switch (type) {
            case "create":
                handleCreate(h, msg);
                break;
            case "join":
                handleJoin(h, msg);
                break;
            case "score":
                handleScore(h, msg);
                break;
            case "leave":
                handleLeave(h);
                break;
            case "ping":
                h.send(typed("pong"));
                break;
            default:
                break;
        }
    }

    // ---------------------------------------------------------------------------
    // 建房 / 进房
    // ---------------------------------------------------------------------------

    private static void handleCreate(ClientHandler h, JsonObject msg) {
        String name = cleanName(str(msg, "name"));
        String difficulty = (str(msg, "difficulty") == null ? "NORMAL" : str(msg, "difficulty")).toUpperCase();
        int target = clampInt(integer(msg, "target", 5000), 100, 1_000_000);

        String code = generateCode();
        Player player = new Player(name, h);
        Room room = new Room(code, difficulty, target, player);
        ROOMS.put(code, room);
        h.room = room;
        h.slot = "A";

        sendJoined(room, "A");
        System.out.println("房间创建：" + code + " 难度 " + difficulty + " 目标 " + target + " 房主 " + name);
    }

    private static void handleJoin(ClientHandler h, JsonObject msg) {
        String code = (str(msg, "room") == null ? "" : str(msg, "room")).toUpperCase();
        Room room = ROOMS.get(code);
        if (room == null) {
            sendError(h, "房间不存在");
            return;
        }
        if (room.ended) {
            sendError(h, "房间已结束");
            return;
        }
        String name = cleanName(str(msg, "name"));

        // 1) 断线重连：名字和某个槽位一致，且该槽位当前处于断开状态
        if (room.a != null && room.a.name.equals(name) && !room.a.connected) {
            resume(room, "A", h);
            return;
        }
        if (room.b != null && room.b.name.equals(name) && !room.b.connected) {
            resume(room, "B", h);
            return;
        }

        // 2) 新玩家：找空槽位
        if (room.a == null) {
            assignSlot(room, "A", name, h);
            return;
        }
        if (room.b == null) {
            assignSlot(room, "B", name, h);
            return;
        }

        sendError(h, "房间已满");
    }

    private static void assignSlot(Room room, String slot, String name, ClientHandler h) {
        Player player = new Player(name, h);
        if ("A".equals(slot)) {
            room.a = player;
        } else {
            room.b = player;
        }
        h.room = room;
        h.slot = slot;
        sendJoined(room, slot);
        broadcastState(room);
        System.out.println("房间 " + room.code + " " + slot + " 加入：" + name);
    }

    private static void resume(Room room, String slot, ClientHandler h) {
        Player player = "A".equals(slot) ? room.a : room.b;
        player.handler = h;
        player.connected = true;
        player.lastSeen = System.currentTimeMillis();
        h.room = room;
        h.slot = slot;
        sendJoined(room, slot);
        broadcastState(room); // 补发当前 state
        System.out.println("房间 " + room.code + " " + slot + " 重连：" + player.name);
    }

    // ---------------------------------------------------------------------------
    // 分数上报与胜负判定
    // ---------------------------------------------------------------------------

    private static void handleScore(ClientHandler h, JsonObject msg) {
        Room room = h.room;
        String slot = h.slot;
        if (room == null || slot == null || room.ended) {
            return;
        }
        Player player = "A".equals(slot) ? room.a : room.b;
        if (player == null || player.handler != h) {
            return;
        }

        player.score = Math.max(player.score, clampInt(integer(msg, "score", player.score), 0, 1_000_000_000));
        player.hp = clampInt(integer(msg, "hp", player.hp), 0, 1_000_000_000);
        player.lastSeen = System.currentTimeMillis();

        checkWin(room, slot);
        if (!room.ended) {
            broadcastState(room); // 已经判出胜负就不要再广播 state
        }
    }

    private static void checkWin(Room room, String slot) {
        if (room.ended) {
            return;
        }
        Player a = room.a;
        Player b = room.b;

        // 1) 双方都阵亡 → 比分高者胜（课件第 4 页要求的主路径；平局 winner 为 null）
        if (a != null && b != null && a.hp <= 0 && b.hp <= 0) {
            if (a.score > b.score) {
                declareOver(room, "A", "双方阵亡，比分判胜");
            } else if (b.score > a.score) {
                declareOver(room, "B", "双方阵亡，比分判胜");
            } else {
                declareOver(room, null, "平局");
            }
            return;
        }

        // 2) 任一方达到目标分 → 直接判胜（可选模式，只有没触发「双方阵亡」时才生效）
        Player player = "A".equals(slot) ? a : b;
        if (player != null && player.score >= room.target) {
            declareOver(room, slot, "达到目标分");
        }
    }

    private static void declareOver(Room room, String winner, String reason) {
        if (room.ended) {
            return;
        }
        room.ended = true;
        JsonObject msg = json();
        msg.addProperty("type", "over");
        msg.addProperty("winner", winner == null ? "" : winner);
        msg.addProperty("scoreA", room.a == null ? 0 : room.a.score);
        msg.addProperty("scoreB", room.b == null ? 0 : room.b.score);
        msg.addProperty("reason", reason == null ? "" : reason);
        sendToPlayer(room.a, msg);
        sendToPlayer(room.b, msg);
        System.out.println("房间 " + room.code + " 结束：" + (winner == null ? "平局" : winner + " 胜") + "（" + reason + "）");
        scheduleCleanup(room, CLEANUP_DELAY_MS);
    }

    // ---------------------------------------------------------------------------
    // 离开 / 掉线
    // ---------------------------------------------------------------------------

    private static void handleLeave(ClientHandler h) {
        Room room = h.room;
        String slot = h.slot;
        if (room == null || slot == null || room.ended) {
            return;
        }
        Player other = "A".equals(slot) ? room.b : room.a;
        if (other != null && other.connected) {
            other.handler.send(typed("opponent_left"));
        }
        room.ended = true;
        System.out.println("房间 " + room.code + " " + slot + " 主动离开");
        scheduleCleanup(room, CLEANUP_DELAY_MS);
    }

    private static void onDisconnect(ClientHandler h) {
        Room room = h.room;
        String slot = h.slot;
        if (room == null || slot == null || room.ended) {
            return;
        }
        Player player = "A".equals(slot) ? room.a : room.b;
        if (player == null || player.handler != h) {
            return;
        }

        player.connected = false;
        System.out.println("房间 " + room.code + " " + slot + " 掉线，进入 60 秒重连宽限期");

        // 60 秒内没重连 → 对手判胜（对手若还连着），否则销毁房间
        SCHEDULER.schedule(() -> {
            if (room.ended) {
                return;
            }
            Player p = "A".equals(slot) ? room.a : room.b;
            if (p == null || p.connected) {
                return; // 已重连
            }
            Player other = "A".equals(slot) ? room.b : room.a;
            if (other != null && other.connected) {
                other.handler.send(typed("opponent_left"));
                room.ended = true;
                System.out.println("房间 " + room.code + " " + slot + " 超时未重连，对手判胜");
                scheduleCleanup(room, CLEANUP_DELAY_MS);
            } else {
                destroyRoom(room);
            }
        }, DISCONNECT_GRACE_MS, TimeUnit.MILLISECONDS);
    }

    // ---------------------------------------------------------------------------
    // 心跳清理（每 15s 扫一次）
    // ---------------------------------------------------------------------------

    private static void sweep() {
        long now = System.currentTimeMillis();
        for (Room room : ROOMS.values()) {
            // 超时房间销毁
            if (now - room.createdAt > ROOM_TTL_MS) {
                destroyRoom(room);
                continue;
            }
            // 已连接的玩家超过 30s 没任何消息 → 判掉线（走 60s 宽限期）
            for (String slot : new String[]{"A", "B"}) {
                Player p = "A".equals(slot) ? room.a : room.b;
                if (p != null && p.connected && now - p.lastSeen > HEARTBEAT_TIMEOUT_MS) {
                    p.connected = false;
                    final String s = slot;
                    final Room r = room;
                    SCHEDULER.schedule(() -> {
                        if (r.ended) {
                            return;
                        }
                        Player pp = "A".equals(s) ? r.a : r.b;
                        if (pp == null || pp.connected) {
                            return;
                        }
                        Player other = "A".equals(s) ? r.b : r.a;
                        if (other != null && other.connected) {
                            other.handler.send(typed("opponent_left"));
                            r.ended = true;
                            scheduleCleanup(r, CLEANUP_DELAY_MS);
                        } else {
                            destroyRoom(r);
                        }
                    }, DISCONNECT_GRACE_MS, TimeUnit.MILLISECONDS);
                }
            }
        }
    }

    // ---------------------------------------------------------------------------
    // 工具函数
    // ---------------------------------------------------------------------------

    private static String generateCode() {
        String code;
        do {
            StringBuilder sb = new StringBuilder(CODE_LENGTH);
            for (int i = 0; i < CODE_LENGTH; i++) {
                sb.append(CODE_ALPHABET.charAt(RANDOM.nextInt(CODE_ALPHABET.length())));
            }
            code = sb.toString();
        } while (ROOMS.containsKey(code));
        return code;
    }

    private static String cleanName(String name) {
        if (name == null) {
            return "玩家";
        }
        String n = name.trim();
        if (n.isEmpty()) {
            return "玩家";
        }
        return n.length() > 20 ? n.substring(0, 20) : n;
    }

    private static int clampInt(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static void sendJoined(Room room, String slot) {
        Player player = "A".equals(slot) ? room.a : room.b;
        Player other = "A".equals(slot) ? room.b : room.a;
        JsonObject msg = json();
        msg.addProperty("type", "joined");
        msg.addProperty("room", room.code);
        msg.addProperty("you", slot);
        msg.addProperty("opponent", other == null ? "" : other.name);
        msg.addProperty("difficulty", room.difficulty);
        msg.addProperty("target", room.target);
        player.handler.send(msg);
    }

    private static void broadcastState(Room room) {
        JsonObject state = json();
        state.addProperty("type", "state");
        state.add("a", playerView(room.a));
        state.add("b", playerView(room.b));
        sendToPlayer(room.a, state);
        sendToPlayer(room.b, state);
    }

    private static JsonObject playerView(Player player) {
        JsonObject o = json();
        if (player == null) {
            o.addProperty("name", "");
            o.addProperty("score", 0);
            o.addProperty("hp", 0);
        } else {
            o.addProperty("name", player.name);
            o.addProperty("score", player.score);
            o.addProperty("hp", player.hp);
        }
        return o;
    }

    private static void sendToPlayer(Player player, JsonObject msg) {
        if (player != null && player.connected && player.handler != null) {
            player.handler.send(msg);
        }
    }

    private static void sendError(ClientHandler h, String message) {
        JsonObject o = json();
        o.addProperty("type", "error");
        o.addProperty("message", message);
        h.send(o);
    }

    private static void scheduleCleanup(Room room, long delayMs) {
        SCHEDULER.schedule(() -> destroyRoom(room), delayMs, TimeUnit.MILLISECONDS);
    }

    private static void destroyRoom(Room room) {
        if (!ROOMS.containsKey(room.code)) {
            return;
        }
        ROOMS.remove(room.code);
        for (Player p : new Player[]{room.a, room.b}) {
            if (p != null && p.handler != null) {
                p.handler.close();
            }
        }
    }

    // Gson JsonObject 工厂（省去每次 new JsonObject()）
    private static JsonObject json() {
        return new JsonObject();
    }

    /** 生成只带 type 字段的简单消息（如 pong / opponent_left） */
    private static JsonObject typed(String type) {
        JsonObject o = new JsonObject();
        o.addProperty("type", type);
        return o;
    }

    private static String str(JsonObject o, String key) {
        return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : null;
    }

    private static int integer(JsonObject o, String key, int def) {
        if (!o.has(key) || o.get(key).isJsonNull()) {
            return def;
        }
        try {
            return o.get(key).getAsInt();
        } catch (Exception e) {
            return def;
        }
    }

    // ---------------------------------------------------------------------------
    // 数据结构
    // ---------------------------------------------------------------------------

    /** 一个对战房间：A 是房主，B 是加入者 */
    private static final class Room {
        final String code;
        final String difficulty;
        final int target;
        final long createdAt;
        volatile Player a;
        volatile Player b;
        volatile boolean ended;

        Room(String code, String difficulty, int target, Player a) {
            this.code = code;
            this.difficulty = difficulty;
            this.target = target;
            this.createdAt = System.currentTimeMillis();
            this.a = a;
        }
    }

    /** 一名玩家：名字、分数、血量，以及它的连接 */
    private static final class Player {
        final String name;
        volatile int score = 0;
        volatile int hp = 1000; // 与 HeroAircraft.MAX_HP 一致
        volatile ClientHandler handler;
        volatile boolean connected = true;
        volatile long lastSeen = System.currentTimeMillis();

        Player(String name, ClientHandler handler) {
            this.name = name;
            this.handler = handler;
        }
    }

    /** 一个客户端连接：一行一帧 JSON 的读写循环 */
    private static final class ClientHandler implements Runnable {
        final Socket socket;
        final PrintWriter out;
        volatile Room room;
        volatile String slot;
        volatile long lastSeen = System.currentTimeMillis();

        ClientHandler(Socket socket) throws IOException {
            this.socket = socket;
            // 每连接缓存一个 PrintWriter（autoFlush），不要每条消息新建，否则会丢缓冲
            this.out = new PrintWriter(
                    new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true);
        }

        void send(JsonObject obj) {
            try {
                out.println(obj.toString());
            } catch (Exception ignored) {
                // 发送失败忽略（连接可能已断开）
            }
        }

        void close() {
            try {
                socket.close();
            } catch (IOException ignored) {
                // ignore
            }
        }

        @Override
        public void run() {
            try (BufferedReader in = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = in.readLine()) != null) { // 一行 = 一条完整 JSON
                    lastSeen = System.currentTimeMillis();
                    JsonObject msg;
                    try {
                        msg = JsonParser.parseString(line).getAsJsonObject();
                    } catch (Exception e) {
                        continue; // 忽略坏消息
                    }
                    dispatch(this, msg);
                }
            } catch (IOException ignored) {
                // 读失败（连接断开）
            } finally {
                onDisconnect(this);
                close();
            }
        }
    }
}
