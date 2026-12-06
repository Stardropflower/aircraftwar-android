package edu.hitsz.aircraftwar.rankserver;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * 服务端 SQLite 数据访问层。
 * <p>
 * 表 {@code cloud_ranks} 以 {@code (name, difficulty)} 作为复合主键，保证同一玩家在同一难度下
 * 永远只有一条记录；写入时使用 {@code ON CONFLICT ... DO UPDATE ... WHERE excluded.score > cloud_ranks.score}，
 * 在数据库层面原子保证「只保留更高分」，即使客户端重复提交或乱序到达也不会覆盖已有高分。
 */
public class RankDatabase implements AutoCloseable {

    public static final int DEFAULT_LIMIT = 100;
    public static final int MAX_LIMIT = 200;

    public static class UpsertResult {
        public final boolean updated;
        public final int bestScore;

        public UpsertResult(boolean updated, int bestScore) {
            this.updated = updated;
            this.bestScore = bestScore;
        }
    }

    private final Connection conn;

    public RankDatabase(String dbPath) throws SQLException {
        String url = "jdbc:sqlite:" + dbPath;
        this.conn = DriverManager.getConnection(url);
        initSchema();
    }

    private void initSchema() throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.execute("PRAGMA journal_mode=WAL;");
            st.execute("PRAGMA busy_timeout=5000;");
            st.execute(
                    "CREATE TABLE IF NOT EXISTS cloud_ranks ("
                            + "name TEXT NOT NULL, "
                            + "difficulty TEXT NOT NULL, "
                            + "score INTEGER NOT NULL CHECK (score >= 0), "
                            + "updated_at INTEGER NOT NULL, "
                            + "PRIMARY KEY (name, difficulty)"
                            + ");");
            st.execute(
                    "CREATE INDEX IF NOT EXISTS idx_cloud_ranks_board "
                            + "ON cloud_ranks (difficulty, score DESC, updated_at ASC);");
        }
    }

    /**
     * 提交某玩家在某难度下的得分；仅当不存在记录或新分数严格高于历史最高分时更新。
     */
    public synchronized UpsertResult upsertBestScore(String name, String difficulty, int score, long timestamp)
            throws SQLException {
        String sql = "INSERT INTO cloud_ranks (name, difficulty, score, updated_at) "
                + "VALUES (?, ?, ?, ?) "
                + "ON CONFLICT(name, difficulty) DO UPDATE SET "
                + "score = excluded.score, "
                + "updated_at = excluded.updated_at "
                + "WHERE excluded.score > cloud_ranks.score;";

        int affected;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, name);
            ps.setString(2, difficulty);
            ps.setInt(3, score);
            ps.setLong(4, timestamp);
            affected = ps.executeUpdate();
        }

        int bestScore = queryPlayerBest(name, difficulty);
        return new UpsertResult(affected > 0, bestScore);
    }

    public synchronized int queryPlayerBest(String name, String difficulty) throws SQLException {
        String sql = "SELECT score FROM cloud_ranks WHERE name = ? AND difficulty = ?;";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, name);
            ps.setString(2, difficulty);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    /**
     * 按难度查询云端排行榜（按分数降序、同分按达成时间升序）。
     *
     * @param difficulty 难度（EASY / NORMAL / HARD）；传 null 或空字符串则返回全难度合并排行
     * @param limit      返回条数上限（自动裁剪到 1..MAX_LIMIT）
     */
    public synchronized List<RankEntry> queryTop(String difficulty, int limit) throws SQLException {
        int safeLimit = Math.max(1, Math.min(limit <= 0 ? DEFAULT_LIMIT : limit, MAX_LIMIT));
        boolean filterDiff = difficulty != null && !difficulty.trim().isEmpty();
        String sql = filterDiff
                ? "SELECT name, difficulty, score, updated_at FROM cloud_ranks "
                + "WHERE difficulty = ? ORDER BY score DESC, updated_at ASC LIMIT ?;"
                : "SELECT name, difficulty, score, updated_at FROM cloud_ranks "
                + "ORDER BY score DESC, updated_at ASC LIMIT ?;";

        List<RankEntry> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            if (filterDiff) {
                ps.setString(1, difficulty.trim().toUpperCase());
                ps.setInt(2, safeLimit);
            } else {
                ps.setInt(1, safeLimit);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(new RankEntry(
                            rs.getString("name"),
                            rs.getString("difficulty"),
                            rs.getInt("score"),
                            rs.getLong("updated_at")));
                }
            }
        }
        return list;
    }

    @Override
    public synchronized void close() throws SQLException {
        if (conn != null && !conn.isClosed()) {
            conn.close();
        }
    }
}
