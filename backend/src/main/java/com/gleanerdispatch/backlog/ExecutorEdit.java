package com.gleanerdispatch.backlog;

import java.util.List;
import java.util.Locale;

/**
 * What the owner wants changed about one executor: the plan that pays for its runs, the task
 * kinds it may do, and the model it asks for. A null leaves that part as it is; a blank model
 * goes back to the tool's own default. The id, the type and the location cannot be changed here.
 *
 * @param skills task kinds in any letter case (code, chat, asset); an empty list means "anything"
 */
public record ExecutorEdit(String planId, List<String> skills, String model) {

    /**
     * The executor with these changes made.
     *
     * @throws InvalidConfigException when a new value breaks a rule of routes.yaml
     */
    Executor applyTo(Executor executor) {
        if (planId != null && planId.isBlank()) {
            throw new InvalidConfigException("planId must not be blank");
        }
        List<String> kinds = executor.skills();
        if (skills != null) {
            kinds = skills.stream().map(skill -> skill.trim().toLowerCase(Locale.ROOT)).distinct().toList();
            kinds.forEach(skill -> EnumText.parse(TaskKind.class, skill, "skills"));
        }
        String newModel = model == null ? executor.model() : model.isBlank() ? null : model.trim();
        return new Executor(executor.id(), planId != null ? planId.trim() : executor.planId(), executor.type(),
                executor.location(), kinds, newModel);
    }
}
