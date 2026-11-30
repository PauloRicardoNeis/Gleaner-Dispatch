package com.gleanerdispatch.backlog;

import java.time.Duration;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads and writes the short interval notation of task files: {@code 90m}, {@code 12h}, {@code 7d}, {@code 2w}. */
public final class Intervals {

    private static final Pattern FORMAT = Pattern.compile("(\\d{1,6})\\s*([mhdw])");

    private Intervals() {
    }

    /** @throws InvalidConfigException when the text is not a positive number followed by m, h, d or w */
    public static Duration parse(String text) {
        Matcher m = FORMAT.matcher(text == null ? "" : text.trim().toLowerCase(Locale.ROOT));
        if (!m.matches() || Long.parseLong(m.group(1)) == 0) {
            throw new InvalidConfigException(
                    "every must be a number and a unit (m, h, d or w), for example 12h or 7d, got '%s'".formatted(text));
        }
        long amount = Long.parseLong(m.group(1));
        return switch (m.group(2)) {
            case "m" -> Duration.ofMinutes(amount);
            case "h" -> Duration.ofHours(amount);
            case "d" -> Duration.ofDays(amount);
            default -> Duration.ofDays(7 * amount);
        };
    }

    /** The shortest way to write a duration that {@link #parse} reads back: 7 days is {@code 7d}. */
    public static String format(Duration duration) {
        long minutes = duration.toMinutes();
        if (minutes % (24 * 60) == 0) {
            return minutes / (24 * 60) + "d";
        }
        if (minutes % 60 == 0) {
            return minutes / 60 + "h";
        }
        return minutes + "m";
    }
}
