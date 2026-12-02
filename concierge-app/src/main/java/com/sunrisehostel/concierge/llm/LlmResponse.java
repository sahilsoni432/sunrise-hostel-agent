package com.sunrisehostel.concierge.llm;

import java.util.List;

public record LlmResponse(String content, List<ToolCall> toolCalls, String finishReason, Usage usage) {
}
