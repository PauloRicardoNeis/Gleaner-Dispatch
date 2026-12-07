package com.gleanerdispatch.runner.fake;

/** Does nothing for a very long time: the child process a hanging agent leaves behind. */
public final class Sleeper {

    private Sleeper() {
    }

    public static void main(String[] args) throws InterruptedException {
        Thread.sleep(Long.MAX_VALUE);
    }
}
