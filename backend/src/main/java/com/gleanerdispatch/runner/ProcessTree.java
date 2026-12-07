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
     * Asks the process and all its descendants to stop (SIGTERM on Linux and macOS, so they can
     * clean up; on Windows that is already a kill), waits up to {@code grace}, then kills whatever
     * is still alive.
     */
    public static void kill(Process process, Duration grace) {
        kill(process.toHandle(), grace);
    }

    private static void kill(ProcessHandle root, Duration grace) {
        Set<ProcessHandle> all = freeze(root);
        // A frozen process receives the request to stop as soon as it is woken again.
        all.forEach(ProcessHandle::destroy);
        signal("CONT", all);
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

    /**
     * What a running process has started, as far as looking now and then can tell, so that
     * whatever it leaves running when it ends can still be stopped. Once a process has ended, Linux
     * and macOS no longer know which processes it started; they have to be noted while it runs.
     *
     * <p>This is a best effort, not a fence: a process whose starter ended before any look saw
     * it is not known here and survives. (Windows still lists what the ended process itself
     * started, so there the gap is only further down the tree.) Not safe for use by several threads.
     */
    public static final class Offspring {

        private final ProcessHandle root;
        private final Set<ProcessHandle> seen = new LinkedHashSet<>();

        public Offspring(Process process) {
            this.root = process.toHandle();
        }

        /** Notes the processes that exist right now. Meant to be called every moment or so while the process runs. */
        public void look() {
            // A handle is a process id together with its start time, so a later process that gets the same id is not mistaken for it.
            seen.removeIf(process -> !process.isAlive());
            root.descendants().forEach(seen::add);
        }

        /**
         * Stops every noted process that is still running, each with everything it started, the
         * way {@link ProcessTree#kill} does. For after the process itself has ended.
         *
         * @return how many were still running
         */
        public int killLeftovers(Duration grace) {
            look(); // Windows still knows what an ended process started
            List<ProcessHandle> alive = seen.stream().filter(ProcessHandle::isAlive).toList();
            for (ProcessHandle process : alive) {
                if (process.isAlive()) { // it may have been started by one before it in the list, and died with that
                    ProcessTree.kill(process, grace);
                }
            }
            return alive.size();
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
