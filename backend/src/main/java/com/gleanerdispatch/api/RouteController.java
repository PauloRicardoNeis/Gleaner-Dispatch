package com.gleanerdispatch.api;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.gleanerdispatch.backlog.BacklogService;
import com.gleanerdispatch.backlog.Executor;
import com.gleanerdispatch.backlog.ExecutorEdit;
import com.gleanerdispatch.backlog.Route;
import com.gleanerdispatch.backlog.RouteEdit;
import com.gleanerdispatch.backlog.RouteEditor;

/**
 * config/routes.yaml over HTTP: which executors exist and in which order each route tries them,
 * and the Settings page's edits of both.
 */
@RestController
public class RouteController {

    /**
     * Body of PATCH /api/routes/{id}: only what is to change.
     *
     * @param executorIds the executors the route tries, best first; replaces the whole list
     */
    public record RouteChanges(String name, List<String> executorIds) {
    }

    /**
     * Body of PATCH /api/executors/{id}: only what is to change.
     *
     * @param planId the plan whose quota the executor's runs spend
     * @param skills the task kinds it may do (code, chat, asset); replaces the whole list, and an
     *               empty list means "anything"
     * @param model  the model to ask for; an empty text goes back to the tool's own default
     */
    public record ExecutorChanges(String planId, List<String> skills, String model) {
    }

    private final BacklogService backlog;
    private final RouteEditor editor;

    public RouteController(BacklogService backlog, RouteEditor editor) {
        this.backlog = backlog;
        this.editor = editor;
    }

    @GetMapping("/api/routes")
    public List<Route> routes() {
        return backlog.routes();
    }

    @GetMapping("/api/executors")
    public List<Executor> executors() {
        return backlog.executors();
    }

    /**
     * Changes a route: the new name or executor order is written into config/routes.yaml, in
     * place, and used from the next dispatcher pass on. 400 for a route that breaks a rule
     * (no executor, one listed twice, one that does not exist), 404 for an unknown route, 409
     * when routes.yaml has a mistake or cannot be changed safely (nothing is written then).
     */
    @PatchMapping("/api/routes/{id}")
    public Route patchRoute(@PathVariable String id, @RequestBody RouteChanges changes,
            @RequestHeader(name = Client.HEADER, required = false) String client) {
        return editor.updateRoute(id, new RouteEdit(changes.name(), changes.executorIds()), Client.name(client));
    }

    /**
     * Changes an executor's plan, skills or model in config/routes.yaml, in place. 400 for a
     * value that breaks a rule (an unknown plan or task kind), 404 for an unknown executor, 409
     * when routes.yaml has a mistake or cannot be changed safely (nothing is written then).
     */
    @PatchMapping("/api/executors/{id}")
    public Executor patchExecutor(@PathVariable String id, @RequestBody ExecutorChanges changes,
            @RequestHeader(name = Client.HEADER, required = false) String client) {
        return editor.updateExecutor(id, new ExecutorEdit(changes.planId(), changes.skills(), changes.model()),
                Client.name(client));
    }
}
