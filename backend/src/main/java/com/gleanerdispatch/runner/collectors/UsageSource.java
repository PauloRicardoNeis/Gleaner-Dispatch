package com.gleanerdispatch.runner.collectors;

import java.util.List;

import com.gleanerdispatch.usage.SampleSource;

/**
 * One way of reading a provider's usage, for example "the Claude OAuth usage endpoint" or
 * "Codex session log files". A {@link ProviderCollector} holds several of these in priority
 * order and uses the first one that gives a reading.
 */
public interface UsageSource {

    /** A short name for logs and events, e.g. {@code oauth-usage}. */
    String name();

    /** What to write in the sample's {@code source} column for readings from here. */
    SampleSource sampleSource();

    /**
     * False when this source cannot work on this computer at all: no sign-in file, no CLI
     * installed. That is not an error; the collector stays quiet and skips the source.
     */
    boolean available();

    /**
     * Reads the current usage. An empty list means "nothing to report right now" (for
     * example no recent log entries) and the collector tries the next source. Throw when
     * the source is broken; the message ends up in a {@code source_failure} event.
     */
    List<WindowReading> read() throws Exception;
}
