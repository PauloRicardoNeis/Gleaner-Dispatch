package com.gleanerdispatch.api;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.gleanerdispatch.runner.collectors.ClaudeStatusLine;
import com.gleanerdispatch.runner.collectors.ProviderCollector;

/**
 * Shows how each usage source is doing: working, broken (with the last error), or not set up
 * on this computer, and when it last gave a good reading. Empty until the first tick has run.
 */
@RestController
public class CollectorsController {

    /** Claude Code's status line object is a few kilobytes; anything far bigger is not one. */
    static final int STATUS_LINE_LIMIT = 256 * 1024;

    private final List<ProviderCollector> collectors;
    private final ClaudeStatusLine statusLine;

    public CollectorsController(List<ProviderCollector> collectors, ClaudeStatusLine statusLine) {
        this.collectors = collectors;
        this.statusLine = statusLine;
    }

    @GetMapping("/api/collectors")
    public List<ProviderCollector.SourceStatus> collectors() {
        return collectors.stream().flatMap(collector -> collector.status().stream()).toList();
    }

    /**
     * For Claude Code's status line command: send it the JSON Claude Code passes on standard
     * input, and it keeps the rate limits in it (only those) as the Claude collector's second
     * source, and answers one line of text for the status bar, such as
     * {@code Gleaner · 5h 23% · 7d 41%}. See docs/collectors.md for the command to set up.
     */
    // Only JSON: a web page can send text/plain to localhost without asking first (no CORS
    // preflight), and must not be able to plant usage numbers that would start runs.
    @PostMapping(path = "/api/collectors/claude/statusline", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.TEXT_PLAIN_VALUE)
    public String claudeStatusLine(@RequestBody String body) {
        if (body.length() > STATUS_LINE_LIMIT) {
            throw new ResponseStatusException(HttpStatus.CONTENT_TOO_LARGE, "The status line data is too large");
        }
        try {
            return ClaudeStatusLine.line(statusLine.acceptText(body));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }
}
