package com.gleanerdispatch.backlog;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.gleanerdispatch.backlog.RoutesFileReader.RouteEntry;
import com.gleanerdispatch.backlog.RoutesFileReader.RoutesFile;
import com.gleanerdispatch.config.ConfigFiles;
import com.gleanerdispatch.store.EventRepository;
import com.gleanerdispatch.store.ExecutorRepository;
import com.gleanerdispatch.store.PlanRepository;
import com.gleanerdispatch.store.RouteRepository;
import com.gleanerdispatch.store.TaskRepository;
import com.gleanerdispatch.usage.Plan;

/**
 * The backlog: everything the API and the dispatcher need to know or change about tasks,
 * routes and executors.
 *
 * <p>Two kinds of data meet here. <b>Definitions</b> (what a task is, which executors a route
 * has) are YAML files in the config folder, and {@link #sync()} copies them into the database
 * on startup and on every scheduler tick. <b>Runtime state</b> (a task's status, when an
 * evergreen template last ran) lives only in the database and is changed through the methods
 * of this class. So editing a file never loses a task's status, and nothing here ever changes
 * what a task <i>is</i> without changing its file.
 */
@Service
public class BacklogService {

    /** What one {@link #sync()} did. {@code errors} counts files that are wrong right now. */
    public record SyncReport(int tasksLoaded, int tasksAdded, int tasksUpdated, int tasksRemoved, int errors) {
    }

    private static final Logger log = LoggerFactory.getLogger(BacklogService.class);
    private static final String ROUTES_FILE = "routes.yaml";
    /** The most {@code spawn_error} events one run writes for single entries; the rest are counted in one line. */
    private static final int MAX_SPAWN_ERROR_EVENTS = 10;

    private final Path routesFile;
    private final Path tasksDir;
    private final BacklogProperties properties;
    private final TaskFileReader taskReader;
    private final RoutesFileReader routesReader;
    private final TaskRepository tasks;
    private final RouteRepository routes;
    private final ExecutorRepository executors;
    private final PlanRepository plans;
    private final EventRepository events;
    private final TransactionTemplate transaction;
    private final Clock clock;

    /**
     * Problems already written to the event log: file name to "file text + message". A problem
     * is reported again only when the file or the message changes, not on every tick.
     */
    private final Map<String, String> reportedErrors = new HashMap<>();

    public BacklogService(@Value("${gleaner.config-dir}") String configDir, BacklogProperties properties,
            TaskFileReader taskReader, RoutesFileReader routesReader, TaskRepository tasks, RouteRepository routes,
            ExecutorRepository executors, PlanRepository plans, EventRepository events,
            TransactionTemplate transaction, Clock clock) {
        this.routesFile = Path.of(configDir, ROUTES_FILE);
        this.tasksDir = Path.of(configDir, "tasks");
        this.properties = properties;
        this.taskReader = taskReader;
        this.routesReader = routesReader;
        this.tasks = tasks;
        this.routes = routes;
        this.executors = executors;
        this.plans = plans;
        this.events = events;
        this.transaction = transaction;
        this.clock = clock;
    }

    // ---------------------------------------------------------------- YAML to database

    /**
     * First sync, once the app is fully started. That is after usage.PlanSync has loaded the
     * plans, which executors are checked against.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void syncOnStartup() {
        SyncReport report = sync();
        log.info("Backlog loaded: {} task(s), {} file(s) with errors", report.tasksLoaded(), report.errors());
    }

    /**
     * Copies config/routes.yaml and config/tasks/*.yaml into the database. Safe to call as
     * often as you like: files that did not change cause no writes.
     *
     * <ul>
     * <li>A new task file adds a task (status {@code ready}, or {@code needs_review} if the file says so).</li>
     * <li>A changed file updates the definition; status and last run are kept.</li>
     * <li>A file that is gone marks its task {@code removed}; if it comes back the task starts over.</li>
     * <li>A file with a mistake is skipped: the task keeps its last good definition, and one
     * {@code config_error} event is written per change of the file. Other files are not affected.</li>
     * </ul>
     */
    public synchronized SyncReport sync() {
        Map<String, String> errors = new LinkedHashMap<>();
        Map<String, String> fileTexts = new HashMap<>();

        RoutesFile routesConfig = readRoutesFile(errors, fileTexts);
        Map<String, TaskDefinition> definitions = readTaskFiles(errors, fileTexts);

        // One transaction, so a reader never sees a route with half its executors.
        int[] counts = transaction.execute(status -> {
            if (routesConfig != null) {
                applyRoutes(routesConfig, errors);
            }
            return applyTasks(definitions, errors);
        });

        reportErrors(errors, fileTexts);
        return new SyncReport(definitions.size(), counts[0], counts[1], counts[2], errors.size());
    }

