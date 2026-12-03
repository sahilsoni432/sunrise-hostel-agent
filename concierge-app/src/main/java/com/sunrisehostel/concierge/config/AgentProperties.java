package com.sunrisehostel.concierge.config;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("agent")
public record AgentProperties(
        @Min(1) int maxSteps,
        @DecimalMin("0.0") @DecimalMax("2.0") double temperature,
        @Positive int maxTokens,
        @Valid Approval approval,
        @Valid Memory memory,
        @Positive int maxMessageLength,
        @Valid Trace trace) {

    public AgentProperties {
        approval = approval == null ? new Approval(null) : approval;
        memory = memory == null ? new Memory(40) : memory;
        trace = trace == null ? new Trace(true, "traces") : trace;
    }

    public boolean requiresApproval(String toolName) {
        return approval.requiredTools().contains(toolName);
    }

    public record Approval(List<String> requiredTools) {

        public Approval {
            requiredTools = requiredTools == null ? List.of() : List.copyOf(requiredTools);
        }
    }

    public record Memory(@Min(4) int maxMessages) {
    }

    public record Trace(boolean enabled, @NotBlank String dir) {
    }
}
