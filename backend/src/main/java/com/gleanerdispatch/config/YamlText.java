package com.gleanerdispatch.config;

import java.io.StringReader;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.Mark;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.nodes.CollectionNode;
import org.yaml.snakeyaml.nodes.MappingNode;
import org.yaml.snakeyaml.nodes.Node;
import org.yaml.snakeyaml.nodes.NodeTuple;
import org.yaml.snakeyaml.nodes.ScalarNode;
import org.yaml.snakeyaml.nodes.SequenceNode;

/**
 * Changes one value in the text of a YAML file and leaves every other character as it was:
 * comments, blank lines, the order of the keys and the way each list is written all survive.
 * This is how the Settings page edits plans.yaml and routes.yaml, which people also edit by
 * hand and fill with notes.
 *
 * <p>How: SnakeYAML reads the text into a tree whose every node knows where it starts and ends
 * in the text. An edit finds the node by its {@link Path}, then cuts that stretch of text out
 * and puts the new value in its place (or adds or removes one "key: value" entry). Nothing is
 * written out again from the tree, so nothing else can move.
 *
 * <p>Each call returns the new text; chain calls to make several changes. Whoever calls reads
 * the result back with the file's real reader before saving it, so an edit that did not do
 * what was meant is never written. An edit this class cannot make safely (the place is not
 * there, or is written in a way it does not handle) throws {@link CannotEditException} and
 * changes nothing.
 */
public final class YamlText {

    /** The edit cannot be made safely. The message says what is in the way, for the person who then edits by hand. */
    public static class CannotEditException extends RuntimeException {

        public CannotEditException(String message) {
            super(message);
        }
    }

    /**
     * Where a value is, from the top of the file: keys of nested blocks, and entries of lists
     * picked by one of their own values. {@code Path.of("gleaner", "plans").item("id",
     * "claude-max").key("name")} is the name of the plan whose id is claude-max.
     *
     * <p>A key matches however it is spelled in the file: {@code start-reserve},
     * {@code startReserve} and {@code start_reserve} are the same key, as they are for Spring
     * Boot, which reads plans.yaml.
     */
    public record Path(List<Step> steps) {

        public Path {
            steps = List.copyOf(steps);
        }

        public static Path of(String... keys) {
            List<Step> steps = new ArrayList<>();
            for (String key : keys) {
                steps.add(new Key(key));
            }
            return new Path(steps);
        }

        /** This path, then the value of {@code name}. */
        public Path key(String name) {
            return with(new Key(name));
        }

        /** This path (a list), then its entry whose {@code key} is {@code value}. */
        public Path item(String key, String value) {
            return with(new Item(key, value));
        }

        private Path with(Step step) {
            List<Step> longer = new ArrayList<>(steps);
            longer.add(step);
            return new Path(longer);
        }

        @Override
        public String toString() {
            StringBuilder text = new StringBuilder();
            for (Step step : steps) {
                if (step instanceof Key key) {
                    text.append(text.isEmpty() ? "" : ".").append(key.name());
                } else if (step instanceof Item item) {
                    text.append("[%s: %s]".formatted(item.key(), item.value()));
                }
            }
            return text.toString();
        }
    }

    /** One step of a {@link Path}. */
    public sealed interface Step permits Key, Item {
    }

    /** The value of a key of a block. */
    public record Key(String name) implements Step {
    }

    /** The entry of a list that has {@code key: value} in it. */
    public record Item(String key, String value) implements Step {
    }

    private YamlText() {
    }

    /**
     * Gives the key at the end of the path a new value. A key that is there keeps its place; a
     * key that is not there yet is added as the last entry of its block.
     *
     * @param value a text, number or boolean; a list of those, which keeps the style (in one
     *              line or one entry per line) of the list it replaces; or, only for a key that
     *              is not there yet or has no value, a map of those, written in one line
     * @throws CannotEditException when the block the key belongs in is not there
     */
    public static String set(String text, Path path, Object value) {
        Target target = target(text, path);
        Optional<NodeTuple> entry = find(target.block(), target.key());
        return entry.isPresent()
                ? replaceValue(text, entry.get().getValueNode(), value, path)
                : addEntry(text, target.block(), target.key(), value);
    }

