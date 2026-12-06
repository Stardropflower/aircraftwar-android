# 云端排行榜服务端（Java HttpServer + SQLite）

> 对齐《软件构造实践》实验五课件第 7、16–18 页：独立 Java 服务端 + JDK 内置 `HttpServer` + SQLite 关系型数据库。

## 数据库选型说明

服务端使用 **SQLite（`org.xerial:sqlite-jdbc`）**，数据持久化在同目录 `cloud_ranks.db`（WAL 模式）：

- 零外部服务安装，单机/局域网/云服务器开箱即用；
- 以 `(name, difficulty)` 作为复合主键，并在 `POST /api/ranks` 中使用原子语句：
  ```sql
  INSERT INTO cloud_ranks (name, difficulty, score, updated_at)
  VALUES (?, ?, ?, ?)
  ON CONFLICT(name, difficulty) DO UPDATE SET
      score      = excluded.score,
      updated_at = excluded.updated_at
  WHERE excluded.score > cloud_ranks.score;
  ```
  从数据库层严格保证：**每个玩家在每个难度下只保留一条最高分记录**，低分提交不会覆盖已有高分。

## 接口约定

| 方法 | 路径 | 说明 |
|---|---|---|
| `GET` | `/api/health` | 健康检查，返回 `{"status":"ok","database":"sqlite","port":8080}` |
| `GET` | `/api/ranks?difficulty=EASY&limit=100` | 按难度查询云端最高分榜（按 `score DESC, updated_at ASC` 排序） |
| `POST` | `/api/ranks` | 上传得分，Body: `{"name":"玩家","difficulty":"EASY","score":1200,"updatedAt":1733500000000}` |

## 启动方式

### 方式一：Windows 一键启动（推荐）
直接双击 `rank-server\start-rank-server.bat`，脚本会自动构建胖包、检测本机局域网 IP 并监听 `8080`。

### 方式二：命令行 / 云服务器部署
```bash
# 构建独立可执行 JAR
../gradlew -p . fatJar

# 运行（参数：[端口] [数据库文件路径]）
java -jar build/libs/aircraftwar-rank-server-1.0.0-all.jar 8080 cloud_ranks.db
```

### 客户端填写地址
- **Android 模拟器**：默认已填 `http://10.0.2.2:8080`，无需修改；
- **局域网真机**：点击排行榜页云端模式下的「服务器」按钮，改为 `http://<电脑局域网IP>:8080`；
- **云服务器部署**：放行安全组 `8080` 端口，填写 `http://<公网IP>:8080`。
