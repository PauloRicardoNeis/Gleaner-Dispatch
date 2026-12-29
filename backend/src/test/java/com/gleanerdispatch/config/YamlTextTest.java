package com.gleanerdispatch.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gleanerdispatch.config.YamlText.CannotEditException;
import com.gleanerdispatch.config.YamlText.Path;

/** In-place edits of YAML text: the one value changes, every other character stays. */
class YamlTextTest {

    private static final String PLANS = """
            # Your plans. Edited by hand.
            gleaner:
              plans:
                - id: claude-max
                  provider: anthropic
                  name: Claude Max 5x     # as on the invoice
                  monthly-cost: 550
                  caution: { percentile: 10, start-reserve: 20, floor: 10, protected-hours: 6 }
                  windows:
                    - kind: five_hour
                      length-minutes: 300

                # The second plan.
                - id: chatgpt-plus
                  provider: openai
                  name: ChatGPT Plus (Codex)
                  windows:
                    - kind: seven_day
                      length-minutes: 10080
            """;

    private static final String ROUTES = """
            executors:
              - id: claude-code-local
                plan: claude-max           # a plan id from plans.yaml
                type: claude_code
                skills: [code, chat, asset] # task kinds it can do
              - id: codex-local
                plan: chatgpt-plus
                type: codex
                model: gpt-5
                skills:
                  - code
                  - chat   # no files

            routes:
              - id: code-default           # default for kind: code
                name: Code tasks
                executors: [claude-code-local, codex-local]
            """;

    private static Path plan(String id) {
        return Path.of("gleaner", "plans").item("id", id);
    }

    private static Path executor(String id) {
        return Path.of("executors").item("id", id);
    }

    @Test
    void aValueChangesAndItsCommentStays() {
        String edited = YamlText.set(PLANS, plan("claude-max").key("name"), "Claude Max 20x");

        assertThat(edited).isEqualTo(PLANS.replace("name: Claude Max 5x     # as", "name: Claude Max 20x     # as"));
    }

    @Test
    void aValueInsideBracesChanges() {
        String edited = YamlText.set(PLANS, plan("claude-max").key("caution").key("start-reserve"), 15.0);
        edited = YamlText.set(edited, plan("claude-max").key("caution").key("floor"), 2.5);

        assertThat(edited).isEqualTo(PLANS.replace("start-reserve: 20, floor: 10", "start-reserve: 15, floor: 2.5"));
    }

    @Test
    void aKeyIsFoundHoweverItIsSpelled() {
        String spelled = PLANS.replace("monthly-cost: 550", "monthlyCost: 550");

        assertThat(YamlText.set(spelled, plan("claude-max").key("monthly-cost"), 600))
                .isEqualTo(spelled.replace("monthlyCost: 550", "monthlyCost: 600"));
        assertThat(YamlText.set(PLANS, plan("claude-max").key("caution").key("startReserve"), 5))
                .contains("start-reserve: 5,");
    }

    @Test
    void aNewKeyGoesUnderTheLastOneOfItsBlock() {
        String edited = YamlText.set(PLANS, plan("claude-max").key("currency"), "BRL");

        // After the windows block, at the depth of the plan's other keys, before the blank line.
        assertThat(edited).isEqualTo(PLANS.replace(
                "          length-minutes: 300\n\n",
                "          length-minutes: 300\n      currency: BRL\n\n"));
    }

    @Test
    void aNewKeyGoesIntoBraces() {
        String without = PLANS.replace(", protected-hours: 6 }", " }");

        assertThat(YamlText.set(without, plan("claude-max").key("caution").key("protected-hours"), 6))
                .isEqualTo(without.replace("floor: 10 }", "floor: 10, protected-hours: 6 }"));
    }

    @Test
    void aBlockThatIsNotThereYetIsAddedInOneLine() {
        Map<String, Object> caution = new LinkedHashMap<>();
        caution.put("percentile", 25.0);
        caution.put("floor", 3.0);

        String edited = YamlText.set(PLANS, plan("chatgpt-plus").key("caution"), caution);

        assertThat(edited).isEqualTo(PLANS.stripTrailing() + "\n      caution: {percentile: 25, floor: 3}\n");
        // A key with nothing after its colon takes the block too.
        assertThat(YamlText.set("a:\nb: 1\n", Path.of("a"), Map.of("x", 1))).isEqualTo("a: {x: 1}\nb: 1\n");
    }

