package com.gleanerdispatch.backlog;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.UnaryOperator;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.gleanerdispatch.backlog.RoutesFileReader.RouteEntry;
import com.gleanerdispatch.backlog.RoutesFileReader.RoutesFile;
import com.gleanerdispatch.config.ConfigConflictException;
import com.gleanerdispatch.config.ConfigFiles;
import com.gleanerdispatch.config.YamlText;
import com.gleanerdispatch.store.EventRepository;
import com.gleanerdispatch.store.PlanRepository;
import com.gleanerdispatch.usage.Plan;

/**
 * Changes routes and executors for the Settings page. routes.yaml stays the source of truth:
 * a change is written into the file, in place (comments and everything else are kept), and the
 * backlog then syncs, exactly as after an edit made by hand.
 *
 * <p>The file is read afresh for every change. Before anything is saved the new text is read
 * back with the file's own reader: if it does not say exactly what was asked for, with every
 * other entry untouched, nothing is written. A file that has a mistake is not changed either;
 * the owner has to fix it first.
 */
@Service
public class RouteEditor {

    private static final Logger log = LoggerFactory.getLogger(RouteEditor.class);
    private static final String FILE = "routes.yaml";

    private final Path file;
    private final RoutesFileReader reader;
    private final BacklogService backlog;
    private final PlanRepository plans;
    private final EventRepository events;
    private final Clock clock;

    public RouteEditor(@Value("${gleaner.config-dir}") String configDir, RoutesFileReader reader, BacklogService backlog,
            PlanRepository plans, EventRepository events, Clock clock) {
        this.file = Path.of(configDir, FILE);
        this.reader = reader;
        this.backlog = backlog;
        this.plans = plans;
        this.events = events;
        this.clock = clock;
    }

    /**
     * Changes a route's name or the executors it tries, in order.
     *
     * @param actor who asked for it, for the event log
     * @throws UnknownRouteException   when routes.yaml has no such route
     * @throws InvalidConfigException  when the new route breaks a rule, e.g. names an unknown executor
     * @throws ConfigConflictException when routes.yaml has a mistake or cannot be changed safely
     */
    public synchronized Route updateRoute(String id, RouteEdit edit, String actor) {
        String text = text();
        RoutesFile config = read(text);
        RouteEntry old = config.routes().stream().filter(route -> route.id().equals(id)).findFirst()
                .orElseThrow(() -> new UnknownRouteException(id));
        RouteEntry wanted = edit.applyTo(old);
        List<String> known = config.executors().stream().map(Executor::id).toList();
        List<String> unknown = wanted.executorIds().stream().filter(executor -> !known.contains(executor)).toList();
        if (!unknown.isEmpty()) {
            throw new InvalidConfigException("route '%s' lists unknown executor(s) %s".formatted(id, unknown));
        }

        RoutesFile expected = new RoutesFile(config.executors(), replace(config.routes(), old, wanted));
        List<String> changes = new ArrayList<>();
        addIfChanged(changes, "name", "'" + old.name() + "'", "'" + wanted.name() + "'");
        addIfChanged(changes, "executors", old.executorIds(), wanted.executorIds());
        save(text, edited -> RoutesFileWriter.withRoute(edited, old, wanted), expected, "route " + id, changes, actor);
        return backlog.route(id);
    }

    /**
     * Changes the plan an executor's runs are paid by, the task kinds it may do, or its model.
     *
     * @param actor who asked for it, for the event log
     * @throws UnknownExecutorException when routes.yaml has no such executor
     * @throws InvalidConfigException   when a new value breaks a rule, e.g. names an unknown plan
     * @throws ConfigConflictException  when routes.yaml has a mistake or cannot be changed safely
     */
    public synchronized Executor updateExecutor(String id, ExecutorEdit edit, String actor) {
        String text = text();
        RoutesFile config = read(text);
        Executor old = config.executors().stream().filter(executor -> executor.id().equals(id)).findFirst()
                .orElseThrow(() -> new UnknownExecutorException(id));
        Executor wanted = edit.applyTo(old);
        if (plans.findAll().stream().map(Plan::id).noneMatch(wanted.planId()::equals)) {
            throw new InvalidConfigException("executor '%s' uses plan '%s', which is not in plans.yaml"
                    .formatted(id, wanted.planId()));
        }

        RoutesFile expected = new RoutesFile(replace(config.executors(), old, wanted), config.routes());
        List<String> changes = new ArrayList<>();
        addIfChanged(changes, "plan", old.planId(), wanted.planId());
        addIfChanged(changes, "skills", old.skills(), wanted.skills());
        addIfChanged(changes, "model", old.model() == null ? "the default" : old.model(),
                wanted.model() == null ? "the default" : wanted.model());
        save(text, edited -> RoutesFileWriter.withExecutor(edited, old, wanted), expected, "executor " + id, changes, actor);
        return backlog.executors().stream().filter(executor -> executor.id().equals(id)).findFirst()
                .orElseThrow(() -> new UnknownExecutorException(id));
    }

    /**
     * Writes the edited text if it reads back as {@code expected}, then lets the backlog sync.
     * The sync runs also when nothing was written: the file may have changed by hand since the last one.
     */
    private void save(String text, UnaryOperator<String> edit, RoutesFile expected, String what, List<String> changes,
            String actor) {
        String edited;
        try {
            edited = edit.apply(text);
        } catch (YamlText.CannotEditException e) {
            throw new ConfigConflictException("routes.yaml cannot be changed here (%s). Change %s in the file by hand."
                    .formatted(e.getMessage(), what));
        }
        if (!edited.equals(text)) {
            RoutesFile now;
            try {
                now = reader.parse(edited);
            } catch (InvalidConfigException e) {
                now = null;
            }
            if (!expected.equals(now)) {
                throw new ConfigConflictException(("routes.yaml could not be changed safely for %s. Nothing was written; "
                        + "change it in the file by hand.").formatted(what));
            }
            try {
                ConfigFiles.replace(file, edited);
            } catch (IOException e) {
                throw new UncheckedIOException("Could not rewrite " + file, e);
            }
            String summary = "%s changed: %s".formatted(what, String.join(", ", changes));
            log.info("{}", summary);
            events.append(clock.instant(), "settings", summary, EventRepository.Subject.by(actor));
        }
        backlog.sync();
    }

    private String text() {
        if (!Files.isRegularFile(file)) {
            throw new ConfigConflictException("routes.yaml was not found at " + file.toAbsolutePath().normalize());
        }
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read " + file, e);
        }
    }

    private RoutesFile read(String text) {
        try {
            return reader.parse(text);
        } catch (InvalidConfigException e) {
            throw new ConfigConflictException(("routes.yaml has a mistake (%s). Fix the file first; it is not overwritten "
                    + "while it is broken.").formatted(e.getMessage()));
        }
    }

    private static <T> List<T> replace(List<T> list, T old, T now) {
        return list.stream().map(entry -> entry == old ? now : entry).toList();
    }

    private static void addIfChanged(List<String> changes, String what, Object old, Object now) {
        if (!Objects.equals(old, now)) {
            changes.add("%s %s to %s".formatted(what, old, now));
        }
    }
}
