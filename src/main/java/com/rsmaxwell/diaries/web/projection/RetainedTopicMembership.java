package com.rsmaxwell.diaries.web.projection;

import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import com.rsmaxwell.diaries.web.mqtt.EntityType;

/** Tracks topic names, not decoded objects. Owned by the projection executor. */
final class RetainedTopicMembership {
    private final String prefix;
    private final Map<EntityType, Set<String>> members = new EnumMap<>(EntityType.class);

    RetainedTopicMembership(String prefix) {
        this.prefix = prefix;
        for (EntityType type : EntityType.values()) {
            members.put(type, new HashSet<>());
        }
    }

    /** Matches MQTT single-level filters, including malformed object IDs. */
    boolean record(String topic, boolean tombstone) {
        if (topic == null) return false;
        String[] parts = topic.split("/", -1);
        if (parts.length != 3 || !prefix.equals(parts[0])) return false;
        for (EntityType type : EntityType.values()) {
            if (type.topicSegment().equals(parts[1])) {
                Set<String> topics = members.get(type);
                return tombstone ? topics.remove(topic) : topics.add(topic);
            }
        }
        return false;
    }

    Map<EntityType, Integer> counts() {
        Map<EntityType, Integer> result = new EnumMap<>(EntityType.class);
        members.forEach((type, topics) -> result.put(type, topics.size()));
        return Map.copyOf(result);
    }
}
