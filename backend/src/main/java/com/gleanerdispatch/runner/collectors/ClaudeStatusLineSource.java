package com.gleanerdispatch.runner.collectors;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import com.gleanerdispatch.usage.SampleSource;

/**
 * The Claude collector's second source: the rate limits Claude Code last sent through its
 * status line ({@link ClaudeStatusLine}). It only knows what was true after Claude Code's last
 * answer, so readings older than {@code maxAge} are not used. A reading's time is when its
 * session's numbers last changed (see {@link ClaudeStatusLine} for why not the time of the post),
 * not the time of the tick, so a reading is stored once however many ticks or posts repeat it.
 */
public class ClaudeStatusLineSource implements UsageSource {

    private final ClaudeStatusLine statusLine;
    private final Duration maxAge;
    private final Clock clock;

    public ClaudeStatusLineSource(ClaudeStatusLine statusLine, Duration maxAge, Clock clock) {
        this.statusLine = statusLine;
        this.maxAge = maxAge;
        this.clock = clock;
    }

    @Override
    public String name() {
        return "statusline";
    }

    @Override
    public SampleSource sampleSource() {
        return SampleSource.STATUSLINE;
    }

    /** Only once a status line has posted since the backend started; until then it stays quiet. */
    @Override
    public boolean available() {
        return statusLine.latest() != null;
    }

    @Override
    public List<WindowReading> read() {
        ClaudeStatusLine.Snapshot snapshot = statusLine.latest();
        Instant now = clock.instant();
        if (snapshot == null || snapshot.takenAt().isBefore(now.minus(maxAge))) {
            return List.of();
        }
        return snapshot.readings().stream()
                .filter(reading -> reading.resetsAt() == null || reading.resetsAt().isAfter(now))
                .toList();
    }
}
