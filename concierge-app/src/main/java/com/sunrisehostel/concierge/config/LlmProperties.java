package com.sunrisehostel.concierge.config;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("llm")
public record LlmProperties(String baseUrl, String model, String apiKey, Duration timeout) {
}
