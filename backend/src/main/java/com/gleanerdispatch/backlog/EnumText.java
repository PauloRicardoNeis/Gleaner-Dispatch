package com.gleanerdispatch.backlog;

import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * Converts between enum constants and the lower-case words used in YAML files, the database
 * and query parameters: {@code Delivery.PULL_REQUEST} is written {@code pull_request}.
 */
public final class EnumText {

    private EnumText() {
    }

    /** {@code PULL_REQUEST} becomes {@code pull_request}; null stays null. */
    public static String of(Enum<?> value) {
        return value == null ? null : value.name().toLowerCase(Locale.ROOT);
    }

    /**
     * Reads a word in any letter case. Null or blank gives null.
     *
     * @param field name used in the error message, e.g. "tier"
     * @throws InvalidConfigException when the word is not one of the enum's values
     */
    public static <E extends Enum<E>> E parse(Class<E> type, String text, String field) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String wanted = text.trim().toUpperCase(Locale.ROOT).replace('-', '_');
        for (E constant : type.getEnumConstants()) {
            if (constant.name().equals(wanted)) {
                return constant;
            }
        }
        String allowed = Arrays.stream(type.getEnumConstants()).map(EnumText::of).collect(Collectors.joining(", "));
        throw new InvalidConfigException("%s must be one of %s, got '%s'".formatted(field, allowed, text.trim()));
    }
}