    /** Returns null (and notes the error) when routes.yaml is missing or cannot be parsed. */
    private RoutesFile readRoutesFile(Map<String, String> errors, Map<String, String> fileTexts) {
        if (!Files.isRegularFile(routesFile)) {
            errors.put(ROUTES_FILE, "file not found at " + routesFile.toAbsolutePath().normalize());
            return null;
        }
        try {
            String text = Files.readString(routesFile);
            fileTexts.put(ROUTES_FILE, text);
            return routesReader.parse(text);
        } catch (IOException | InvalidConfigException e) {
            errors.put(ROUTES_FILE, e.getMessage());
            return null;
        }
    }

    /** Parses every *.yaml and *.yml file directly inside config/tasks (subfolders are not read). */
    private Map<String, TaskDefinition> readTaskFiles(Map<String, String> errors, Map<String, String> fileTexts) {
        Map<String, TaskDefinition> definitions = new LinkedHashMap<>();
        for (Path file : listTaskFiles()) {
            String name = "tasks/" + file.getFileName();
            try {
                String text = Files.readString(file);
                fileTexts.put(name, text);
                TaskDefinition definition = taskReader.parse(file.getFileName().toString(), text);
                TaskDefinition sameId = definitions.putIfAbsent(definition.id(), definition);
                if (sameId != null) {
                    errors.put(name, "id '%s' is already used by %s".formatted(definition.id(), sameId.file()));
                }
            } catch (IOException | InvalidConfigException e) {
                errors.put(name, e.getMessage());
            }
        }
        return definitions;
    }

    private List<Path> listTaskFiles() {
        if (!Files.isDirectory(tasksDir)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(tasksDir)) {
            return files.filter(Files::isRegularFile)
                    .filter(f -> f.getFileName().toString().matches(".+\\.ya?ml"))
                    .sorted()
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException("Could not list " + tasksDir, e);
        }
    }

    /**
     * Mirrors executors and routes. An entry that points at something unknown (a plan that is
     * not in plans.yaml, an executor that is not defined) is skipped and keeps its last good
     * version; an entry that is gone from the file is switched off.
     */
    private void applyRoutes(RoutesFile config, Map<String, String> errors) {
        List<String> problems = new ArrayList<>();
        Set<String> planIds = plans.findAll().stream().map(Plan::id).collect(Collectors.toSet());

        Set<String> usableExecutors = new HashSet<>();
        Set<String> listedExecutors = new HashSet<>();
        for (Executor executor : config.executors()) {
            listedExecutors.add(executor.id());
            if (!planIds.contains(executor.planId())) {
                problems.add("executor '%s' uses plan '%s', which is not in plans.yaml"
                        .formatted(executor.id(), executor.planId()));
                continue;
            }
            executors.upsert(executor);
            usableExecutors.add(executor.id());
        }
        for (Executor existing : executors.findActive()) {
            if (!listedExecutors.contains(existing.id())) {
                executors.deactivate(existing.id());
            }
        }

        Set<String> listedRoutes = new HashSet<>();
        for (RouteEntry route : config.routes()) {
            listedRoutes.add(route.id());
            List<String> unknown = route.executorIds().stream().filter(id -> !usableExecutors.contains(id)).toList();
            if (!unknown.isEmpty()) {
                problems.add("route '%s' lists unknown executor(s) %s".formatted(route.id(), unknown));
                continue;
            }
            routes.upsert(route.id(), route.name(), route.executorIds());
        }
        for (RouteRepository.RouteRow existing : routes.findActive()) {
            if (!listedRoutes.contains(existing.id())) {
                routes.deactivate(existing.id());
            }
        }

        if (!problems.isEmpty()) {
            errors.put(ROUTES_FILE, String.join("; ", problems));
        }
    }

