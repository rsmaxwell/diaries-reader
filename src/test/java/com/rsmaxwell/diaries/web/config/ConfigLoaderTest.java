package com.rsmaxwell.diaries.web.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;

class ConfigLoaderTest {
    private final Path example = Path.of("config", "diaries-reader.example.json");
    private final Map<String, String> credentials = Map.of(
            ConfigLoader.MQTT_USERNAME, "diaries-reader",
            ConfigLoader.MQTT_PASSWORD, "secret-value");

    @Test
    void loadsStrictFileAndResolvesCredentialsFromEnvironment() throws Exception {
        LoadedConfiguration loaded = new ConfigLoader().load(example, credentials);

        assertThat(loaded.config().mqtt().topicPrefix()).isEqualTo("diaries");
        assertThat(loaded.config().content().publicResponderBaseUrl()).isEqualTo("/diaries-responder");
        assertThat(loaded.config().content().filesPath()).isEqualTo("files");
        assertThat(loaded.credentials().username()).isEqualTo("diaries-reader");
        assertThat(loaded.credentials().toString())
                .contains("********")
                .doesNotContain("secret-value");
    }

    @Test
    void defaultsFilesPathForOlderConfigurationWhichOmitsIt() throws Exception {
        String json = Files.readString(example)
                .replace(",\n    \"filesPath\": \"files\"", "");
        Path legacy = writeTempConfiguration("diaries-reader-legacy", json);
        try {
            LoadedConfiguration loaded = new ConfigLoader().load(legacy, credentials);

            assertThat(loaded.config().content().filesPath())
                    .isEqualTo(AppConfig.ContentConfig.DEFAULT_FILES_PATH);
        } finally {
            Files.deleteIfExists(legacy);
        }
    }

    @Test
    void acceptsAndNormalizesCustomNestedFilesRouteWithoutChangingPublicBase() throws Exception {
        String json = Files.readString(example)
                .replace("\"filesPath\": \"files\"", "\"filesPath\": \"/archive files/catalogue/\"");
        Path custom = writeTempConfiguration("diaries-reader-custom-files", json);
        try {
            LoadedConfiguration loaded = new ConfigLoader().load(custom, credentials);

            assertThat(loaded.config().content().filesPath()).isEqualTo("archive files/catalogue");
            assertThat(loaded.config().content().responderBaseUrl()).isEqualTo("http://localhost:8081");
            assertThat(loaded.config().content().publicResponderBaseUrl()).isEqualTo("/diaries-responder");
        } finally {
            Files.deleteIfExists(custom);
        }
    }

    @Test
    void acceptsUnicodeAndPercentAsLiteralCharactersInNestedFilesRoute() throws Exception {
        String json = Files.readString(example)
                .replace("\"filesPath\": \"files\"",
                        "\"filesPath\": \"archive/été 100%/catalogue\"");
        Path custom = writeTempConfiguration("diaries-reader-unicode-files", json);
        try {
            LoadedConfiguration loaded = new ConfigLoader().load(custom, credentials);

            assertThat(loaded.config().content().filesPath())
                    .isEqualTo("archive/été 100%/catalogue");
            assertThat(loaded.config().content().responderBaseUrl())
                    .isEqualTo("http://localhost:8081");
            assertThat(loaded.config().content().publicResponderBaseUrl())
                    .isEqualTo("/diaries-responder");
        } finally {
            Files.deleteIfExists(custom);
        }
    }

    @Test
    void rejectsUnsafeFilesRoutes() throws Exception {
        for (String value : new String[] {
                "../files",
                "files/../other",
                "files//nested",
                "files\\nested",
                "http://files",
                "files?query",
                "files#fragment"
        }) {
            String json = Files.readString(example)
                    .replace("\"filesPath\": \"files\"",
                            "\"filesPath\": \"" + value.replace("\\", "\\\\") + "\"");
            Path invalid = writeTempConfiguration("diaries-reader-files-route", json);
            try {
                assertThatThrownBy(() -> new ConfigLoader().load(invalid, credentials))
                        .as("filesPath %s", value)
                        .isInstanceOf(com.fasterxml.jackson.databind.exc.ValueInstantiationException.class)
                        .hasRootCauseInstanceOf(IllegalArgumentException.class);
            } finally {
                Files.deleteIfExists(invalid);
            }
        }
    }

