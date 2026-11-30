package com.gleanerdispatch.backlog;

/** Thrown when a route is not in config/routes.yaml (or was removed from it). The API answers 404. */
public class UnknownRouteException extends RuntimeException {

    public UnknownRouteException(String routeId) {
        super("Unknown route '" + routeId + "'. Routes are defined in config/routes.yaml.");
    }
}
