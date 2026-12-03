package com.rsmaxwell.diaries.web.mqtt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

import org.eclipse.paho.mqttv5.client.MqttAsyncClient;
import org.eclipse.paho.mqttv5.client.MqttConnectionOptions;
import org.eclipse.paho.mqttv5.client.persist.MemoryPersistence;
import org.eclipse.paho.mqttv5.common.MqttException;
import org.junit.jupiter.api.Test;
import com.rsmaxwell.diaries.web.projection.SourceConnectionState;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

import com.rsmaxwell.diaries.web.config.AppConfig.MqttConfig;
import com.rsmaxwell.diaries.web.config.MqttCredentials;
import com.rsmaxwell.diaries.web.projection.ProjectionService;

@Testcontainers(disabledWithoutDocker = true)
class ManifestLifecycleMqttIntegrationTest {
    private static final String PUBLISHER_PASSWORD = "publisher-secret";
    private static final String READER_PASSWORD = "reader-secret";

    @Container
    private static final GenericContainer<?> MOSQUITTO = new GenericContainer<>(
            DockerImageName.parse("eclipse-mosquitto:2.0.22"))
            .withExposedPorts(1883)
            .withCopyFileToContainer(
                    MountableFile.forClasspathResource("mosquitto/mosquitto.conf"),
                    "/tmp/mosquitto.conf")
            .withCopyFileToContainer(
                    MountableFile.forClasspathResource("mosquitto/acl"),
                    "/tmp/diaries-reader-acl")
            .withCommand(
                    "sh", "-c",
                    "mosquitto_passwd -b -c /tmp/diaries-reader-passwords publisher " + PUBLISHER_PASSWORD
                            + " && mosquitto_passwd -b /tmp/diaries-reader-passwords reader " + READER_PASSWORD
                            + " && chmod 644 /tmp/diaries-reader-passwords /tmp/diaries-reader-acl"
                            + " && mosquitto -c /tmp/mosquitto.conf &"
                            + " while true; do sleep 1; done");