    @Test
    void rejectsUnsafeBrowserVisibleResponderBases() throws Exception {
        for (String value : new String[] {
                "//evil.example.test/diaries-responder",
                "ftp://content.example.test/diaries-responder",
                "javascript:alert(1)",
                "https://user@content.example.test/diaries-responder",
                "https://content.example.test/diaries-responder?next=/other",
                "https://content.example.test/diaries-responder#fragment",
                "relative/diaries-responder",
                "/diaries-responder/../other",
                "/diaries-responder/%2e%2e/other",
                "https://content.example.test/diaries-responder/%2Fother",
                "/diaries-responder//other"
        }) {
            String json = Files.readString(example)
                    .replace("\"publicResponderBaseUrl\": \"/diaries-responder\"",
                            "\"publicResponderBaseUrl\": \"" + value.replace("\\", "\\\\") + "\"");
            Path invalid = writeTempConfiguration("diaries-reader-public-base", json);
            try {
                assertThatThrownBy(() -> new ConfigLoader().load(invalid, credentials))
                        .as("publicResponderBaseUrl %s", value)
                        .isInstanceOf(com.fasterxml.jackson.databind.exc.ValueInstantiationException.class)
                        .hasRootCauseInstanceOf(IllegalArgumentException.class);
            } finally {
                Files.deleteIfExists(invalid);
            }
        }
    }

    @Test
    void rejectsMissingCredentialAndUnknownConfigurationFields() throws Exception {
        assertThatThrownBy(() -> new ConfigLoader().load(example, Map.of()))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(ConfigLoader.MQTT_USERNAME);

        Path invalid = Files.createTempFile("diaries-reader-invalid", ".json");
        try {
            Files.writeString(invalid,
                    Files.readString(example).replace(
                            "\"site\": {", "\"unknownSection\": {}, \"site\": {"));
            assertThatThrownBy(() -> new ConfigLoader().load(
                    invalid,
                    Map.of(
                            ConfigLoader.MQTT_USERNAME, "reader",
                            ConfigLoader.MQTT_PASSWORD, "secret")))
                    .isInstanceOf(com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException.class);
        } finally {
            Files.deleteIfExists(invalid);
        }
    }

