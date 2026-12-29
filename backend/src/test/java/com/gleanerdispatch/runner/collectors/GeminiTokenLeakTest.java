package com.gleanerdispatch.runner.collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.sun.net.httpserver.HttpServer;

import com.gleanerdispatch.api.CollectorsController;
import com.gleanerdispatch.store.EventRepository;
import com.gleanerdispatch.store.PlanRepository;
import com.gleanerdispatch.store.UsageWindowRepository;

/**
 * A Code Assist endpoint (or a proxy in front of it) that echoes the request back, Authorization
 * header included, in its error answer. The token must not reach any place the error goes: the
 * exception, the {@code source_failure} event in the database, or {@code GET /api/collectors}.
 */
@SpringBootTest
@ActiveProfiles("test")
class GeminiTokenLeakTest {

    private static final String TOKEN = "echoed-gemini-token-must-stay-secret";

    @Autowired
    PlanRepository plans;

    @Autowired
    UsageWindowRepository windows;

    @Autowired
    EventRepository events;

    @Autowired
    CollectorSwitches switches;

    @TempDir
    Path temp;

    @Test
    void anEchoedTokenAppearsNowhere() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            String echoed = "Authorization: " + exchange.getRequestHeaders().getFirst("Authorization");
            byte[] body = ("{\"error\": {\"code\": 500, \"message\": \"" + echoed + "\", \"status\": \"INTERNAL\"},"
                    + " \"echo\": \"" + echoed + "\"}").getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(500, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            Path credentials = temp.resolve("oauth_creds.json");
            Files.writeString(credentials, "{\"access_token\": \"" + TOKEN + "\", \"refresh_token\": \"r\"}");
            GeminiQuotaSource source = new GeminiQuotaSource("http://127.0.0.1:" + server.getAddress().getPort(),
                    new GeminiCredentials(credentials), "p", name -> null, "gleaner-dispatch", Duration.ofSeconds(5),
                    Clock.systemUTC());
            // The test plan's provider is anthropic; the collector only tries its sources for a provider with a plan.
            String name = "gemini-leak-" + UUID.randomUUID();
            ProviderCollector collector = new ProviderCollector(name, "anthropic", List.of(source), plans, windows,
                    events, switches, Clock.systemUTC());

            assertThatThrownBy(source::read).isInstanceOf(SourceException.class)
                    .hasMessage("Gemini retrieveUserQuota answered HTTP 500 (INTERNAL).");

            collector.collect();

            List<String> stored = events.recent(100).stream()
                    .filter(e -> e.message().startsWith(name + "/"))
                    .map(EventRepository.Event::message)
                    .toList();
            assertThat(stored).singleElement().asString()
                    .contains("HTTP 500 (INTERNAL)").doesNotContain(TOKEN);

            MockMvc mvc = MockMvcBuilders.standaloneSetup(new CollectorsController(List.of(collector))).build();
            String api = mvc.perform(get("/api/collectors")).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertThat(api).contains("HTTP 500 (INTERNAL)").doesNotContain(TOKEN);
        } finally {
            server.stop(0);
        }
    }
}
