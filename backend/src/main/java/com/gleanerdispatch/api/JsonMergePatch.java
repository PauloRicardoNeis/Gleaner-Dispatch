package com.gleanerdispatch.api;

import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * JSON Merge Patch (RFC 7396), the body of PATCH /api/tasks/{id}: a JSON object holding only the
 * fields to change. A field set to {@code null} is removed, a nested object is merged the same
 * way, anything else replaces what was there. So {@code {"rank": 5}} changes the rank alone, and
 * {@code {"deadline": null}} takes the deadline away.
 */
final class JsonMergePatch {

    private JsonMergePatch() {
    }

    /** The target with the patch applied. Neither argument is changed. */
    static JsonNode apply(JsonNode target, JsonNode patch) {
        if (!patch.isObject()) {
            return patch.deepCopy();
        }
        ObjectNode result = target != null && target.isObject()
                ? (ObjectNode) target.deepCopy()
                : JsonNodeFactory.instance.objectNode();
        for (Map.Entry<String, JsonNode> field : patch.properties()) {
            if (field.getValue().isNull()) {
                result.remove(field.getKey());
            } else {
                result.set(field.getKey(), apply(result.get(field.getKey()), field.getValue()));
            }
        }
        return result;
    }
}
