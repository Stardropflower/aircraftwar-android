package edu.hitsz.aircraftwar.net;

import edu.hitsz.aircraftwar.db.ScoreRecord;

/**
 * 云端排行榜记录（与 {@code rank-server} 的 {@code /api/ranks} JSON 字段一一对应）。
 */
public class CloudRankRecord {

    public String name;
    public String difficulty;
    public int score;
    public long updatedAt;

    public CloudRankRecord() {
    }

    public CloudRankRecord(String name, String difficulty, int score, long updatedAt) {
        this.name = name;
        this.difficulty = difficulty;
        this.score = score;
        this.updatedAt = updatedAt;
    }

    /** 转为列表适配器可复用的 {@link ScoreRecord} */
    public ScoreRecord toScoreRecord() {
        ScoreRecord r = new ScoreRecord(
                name == null ? "匿名" : name,
                score,
                difficulty == null ? "EASY" : difficulty,
                updatedAt);
        r.synced = 1;
        return r;
    }
}
