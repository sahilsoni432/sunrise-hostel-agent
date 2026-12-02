package com.sunrisehostel.concierge.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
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
                    assertThat(context.getBean(AgentProperties.class)).isEqualTo(new AgentProperties(
                            6,
                            0.1,
                            800,
                            new AgentProperties.Approval(List.of(
                                    "booking_request_checkin",
                                    "booking_request_checkout"))));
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

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties({AgentProperties.class, LlmProperties.class})
    static class PropertiesConfiguration {
    }
}
