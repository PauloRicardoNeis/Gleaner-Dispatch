package com.gleanerdispatch.store;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import com.gleanerdispatch.usage.NewUsageSample;
import com.gleanerdispatch.usage.SampleSource;
import com.gleanerdispatch.usage.UsageSample;

@Repository
public class UsageSampleRepository {

    private final JdbcClient jdbc;

    public UsageSampleRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Stores the sample and returns its new id. {@code takenAt} must be set. */
    public long insert(NewUsageSample sample) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO usage_sample (window_id, taken_at, used_percent, resets_at, source, note)
                VALUES (:windowId, :takenAt, :usedPercent, :resetsAt, :source, :note)
                """)
                .param("windowId", sample.windowId())
                .param("takenAt", Times.format(sample.takenAt()))
                .param("usedPercent", sample.usedPercent())
                .param("resetsAt", Times.format(sample.resetsAt()))
                .param("source", sample.source().name().toLowerCase(Locale.ROOT))
                .param("note", sample.note())
                .update(keys);
        return keys.getKey().longValue();
    }

    /** Oldest first. {@code since} may be null for "from the beginning". */
    public List<UsageSample> findByWindow(String windowId, Instant since, int limit) {
        return jdbc.sql("""
                SELECT * FROM usage_sample
                WHERE window_id = :windowId AND taken_at >= :since
                ORDER BY taken_at, id
                LIMIT :limit
                """)
                .param("windowId", windowId)
                .param("since", since != null ? Times.format(since) : "")
                .param("limit", limit)
                .query(UsageSampleRepository::map)
                .list();
    }

    public Optional<UsageSample> findLatest(String windowId) {
        return jdbc.sql("""
                SELECT * FROM usage_sample
                WHERE window_id = :windowId
                ORDER BY taken_at DESC, id DESC
                LIMIT 1
                """)
                .param("windowId", windowId)
                .query(UsageSampleRepository::map)
                .optional();
    }

    private static UsageSample map(ResultSet rs, int row) throws SQLException {
        return new UsageSample(
                rs.getLong("id"),
                rs.getString("window_id"),
                Times.parse(rs.getString("taken_at")),
                rs.getDouble("used_percent"),
                Times.parse(rs.getString("resets_at")),
                SampleSource.valueOf(rs.getString("source").toUpperCase(Locale.ROOT)),
                rs.getString("note"));
    }
}
