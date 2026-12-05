package com.gleanerdispatch.dispatch;

/**
 * What the dispatcher expects one run of a task to cost, and where that number comes from.
 * All amounts are percent of the plan's longest window.
 *
 * @param taskId               the task this is about
 * @param percent              the estimate the dispatcher uses
 * @param manualPercent        {@code estimate.cost_percent} from the task's file, never changed
 * @param learned              true when past runs moved the estimate away from the manual guess
 * @param runsCounted          how many past runs with a measured cost were found (at most 20)
 * @param averageActualPercent their average cost, or null when there are none
 * @param basis                {@code same_task} (runs of this evergreen template) or
 *                             {@code same_kind_and_route} (runs of other one-off tasks like it)
 * @param source               one plain sentence for the owner
 */
public record TaskEstimate(String taskId, double percent, double manualPercent, boolean learned, int runsCounted,
        Double averageActualPercent, String basis, String source) {

    /**
     * The blend: the manual guess counts as {@code minRuns} runs, every measured run as one.
     * With exactly {@code minRuns} measured runs the estimate is half guess, half measurement;
     * with more runs it leans further towards what was measured.
     */
    static double blend(double manualPercent, double averageActualPercent, int runsCounted, int minRuns) {
        return (minRuns * manualPercent + runsCounted * averageActualPercent) / (minRuns + runsCounted);
    }
}
