package com.gleanerdispatch.cli;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;

/**
 * Turns the API's values into words for people: times in the local time zone, durations as
 * "3 h 12 min", percentages without needless decimals, {@code NEEDS_REVIEW} as {@code needs_review}.
 * The clock and the zone are passed in so tests can fix them.
 */
final class Format {

    private static final DateTimeFormatter LOCAL_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT);
    private static final Pattern ISO_INSTANT = Pattern
            .compile("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}(:\\d{2}(\\.\\d+)?)?(Z|[+-]\\d{2}:?\\d{2})");
    private static final Pattern ISO_DURATION = Pattern.compile("-?P(\\d+D)?(T[0-9HMS.,-]+)?");
    private static final Pattern ENUM_WORD = Pattern.compile("[A-Z][A-Z0-9]*(_[A-Z0-9]+)*");

    private final Clock clock;
    private final ZoneId zone;

    Format(Clock clock, ZoneId zone) {
        this.clock = clock;
        this.zone = zone;
    }

    /** "3 h 12 min", "2 d 4 h", "12 min", "45 s". The sign is dropped. */
    static String duration(Duration duration) {
        long seconds = Math.abs(duration.getSeconds());
        long days = seconds / 86_400;
        long hours = seconds % 86_400 / 3_600;
        long minutes = seconds % 3_600 / 60;
        if (days > 0) {
            return hours > 0 ? days + " d " + hours + " h" : days + " d";
        }
        if (hours > 0) {
            return minutes > 0 ? hours + " h " + minutes + " min" : hours + " h";
        }
        if (minutes > 0) {
            return minutes + " min";
        }
        return seconds + " s";
    }

    /** "37%" or "37.5%"; a dash for null. */
    static String percent(Double value) {
        return value == null ? "-" : number(value) + "%";
    }

    /** At most one decimal, and none when it would be ".0". */
    static String number(double value) {
        String text = String.format(Locale.ROOT, "%.1f", value);
        if (text.endsWith(".0")) {
            text = text.substring(0, text.length() - 2);
        }
        return text.equals("-0") ? "0" : text;
    }

    /** {@code NEEDS_REVIEW} to {@code needs_review}: the way the word is typed in task files and filters. */
    static String word(String enumName) {
        return enumName == null ? null : enumName.toLowerCase(Locale.ROOT);
    }

    /** {@code baseBranch} to "Base branch". */
    static String label(String camelCase) {
        String spaced = camelCase.replaceAll("([a-z0-9])([A-Z])", "$1 $2").replace('_', ' ').toLowerCase(Locale.ROOT);
        return spaced.isEmpty() ? spaced : Character.toUpperCase(spaced.charAt(0)) + spaced.substring(1);
    }

    /** Local date and time, to the minute: "2026-11-30 14:15". A dash for null. */
    String time(Instant instant) {
        return instant == null ? "-" : LOCAL_TIME.format(instant.atZone(zone));
    }

    /** "5 min ago", "in 3 h 12 min" or "just now". */
    String relative(Instant instant) {
        Duration distance = Duration.between(clock.instant(), instant);
        if (Math.abs(distance.getSeconds()) < 60) {
            return "just now";
        }
        return distance.isNegative() ? duration(distance) + " ago" : "in " + duration(distance);
    }

    /** How long ago: "5 min ago". A dash for null. */
    String ago(Instant instant) {
        return instant == null ? "-" : relative(instant);
    }

    /** Time left until a moment, "3 h 12 min"; "passed" when it is behind us; a dash for null. */
    String until(Instant instant) {
        if (instant == null) {
            return "-";
        }
        Duration left = Duration.between(clock.instant(), instant);
        return left.isNegative() ? "passed" : duration(left);
    }

    /** "2026-11-30 14:15 (5 min ago)". */
    String timeWithDistance(Instant instant) {
        return instant == null ? "-" : time(instant) + " (" + relative(instant) + ")";
    }

    /**
     * Reads a time typed by the user: {@code 2026-11-30T09:00:00Z}, the same with an offset,
     * or {@code 2026-11-30T09:00} which is taken as local time.
     */
    Instant parseTime(String text, String what) {
        String trimmed = text.trim();
        try {
            return OffsetDateTime.parse(trimmed).toInstant();
        } catch (DateTimeParseException notAnOffsetTime) {
            try {
                return LocalDateTime.parse(trimmed).atZone(zone).toInstant();
            } catch (DateTimeParseException e) {
                throw CliException.usage(what + " must be a time such as 2026-11-30T09:00:00Z, got \"" + text + "\"");
            }
        }
    }

    /** Like {@link #parseTime}, and a bare date such as {@code 2026-12-15} means 00:00 UTC that day, as in task files. */
    Instant parseDeadline(String text, String what) {
        try {
            return LocalDate.parse(text.trim()).atStartOfDay(ZoneOffset.UTC).toInstant();
        } catch (DateTimeParseException notABareDate) {
            return parseTime(text, what);
        }
    }

    /** The time in a JSON field, or null when the field is missing, null or not a time. */
    static Instant instant(JsonNode node) {
        if (node == null || !node.isString()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(node.asString()).toInstant();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /**
     * A JSON value whose meaning is not known in advance, as readable text: times become local
     * times, ISO durations become "7 d", upper-case words become lower case, true and false
     * become yes and no. Null gives null.
     *
     * @param withDistance true adds "(5 min ago)" after a time; tables leave it out to stay narrow
     */
    String value(JsonNode node, boolean withDistance) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        if (node.isBoolean()) {
            return node.booleanValue() ? "yes" : "no";
        }
        if (node.isIntegralNumber()) {
            return node.asString();
        }
        if (node.isNumber()) {
            double number = node.doubleValue();
            return number == Math.rint(number) ? number(number) : node.asString();
        }
        if (!node.isString()) {
            return node.toString();
        }
        String text = node.asString();
        if (ISO_INSTANT.matcher(text).matches()) {
            Instant instant = instant(node);
            if (instant != null) {
                return withDistance ? timeWithDistance(instant) : time(instant);
            }
        }
        if (text.length() > 2 && ISO_DURATION.matcher(text).matches()) {
            try {
                return duration(Duration.parse(text));
            } catch (DateTimeParseException e) {
                return text;
            }
        }
        if (text.length() > 1 && ENUM_WORD.matcher(text).matches()) {
            return word(text);
        }
        return text;
    }
}
