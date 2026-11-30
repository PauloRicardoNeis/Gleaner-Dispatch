/**
 * The runner: the part that holds provider sign-ins and does the work. It reads usage
 * ({@link com.gleanerdispatch.runner.collectors}) and launches CLI agents
 * ({@link com.gleanerdispatch.runner.executors}).
 *
 * <p>The rest of the app talks to the runner only through small interfaces: for usage,
 * {@link com.gleanerdispatch.runner.collectors.UsageCollector}; for work,
 * {@link com.gleanerdispatch.runner.Runner} with a {@link com.gleanerdispatch.runner.RunJob}
 * going in and a {@link com.gleanerdispatch.runner.RunResult} coming back through a
 * {@link com.gleanerdispatch.runner.RunListener}. That boundary is what lets the runner move
 * to another machine later while the control plane runs on a server. Nothing in this package
 * reads or writes the database.
 */
package com.gleanerdispatch.runner;
