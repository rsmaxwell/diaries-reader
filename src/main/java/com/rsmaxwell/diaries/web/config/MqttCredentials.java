package com.rsmaxwell.diaries.web.config;

public record MqttCredentials(String username, String password) {
    public MqttCredentials {
        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException("MQTT username is required");
        }
        if (password == null || password.isBlank()) {
            throw new IllegalArgumentException("MQTT password is required");
        }
    }

    @Override
    public String toString() {
        return "MqttCredentials[username=********, password=********]";
    }
}
