# 网络对战（实验五）

实验五「网络编程与联机对战」的实现，对战部分负责人：**孙琳凯**。

## 功能

- **联机对战**：两名玩家凭 6 位房间码进入同一局，各自在本地跑关卡，实时同步双方分数与血量；**双方阵亡后比分高者胜**，胜负由服务端权威裁决。
- **云排行榜**：Java HTTP 服务端 + SQLite，只上传每名玩家各难度的最高分（队友负责）。

## 服务端（都是独立 Java 项目）

| 目录 | 技术 | 端口 |
|---|---|---|
| `server-java/` | `ServerSocket` + 每客户端一线程，一行一帧 JSON | 8888 |
| `rank-server/` | JDK `HttpServer` + SQLite | 8080 |

## 客户端对战部分（本 `net` 包）

- `BattleProtocol.java` —— 协议：消息类型、房间码生成、JSON 编解码
- `SocketBattleClient.java` —— TCP 传输层（Socket + println 发 / readLine 收）
- `BattleSession.java` —— 会话总控：心跳、断线重连、状态同步
- `BattleRoomActivity.java` —— 房间创建/加入界面

## 运行

1. 启动对战服务端：双击 `server-java/start-battle-server.bat`（监听 8888）
2. 两个客户端进「开始游戏 → 联机对战」，填 `IP:8888`（模拟器填 `10.0.2.2:8888`）
3. 一人创建房间，另一人加入；双方阵亡后比分高者胜

> 详见 `docs/09-实验五验收要点.md`（验收速查）和 `docs/10-网络对战四文件精讲.md`（四文件精讲）。
