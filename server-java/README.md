# 飞机大战 · 网络对战服务端（Java）

实验五要求的**独立 Java 服务端**：`ServerSocket` 监听 **8888**，每客户端一线程，
**一行一帧 JSON**（`println` 发、`readLine` 收）。是从旧的 `server/server.js`（Node.js + WebSocket）
平移过来的等价实现，协议字段与客户端 `net/BattleProtocol.java` 一一对应，业务逻辑不变。

## 一、启动

```bash
# 方式 1：Windows 一键（推荐）
start-battle-server.bat            # 首次自动构建 JAR，监听 8888

# 方式 2：Gradle 直接跑
gradle run

# 方式 3：打包后 java -jar 运行（可部署到云主机）
gradle fatJar
java -jar build/libs/aircraftwar-battle-server-1.0.0-all.jar 8888
```

看到这行就说明起来了：

```
飞机大战对战服务端已启动！
 TCP 监听: 0.0.0.0:8888
```

## 二、客户端地址

| 运行方式 | 填什么 |
|---|---|
| Android 模拟器 | `10.0.2.2:8888` |
| 真机（同一 WiFi） | `<电脑局域网IP>:8888`（如 `192.168.1.5:8888`） |

> 注意：是 `IP:端口` 这种**纯 TCP 地址**，不再带 `ws://` 前缀。

## 三、协议（一行一帧 JSON）

客户端 → 服务端：

```jsonc
{"type":"create", "name":"玩家A", "difficulty":"NORMAL", "target":5000}
{"type":"join",   "room":"A3F9K2", "name":"玩家B"}
{"type":"score",  "room":"A3F9K2", "score":1200, "hp":900}
{"type":"leave",  "room":"A3F9K2"}
{"type":"ping"}
```

服务端 → 客户端：

```jsonc
{"type":"joined", "room":"A3F9K2", "you":"A", "opponent":"玩家B", "difficulty":"NORMAL", "target":5000}
{"type":"state",  "a":{"name":"玩家A","score":1200,"hp":900}, "b":{"name":"玩家B","score":950,"hp":1000}}
{"type":"over",   "winner":"A", "scoreA":5000, "scoreB":4210, "reason":"双方阵亡，比分判胜"}
{"type":"opponent_left"}
{"type":"pong"}
{"type":"error",  "message":"房间不存在"}
```

## 四、服务端三项职责（课件第 5 页）

1. **配对开局**：6 位房间码 `create` / `join`；
2. **消息转发**：`score` / `state` 广播给房间内两名玩家；
3. **结算裁决**：胜负判定放在服务端（防作弊），客户端只展示。

胜负规则：
1. **双方阵亡 → 比分高者胜**（课件第 4 页要求的主路径）；
2. 任一方达到目标分 → 直接判胜（可选模式）。

## 五、断线与心跳

- 心跳：客户端每 15s 发 `ping`，服务端连续 30s 没收到任何消息判掉线；
- 掉线后**保留房间 60 秒**，用同一名字重新 `join` 可恢复并补发当前 `state`；
- 房间最长存活 30 分钟，超时自动销毁。

## 六、代码结构

```
server-java/src/main/java/edu/hitsz/aircraftwar/battleserver/
└── BattleServerMain.java    // 全部逻辑：ServerSocket 主循环 + 房间/玩家/客户端连接
```

- `Room`：房间（code / difficulty / target / a / b / ended）
- `Player`：玩家（name / score / hp / 连接）
- `ClientHandler`：一个客户端连接（读循环 + 写输出）
