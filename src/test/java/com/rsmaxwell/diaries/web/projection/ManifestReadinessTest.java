package com.rsmaxwell.diaries.web.projection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static com.rsmaxwell.diaries.web.projection.ManifestTestData.counts;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import com.rsmaxwell.diaries.web.model.ImageItem;
import com.rsmaxwell.diaries.web.mqtt.EntityType;

class ManifestReadinessTest {
    private static ProjectionEvent image(long id) {
        return new ProjectionEvent.UpsertImage(new ImageItem(id, 0, "maps/image-" + id + ".png",
                "image/png", "image-" + id + ".png", 1600, 900, "ab".repeat(32), "Caption", "Image"));
    }
    @Test void waitsForManifestAndAcknowledgements() {
        try (var service = new ProjectionService(Duration.ofSeconds(5))) {
            service.beginReplay(false).join();
            service.accept(image(60)).join();
            assertThat(service.status().ready()).isFalse();
            service.acceptManifest(counts(0, 0, 0, 0, 1)).join();
            assertThat(service.status().ready()).isFalse();
            service.subscriptionsAcknowledged().join();
            assertThat(service.status().ready()).isTrue();
        }
    }
    @Test void increasingManifestPreservesMembershipAndDuplicatesDoNotCompleteReplay() {
        try (var service = new ProjectionService(Duration.ofSeconds(5))) {
            service.beginReplay(false).join();
            service.acceptManifest(counts(0, 0, 0, 0, 2)).join();
            service.subscriptionsAcknowledged().join();
            service.accept(image(60)).join();
            service.acceptManifest(counts(0, 0, 0, 0, 3)).join();
            service.accept(image(61)).join();
            service.accept(image(61)).join();
            assertThat(service.status().ready()).isFalse();
            service.accept(image(62)).join();
            assertThat(service.status().ready()).isTrue();
            assertThat(service.snapshot().imageCount()).isEqualTo(3);
        }
    }
    @Test void decreasingManifestAndTombstoneReconcileCounts() {
        try (var service = new ProjectionService(Duration.ofSeconds(5))) {
            service.beginReplay(false).join();
            service.acceptManifest(counts(0, 0, 0, 0, 3)).join();
            service.subscriptionsAcknowledged().join();
            service.accept(image(60)).join();
            service.accept(image(61)).join();
            service.accept(new ProjectionEvent.Tombstone(EntityType.IMAGE, 61)).join();
            assertThat(service.status().ready()).isFalse();
            service.acceptManifest(counts(0, 0, 0, 0, 1)).join();
            assertThat(service.status().ready()).isTrue();
            assertThat(service.snapshot().imageById(61)).isEmpty();
        }
    }
    @Test void invalidationAndRejectedTopicsAreHandledBeforeReadiness() {
        try (var service = new ProjectionService(Duration.ofSeconds(5))) {
            service.beginReplay(false).join();
            service.acceptManifest(counts(0, 0, 0, 0, 2)).join();
            service.subscriptionsAcknowledged().join();
            service.accept(image(60)).join();
            service.acceptManifest(null).join();
            service.recordInvalidPublication("diaries/images/not-an-id", false, null).join();
            assertThat(service.status().ready()).isFalse();
            service.acceptManifest(counts(0, 0, 0, 0, 2)).join();
            assertThat(service.status().ready()).isTrue();
            assertThat(service.status().invalidMessageCount()).isEqualTo(1);
            assertThat(service.snapshot().imageCount()).isEqualTo(1);
        }
    }
    /** 0094-DEF (replaces the 0064 test that kept a timed-out replay failed for ever). */
    @Test void timeoutKeepsLateDataOutOfActiveSnapshotUntilTheManifestMatches() {
        try (var service = new ProjectionService(Duration.ofMillis(200))) {
            service.beginReplay(false).join();
            service.subscriptionsAcknowledged().join();
            await().atMost(Duration.ofSeconds(3)).until(() ->
                    service.snapshot().sourceConnectionState() == SourceConnectionState.FAILED);
            assertThat(service.status().reason()).contains("timed out; still waiting");
            service.acceptManifest(counts(0, 0, 0, 0, 1)).join();
            assertThat(service.status().ready()).isFalse();
            assertThat(service.snapshot().sourceConnectionState()).isEqualTo(SourceConnectionState.FAILED);
            assertThat(service.snapshot().imageCount()).isZero();
            service.accept(image(60)).join();
            assertThat(service.status().ready()).isTrue();
            assertThat(service.snapshot().sourceConnectionState()).isEqualTo(SourceConnectionState.READY);
            assertThat(service.snapshot().imageCount()).isEqualTo(1);
        }
    }
    /** 0094-DEF: the Responder is down longer than the timeout, then republishes its manifest. */
    @Test void recoversWhenTheManifestReturnsAfterAnInvalidationTimedOut() {
        try (var service = new ProjectionService(Duration.ofMillis(200))) {
            service.beginReplay(false).join();
            service.subscriptionsAcknowledged().join();
            service.accept(image(60)).join();
            service.acceptManifest(counts(0, 0, 0, 0, 1)).join();
            assertThat(service.status().ready()).isTrue();
            long generation = service.snapshot().generation();
            service.acceptManifest(null).join();
            assertThat(service.status().ready()).isFalse();
            await().atMost(Duration.ofSeconds(3)).until(() ->
                    service.snapshot().sourceConnectionState() == SourceConnectionState.FAILED);
            assertThat(service.snapshot().imageCount()).isEqualTo(1);
            service.acceptManifest(counts(0, 0, 0, 0, 1)).join();
            assertThat(service.status().ready()).isTrue();
            assertThat(service.status().reason()).isEqualTo("ready");
            assertThat(service.snapshot().generation()).isGreaterThan(generation);
            assertThat(service.snapshot().imageCount()).isEqualTo(1);
        }
    }
}
