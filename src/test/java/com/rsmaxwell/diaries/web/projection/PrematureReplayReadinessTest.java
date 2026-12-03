package com.rsmaxwell.diaries.web.projection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.rsmaxwell.diaries.web.model.ImageItem;

/** Models a retained message withheld upstream of the projection executor. */
class PrematureReplayReadinessTest {
    @Test
    void mustNotBecomeReadyWhileKnownRetainedImageIsStillUndelivered() {
        ImageItem retained = new ImageItem(60, 0, "maps/image-60.png", "image/png",
                "image-60.png", 1600, 900, "ab".repeat(32), "Caption", "Image 60");
        try (ProjectionService service = new ProjectionService(
                Duration.ofSeconds(5))) {
            service.beginReplay(false).join();
            service.acceptManifest(ManifestTestData.counts(0, 0, 0, 0, 1)).join();
            service.subscriptionsAcknowledged().join();

            // The fixture deliberately withholds the known retained image until
            // after the observation window. No MQTT broker or CPU load is needed.
            AtomicReference<ProjectionSnapshot> premature = new AtomicReference<>();
            await().pollInterval(Duration.ofMillis(10))
                    .during(Duration.ofMillis(300)).atMost(Duration.ofSeconds(2))
                    .until(() -> {
                        if (service.status().ready()) {
                            premature.compareAndSet(null, service.snapshot());
                        }
                        return true;
                    });
            service.accept(new ProjectionEvent.UpsertImage(retained)).join();

            assertThat(premature.get())
                    .as("READY was observed before delivery of known retained image 60")
                    .isNull();
            assertThat(service.status().ready()).isTrue();
            assertThat(service.snapshot().imageById(60)).contains(retained);
        }
    }
}
