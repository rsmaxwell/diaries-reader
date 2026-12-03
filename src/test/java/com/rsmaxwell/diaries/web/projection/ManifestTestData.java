package com.rsmaxwell.diaries.web.projection;

import java.nio.charset.StandardCharsets;
import java.io.IOException;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import com.rsmaxwell.diaries.web.mqtt.EntityType;

/** Expected counts from the test fixture, independently of service state. */
public final class ManifestTestData {
    public static ProjectionManifest counts(int diaries, int pages, int fragments, int marquees, int images) {
        String json = """
                {"schemaVersion":1,"counts":{"diaries":%d,"pages":%d,"fragments":%d,"marquees":%d,"images":%d}}
                """.formatted(diaries, pages, fragments, marquees, images);
        try {
            return ProjectionManifest.decode(json.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    static ProjectionManifest fromEvents(List<ProjectionEvent> events) {
        var ids = new EnumMap<EntityType, Set<Long>>(EntityType.class);
        for (var type : EntityType.values()) ids.put(type, new HashSet<>());
        for (var event : events) {
            switch (event) {
                case ProjectionEvent.UpsertDiary e -> ids.get(EntityType.DIARY).add(e.value().id());
                case ProjectionEvent.UpsertPage e -> ids.get(EntityType.PAGE).add(e.value().id());
                case ProjectionEvent.UpsertFragment e -> ids.get(EntityType.FRAGMENT).add(e.value().id());
                case ProjectionEvent.UpsertMarquee e -> ids.get(EntityType.MARQUEE).add(e.value().id());
                case ProjectionEvent.UpsertImage e -> ids.get(EntityType.IMAGE).add(e.value().id());
                case ProjectionEvent.Tombstone e -> ids.get(e.type()).remove(e.id());
            }
        }
        return counts(ids.get(EntityType.DIARY).size(), ids.get(EntityType.PAGE).size(),
                ids.get(EntityType.FRAGMENT).size(), ids.get(EntityType.MARQUEE).size(),
                ids.get(EntityType.IMAGE).size());
    }
}
