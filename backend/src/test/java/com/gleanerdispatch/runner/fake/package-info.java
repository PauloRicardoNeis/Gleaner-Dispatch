/**
 * Stand-ins for the programs the runner starts ({@code claude}, {@code gh}, {@code codex}, a
 * keychain reader). Each is a small Java program with a {@code main}, started as its own
 * process by {@link com.gleanerdispatch.runner.fake.JavaProgram}, so the same fakes
 * run on Linux, macOS and Windows. None of them talks to the network.
 */
package com.gleanerdispatch.runner.fake;
