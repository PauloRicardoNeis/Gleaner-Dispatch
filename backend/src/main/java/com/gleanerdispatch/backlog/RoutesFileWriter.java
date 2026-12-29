package com.gleanerdispatch.backlog;

import java.util.Objects;

import com.gleanerdispatch.backlog.RoutesFileReader.RouteEntry;
import com.gleanerdispatch.config.YamlText;

/**
 * Changes one route or one executor inside the text of routes.yaml. Only the values that differ
 * are written, each in its own place, so the comments and the rest of a hand-written file stay
 * as they are. The result is read back by {@link RoutesFileReader} like any hand-written file.
 */
final class RoutesFileWriter {

    private RoutesFileWriter() {
    }

    /** @throws YamlText.CannotEditException when the route is written in a way that cannot be changed safely */
    static String withRoute(String text, RouteEntry before, RouteEntry after) {
        YamlText.Path route = YamlText.Path.of("routes").item("id", before.id());
        String edited = text;
        if (!before.name().equals(after.name())) {
            edited = YamlText.set(edited, route.key("name"), after.name());
        }
        if (!before.executorIds().equals(after.executorIds())) {
            edited = YamlText.set(edited, route.key("executors"), after.executorIds());
        }
        return edited;
    }

    /** @throws YamlText.CannotEditException when the executor is written in a way that cannot be changed safely */
    static String withExecutor(String text, Executor before, Executor after) {
        YamlText.Path executor = YamlText.Path.of("executors").item("id", before.id());
        String edited = text;
        if (!before.planId().equals(after.planId())) {
            edited = YamlText.set(edited, executor.key("plan"), after.planId());
        }
        if (!before.skills().equals(after.skills())) {
            edited = YamlText.set(edited, executor.key("skills"), after.skills());
        }
        if (!Objects.equals(before.model(), after.model())) {
            edited = after.model() == null
                    ? YamlText.remove(edited, executor.key("model"))
                    : YamlText.set(edited, executor.key("model"), after.model());
        }
        return edited;
    }
}
