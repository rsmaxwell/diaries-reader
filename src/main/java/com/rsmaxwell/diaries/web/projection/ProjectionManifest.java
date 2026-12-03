package com.rsmaxwell.diaries.web.projection;

import java.io.IOException;
import java.util.EnumMap;
import java.util.Map;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rsmaxwell.diaries.web.mqtt.EntityType;

/** Immutable expected membership of the five canonical retained topic families. */
public final class ProjectionManifest {
    public static final String TOPIC = "diaries/manifest";
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);
    private final Map<EntityType, Integer> counts;

    private ProjectionManifest(Map<EntityType, Integer> counts) {
        this.counts = Map.copyOf(counts);
    }

    /** An empty payload invalidates the manifest; it is not a zero-count manifest. */
    public static ProjectionManifest decode(byte[] payload) throws IOException {
        if (payload == null || payload.length == 0) {
            return null;
        }
        JsonNode root = JSON.readTree(payload);
        if (root == null || !root.isObject()) {
            throw new IllegalArgumentException("manifest must be a JSON object");
        }
        JsonNode version = root.path("schemaVersion");
        if (!version.isIntegralNumber() || !version.canConvertToInt() || version.intValue() != 1) {
            throw new IllegalArgumentException("unsupported manifest schemaVersion");
        }
        JsonNode values = root.path("counts");
        if (!values.isObject() || values.size() != EntityType.values().length) {
            throw new IllegalArgumentException("manifest must contain exactly five canonical counts");
        }
        Map<EntityType, Integer> result = new EnumMap<>(EntityType.class);
        for (EntityType type : EntityType.values()) {
            JsonNode value = values.path(type.topicSegment());
            if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 0) {
                throw new IllegalArgumentException("invalid manifest count for " + type.topicSegment());
            }
            result.put(type, value.intValue());
        }
        return new ProjectionManifest(result);
    }

    public Map<EntityType, Integer> counts() {
        return counts;
    }

    public boolean matches(Map<EntityType, Integer> received) {
        return counts.equals(received);
    }
}
