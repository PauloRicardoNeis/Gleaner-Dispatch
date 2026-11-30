package com.gleanerdispatch.backlog;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.regex.Pattern;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Turns the text of one task file into a checked {@link TaskDefinition}: reads every key,
 * fills in defaults from {@link BacklogProperties}, and refuses anything that does not make
 * sense, with a message that says which key is wrong. It only looks at the file itself;
 * whether the route really exists is checked by {@link BacklogService}.
 * Every field is explained in docs/tasks.md.
 */
@Component
@EnableConfigurationProperties(BacklogProperties.class)
public class TaskFileReader {

    /** Ids are slugs: they are used as file names and in URLs. */
    public static final Pattern ID_FORMAT = Pattern.compile("[a-z0-9][a-z0-9_-]{0,63}");

    private final BacklogProperties defaults;

    public TaskFileReader(BacklogProperties defaults) {
        this.defaults = defaults;
    }

    /**
     * @param fileName name of the file inside config/tasks, e.g. {@code tests-billing-module.yaml};
     *                 the id defaults to it (without the extension)
     * @throws InvalidConfigException when the file is not valid YAML or a field is wrong
     */
    public TaskDefinition parse(String fileName, String yamlText) {
        YamlMap yaml = YamlMap.load(yamlText);

        String id = yaml.string("id");
        if (id == null) {
            id = fileName.replaceFirst("\\.ya?ml$", "");
        }
        checkId(id);
        String title = yaml.requiredString("title");
        Tier tier = enumValue(Tier.class, yaml, "tier");
        if (tier == null) {
            tier = Tier.BACKLOG;
        }
        Integer rank = yaml.integer("rank");
        TaskKind kind = enumValue(TaskKind.class, yaml, "kind");
        if (kind == null) {
            throw new InvalidConfigException("kind is required (code, chat or asset)");
        }
        String prompt = yaml.requiredString("prompt");

        Task.Workspace workspace = workspace(yaml.map("workspace"));
        if (kind == TaskKind.CODE && workspace == null) {
            throw new InvalidConfigException("workspace.repo is required for a code task");
        }

        Delivery delivery = enumValue(Delivery.class, yaml, "delivery");
        if (delivery == null) {
            delivery = kind == TaskKind.CODE ? Delivery.BRANCH : Delivery.FILE;
        }
        if (delivery.isForCode() != (kind == TaskKind.CODE)) {
            throw new InvalidConfigException(kind == TaskKind.CODE
                    ? "delivery of a code task must be branch, commit, pull_request or cloud_agent"
                    : "delivery of a " + EnumText.of(kind) + " task must be file");
        }

        Task.Estimate estimate = estimate(yaml.map("estimate"));

        String route = yaml.string("route");
        if (route == null) {
            route = defaults.defaultRoutes().get(EnumText.of(kind));
            if (route == null) {
                throw new InvalidConfigException("route is required: there is no default route for kind "
                        + EnumText.of(kind) + " (gleaner.backlog.default-routes)");
            }
        }

        Instant deadline = deadline(yaml.raw("deadline"));

        String everyText = yaml.string("every");
        Duration every = everyText == null ? null : Intervals.parse(everyText);
        if (every != null && tier != Tier.EVERGREEN) {
            throw new InvalidConfigException("every is only for tier evergreen");
        }

        Task.Spawn spawn = null;
        YamlMap output = yaml.map("output");
        if (output != null) {
            spawn = spawn(output.map("spawn_tasks"));
            output.rejectUnknownKeys();
        }

        Boolean needsReview = yaml.bool("needs_review");
        Boolean enabled = yaml.bool("enabled");
        String parent = yaml.string("parent");
        TaskSource source = enumValue(TaskSource.class, yaml, "source");
        yaml.rejectUnknownKeys();

        return new TaskDefinition(id, title, tier, rank != null ? rank : defaults.defaultRank(), kind, prompt,
                workspace, delivery, estimate, route, parent,
                needsReview != null && needsReview,
                enabled == null || enabled,
                deadline, every, spawn,
                source != null ? source : TaskSource.YAML,
                fileName);
    }

    /** @throws InvalidConfigException when the id is not a lower-case slug */
    public static void checkId(String id) {
        if (id == null || !ID_FORMAT.matcher(id).matches()) {
            throw new InvalidConfigException(("id must be 1 to 64 lower-case letters, digits, '-' or '_', "
                    + "starting with a letter or digit, got '%s'").formatted(id));
        }
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, YamlMap yaml, String key) {
        return EnumText.parse(type, yaml.string(key), yaml.path(key));
    }

    private static Task.Workspace workspace(YamlMap yaml) {
        if (yaml == null) {
            return null;
        }
        String repo = yaml.requiredString("repo");
        String baseBranch = yaml.string("base_branch");
        yaml.rejectUnknownKeys();
        return new Task.Workspace(repo, baseBranch != null ? baseBranch : "main");
    }

    private Task.Estimate estimate(YamlMap yaml) {
        Double costPercent = null;
        Integer maxMinutes = null;
        if (yaml != null) {
            costPercent = yaml.number("cost_percent");
            maxMinutes = yaml.integer("max_minutes");
            yaml.rejectUnknownKeys();
        }
        Task.Estimate estimate = new Task.Estimate(
                costPercent != null ? costPercent : defaults.defaultCostPercent(),
                maxMinutes != null ? maxMinutes : defaults.defaultMaxMinutes());
        if (estimate.costPercent() <= 0 || estimate.costPercent() > 100) {
            throw new InvalidConfigException(
                    "estimate.cost_percent must be above 0 and at most 100, got " + estimate.costPercent());
        }
        if (estimate.maxMinutes() < 1) {
            throw new InvalidConfigException("estimate.max_minutes must be at least 1, got " + estimate.maxMinutes());
        }
        return estimate;
    }

    private static Task.Spawn spawn(YamlMap yaml) {
        if (yaml == null) {
            return null;
        }
        Tier tier = enumValue(Tier.class, yaml, "tier");
        if (tier == Tier.EVERGREEN) {
            throw new InvalidConfigException("output.spawn_tasks.tier must be scheduled or backlog");
        }
        String route = yaml.string("route");
        Boolean needsReview = yaml.bool("needs_review");
        yaml.rejectUnknownKeys();
        // Spawned tasks wait for approval unless the file says otherwise, so a template cannot flood the backlog.
        return new Task.Spawn(tier != null ? tier : Tier.BACKLOG, route, needsReview == null || needsReview);
    }

    /**
     * Accepts a full time ({@code 2026-12-05T18:00:00Z}, with or without quotes) or a bare date
     * ({@code 2026-12-05}, meaning 00:00 UTC that day). SnakeYAML already turns unquoted dates
     * into {@link Date} objects; quoted ones arrive as text.
     */
    private static Instant deadline(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Date date) {
            return date.toInstant().truncatedTo(ChronoUnit.MILLIS);
        }
        String text = String.valueOf(value).trim();
        try {
            if (text.length() <= 10) {
                return LocalDate.parse(text).atStartOfDay(ZoneOffset.UTC).toInstant();
            }
            return OffsetDateTime.parse(text).toInstant().truncatedTo(ChronoUnit.MILLIS);
        } catch (DateTimeParseException e) {
            throw new InvalidConfigException(
                    "deadline must be a date (2026-12-05) or a time (2026-12-05T18:00:00Z), got '%s'".formatted(text));
        }
    }
}
