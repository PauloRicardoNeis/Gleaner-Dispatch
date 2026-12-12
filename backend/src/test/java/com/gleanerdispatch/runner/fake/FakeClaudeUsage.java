package com.gleanerdispatch.runner.fake;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * A stand-in for {@code claude} in stream-json mode, for the usage collector ({@link FakeClaude}
 * plays {@code claude -p} for the runner). Its first argument
 * is a folder for its notes, its second what to play; the rest are the arguments {@code claude}
 * itself would get, noted in started-with.
 *
 * <pre>
 *   plan     answer get_usage with the rate limits of a Claude plan
 *   api-key  answer get_usage as an API-key sign-in does: no plan rate limits
 * </pre>
 *
 * Like the real one, it writes a start-up line first and answers only after reading the request.
 */
public final class FakeClaudeUsage {

    private static final String PLAN = "{\"type\":\"control_response\",\"response\":{\"subtype\":\"success\","
            + "\"request_id\":\"gleaner-usage\",\"response\":{\"session\":{\"total_cost_usd\":0},"
            + "\"subscription_type\":\"max\",\"rate_limits_available\":true,\"rate_limits\":{"
            + "\"five_hour\":{\"utilization\":6,\"utilization_precise\":5.5,\"resets_at\":\"2026-11-30T05:00:00+00:00\"},"
            + "\"seven_day\":{\"utilization\":16,\"resets_at\":\"2026-12-04T12:00:00+00:00\"},"
            + "\"seven_day_opus\":null,\"extra_usage\":{\"is_enabled\":false,\"utilization\":null},"
            + "\"limits\":[{\"kind\":\"session\",\"percent\":6}]}}}}";

    private static final String API_KEY = "{\"type\":\"control_response\",\"response\":{\"subtype\":\"success\","
            + "\"request_id\":\"gleaner-usage\",\"response\":{\"rate_limits_available\":false,\"rate_limits\":null}}}";

    private FakeClaudeUsage() {
    }

    public static void main(String[] args) throws Exception {
        Path notes = Path.of(args[0]);
        String[] claudeArgs = java.util.Arrays.copyOfRange(args, 2, args.length);
        Files.writeString(notes.resolve("started-with"), String.join(" ", claudeArgs) + "\n");
        System.out.print("{\"type\":\"system\",\"subtype\":\"hook_started\"}\n");
        System.out.flush();
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        for (String line = in.readLine(); line != null; line = in.readLine()) {
            if (line.contains("\"get_usage\"")) {
                System.out.print((args[1].equals("api-key") ? API_KEY : PLAN) + "\n");
                System.out.flush();
            }
        }
    }
}