    /** Mirrors tasks. Returns how many were added, updated and removed. */
    private int[] applyTasks(Map<String, TaskDefinition> definitions, Map<String, String> errors) {
        Instant now = clock.instant();
        Map<String, Task> existing = new HashMap<>();
        for (Task task : tasks.findAll()) {
            existing.put(task.id(), task);
        }
        Set<String> routeIds = activeRouteIds();
        Set<String> knownTaskIds = new HashSet<>(existing.keySet());
        knownTaskIds.addAll(definitions.keySet());

        int added = 0;
        int updated = 0;
        Set<String> goodIds = new HashSet<>();
        for (TaskDefinition definition : definitions.values()) {
            String problem = referenceProblem(definition, routeIds, knownTaskIds);
            if (problem != null) {
                errors.put("tasks/" + definition.file(), problem);
                continue;
            }
            goodIds.add(definition.id());
            Task current = existing.get(definition.id());
            if (current == null) {
                tasks.insert(definition, definition.initialStatus(), now);
                if (definition.initialStatus() == TaskStatus.NEEDS_REVIEW) {
                    events.append(now, "task_needs_review", "task '%s' (%s) waits for your review"
                            .formatted(definition.title(), definition.id()), EventRepository.Subject.task(definition.id()));
                }
                added++;
                continue;
            }
            if (!current.definition().equals(definition)) {
                tasks.updateDefinition(definition, now);
                updated++;
            }
            if (current.status() == TaskStatus.REMOVED) {
                tasks.setStatus(definition.id(), definition.initialStatus(), now);
            }
        }

        // A task is removed when its file is gone, not when its file is merely broken.
        Set<String> brokenFiles = errors.keySet();
        int removed = 0;
        for (Task task : existing.values()) {
            boolean fileIsBroken = brokenFiles.contains("tasks/" + task.file());
            if (task.status() != TaskStatus.REMOVED && !goodIds.contains(task.id()) && !fileIsBroken) {
                tasks.setStatus(task.id(), TaskStatus.REMOVED, now);
                removed++;
            }
        }
        return new int[] { added, updated, removed };
    }

    /** Checks what a task points at. Returns a message for the owner, or null when all is well. */
    private String referenceProblem(TaskDefinition task, Set<String> routeIds, Set<String> knownTaskIds) {
        if (!routeIds.contains(task.routeId())) {
            return "route '%s' is not in routes.yaml".formatted(task.routeId());
        }
        if (task.spawn() != null && task.spawn().routeId() != null && !routeIds.contains(task.spawn().routeId())) {
            return "output.spawn_tasks.route '%s' is not in routes.yaml".formatted(task.spawn().routeId());
        }
        if (task.parentTaskId() != null && !knownTaskIds.contains(task.parentTaskId())) {
            return "parent '%s' is not a known task".formatted(task.parentTaskId());
        }
        if (task.id().equals(task.parentTaskId())) {
            return "a task cannot be its own parent";
        }
        return null;
    }

    private Set<String> activeRouteIds() {
        return routes.findActive().stream().map(RouteRepository.RouteRow::id).collect(Collectors.toSet());
    }

    /** Writes one {@code config_error} event per new or changed problem, and forgets problems that went away. */
    private void reportErrors(Map<String, String> errors, Map<String, String> fileTexts) {
        reportedErrors.keySet().retainAll(errors.keySet());
        errors.forEach((file, message) -> {
            String fingerprint = fileTexts.getOrDefault(file, "") + "\u0000" + message;
            if (!fingerprint.equals(reportedErrors.put(file, fingerprint))) {
                log.warn("Config error in {}: {}", file, message);
                events.append(clock.instant(), "config_error", file + ": " + message);
            }
        });
    }

    // ---------------------------------------------------------------- reading

    /**
     * The tasks the dispatcher may run now, first to run first: status {@code ready}, enabled,
     * on an existing route, and (for evergreen templates) not run within their {@code every}
     * interval. The order is explained in {@link CandidateOrder}. This does not look at quota;
     * whether a task fits is the dispatcher's job.
     */
    public List<Task> candidates(Instant now) {
        return tasks.findDispatchable().stream()
                .filter(task -> CandidateOrder.isDue(task, now))
                .sorted(CandidateOrder.comparator(now, properties.deadlinePromotion()))
                .toList();
    }

    public Optional<Task> find(String id) {
        return tasks.findById(id);
    }

    /** @throws TaskNotFoundException when there is no such task */
    public Task get(String id) {
        return tasks.findById(id).orElseThrow(() -> new TaskNotFoundException(id));
    }