    /**
     * Takes the key at the end of the path away, with its value. A key that is not there is
     * fine: the text comes back as it was.
     *
     * @throws CannotEditException when the key opens an entry of a list ({@code - id: x}) or
     *                             is the only key of its block
     */
    public static String remove(String text, Path path) {
        Target target = target(text, path);
        Optional<NodeTuple> entry = find(target.block(), target.key());
        if (entry.isEmpty()) {
            return text;
        }
        if (target.block().getValue().size() == 1) {
            throw new CannotEditException("'%s' is the only key of its block".formatted(path));
        }
        int start = offset(text, entry.get().getKeyNode().getStartMark());
        int end = deepEnd(text, entry.get().getValueNode());
        return isFlow(target.block())
                ? removeFromLine(text, start, end)
                : removeLines(text, start, end, path);
    }

    /**
     * True when the path leads to a block of "key: value" entries: not to nothing, a single
     * value or a list. Tells whether the keys of a block can be set one by one, or the block
     * has to be added whole.
     */
    public static boolean holdsBlock(String text, Path path) {
        Optional<Node> node = Optional.of(compose(text));
        for (Step step : path.steps()) {
            node = node.flatMap(at -> next(at, step));
        }
        return node.filter(MappingNode.class::isInstance).isPresent();
    }

    // ---------------------------------------------------------------- finding the place

    /** The block that holds the last key of a path, and that key. */
    private record Target(MappingNode block, String key) {
    }

    private static Target target(String text, Path path) {
        List<Step> steps = path.steps();
        if (steps.isEmpty() || !(steps.get(steps.size() - 1) instanceof Key last)) {
            throw new IllegalArgumentException("A path to edit must end in a key, got '" + path + "'");
        }
        Node node = compose(text);
        Path walked = new Path(List.of());
        for (Step step : steps.subList(0, steps.size() - 1)) {
            node = step(node, step, walked);
            walked = walked.with(step);
        }
        return new Target(block(node, walked), last.name());
    }

    private static Node compose(String text) {
        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        Node root;
        try {
            root = new Yaml(new SafeConstructor(options)).compose(new StringReader(text));
        } catch (YAMLException e) {
            throw new CannotEditException("not valid YAML: " + e.getMessage().replaceAll("\\s+", " ").trim());
        }
        if (root == null) {
            throw new CannotEditException("the file is empty");
        }
        return root;
    }

    private static Node step(Node node, Step step, Path walked) {
        return next(node, step)
                .orElseThrow(() -> new CannotEditException("there is no '%s'".formatted(walked.with(step))));
    }

    /** What one step leads to from a node, or nothing when the node has no such key or entry. */
    private static Optional<Node> next(Node node, Step step) {
        if (step instanceof Key key) {
            return node instanceof MappingNode block
                    ? find(block, key.name()).map(NodeTuple::getValueNode)
                    : Optional.empty();
        }
        Item item = (Item) step;
        if (!(node instanceof SequenceNode list)) {
            return Optional.empty();
        }
        return list.getValue().stream()
                .filter(entry -> entry instanceof MappingNode block && find(block, item.key())
                        .map(NodeTuple::getValueNode)
                        .filter(value -> value instanceof ScalarNode scalar && scalar.getValue().trim().equals(item.value()))
                        .isPresent())
                .findFirst();
    }

    private static MappingNode block(Node node, Path where) {
        if (node instanceof MappingNode block) {
            return block;
        }
        throw new CannotEditException((where.steps().isEmpty() ? "the file" : "'" + where + "'")
                + " is not a block of 'key: value' lines");
    }

    private static Optional<NodeTuple> find(MappingNode block, String key) {
        String wanted = plain(key);
        return block.getValue().stream()
                .filter(tuple -> tuple.getKeyNode() instanceof ScalarNode name && plain(name.getValue()).equals(wanted))
                .findFirst();
    }

