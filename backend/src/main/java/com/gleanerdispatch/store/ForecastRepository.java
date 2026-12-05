package com.gleanerdispatch.store;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalDouble;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import com.gleanerdispatch.forecast.Forecast;
import com.gleanerdispatch.forecast.ForecastStatus;

/** The forecast history: one row per window per tick, scored after the window's reset. */
@Repository
public class ForecastRepository {

    private final JdbcClient jdbc;

    public ForecastRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Stores the forecast and returns its new id. The score columns start empty. */
    public long insert(Forecast forecast) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.sql("""
                INSERT INTO forecast (window_id, computed_at, resets_at, used_percent,
                    leftover_p10, leftover_p50, leftover_p90, caution_percentile, leftover_at_caution,
                    reserve_percent, spendable_percent, protected, status, basis,
                    basis_pairs, basis_hours, basis_cycles)
                VALUES (:windowId, :computedAt, :resetsAt, :usedPercent,
                    :leftoverP10, :leftoverP50, :leftoverP90, :cautionPercentile, :leftoverAtCaution,
                    :reservePercent, :spendablePercent, :protected, :status, :basis,
                    :basisPairs, :basisHours, :basisCycles)
                """)
                .param("windowId", forecast.windowId())
                .param("computedAt", Times.format(forecast.computedAt()))
                .param("resetsAt", Times.format(forecast.resetsAt()))
                .param("usedPercent", forecast.usedPercent())
                .param("leftoverP10", forecast.leftoverP10())
                .param("leftoverP50", forecast.leftoverP50())
                .param("leftoverP90", forecast.leftoverP90())
                .param("cautionPercentile", forecast.cautionPercentile())
                .param("leftoverAtCaution", forecast.leftoverAtCaution())
                .param("reservePercent", forecast.reservePercent())
                .param("spendablePercent", forecast.spendablePercent())
                .param("protected", forecast.inProtectedHours() ? 1 : 0)
                .param("status", forecast.status().name().toLowerCase(Locale.ROOT))
                .param("basis", forecast.basis())
                .param("basisPairs", forecast.basisPairs())
                .param("basisHours", forecast.basisHours())
                .param("basisCycles", forecast.basisCycles())
                .update(keys);
        return keys.getKey().longValue();
    }

    public Optional<Forecast> findLatest(String windowId) {
        return jdbc.sql("""
                SELECT * FROM forecast
                WHERE window_id = :windowId
                ORDER BY computed_at DESC, id DESC
                LIMIT 1
                """)
                .param("windowId", windowId)
                .query(ForecastRepository::map)
                .optional();
    }

    /** Oldest first. {@code since} may be null for "from the beginning". */
    public List<Forecast> findByWindow(String windowId, Instant since, int limit) {
        return jdbc.sql("""
                SELECT * FROM forecast
                WHERE window_id = :windowId AND computed_at >= :since
                ORDER BY computed_at, id
                LIMIT :limit
                """)
                .param("windowId", windowId)
                .param("since", since != null ? Times.format(since) : "")
                .param("limit", limit)
                .query(ForecastRepository::map)
                .list();
    }

    /** Forecasts whose reset has passed and that have not been scored yet. */
    public List<Forecast> findUnscoredResetBy(Instant now) {
        return jdbc.sql("""
                SELECT * FROM forecast
                WHERE scored_at IS NULL AND resets_at <= :now
                ORDER BY id
                """)
                .param("now", Times.format(now))
                .query(ForecastRepository::map)
                .list();
    }

    /** {@code actualLeftover} may be null: "looked at, but there was no reading to score against". */
    public void markScored(long id, Double actualLeftover, Instant scoredAt) {
        jdbc.sql("UPDATE forecast SET actual_leftover = :actualLeftover, scored_at = :scoredAt WHERE id = :id")
                .param("actualLeftover", actualLeftover)
                .param("scoredAt", Times.format(scoredAt))
                .param("id", id)
                .update();
    }

    /**
     * The used percent of the last reading taken in {@code [from, before)}, for scoring a
     * forecast against the final reading before its reset.
     */
    public OptionalDouble lastUsedPercentBetween(String windowId, Instant from, Instant before) {
        Optional<Double> used = jdbc.sql("""
                SELECT used_percent FROM usage_sample
                WHERE window_id = :windowId AND taken_at >= :from AND taken_at < :before
                ORDER BY taken_at DESC, id DESC
                LIMIT 1
                """)
                .param("windowId", windowId)
                .param("from", Times.format(from))
                .param("before", Times.format(before))
                .query((rs, row) -> rs.getDouble("used_percent"))
                .optional();
        return used.map(OptionalDouble::of).orElseGet(OptionalDouble::empty);
    }

    private static Forecast map(ResultSet rs, int row) throws SQLException {
        return new Forecast(
                rs.getLong("id"),
                rs.getString("window_id"),
                Times.parse(rs.getString("computed_at")),
                Times.parse(rs.getString("resets_at")),
                rs.getDouble("used_percent"),
                nullableDouble(rs, "leftover_p10"),
                nullableDouble(rs, "leftover_p50"),
                nullableDouble(rs, "leftover_p90"),
                rs.getDouble("caution_percentile"),
                nullableDouble(rs, "leftover_at_caution"),
                rs.getDouble("reserve_percent"),
                rs.getDouble("spendable_percent"),
                rs.getInt("protected") != 0,
                ForecastStatus.valueOf(rs.getString("status").toUpperCase(Locale.ROOT)),
                rs.getString("basis"),
                rs.getInt("basis_pairs"),
                rs.getDouble("basis_hours"),
                rs.getInt("basis_cycles"),
                nullableDouble(rs, "actual_leftover"),
                Times.parse(rs.getString("scored_at")));
    }

    private static Double nullableDouble(ResultSet rs, String column) throws SQLException {
        double value = rs.getDouble(column);
        return rs.wasNull() ? null : value;
    }
}
