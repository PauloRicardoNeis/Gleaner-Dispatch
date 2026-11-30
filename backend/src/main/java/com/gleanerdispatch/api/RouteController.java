package com.gleanerdispatch.api;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.gleanerdispatch.backlog.BacklogService;
import com.gleanerdispatch.backlog.Executor;
import com.gleanerdispatch.backlog.Route;

/** Read-only view of config/routes.yaml: which executors exist and in which order each route tries them. */
@RestController
public class RouteController {

    private final BacklogService backlog;

    public RouteController(BacklogService backlog) {
        this.backlog = backlog;
    }

    @GetMapping("/api/routes")
    public List<Route> routes() {
        return backlog.routes();
    }

    @GetMapping("/api/executors")
    public List<Executor> executors() {
        return backlog.executors();
    }
}
