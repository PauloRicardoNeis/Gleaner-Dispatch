package com.gleanerdispatch.usage;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.gleanerdispatch.config.ConfigConflictException;
import com.gleanerdispatch.config.YamlText;
import com.gleanerdispatch.store.EventRepository;
import com.gleanerdispatch.store.PlanRepository;

/**
 * Changes a plan for the Settings page. plans.yaml stays the source of truth: the change is
 * written into the file, in place (comments and everything else are kept), and only then
 * copied to the database, where the forecast and the dispatcher read it. So the edit is still
 * there after a restart, exactly like one made by hand.
 *
 * <p>The file is read afresh for every change, so an edit made by hand since startup is kept.
 * Before anything is saved the new text is read back with the file's own reader: if it does not
 * say exactly what was asked for, with every other plan untouched, nothing is written.
 */
@Service
public class PlanService {

    private static final Logger log = LoggerFactory.getLogger(PlanService.class);

    private final PlansFile file;
    private final PlanRepository plans;
    private final EventRepository events;
    private final Clock clock;

    public PlanService(PlansFile file, PlanRepository plans, EventRepository events, Clock clock) {
        this.file = file;
        this.plans = plans;
        this.events = events;
        this.clock = clock;
    }

    /**
     * Changes one plan and returns it as the file now says it is.
     *
     * @param actor who asked for it, for the event log
     * @throws UnknownPlanException     when plans.yaml has no such plan
     * @throws IllegalArgumentException when a new value is not allowed
     * @throws ConfigConflictException  when plans.yaml has a mistake or cannot be changed safely
     */
    public synchronized Plan update(String planId, PlanEdit edit, String actor) {
        String text = file.exists() ? file.text() : "";
        List<PlansProperties.PlanConfig> configs = read(text).plans();
        List<Plan> before = configs.stream().map(PlanService::toPlan).toList();
        Plan old = before.stream().filter(plan -> planId.equals(plan.id())).findFirst()
                .orElseThrow(() -> new UnknownPlanException(planId));
        Plan wanted = edit.applyTo(old);

        String edited;
        try {
            edited = PlansFile.withPlan(text, old, wanted);
        } catch (YamlText.CannotEditException e) {
            throw new ConfigConflictException("plans.yaml cannot be changed here (%s). Change plan '%s' in the file by hand."
                    .formatted(e.getMessage(), planId));
        }
        Plan saved = old;
        if (!edited.equals(text)) {
            saved = readBack(edited, configs, before, wanted);
            file.write(edited);
            String changes = String.join(", ", changes(old, saved));
            log.info("Plan '{}' changed: {}", planId, changes);
            events.append(clock.instant(), "settings", "plan %s changed: %s".formatted(planId, changes),
                    EventRepository.Subject.by(actor));
        }
        // Also when nothing was written: the file may have been changed by hand since startup.
        plans.upsert(saved);
        return saved;
    }

    private PlansProperties read(String text) {
        try {
            return file.parse(text);
        } catch (RuntimeException e) {
            throw new ConfigConflictException(("plans.yaml has a mistake (%s). Fix the file first; it is not overwritten "
                    + "while it is broken.").formatted(firstLine(e)));
        }
    }

    private static Plan toPlan(PlansProperties.PlanConfig config) {
        try {
            return config.toPlan();
        } catch (IllegalArgumentException e) {
            throw new ConfigConflictException("plans.yaml has a mistake in plan '%s' (%s). Fix the file first."
                    .formatted(config.id(), e.getMessage()));
        }
    }

    /**
     * The edited text as the file's reader understands it: the plan must have become what was
     * asked for, and the other plans and every window must be as they were.
     */
    private Plan readBack(String edited, List<PlansProperties.PlanConfig> configs, List<Plan> before, Plan wanted) {
        List<PlansProperties.PlanConfig> now;
        try {
            now = file.parse(edited).plans();
        } catch (RuntimeException e) {
            now = List.of();
        }
        boolean asAsked = now.size() == configs.size();
        Plan saved = null;
        for (int i = 0; asAsked && i < now.size(); i++) {
            Plan plan;
            try {
                plan = now.get(i).toPlan();
            } catch (IllegalArgumentException e) {
                asAsked = false;
                break;
            }
            boolean edits = before.get(i).id().equals(wanted.id());
            asAsked = same(plan, edits ? wanted : before.get(i)) && now.get(i).windows().equals(configs.get(i).windows());
            if (edits) {
                saved = plan;
            }
        }
        if (!asAsked || saved == null) {
            throw new ConfigConflictException(("plans.yaml could not be changed safely for plan '%s'. Nothing was written; "
                    + "change it in the file by hand.").formatted(wanted.id()));
        }
        return saved;
    }

    private static boolean same(Plan a, Plan b) {
        return Objects.equals(a.id(), b.id()) && Objects.equals(a.provider(), b.provider())
                && Objects.equals(a.name(), b.name()) && sameNumber(a.monthlyCost(), b.monthlyCost())
                && Objects.equals(a.currency(), b.currency()) && a.caution().equals(b.caution());
    }

    /** 550 and 550.0 are the same cost. */
    private static boolean sameNumber(BigDecimal a, BigDecimal b) {
        return a == null || b == null ? a == b : a.compareTo(b) == 0;
    }

    /** What changed, for the event log: "name 'A' to 'B'", "floor 10 to 5". */
    private static List<String> changes(Plan old, Plan now) {
        List<String> changes = new ArrayList<>();
        if (!Objects.equals(old.name(), now.name())) {
            changes.add("name '%s' to '%s'".formatted(old.name(), now.name()));
        }
        if (!sameNumber(old.monthlyCost(), now.monthlyCost())) {
            changes.add("monthly cost %s to %s".formatted(number(old.monthlyCost()), number(now.monthlyCost())));
        }
        if (!Objects.equals(old.currency(), now.currency())) {
            changes.add("currency %s to %s".formatted(old.currency(), now.currency()));
        }
        Caution a = old.caution();
        Caution b = now.caution();
        addIfChanged(changes, "percentile", a.percentile(), b.percentile());
        addIfChanged(changes, "start reserve", a.startReserve(), b.startReserve());
        addIfChanged(changes, "floor", a.floor(), b.floor());
        addIfChanged(changes, "protected hours", a.protectedHours(), b.protectedHours());
        return changes;
    }

    private static void addIfChanged(List<String> changes, String what, double old, double now) {
        if (old != now) {
            changes.add("%s %s to %s".formatted(what, number(BigDecimal.valueOf(old)), number(BigDecimal.valueOf(now))));
        }
    }

    private static String number(BigDecimal value) {
        return value == null ? "none" : value.stripTrailingZeros().toPlainString();
    }

    private static String firstLine(Throwable e) {
        Throwable cause = e;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        String message = cause.getMessage() != null ? cause.getMessage() : cause.getClass().getSimpleName();
        return message.lines().findFirst().orElse(message).trim();
    }
}
