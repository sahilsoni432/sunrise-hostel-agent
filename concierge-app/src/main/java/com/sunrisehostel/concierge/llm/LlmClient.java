package com.sunrisehostel.concierge.llm;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.sunrisehostel.concierge.config.AgentProperties;
import com.sunrisehostel.concierge.config.LlmProperties;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
public class LlmClient implements ChatModel {

    private static final int MAX_RETRIES = 2;
    private static final Duration MAX_RETRY_WAIT = Duration.ofSeconds(10);
    private static final Duration INITIAL_BACKOFF = Duration.ofMillis(250);

    private final LlmProperties properties;
    private final AgentProperties agentProperties;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final URI endpoint;

    public LlmClient(LlmProperties properties, AgentProperties agentProperties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.agentProperties = agentProperties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.timeout())
                .build();
        this.endpoint = URI.create(properties.baseUrl().replaceAll("/+$", "") + "/chat/completions");
    }

    @Override
    public LlmResponse complete(List<ChatMessage> messages, List<ToolDefinition> tools) {
        if (properties.apiKey() == null || properties.apiKey().isBlank()) {
            throw new LlmException(0, "LLM_API_KEY is not set");
        }
        String requestBody = serializeRequest(messages, tools);

        for (int attempt = 0; ; attempt++) {
            HttpResponse<String> response;
            try {
                HttpRequest request = HttpRequest.newBuilder(endpoint)
                        .timeout(properties.timeout())
                        .header("Authorization", "Bearer " + properties.apiKey())
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(requestBody))
                        .build();
                response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            } catch (IOException exception) {
                throw new LlmException(0, "Unable to reach LLM endpoint");
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new LlmException(0, "LLM request interrupted");
            }

            int status = response.statusCode();
            if (status >= 200 && status < 300) {
                return parseResponse(status, response.body());
            }

            if (isRetryable(status, response.body()) && attempt < MAX_RETRIES) {
                Duration delay = retryDelay(response, attempt);
                if (delay.compareTo(MAX_RETRY_WAIT) > 0) {
                    throw new LlmException(429, "Rate limited, please try again later");
                }
                sleep(delay);
                continue;
            }
            throw new LlmException(status, reasonFor(status, response.body()));
        }
    }

    private String serializeRequest(List<ChatMessage> messages, List<ToolDefinition> tools) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("model", properties.model());
        request.put("messages", messages.stream().map(this::serializeMessage).toList());
        if (!tools.isEmpty()) {
            request.put("tools", tools.stream().map(this::serializeTool).toList());
            request.put("tool_choice", "auto");
        }
        request.put("temperature", agentProperties.temperature());
        request.put("max_tokens", agentProperties.maxTokens());
        try {
            return objectMapper.writeValueAsString(request);
        } catch (RuntimeException exception) {
            throw new LlmException(0, "Unable to encode LLM request");
        }
    }

    private Map<String, Object> serializeMessage(ChatMessage message) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("role", message.role());
        result.put("content", message.content());
        if (message.toolCallId() != null) {
            result.put("tool_call_id", message.toolCallId());
        }
        if (message.toolCalls() != null && !message.toolCalls().isEmpty()) {
            result.put("tool_calls", message.toolCalls().stream().map(this::serializeToolCall).toList());
        }
        return result;
    }

    private Map<String, Object> serializeToolCall(ToolCall toolCall) {
        return Map.of(
                "id", toolCall.id(),
                "type", "function",
                "function", Map.of(
                        "name", toolCall.name(),
                        "arguments", toolCall.argumentsJson()));
    }

    private Map<String, Object> serializeTool(ToolDefinition tool) {
        return Map.of(
                "type", "function",
                "function", Map.of(
                        "name", tool.name(),
                        "description", tool.description(),
                        "parameters", tool.parametersSchema()));
    }

    private LlmResponse parseResponse(int status, String body) {
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode choices = root == null ? null : root.path("choices");
            JsonNode choice = choices == null ? null : choices.path(0);
            if (choice == null || choice.isMissingNode() || choice.isNull()) {
                throw new LlmException(status, "Invalid response from LLM");
            }
            JsonNode message = choice.path("message");
            JsonNode calls = message.path("tool_calls");
            List<ToolCall> toolCalls = new ArrayList<>();
            if (calls.isArray()) {
                for (JsonNode call : calls) {
                    JsonNode function = call.path("function");
                    toolCalls.add(new ToolCall(
                            call.path("id").asString(),
                            function.path("name").asString(),
                            function.path("arguments").asString()));
                }
            }
            String content = message.path("content").isNull() || message.path("content").isMissingNode()
                    ? null
                    : message.path("content").asString();
            String finishReason = choice.path("finish_reason").isNull()
                    || choice.path("finish_reason").isMissingNode()
                    ? null
                    : choice.path("finish_reason").asString();
            JsonNode usageNode = root.path("usage");
            Usage usage = usageNode.isObject()
                    ? new Usage(
                            usageNode.path("prompt_tokens").asInt(),
                            usageNode.path("completion_tokens").asInt(),
                            usageNode.path("total_tokens").asInt())
                    : null;
            return new LlmResponse(content, List.copyOf(toolCalls), finishReason, usage);
        } catch (LlmException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new LlmException(status, "Invalid response from LLM");
        }
    }

    private boolean isRetryable(int status, String responseBody) {
        return status == 400
                ? isMalformedToolCall(responseBody)
                : status == 429 || status >= 500;
    }

    private boolean isMalformedToolCall(String responseBody) {
        try {
            JsonNode error = objectMapper.readTree(responseBody).path("error");
            JsonNode code = error.path("code");
            JsonNode message = error.path("message");
            return (code.isString() && "tool_use_failed".equals(code.asString()))
                    || (message.isString() && message.asString().startsWith("tool call validation failed"));
        } catch (RuntimeException exception) {
            return false;
        }
    }

    private Duration retryDelay(HttpResponse<?> response, int attempt) {
        String retryAfter = response.headers().firstValue("Retry-After").orElse(null);
        if (retryAfter == null) {
            return exponentialBackoff(attempt);
        }
        Optional<Duration> deltaSeconds = parseRetryAfterDeltaSeconds(retryAfter);
        if (deltaSeconds.isPresent()) {
            return deltaSeconds.get();
        }
        return parseRetryAfterHttpDate(retryAfter).orElseGet(() -> exponentialBackoff(attempt));
    }

    private static Optional<Duration> parseRetryAfterDeltaSeconds(String retryAfter) {
        String value = retryAfter.trim();
        try {
            return Optional.of(Duration.ofSeconds(Math.max(0, Long.parseLong(value))));
        } catch (NumberFormatException exception) {
            if (value.matches("\\+?\\d+")) {
                return Optional.of(MAX_RETRY_WAIT.plusNanos(1));
            }
            return Optional.empty();
        }
    }

    private static Optional<Duration> parseRetryAfterHttpDate(String retryAfter) {
        try {
            Instant retryAt = ZonedDateTime.parse(retryAfter, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
            Duration delay = Duration.between(Instant.now(), retryAt);
            return Optional.of(delay.isNegative() ? Duration.ZERO : delay);
        } catch (DateTimeException exception) {
            return Optional.empty();
        }
    }

    private static Duration exponentialBackoff(int attempt) {
        return INITIAL_BACKOFF.multipliedBy(1L << attempt);
    }

    private String reasonFor(int status, String responseBody) {
        String reason = reasonFor(status);
        String providerMessage = providerErrorMessage(responseBody);
        if (providerMessage == null) {
            return reason;
        }
        String apiKey = properties.apiKey();
        if (apiKey != null && !apiKey.isEmpty()) {
            providerMessage = providerMessage.replace(apiKey, "[redacted]");
        }
        providerMessage = providerMessage
                .replaceAll("[\\p{Cc}\\p{Zl}\\p{Zp}]+", " ")
                .trim();
        if (providerMessage.isEmpty()) {
            return reason;
        }
        if (providerMessage.length() > 200) {
            providerMessage = providerMessage.substring(0, 200);
        }
        return reason + ": " + providerMessage;
    }

    private String providerErrorMessage(String responseBody) {
        try {
            JsonNode message = objectMapper.readTree(responseBody).path("error").path("message");
            return message.isString() ? message.asString() : null;
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private static void sleep(Duration delay) {
        try {
            long millis = delay.toMillis();
            int nanos = delay.minusMillis(millis).getNano();
            Thread.sleep(millis, nanos);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new LlmException(0, "LLM request interrupted");
        } catch (ArithmeticException exception) {
            throw new LlmException(0, "Retry delay is too large");
        }
    }

    private static String reasonFor(int status) {
        return switch (status) {
            case 400 -> "Bad request";
            case 401 -> "Unauthorized";
            case 403 -> "Forbidden";
            case 404 -> "Endpoint not found";
            case 429 -> "Rate limited";
            default -> status >= 500 ? "LLM service unavailable" : "HTTP error";
        };
    }
}
