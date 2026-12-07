package com.gleanerdispatch.api;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.gleanerdispatch.runner.collectors.ClaudeStatusLine;

/**
 * For Claude Code's status line command: send it the JSON Claude Code passes on standard input,
 * and it keeps the rate limits in it (only those) as the Claude collector's second source, and
 * answers one line of text for the status bar, such as {@code Gleaner · 5h 23% · 7d 41%}. See
 * docs/collectors.md for the command to set up.
 *
 * <p>Exists only while the Claude collector and its status line source are both switched on
 * ({@code gleaner.collectors.claude.enabled} and {@code statusline-enabled}); otherwise a post
 * gets 404 and nothing is kept.
 */
@RestController
@ConditionalOnBooleanProperty("gleaner.collectors.claude.enabled")
@ConditionalOnBooleanProperty(name = "gleaner.collectors.claude.statusline-enabled", matchIfMissing = true)
public class ClaudeStatusLineController {

    /** Claude Code's status line object is a few kilobytes; anything far bigger is not one. In bytes. */
    public static final int STATUS_LINE_LIMIT = 256 * 1024;

    private static final String BYTE_ORDER_MARK = "﻿";

    private final ClaudeStatusLine statusLine;

    public ClaudeStatusLineController(ClaudeStatusLine statusLine) {
        this.statusLine = statusLine;
    }

    // Only JSON: a web page can send text/plain to localhost without asking first (no CORS
    // preflight), and must not be able to plant usage numbers that would start runs.
    @PostMapping(path = "/api/collectors/claude/statusline", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.TEXT_PLAIN_VALUE)
    public String claudeStatusLine(InputStream body) throws IOException {
        try {
            return ClaudeStatusLine.line(statusLine.acceptText(readLimited(body)));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    /**
     * Reads at most {@link #STATUS_LINE_LIMIT} bytes, so a huge or endless (chunked) body is
     * refused without being held in memory first. JSON is UTF-8; a leading byte order mark is
     * dropped (RFC 8259 allows that), because Windows PowerShell adds one when it pipes text into
     * a program, as in the test command in docs/collectors.md.
     */
    private static String readLimited(InputStream body) throws IOException {
        byte[] bytes = body.readNBytes(STATUS_LINE_LIMIT + 1);
        if (bytes.length > STATUS_LINE_LIMIT) {
            throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE, "The status line data is too large");
        }
        String text = new String(bytes, StandardCharsets.UTF_8);
        return text.startsWith(BYTE_ORDER_MARK) ? text.substring(1) : text;
    }
}
