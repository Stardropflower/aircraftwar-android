package edu.hitsz.aircraftwar.rankserver;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Type;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 端到端测试云端排行榜服务端：
 * 1) 每难度每玩家只保留最高分；
 * 2) 低分上传不覆盖高分；
 * 3) 按难度隔离查询且按分数降序排列。
 */
public class RankServerTest {

    private Path tempDb;
    private RankServerMain server;
    private HttpClient http;
    private final Gson gson = new Gson();
    private String baseUrl;

    @Before
    public void setUp() throws Exception {
        tempDb = Files.createTempFile("cloud_ranks_test_", ".db");
        server = new RankServerMain(0, tempDb.toAbsolutePath().toString());
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getPort();
        http = HttpClient.newHttpClient();
    }

    @After
    public void tearDown() throws Exception {
        if (server != null) {
            server.stop();
        }
        Files.deleteIfExists(tempDb);
        Files.deleteIfExists(Path.of(tempDb + "-wal"));
        Files.deleteIfExists(Path.of(tempDb + "-shm"));
    }

    @Test
    public void keepsOnlyHighestScorePerPlayerAndDifficulty() throws Exception {
        JsonObject r1 = postRank("Alice", "EASY", 500);
        assertTrue(r1.get("updated").getAsBoolean());
        assertEquals(500, r1.get("bestScore").getAsInt());

        // 同玩家提交更低分：不覆盖
        JsonObject r2 = postRank("Alice", "EASY", 300);
        assertFalse(r2.get("updated").getAsBoolean());
        assertEquals(500, r2.get("bestScore").getAsInt());

        // 同玩家提交更高分：覆盖为 1200
        JsonObject r3 = postRank("Alice", "EASY", 1200);
        assertTrue(r3.get("updated").getAsBoolean());
        assertEquals(1200, r3.get("bestScore").getAsInt());

        // 其他玩家 + 其他难度
        postRank("Bob", "EASY", 1500);
        postRank("Alice", "HARD", 900);

        List<RankEntry> easy = getRanks("EASY");
        assertEquals(2, easy.size());
        assertEquals("Bob", easy.get(0).name);
        assertEquals(1500, easy.get(0).score);
        assertEquals("Alice", easy.get(1).name);
        assertEquals(1200, easy.get(1).score);

        List<RankEntry> hard = getRanks("HARD");
        assertEquals(1, hard.size());
        assertEquals("Alice", hard.get(0).name);
        assertEquals(900, hard.get(0).score);
    }

    private JsonObject postRank(String name, String difficulty, int score) throws Exception {
        RankEntry entry = new RankEntry(name, difficulty, score, System.currentTimeMillis());
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/api/ranks"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(gson.toJson(entry)))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, resp.statusCode());
        return gson.fromJson(resp.body(), JsonObject.class);
    }

    private List<RankEntry> getRanks(String difficulty) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/api/ranks?difficulty=" + difficulty))
                .GET()
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, resp.statusCode());
        Type listType = new TypeToken<List<RankEntry>>() {
        }.getType();
        return gson.fromJson(resp.body(), listType);
    }
}
