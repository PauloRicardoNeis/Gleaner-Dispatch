package com.gleanerdispatch.runner;

import java.nio.file.Path;

/**
 * The places one run may write to, all inside the data folder (see {@link Runner#pathsFor}).
 *
 * @param worktree   code tasks: the fresh git worktree the agent works in
 * @param scratch    chat and asset tasks: the empty folder the agent runs in. Gone when the run is
 *                   over, unless it holds files of an asset run that were not delivered
 * @param transcript everything the agent printed, one JSON object per line
 * @param outboxFile chat tasks: where the final answer is written
 */
public record RunPaths(Path worktree, Path scratch, Path transcript, Path outboxFile) {
}
