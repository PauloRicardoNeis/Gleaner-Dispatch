package com.gleanerdispatch.backlog;

import java.time.Duration;
import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The {@code gleaner.backlog} block of application.yaml: defaults for fields a task file leaves out.
 *
 * @param deadlinePromotion  a scheduled task whose deadline is closer than this jumps to the front
 * @param defaultRank        rank of a task that sets none
 * @param defaultCostPercent estimate of a task that sets none (share of a weekly window)
 * @param defaultMaxMinutes  time limit of a task that sets none
 * @param defaultRoutes      route of a task that names none, by kind (code, chat, asset)
 */
@ConfigurationProperties("gleaner.backlog")
public record BacklogProperties(
        Duration deadlinePromotion,
        int defaultRank,
        double defaultCostPercent,
        int defaultMaxMinutes,
        Map<String, String> defaultRoutes) {

    public BacklogProperties {
        deadlinePromotion = deadlinePromotion == null ? Duration.ofHours(48) : deadlinePromotion;
        defaultRoutes = defaultRoutes == null ? Map.of() : Map.copyOf(defaultRoutes);
    }
}
