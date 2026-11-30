package com.gleanerdispatch.cli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

/** How the words after the command are sorted into arguments, options and switches. */
class CliArgsTest {

    private static final Set<String> VALUES = Set.of("tier", "rank", "url", "cost");
    private static final Set<String> FLAGS = Set.of("json", "help", "no-review");

    private static CliArgs parse(String... words) {
        return CliArgs.parse(List.of(words), VALUES, FLAGS);
    }

    @Test
    void sortsArgumentsOptionsAndSwitches() {
        CliArgs args = parse("my-task", "--tier", "backlog", "--json", "7", "--rank=3");

        assertThat(args.positionals()).containsExactly("my-task", "7");
        assertThat(args.options()).containsEntry("tier", "backlog").containsEntry("rank", "3");
        assertThat(args.flag("json")).isTrue();
        assertThat(args.flag("no-review")).isFalse();
        assertThat(args.intOption("rank")).isEqualTo(3);
        assertThat(args.option("cost")).isNull();
        assertThat(args.numberOption("cost")).isNull();
    }

    @Test
    void negativeNumbersAndWordsAfterDoubleDashArePlainArguments() {
        assertThat(parse("my-task", "-5").positionals()).containsExactly("my-task", "-5");
        assertThat(parse("--", "--json").positionals()).containsExactly("--json");
        assertThat(parse("--rank", "-5").intOption("rank")).isEqualTo(-5);
    }

    @Test
    void dashHIsHelp() {
        assertThat(parse("-h").flag("help")).isTrue();
    }

    @Test
    void anOptionValueMayContainAnEqualsSignOrStartWithDashes() {
        assertThat(parse("--url=http://host:1/?a=b").option("url")).isEqualTo("http://host:1/?a=b");
        assertThat(parse("--tier", "--odd").option("tier")).isEqualTo("--odd");
    }

    @Test
    void mistakesAreUsageErrorsWithExitCodeTwo() {
        assertUsageError(() -> parse("--nope"), "Unknown option --nope");
        assertUsageError(() -> parse("-x"), "Unknown option -x");
        assertUsageError(() -> parse("--tier"), "--tier needs a value");
        assertUsageError(() -> parse("--json=yes"), "--json takes no value");
        assertUsageError(() -> parse("--rank", "soon").intOption("rank"), "--rank must be a whole number, got \"soon\"");
        assertUsageError(() -> parse("--cost", "lots").numberOption("cost"), "--cost must be a number, got \"lots\"");
    }

    @Test
    void numbersMayCarryAPercentSign() {
        assertThat(CliArgs.number("37.5%", "usedPercent")).isEqualTo(37.5);
        assertThat(parse("--cost", "4").numberOption("cost")).isEqualTo(4.0);
    }

    @Test
    void theBackendAddressComesFromTheOptionThenTheEnvironmentThenTheDefault() {
        assertThat(GleanerCli.baseUrl("http://a:1", Map.of("GLEANER_URL", "http://b:2"))).isEqualTo("http://a:1");
        assertThat(GleanerCli.baseUrl(null, Map.of("GLEANER_URL", "http://b:2", "GLEANER_PORT", "9"))).isEqualTo("http://b:2");
        assertThat(GleanerCli.baseUrl(null, Map.of("GLEANER_PORT", "9090"))).isEqualTo("http://127.0.0.1:9090");
        assertThat(GleanerCli.baseUrl(null, Map.of())).isEqualTo("http://127.0.0.1:8080");
    }

    @Test
    void onlyCommandWordsAreKeptAwayFromSpring() {
        assertThat(GleanerCli.handles(new String[] {})).isFalse();
        assertThat(GleanerCli.handles(new String[] { "serve" })).isFalse();
        assertThat(GleanerCli.handles(new String[] { "--server.port=9090" })).isFalse();
        assertThat(GleanerCli.handles(new String[] { "status" })).isTrue();
        assertThat(GleanerCli.handles(new String[] { "--help" })).isTrue();
        assertThat(GleanerCli.handles(new String[] { "--url", "http://host:1", "tasks" })).isTrue();
        assertThat(GleanerCli.handles(new String[] { "no-such-command" })).isTrue();
    }

    private static void assertUsageError(Runnable action, String message) {
        assertThatThrownBy(action::run)
                .isInstanceOf(CliException.class)
                .hasMessage(message)
                .satisfies(e -> assertThat(((CliException) e).exitCode()).isEqualTo(2));
    }
}