    /**
     * Tasks in tier, rank and creation order.
     *
     * @param status only tasks in this status; null means every status except {@code removed}
     * @param tier   only tasks in this tier; null means all tiers
     */
    public List<Task> tasks(TaskStatus status, Tier tier) {
        return tasks.findAll().stream()
                .filter(task -> status != null ? task.status() == status : task.status() != TaskStatus.REMOVED)
                .filter(task -> tier == null || task.tier() == tier)
                .toList();
    }

    /**
     * A route with its executors in the order they should be tried.
     *
     * @throws UnknownRouteException when the route is not (or no longer) in routes.yaml
     */
    public Route route(String id) {
        RouteRepository.RouteRow row = routes.findActiveById(id).orElseThrow(() -> new UnknownRouteException(id));
        return new Route(row.id(), row.name(), executors.findByRoute(row.id()));
    }

    /** Every route in routes.yaml, by id. */
    public List<Route> routes() {
        return routes.findActive().stream()
                .map(row -> new Route(row.id(), row.name(), executors.findByRoute(row.id())))
                .toList();
    }

    /** Every executor in routes.yaml, by id. */
    public List<Executor> executors() {
        return executors.findActive();
    }

    // ---------------------------------------------------------------- filing and editing tasks

    /**
     * Files a new task: checks it, writes {@code config/tasks/<id>.yaml} and syncs. The file is
     * the source of truth from then on, exactly as if it had been written by hand.
     *
     * @throws InvalidConfigException when a field is wrong or the route does not exist
     * @throws TaskConflictException  when the id is already taken
     */
    public synchronized Task create(NewTask newTask) {
        sync();
        if (newTask.title() == null || newTask.title().isBlank()) {
            throw new InvalidConfigException("title is required");
        }
        String id = newTask.id() != null ? newTask.id() : freeIdFor(newTask.title());
        TaskFileReader.checkId(id);
        String fileName = id + ".yaml";
        Path file = tasksDir.resolve(fileName);
        if (tasks.findById(id).isPresent() || Files.exists(file)) {
            throw new TaskConflictException("A task with id '" + id + "' already exists.");
        }

        // Read the text back before writing it, so the API and hand-written files obey the same rules.
        String yaml = TaskFileWriter.toYaml(id, newTask);
        TaskDefinition definition = taskReader.parse(fileName, yaml);
        Set<String> knownTaskIds = tasks.findAll().stream().map(Task::id).collect(Collectors.toSet());
        String problem = referenceProblem(definition, activeRouteIds(), knownTaskIds);
        if (problem != null) {
            throw new InvalidConfigException(problem);
        }

        try {
            ConfigFiles.createNew(file, yaml);
        } catch (FileAlreadyExistsException e) {
            throw new TaskConflictException("A task with id '" + id + "' already exists.");
        } catch (IOException e) {
            throw new UncheckedIOException("Could not write " + file, e);
        }
        sync();
        return get(id);
    }

    /** Makes an id from a title ("Write tests!" becomes {@code write-tests}), adding -2, -3, ... if it is taken. */
    private String freeIdFor(String title) {
        String slug = title.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (slug.isEmpty()) {
            slug = "task";
        }
        if (slug.length() > 50) {
            slug = slug.substring(0, 50).replaceAll("-+$", "");
        }
        String id = slug;
        for (int n = 2; tasks.findById(id).isPresent() || Files.exists(tasksDir.resolve(id + ".yaml")); n++) {
            id = slug + "-" + n;
        }
        return id;
    }

