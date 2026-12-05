package com.gleanerdispatch.usage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.gleanerdispatch.store.PlanRepository;
import com.gleanerdispatch.store.UsageWindowRepository;

/**
 * On startup, reads {@code <gleaner.config-dir>/plans.yaml} and copies its plans and windows
 * into the database. The YAML file is the source of truth; rows are inserted or updated,
 * never deleted, so old samples keep pointing at a valid window.
 */
@Component
public class PlanSync implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(PlanSync.class);

    private final Path plansFile;
    private final PlanRepository plans;
    private final UsageWindowRepository windows;

    public PlanSync(@Value("${gleaner.config-dir}") String configDir, PlanRepository plans, UsageWindowRepository windows) {
        this.plansFile = Path.of(configDir, "plans.yaml");
        this.plans = plans;
        this.windows = windows;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) throws IOException {
        PlansProperties config = readPlansFile();
        if (config.plans().isEmpty()) {
            log.warn("No plans found in {}. Add your plans there and restart.", plansFile.toAbsolutePath().normalize());
        }
        for (PlansProperties.PlanConfig p : config.plans()) {
            plans.upsert(new Plan(p.id(), p.provider(), p.name(), p.monthlyCost(), p.currency(), p.caution().toCaution()));
            for (PlansProperties.WindowConfig w : p.windows()) {
                String unit = w.limitUnit() != null ? w.limitUnit() : "percent";
                windows.upsert(new UsageWindow(UsageWindow.idFor(p.id(), w.kind()), p.id(), w.kind(), w.lengthMinutes(), unit));
            }
            log.info("Loaded plan '{}' with {} window(s)", p.id(), p.windows().size());
        }
    }

    /** Uses Spring Boot's own YAML loader and binder, so the file follows the same rules as application.yaml. */
    PlansProperties readPlansFile() throws IOException {
        if (!Files.exists(plansFile)) {
            return new PlansProperties(List.of());
        }
        List<PropertySource<?>> sources = new YamlPropertySourceLoader().load("plans", new FileSystemResource(plansFile));
        return new Binder(ConfigurationPropertySources.from(sources))
                .bind("gleaner", PlansProperties.class)
                .orElseGet(() -> new PlansProperties(List.of()));
    }
}
