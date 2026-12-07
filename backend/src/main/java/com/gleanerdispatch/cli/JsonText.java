package com.gleanerdispatch.cli;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import tools.jackson.databind.JsonNode;

/**
 * Prints any JSON answer as readable text without knowing its fields in advance: an object
 * becomes "Label: value" lines, a list of objects becomes a table with one column per field.
 * Used for single tasks and for the dispatch and run endpoints, whose shape may still change.
 */
final class JsonText {

    private static final int MAX_CELL = 100;

    private final Format format;

    JsonText(Format format) {
        this.format = format;
    }

    /** Any JSON value as lines of text, each starting with {@code indent}. */
    String describe(JsonNode node, String indent) {
        StringBuilder text = new StringBuilder();
        if (node == null || node.isNull()) {
            return "";
        }
        if (node.isObject()) {
            object(text, node, indent);
        } else if (node.isArray()) {
            array(text, node, indent, List.of());
        } else {
            text.append(indent).append(format.value(node, true)).append('\n');
        }
        return text.toString();
    }

    /**
     * A list of objects as a table. When at least two of the {@code preferred} fields are present
     * only those are shown, in that order, to keep the table narrow; otherwise every field is a column.
     * Columns that are empty in every row are left out, and so are columns that hold whole objects
     * or lists of objects, which do not fit a cell ({@code --json} shows those).
     */
    String table(JsonNode array, String indent, List<String> preferred) {
        StringBuilder text = new StringBuilder();
        array(text, array, indent, preferred);
        return text.toString();
    }

    /**
     * Finds the list in an answer that is either a bare list or an object wrapping one
     * (such as {@code {"runs": [...]}}). Null when there is none.
     */
    static JsonNode listIn(JsonNode node) {
        if (node == null) {
            return null;
        }
        if (node.isArray()) {
            return node;
        }
        if (node.isObject()) {
            JsonNode found = null;
            for (Map.Entry<String, JsonNode> field : node.properties()) {
                if (field.getValue().isArray()) {
                    if (found != null) {
                        return null;
                    }
                    found = field.getValue();
                }
            }
            return found;
        }
        return null;
    }

    private void object(StringBuilder text, JsonNode object, String indent) {
        int width = 0;
        for (Map.Entry<String, JsonNode> field : object.properties()) {
            if (isShortValue(field.getValue())) {
                width = Math.max(width, Format.label(field.getKey()).length() + 1);
            }
        }
        for (Map.Entry<String, JsonNode> field : object.properties()) {
            JsonNode value = field.getValue();
            String label = Format.label(field.getKey()) + ":";
            if (value.isNull()) {
                continue;
            }
            if (isShortValue(value)) {
                text.append(indent).append(label).append(" ".repeat(width - label.length() + 1))
                        .append(shortValue(value)).append('\n');
            } else if (value.isObject()) {
                text.append(indent).append(label).append('\n');
                object(text, value, indent + "  ");
            } else if (value.isArray()) {
                text.append(indent).append(label).append('\n');
                array(text, value, indent + "  ", List.of());
            } else {
                text.append(indent).append(label).append('\n');
                for (String line : value.asString().strip().split("\\R")) {
                    text.append(indent).append("  ").append(line).append('\n');
                }
            }
        }
    }

    /** True for values that fit after the label on the same line. */
    private static boolean isShortValue(JsonNode value) {
        if (value.isNull()) {
            return false;
        }
        if (value.isObject()) {
            return value.isEmpty();
        }
        if (value.isArray()) {
            for (JsonNode item : value) {
                if (item.isContainer()) {
                    return false;
                }
            }
            return true;
        }
        return !(value.isString() && value.asString().strip().contains("\n"));
    }

    private String shortValue(JsonNode value) {
        if (value.isObject()) {
            return "none";
        }
        if (value.isArray()) {
            if (value.isEmpty()) {
                return "none";
            }
            List<String> items = new ArrayList<>();
            for (JsonNode item : value) {
                items.add(String.valueOf(format.value(item, false)));
            }
            return String.join(", ", items);
        }
        return format.value(value, true).strip();
    }

    private void array(StringBuilder text, JsonNode array, String indent, List<String> preferred) {
        boolean allObjects = !array.isEmpty();
        for (JsonNode item : array) {
            allObjects &= item.isObject();
        }
        if (!allObjects) {
            for (JsonNode item : array) {
                if (item.isContainer()) {
                    text.append(indent).append(item).append('\n');
                } else if (!item.isNull()) {
                    text.append(indent).append(format.value(item, true)).append('\n');
                }
            }
            return;
        }
        Set<String> present = new LinkedHashSet<>();
        for (JsonNode item : array) {
            for (Map.Entry<String, JsonNode> field : item.properties()) {
                if (!field.getValue().isNull()) {
                    present.add(field.getKey());
                }
            }
        }
        // A cell is one line: a field that is a whole object or a list of objects in some row cannot be a column.
        present.removeIf(column -> {
            for (JsonNode item : array) {
                JsonNode value = item.get(column);
                if (value != null && value.isContainer() && !isShortValue(value)) {
                    return true;
                }
            }
            return false;
        });
        List<String> columns = preferred.stream().filter(present::contains).toList();
        if (columns.size() < 2) {
            columns = List.copyOf(present);
        }
        TextTable table = new TextTable(columns.stream().map(c -> Format.label(c).toUpperCase(java.util.Locale.ROOT)).toList());
        for (JsonNode item : array) {
            List<String> row = new ArrayList<>();
            for (String column : columns) {
                row.add(cell(item.get(column)));
            }
            table.row(row);
        }
        text.append(table.render(indent));
    }

    private String cell(JsonNode value) {
        if (value == null || value.isNull()) {
            return null;
        }
        String text = value.isContainer() ? shortValue(value) : format.value(value, false);
        text = text.strip().replaceAll("\\s+", " ");
        return text.length() > MAX_CELL ? text.substring(0, MAX_CELL - 3) + "..." : text;
    }
}