    @Test
    void waitsForInitialManifestAndAccommodatesItsUpdateDuringReplay() throws Exception {
        MqttAsyncClient publisher = publisher();
        try {
            clear(publisher);
            retain(publisher, "diaries/images/60", catalogueImage(60));
            try (ProjectionService projection = new ProjectionService(Duration.ofSeconds(15));
                    MqttProjectionClient reader = reader(projection)) {
                reader.start();
                await().atMost(Duration.ofSeconds(5)).until(() -> projection.status().mqttConnected());
                await().during(Duration.ofMillis(400)).atMost(Duration.ofSeconds(3)).untilAsserted(() -> {
                    assertThat(projection.status().ready()).isFalse();
                    assertThat(projection.status().subscriptionsAcknowledged()).isFalse();
                    assertThat(projection.snapshot().imageCount()).isZero();
                });

                retain(publisher, "diaries/manifest", ManifestFixture.counts(0, 0, 0, 0, 2));
                await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
                    assertThat(projection.status().subscriptionsAcknowledged()).isTrue();
                    assertThat(projection.status().reason()).contains("IMAGE=2", "IMAGE=1");
                    assertThat(projection.status().ready()).isFalse();
                });
                // Update expectations before releasing the two outstanding publications.
                retain(publisher, "diaries/manifest", ManifestFixture.counts(0, 0, 0, 0, 3));
                await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
                    assertThat(projection.status().reason()).contains("IMAGE=3", "IMAGE=1");
                    assertThat(projection.status().ready()).isFalse();
                });
                retain(publisher, "diaries/images/61", catalogueImage(61));
                await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                        assertThat(projection.status().reason()).contains("IMAGE=3", "IMAGE=2"));
                assertThat(projection.status().ready()).isFalse();
                retain(publisher, "diaries/images/62", catalogueImage(62));
                await().atMost(Duration.ofSeconds(5)).until(() -> projection.status().ready());
                assertThat(projection.snapshot().imageCount()).isEqualTo(3);
                for (long id : new long[]{60, 61, 62}) {
                    assertThat(projection.snapshot().imageById(id)).isPresent();
                }
            }
        } finally {
            try { clear(publisher); } finally { close(publisher); }
        }
    }

    @Test
    void invalidatedManifestPreservesOldSnapshotUntilReplacementIsComplete() throws Exception {
        MqttAsyncClient publisher = publisher();
        try {
            clear(publisher);
            retain(publisher, "diaries/images/60", catalogueImage(60));
            retain(publisher, "diaries/manifest", ManifestFixture.counts(0, 0, 0, 0, 1));
            try (ProjectionService projection = new ProjectionService(Duration.ofSeconds(15));
                    MqttProjectionClient reader = reader(projection)) {
                reader.start();
                await().atMost(Duration.ofSeconds(5)).until(() -> projection.status().ready());
                assertThat(projection.snapshot().imageById(60)).isPresent();
                long initialEpoch = projection.status().replayEpoch();

                retain(publisher, "diaries/manifest", "");
                await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
                    assertThat(projection.status().ready()).isFalse();
                    assertThat(projection.snapshot().sourceConnectionState()).isEqualTo(SourceConnectionState.REPLAYING);
                    assertThat(projection.status().replayEpoch()).isGreaterThan(initialEpoch);
                });
                retain(publisher, "diaries/images/60", "");
                retain(publisher, "diaries/images/61", catalogueImage(61));
                retain(publisher, "diaries/images/62", catalogueImage(62));
                await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
                    assertThat(projection.status().reason()).contains("manifest unavailable", "IMAGE=2");
                    assertThat(projection.snapshot().imageById(60)).isPresent();
                    assertThat(projection.snapshot().imageById(61)).isEmpty();
                    assertThat(projection.status().ready()).isFalse();
                });
                retain(publisher, "diaries/manifest", ManifestFixture.counts(0, 0, 0, 0, 2));
                await().atMost(Duration.ofSeconds(5)).until(() -> projection.status().ready());
                assertThat(projection.snapshot().imageById(60)).isEmpty();
                assertThat(projection.snapshot().imageById(61)).isPresent();
                assertThat(projection.snapshot().imageById(62)).isPresent();
                assertThat(projection.snapshot().imageCount()).isEqualTo(2);
            }
        } finally {
            try { clear(publisher); } finally { close(publisher); }
        }
    }

    private static void clear(MqttAsyncClient publisher) throws Exception {
        retain(publisher, "diaries/manifest", "");
        for (int id : new int[]{60, 61, 62}) retain(publisher, "diaries/images/" + id, "");
    }

    private static MqttAsyncClient publisher() throws Exception {
        String uri = "tcp://" + MOSQUITTO.getHost() + ":" + MOSQUITTO.getMappedPort(1883);
        MqttAsyncClient client = new MqttAsyncClient(uri, "publisher-" + UUID.randomUUID(), new MemoryPersistence());
        MqttConnectionOptions options = new MqttConnectionOptions();
        options.setUserName("publisher");
        options.setPassword(PUBLISHER_PASSWORD.getBytes(StandardCharsets.UTF_8));
        options.setCleanStart(true);
        client.connect(options).waitForCompletion(5_000);
        return client;
    }

    private static MqttProjectionClient reader(ProjectionService projection) throws Exception {
        return new MqttProjectionClient(mqttConfig(MOSQUITTO.getHost(), MOSQUITTO.getMappedPort(1883)),
                new MqttCredentials("reader", READER_PASSWORD), projection);
    }

    private static String catalogueImage(int id) {
        return """
                {"id":%d,"version":0,"relativePath":"maps/image-%d.png","mimeType":"image/png",
                 "originalFilename":"image-%d.png","width":16,"height":12,"checksum":"%s",
                 "caption":"CATALOGUE_ONLY_TEXT","altText":""}
                """.formatted(id,id,id,"ab".repeat(32));
    }

    private static MqttConfig mqttConfig(String host, int port) {
        return new MqttConfig(host, port, "integration-reader", "diaries", 10, 3, 1, true);
    }

    private static void close(MqttAsyncClient client) {
        try {
            if (client.isConnected()) {
                client.disconnect().waitForCompletion(2_000);
            }
            client.close();
        } catch (MqttException ignored) {
            // The broker may already have disconnected a client denied by the ACL.
        }
    }

    private static void retain(MqttAsyncClient client, String topic, String payload) throws Exception {
        client.publish(topic, payload.getBytes(StandardCharsets.UTF_8), 1, true).waitForCompletion(5_000);
    }

}
