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
        ToolCall toolCall = new ToolCall("call-1", "booking_get_mine", "{}");
        FakeChatModel model = new FakeChatModel(() -> response(null, toolCall));
        FakeToolGateway gateway = new FakeToolGateway();
        AgentLoop loop = new AgentLoop(model, gateway, properties(3, List.of()), OBJECT_MAPPER);
        List<ChatMessage> history = new ArrayList<>();

        AgentTurn turn = loop.run(history, GUEST_CONTEXT);

        assertThat(model.calls).isEqualTo(3);
        assertThat(turn.stoppedByStepLimit()).isTrue();
        assertThat(turn.reply()).contains("after 3 steps");
    }

    @Test
    void stopMessageUsesSingularStepForLimitOfOne() {
        FakeChatModel model = new FakeChatModel(
                () -> response(null, new ToolCall("call-1", "booking_get_mine", "{}")));
        AgentLoop loop = new AgentLoop(
                model, new FakeToolGateway(), properties(1, List.of()), OBJECT_MAPPER);

        AgentTurn turn = loop.run(new ArrayList<>(), GUEST_CONTEXT);

        assertThat(turn.reply()).contains("after 1 step ");
        assertThat(turn.reply()).doesNotContain("steps");
    }

    @Test
    void executesToolWithGuestContextAndReturnsFinalAnswer() {
        ToolCall toolCall = new ToolCall("call-42", "booking_get_mine", "{}");
        FakeChatModel model = new FakeChatModel(
                () -> response(null, toolCall),
                () -> response("Your booking is in room 305.", new ToolCall[0]));
        FakeToolGateway gateway = new FakeToolGateway();
        AgentLoop loop = new AgentLoop(model, gateway, properties(3, List.of()), OBJECT_MAPPER);
        List<ChatMessage> history = new ArrayList<>();

        AgentTurn turn = loop.run(history, GUEST_CONTEXT);

        assertThat(turn.reply()).isEqualTo("Your booking is in room 305.");
        assertThat(gateway.context).isEqualTo(GUEST_CONTEXT);
        assertThat(history).contains(ChatMessage.tool("call-42", "Booking details"));
    }

    @Test
    void pausesForApprovalAndRepliesToToolCallsThatWillNotRun() {
        ToolCall firstCall = new ToolCall("lookup-1", "booking_get_mine", "{}");
        ToolCall approvalCall = new ToolCall(
                "approval-7", "booking_request_checkout", "{\"requested_time\":\"2026-12-03T10:00:00\"}");
        ToolCall thirdCall = new ToolCall("lookup-2", "booking_get_mine", "{}");
        FakeChatModel model = new FakeChatModel(
                () -> response(null, firstCall, approvalCall, thirdCall));
        FakeToolGateway gateway = new FakeToolGateway();
        AgentLoop loop = new AgentLoop(
                model,
                gateway,
                properties(3, List.of("booking_request_checkout")),
                OBJECT_MAPPER);
        List<ChatMessage> history = new ArrayList<>();

        AgentTurn turn = loop.run(history, GUEST_CONTEXT);

        assertThat(gateway.calls).isEqualTo(1);
        assertThat(gateway.toolNames).containsExactly("booking_get_mine");
        assertThat(turn.pendingApproval()).isEqualTo(new PendingApproval(
                "approval-7", "booking_request_checkout", approvalCall.argumentsJson()));
        assertThat(history).contains(ChatMessage.tool("lookup-2", NOT_RUN_MESSAGE));
        assertThat(history).noneMatch(message -> approvalCall.id().equals(message.toolCallId()));
    }

    @Test
    void invalidArgumentsAppendErrorToolMessageWithoutCallingGateway() {
        ToolCall toolCall = new ToolCall("invalid-1", "booking_get_mine", "{not-json");
        FakeChatModel model = new FakeChatModel(
                () -> response(null, toolCall),
                () -> response("I couldn't read the request.", new ToolCall[0]));
        FakeToolGateway gateway = new FakeToolGateway();
        AgentLoop loop = new AgentLoop(model, gateway, properties(3, List.of()), OBJECT_MAPPER);
        List<ChatMessage> history = new ArrayList<>();

        loop.run(history, GUEST_CONTEXT);

        assertThat(gateway.calls).isZero();
        assertThat(history).contains(ChatMessage.tool(
                "invalid-1", "Invalid tool arguments. Send a JSON object."));
    }

    @Test
    void appendsGatewayErrorsWithErrorPrefix() {
        ToolCall toolCall = new ToolCall("error-call", "booking_get_mine", "{}");
        FakeChatModel model = new FakeChatModel(
                () -> response(null, toolCall),
                () -> response("The service returned an error.", new ToolCall[0]));
        FakeToolGateway gateway = new FakeToolGateway(new ToolResult("Booking lookup failed.", true));
        AgentLoop loop = new AgentLoop(model, gateway, properties(3, List.of()), OBJECT_MAPPER);
        List<ChatMessage> history = new ArrayList<>();

        loop.run(history, GUEST_CONTEXT);

        assertThat(history).contains(ChatMessage.tool("error-call", "ERROR: Booking lookup failed."));
    }

    @Test
    void returnsFriendlyReplyWhenLlmThrows() {
        FakeChatModel model = new FakeChatModel(() -> {
            throw new LlmException(503, "Unavailable");
        });
        AgentLoop loop = new AgentLoop(
                model, new FakeToolGateway(), properties(3, List.of()), OBJECT_MAPPER);

        AgentTurn turn = loop.run(new ArrayList<>(), GUEST_CONTEXT);

        assertThat(turn.reply())
                .isEqualTo("Sorry, I couldn't reach the assistant service right now. Please try again in a moment.");
    }

    private static AgentProperties properties(int maxSteps, List<String> approvalTools) {
        return new AgentProperties(maxSteps, 0.1, 800, new AgentProperties.Approval(approvalTools));
    }

    private static LlmResponse response(String content, ToolCall... calls) {
        return new LlmResponse(content, List.of(calls), null, null);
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
            return result;
        }
    }
}
