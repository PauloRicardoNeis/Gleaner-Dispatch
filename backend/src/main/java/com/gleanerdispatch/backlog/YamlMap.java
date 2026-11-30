package com.gleanerdispatch.backlog;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

/**
 * One YAML mapping ("key: value" block) with typed getters that explain what is wrong in plain
 * words, and a check for keys nobody asked for (which are nearly always typos).
 *
 * <p>Why SnakeYAML and not the Binder used for plans.yaml: task files have snake_case keys
 * ({@code cost_percent}), multi-line prompts and nested blocks, and they are re-read on every
 * tick. SnakeYAML is the YAML parser Spring Boot itself ships; it turns a file into plain
 * {@code Map}, {@code List}, {@code String} and number objects, which this class then reads
 * key by key. No annotations, no reflection: Ctrl-click on a getter shows exactly what is accepted.
 */
final class YamlMap {

    private final String where;
    private final Map<String, Object> values;
    private final Set<String> unread;

    private YamlMap(String where, Map<String, Object> values) {
        this.where = where;
        this.values = values;
        this.unread = new LinkedHashSet<>(values.keySet());
    }

    /** Parses a whole YAML document, which must be a mapping at the top level. */
    static YamlMap load(String yamlText) {
        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        Object document;
        try {
            // SafeConstructor only builds maps, lists, strings, numbers, booleans and dates, never arbitrary classes.
            document = new Yaml(new SafeConstructor(options)).load(yamlText);
        } catch (YAMLException e) {
            throw new InvalidConfigException("not valid YAML: " + e.getMessage().replaceAll("\\s+", " ").trim());
        }
        if (document == null) {
            throw new InvalidConfigException("the file is empty");
        }
        return of(document, "");
    }

    /** Wraps a value SnakeYAML already built; it must be a mapping. {@code where} names it in error messages. */
    static YamlMap of(Object value, String where) {
        if (!(value instanceof Map<?, ?> map)) {
            throw new InvalidConfigException(
                    (where.isEmpty() ? "the file" : where) + " must be a block of 'key: value' lines");
        }
        Map<String, Object> copy = new LinkedHashMap<>();
        map.forEach((k, v) -> copy.put(String.valueOf(k), v));
        return new YamlMap(where, copy);
    }

    /** The key with its parent, for error messages: {@code estimate.cost_percent}. */
    String path(String key) {
        return where.isEmpty() ? key : where + "." + key;
    }

    /** The raw value as SnakeYAML built it, or null when the key is absent. */
    Object raw(String key) {
        unread.remove(key);
        return values.get(key);
    }

    /** Text, with spaces and line ends at the end removed. Numbers and booleans are accepted as text. */
    String string(String key) {
        Object value = raw(key);
        if (value == null) {
            return null;
        }
        if (value instanceof Map || value instanceof List) {
            throw new InvalidConfigException(path(key) + " must be a single value");
        }
        return String.valueOf(value).stripTrailing();
    }

    /** Like {@link #string} but the key must be present and not blank. */
    String requiredString(String key) {
        String value = string(key);
        if (value == null || value.isBlank()) {
            throw new InvalidConfigException(path(key) + " is required");
        }
        return value;
    }

    Integer integer(String key) {
        Object value = raw(key);
        if (value == null) {
            return null;
        }
        if (value instanceof Integer i) {
            return i;
        }
        throw new InvalidConfigException("%s must be a whole number, got '%s'".formatted(path(key), value));
    }

    Double number(String key) {
        Object value = raw(key);
        if (value == null) {
            return null;
        }
        if (value instanceof Number n) {
            return n.doubleValue();
        }
        throw new InvalidConfigException("%s must be a number, got '%s'".formatted(path(key), value));
    }

    Boolean bool(String key) {
        Object value = raw(key);
        if (value == null) {
            return null;
        }
        if (value instanceof Boolean b) {
            return b;
        }
        throw new InvalidConfigException("%s must be true or false, got '%s'".formatted(path(key), value));
    }

    /** A nested block, or null when the key is absent. */
    YamlMap map(String key) {
        Object value = raw(key);
        return value == null ? null : of(value, path(key));
    }

    /** A list of words such as {@code [code, chat]}; empty when the key is absent. */
    List<String> strings(String key) {
        List<String> result = new ArrayList<>();
        for (Object item : list(key)) {
            if (item == null || item instanceof Map || item instanceof List) {
                throw new InvalidConfigException(path(key) + " must be a list of single values");
            }
            result.add(String.valueOf(item).trim());
        }
        return result;
    }

    /** A list of nested blocks such as the entries under {@code executors:}; empty when the key is absent. */
    List<YamlMap> maps(String key) {
        List<YamlMap> result = new ArrayList<>();
        int index = 0;
        for (Object item : list(key)) {
            result.add(of(item, path(key) + "[" + index++ + "]"));
        }
        return result;
    }

    private List<?> list(String key) {
        Object value = raw(key);
        if (value == null) {
            return List.of();
        }
        if (value instanceof List<?> list) {
            return list;
        }
        throw new InvalidConfigException(path(key) + " must be a list");
    }

    /** Call after reading every known key: fails if the block has keys that were never read. */
    void rejectUnknownKeys() {
        if (!unread.isEmpty()) {
            List<String> names = unread.stream().map(this::path).toList();
            throw new InvalidConfigException("unknown key(s): " + String.join(", ", names));
        }
    }
}
