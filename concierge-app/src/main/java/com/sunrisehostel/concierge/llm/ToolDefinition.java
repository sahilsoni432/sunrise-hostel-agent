package com.sunrisehostel.concierge.llm;

public record ToolDefinition(String name, String description, Object parametersSchema) {
}
