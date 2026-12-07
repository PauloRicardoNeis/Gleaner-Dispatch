package com.gleanerdispatch.runner.fake;

import java.nio.file.Files;
import java.nio.file.Path;

/** A stand-in for a keychain reader: prints the file it is given, or fails when it is given none. */
public final class FakeKeychain {

    private FakeKeychain() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            System.exit(1);
        }
        System.out.write(Files.readAllBytes(Path.of(args[0])));
        System.out.flush();
    }
}
