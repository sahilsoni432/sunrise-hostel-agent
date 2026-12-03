package com.sunrisehostel.concierge.agent;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class ApprovalSummaryTest {

    private static final ObjectMapper OBJECT_MAPPER = JsonMapper.builder().build();

    @Test
    void describesCheckoutTimeInPlainLanguage() {
        assertThat(ApprovalSummary.describe(
                ToolNames.BOOKING_REQUEST_CHECKOUT,
                "{\"requested_time\":\"2026-12-04T07:00:00\"}",
                OBJECT_MAPPER))
                .isEqualTo("Check out on Fri 4 Dec 2026 at 7:00 AM");
    }

    @Test
    void describesCheckinTimeInPlainLanguage() {
        assertThat(ApprovalSummary.describe(
                ToolNames.BOOKING_REQUEST_CHECKIN,
                "{\"requested_time\":\"2026-12-04T07:00:00\"}",
                OBJECT_MAPPER))
                .isEqualTo("Check in on Fri 4 Dec 2026 at 7:00 AM");
    }

    @Test
    void fallsBackForInvalidRequestedTime() {
        assertThat(ApprovalSummary.describe(
                ToolNames.BOOKING_REQUEST_CHECKOUT,
                "{\"requested_time\":\"tomorrow morning\"}",
                OBJECT_MAPPER))
                .isEqualTo("Run " + ToolNames.BOOKING_REQUEST_CHECKOUT
                        + " with {\"requested_time\":\"tomorrow morning\"}");
    }

    @Test
    void fallsBackForUnknownTool() {
        assertThat(ApprovalSummary.describe("other_tool", "{}", OBJECT_MAPPER))
                .isEqualTo("Run other_tool with {}");
    }
}