    /** A key without the differences that do not count: letter case, dashes and underscores. */
    private static String plain(String key) {
        return key.replace("-", "").replace("_", "").toLowerCase(Locale.ROOT);
    }

    // ---------------------------------------------------------------- changing the text

    private static String replaceValue(String text, Node old, Object value, Path path) {
        int start = offset(text, old.getStartMark());
        if (value instanceof Map<?, ?> && !isEmpty(text, old)) {
            throw new IllegalArgumentException("'%s' has a value already; set its keys one by one".formatted(path));
        }
        if (old instanceof ScalarNode) {
            return splice(text, start, offset(text, old.getEndMark()), inOneLine(value));
        }
        if (old instanceof SequenceNode list && value instanceof List<?> items) {
            boolean perLine = !isFlow(list) && !items.isEmpty();
            String written = perLine ? onePerLine(items, list.getStartMark().getColumn(), lineBreak(text)) : inOneLine(items);
            return splice(text, start, deepEnd(text, list), written);
        }
        throw new CannotEditException("'%s' holds a %s, which cannot take a %s".formatted(path,
                old instanceof SequenceNode ? "list" : "block", value instanceof List ? "list" : "single value"));
    }

    private static String addEntry(String text, MappingNode block, String key, Object value) {
        String entry = key + ": " + inOneLine(value);
        List<NodeTuple> entries = block.getValue();
        if (isFlow(block)) {
            if (entries.isEmpty()) {
                return splice(text, offset(text, block.getStartMark()), offset(text, block.getEndMark()), "{" + entry + "}");
            }
            int after = deepEnd(text, entries.get(entries.size() - 1).getValueNode());
            return text.substring(0, after) + ", " + entry + text.substring(after);
        }
        // A new line under the last entry, as far in as the block's other keys.
        String indent = " ".repeat(entries.get(0).getKeyNode().getStartMark().getColumn());
        int after = lineEnd(text, deepEnd(text, entries.get(entries.size() - 1).getValueNode()));
        return text.substring(0, after) + lineBreak(text) + indent + entry + text.substring(after);
    }

    /** Puts {@code written} where {@code start} to {@code end} was. */
    private static String splice(String text, int start, int end, String written) {
        // A key with nothing after its colon: the value needs a space in front.
        boolean bare = start == end && start > 0 && !Character.isWhitespace(text.charAt(start - 1));
        // A block of text ("|") ends with its line break, which must stay.
        boolean tookLineBreak = end > start && text.charAt(end - 1) == '\n';
        return text.substring(0, start) + (bare ? " " : "") + written + (tookLineBreak ? lineBreak(text) : "")
                + text.substring(end);
    }

    /** Removes an entry of a block written in one line ({@code { a: 1, b: 2 }}), with one of the commas next to it. */
    private static String removeFromLine(String text, int start, int end) {
        int after = skipSpaces(text, end);
        if (after < text.length() && text.charAt(after) == ',') {
            return text.substring(0, start) + text.substring(skipSpaces(text, after + 1));
        }
        int before = start;
        while (before > 0 && Character.isWhitespace(text.charAt(before - 1))) {
            before--;
        }
        if (before > 0 && text.charAt(before - 1) == ',') {
            return text.substring(0, before - 1) + text.substring(end);
        }
        return text.substring(0, start) + text.substring(end);
    }

    /** Removes the lines of an entry of a block written one key per line. */
    private static String removeLines(String text, int start, int end, Path path) {
        int lineStart = text.lastIndexOf('\n', start - 1) + 1;
        if (!text.substring(lineStart, start).isBlank()) {
            throw new CannotEditException("'%s' opens an entry of a list; take it out by hand".formatted(path));
        }
        int lineEnd = lineEnd(text, end);
        int next = text.indexOf('\n', lineEnd);
        return text.substring(0, lineStart) + (next < 0 ? "" : text.substring(next + 1));
    }

    // ---------------------------------------------------------------- positions

