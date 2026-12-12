package com.gleanerdispatch.runner.collectors;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Writer;
import java.time.Duration;
import java.util.List;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Asks Claude Code for its usage through the control protocol its agent SDK speaks: {@code claude}
 * started with {@code --input-format stream-json --output-format stream-json} reads one JSON
 * object per line on stdin and writes one per line on stdout.
 *
 * <pre>
 * we send:   {"type":"control_request","request_id":"gleaner-usage",
 *             "request":{"subtype":"get_usage","skip_behaviors":true}}
 * it sends:  {"type":"control_response","response":{"subtype":"success","request_id":"gleaner-usage",
 *             "response":{"rate_limits_available":true,"rate_limits":{"five_hour":{...},...},...}}}
 * </pre>
 *
 * No prompt is sent, so no model is called. Claude Code reads its own sign-in and renews it when it
 * has expired; no token passes through this app. Other lines it writes (start-up messages, hook
 * events) are skipped. This protocol is not a documented public API: the SDK calls it experimental.
 */
public class ClaudeControlClient {

    static final String REQUEST_ID = "gleaner-usage";

    private final List<String> command;
    private final Duration timeout;

    /**
     * @param command the program and its arguments, ready to start
     * @param timeout for the whole exchange, including process start-up
     */
    public ClaudeControlClient(List<String> command, Duration timeout) {
        this.command = List.copyOf(command);
        this.timeout = timeout;
    }

    /** Starts {@code claude}, asks for its usage, stops it, and returns the {@code get_usage} answer. */
    public JsonNode readUsage() throws Exception {
        ProcessBuilder builder = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD);
        return StdioConversation.run(builder, timeout, "claude", ClaudeControlClient::exchange);
    }

    /**
     * The conversation itself, on plain streams so tests can run it without a process.
     *
     * @return the {@code response} object of the {@code get_usage} answer
     */
    static JsonNode exchange(Writer toClaude, BufferedReader fromClaude) throws IOException, SourceException {
        ObjectNode message = CollectorJson.MAPPER.createObjectNode();
        message.put("type", "control_request");
        message.put("request_id", REQUEST_ID);
        ObjectNode request = message.putObject("request");
        request.put("subtype", "get_usage");
        // The usage advice Claude Code can add is not needed here and costs time to work out.
        request.put("skip_behaviors", true);
        toClaude.write(CollectorJson.MAPPER.writeValueAsString(message));
        toClaude.write('\n');
        toClaude.flush();

        String line;
        while ((line = fromClaude.readLine()) != null) {
            JsonNode answer;
            try {
                answer = CollectorJson.MAPPER.readTree(line);
            } catch (JacksonException e) {
                continue;
            }
            JsonNode response = answer.path("response");
            if (!answer.path("type").asString("").equals("control_response")
                    || !response.path("request_id").asString("").equals(REQUEST_ID)) {
                continue;
            }
            if (!response.path("subtype").asString("").equals("success")) {
                throw new SourceException("claude refused get_usage: " + response.path("error").asString("unknown error"));
            }
            return response.path("response");
        }
        throw new SourceException("claude closed the connection before answering get_usage.");
    }
}