    /**
     * Changes what a task is: the change is applied to what the task's file says now, the
     * result is written back to that file, then synced, so the edit survives every later sync
     * exactly like an edit made by hand. The task keeps its id, file, parent, source, status and
     * last run.
     *
     * <p>The change is applied here, under the same lock as {@link #sync()}, to the file as it
     * is at this moment. So an edit made by hand since the last sync is kept, and two edits at
     * once cannot undo each other. A file that does not read cleanly now is not overwritten:
     * the owner has to fix it first.
     *
     * <p>A change of the rank alone rewrites only the {@code rank:} line, so comments and the
     * rest of a hand-written file stay untouched. Any other change writes the whole file again
     * in the layout of files the API writes: every field is spelled out and comments are lost.
     * An edit that changes nothing writes nothing.
     *
     * <p>Not allowed: changing the id or the parent (400), editing a task while it runs, or a
     * task whose file is gone or broken (409). The new definition is checked like a new task:
     * the same reader, the same rules, the route must exist. While the edit is checked and
     * written, the task is held so a run cannot start on it until the new definition is in.
     *
     * @param edit gets the definition in the file now and returns the full new definition. In
     *             it, null fields get the defaults of a task file, except needsReview, where
     *             null means true as for {@link #create}. Its id and parentTaskId must be null
     *             or the task's own; its source is ignored. It may throw to refuse the change.
     * @throws InvalidConfigException when a field is wrong or the route does not exist
     * @throws TaskConflictException  when the task is running, or its file is gone or does not read
     * @throws TaskNotFoundException  when there is no such task
     */
    public synchronized Task update(String id, Function<TaskDefinition, NewTask> edit) {
        sync();
        Task task = get(id);
        Path file = fileOf(task);
        return transaction.execute(status -> {
            if (!tasks.holdUnlessRunning(id)) {
                throw new TaskConflictException(("Cannot edit task '%s' while it runs. Wait for the run to end, "
                        + "or cancel the run first.").formatted(id));
            }
            String text = readTaskFile(file);
            TaskDefinition current = parseForEdit(task, text);
            NewTask edited = edit.apply(current);
            if (edited.id() != null && !edited.id().equals(id)) {
                throw new InvalidConfigException("id cannot be changed (task '%s', got '%s')".formatted(id, edited.id()));
            }
            if (!Objects.equals(edited.parentTaskId(), current.parentTaskId())) {
                throw new InvalidConfigException("parentTaskId cannot be changed: it says which template filed the task");
            }

            NewTask kept = new NewTask(id, edited.title(), edited.tier(), edited.rank(), edited.kind(), edited.prompt(),
                    edited.workspace(), edited.delivery(), edited.costPercent(), edited.maxMinutes(), edited.routeId(),
                    edited.deadline(), edited.every(), edited.spawn(), edited.needsReview(), edited.enabled(),
                    current.parentTaskId(), current.source());
            String yaml = TaskFileWriter.toYaml(id, kept);
            TaskDefinition definition = taskReader.parse(task.file(), yaml);
            Set<String> knownTaskIds = tasks.findAll().stream().map(Task::id).collect(Collectors.toSet());
            String problem = referenceProblem(definition, activeRouteIds(), knownTaskIds);
            if (problem != null) {
                throw new InvalidConfigException(problem);
            }

            if (!definition.equals(current)) {
                String changed = definition.equals(withRank(current, definition.rank()))
                        ? withRankLine(task, text, definition.rank())
                        : yaml;
                try {
                    ConfigFiles.replace(file, changed);
                } catch (IOException e) {
                    throw new UncheckedIOException("Could not rewrite " + file, e);
                }
            }
            // Also when nothing was written: the file may have changed by hand since the last sync.
            sync();
            return get(id);
        });
    }

    /** The task's file in config/tasks. @throws TaskConflictException when the task has none any more */
    private Path fileOf(Task task) {
        Path file = task.file() == null ? null : tasksDir.resolve(task.file());
        if (task.status() == TaskStatus.REMOVED || file == null || !Files.isRegularFile(file)) {
            throw new TaskConflictException("Task '" + task.id() + "' has no file in config/tasks any more.");
        }
        return file;
    }

