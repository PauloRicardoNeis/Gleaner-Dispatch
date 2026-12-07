package com.gleanerdispatch.runner;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Stops a child process together with everything it started. CLI agents are often a small
 * launcher that starts the real program, which in turn starts shells and build tools; killing
 * only the launcher would leave the rest running and spending quota.
 *
 * <p>The hard part is a process that starts a child at the very moment we look: the child is
 * missing from our list, and once its parent is dead it can no longer be found. So on Linux
 * and macOS the tree is frozen first (SIGSTOP, which a process cannot ignore and under which
 * it cannot start anything), then listed again until no new process turns up, and only then
 * told to stop.
 *
 * <p>A process that has started children is killed outright while it is still frozen (SIGKILL
 * ends a stopped process without letting it run again). Woken up to stop politely, it could
 * start one more child on its way out, and once it is gone that child cannot be found: this made
 * children survive now and then on busy machines. Only processes without children are asked to
 * stop and given the grace period.
 *
 * <p>Windows cannot freeze a process, but it remembers who started a process even after the
 * starter is gone. So there the tree is killed as listed, and then swept: anything started by
 * a process on the list is killed too, until a look turns up nothing new.
 */
public final class ProcessTree {

    private static final boolean WINDOWS = HostOs.current().isWindows();
    /** A tree that still grows after this many looks is growing faster than we can catch it; go on with what we have. */
    private static final int MAX_ROUNDS = 40;
    /** The tree counts as frozen after this many looks in a row, a pause apart, that found nothing new. */
    private static final int QUIET_LOOKS = 3;
    private static final long PAUSE_BETWEEN_LOOKS_MILLIS = 20;

    private ProcessTree() {
    }

    /**
     * Stops the process and all its descendants. On Linux and macOS those that have started
     * children are killed at once; the others are asked to stop (SIGTERM, so they can clean up).
     * On Windows asking is already a kill. Waits up to {@code grace}, then kills whatever is
     * still alive.
     */
    public static void kill(Process process, Duration grace) {
        Set<ProcessHandle> all = freeze(process.toHandle());
        Set<ProcessHandle> polite = all;
        if (!WINDOWS) {
            // Still frozen, so the list of children is complete and cannot grow.
            List<ProcessHandle> parents = all.stream().filter(p -> p.children().findAny().isPresent()).toList();
            parents.forEach(ProcessHandle::destroyForcibly);
            polite = new LinkedHashSet<>(all);
            parents.forEach(polite::remove);
        }
        // A frozen process receives the request to stop as soon as it is woken again.
        polite.forEach(ProcessHandle::destroy);
        signal("CONT", polite);
        CompletableFuture<?>[] exits = all.stream().map(ProcessHandle::onExit).toArray(CompletableFuture[]::new);
        try {
            CompletableFuture.allOf(exits).get(grace.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException | ExecutionException e) {
            // some are still alive; they are killed below
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        all.stream().filter(ProcessHandle::isAlive).forEach(ProcessHandle::destroyForcibly);
        if (WINDOWS) {
            sweep(all);
        }
    }

    /** Kills what the listed processes started after they were listed, and what those started, until nothing new turns up. */
    private static void sweep(Set<ProcessHandle> seen) {
        for (int round = 0; round < MAX_ROUNDS; round++) {
            List<ProcessHandle> fresh = List.copyOf(seen).stream().flatMap(ProcessHandle::descendants)
                    .filter(seen::add).toList();
            if (fresh.isEmpty()) {
                break;
            }
            fresh.forEach(ProcessHandle::destroyForcibly);
        }
    }

    /**
     * Freezes the process and its descendants where the system allows it, and returns all of them.
     *
     * <p>One look that finds nothing new is not proof that the tree is frozen. A request to stop
     * takes a moment to reach every thread of a process, so a program with several threads (a
     * JVM, Node) can still start a child just after it was told to stop, and a child whose
     * creation was already under way only shows up afterwards. So the tree is looked at again,
     * a short pause apart, until several looks in a row find nothing new.
     */
    private static Set<ProcessHandle> freeze(ProcessHandle root) {
        Set<ProcessHandle> seen = new LinkedHashSet<>();
        seen.add(root);
        if (WINDOWS) {
            // Nothing can be frozen here; kill() sweeps up afterwards instead.
            root.descendants().forEach(seen::add);
            return seen;
        }
        signal("STOP", List.of(root));
        int quietLooks = 0;
        for (int round = 0; round < MAX_ROUNDS && quietLooks < QUIET_LOOKS; round++) {
            List<ProcessHandle> fresh = root.descendants().filter(seen::add).toList();
            if (fresh.isEmpty()) {
                quietLooks++;
                if (!pause()) {
                    break;
                }
            } else {
                quietLooks = 0;
                signal("STOP", fresh);
            }
        }
        return seen;
    }

    /** Waits a moment between two looks. False when the thread was interrupted, which ends the looking. */
    private static boolean pause() {
        try {
            Thread.sleep(PAUSE_BETWEEN_LOOKS_MILLIS);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /**
     * Sends a signal with the system's {@code kill} program, because Java itself can only ask a
     * process to end or kill it. Does nothing on Windows or when {@code kill} is missing; the tree is
     * then stopped without being frozen first, which is the best that can be done there.
     */
    private static void signal(String name, Collection<ProcessHandle> processes) {
        if (WINDOWS || processes.isEmpty()) {
            return;
        }
        List<String> command = new ArrayList<>(List.of("kill", "-" + name));
        processes.forEach(process -> command.add(String.valueOf(process.pid())));
        try {
            Process kill = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .start();
            if (!kill.waitFor(5, TimeUnit.SECONDS)) {
                kill.destroyForcibly();
            }
        } catch (IOException e) {
            // no kill program here
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
