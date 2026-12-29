package com.gleanerdispatch.usage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.gleanerdispatch.store.PlanRepository;
import com.gleanerdispatch.store.UsageWindowRepository;

/**
 * On startup, reads {@code <gleaner.config-dir>/plans.yaml} ({@link PlansFile}) and copies its
 * plans and windows into the database. The YAML file is the source of truth; rows are inserted
 * or updated, never deleted, so old samples keep pointing at a valid window. A plan changed on
 * the Settings page is written to the file first and then copied the same way
 * ({@link PlanService}).
 */
@Component
public class PlanSync implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(PlanSync.class);

    private final PlansFile file;
    private final PlanRepository plans;
    private final UsageWindowRepository windows;

    public PlanSync(PlansFile file, PlanRepository plans, UsageWindowRepository windows) {
        this.file = file;
        this.plans = plans;
        this.windows = windows;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        PlansProperties config = file.read();
        if (config.plans().isEmpty()) {
            log.warn("No plans found in {}. Add your plans there and restart.", file.path().toAbsolutePath().normalize());
        }
        for (PlansProperties.PlanConfig p : config.plans()) {
            plans.upsert(p.toPlan());
            for (PlansProperties.WindowConfig w : p.windows()) {
                String unit = w.limitUnit() != null ? w.limitUnit() : "percent";
                windows.upsert(new UsageWindow(UsageWindow.idFor(p.id(), w.kind()), p.id(), w.kind(), w.lengthMinutes(), unit));
            }
            log.info("Loaded plan '{}' with {} window(s)", p.id(), p.windows().size());
        }
    }
}
