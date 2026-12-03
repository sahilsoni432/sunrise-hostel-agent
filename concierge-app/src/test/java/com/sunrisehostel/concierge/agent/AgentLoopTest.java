package com.sunrisehostel.concierge.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import com.sunrisehostel.concierge.config.AgentProperties;
import com.sunrisehostel.concierge.llm.ChatMessage;
import com.sunrisehostel.concierge.llm.ChatModel;
import com.sunrisehostel.concierge.llm.LlmException;
import com.sunrisehostel.concierge.llm.LlmResponse;
import com.sunrisehostel.concierge.llm.ToolCall;
import com.sunrisehostel.concierge.llm.ToolDefinition;
import com.sunrisehostel.concierge.mcp.ToolGateway;
import com.sunrisehostel.concierge.mcp.ToolResult;
import com.sunrisehostel.concierge.trace.TraceRecorder;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

class AgentLoopTest {

    private static final GuestContext GUEST_CONTEXT = new GuestContext("G1", 305);
    private static final ObjectMapper OBJECT_MAPPER = JsonMapper.builder().build();
    private static final String NOT_RUN_MESSAGE =
            "Not run: another action is waiting for the guest's approval.";

    @Test
    void stopsAfterConfiguredMaximumWhenModelAlwaysRequestsTool() {
        ToolCall toolCall = new ToolCall("call-1", ToolNames.BOOKING_GET_MINE, "{}");
        FakeChatModel model = new FakeChatModel(() -> response(null, toolCall));
        FakeToolGateway gateway = new FakeToolGateway();
        AgentLoop loop = new AgentLoop(model, gateway, properties(3, List.of()), OBJECT_MAPPER);
        List<ChatMessage> history = new ArrayList<>();
        RecordingTraceRecorder trace = new RecordingTraceRecorder();

        AgentTurn turn = loop.run(history, GUEST_CONTEXT, trace);

        assertThat(model.calls).isEqualTo(3);
        assertThat(turn.stoppedByStepLimit()).isTrue();
        assertThat(turn.reply()).contains("after 3 steps");
        assertThat(trace.events.get(trace.events.size() - 1).type()).isEqualTo("step_limit_reached");
        assertThat(trace.events.get(trace.events.size() - 1).data()).containsEntry("maxSteps", 3);
    }

    @Test
    void stopMessageUsesSingularStepForLimitOfOne() {
        FakeChatModel model = new FakeChatModel(
                () -> response(null, new ToolCall("call-1", ToolNames.BOOKING_GET_MINE, "{}")));
        AgentLoop loop = new AgentLoop(
                model, new FakeToolGateway(), properties(1, List.of()), OBJECT_MAPPER);

        AgentTurn turn = loop.run(new ArrayList<>(), GUEST_CONTEXT, TraceRecorder.NONE);

        assertThat(turn.reply()).contains("after 1 step ");
        assertThat(turn.reply()).doesNotContain("steps");
    }

    @Test
    void retriesBlankModelAnswerAndReturnsNextNonBlankAnswer() {
        FakeChatModel model = new FakeChatModel(
                () -> response(null),
                () -> response("Your booking is in room 305."));
        AgentLoop loop = new AgentLoop(
                model, new FakeToolGateway(), properties(3, List.of()), OBJECT_MAPPER);
        List<ChatMessage> history = new ArrayList<>();

        AgentTurn turn = loop.run(history, GUEST_CONTEXT, TraceRecorder.NONE);

        assertThat(turn.reply()).isEqualTo("Your booking is in room 305.");
        assertThat(turn.stepsUsed()).isEqualTo(2);
        assertThat(turn.stoppedByStepLimit()).isFalse();
        assertThat(history).containsExactly(ChatMessage.assistant("Your booking is in room 305.", List.of()));
    }

    @Test
    void blankModelAnswersUseTheNormalStepLimitReply() {
        FakeChatModel model = new FakeChatModel(() -> response(" \t "));
        AgentLoop loop = new AgentLoop(
                model, new FakeToolGateway(), properties(2, List.of()), OBJECT_MAPPER);
        List<ChatMessage> history = new ArrayList<>();

        AgentTurn turn = loop.run(history, GUEST_CONTEXT, TraceRecorder.NONE);

        assertThat(turn.reply()).contains("after 2 steps");
        assertThat(turn.stepsUsed()).isEqualTo(2);
        assertThat(turn.stoppedByStepLimit()).isTrue();
        assertThat(history).isEmpty();
    }

