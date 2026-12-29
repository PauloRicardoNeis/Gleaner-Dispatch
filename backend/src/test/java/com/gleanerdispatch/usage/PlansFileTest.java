package com.gleanerdispatch.usage;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

/** A plan changed inside the text of plans.yaml: only the values that differ move. */
class PlansFileTest {

    private static final String FILE = """
            # My plans. This note must survive every edit.
            gleaner:
              plans:
                - id: claude-max
                  provider: anthropic
                  name: Claude Max 5x      # as on the invoice
                  monthly-cost: 550
                  currency: BRL
                  caution: { percentile: 10, start-reserve: 20, floor: 10, protected-hours: 6 }
                  windows:
                    - kind: five_hour
                      length-minutes: 300

                # No caution block: the defaults apply.
                - id: google
                  provider: google
                  name: Google AI
                  windows:
                    - kind: daily
                      length-minutes: 1440
            """;

    private static final Plan CLAUDE = new Plan("claude-max", "anthropic", "Claude Max 5x", new BigDecimal("550"), "BRL",
            new Caution(10, 20, 10, 6));
    private static final Plan GOOGLE = new Plan("google", "google", "Google AI", null, null, Caution.DEFAULT);

    private final PlansFile file = new PlansFile("no-such-folder");

    @Test
    void onlyTheChangedValuesAreRewritten() {
        Plan wanted = new Plan("claude-max", "anthropic", "Claude Max 20x", new BigDecimal("1100.50"), "BRL",
                new Caution(10, 15, 2.5, 6));

        String edited = PlansFile.withPlan(FILE, CLAUDE, wanted);

        assertThat(edited).isEqualTo(FILE
                .replace("name: Claude Max 5x      # as", "name: Claude Max 20x      # as")
                .replace("monthly-cost: 550", "monthly-cost: 1100.5")
                .replace("start-reserve: 20, floor: 10", "start-reserve: 15, floor: 2.5"));
        assertThat(file.parse(edited).plans().get(0).toPlan().caution()).isEqualTo(wanted.caution());
        assertThat(file.parse(edited).plans().get(1).toPlan()).isEqualTo(GOOGLE);
    }

    @Test
    void aPlanWithoutCautionOrCostGetsThemWritten() {
        Plan wanted = new Plan("google", "google", "Google AI", new BigDecimal("25"), "BRL", new Caution(50, 5, 0, 0));

        String edited = PlansFile.withPlan(FILE, GOOGLE, wanted);

        assertThat(edited).isEqualTo(FILE.stripTrailing() + """

                      monthly-cost: 25
                      currency: BRL
                      caution: {percentile: 50, start-reserve: 5, floor: 0, protected-hours: 0}
                """);
        assertThat(file.parse(edited).plans().get(1).toPlan().caution()).isEqualTo(wanted.caution());
        assertThat(file.parse(edited).plans().get(0).toPlan().caution()).isEqualTo(CLAUDE.caution());
    }

    @Test
    void nothingToChangeLeavesTheTextAlone() {
        // 550 and 550.0 are the same cost.
        Plan same = new Plan("claude-max", "anthropic", "Claude Max 5x", new BigDecimal("550.0"), "BRL", new Caution(10, 20, 10, 6));

        assertThat(PlansFile.withPlan(FILE, CLAUDE, same)).isSameAs(FILE);
    }
}
