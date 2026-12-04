package com.rsmaxwell.diaries.web.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.apache.commons.cli.CommandLine;
import org.apache.commons.cli.DefaultParser;
import org.apache.commons.cli.HelpFormatter;
import org.apache.commons.cli.Option;
import org.apache.commons.cli.Options;
import org.apache.commons.cli.ParseException;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

public final class ConfigLoader {
    public static final String MQTT_USERNAME = "DIARIES_READER_MQTT_USERNAME";
    public static final String MQTT_PASSWORD = "DIARIES_READER_MQTT_PASSWORD";

    private final ObjectMapper objectMapper = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true);

    public LoadedConfiguration load(String[] args) throws IOException, ParseException {
        return load(args, System.getenv());
    }

    public LoadedConfiguration load(String[] args, Map<String, String> environment)
            throws IOException, ParseException {
        Options options = options();
        CommandLine commandLine = new DefaultParser().parse(options, args);
        if (commandLine.hasOption("help")) {
            new HelpFormatter().printHelp("diaries-reader", options);
            throw new IllegalArgumentException("help requested");
        }
        String configPath = commandLine.getOptionValue("config");
        if (configPath == null || configPath.isBlank()) {
            throw new IllegalArgumentException("--config is required");
        }
        return load(Path.of(configPath), environment);
    }

    public LoadedConfiguration load(Path path, Map<String, String> environment) throws IOException {
        if (!Files.isRegularFile(path)) {
            throw new IllegalArgumentException("configuration file does not exist: " + path);
        }
        JsonNode root;
        try {
            root = objectMapper.reader()
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
                    .readTree(java.nio.file.Files.readAllBytes(path));
        } catch (JsonProcessingException exception) {
            // Parser messages may contain excerpts of the original secret-bearing JSON.
            throw new IOException("Invalid Reader configuration JSON (details suppressed)");
        }
        if (root == null || !root.isObject()) {
            throw new IllegalArgumentException("Reader configuration must be a JSON object");
        }
        String fileUsername = null;
        String filePassword = null;
        if (root.get("mqtt") instanceof ObjectNode mqtt) {
            fileUsername = removeCredential(mqtt, "username");
            filePassword = removeCredential(mqtt, "password");
        }
        JsonNode content = root.get("content");
        if (content instanceof ObjectNode contentObject && !contentObject.has("filesPath")) {
            contentObject.put("filesPath", AppConfig.ContentConfig.DEFAULT_FILES_PATH);
        }
        AppConfig config = objectMapper.treeToValue(root, AppConfig.class);
        MqttCredentials credentials;
        if (environment.containsKey(MQTT_USERNAME) || environment.containsKey(MQTT_PASSWORD)) {
            String username = environment.get(MQTT_USERNAME);
            String password = environment.get(MQTT_PASSWORD);
            if (!present(username) || !present(password)) {
                throw new IllegalArgumentException("Both " + MQTT_USERNAME + " and "
                        + MQTT_PASSWORD + " must be nonblank when either is supplied");
            }
            credentials = new MqttCredentials(username, password);
        } else {
            if (!present(fileUsername) || !present(filePassword)) {
                throw new IllegalArgumentException("Supply both mqtt.username and mqtt.password in the external JSON, or both "
                        + MQTT_USERNAME + " and " + MQTT_PASSWORD);
            }
            credentials = new MqttCredentials(fileUsername, filePassword);
        }
        return new LoadedConfiguration(config, credentials);
    }

    /** Only fixed diagnostic text is returned; never echo input keys, values or exception text. */
    public static String safeJsonDiagnostic(JsonProcessingException exception) {
        if (exception instanceof com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException unknown) {
            Class<?> type = unknown.getReferringClass();
            if (type == AppConfig.ProjectionConfig.class
                    && "initialReplayQuietPeriodMillis".equals(unknown.getPropertyName())) {
                return "Obsolete projection.initialReplayQuietPeriodMillis; remove this property (manifest-based readiness)";
            }
            String section = type == AppConfig.HttpConfig.class ? "http"
                    : type == AppConfig.MqttConfig.class ? "mqtt"
                    : type == AppConfig.ProjectionConfig.class ? "projection"
                    : type == AppConfig.ContentConfig.class ? "content"
                    : type == AppConfig.SiteConfig.class ? "site" : "top-level configuration";
            return "Unrecognised property in " + section + "; compare with diaries-reader.example.json";
        }
        if (exception instanceof com.fasterxml.jackson.databind.exc.ValueInstantiationException) {
            return "Invalid configuration value; check required settings and permitted ranges in diaries-reader.example.json";
        }
        if (exception instanceof com.fasterxml.jackson.databind.exc.MismatchedInputException) {
            return "Incorrect configuration value type or structure; compare with diaries-reader.example.json";
        }
        return "Invalid configuration or JSON data (details suppressed)";
    }

    private static String removeCredential(ObjectNode mqtt, String field) {
        JsonNode value = mqtt.remove(field);
        if (value == null) {
            return null;
        }
        if (!value.isTextual()) {
            throw new IllegalArgumentException("mqtt." + field + " must be a JSON string");
        }
        return value.textValue();
    }

    private static boolean present(String value) {
        return value != null && !value.isBlank();
    }

    private static Options options() {
        Options options = new Options();
        options.addOption(Option.builder("c")
                .longOpt("config")
                .hasArg()
                .argName("file")
                .desc("Path to diaries-reader JSON configuration")
                .build());
        options.addOption(Option.builder("h")
                .longOpt("help")
                .desc("Show command help")
                .build());
        return options;
    }
}