    @Test
    void executesToolWithGuestContextAndReturnsFinalAnswer() {
        ToolCall toolCall = new ToolCall("call-42", ToolNames.BOOKING_GET_MINE, "{}");
        FakeChatModel model = new FakeChatModel(
                () -> response(null, toolCall),
                () -> response("Your booking is in room 305.", new ToolCall[0]));
        FakeToolGateway gateway = new FakeToolGateway();
        AgentLoop loop = new AgentLoop(model, gateway, properties(3, List.of()), OBJECT_MAPPER);
        List<ChatMessage> history = new ArrayList<>();
        RecordingTraceRecorder trace = new RecordingTraceRecorder();

        AgentTurn turn = loop.run(history, GUEST_CONTEXT, trace);

        assertThat(turn.reply()).isEqualTo("Your booking is in room 305.");
        assertThat(gateway.context).isEqualTo(GUEST_CONTEXT);
        assertThat(history).contains(ChatMessage.tool("call-42", "Booking details"));
        assertThat(trace.events).extracting(RecordedEvent::type)
                .containsExactly("model_call", "tool_call", "model_call");
        assertThat(trace.events.get(0).data().get("toolCalls"))
                .isEqualTo(List.of(Map.of("name", ToolNames.BOOKING_GET_MINE, "arguments", Map.of())));
        assertThat(trace.events.get(1).data().get("meta"))
                .isEqualTo(Map.of("guest_id", "G1", "room", 305));
    }

    @Test
    void pausesForApprovalAndRepliesToToolCallsThatWillNotRun() {
        ToolCall firstCall = new ToolCall("lookup-1", ToolNames.BOOKING_GET_MINE, "{}");
        ToolCall approvalCall = new ToolCall(
                "approval-7",
                ToolNames.BOOKING_REQUEST_CHECKOUT,
                "{\"requested_time\":\"2026-12-03T10:00:00\"}");
        ToolCall thirdCall = new ToolCall("lookup-2", ToolNames.BOOKING_GET_MINE, "{}");
        FakeChatModel model = new FakeChatModel(
                () -> response(null, firstCall, approvalCall, thirdCall));
        FakeToolGateway gateway = new FakeToolGateway();
        AgentLoop loop = new AgentLoop(
                model,
                gateway,
                properties(3, List.of(ToolNames.BOOKING_REQUEST_CHECKOUT)),
                OBJECT_MAPPER);
        List<ChatMessage> history = new ArrayList<>();
        RecordingTraceRecorder trace = new RecordingTraceRecorder();

        AgentTurn turn = loop.run(history, GUEST_CONTEXT, trace);

        assertThat(gateway.calls).isEqualTo(1);
        assertThat(gateway.toolNames).containsExactly(ToolNames.BOOKING_GET_MINE);
        assertThat(turn.pendingApproval().toolCallId()).isEqualTo("approval-7");
        assertThat(turn.pendingApproval().toolName()).isEqualTo(ToolNames.BOOKING_REQUEST_CHECKOUT);
        assertThat(turn.pendingApproval().argumentsJson()).isEqualTo(approvalCall.argumentsJson());
        assertThat(turn.pendingApproval().approvalId()).isNotBlank();
        assertThat(turn.pendingApproval().summary()).isEqualTo("Check out on Thu 3 Dec 2026 at 10:00 AM");
        assertThat(history).contains(ChatMessage.tool("lookup-2", NOT_RUN_MESSAGE));
        assertThat(history).noneMatch(message -> approvalCall.id().equals(message.toolCallId()));
        assertThat(trace.events).extracting(RecordedEvent::type)
                .containsExactly("model_call", "tool_call", "approval_requested", "tool_skipped");
        assertThat(trace.events.get(2).data())
                .containsEntry("tool", ToolNames.BOOKING_REQUEST_CHECKOUT)
                .containsEntry("summary", "Check out on Thu 3 Dec 2026 at 10:00 AM");
        assertThat(trace.events.get(3).data())
                .containsEntry("tool", ToolNames.BOOKING_GET_MINE)
                .containsEntry("reason", NOT_RUN_MESSAGE);
    }

