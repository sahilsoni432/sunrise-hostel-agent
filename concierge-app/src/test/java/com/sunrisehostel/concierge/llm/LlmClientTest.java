package com.sunrisehostel.concierge.llm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import com.sunrisehostel.concierge.config.AgentProperties;
import com.sunrisehostel.concierge.config.LlmProperties;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class LlmClientTest {

    private static final String API_KEY = "test-api-key";
    private static final String SUCCESS_TEXT = """
            {"choices":[{"message":{"role":"assistant","content":"Hello!"},"finish_reason":"stop"}],
             "usage":{"prompt_tokens":12,"completion_tokens":4,"total_tokens":16}}
            """;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final AtomicInteger requestCount = new AtomicInteger();
    private HttpServer server;
    private String authorization;
    private String requestBody;
    private int nextStatus;
    private String nextResponseBody;
    private String retryAfter;
    private String secondResponseBody;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", this::handleRequest);
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void sendsBearerAuthAndToolDefinitionsAndParsesTextReply() throws Exception {
        respond(200, SUCCESS_TEXT);

        LlmResponse response = client().complete(
                List.of(ChatMessage.user("Hi")),
                List.of(new ToolDefinition(
                        "booking_get_mine",
                        "Gets the guest booking",
                        Map.of("type", "object", "properties", Map.of()))));

        JsonNode sent = objectMapper.readTree(requestBody);
        assertThat(authorization).isEqualTo("Bearer " + API_KEY);
        assertThat(sent.path("model").asString()).isEqualTo("test-model");
        assertThat(sent.path("tool_choice").asString()).isEqualTo("auto");
        assertThat(sent.path("temperature").asDouble()).isEqualTo(0.1);
        assertThat(sent.path("max_tokens").asInt()).isEqualTo(800);
        assertThat(sent.path("tools").path(0).path("function").path("name").asString())
                .isEqualTo("booking_get_mine");
        assertThat(response).isEqualTo(new LlmResponse("Hello!", List.of(), "stop", new Usage(12, 4, 16)));
    }

    @Test
    void parsesToolCallsReplyAndOmitsEmptyTools() throws Exception {
        respond(200, """
                {"choices":[{"message":{"role":"assistant","content":null,"tool_calls":[
                  {"id":"call-1","type":"function","function":{"name":"booking_request_checkin","arguments":"{\\"requested_time\\":\\"2026-12-08T14:00:00\\"}"}}
                ]},"finish_reason":"tool_calls"}]}
                """);

        LlmResponse response = client().complete(
                List.of(ChatMessage.user("Check me in")),
                List.of());

        assertThat(response.content()).isNull();
        assertThat(response.finishReason()).isEqualTo("tool_calls");
        assertThat(response.toolCalls()).containsExactly(new ToolCall(
                "call-1", "booking_request_checkin", "{\"requested_time\":\"2026-12-08T14:00:00\"}"));
        assertThat(response.usage()).isNull();
        JsonNode request = objectMapper.readTree(requestBody);
        assertThat(request.has("tools")).isFalse();
        assertThat(request.has("tool_choice")).isFalse();
    }

    @Test
    void retries429AndHonorsRetryAfter() {
        respondThen(429, "{\"error\":\"slow down\"}", "1", SUCCESS_TEXT);
        long startMillis = System.currentTimeMillis();

        LlmResponse response = client().complete(
                List.of(ChatMessage.user("Hi")),
                List.of());

        assertThat(requestCount.get()).isEqualTo(2);
        assertThat(System.currentTimeMillis() - startMillis).isGreaterThanOrEqualTo(900);
        assertThat(response.content()).isEqualTo("Hello!");
    }

    @Test
    void retriesMalformedToolCall400AndSucceeds() {
        respondThen(400, """
                {"error":{"code":"tool_use_failed","message":"tool call validation failed"}}
                """, null, SUCCESS_TEXT);

        LlmResponse response = client().complete(
                List.of(ChatMessage.user("Hi")),
                List.of());

        assertThat(requestCount.get()).isEqualTo(2);
        assertThat(response.content()).isEqualTo("Hello!");
    }

    @Test
    void retriesMalformedToolCall400WhenMessageIndicatesValidationFailure() {
        respondThen(400, """
                {"error":{"code":"invalid_request_error","message":"tool call validation failed: invalid arguments"}}
                """, null, SUCCESS_TEXT);

        LlmResponse response = client().complete(
                List.of(ChatMessage.user("Hi")),
                List.of());

        assertThat(requestCount.get()).isEqualTo(2);
        assertThat(response.content()).isEqualTo("Hello!");
    }

    @Test
    void doesNotRetryOtherBadRequestResponses() {
        respond(400, """
                {"error":{"code":"invalid_request_error","message":"invalid request"}}
                """);

        assertThatThrownBy(() -> client().complete(
                List.of(ChatMessage.user("Hi")),
                List.of()))
                .isInstanceOf(LlmException.class)
                .satisfies(exception -> {
                    LlmException llmException = (LlmException) exception;
                    assertThat(llmException.status()).isEqualTo(400);
                    assertThat(llmException.reason()).isEqualTo("Bad request: invalid request");
                });
        assertThat(requestCount.get()).isEqualTo(1);
    }

    @Test
    void retriesWhenRetryAfterIsAnHttpDateWithinTenSeconds() {
        String retryAfter = ZonedDateTime.now(ZoneOffset.UTC)
                .plusSeconds(3)
                .format(DateTimeFormatter.RFC_1123_DATE_TIME);
        respondThen(429, "{\"error\":\"slow down\"}", retryAfter, SUCCESS_TEXT);
        long startMillis = System.currentTimeMillis();

        LlmResponse response = client().complete(
                List.of(ChatMessage.user("Hi")),
                List.of());

        long elapsedMillis = System.currentTimeMillis() - startMillis;
        assertThat(requestCount.get()).isEqualTo(2);
        assertThat(elapsedMillis).isGreaterThanOrEqualTo(1_500).isLessThan(10_000);
        assertThat(response.content()).isEqualTo("Hello!");
    }

    @Test
    void reportsUnauthorizedWithoutExposingApiKey() {
        respond(401, "{\"error\":\"unauthorized\"}");

        assertThatThrownBy(() -> client().complete(
                List.of(ChatMessage.user("Hi")),
                List.of()))
                .isInstanceOf(LlmException.class)
                .satisfies(exception -> {
                    LlmException llmException = (LlmException) exception;
                    assertThat(llmException.status()).isEqualTo(401);
                    assertThat(llmException.reason()).isEqualTo("Unauthorized");
                    assertThat(llmException.getMessage()).doesNotContain(API_KEY);
                });
        assertThat(requestCount.get()).isEqualTo(1);
    }

    @Test
    void failsFastWhenApiKeyIsBlank() {
        assertThatThrownBy(() -> client(" \t").complete(
                List.of(ChatMessage.user("Hi")),
                List.of()))
                .isInstanceOf(LlmException.class)
                .satisfies(exception -> {
                    LlmException llmException = (LlmException) exception;
                    assertThat(llmException.status()).isZero();
                    assertThat(llmException.reason()).isEqualTo("LLM_API_KEY is not set");
                });
        assertThat(requestCount.get()).isZero();
    }

    @Test
    void refusesToRetryWhenRetryAfterExceedsTenSeconds() {
        respondThen(429, "{\"error\":{\"message\":\"too many requests\"}}", "11", SUCCESS_TEXT);

        assertThatThrownBy(() -> client().complete(
                List.of(ChatMessage.user("Hi")),
                List.of()))
                .isInstanceOf(LlmException.class)
                .satisfies(exception -> {
                    LlmException llmException = (LlmException) exception;
                    assertThat(llmException.status()).isEqualTo(429);
                    assertThat(llmException.reason()).isEqualTo("Rate limited, please try again later");
                });
        assertThat(requestCount.get()).isEqualTo(1);
    }

    @Test
    void appendsSingleLineProviderMessageCappedAt200Characters() throws Exception {
        String providerMessage = "Provider saw " + API_KEY + "\r\n" + "x".repeat(210);
        respond(400, objectMapper.writeValueAsString(Map.of(
                "error", Map.of("message", providerMessage))));

        assertThatThrownBy(() -> client().complete(
                List.of(ChatMessage.user("Hi")),
                List.of()))
                .isInstanceOf(LlmException.class)
                .satisfies(exception -> {
                    LlmException llmException = (LlmException) exception;
                    assertThat(llmException.status()).isEqualTo(400);
                    assertThat(llmException.reason()).startsWith("Bad request: Provider saw [redacted] x");
                    assertThat(llmException.reason()).doesNotContain(API_KEY, "\r", "\n");
                    assertThat(llmException.reason().substring("Bad request: ".length())).hasSize(200);
                });
    }

    @Test
    void rejectsNonJsonSuccessResponse() {
        respond(200, "not json");

        assertInvalidResponse();
    }

    @Test
    void rejectsSuccessResponseWithoutChoices() {
        respond(200, "{\"usage\":{\"prompt_tokens\":1}}");

        assertInvalidResponse();
    }

    private LlmClient client() {
        return client(API_KEY);
    }

    private LlmClient client(String apiKey) {
        LlmProperties llmProperties = new LlmProperties(
                "http://127.0.0.1:" + server.getAddress().getPort() + "/v1",
                "test-model",
                apiKey,
                Duration.ofSeconds(3));
        AgentProperties agentProperties = new AgentProperties(
                6,
                0.1,
                800,
                new AgentProperties.Approval(List.of()),
                new AgentProperties.Memory(40),
                1000,
                new AgentProperties.Trace(true, "traces"));
        return new LlmClient(llmProperties, agentProperties, objectMapper);
    }

    private void assertInvalidResponse() {
        assertThatThrownBy(() -> client().complete(
                List.of(ChatMessage.user("Hi")),
                List.of()))
                .isInstanceOf(LlmException.class)
                .satisfies(exception -> {
                    LlmException llmException = (LlmException) exception;
                    assertThat(llmException.status()).isEqualTo(200);
                    assertThat(llmException.reason()).isEqualTo("Invalid response from LLM");
                });
    }

    private void respond(int status, String body) {
        nextStatus = status;
        nextResponseBody = body;
    }

    private void respondThen(int status, String body, String retryAfter, String secondBody) {
        respond(status, body);
        this.retryAfter = retryAfter;
        this.secondResponseBody = secondBody;
    }

    private void handleRequest(HttpExchange exchange) throws IOException {
        requestCount.incrementAndGet();
        authorization = exchange.getRequestHeaders().getFirst("Authorization");
        requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        int status = requestCount.get() == 1 ? nextStatus : 200;
        String body = requestCount.get() == 1 ? nextResponseBody : secondResponseBody;
        if (body == null) {
            body = nextResponseBody;
        }
        if (requestCount.get() == 1 && retryAfter != null) {
            exchange.getResponseHeaders().set("Retry-After", retryAfter);
        }
        byte[] response = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, response.length);
        exchange.getResponseBody().write(response);
        exchange.close();
    }
}
