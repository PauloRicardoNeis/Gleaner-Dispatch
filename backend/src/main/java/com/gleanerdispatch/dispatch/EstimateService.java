package com.gleanerdispatch.dispatch;

import java.util.List;

import org.springframework.stereotype.Service;

import com.gleanerdispatch.backlog.Task;
import com.gleanerdispatch.backlog.Tier;
import com.gleanerdispatch.store.RunRepository;

/**
 * Refines a task's cost estimate from what past runs really cost. The number in the task's
 * file ({@code estimate.cost_percent}) is the owner's guess and is never changed; this class
 * works out the estimate the dispatcher uses instead.
 *
 * <ul>
 * <li>An evergreen template learns from its own successful runs.</li>
 * <li>A one-off task has no past runs of its own, so it learns from successful runs of other
 * one-off tasks of the same kind on the same route.</li>
 * <li>Fewer than {@code estimate-min-runs} (3) such runs: the manual guess is used as it is.</li>
 * <li>Otherwise the two are blended, see {@link TaskEstimate#blend}. Only the latest
 * {@value #HISTORY_RUNS} runs count.</li>
 * </ul>
 *
 * Only runs whose cost could be measured count (see {@link RunCost}). The measured cost
 * includes whatever the owner used on the plan during the run, so learned estimates err on
 * the high side.
 */
@Service
public class EstimateService {

    /** How many past runs the average looks at. */
    static final int HISTORY_RUNS = 20;

    private final RunRepository runs;
    private final DispatchProperties settings;

    public EstimateService(RunRepository runs, DispatchProperties settings) {
        this.runs = runs;
        this.settings = settings;
    }

    /** The estimate the dispatcher uses for the task right now. */
    public TaskEstimate estimateFor(Task task) {
        double manual = task.estimate().costPercent();
        boolean ownRuns = task.tier() == Tier.EVERGREEN;
        List<Double> costs = ownRuns
                ? runs.findActualCostsOfTask(task.id(), HISTORY_RUNS)
                : runs.findActualCostsOfKindAndRoute(task.kind(), task.routeId(), HISTORY_RUNS);
        String basis = ownRuns ? "same_task" : "same_kind_and_route";
        String ofWhat = ownRuns
                ? "of this task"
                : "of %s tasks on route %s".formatted(task.kind().name().toLowerCase(java.util.Locale.ROOT), task.routeId());
        if (costs.isEmpty()) {
            return new TaskEstimate(task.id(), manual, manual, false, 0, null, basis,
                    "your guess of %s%% (no past run %s has a measured cost yet)".formatted(Percent.text(manual), ofWhat));
        }
        double average = costs.stream().mapToDouble(Double::doubleValue).average().orElseThrow();
        int minRuns = settings.estimateMinRuns();
        if (costs.size() < minRuns) {
            return new TaskEstimate(task.id(), manual, manual, false, costs.size(), round(average), basis,
                    "your guess of %s%% (%d past run(s) %s with a measured cost, %d needed before they count)"
                            .formatted(Percent.text(manual), costs.size(), ofWhat, minRuns));
        }
        double blended = round(TaskEstimate.blend(manual, average, costs.size(), minRuns));
        return new TaskEstimate(task.id(), blended, manual, true, costs.size(), round(average), basis,
                "your guess of %s%% blended with %d past run(s) %s averaging %s%%"
                        .formatted(Percent.text(manual), costs.size(), ofWhat, Percent.text(average)));
    }

    private static double round(double value) {
        return Math.round(value * 100) / 100.0;
    }
}