    /** A mark counts Unicode characters; a Java string counts UTF-16 units, two for an emoji. */
    private static int offset(String text, Mark mark) {
        return text.offsetByCodePoints(0, mark.getIndex());
    }

    /**
     * Where a node's text really ends. A list or block written over several lines reports its
     * end at whatever comes next in the file, past blank lines and comments, so its end is
     * taken from its last value instead.
     */
    private static int deepEnd(String text, Node node) {
        if (node instanceof CollectionNode<?> collection && !isFlow(collection)) {
            Node last = lastChild(collection);
            if (last != null) {
                return deepEnd(text, last);
            }
        }
        return offset(text, node.getEndMark());
    }

    private static Node lastChild(CollectionNode<?> collection) {
        if (collection instanceof MappingNode block) {
            List<NodeTuple> entries = block.getValue();
            return entries.isEmpty() ? null : entries.get(entries.size() - 1).getValueNode();
        }
        List<Node> items = ((SequenceNode) collection).getValue();
        return items.isEmpty() ? null : items.get(items.size() - 1);
    }

    private static boolean isFlow(CollectionNode<?> collection) {
        return collection.getFlowStyle() == DumperOptions.FlowStyle.FLOW;
    }

    /** True for a key with nothing after its colon. */
    private static boolean isEmpty(String text, Node node) {
        return node instanceof ScalarNode && offset(text, node.getStartMark()) == offset(text, node.getEndMark());
    }

    /** The end of the line that {@code position} closes or sits in, before its line break. */
    private static int lineEnd(String text, int position) {
        // A block of text ("|") ends at the start of the next line: step back onto its own last line.
        int from = position > 0 && text.charAt(position - 1) == '\n' ? position - 1 : position;
        int end = text.indexOf('\n', from);
        if (end < 0) {
            return text.length();
        }
        return end > 0 && text.charAt(end - 1) == '\r' ? end - 1 : end;
    }

    private static int skipSpaces(String text, int from) {
        int at = from;
        while (at < text.length() && (text.charAt(at) == ' ' || text.charAt(at) == '\t')) {
            at++;
        }
        return at;
    }

    private static String lineBreak(String text) {
        return text.contains("\r\n") ? "\r\n" : "\n";
    }

    // ---------------------------------------------------------------- writing values

    /** A value as YAML in one line: {@code Claude Max}, {@code 'yes'}, {@code [a, b]}, {@code {floor: 10}}. */
    private static String inOneLine(Object value) {
        Object tidy = tidy(value);
        if (tidy instanceof List || tidy instanceof Map) {
            return dump(tidy);
        }
        // A single value is written as a list of one, then the brackets are taken off: that way
        // SnakeYAML decides about quotes, with the stricter rules that hold inside brackets.
        String list = dump(List.of(tidy));
        return list.substring(1, list.length() - 1);
    }

    private static String onePerLine(List<?> items, int indent, String lineBreak) {
        List<String> lines = new ArrayList<>();
        for (Object item : items) {
            lines.add("- " + inOneLine(item));
        }
        return String.join(lineBreak + " ".repeat(indent), lines);
    }

    private static String dump(Object value) {
        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.FLOW);
        options.setSplitLines(false);
        return new Yaml(options).dump(value).strip();
    }

    /** Whole numbers lose their ".0" (20, not 20.0); everything else is checked to be a value this class writes. */
    private static Object tidy(Object value) {
        if (value instanceof String || value instanceof Boolean || value instanceof Integer || value instanceof Long) {
            return value;
        }
        if (value instanceof Number number) {
            BigDecimal exact = new BigDecimal(number.toString());
            return exact.stripTrailingZeros().scale() <= 0 ? (Object) exact.longValueExact() : (Object) exact.doubleValue();
        }
        if (value instanceof List<?> list) {
            return list.stream().map(YamlText::tidy).toList();
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((key, item) -> copy.put(String.valueOf(key), tidy(item)));
            return copy;
        }
        throw new IllegalArgumentException("Cannot write a " + (value == null ? "null" : value.getClass().getSimpleName())
                + " into a YAML file");
    }
}
