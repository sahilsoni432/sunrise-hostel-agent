package com.sunrisehostel.concierge.llm;

public record ToolCall(String id, String name, String argumentsJson) {
}
