package com.gleanerdispatch.store;

import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.gleanerdispatch.usage.Caution;
import com.gleanerdispatch.usage.Plan;

@Repository
public class PlanRepository {

    private final JdbcClient jdbc;

    public PlanRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void upsert(Plan plan) {
        jdbc.sql("""
                INSERT INTO plan (id, provider, name, monthly_cost, currency,
                    caution_percentile, caution_start_reserve, caution_floor, caution_protected_hours)
                VALUES (:id, :provider, :name, :monthlyCost, :currency,
                    :cautionPercentile, :cautionStartReserve, :cautionFloor, :cautionProtectedHours)
                ON CONFLICT (id) DO UPDATE SET
                    provider = excluded.provider,
                    name = excluded.name,
                    monthly_cost = excluded.monthly_cost,
                    currency = excluded.currency,
                    caution_percentile = excluded.caution_percentile,
                    caution_start_reserve = excluded.caution_start_reserve,
                    caution_floor = excluded.caution_floor,
                    caution_protected_hours = excluded.caution_protected_hours
                """)
                .param("id", plan.id())
                .param("provider", plan.provider())
                .param("name", plan.name())
                .param("monthlyCost", plan.monthlyCost())
                .param("currency", plan.currency())
                .param("cautionPercentile", plan.caution().percentile())
                .param("cautionStartReserve", plan.caution().startReserve())
                .param("cautionFloor", plan.caution().floor())
                .param("cautionProtectedHours", plan.caution().protectedHours())
                .update();
    }

    public List<Plan> findAll() {
        return jdbc.sql("SELECT * FROM plan ORDER BY id")
                .query((rs, row) -> new Plan(
                        rs.getString("id"),
                        rs.getString("provider"),
                        rs.getString("name"),
                        rs.getBigDecimal("monthly_cost"),
                        rs.getString("currency"),
                        new Caution(
                                rs.getDouble("caution_percentile"),
                                rs.getDouble("caution_start_reserve"),
                                rs.getDouble("caution_floor"),
                                rs.getDouble("caution_protected_hours"))))
                .list();
    }
}
