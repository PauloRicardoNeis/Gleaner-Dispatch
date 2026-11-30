package com.gleanerdispatch.store;

import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.gleanerdispatch.usage.Plan;

@Repository
public class PlanRepository {

    private final JdbcClient jdbc;

    public PlanRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void upsert(Plan plan) {
        jdbc.sql("""
                INSERT INTO plan (id, provider, name, monthly_cost, currency)
                VALUES (:id, :provider, :name, :monthlyCost, :currency)
                ON CONFLICT (id) DO UPDATE SET
                    provider = excluded.provider,
                    name = excluded.name,
                    monthly_cost = excluded.monthly_cost,
                    currency = excluded.currency
                """)
                .param("id", plan.id())
                .param("provider", plan.provider())
                .param("name", plan.name())
                .param("monthlyCost", plan.monthlyCost())
                .param("currency", plan.currency())
                .update();
    }

    public List<Plan> findAll() {
        return jdbc.sql("SELECT id, provider, name, monthly_cost, currency FROM plan ORDER BY id")
                .query((rs, row) -> new Plan(
                        rs.getString("id"),
                        rs.getString("provider"),
                        rs.getString("name"),
                        rs.getBigDecimal("monthly_cost"),
                        rs.getString("currency")))
                .list();
    }
}
