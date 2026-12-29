package com.gleanerdispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.gleanerdispatch.DispatchTestData.TestClock;
import com.gleanerdispatch.forecast.ForecastService;
import com.gleanerdispatch.scheduler.MainLoop;
import com.gleanerdispatch.store.EventRepository;
import com.gleanerdispatch.usage.PlanEdit;
import com.gleanerdispatch.usage.PlanService;
import com.gleanerdispatch.usage.UsageService;

/**
 * Editing a plan through the API: the change lands in plans.yaml, in place, and is used at once.
 * The class has its own copy of the config folder; every test starts from the same plans.yaml
 * and puts the plan back afterwards.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext
class PlanApiTest {

    private static final Path CONFIG_DIR = TestConfigDir.fresh();
    private static final Path PLANS = CONFIG_DIR.resolve("plans.yaml");

    private static final String FILE = """
            # My plans. This note must survive every edit.
            gleaner:
              plans:
                - id: test-plan
                  provider: anthropic
                  name: Test plan          # as on the invoice
                  monthly-cost: 100
                  currency: BRL
                  caution: { percentile: 25, start-reserve: 10, floor: 4 }
                  windows:
                    - kind: five_hour
                      length-minutes: 300
                    - kind: seven_day
            """;

    static {
        // Before the app starts, so the plan is loaded from this text.
        write(FILE);
    }

    @DynamicPropertySource
    static void useOwnConfigDir(DynamicPropertyRegistry registry) {
        registry.add("gleaner.config-dir", CONFIG_DIR::toString);
    }

    @TestConfiguration
    static class FixedTime {

        @Bean
        @Primary
        TestClock testClock() {
            return new TestClock();
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    PlanService plans;

    @Autowired
    EventRepository events;

    @Autowired
    UsageService usage;

    @Autowired
    MainLoop mainLoop;

    @Autowired
    ForecastService forecasts;

    @BeforeEach
    void startFromTheSameFile() {
        write(FILE);
    }

    @AfterEach
    void putThePlanBack() {
        write(FILE);
        plans.update("test-plan", new PlanEdit(null, null, null, null, null, null, null), null);
    }

    @Test
    void aChangeIsWrittenIntoTheFileInPlaceAndShownAtOnce() throws Exception {
        patchPlan("test-plan", """
                {"name": "Test plan 20x", "monthlyCost": 250.5,
                 "caution": {"startReserve": 15, "protectedHours": 6}}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("test-plan"))
                .andExpect(jsonPath("$.name").value("Test plan 20x"))
                .andExpect(jsonPath("$.monthlyCost").value(250.5))
                .andExpect(jsonPath("$.currency").value("BRL"))
                .andExpect(jsonPath("$.caution.percentile").value(25.0))
                .andExpect(jsonPath("$.caution.startReserve").value(15.0))
                .andExpect(jsonPath("$.caution.floor").value(4.0))
                .andExpect(jsonPath("$.caution.protectedHours").value(6.0));

        assertThat(read()).isEqualTo(FILE
                .replace("name: Test plan          # as", "name: Test plan 20x          # as")
                .replace("monthly-cost: 100", "monthly-cost: 250.5")
                .replace("start-reserve: 10, floor: 4 }", "start-reserve: 15, floor: 4, protected-hours: 6 }"));

        mvc.perform(get("/api/status"))
                .andExpect(jsonPath("$.plans[0].plan.name").value("Test plan 20x"))
                .andExpect(jsonPath("$.plans[0].plan.caution.startReserve").value(15.0));

        EventRepository.Event event = events.latestOfType("settings").orElseThrow();
        assertThat(event.message()).isEqualTo("plan test-plan changed: name 'Test plan' to 'Test plan 20x', "
                + "monthly cost 100 to 250.5, start reserve 10 to 15, protected hours 0 to 6");
        assertThat(event.actor()).isEqualTo("dashboard");
    }

    @Test
    void theForecastFollowsTheNewCautionWithoutWaitingForATick() throws Exception {
        DispatchTestData.recordHistory(usage);
        mainLoop.tick();
        double before = forecasts.latest(DispatchTestData.FIVE_HOUR).orElseThrow().spendablePercent();

        patchPlan("test-plan", """
                {"caution": {"startReserve": 60, "floor": 60}}""").andExpect(status().isOk());

        double after = forecasts.latest(DispatchTestData.FIVE_HOUR).orElseThrow().spendablePercent();
        assertThat(after).isLessThan(before - 40);
    }

    @Test
    void anEditMadeByHandSinceStartupIsKept() throws Exception {
        write(FILE.replace("currency: BRL", "currency: EUR   # changed by hand"));

        patchPlan("test-plan", """
                {"caution": {"floor": 2}}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currency").value("EUR"))
                .andExpect(jsonPath("$.caution.floor").value(2.0));

        assertThat(read()).contains("currency: EUR   # changed by hand").contains("floor: 2 }");
    }

    @Test
    void valuesThatAreNotAllowedChangeNothing() throws Exception {
        patchPlan("test-plan", """
                {"caution": {"percentile": 120}}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("caution.percentile must be between 0 and 100")));
        patchPlan("test-plan", """
                {"name": "  "}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("name must not be blank"));
        patchPlan("test-plan", """
                {"monthlyCost": -1}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value(containsString("monthlyCost must not be negative")));
        patchPlan("no-such-plan", """
                {"name": "x"}""")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Unknown plan 'no-such-plan'"));

        assertThat(read()).isEqualTo(FILE);
    }

    @Test
    void aFileWithAMistakeIsNotOverwritten() throws Exception {
        String broken = FILE.replace("percentile: 25", "percentile: 250");
        write(broken);

        patchPlan("test-plan", """
                {"name": "x"}""")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(containsString("plans.yaml has a mistake")));

        assertThat(read()).isEqualTo(broken);
    }

    private ResultActions patchPlan(String id, String json) throws Exception {
        return mvc.perform(patch("/api/plans/" + id).contentType(MediaType.APPLICATION_JSON).content(json)
                .header("X-Gleaner-Client", "dashboard"));
    }

    private static String read() throws IOException {
        return Files.readString(PLANS);
    }

    private static void write(String text) {
        try {
            Files.writeString(PLANS, text);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
