package com.gleanerdispatch.backlog;

import java.util.HashSet;
import java.util.List;

import com.gleanerdispatch.backlog.RoutesFileReader.RouteEntry;

/**
 * What the owner wants changed about one route: its name, and which executors it tries in
 * which order. A null leaves that part as it is. The id cannot be changed: tasks name it.
 */
public record RouteEdit(String name, List<String> executorIds) {

    /**
     * The route with these changes made.
     *
     * @throws InvalidConfigException when the new route breaks a rule of routes.yaml
     */
    RouteEntry applyTo(RouteEntry route) {
        if (name != null && name.isBlank()) {
            throw new InvalidConfigException("name must not be blank");
        }
        List<String> ids = executorIds == null ? route.executorIds() : executorIds.stream().map(String::trim).toList();
        if (ids.isEmpty()) {
            throw new InvalidConfigException("route '" + route.id() + "' needs at least one executor");
        }
        if (new HashSet<>(ids).size() != ids.size()) {
            throw new InvalidConfigException("route '" + route.id() + "' lists an executor twice");
        }
        return new RouteEntry(route.id(), name != null ? name.trim() : route.name(), ids);
    }
}
