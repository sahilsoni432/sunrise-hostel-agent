package com.sunrisehostel.concierge.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

class PropertiesBindingTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(PropertiesConfiguration.class);

    @Test
    void bindsDefaultConfiguration() {
        contextRunner
                .withPropertyValues(
                        "LLM_BASE_URL=https://test.example",
                        "LLM_MODEL=test-model",
                        "LLM_API_KEY=test-key")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(LlmProperties.class)).isEqualTo(new LlmProperties(
                            "https://test.example",
                            "test-model",
                            "test-key",
                            Duration.ofSeconds(60)));
                    assertThat(context.getBean(AppProperties.class).timeZone()).isEqualTo(ZoneId.of("Asia/Kolkata"));
                    assertThat(context.getBean(McpServerProperties.class)).isEqualTo(new McpServerProperties(
                            "hostel-mcp-server/target/hostel-mcp-server.jar",
                            "data/guests.json",
                            "2026-12-03"));
                    assertThat(context.getBean(AgentProperties.class)).isEqualTo(new AgentProperties(
                            6,
                            0.1,
                            800,
                            new AgentProperties.Approval(List.of(
                                    "booking_request_checkin",
                                    "booking_request_checkout")),
                            new AgentProperties.Memory(40),
                            1000,
                            new AgentProperties.Trace(true, "traces")));
                });
    }

    @Test
    void rejectsInvalidAppTimeZone() {
        contextRunner
                .withPropertyValues("app.time-zone=Not/AZone")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasStackTraceContaining("Not/AZone");
                });
    }

    @Test
    void bindsStepLimitProfile() {
        contextRunner
                .withPropertyValues(
                        "spring.profiles.active=steplimit",
                        "LLM_BASE_URL=https://test.example",
                        "LLM_MODEL=test-model",
                        "LLM_API_KEY=test-key")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(AgentProperties.class).maxSteps()).isEqualTo(1);
                });
    }

    @Test
    void rejectsMaxStepsBelowOne() {
        contextRunner
                .withPropertyValues("agent.max-steps=0")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasStackTraceContaining("BindValidationException");
                });
    }

    @Test
    void rejectsBlankLlmBaseUrl() {
        contextRunner
                .withPropertyValues(
                        "llm.base-url= ",
                        "llm.model=test-model",
                        "llm.api-key=test-key")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure())
                            .hasStackTraceContaining("BindValidationException")
                            .hasStackTraceContaining("baseUrl");
                });
    }

    @Test
    void defaultsApprovalAndCopiesRequiredTools() {
        AgentProperties noApproval =
                new AgentProperties(1, 0.1, 800, null, null, 1000, null);
        assertThat(noApproval.memory().maxMessages()).isEqualTo(40);
        assertThat(noApproval.approval().requiredTools()).isEmpty();
        assertThat(noApproval.requiresApproval("booking_request_checkout")).isFalse();

        List<String> mutableRequiredTools = new ArrayList<>(List.of("booking_request_checkout"));
        AgentProperties.Approval approval = new AgentProperties.Approval(mutableRequiredTools);
        mutableRequiredTools.add("booking_request_checkin");
        AgentProperties properties =
                new AgentProperties(1, 0.1, 800, approval, new AgentProperties.Memory(40), 1000, null);

        assertThat(properties.approval().requiredTools()).containsExactly("booking_request_checkout");
        assertThat(properties.requiresApproval("booking_request_checkout")).isTrue();
        assertThatThrownBy(() -> properties.approval().requiredTools().add("booking_request_checkin"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void rejectsInvalidTokenAndTemperatureValues() {
        contextRunner.withPropertyValues("agent.max-tokens=0").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("BindValidationException");
        });
        contextRunner.withPropertyValues("agent.temperature=-0.1").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("BindValidationException");
        });
        contextRunner.withPropertyValues("agent.temperature=2.1").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("BindValidationException");
        });
        contextRunner.withPropertyValues("agent.memory.max-messages=3").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("BindValidationException");
        });
        contextRunner.withPropertyValues("agent.max-message-length=0").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).hasStackTraceContaining("BindValidationException");
        });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties({
        AgentProperties.class,
        AppProperties.class,
        LlmProperties.class,
        McpServerProperties.class
    })
    static class PropertiesConfiguration {
    }
}