    private static String readTaskFile(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read " + file, e);
        }
    }

    /**
     * What the task's file says now. An edit starts from this, never from the copy in the
     * database, which can be older.
     *
     * @throws TaskConflictException when the file does not read cleanly, or names another task now
     */
    private TaskDefinition parseForEdit(Task task, String text) {
        TaskDefinition current;
        try {
            current = taskReader.parse(task.file(), text);
        } catch (InvalidConfigException e) {
            throw new TaskConflictException(("tasks/%s has a mistake (%s). Fix the file first, then edit the task "
                    + "again; it is not overwritten while it is broken.").formatted(task.file(), e.getMessage()));
        }
        if (!current.id().equals(task.id())) {
            throw new TaskConflictException("tasks/%s now says id '%s', not '%s'. Fix the file first, then edit again."
                    .formatted(task.file(), current.id(), task.id()));
        }
        return current;
    }

    private static TaskDefinition withRank(TaskDefinition d, int rank) {
        return new TaskDefinition(d.id(), d.title(), d.tier(), rank, d.kind(), d.prompt(), d.workspace(), d.delivery(),
                d.estimate(), d.routeId(), d.parentTaskId(), d.needsReview(), d.enabled(), d.deadline(), d.every(),
                d.spawn(), d.source(), d.file());
    }

    /**
     * The file text with only its {@code rank:} line changed; comments and everything else stay
     * as they are.
     *
     * @throws TaskConflictException when the line cannot be changed safely
     */
    private String withRankLine(Task task, String text, int rank) {
        String changed = TaskFileWriter.withRank(text, rank);
        try {
            TaskDefinition check = taskReader.parse(task.file(), changed);
            if (!check.id().equals(task.id()) || check.rank() != rank) {
                throw new InvalidConfigException("the rank line could not be found");
            }
        } catch (InvalidConfigException e) {
            throw new TaskConflictException("Could not change the rank in tasks/%s (%s). Fix the file by hand."
                    .formatted(task.file(), e.getMessage()));
        }
        return changed;
    }

    /**
     * Files the follow-up tasks an evergreen template wrote in its answer ({@link SpawnedTasks}
     * reads them). Each one goes through {@link #create} with the template's spawn settings,
     * so it gets a file in config/tasks like any other task and, by default, waits for review.
     *
     * <p>Nothing here throws for a bad answer. An entry that is not a valid task is skipped
     * with a {@code spawn_error} event, a task the template already filed and that is still
     * open is skipped with a {@code spawn_skipped} event, and at most {@code max} tasks are
     * filed per run; what is over the limit is dropped with one {@code spawn_error} event.
     *
     * @param answer the text the run wrote to the outbox
     * @param runId  for the event messages
     * @return the tasks that were filed
     */
    public List<Task> fileSpawnedTasks(Task template, String answer, long runId, int max) {
        String who = "Run %d of '%s'".formatted(runId, template.id());
        SpawnedTasks.Parsed parsed = SpawnedTasks.parse(answer, template);
        if (parsed.problem() != null) {
            events.append(clock.instant(), "spawn_error", "%s filed no tasks: %s".formatted(who, parsed.problem()));
            return List.of();
        }
        List<Task> filed = new ArrayList<>();
        int overLimit = 0;
        int errors = 0;
        for (SpawnedTasks.Entry entry : parsed.entries()) {
            String problem = entry.error();
            if (problem == null && filed.size() >= max) {
                overLimit++;
                continue;
            }
            if (problem == null && hasOpenTaskFrom(template.id(), entry.task().title())) {
                events.append(clock.instant(), "spawn_skipped",
                        "%s: %s was not filed again, an open task with that title from this template exists"
                                .formatted(who, entry.label()));
                continue;
            }
            if (problem == null) {
                try {
                    Task task = create(entry.task());
                    filed.add(task);
                    events.append(clock.instant(), "task_spawned", "%s filed task '%s' (%s); %s".formatted(who, task.id(),
                            task.title(), task.status() == TaskStatus.NEEDS_REVIEW ? "it waits for your review" : "it is ready"));
                    continue;
                } catch (IllegalArgumentException | TaskConflictException e) {
                    problem = e.getMessage();
                }
            }
            errors++;
            // A broken answer can hold many bad entries; the log gets the first few.
            if (errors <= MAX_SPAWN_ERROR_EVENTS) {
                events.append(clock.instant(), "spawn_error", "%s: %s was not filed: %s".formatted(who, entry.label(), problem));
            }
        }
        if (errors > MAX_SPAWN_ERROR_EVENTS) {
            events.append(clock.instant(), "spawn_error", "%s: %d more invalid entr%s not filed".formatted(who,
                    errors - MAX_SPAWN_ERROR_EVENTS, errors - MAX_SPAWN_ERROR_EVENTS == 1 ? "y was" : "ies were"));
        }
        if (overLimit > 0) {
            events.append(clock.instant(), "spawn_error",
                    "%s: %d more task(s) were ignored, one run may file at most %d (gleaner.dispatch.max-spawned-tasks)"
                            .formatted(who, overLimit, max));
        }
        return filed;
    }

    /** True when the template already filed a task with this title that is not finished, cancelled or removed. */
    private boolean hasOpenTaskFrom(String templateId, String title) {
        Set<TaskStatus> closed = EnumSet.of(TaskStatus.DONE, TaskStatus.CANCELLED, TaskStatus.REMOVED);
        return tasks.findAll().stream().anyMatch(task -> templateId.equals(task.parentTaskId())
                && !closed.contains(task.status()) && task.title().equalsIgnoreCase(title.strip()));
    }

    // ---------------------------------------------------------------- status changes by the owner

    /** {@code needs_review} to {@code ready}: the owner accepts a task filed by an agent or spawned by a template. */
    public Task approve(String id) {
        return changeStatus(id, "approve", EnumSet.of(TaskStatus.NEEDS_REVIEW), TaskStatus.READY);
    }

    /** Takes a task out of the queue for good. A running task cannot be cancelled here. */
    public Task cancel(String id) {
        return changeStatus(id, "cancel",
                EnumSet.of(TaskStatus.NEEDS_REVIEW, TaskStatus.READY, TaskStatus.PAUSED, TaskStatus.FAILED),
                TaskStatus.CANCELLED);
    }

    /** {@code ready} to {@code paused}. A task still waiting for review is not paused; it already waits. */
    public Task pause(String id) {
        return changeStatus(id, "pause", EnumSet.of(TaskStatus.READY), TaskStatus.PAUSED);
    }

    /** Back into the queue: {@code paused} to {@code ready}, and also {@code failed} to {@code ready} (a retry). */
    public Task resume(String id) {
        return changeStatus(id, "resume", EnumSet.of(TaskStatus.PAUSED, TaskStatus.FAILED), TaskStatus.READY);
    }

    // ---------------------------------------------------------------- status changes by the dispatcher

    /**
     * {@code ready} to {@code running}. Call it just before a run starts.
     *
     * @throws TaskConflictException when the task is not {@code ready} (someone paused it meanwhile, say)
     */
    public Task markRunning(String id) {
        return changeStatus(id, "start", EnumSet.of(TaskStatus.READY), TaskStatus.RUNNING);
    }

    /**
     * A run ended well. A normal task becomes {@code done}. An evergreen template never does:
     * it goes back to {@code ready} and its last run is stamped, so it waits {@code every} again.
     */
    public Task markDone(String id) {
        return finishRun(id, TaskStatus.DONE);
    }

    /**
     * A run ended badly. A normal task becomes {@code failed} until the owner resumes or cancels
     * it. An evergreen template goes back to {@code ready} with its last run stamped, so a
     * failing template is retried once per {@code every}, not on every tick.
     */
    public Task markFailed(String id) {
        return finishRun(id, TaskStatus.FAILED);
    }

    /**
     * A run was stopped because its plan (or everything) was paused. Nothing is wrong with the
     * task, so it goes back to {@code ready} and is picked again once the pause is lifted. An
     * evergreen template's last run is not stamped: the run did not finish, so it does not
     * have to wait {@code every} before the next try.
     */
    public Task markInterrupted(String id) {
        return changeStatus(id, "put back", EnumSet.of(TaskStatus.RUNNING), TaskStatus.READY);
    }

    private Task finishRun(String id, TaskStatus outcome) {
        Task task = get(id);
        if (task.tier() != Tier.EVERGREEN) {
            return changeStatus(id, "finish", EnumSet.of(TaskStatus.RUNNING), outcome);
        }
        Task ready = changeStatus(id, "finish", EnumSet.of(TaskStatus.RUNNING), TaskStatus.READY);
        return recordEvergreenRun(ready.id(), clock.instant());
    }

    /**
     * Stamps when an evergreen template last ran, without touching its status. Until
     * {@code at + every} it is left out of {@link #candidates(Instant)}. {@link #markDone} and
     * {@link #markFailed} already do this; call it directly to count a run that did not go
     * through them.
     */
    public Task recordEvergreenRun(String id, Instant at) {
        Task task = get(id);
        if (task.tier() != Tier.EVERGREEN) {
            throw new TaskConflictException("Task '" + id + "' is not an evergreen template.");
        }
        tasks.setLastRunAt(id, at, clock.instant());
        return get(id);
    }

    private Task changeStatus(String id, String action, Collection<TaskStatus> from, TaskStatus to) {
        if (!tasks.changeStatus(id, from, to, clock.instant())) {
            Task task = get(id);
            throw new TaskConflictException("Cannot %s task '%s': it is %s (must be %s).".formatted(
                    action, id, EnumText.of(task.status()),
                    from.stream().map(EnumText::of).collect(Collectors.joining(" or "))));
        }
        return get(id);
    }
}
