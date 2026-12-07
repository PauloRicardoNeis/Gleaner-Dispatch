package com.gleanerdispatch.runner.fake;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;

/**
 * A stand-in for GitHub's CLI. Its first argument is a file; it writes the rest of its
 * arguments there, one after the other on lines of their own, and answers {@code gh pr create} with a made-up pull request
 * URL, as the real one does.
 */
public final class FakeGh {

    private FakeGh() {
    }

    public static void main(String[] args) throws Exception {
        String rest = String.join("\n", java.util.List.of(args).subList(1, args.length));
        Files.writeString(Path.of(args[0]), rest + "\n", StandardCharsets.UTF_8);
        System.out.print("Creating draft pull request for the test\n");
        System.out.print("https://github.com/example/my-app/pull/7\n");
    }
}
