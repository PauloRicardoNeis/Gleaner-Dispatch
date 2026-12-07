package com.gleanerdispatch.runner.fake;

import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Starts a class of this package as its own process. The fakes are started with only this
 * package's compiled classes on the class path, so they may use the JDK and each other and
 * nothing else.
 */
public final class JavaProgram {

    private JavaProgram() {
    }

    /**
     * The command: this JVM's {@code java}, the fixed arguments that pick the class, then {@code arguments}.
     */
    public static List<String> command(Class<?> main, String... arguments) {
        try {
            String java = ProcessHandle.current().info().command().orElseThrow();
            Path classes = Path.of(main.getProtectionDomain().getCodeSource().getLocation().toURI());
            List<String> command = new ArrayList<>(List.of(java, "-cp", classes.toString(), main.getName()));
            command.addAll(List.of(arguments));
            return command;
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }
}
