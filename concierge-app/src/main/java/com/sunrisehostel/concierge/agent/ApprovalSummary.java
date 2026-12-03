package com.sunrisehostel.concierge.agent;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Map;

import tools.jackson.databind.ObjectMapper;

public final class ApprovalSummary {

    private static final DateTimeFormatter REQUESTED_TIME_FORMAT =
            DateTimeFormatter.ofPattern("EEE d MMM yyyy 'at' h:mm a", Locale.ENGLISH);

    private ApprovalSummary() {
    }

    public static String describe(String toolName, String argumentsJson, ObjectMapper objectMapper) {
        String fallback = "Run " + toolName + " with " + argumentsJson;
        if (!ToolNames.BOOKING_REQUEST_CHECKOUT.equals(toolName)
                && !ToolNames.BOOKING_REQUEST_CHECKIN.equals(toolName)) {
            return fallback;
        }

        try {
            Object parsed = objectMapper.readValue(argumentsJson, Object.class);
            if (!(parsed instanceof Map<?, ?> arguments)) {
                return fallback;
            }
            Object requestedTime = arguments.get("requested_time");
            if (!(requestedTime instanceof String value)) {
                return fallback;
            }

            String action = ToolNames.BOOKING_REQUEST_CHECKOUT.equals(toolName) ? "Check out" : "Check in";
            return action + " on " + LocalDateTime.parse(value).format(REQUESTED_TIME_FORMAT);
        } catch (RuntimeException exception) {
            return fallback;
        }
    }
}