    @Test
    void approvingExecutesPendingToolAndContinuesWithFinalAnswer() {
        String argumentsJson = "{\"requested_time\":\"2026-12-05T07:00:00\"}";
        FakeChatModel model = new FakeChatModel(
                () -> response(null, new ToolCall(
                        "checkout-call", ToolNames.BOOKING_REQUEST_CHECKOUT, argumentsJson)),
                () -> response("Your checkout is confirmed.", new ToolCall[0]));
        FakeToolGateway gateway = new FakeToolGateway();
        AgentLoop loop = new AgentLoop(
                model, gateway, properties(1, List.of(ToolNames.BOOKING_REQUEST_CHECKOUT)), OBJECT_MAPPER);
        List<ChatMessage> history = new ArrayList<>();

        AgentTurn pendingTurn = loop.run(history, GUEST_CONTEXT, TraceRecorder.NONE);
        AgentTurn resumedTurn = loop.resume(
                history, GUEST_CONTEXT, pendingTurn.pendingApproval(), true, TraceRecorder.NONE);

        assertThat(gateway.calls).isEqualTo(1);
        assertThat(gateway.toolNames).containsExactly(ToolNames.BOOKING_REQUEST_CHECKOUT);
        assertThat(gateway.arguments).isEqualTo(Map.of("requested_time", "2026-12-05T07:00:00"));
        assertThat(gateway.context).isEqualTo(GUEST_CONTEXT);
        assertThat(history).contains(ChatMessage.tool("checkout-call", "Booking details"));
        assertThat(resumedTurn.reply()).isEqualTo("Your checkout is confirmed.");
        assertThat(model.calls).isEqualTo(2);
        assertEveryAssistantToolCallHasOneToolReply(history);
    }

    @Test
    void approvingReturnsToolResultIfFollowUpLlmCallFails() {
        String toolResult = "The booking system could not complete the check-in request.";
        FakeChatModel model = new FakeChatModel(
                () -> response(null, new ToolCall(
                        "checkin-call",
                        ToolNames.BOOKING_REQUEST_CHECKIN,
                        "{\"requested_time\":\"2026-12-05T07:00:00\"}")),
                () -> {
                    throw new LlmException(503, "Unavailable");
                });
        FakeToolGateway gateway = new FakeToolGateway(new ToolResult(toolResult, true));
        AgentLoop loop = new AgentLoop(
                model, gateway, properties(1, List.of(ToolNames.BOOKING_REQUEST_CHECKIN)), OBJECT_MAPPER);
        List<ChatMessage> history = new ArrayList<>();

        AgentTurn pendingTurn = loop.run(history, GUEST_CONTEXT, TraceRecorder.NONE);
        AgentTurn resumedTurn = loop.resume(
                history, GUEST_CONTEXT, pendingTurn.pendingApproval(), true, TraceRecorder.NONE);

        assertThat(resumedTurn.reply()).isEqualTo(toolResult
                + " (The assistant is busy right now, so this is the direct result from the booking system.)");
        assertThat(history).contains(ChatMessage.tool("checkin-call", "ERROR: " + toolResult));
        assertThat(gateway.calls).isEqualTo(1);
    }

    @Test
    void approvingPendingCallWithInvalidArgumentsDoesNotCallGateway() {
        FakeChatModel model = new FakeChatModel(
                () -> response(null, new ToolCall(
                        "invalid-approval", ToolNames.BOOKING_REQUEST_CHECKOUT, "{not-json")),
                () -> response("I couldn't read the request.", new ToolCall[0]));
        FakeToolGateway gateway = new FakeToolGateway();
        AgentLoop loop = new AgentLoop(
                model, gateway, properties(1, List.of(ToolNames.BOOKING_REQUEST_CHECKOUT)), OBJECT_MAPPER);
        List<ChatMessage> history = new ArrayList<>();

        AgentTurn pendingTurn = loop.run(history, GUEST_CONTEXT, TraceRecorder.NONE);
        loop.resume(history, GUEST_CONTEXT, pendingTurn.pendingApproval(), true, TraceRecorder.NONE);

        assertThat(gateway.calls).isZero();
        assertThat(history).contains(ChatMessage.tool(
                "invalid-approval", "Invalid tool arguments. Send a JSON object."));
    }

