package com.gleanerdispatch.backlog;

import java.util.List;

/**
 * Something that can do a task on a plan, for example the Claude Code CLI on this computer
 * paid by the Claude Max plan. Defined in config/routes.yaml.
 *
 * @param planId   the plan whose quota a run on this executor spends
 * @param location which runner holds the sign-in; {@code local} until remote runners exist
 * @param skills   the task kinds it can do, in lower case (code, chat, asset); empty means "anything"
 * @param model    model name to ask for, or null for the tool's default
 */
public record Executor(String id, String planId, ExecutorType type, String location, List<String> skills, String model) {

    /** True when this executor may take tasks of the given kind. */
    public boolean canDo(TaskKind kind) {
        return skills.isEmpty() || skills.contains(EnumText.of(kind));
    }
}
