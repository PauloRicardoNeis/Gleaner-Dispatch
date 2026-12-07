package com.gleanerdispatch.runner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import com.gleanerdispatch.runner.fake.FakeGh;
import com.gleanerdispatch.runner.fake.JavaProgram;

/** Finding programs and handing them their arguments unchanged, on Windows and elsewhere. */
class ProgramsTest {

    /** Arguments full of things Windows command lines trip over. */
    private static final List<String> AWKWARD = List.of("plain", "two words", "say \"a b\" now", "", "ends in a backslash\\",
            "C:\\folder with space\\", "a \\\"quoted\\\" backslash", "line one\nline two & more", "100% | <done> ^");

    @TempDir
    Path temp;

    @Test
    void findsAProgramInTheFoldersOfThePath() throws Exception {
        String fileName = HostOs.current().isWindows() ? "codex.cmd" : "codex";
        Path program = Files.writeString(temp.resolve(fileName), "");
        program.toFile().setExecutable(true);
        String path = temp.resolve("elsewhere") + File.pathSeparator + temp;

        assertThat(Programs.find("codex", path)).contains(program);
        assertThat(Programs.find(temp.resolve("codex").toString(), null)).contains(program);
        assertThat(Programs.find("codex", temp.resolve("elsewhere").toString())).isEmpty();
        assertThat(Programs.find("codex", null)).isEmpty();
        assertThat(Programs.find(" ", path)).isEmpty();
    }

    @Test
    void onWindowsANameWithoutAnExtensionIsTriedAsExeThenCmdThenBat() throws Exception {
        Path cmd = Files.writeString(temp.resolve("tool.cmd"), "");
        Path shim = Files.writeString(temp.resolve("tool"), "#!/bin/sh\n");
        cmd.toFile().setExecutable(true);
        shim.toFile().setExecutable(true);

        // npm installs both a shell script without an extension and a .cmd; only the .cmd can be started on Windows.
        assertThat(Programs.find("tool", temp.toString(), HostOs.WINDOWS)).contains(cmd);
        assertThat(Programs.find("tool.cmd", temp.toString(), HostOs.WINDOWS)).contains(cmd);
        assertThat(Programs.find("tool", temp.toString(), HostOs.UNIX)).contains(shim);
    }

    @Test
    void elsewhereThanWindowsACommandIsLeftAlone() throws Exception {
        List<String> command = new ArrayList<>(List.of("no-such-program"));
        command.addAll(AWKWARD);

        assertThat(Programs.launchable(command, temp.toString(), HostOs.UNIX)).isEqualTo(command);
    }

    @Test
    void windowsArgumentsAreQuotedSoTheyArriveUnchanged() {
        assertThat(Programs.quoteForWindows("plain")).isEqualTo("plain");
        assertThat(Programs.quoteForWindows("C:\\path\\file")).isEqualTo("C:\\path\\file");
        assertThat(Programs.quoteForWindows("")).isEqualTo("\"\"");
        assertThat(Programs.quoteForWindows("two words")).isEqualTo("\"two words\"");
        assertThat(Programs.quoteForWindows("say \"a b\" now")).isEqualTo("\"say \\\"a b\\\" now\"");
        assertThat(Programs.quoteForWindows("ends in a backslash\\")).isEqualTo("\"ends in a backslash\\\\\"");
        assertThat(Programs.quoteForWindows("a\\\"b")).isEqualTo("\"a\\\\\\\"b\"");
    }

    @Test
    void aBatchFileIsRefusedArgumentsThatCmdWouldReadAsSyntax() throws Exception {
        Path batch = Files.writeString(temp.resolve("tool.cmd"), "");
        batch.toFile().setExecutable(true);

        assertThat(Programs.launchable(List.of("tool", "--allowedTools", "Bash(git status *)"), temp.toString(), HostOs.WINDOWS))
                .containsExactly(batch.toString(), "--allowedTools", "Bash(git status *)");
        for (String argument : List.of("a & b", "%PATH%", "say \"hi\"", "one\ntwo", "a | b", "x > y")) {
            assertThatThrownBy(() -> Programs.launchable(List.of("tool", argument), temp.toString(), HostOs.WINDOWS))
                    .isInstanceOf(Programs.NotLaunchableException.class)
                    .hasMessageContaining("batch file").hasMessageContaining("tool.cmd");
        }
    }

    /** The real thing: a program started on Windows gets every awkward argument back exactly. */
    @Test
    @EnabledOnOs(OS.WINDOWS)
    void aProgramStartedOnWindowsGetsEveryArgumentExactly() throws Exception {
        Path received = temp.resolve("received");
        List<String> command = new ArrayList<>(JavaProgram.command(FakeGh.class, received.toString()));
        command.addAll(AWKWARD);

        Process process = new ProcessBuilder(Programs.launchable(command, System.getenv("PATH")))
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();

        assertThat(process.waitFor()).isZero();
        assertThat(Files.readString(received, StandardCharsets.UTF_8)).isEqualTo(String.join("\n", AWKWARD) + "\n");
    }
}