    @Test
    void rejectingDoesNotCallGatewayAndContinuesWithFinalAnswer() {
        FakeChatModel model = new FakeChatModel(
                () -> response(null, new ToolCall(
                        "checkin-call",
                        ToolNames.BOOKING_REQUEST_CHECKIN,
                        "{\"requested_time\":\"2026-12-05T07:00:00\"}")),
                () -> response("I won't make that change.", new ToolCall[0]));
        FakeToolGateway gateway = new FakeToolGateway();
        AgentLoop loop = new AgentLoop(
                model, gateway, properties(1, List.of(ToolNames.BOOKING_REQUEST_CHECKIN)), OBJECT_MAPPER);
        List<ChatMessage> history = new ArrayList<>();

        AgentTurn pendingTurn = loop.run(history, GUEST_CONTEXT, TraceRecorder.NONE);
        AgentTurn resumedTurn = loop.resume(
                history, GUEST_CONTEXT, pendingTurn.pendingApproval(), false, TraceRecorder.NONE);

        assertThat(gateway.calls).isZero();
        assertThat(history).contains(ChatMessage.tool(
                "checkin-call",
                "Guest rejected this action, so nothing was changed. This only applies to this one request; "
                        + "a new request from the guest is handled as new."));
        assertThat(resumedTurn.reply()).isEqualTo("I won't make that change.");
        assertThat(model.calls).isEqualTo(2);
        assertEveryAssistantToolCallHasOneToolReply(history);
    }

    @Test
    void resumedTurnCanPauseForAnotherApprovalWithNewId() {
        FakeChatModel model = new FakeChatModel(
                () -> response(null, new ToolCall(
                        "checkout-call",
                        ToolNames.BOOKING_REQUEST_CHECKOUT,
                        "{\"requested_time\":\"2026-12-05T07:00:00\"}")),
                () -> response(null, new ToolCall(
                        "checkin-call",
                        ToolNames.BOOKING_REQUEST_CHECKIN,
                        "{\"requested_time\":\"2026-12-06T09:00:00\"}")));
        AgentLoop loop = new AgentLoop(
                model,
                new FakeToolGateway(),
                properties(1, List.of(
                        ToolNames.BOOKING_REQUEST_CHECKOUT, ToolNames.BOOKING_REQUEST_CHECKIN)),
                OBJECT_MAPPER);
        List<ChatMessage> history = new ArrayList<>();

        AgentTurn firstPending = loop.run(history, GUEST_CONTEXT, TraceRecorder.NONE);
        AgentTurn secondPending = loop.resume(
                history, GUEST_CONTEXT, firstPending.pendingApproval(), false, TraceRecorder.NONE);

        assertThat(secondPending.pendingApproval()).isNotNull();
        assertThat(secondPending.pendingApproval().approvalId()).isNotEqualTo(firstPending.pendingApproval().approvalId());
        assertThat(secondPending.pendingApproval().toolCallId()).isEqualTo("checkin-call");
        assertThat(model.calls).isEqualTo(2);
    }

    @Test
    void invalidArgumentsAppendErrorToolMessageWithoutCallingGateway() {
        ToolCall toolCall = new ToolCall("invalid-1", ToolNames.BOOKING_GET_MINE, "{not-json");
        FakeChatModel model = new FakeChatModel(
                () -> response(null, toolCall),
                () -> response("I couldn't read the request.", new ToolCall[0]));
        FakeToolGateway gateway = new FakeToolGateway();
        AgentLoop loop = new AgentLoop(model, gateway, properties(3, List.of()), OBJECT_MAPPER);
        List<ChatMessage> history = new ArrayList<>();

        loop.run(history, GUEST_CONTEXT, TraceRecorder.NONE);

        assertThat(gateway.calls).isZero();
        assertThat(history).contains(ChatMessage.tool(
                "invalid-1", "Invalid tool arguments. Send a JSON object."));
    }

