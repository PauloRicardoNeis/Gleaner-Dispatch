package com.gleanerdispatch.backlog;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.springframework.stereotype.Component;

/**
 * Turns the text of config/routes.yaml into executors and routes. Like {@link TaskFileReader}
 * it only checks the file itself (required keys, known types, no id used twice);
 * {@link BacklogService} checks that plans and executors named in it really exist.
 */
@Component
public class RoutesFileReader {

    /** The contents of routes.yaml. */
    public record RoutesFile(List<Executor> executors, List<RouteEntry> routes) {
    }

    /** One entry under {@code routes:}; executors are still only ids here. */
    public record RouteEntry(String id, String name, List<String> executorIds) {
    }

    /** @throws InvalidConfigException when the file is not valid YAML or an entry is wrong */
    public RoutesFile parse(String yamlText) {
        YamlMap yaml = YamlMap.load(yamlText);

        List<Executor> executors = new ArrayList<>();
        Set<String> executorIds = new HashSet<>();
        for (YamlMap entry : yaml.maps("executors")) {
            String id = entry.requiredString("id");
            TaskFileReader.checkId(id);
            if (!executorIds.add(id)) {
                throw new InvalidConfigException("executor '" + id + "' is defined twice");
            }
            String plan = entry.requiredString("plan");
            ExecutorType type = EnumText.parse(ExecutorType.class, entry.requiredString("type"), entry.path("type"));
            String location = entry.string("location");
            List<String> skills = entry.strings("skills").stream().map(s -> s.toLowerCase(Locale.ROOT)).toList();
            for (String skill : skills) {
                EnumText.parse(TaskKind.class, skill, entry.path("skills"));
            }
            String model = entry.string("model");
            entry.rejectUnknownKeys();
            executors.add(new Executor(id, plan, type, location != null ? location : "local", skills, model));
        }

        List<RouteEntry> routes = new ArrayList<>();
        Set<String> routeIds = new HashSet<>();
        for (YamlMap entry : yaml.maps("routes")) {
            String id = entry.requiredString("id");
            TaskFileReader.checkId(id);
            if (!routeIds.add(id)) {
                throw new InvalidConfigException("route '" + id + "' is defined twice");
            }
            String name = entry.string("name");
            List<String> ids = entry.strings("executors");
            if (ids.isEmpty()) {
                throw new InvalidConfigException("route '" + id + "' needs at least one executor");
            }
            if (new HashSet<>(ids).size() != ids.size()) {
                throw new InvalidConfigException("route '" + id + "' lists an executor twice");
            }
            entry.rejectUnknownKeys();
            routes.add(new RouteEntry(id, name != null ? name : id, ids));
        }

        yaml.rejectUnknownKeys();
        return new RoutesFile(List.copyOf(executors), List.copyOf(routes));
    }
}
