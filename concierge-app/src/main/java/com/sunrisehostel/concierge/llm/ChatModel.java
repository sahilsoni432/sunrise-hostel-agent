package com.sunrisehostel.concierge.llm;

import java.util.List;

public interface ChatModel {

    LlmResponse complete(List<ChatMessage> messages, List<ToolDefinition> tools);
}
