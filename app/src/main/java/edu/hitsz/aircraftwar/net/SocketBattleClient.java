package edu.hitsz.aircraftwar.net;

import android.util.Log;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 对战连接的 TCP Socket 薄封装（实验五课件第 10、13 页）。
 *
 * <p>替代原先的 {@link BattleClient}（OkHttp WebSocket）：改用
 * <b>{@code java.net.Socket} + {@code PrintWriter} + {@code BufferedReader}</b>，
 * 一行一帧 JSON（{@code println} 发、{@code readLine} 收），服务端为 Java {@code ServerSocket}。
 *
 * <p>实现要点：
 * <ul>
 *   <li>连接、读循环、写发送和关闭<b>全部在子线程执行</b>，绝不在主线程触碰网络 IO
 *       （避免触发 {@code NetworkOnMainThreadException}）；</li>
 *   <li>使用单线程发送队列 {@code sendExecutor} 保证消息严格按 FIFO 顺序发出，
 *       且 {@code leave()} 紧跟 {@code close()} 时能先发完退房报文再关连接；</li>
 *   <li>地址格式 {@code host:port}（如 {@code 10.0.2.2:8888}），兼容自动剥离误填的 {@code ws://} / {@code http://} 前缀。</li>
 * </ul>
 */
public class SocketBattleClient {

    private static final String TAG = "SocketBattleClient";

    /** 连接层事件回调（跑在子线程，实现方自己切线程，BattleSession 里统一 post 回主线程）。 */
    public interface Listener {
        void onOpen();

        void onMessage(String text);

        void onClosed(int code, String reason);

        void onFailure(Throwable t);
    }

    private final ExecutorService sendExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "battle-socket-send");
        t.setDaemon(true);
        return t;
    });

    private volatile Socket socket;
    private volatile PrintWriter out;
    private volatile BufferedReader in;
    private volatile boolean closedByUser = false;

    /**
     * 建立连接。地址格式 {@code host:port}（例如 {@code 10.0.2.2:8888}），
     * 连接与后续读循环都在子线程进行，方法本身立刻返回。
     */
    public void connect(String address, Listener listener) {
        String cleaned = address == null ? "" : address.trim();
        // 兼容旧缓存或手动多写了协议头的情况（如 ws:// 或 http://）
        int schemeIdx = cleaned.indexOf("://");
        if (schemeIdx >= 0) {
            cleaned = cleaned.substring(schemeIdx + 3);
        }
        int slashIdx = cleaned.indexOf('/');
        if (slashIdx >= 0) {
            cleaned = cleaned.substring(0, slashIdx);
        }

        final String host;
        final int port;
        int colon = cleaned.lastIndexOf(':');
        if (colon > 0) {
            host = cleaned.substring(0, colon).trim();
            int p = 8888;
            try {
                p = Integer.parseInt(cleaned.substring(colon + 1).trim());
            } catch (NumberFormatException ignored) {
                // 端口解析失败用默认 8888
            }
            port = p;
        } else {
            host = cleaned.isEmpty() ? "10.0.2.2" : cleaned;
            port = 8888;
        }

        closedByUser = false;
        Thread t = new Thread(() -> runConnection(host, port, listener), "battle-socket-read");
        t.setDaemon(true);
        t.start();
    }

    private void runConnection(String host, int port, Listener listener) {
        Socket s = null;
        try {
            s = new Socket();
            s.setTcpNoDelay(true);
            s.connect(new InetSocketAddress(host, port), 5000); // 5 秒连接超时
            socket = s;
            out = new PrintWriter(
                    new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8), true);
            in = new BufferedReader(
                    new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));

            if (listener != null) {
                listener.onOpen();
            }

            String line;
            while ((line = in.readLine()) != null) { // 一行 = 一条完整 JSON
                if (listener != null) {
                    listener.onMessage(line);
                }
            }
            // 正常读到 EOF：对端关闭
            if (listener != null && !closedByUser) {
                listener.onClosed(0, "connection closed");
            }
        } catch (IOException e) {
            Log.w(TAG, "TCP connection error (" + host + ":" + port + "): " + e.getMessage());
            if (listener != null && !closedByUser) {
                listener.onFailure(e);
            }
        } finally {
            if (s != null) {
                try {
                    s.close();
                } catch (IOException ignored) {
                    // ignore
                }
            }
        }
    }

    /** 在独立发送子线程中写出一行 JSON，绝不阻塞主线程，也不会抛 NetworkOnMainThreadException。 */
    public void send(String text) {
        if (text == null || closedByUser || sendExecutor.isShutdown()) {
            return;
        }
        sendExecutor.execute(() -> {
            PrintWriter w = out;
            if (w == null) {
                return;
            }
            try {
                w.println(text);
                if (w.checkError()) {
                    Log.w(TAG, "PrintWriter checkError() returned true");
                }
            } catch (Exception e) {
                Log.w(TAG, "send failed: " + e.getMessage());
            }
        });
    }

    public boolean isOpen() {
        Socket s = socket;
        return s != null && s.isConnected() && !s.isClosed();
    }

    /** 关闭连接：排在已提交的发送任务（例如 leave）之后于子线程执行，避免主线程关 Socket 或吞掉退房报文。 */
    public void close() {
        closedByUser = true;
        if (!sendExecutor.isShutdown()) {
            sendExecutor.execute(this::closeQuietly);
            sendExecutor.shutdown();
        } else {
            closeQuietly();
        }
    }

    private void closeQuietly() {
        try {
            if (in != null) {
                in.close();
            }
        } catch (IOException ignored) {
            // ignore
        }
        try {
            if (out != null) {
                out.close();
            }
        } catch (Exception ignored) {
            // ignore
        }
        try {
            if (socket != null) {
                socket.close();
            }
        } catch (IOException ignored) {
            // ignore
        }
        socket = null;
        out = null;
        in = null;
    }
}
