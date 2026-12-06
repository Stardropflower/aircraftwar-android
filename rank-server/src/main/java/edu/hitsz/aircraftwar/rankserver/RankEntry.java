package edu.hitsz.aircraftwar.rankserver;

/**
 * 云端排行榜记录 DTO（与 Android 客户端 JSON 字段保持一一对应）。
 */
public class RankEntry {
    public String name;
    public String difficulty;
    public int score;
    public long updatedAt;

    public RankEntry() {
    }

    public RankEntry(String name, String difficulty, int score, long updatedAt) {
        this.name = name;
        this.difficulty = difficulty;
        this.score = score;
        this.updatedAt = updatedAt;
    }
}
