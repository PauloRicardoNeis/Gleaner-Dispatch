package com.gleanerdispatch.runner.collectors;

import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.gleanerdispatch.store.EventRepository;
import com.gleanerdispatch.store.PlanRepository;
import com.gleanerdispatch.store.UsageWindowRepository;

/**
 * Builds the collectors from the {@code gleaner.collectors} settings: one
 * {@link ProviderCollector} per provider, each with its sources in priority order. This is
 * the place to look to see which sources exist and in what order they are tried. A
 * collector whose {@code enabled} setting is not {@code true} is not created at all. The ones
 * that are created can be switched off and on while the app runs ({@link CollectorSwitches}).
 */
@Configuration
@EnableConfigurationProperties(CollectorsProperties.class)
public class CollectorsConfiguration {

    /** Claude: first the claude CLI itself, then the OAuth usage endpoint, then what Claude Code's status line last reported. */
    @Bean
    @ConditionalOnProperty(name = "gleaner.collectors.claude.enabled", havingValue = "true")
    ProviderCollector claudeCollector(CollectorsProperties properties, PlanRepository plans,
            UsageWindowRepository windows, EventRepository events, CollectorSwitches switches,
            ClaudeStatusLine statusLine, Clock clock) {
        CollectorsProperties.Claude config = properties.claude();
        ClaudeCredentials credentials = new ClaudeCredentials(expandHome(config.credentialsFile()),
                ClaudeCredentials.defaultKeychainCommand(config.keychainService()));
        List<UsageSource> sources = new ArrayList<>();
        if (config.cliEnabled()) {
            sources.add(new ClaudeCliUsageSource(config.binary(), config.cliArgs(), config.timeout()));
        }
        sources.add(new ClaudeOauthUsageSource(config.baseUrl(), credentials, config.userAgent(), config.timeout(), clock));
        if (config.statuslineEnabled()) {
            sources.add(new ClaudeStatusLineSource(statusLine, config.statuslineMaxAge(), clock));
        }
        return new ProviderCollector("claude", "anthropic", sources, plans, windows, events, switches, clock);
    }

    /** Codex: first the app-server, then the session log files. */
    @Bean
    @ConditionalOnProperty(name = "gleaner.collectors.codex.enabled", havingValue = "true")
    ProviderCollector codexCollector(CollectorsProperties properties, PlanRepository plans,
            UsageWindowRepository windows, EventRepository events, CollectorSwitches switches, Clock clock) {
        CollectorsProperties.Codex config = properties.codex();
        Path home = expandHome(config.home());
        List<UsageSource> sources = new ArrayList<>();
        sources.add(new CodexAppServerSource(config.binary(), config.appServerArgs(), home, config.timeout()));
        if (config.logsEnabled()) {
            sources.add(new CodexSessionLogSource(home, config.logsMaxAge(), clock));
        }
        return new ProviderCollector("codex", "openai", sources, plans, windows, events, switches, clock);
    }

    /** Gemini: the Code Assist quota call that Gemini CLI makes, with Gemini CLI's sign-in. */
    @Bean
    @ConditionalOnProperty(name = "gleaner.collectors.gemini.enabled", havingValue = "true")
    ProviderCollector geminiCollector(CollectorsProperties properties, PlanRepository plans,
            UsageWindowRepository windows, EventRepository events, CollectorSwitches switches, Clock clock) {
        CollectorsProperties.Gemini config = properties.gemini();
        GeminiCredentials credentials = new GeminiCredentials(expandHome(config.credentialsFile()));
        List<UsageSource> sources = List.of(new GeminiQuotaSource(config.baseUrl(), credentials, config.project(),
                System::getenv, config.userAgent(), config.timeout(), clock));
        return new ProviderCollector("gemini", "google", sources, plans, windows, events, switches, clock);
    }

    /** Turns {@code ~/x} into {@code /home/you/x}; Java does not do this by itself. */
    static Path expandHome(String path) {
        if (path.equals("~") || path.startsWith("~/") || path.startsWith("~\\")) {
            return Path.of(System.getProperty("user.home"), path.substring(1));
        }
        return Path.of(path);
    }
}
