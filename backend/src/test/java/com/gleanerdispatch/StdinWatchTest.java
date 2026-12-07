package com.gleanerdispatch;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

class StdinWatchTest {

    @Test
    void onlyTrueAsksForTheWatch() {
        assertThat(StdinWatch.wanted("true")).isTrue();
        assertThat(StdinWatch.wanted(" TRUE ")).isTrue();
        assertThat(StdinWatch.wanted(null)).isFalse();
        assertThat(StdinWatch.wanted("")).isFalse();
        assertThat(StdinWatch.wanted("1")).isFalse();
        assertThat(StdinWatch.wanted("false")).isFalse();
    }

    @Test
    void runsOnceWhenTheStreamCloses() throws Exception {
        PipedOutputStream writer = new PipedOutputStream();
        PipedInputStream reader = new PipedInputStream(writer);
        CountDownLatch closed = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();

        Thread watch = StdinWatch.start(reader, () -> {
            calls.incrementAndGet();
            closed.countDown();
        });
        writer.write("anything sent is ignored\n".getBytes());
        writer.flush();
        assertThat(closed.await(200, TimeUnit.MILLISECONDS)).as("still open").isFalse();

        writer.close();
        assertThat(closed.await(5, TimeUnit.SECONDS)).isTrue();
        watch.join(5000);
        assertThat(watch.isAlive()).isFalse();
        assertThat(calls).hasValue(1);
    }

    @Test
    void aFailingStreamCountsAsClosed() throws Exception {
        CountDownLatch closed = new CountDownLatch(1);
        InputStream broken = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("pipe broken");
            }
        };
        StdinWatch.start(broken, closed::countDown);
        assertThat(closed.await(5, TimeUnit.SECONDS)).isTrue();
    }
}
