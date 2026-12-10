package edu.hitsz.aircraftwar.net;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * 对战连接的 TCP Socket 薄封装（实验五课件第 10、13 页）。
 *
 * <p>替代原先的 {@link BattleClient}（OkHttp WebSocket）：改用
 * <b>{@code java.net.Socket} + {@code PrintWriter} + {@code BufferedReader}</b>，
 * 一行一帧 JSON（{@code println} 发、{@code readLine} 收），服务端为 Java {@code ServerSocket}。
 *
 * <p>对外接口与 {@link BattleClient} 完全一致（4 个方法 + 1 个回调接口），
 * 因此 {@link BattleSession} 只改一行 {@code new SocketBattleClient()} 即可，上层零改动。
 *
 * <p>实现要点：
 * <ul>
 *   <li>连接与读循环跑在子线程，<b>不阻塞主线程</b>；</li>
 *   <li>{@link PrintWriter} 每条连接只建一个（autoFlush），避免每条消息新建导致丢缓冲；</li>
 *   <li>地址格式 {@code host:port}（如 {@code 10.0.2.2:8888}）。</li>
 * </ul>
 */
public class SocketBattleClient {

    /** 连接层事件回调（跑在子线程，实现方自己切线程，BattleSession 里统一 post 回主线程）。 */
    public interface Listener {
        void onOpen();

        void onMessage(String text);

        void onClosed(int code, String reason);

        void onFailure(Throwable t);
    }

    private volatile Socket socket;
    private volatile PrintWriter out;
    private volatile BufferedReader in;
    private volatile boolean closedByUser = false;

    /**
     * 建立连接。地址格式 {@code host:port}（例如 {@code 10.0.2.2:8888}），
     * 连接与后续读循环都在子线程进行，方法本身立刻返回。
     */
    public void connect(String address, Listener listener) {
        final String host;
        final int port;
        int colon = address == null ? -1 : address.lastIndexOf(':');
        if (colon > 0) {
            host = address.substring(0, colon).trim();
            int p = 8888;
            try {
                p = Integer.parseInt(address.substring(colon + 1).trim());
            } catch (NumberFormatException ignored) {
                // 端口解析失败用默认 8888
            }
            port = p;
        } else {
            host = address == null ? "10.0.2.2" : address.trim();
            port = 8888;
        }

        closedByUser = false;
        Thread t = new Thread(() -> runConnection(host, port, listener), "battle-socket");
        t.setDaemon(true);
        t.start();
    }

    private void runConnection(String host, int port, Listener listener) {
        Socket s = null;
        try {
            s = new Socket();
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
            if (listener != null && !closedByUser) {
                listener.onFailure(e);
            }
        } finally {
            // 连接结束，清理引用（Socket 由 close() 统一关）
            if (s != null) {
                try {
                    s.close();
                } catch (IOException ignored) {
                    // ignore
                }
            }
        }
    }

    public void send(String text) {
        PrintWriter w = out;
        if (w != null) {
            try {
                w.println(text);
            } catch (Exception ignored) {
                // 发送失败忽略（连接可能已断开）
            }
        }
    }

    public boolean isOpen() {
        Socket s = socket;
        return s != null && s.isConnected() && !s.isClosed();
    }

    public void close() {
        closedByUser = true;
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