    @Test
    void aListKeepsTheWayItWasWritten() {
        String inOneLine = YamlText.set(ROUTES, Path.of("routes").item("id", "code-default").key("executors"),
                List.of("codex-local", "claude-code-local"));
        assertThat(inOneLine).isEqualTo(ROUTES.replace("[claude-code-local, codex-local]", "[codex-local, claude-code-local]"));

        String onePerLine = YamlText.set(ROUTES, executor("codex-local").key("skills"), List.of("chat", "asset", "code"));
        assertThat(onePerLine).isEqualTo(ROUTES.replace("""
                      - code
                      - chat   # no files
                """, """
                      - chat
                      - asset
                      - code   # no files
                """));
    }

    @Test
    void textThatNeedsQuotesGetsThem() {
        assertThat(YamlText.set("name: x\n", Path.of("name"), "yes: really # no")).isEqualTo("name: 'yes: really # no'\n");
        assertThat(YamlText.set("name: x\n", Path.of("name"), "true")).isEqualTo("name: 'true'\n");
        assertThat(YamlText.set("name: x\n", Path.of("name"), "Ação 🚀 e mais")).isEqualTo("name: Ação 🚀 e mais\n");
    }

    @Test
    void positionsAreRightAfterAccentsEmojiAndWindowsLineEnds() {
        String text = "note: Ação 🚀\r\nitems:\r\n  - id: a\r\n    name: old\r\n";

        assertThat(YamlText.set(text, Path.of("items").item("id", "a").key("name"), "new"))
                .isEqualTo("note: Ação 🚀\r\nitems:\r\n  - id: a\r\n    name: new\r\n");
        assertThat(YamlText.set(text, Path.of("items").item("id", "a").key("extra"), 1))
                .isEqualTo("note: Ação 🚀\r\nitems:\r\n  - id: a\r\n    name: old\r\n    extra: 1\r\n");
    }

    @Test
    void aKeyIsRemovedWithItsLineOrItsComma() {
        assertThat(YamlText.remove(ROUTES, executor("codex-local").key("model")))
                .isEqualTo(ROUTES.replace("    model: gpt-5\n", ""));
        assertThat(YamlText.remove(ROUTES, executor("codex-local").key("skills")))
                .isEqualTo(ROUTES.replace("    skills:\n      - code\n      - chat   # no files\n", ""));

        String braces = "c: { first: 1, middle: 2, last: 3 }\n";
        assertThat(YamlText.remove(braces, Path.of("c", "first"))).isEqualTo("c: { middle: 2, last: 3 }\n");
        assertThat(YamlText.remove(braces, Path.of("c", "middle"))).isEqualTo("c: { first: 1, last: 3 }\n");
        assertThat(YamlText.remove(braces, Path.of("c", "last"))).isEqualTo("c: { first: 1, middle: 2 }\n");

        // Not there: nothing to do.
        assertThat(YamlText.remove(ROUTES, executor("claude-code-local").key("model"))).isEqualTo(ROUTES);
    }

    @Test
    void whatCannotBeDoneSafelyIsRefused() {
        assertThatThrownBy(() -> YamlText.set(PLANS, plan("no-such-plan").key("name"), "x"))
                .isInstanceOf(CannotEditException.class)
                .hasMessageContaining("gleaner.plans[id: no-such-plan]");
        assertThatThrownBy(() -> YamlText.set(PLANS, plan("claude-max").key("windows"), "x"))
                .isInstanceOf(CannotEditException.class)
                .hasMessageContaining("holds a list");
        assertThatThrownBy(() -> YamlText.remove(ROUTES, executor("codex-local").key("id")))
                .isInstanceOf(CannotEditException.class)
                .hasMessageContaining("opens an entry of a list");
        assertThatThrownBy(() -> YamlText.remove("a:\n  only: 1\n", Path.of("a", "only")))
                .isInstanceOf(CannotEditException.class);
        assertThatThrownBy(() -> YamlText.set("a: [1, 2\n", Path.of("a"), 1))
                .isInstanceOf(CannotEditException.class)
                .hasMessageContaining("not valid YAML");
    }
}