    @Test
    void appendsGatewayErrorsWithErrorPrefix() {
        ToolCall toolCall = new ToolCall("error-call", ToolNames.BOOKING_GET_MINE, "{}");
        FakeChatModel model = new FakeChatModel(
                () -> response(null, toolCall),
                () -> response("The service returned an error.", new ToolCall[0]));
        FakeToolGateway gateway = new FakeToolGateway(new ToolResult("Booking lookup failed.", true));
        AgentLoop loop = new AgentLoop(model, gateway, properties(3, List.of()), OBJECT_MAPPER);
        List<ChatMessage> history = new ArrayList<>();

        loop.run(history, GUEST_CONTEXT, TraceRecorder.NONE);

        assertThat(history).contains(ChatMessage.tool("error-call", "ERROR: Booking lookup failed."));
    }

    @Test
    void returnsFriendlyReplyWhenLlmThrows() {
        FakeChatModel model = new FakeChatModel(() -> {
            throw new LlmException(503, "Unavailable");
        });
        AgentLoop loop = new AgentLoop(
                model, new FakeToolGateway(), properties(3, List.of()), OBJECT_MAPPER);

        AgentTurn turn = loop.run(new ArrayList<>(), GUEST_CONTEXT, TraceRecorder.NONE);

        assertThat(turn.reply())
                .isEqualTo("Sorry, I couldn't reach the assistant service right now. Please try again in a moment.");
    }

    @Test
    void returnsRateLimitReplyWhenLlmThrows429() {
        FakeChatModel model = new FakeChatModel(() -> {
            throw new LlmException(429, "Rate limited");
        });
        AgentLoop loop = new AgentLoop(
                model, new FakeToolGateway(), properties(3, List.of()), OBJECT_MAPPER);

        AgentTurn turn = loop.run(new ArrayList<>(), GUEST_CONTEXT, TraceRecorder.NONE);

        assertThat(turn.reply())
                .isEqualTo("The assistant is busy right now. Please wait a few seconds and try again.");
    }

    private static AgentProperties properties(int maxSteps, List<String> approvalTools) {
        return new AgentProperties(
                maxSteps,
                0.1,
                800,
                new AgentProperties.Approval(approvalTools),
                new AgentProperties.Memory(40),
                1000,
                new AgentProperties.Trace(true, "traces"));
    }

    private static LlmResponse response(String content, ToolCall... calls) {
        return new LlmResponse(content, List.of(calls), null, null);
    }

    private static void assertEveryAssistantToolCallHasOneToolReply(List<ChatMessage> history) {
        for (ChatMessage message : history) {
            if (!"assistant".equals(message.role())) {
                continue;
            }
            for (ToolCall toolCall : message.toolCalls()) {
                long replies = history.stream()
                        .filter(reply -> "tool".equals(reply.role()))
                        .filter(reply -> toolCall.id().equals(reply.toolCallId()))
                        .count();
                assertThat(replies)
                        .as("tool replies for call id %s", toolCall.id())
                        .isEqualTo(1);
            }
        }
    }

    private static final class RecordingTraceRecorder implements TraceRecorder {

        private final List<RecordedEvent> events = new ArrayList<>();

        @Override
        public void record(String type, Map<String, Object> data) {
            events.add(new RecordedEvent(type, new java.util.LinkedHashMap<>(data)));
        }
    }

    private record RecordedEvent(String type, Map<String, Object> data) {
    }

    private static final class FakeChatModel implements ChatModel {

        private final List<Supplier<LlmResponse>> responses;
        private int calls;

        @SafeVarargs
        private FakeChatModel(Supplier<LlmResponse>... responses) {
            this.responses = List.of(responses);
        }

        @Override
        public LlmResponse complete(List<ChatMessage> messages, List<ToolDefinition> tools) {
            calls++;
            return responses.get(Math.min(calls - 1, responses.size() - 1)).get();
        }
    }

    private static final class FakeToolGateway implements ToolGateway {

        private final ToolResult result;
        private int calls;
        private GuestContext context;
        private Map<String, Object> arguments;
        private final List<String> toolNames = new ArrayList<>();

        private FakeToolGateway() {
            this(new ToolResult("Booking details", false));
        }

        private FakeToolGateway(ToolResult result) {
            this.result = result;
        }

        @Override
        public List<ToolDefinition> tools() {
            return List.of();
        }

        @Override
        public ToolResult call(String toolName, Map<String, Object> arguments, GuestContext context) {
            calls++;
            toolNames.add(toolName);
            this.context = context;
            this.arguments = arguments;
            return result;
        }
    }
}
