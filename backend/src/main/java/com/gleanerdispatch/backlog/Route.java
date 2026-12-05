package com.gleanerdispatch.backlog;

import java.util.List;

/**
 * A named, ordered list of executors. A task names one route, and the dispatcher uses the
 * first executor in it that has room. Defined in config/routes.yaml.
 *
 * @param executors in the order they should be tried
 */
public record Route(String id, String name, List<Executor> executors) {
}
