package com.sunrisehostel.concierge.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import org.junit.jupiter.api.Test;

class SystemPromptFactoryTest {

    @Test
    void buildsPromptWithCurrentHostelDateAndTime() {
        Clock clock = Clock.fixed(
                Instant.parse("2026-12-02T18:05:00Z"),
                ZoneId.of("Asia/Kolkata"));

        String prompt = new SystemPromptFactory(clock).build();

        assertThat(prompt)
                .contains("Wednesday 2 December 2026 (2026-12-02)")
                .contains("23:35")
                .contains("Asia/Kolkata")
                .doesNotContain("{{");
    }
}
