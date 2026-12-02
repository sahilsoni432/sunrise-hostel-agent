package com.sunrisehostel.concierge.llm;

public record Usage(int promptTokens, int completionTokens, int totalTokens) {
}
