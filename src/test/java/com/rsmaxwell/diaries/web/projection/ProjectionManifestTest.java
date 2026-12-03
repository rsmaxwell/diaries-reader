package com.rsmaxwell.diaries.web.projection;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import com.rsmaxwell.diaries.web.mqtt.EntityType;

class ProjectionManifestTest {
    private static ProjectionManifest decode(String counts) throws Exception {
        return ProjectionManifest.decode(("{\"schemaVersion\":1,\"counts\":" + counts + "}")
                .getBytes(StandardCharsets.UTF_8));
    }

    private static ProjectionManifest images(int count) throws Exception {
        return decode("{\"diaries\":0,\"pages\":0,\"fragments\":0,\"marquees\":0,\"images\":" + count + "}");
    }

    @Test void zeroCountsAreDifferentFromInvalidation() throws Exception {
        assertEquals("diaries/manifest", ProjectionManifest.TOPIC);
        assertNull(ProjectionManifest.decode(new byte[0]));
        assertTrue(images(0).matches(new RetainedTopicMembership("diaries").counts()));
    }

    @Test void rejectsMissingNegativeFractionalAndOverflowCounts() {
        assertThrows(IllegalArgumentException.class, () -> decode("{}"));
        assertThrows(IllegalArgumentException.class, () -> images(-1));
        for (String invalid : new String[]{"1.5", "2147483648", "\"1\"", "null"}) {
            assertThrows(IllegalArgumentException.class, () -> decode(
                    "{\"diaries\":0,\"pages\":0,\"fragments\":0,\"marquees\":0,\"images\":" + invalid + "}"));
        }
    }

    @Test void rejectsUnsupportedVersionAndMalformedJson() {
        assertThrows(IllegalArgumentException.class, () -> ProjectionManifest.decode(
                "{\"schemaVersion\":2}".getBytes(StandardCharsets.UTF_8)));
        assertThrows(java.io.IOException.class, () -> ProjectionManifest.decode(
                "{".getBytes(StandardCharsets.UTF_8)));
    }

    @Test void countsDistinctTopicsIncludingMalformedIdsAndHandlesTombstones() throws Exception {
        var received = new RetainedTopicMembership("diaries");
        assertTrue(received.record("diaries/images/60", false));
        assertFalse(received.record("diaries/images/60", false));
        assertTrue(received.record("diaries/images/bad", false));
        assertTrue(received.record("diaries/images/", false));
        assertFalse(received.record("diaries/images/60/nested", false));
        assertFalse(received.record("diaries/manifest", false));
        assertFalse(received.record("other/images/60", false));
        assertEquals(3, received.counts().get(EntityType.IMAGE));
        assertTrue(images(3).matches(received.counts()));
        assertTrue(received.record("diaries/images/bad", true));
        assertFalse(received.record("diaries/images/bad", true));
        assertTrue(images(2).matches(received.counts()));
    }

    @Test void updatedManifestDoesNotRequireDiscardingReceivedTopics() throws Exception {
        var received = new RetainedTopicMembership("diaries");
        received.record("diaries/images/60", false);
        assertFalse(images(2).matches(received.counts()));
        assertFalse(images(3).matches(received.counts()));
        received.record("diaries/images/61", false);
        received.record("diaries/images/62", false);
        assertTrue(images(3).matches(received.counts()));
        assertFalse(images(2).matches(received.counts()));
        received.record("diaries/images/62", true);
        assertTrue(images(2).matches(received.counts()));
    }

    @Test void requiresMatchingCountsForEveryFamilyNotJustTotal() throws Exception {
        var received = new RetainedTopicMembership("diaries");
        received.record("diaries/pages/60", false);
        assertFalse(images(1).matches(received.counts()));
    }
}
