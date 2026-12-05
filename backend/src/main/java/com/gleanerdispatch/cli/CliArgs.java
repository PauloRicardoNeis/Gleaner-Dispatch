package com.gleanerdispatch.cli;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The words after the command name, sorted into three piles: plain arguments in order
 * ({@code approve my-task}), options with a value ({@code --tier backlog} or {@code --tier=backlog})
 * and switches without one ({@code --json}).
 *
 * @param positionals plain arguments, in the order typed
 * @param options     option name without the dashes, to its value
 * @param flags       switches that were present
 */
record CliArgs(List<String> positionals, Map<String, String> options, Set<String> flags) {

    /**
     * Sorts the words. Which names take a value has to be known up front, otherwise
     * {@code --json my-task} could not be told apart from {@code --tier backlog}.
     *
     * @throws CliException (exit code 2) for an unknown option or an option without its value
     */
    static CliArgs parse(List<String> words, Set<String> valueOptions, Set<String> flagOptions) {
        List<String> positionals = new ArrayList<>();
        Map<String, String> options = new LinkedHashMap<>();
        Set<String> flags = new LinkedHashSet<>();
        boolean onlyPositionals = false;
        for (int i = 0; i < words.size(); i++) {
            String word = words.get(i);
            if (onlyPositionals || !looksLikeOption(word)) {
                positionals.add(word);
            } else if (word.equals("--")) {
                onlyPositionals = true;
            } else if (word.equals("-h")) {
                flags.add("help");
            } else if (!word.startsWith("--")) {
                throw CliException.usage("Unknown option " + word);
            } else {
                int equals = word.indexOf('=');
                String name = equals < 0 ? word.substring(2) : word.substring(2, equals);
                if (flagOptions.contains(name)) {
                    if (equals >= 0) {
                        throw CliException.usage("--" + name + " takes no value");
                    }
                    flags.add(name);
                } else if (valueOptions.contains(name)) {
                    if (equals >= 0) {
                        options.put(name, word.substring(equals + 1));
                    } else if (i + 1 < words.size()) {
                        options.put(name, words.get(++i));
                    } else {
                        throw CliException.usage("--" + name + " needs a value");
                    }
                } else {
                    throw CliException.usage("Unknown option --" + name);
                }
            }
        }
        return new CliArgs(List.copyOf(positionals), options, flags);
    }

    /** A word starting with a dash is an option, except a negative number such as {@code -5} and a lone dash. */
    private static boolean looksLikeOption(String word) {
        return word.length() > 1 && word.charAt(0) == '-' && !Character.isDigit(word.charAt(1));
    }

    boolean flag(String name) {
        return flags.contains(name);
    }

    /** The option's value, or null when it was not given. */
    String option(String name) {
        return options.get(name);
    }

    String positional(int index) {
        return positionals.get(index);
    }

    /** A whole-number option, or null when it was not given. */
    Integer intOption(String name) {
        String value = options.get(name);
        return value == null ? null : wholeNumber(value, "--" + name);
    }

    /** A number option (decimals allowed), or null when it was not given. */
    Double numberOption(String name) {
        String value = options.get(name);
        return value == null ? null : number(value, "--" + name);
    }

    static int wholeNumber(String text, String what) {
        try {
            return Integer.parseInt(text.trim());
        } catch (NumberFormatException e) {
            throw CliException.usage(what + " must be a whole number, got \"" + text + "\"");
        }
    }

    /** Reads "37", "37.5" or "37%". */
    static double number(String text, String what) {
        try {
            String trimmed = text.trim();
            return Double.parseDouble(trimmed.endsWith("%") ? trimmed.substring(0, trimmed.length() - 1) : trimmed);
        } catch (NumberFormatException e) {
            throw CliException.usage(what + " must be a number, got \"" + text + "\"");
        }
    }
}
