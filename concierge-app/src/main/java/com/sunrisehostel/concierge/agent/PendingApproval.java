package com.sunrisehostel.concierge.agent;

public record PendingApproval(
        String toolCallId,
        String toolName,
        String argumentsJson,
        String approvalId,
        String summary) {
}