    @Test
    void replayTimeoutMustBePositive() {
        assertThatThrownBy(() -> new AppConfig.ProjectionConfig(0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AppConfig.ProjectionConfig(-1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(new AppConfig.ProjectionConfig(1).initialReplayTimeoutSeconds()).isEqualTo(1);
    }

    @Test
    void rejectsRemovedQuietPeriodProperty() throws Exception {
        String json = Files.readString(example).replace("\"projection\": {",
                "\"projection\": {\n    \"initialReplayQuietPeriodMillis\": 1500,");
        Path legacy = writeTempConfiguration("diaries-reader-obsolete-quiet-period", json);
        try {
            assertThatThrownBy(() -> new ConfigLoader().load(legacy, credentials))
                    .isInstanceOf(com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException.class);
        } finally {
            Files.deleteIfExists(legacy);
        }
    }

    @Test
    void resolvesFilePairWithoutChangingGeneralConfiguration() throws Exception {
        LoadedConfiguration loaded = loadWithFileCredentials(
                "\"username\": \"file-user\", \"password\": \"  file-secret  \"", Map.of());
        assertThat(loaded.credentials().username()).isEqualTo("file-user");
        assertThat(loaded.credentials().password()).isEqualTo("  file-secret  ");
        assertThat(loaded.config().mqtt().host()).isEqualTo("localhost");
        assertThat(loaded.toString()).doesNotContain("file-user", "file-secret");
    }

    @Test
    void completeEnvironmentPairOverridesFilePair() throws Exception {
        LoadedConfiguration loaded = loadWithFileCredentials(
                "\"username\": \"file-user\", \"password\": \"file-secret\"", credentials);
        assertThat(loaded.credentials().username()).isEqualTo("diaries-reader");
        assertThat(loaded.credentials().password()).isEqualTo("secret-value");
        assertThat(loaded.toString()).doesNotContain("file-secret", "secret-value");
    }

    @Test
    void rejectsPartialOrBlankEnvironmentEvenWithCompleteFilePair() throws Exception {
        for (Map<String, String> env : java.util.List.of(
                Map.of(ConfigLoader.MQTT_USERNAME, "env-user"),
                Map.of(ConfigLoader.MQTT_PASSWORD, "env-secret"),
                Map.of(ConfigLoader.MQTT_USERNAME, "env-user", ConfigLoader.MQTT_PASSWORD, " "),
                Map.of(ConfigLoader.MQTT_USERNAME, "", ConfigLoader.MQTT_PASSWORD, "env-secret"))) {
            assertThatThrownBy(() -> loadWithFileCredentials(
                    "\"username\": \"file-user\", \"password\": \"file-secret\"", env))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining(ConfigLoader.MQTT_USERNAME)
                    .hasMessageNotContaining("env-secret")
                    .hasMessageNotContaining("file-secret");
        }
    }

    @Test
    void rejectsIncompleteOrBlankFilePair() throws Exception {
        for (String fields : new String[] {
                "\"username\": \"file-user\"", "\"password\": \"file-secret\"",
                "\"username\": \"file-user\", \"password\": \" \"",
                "\"username\": \"\", \"password\": \"file-secret\"" }) {
            assertThatThrownBy(() -> loadWithFileCredentials(fields, Map.of()))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("mqtt.username")
                    .hasMessageNotContaining("file-secret");
        }
    }

    @Test
    void rejectsNonStringCredentialFieldsWithoutDisclosure() throws Exception {
        for (String fields : new String[] {
                "\"username\": null", "\"password\": 123", "\"username\": true",
                "\"password\": {\"value\": \"file-secret\"}" }) {
            assertThatThrownBy(() -> loadWithFileCredentials(fields, credentials))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("must be a JSON string")
                    .hasMessageNotContaining("file-secret");
        }
    }

    @Test
    void malformedAndDuplicateCredentialJsonErrorsDoNotExposeValues() throws Exception {
        for (String fields : new String[] {
                "\"password\": \"file-secret\" invalid",
                "\"password\": \"file-secret\", \"password\": \"other-secret\"" }) {
            assertThatThrownBy(() -> loadWithFileCredentials(fields, credentials))
                    .isInstanceOf(java.io.IOException.class)
                    .hasMessageContaining("details suppressed")
                    .hasMessageNotContaining("file-secret")
                    .hasNoCause();
        }
    }

    @Test
    void unknownMqttPropertiesRemainRejected() throws Exception {
        assertThatThrownBy(() -> loadWithFileCredentials(
                "\"username\": \"file-user\", \"password\": \"file-secret\", \"unknown\": true", Map.of()))
                .isInstanceOf(com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException.class)
                .hasMessageNotContaining("file-secret");
    }

    @Test
    void safeDiagnosticIdentifiesObsoleteProjectionProperty() throws Exception {
        String json = Files.readString(example).replace("\"projection\": {",
                "\"projection\": { \"initialReplayQuietPeriodMillis\": 1500,");
        Path file = writeTempConfiguration("diaries-reader-diagnostic", json);
        try {
            assertThatThrownBy(() -> new ConfigLoader().load(file, credentials))
                    .isInstanceOfSatisfying(com.fasterxml.jackson.core.JsonProcessingException.class,
                            error -> assertThat(ConfigLoader.safeJsonDiagnostic(error))
                                    .contains("projection.initialReplayQuietPeriodMillis", "remove"));
        } finally {
            Files.deleteIfExists(file);
        }
    }

    @Test
    void safeDiagnosticNeverEchoesUnknownPropertyNamesOrValues() throws Exception {
        assertThatThrownBy(() -> loadWithFileCredentials(
                "\"username\": \"file-user\", \"password\": \"file-secret\", \"secret-key\": \"secret-value\"", Map.of()))
                .isInstanceOfSatisfying(com.fasterxml.jackson.core.JsonProcessingException.class,
                        error -> assertThat(ConfigLoader.safeJsonDiagnostic(error))
                                .contains("Unrecognised property in mqtt")
                                .doesNotContain("secret-key", "secret-value", "file-user", "file-secret"));
    }

    private LoadedConfiguration loadWithFileCredentials(String fields, Map<String, String> env) throws Exception {
        Path file = writeTempConfiguration("diaries-reader-credentials", Files.readString(example)
                .replace("\"mqtt\": {", "\"mqtt\": { " + fields + ","));
        try {
            return new ConfigLoader().load(file, env);
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private static Path writeTempConfiguration(String prefix, String json) throws Exception {
        Path path = Files.createTempFile(prefix, ".json");
        Files.writeString(path, json);
        return path;
    }
}
