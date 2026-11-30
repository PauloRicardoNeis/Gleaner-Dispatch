/**
 * The runner: the part that holds provider sign-ins and does the work. It reads usage
 * ({@link com.gleanerdispatch.runner.collectors}) and, from milestone 4, launches CLI agents
 * ({@link com.gleanerdispatch.runner.executors}).
 *
 * <p>The rest of the app talks to the runner only through small interfaces such as
 * {@link com.gleanerdispatch.runner.collectors.UsageCollector}. That boundary is what lets the
 * runner move to another machine later while the control plane runs on a server.
 */
package com.gleanerdispatch.runner;
