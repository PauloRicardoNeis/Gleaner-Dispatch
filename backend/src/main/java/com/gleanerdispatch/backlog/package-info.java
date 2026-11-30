/**
 * The backlog: tasks, their three tiers (scheduled, backlog, evergreen), routes and executors.
 * Definitions are YAML files under the config folder ({@code routes.yaml} and {@code tasks/*.yaml});
 * {@link com.gleanerdispatch.backlog.BacklogService} mirrors them into the database and is the
 * only door the API and the dispatcher use. The file format is explained in docs/tasks.md.
 */
package com.gleanerdispatch.backlog;
