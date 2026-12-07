package com.gleanerdispatch.runner.executors;

import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import tools.jackson.databind.ObjectMapper;

/**
 * The audit trail of one run: a file with one JSON object per line, written while the run
 * happens. Three kinds of lines end up in it:
 *
 * <pre>
 * {"type":"gleaner","event":"git","at":"...","command":[...],"exit":0,"output":"..."}   what the runner did itself
 * {"type":"system","subtype":"init",...}                                                what the agent printed, untouched
 * {"type":"stderr","text":"..."}                                                        the agent's error output
 * </pre>
 *
 * Several threads write at once (the agent's output and error streams), so every line is
 * written and flushed under one lock. A line that cannot be written is logged and dropped:
 * a full disk must not take the run down with it.
 */
final class Transcript implements Closeable {

    private static final Logger log = LoggerFactory.getLogger(Transcript.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final Path file;
    private final BufferedWriter writer;

    private Transcript(Path file, BufferedWriter writer) {
        this.file = file;
        this.writer = writer;
    }

    static Transcript open(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        return new Transcript(file, Files.newBufferedWriter(file, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND));
    }

    /** Builds an ordered map from alternating names and values, for {@link #event}. */
    static Map<String, Object> details(Object... namesAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            map.put((String) namesAndValues[i], namesAndValues[i + 1]);
        }
        return map;
    }

    /** A line about something the runner did. {@code details} are added as extra fields. */
    void event(String event, Map<String, ?> details) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("type", "gleaner");
        line.put("event", event);
        line.put("at", Instant.now().toString());
        line.putAll(details);
        write(MAPPER.writeValueAsString(line));
    }

    /** A line the agent printed. JSON objects are kept as they are; anything else is wrapped. */
    void agentOutput(String line) {
        if (line.startsWith("{") && line.endsWith("}")) {
            write(line);
        } else if (!line.isBlank()) {
            write(wrapped("stdout", line));
        }
    }

    /** A line from the agent's error output. */
    void agentError(String line) {
        if (!line.isBlank()) {
            write(wrapped("stderr", line));
        }
    }

    private static String wrapped(String type, String text) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("type", type);
        line.put("text", text);
        return MAPPER.writeValueAsString(line);
    }

    private synchronized void write(String jsonLine) {
        try {
            writer.write(jsonLine);
            writer.newLine();
            writer.flush();
        } catch (IOException e) {
            log.warn("Could not write to transcript {}: {}", file, e.getMessage());
        }
    }

    @Override
    public synchronized void close() {
        try {
            writer.close();
        } catch (IOException e) {
            log.warn("Could not close transcript {}: {}", file, e.getMessage());
        }
    }
}
