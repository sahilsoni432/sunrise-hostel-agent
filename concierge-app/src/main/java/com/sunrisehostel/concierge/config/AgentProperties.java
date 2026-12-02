package com.sunrisehostel.concierge.config;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("agent")
public record AgentProperties(
        @Min(1) int maxSteps,
        double temperature,
        int maxTokens,
        @Valid Approval approval) {

    public record Approval(List<String> requiredTools) {
    }
}
