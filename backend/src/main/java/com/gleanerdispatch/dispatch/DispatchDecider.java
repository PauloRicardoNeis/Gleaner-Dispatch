package com.gleanerdispatch.dispatch;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.ToDoubleFunction;

import com.gleanerdispatch.backlog.Executor;
import com.gleanerdispatch.backlog.Task;

/**
 * The dispatch rules on their own: which task goes to which executor. No database, no Spring
 * and no clock in here; {@link DispatchService} collects the inputs and acts on the result.
 *
 * <p>Tasks are taken in the order given. Each one goes to the first executor in its route
 * that can do the task's kind, whose plan is not paused, not busy, and has at least the
 * task's estimated cost left in its budget. The cost is then taken off that plan's budget for
 * the rest of this pass, so two tasks can never claim the same spare capacity. A task that
 * fits nowhere is skipped with a reason, and the tasks after it are still looked at: a
 * smaller one may fit.
 */
public final class DispatchDecider {

    /** Estimates and budgets are sums of decimals; this keeps 6 + 3 fitting into 9. */
    private static final double TOLERANCE = 1e-9;

    private DispatchDecider() {
    }

    /**
     * What was decided about one task.
     *
     * @param executor        the executor that gets the task; null when the task is skipped
     * @param reason          one plain sentence: why this executor, or why none
     * @param spendableBefore the executor's plan budget left just before this task; null when skipped
     */
    public record Choice(Task task, Executor executor, String reason, Double spendableBefore) {

        public boolean chosen() {
            return executor != null;
        }
    }

    /**
     * @param candidates    ready tasks, first to run first
     * @param routes        route id to that route's executors in the order to try them
     * @param budgets       plan id to the percent the plan may spend now; a missing plan has 0
     * @param pausedPlans   plans the owner paused
     * @param busyPlans     plans that already have a run in progress
     * @param oneRunPerPlan true: a plan that was given a task counts as busy for the rest of
     *                      this pass, because only one run per plan may be going at a time
     * @return one choice per candidate, in the same order
     */
    public static List<Choice> decide(List<Task> candidates, Map<String, List<Executor>> routes,
            Map<String, Double> budgets, Set<String> pausedPlans, Set<String> busyPlans, boolean oneRunPerPlan) {
        return decide(candidates, routes, budgets, pausedPlans, busyPlans, oneRunPerPlan,
                task -> task.estimate().costPercent());
    }

    /**
     * The same, with the cost of each task given by the caller instead of read from the task's
     * file. {@link DispatchService} passes the estimate learned from past runs.
     *
     * @param cost what one run of a task is expected to cost, in percent of the plan's longest window
     */
    public static List<Choice> decide(List<Task> candidates, Map<String, List<Executor>> routes,
            Map<String, Double> budgets, Set<String> pausedPlans, Set<String> busyPlans, boolean oneRunPerPlan,
            ToDoubleFunction<Task> cost) {
        Map<String, Double> remaining = new HashMap<>(budgets);
        Set<String> takenThisPass = new HashSet<>();
        List<Choice> choices = new ArrayList<>();
        for (Task task : candidates) {
            double taskCost = cost.applyAsDouble(task);
            List<Executor> executors = routes.get(task.routeId());
            if (executors == null) {
                choices.add(new Choice(task, null, "route '%s' does not exist".formatted(task.routeId()), null));
                continue;
            }
            if (executors.isEmpty()) {
                choices.add(new Choice(task, null, "route '%s' has no executors".formatted(task.routeId()), null));
                continue;
            }
            List<String> passedOver = new ArrayList<>();
            Choice choice = null;
            for (Executor executor : executors) {
                String plan = executor.planId();
                double left = remaining.getOrDefault(plan, 0.0);
                String obstacle;
                if (!executor.canDo(task.kind())) {
                    obstacle = "cannot do %s tasks".formatted(task.kind().name().toLowerCase(Locale.ROOT));
                } else if (pausedPlans.contains(plan)) {
                    obstacle = "plan %s is paused".formatted(plan);
                } else if (busyPlans.contains(plan)) {
                    obstacle = "plan %s already has a run in progress".formatted(plan);
                } else if (takenThisPass.contains(plan)) {
                    obstacle = "plan %s was already given a task in this tick (one run per plan)".formatted(plan);
                } else if (taskCost > left + TOLERANCE) {
                    obstacle = "plan %s has %s%% spendable, the task needs %s%%".formatted(
                            plan, Percent.text(left), Percent.text(taskCost));
                } else {
                    obstacle = null;
                }
                if (obstacle != null) {
                    passedOver.add(executor.id() + ": " + obstacle);
                    continue;
                }
                remaining.put(plan, Math.max(0, left - taskCost));
                if (oneRunPerPlan) {
                    takenThisPass.add(plan);
                }
                String reason = passedOver.isEmpty()
                        ? "first executor in route '%s'".formatted(task.routeId())
                        : "first executor in route '%s' with room (%s)".formatted(
                                task.routeId(), String.join("; ", passedOver));
                choice = new Choice(task, executor, reason, left);
                break;
            }
            choices.add(choice != null ? choice : new Choice(task, null, String.join("; ", passedOver), null));
        }
        return choices;
    }
}
