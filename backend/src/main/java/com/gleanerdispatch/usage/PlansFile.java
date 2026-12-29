package com.gleanerdispatch.usage;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.stereotype.Component;

import com.gleanerdispatch.config.ConfigFiles;
import com.gleanerdispatch.config.YamlText;

/**
 * {@code <gleaner.config-dir>/plans.yaml}: where it is, how it is read, and how one plan in it
 * is changed without touching the rest of the file. {@link PlanSync} copies it into the
 * database on startup; {@link PlanService} changes it for the Settings page.
 */
@Component
public class PlansFile {

    static final String NAME = "plans.yaml";

    private final Path file;

    public PlansFile(@Value("${gleaner.config-dir}") String configDir) {
        this.file = Path.of(configDir, NAME);
    }

    public Path path() {
        return file;
    }

    public boolean exists() {
        return Files.isRegularFile(file);
    }

    /** The whole text of the file. */
    public String text() {
        try {
            return Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read " + file, e);
        }
    }

    /** Replaces the file in one step, so a reader never sees half of it. */
    public void write(String text) {
        try {
            ConfigFiles.replace(file, text);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not rewrite " + file, e);
        }
    }

    /** The plans in the file now; none when there is no file. */
    public PlansProperties read() {
        return exists() ? parse(text()) : new PlansProperties(List.of());
    }

    /** Uses Spring Boot's own YAML loader and binder, so the file follows the same rules as application.yaml. */
    public PlansProperties parse(String text) {
        try {
            List<PropertySource<?>> sources = new YamlPropertySourceLoader()
                    .load("plans", new ByteArrayResource(text.getBytes(StandardCharsets.UTF_8)));
            return new Binder(ConfigurationPropertySources.from(sources))
                    .bind("gleaner", PlansProperties.class)
                    .orElseGet(() -> new PlansProperties(List.of()));
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read " + file, e);
        }
    }

    /**
     * The text with one plan changed from {@code before} to {@code after}: only the values that
     * differ are written, each in its own place, so comments and everything else stay. A plan
     * with no {@code caution:} block yet gets one, with all four settings spelled out.
     *
     * @throws YamlText.CannotEditException when the plan is written in a way that cannot be
     *                                      changed safely; the text is then not changed at all
     */
    public static String withPlan(String text, Plan before, Plan after) {
        YamlText.Path plan = YamlText.Path.of("gleaner", "plans").item("id", before.id());
        String edited = text;
        if (!Objects.equals(before.name(), after.name())) {
            edited = YamlText.set(edited, plan.key("name"), after.name());
        }
        if (!sameNumber(before, after)) {
            edited = YamlText.set(edited, plan.key("monthly-cost"), after.monthlyCost());
        }
        if (!Objects.equals(before.currency(), after.currency())) {
            edited = YamlText.set(edited, plan.key("currency"), after.currency());
        }
        Map<String, Double> caution = cautionSettings(after.caution());
        Map<String, Double> old = cautionSettings(before.caution());
        if (!caution.equals(old)) {
            YamlText.Path block = plan.key("caution");
            if (YamlText.holdsBlock(edited, block)) {
                for (Map.Entry<String, Double> setting : caution.entrySet()) {
                    if (!setting.getValue().equals(old.get(setting.getKey()))) {
                        edited = YamlText.set(edited, block.key(setting.getKey()), setting.getValue());
                    }
                }
            } else {
                edited = YamlText.set(edited, block, caution);
            }
        }
        return edited;
    }

    private static boolean sameNumber(Plan a, Plan b) {
        if (a.monthlyCost() == null || b.monthlyCost() == null) {
            return a.monthlyCost() == b.monthlyCost();
        }
        // 550 and 550.0 are the same cost.
        return a.monthlyCost().compareTo(b.monthlyCost()) == 0;
    }

    /** The four caution settings under the names plans.yaml uses, in the order it lists them. */
    private static Map<String, Double> cautionSettings(Caution caution) {
        Map<String, Double> settings = new LinkedHashMap<>();
        settings.put("percentile", caution.percentile());
        settings.put("start-reserve", caution.startReserve());
        settings.put("floor", caution.floor());
        settings.put("protected-hours", caution.protectedHours());
        return settings;
    }
}
